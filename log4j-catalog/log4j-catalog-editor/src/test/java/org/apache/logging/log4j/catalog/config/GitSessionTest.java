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

import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.logging.log4j.catalog.AuditCatalogEditor;
import org.apache.logging.log4j.catalog.interceptor.LocalRequestFilter;
import org.apache.logging.log4j.catalog.service.CatalogInitializer;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.transport.PacketLineOut;
import org.eclipse.jgit.transport.ReceiveCommand;
import org.eclipse.jgit.transport.ReceivePack;
import org.eclipse.jgit.transport.RefAdvertiser.PacketLineOutRefAdvertiser;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UploadPack;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Runs the editor with a Git repository that requires a user name and password to push.
 */
public class GitSessionTest {
    private static final String USER = "tester";
    private static final String PASSWORD = "p=ss word";
    private static final String CATALOG = "{\"products\":[],\"categories\":[],\"events\":[],\"attributes\":["
            + "{\"name\":\"original\",\"displayName\":\"O\",\"description\":\"d\",\"dataType\":\"STRING\","
            + "\"constraints\":[{\"constraintType\":{\"name\":\"minLength\"},\"value\":\"3\"}]}]}";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Tomcat server;
    private Git origin;
    private File clone;
    private volatile boolean rejectPush;
    private ConfigurableApplicationContext context;
    private MockMvc mockMvc;

    @Before
    public void setUp() throws Exception {
        File directory = folder.newFolder("origin");
        clone = new File(folder.getRoot(), "clone");
        origin = Git.init().setDirectory(directory).setInitialBranch("main").call();
        Files.writeString(directory.toPath().resolve("catalog.json"), CATALOG);
        origin.add().addFilepattern("catalog.json").call();
        origin.commit().setMessage("Initial").setSign(false).call();
        server = new Tomcat();
        server.setBaseDir(folder.newFolder("tomcat").getPath());
        server.setHostname("127.0.0.1");
        server.setPort(0);
        server.getConnector();
        Context servletContext = server.addContext("", null);
        Tomcat.addServlet(servletContext, "git", new GitServlet());
        servletContext.addServletMappingDecoded("/repo/*", "git");
        server.start();
    }

    @After
    public void tearDown() throws Exception {
        if (context != null) {
            context.close();
        }
        server.stop();
        server.destroy();
        origin.close();
    }

    @Test
    public void testLoginIsRequired() throws Exception {
        start();
        mockMvc.perform(get("/products")).andExpect(redirectedUrl("/login"));
        mockMvc.perform(post("/api/attributes/list")).andExpect(status().isUnauthorized());
        // Saving now would replace the catalog with an empty one.
        mockMvc.perform(post("/catalog")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/login")).andExpect(status().isOk());

        mockMvc.perform(post("/login").param("userName", USER).param("password", "wrong"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/products")).andExpect(redirectedUrl("/login"));

        mockMvc.perform(post("/login").param("userName", USER).param("password", PASSWORD))
                .andExpect(redirectedUrl("/"));
        mockMvc.perform(get("/products")).andExpect(status().isOk());
        assertCatalogIsLoadedOnce();
    }

    @Test
    public void testLoginAgainKeepsChanges() throws Exception {
        start("--gitUserName=" + USER, "--gitPassword=" + PASSWORD);
        assertCatalogIsLoadedOnce();
        addAttribute("added");
        mockMvc.perform(post("/login").param("userName", USER).param("password", PASSWORD))
                .andExpect(redirectedUrl("/"));
        disableSigning();
        mockMvc.perform(post("/catalog")).andExpect(status().isNoContent());
        String saved = originCatalog();
        assertTrue(saved, saved.contains("added") && saved.contains("original"));
    }

    @Test
    public void testSavedCatalogCanBeOpened() throws Exception {
        String[] credentials = {"--gitUserName=" + USER, "--gitPassword=" + PASSWORD};
        start(credentials);
        addAttribute("second");
        disableSigning();
        mockMvc.perform(post("/catalog")).andExpect(status().isNoContent());
        context.close();
        // The order of the ids must not matter.
        String saved = originCatalog();
        assertTrue(saved, saved.contains("\"id\" : 1,") && saved.contains("\"id\" : 2,"));
        String swapped = saved.replace("\"id\" : 1,", "\"id\" : 9,")
                .replace("\"id\" : 2,", "\"id\" : 1,")
                .replace("\"id\" : 9,", "\"id\" : 2,");
        Files.writeString(clone.toPath().resolve("catalog.json"), swapped);
        try (Git git = Git.open(clone)) {
            git.commit().setAll(true).setMessage("Swap").call();
        }
        start(credentials);
        assertCatalogIsLoadedOnce();
        mockMvc.perform(post("/catalog")).andExpect(status().isNoContent());
        String result = originCatalog();
        for (String expected : new String[] {"\"original\"", "\"second\"", "\"minLength\""}) {
            assertEquals(result, 2, result.split(expected, -1).length);
        }
    }

    @Test
    public void testRejectedPushIsReported() throws Exception {
        start("--gitUserName=" + USER, "--gitPassword=" + PASSWORD);
        disableSigning();
        rejectPush = true;
        addAttribute("added");
        mockMvc.perform(post("/catalog"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(containsString("protected")));
        assertFalse(originCatalog().contains("added"));
    }

    @Test
    public void testOtherSitesAreRejected() throws Exception {
        start("--gitUserName=" + USER, "--gitPassword=" + PASSWORD);
        mockMvc.perform(post("/catalog").header("Host", "localhost:8080").header("Origin", "https://example.com"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/catalog").header("Host", "localhost:8080").header("Origin", "null"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/products").with(request -> {
                    request.setServerName("rebound.example.com");
                    return request;
                }))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/attributes/list")
                        .header("Host", "localhost:8080")
                        .header("Origin", "http://localhost:8080"))
                .andExpect(status().isOk());
    }

    @Test
    public void testOtherMachinesAreRejected() throws Exception {
        start("--gitUserName=" + USER, "--gitPassword=" + PASSWORD);
        for (String address : new String[] {"192.0.2.1", "2001:db8::1"}) {
            mockMvc.perform(get("/products").with(request -> {
                        request.setRemoteAddr(address);
                        request.setLocalAddr("192.0.2.2");
                        return request;
                    }))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/products").with(request -> {
                    request.setRemoteAddr("0:0:0:0:0:0:0:1");
                    return request;
                }))
                .andExpect(status().isOk());
    }

    @Test
    public void testCatalogCanBeLoadedIntoExistingDatabase() throws Exception {
        start("--gitUserName=" + USER, "--gitPassword=" + PASSWORD);
        context.getBean(CatalogInitializer.class).initialize();
        assertCatalogIsLoadedOnce();
    }

    @Test
    public void testApiDocsDoNotRequireToken() throws Exception {
        start("--gitUserName=" + USER, "--gitPassword=" + PASSWORD);
        String docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(docs, docs.contains("Catalog Service"));
        assertFalse(docs, docs.contains("api_key"));
    }

    @Test
    public void testCredentialHelper() throws Exception {
        File config = folder.newFile("gitconfig");
        File store = new File(folder.getRoot(), "credentials");
        Files.writeString(config.toPath(), "[credential]\n\thelper = store --file='" + store + "'\n");
        GitCredentialHelper helper = new GitCredentialHelper(
                true, Map.of("GIT_CONFIG_GLOBAL", config.getPath(), "GIT_CONFIG_NOSYSTEM", "1"));
        URIish uri = new URIish(uri());
        assertEquals(Optional.empty(), helper.find(uri, null));
        GitCredentials credentials = new GitCredentials(USER, PASSWORD);
        helper.save(uri, credentials);
        assertEquals(Optional.of(credentials), helper.find(uri, null));
        assertEquals(Optional.of(credentials), helper.find(uri, USER));
        assertEquals(Optional.empty(), helper.find(uri, "other"));
        assertFalse(credentials.toString().contains(PASSWORD));
    }

    private void start(String... args) {
        String[] common = {
            "--remoteRepoUrl=" + uri(),
            "--remoteRepoCatalogPath=catalog.json",
            "--localRepoUrl=" + clone,
            "--useGitCredentialHelper=false",
            "--openBrowser=false",
            "--server.port=0"
        };
        String[] all = new String[common.length + args.length];
        System.arraycopy(common, 0, all, 0, common.length);
        System.arraycopy(args, 0, all, common.length, args.length);
        context = new SpringApplicationBuilder(AuditCatalogEditor.class)
                .profiles("eclipseLink")
                .run(all);
        mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                .addFilters(context.getBean(LocalRequestFilter.class))
                .build();
    }

    private String uri() {
        return "http://127.0.0.1:" + server.getConnector().getLocalPort() + "/repo";
    }

    private void assertCatalogIsLoadedOnce() throws Exception {
        String result = mockMvc.perform(post("/api/attributes/list"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertEquals(result, 2, result.split("\"original\"", -1).length);
    }

    private void addAttribute(String name) throws Exception {
        mockMvc.perform(post("/api/attributes/create")
                        .contentType("application/json")
                        .content("{\"name\":\"" + name + "\",\"displayName\":\"A\",\"description\":\"d\","
                                + "\"dataType\":\"STRING\",\"catalogId\":\"DEFAULT\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("OK")));
    }

    /** The tests must not depend on the signing configuration of the user running them. */
    private void disableSigning() throws IOException {
        try (Git git = Git.open(clone)) {
            StoredConfig config = git.getRepository().getConfig();
            config.setBoolean("commit", null, "gpgSign", false);
            config.save();
        }
    }

    private String originCatalog() throws IOException {
        Repository repository = origin.getRepository();
        return new String(
                repository.open(repository.resolve("main:catalog.json")).getBytes(), StandardCharsets.UTF_8);
    }

    private final class GitServlet extends HttpServlet {
        private static final long serialVersionUID = 1L;

        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
            String expected = "Basic "
                    + Base64.getEncoder().encodeToString((USER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
            if (!expected.equals(request.getHeader("Authorization"))) {
                response.setHeader("WWW-Authenticate", "Basic realm=\"git\"");
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            String path = request.getRequestURI();
            String query = request.getQueryString();
            boolean push = path.endsWith("receive-pack") || (query != null && query.endsWith("receive-pack"));
            String service = push ? "git-receive-pack" : "git-upload-pack";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            String type;
            if (path.endsWith("/info/refs")) {
                type = "advertisement";
                PacketLineOut packets = new PacketLineOut(out);
                packets.writeString("# service=" + service + "\n");
                packets.end();
                if (push) {
                    new ReceivePack(origin.getRepository()).sendAdvertisedRefs(new PacketLineOutRefAdvertiser(packets));
                } else {
                    UploadPack pack = new UploadPack(origin.getRepository());
                    pack.setBiDirectionalPipe(false);
                    pack.sendAdvertisedRefs(new PacketLineOutRefAdvertiser(packets));
                }
            } else {
                type = "result";
                InputStream in = request.getInputStream();
                if ("gzip".equals(request.getHeader("Content-Encoding"))) {
                    in = new GZIPInputStream(in);
                }
                if (push) {
                    ReceivePack pack = new ReceivePack(origin.getRepository());
                    pack.setBiDirectionalPipe(false);
                    pack.setPreReceiveHook((receivePack, commands) -> {
                        if (rejectPush) {
                            commands.forEach(command ->
                                    command.setResult(ReceiveCommand.Result.REJECTED_OTHER_REASON, "protected"));
                        }
                    });
                    pack.receive(in, out, null);
                } else {
                    UploadPack pack = new UploadPack(origin.getRepository());
                    pack.setBiDirectionalPipe(false);
                    pack.upload(in, out, null);
                }
            }
            response.setContentType("application/x-" + service + "-" + type);
            response.getOutputStream().write(out.toByteArray());
        }
    }
}
