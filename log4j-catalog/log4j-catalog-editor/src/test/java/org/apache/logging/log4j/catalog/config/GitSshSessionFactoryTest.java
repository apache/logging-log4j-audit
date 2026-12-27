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
package org.apache.logging.log4j.catalog.config;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyEncryptionContext;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.Command;
import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.TransportException;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.ReceivePack;
import org.eclipse.jgit.transport.SshTransport;
import org.eclipse.jgit.transport.Transport;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UploadPack;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.eclipse.jgit.transport.sshd.SshdSessionFactory;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Accesses a Git repository through an embedded SSH server.
 */
public class GitSshSessionFactoryTest {
    private static final String PASS_PHRASE = "secret";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final List<PublicKey> authorizedKeys = new CopyOnWriteArrayList<>();
    private KeyPair hostKey;
    private SshServer server;
    private Git origin;
    private File home;
    private Path sshDirectory;

    @Before
    public void setUp() throws Exception {
        home = folder.newFolder("home");
        sshDirectory = Files.createDirectory(home.toPath().resolve(".ssh"));
        origin = Git.init().setDirectory(folder.newFolder("origin")).call();
        origin.commit().setMessage("Initial").setAllowEmpty(true).setSign(false).call();
        hostKey = generateKey("EC", 256);
        server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setKeyPairProvider(KeyPairProvider.wrap(hostKey));
        server.setPublickeyAuthenticator(
                (user, key, session) -> authorizedKeys.stream().anyMatch(k -> KeyUtils.compareKeys(k, key)));
        server.setCommandFactory((channel, command) -> new GitCommand(command, origin.getRepository()));
        server.start();
    }

    @After
    public void tearDown() throws Exception {
        server.stop(true);
        origin.close();
    }

    @Test
    public void testPrivateKeyPath() throws Exception {
        Path key = writeKey("key", generateKey("RSA", 3072));
        trust(sshDirectory.resolve("known_hosts"), hostKey);
        cloneAndPush(GitSshSessionFactory.create(home, null, key.toString(), PASS_PHRASE, null));
    }

    @Test
    public void testPrivateKey() throws Exception {
        String key = Files.readString(writeKey("key", generateKey("EC", 256)));
        trust(sshDirectory.resolve("known_hosts"), hostKey);
        cloneAndPush(GitSshSessionFactory.create(home, key, " ", PASS_PHRASE, null));
    }

    @Test
    public void testEd25519PrivateKey() throws Exception {
        KeyPair keyPair = KeyUtils.generateKeyPair(KeyPairProvider.SSH_ED25519, 256);
        Path key = writeKey("key", keyPair);
        trust(sshDirectory.resolve("known_hosts"), hostKey);
        cloneAndPush(GitSshSessionFactory.create(home, null, key.toString(), PASS_PHRASE, null));
    }

    @Test
    public void testDefaultIdentity() throws Exception {
        writeKey("home/.ssh/id_rsa", generateKey("RSA", 3072));
        trust(sshDirectory.resolve("known_hosts"), hostKey);
        cloneAndPush(GitSshSessionFactory.create(home, null, null, PASS_PHRASE, null));
    }

    /** This is how GitSession verifies the user's access, before there is a local repository. */
    @Test
    public void testAccessWithoutLocalRepository() throws Exception {
        writeKey("home/.ssh/id_rsa", generateKey("RSA", 3072));
        trust(sshDirectory.resolve("known_hosts"), hostKey);
        openPush(PASS_PHRASE);
        assertThrows(org.eclipse.jgit.errors.TransportException.class, () -> openPush("wrong"));
        assertThrows(org.eclipse.jgit.errors.TransportException.class, () -> openPush(null));
    }

    private void openPush(String passPhrase) throws Exception {
        URIish uri = new URIish("ssh://git@127.0.0.1:" + server.getPort() + "/repo");
        try (Transport transport = Transport.open(uri)) {
            transport.setTimeout(20);
            ((SshTransport) transport)
                    .setSshSessionFactory(GitSshSessionFactory.create(home, null, null, passPhrase, null));
            transport.openPush().close();
        }
    }

    @Test
    public void testKnownHostsPath() throws Exception {
        Path key = writeKey("key", generateKey("EC", 256));
        Path knownHosts = folder.getRoot().toPath().resolve("hosts");
        trust(knownHosts, hostKey);
        cloneAndPush(GitSshSessionFactory.create(home, null, key.toString(), PASS_PHRASE, knownHosts.toString()));
    }

    @Test
    public void testUnknownHostIsRejected() throws Exception {
        Path key = writeKey("key", generateKey("EC", 256));
        assertRejected(key, null);
        assertRejected(key, new UsernamePasswordCredentialsProvider("user", "password"));
    }

    @Test
    public void testChangedHostKeyIsRejected() throws Exception {
        Path key = writeKey("key", generateKey("EC", 256));
        trust(sshDirectory.resolve("known_hosts"), generateKey("EC", 256));
        assertRejected(key, null);
    }

    @Test
    public void testInvalidKeyIsReported() throws Exception {
        Path key = writeKey("key", generateKey("EC", 256));
        assertThrows(
                IllegalArgumentException.class,
                () -> GitSshSessionFactory.create(home, null, key.toString(), "wrong", null));
        assertThrows(
                IllegalArgumentException.class,
                () -> GitSshSessionFactory.create(home, null, key + ".missing", PASS_PHRASE, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> GitSshSessionFactory.create(home, "not a key", null, PASS_PHRASE, null));
    }

    private void assertRejected(Path key, CredentialsProvider credentialsProvider) {
        SshdSessionFactory factory = GitSshSessionFactory.create(home, null, key.toString(), PASS_PHRASE, null);
        assertThrows(TransportException.class, () -> clone(factory, credentialsProvider)
                .close());
    }

    private void cloneAndPush(SshdSessionFactory factory) throws Exception {
        try (Git git = clone(factory, null)) {
            git.commit().setMessage("Update").setAllowEmpty(true).setSign(false).call();
            String head = git.getRepository().resolve("HEAD").name();
            git.push()
                    .setRemote("origin")
                    .add("HEAD:refs/heads/pushed")
                    .setTransportConfigCallback(t -> ((SshTransport) t).setSshSessionFactory(factory))
                    .call();
            assertTrue(head.equals(
                    origin.getRepository().resolve("refs/heads/pushed").name()));
        }
    }

    private Git clone(SshdSessionFactory factory, CredentialsProvider credentialsProvider) throws Exception {
        CloneCommand command = Git.cloneRepository()
                .setURI("ssh://git@127.0.0.1:" + server.getPort() + "/repo")
                .setDirectory(new File(folder.newFolder(), "clone"))
                .setTimeout(20)
                .setTransportConfigCallback(t -> ((SshTransport) t).setSshSessionFactory(factory));
        if (credentialsProvider != null) {
            command.setCredentialsProvider(credentialsProvider);
        }
        return command.call();
    }

    private static KeyPair generateKey(String algorithm, int size) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance(algorithm);
        generator.initialize(size);
        return generator.generateKeyPair();
    }

    private Path writeKey(String name, KeyPair keyPair) throws Exception {
        authorizedKeys.add(keyPair.getPublic());
        OpenSSHKeyEncryptionContext context = new OpenSSHKeyEncryptionContext();
        context.setPassword(PASS_PHRASE);
        context.setCipherName("AES");
        context.setCipherMode("CTR");
        context.setCipherType("256");
        Path path = folder.getRoot().toPath().resolve(name);
        try (OutputStream out = Files.newOutputStream(path)) {
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(keyPair, "test", context, out);
        }
        return path;
    }

    private void trust(Path knownHosts, KeyPair key) throws IOException {
        Files.writeString(
                knownHosts, "[127.0.0.1]:" + server.getPort() + " " + PublicKeyEntry.toString(key.getPublic()) + "\n");
    }

    private static final class GitCommand implements Command {
        private final String command;
        private final Repository repository;
        private InputStream in;
        private OutputStream out;
        private OutputStream err;
        private ExitCallback callback;

        private GitCommand(String command, Repository repository) {
            this.command = command;
            this.repository = repository;
        }

        @Override
        public void setInputStream(InputStream in) {
            this.in = in;
        }

        @Override
        public void setOutputStream(OutputStream out) {
            this.out = out;
        }

        @Override
        public void setErrorStream(OutputStream err) {
            this.err = err;
        }

        @Override
        public void setExitCallback(ExitCallback callback) {
            this.callback = callback;
        }

        @Override
        public void start(ChannelSession channel, Environment env) {
            new Thread(this::run).start();
        }

        private void run() {
            int status = 0;
            try {
                if (command.startsWith("git-upload-pack")) {
                    new UploadPack(repository).upload(in, out, err);
                } else {
                    new ReceivePack(repository).receive(in, out, err);
                }
            } catch (Exception ex) {
                status = 1;
            }
            callback.onExit(status);
        }

        @Override
        public void destroy(ChannelSession channel) {}
    }
}
