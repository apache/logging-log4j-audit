/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to you under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.logging.log4j.catalog.git.dao;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.apache.logging.log4j.catalog.api.CatalogData;
import org.apache.logging.log4j.catalog.api.exception.CatalogModificationException;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.GpgConfig;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Signs commits with a temporary key. The keys of the user running the test are not used.
 */
public class GpgProgramSignerTest {
    private static final String KEY = "Catalog Test <catalog@example.invalid>";
    private static final String CATALOG = "{\"products\":[],\"categories\":[],\"events\":[],\"attributes\":[]}";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Path gpgHome;
    private Path program;
    private Git origin;
    private File clone;
    private GitCatalogDao dao;
    private CatalogData data;

    @Before
    public void setUp() throws Exception {
        assumeTrue("A POSIX shell is required", new File("/bin/sh").canExecute());
        assumeTrue("gpg is not installed", isInstalled("gpg") && isInstalled("git"));
        // The path of the gpg agent's socket must be short.
        gpgHome = Files.createTempDirectory(Path.of("/tmp"), "gpg");
        program = script("exec gpg --homedir '" + gpgHome + "' --batch \"$@\"");
        run(program.toString(), "--passphrase", "", "--quick-generate-key", KEY, "rsa2048", "sign", "never");

        File directory = folder.newFolder("origin");
        clone = new File(folder.getRoot(), "clone");
        origin = Git.init().setDirectory(directory).setInitialBranch("main").call();
        Files.writeString(directory.toPath().resolve("catalog.json"), CATALOG);
        origin.add().addFilepattern("catalog.json").call();
        origin.commit()
                .setMessage("Initial")
                .setCommitter(new PersonIdent("Catalog Test", "catalog@example.invalid"))
                .setSign(false)
                .call();
        dao = new GitCatalogDao();
        dao.setRemoteRepoUri(directory.toURI().toString());
        dao.setLocalRepoPath(clone.getPath());
        dao.setCatalogPath("catalog.json");
        data = dao.read();
        configure("user", "name", "Catalog Test");
        configure("user", "email", "catalog@example.invalid");
        configure("user", "signingKey", null);
        configure("gpg", "program", program.toString());
    }

    @After
    public void tearDown() throws Exception {
        if (origin != null) {
            origin.close();
        }
        if (gpgHome != null) {
            run("gpgconf", "--homedir", gpgHome.toString(), "--kill", "gpg-agent");
            try (Stream<Path> files = Files.walk(gpgHome)) {
                for (Path file : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator) {
                    Files.deleteIfExists(file);
                }
            }
        }
    }

    @Test
    public void testSignedWithCommitterKey() throws Exception {
        configure("commit", "gpgSign", "true");
        dao.write(data);
        verifySignature();
    }

    @Test
    public void testSignedWithConfiguredKey() throws Exception {
        configure("commit", "gpgSign", "true");
        configure("user", "email", "other@example.invalid");
        configure("user", "signingKey", "catalog@example.invalid");
        dao.write(data);
        verifySignature();
    }

    @Test
    public void testNotSignedUnlessConfigured() throws Exception {
        configure("commit", "gpgSign", "false");
        dao.write(data);
        RevCommit commit = getCommit();
        assertEquals("Catalog updated", commit.getFullMessage());
        assertNull(commit.getRawGpgSignature());
    }

    @Test
    public void testFailureIsReported() throws Exception {
        configure("commit", "gpgSign", "true");
        configure("user", "signingKey", "missing@example.invalid");
        assertFailure("missing@example.invalid");
        configure("gpg", "program", folder.getRoot() + "/missing");
        assertFailure("could not be run");
        // A program that claims to succeed without creating a signature.
        configure("gpg", "program", script("cat > /dev/null").toString());
        assertFailure("could not sign");
    }

    @Test(timeout = 60_000)
    public void testLargeErrorOutput() throws Exception {
        configure("commit", "gpgSign", "true");
        configure(
                "gpg",
                "program",
                script("head -c 1000000 /dev/zero | tr '\\0' 'x' >&2\necho >&2\nexec '" + program + "' \"$@\"")
                        .toString());
        dao.write(data);
        verifySignature();
    }

    @Test(timeout = 60_000)
    public void testTimeout() throws Exception {
        configure("gpg", "program", script("sleep 300").toString());
        try (Git git = Git.open(clone)) {
            GpgConfig config = new GpgConfig(git.getRepository().getConfig());
            PersonIdent committer = new PersonIdent("Catalog Test", "catalog@example.invalid");
            GpgProgramSigner signer = new GpgProgramSigner(1000);
            IOException ex = assertThrows(
                    IOException.class,
                    () -> signer.sign(git.getRepository(), config, new byte[1_000_000], committer, null, null));
            assertTrue(ex.getMessage(), ex.getMessage().contains("did not complete within 1 seconds"));
        }
        assertEquals(
                0,
                ProcessHandle.current()
                        .descendants()
                        .filter(ProcessHandle::isAlive)
                        .count());
    }

    private void assertFailure(String expected) throws Exception {
        Throwable throwable = assertThrows(CatalogModificationException.class, () -> dao.write(data));
        StringBuilder messages = new StringBuilder();
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            messages.append(t.getMessage()).append('\n');
        }
        assertTrue(messages.toString(), messages.toString().contains(expected));
        assertEquals("Initial", getCommit().getFullMessage());
    }

    private void verifySignature() throws Exception {
        RevCommit commit = getCommit();
        assertEquals("Catalog updated", commit.getFullMessage());
        assertNotNull(commit.getRawGpgSignature());
        run("git", "-C", clone.getPath(), "verify-commit", commit.name());
    }

    private RevCommit getCommit() throws Exception {
        return origin.log()
                .add(origin.getRepository().resolve("main"))
                .setMaxCount(1)
                .call()
                .iterator()
                .next();
    }

    private void configure(String section, String name, String value) throws IOException {
        try (Git git = Git.open(clone)) {
            StoredConfig config = git.getRepository().getConfig();
            // An empty value hides the one in the configuration of the user running the test.
            config.setString(section, null, name, value == null ? "" : value);
            config.save();
        }
    }

    private Path script(String command) throws IOException {
        Path path = folder.newFile().toPath();
        Files.writeString(path, "#!/bin/sh\n" + command + "\n");
        assertTrue(path.toFile().setExecutable(true));
        return path;
    }

    private static boolean isInstalled(String name) {
        try {
            run(name, "--version");
            return true;
        } catch (IOException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        process.getOutputStream().close();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(List.of(command) + ": " + output, 0, process.waitFor());
    }
}
