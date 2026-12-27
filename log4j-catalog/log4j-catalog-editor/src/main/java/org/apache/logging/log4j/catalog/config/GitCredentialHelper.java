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

import static org.apache.commons.lang3.StringUtils.isNotBlank;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.jgit.transport.URIish;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Accesses the credentials the user has already saved for Git by running "git credential", which delegates to the
 * credential helper the user has configured (macOS Keychain, Git Credential Manager, etc.).
 */
@Component
public class GitCredentialHelper {
    private static final Logger LOGGER = LogManager.getLogger(GitCredentialHelper.class);
    // The operating system may ask the user to allow access to the credentials.
    private static final long TIMEOUT_SECONDS = 60;

    private final boolean enabled;
    private final Map<String, String> environment;

    @Autowired
    public GitCredentialHelper(@Value("${useGitCredentialHelper:true}") boolean enabled) {
        this(enabled, Map.of());
    }

    GitCredentialHelper(boolean enabled, Map<String, String> environment) {
        this.enabled = enabled;
        this.environment = Map.copyOf(environment);
    }

    /**
     * Locate saved credentials. The user is never prompted by Git.
     * @param uri The URI of the remote repository.
     * @param userName The user name, or null if any user is acceptable.
     * @return The credentials, if there are any.
     */
    Optional<GitCredentials> find(URIish uri, String userName) {
        String output = run("fill", describe(uri, userName, null));
        if (output == null) {
            return Optional.empty();
        }
        Map<String, String> values = new HashMap<>();
        output.lines().forEach(line -> {
            int index = line.indexOf('=');
            if (index > 0) {
                values.put(line.substring(0, index), line.substring(index + 1));
            }
        });
        String user = values.get("username");
        String password = values.get("password");
        return isNotBlank(user) && isNotBlank(password)
                ? Optional.of(new GitCredentials(user, password))
                : Optional.empty();
    }

    /**
     * Ask Git to save credentials that are known to be valid.
     * @param uri The URI of the remote repository.
     * @param credentials The credentials.
     */
    void save(URIish uri, GitCredentials credentials) {
        run("approve", describe(uri, credentials.userName(), credentials.password()));
    }

    private static String describe(URIish uri, String userName, String password) {
        StringBuilder sb = new StringBuilder();
        append(sb, "protocol", uri.getScheme());
        append(sb, "host", uri.getPort() > 0 ? uri.getHost() + ":" + uri.getPort() : uri.getHost());
        if (uri.getPath() != null) {
            append(sb, "path", uri.getPath().replaceFirst("^/", ""));
        }
        if (isNotBlank(userName)) {
            append(sb, "username", userName);
        }
        if (password != null) {
            append(sb, "password", password);
        }
        return sb.append('\n').toString();
    }

    private static void append(StringBuilder sb, String key, String value) {
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("The Git " + key + " contains an invalid character");
        }
        sb.append(key).append('=').append(value).append('\n');
    }

    private String run(String action, String input) {
        if (!enabled) {
            return null;
        }
        Path output = null;
        try {
            // A file is used so that waiting for the process to complete can time out. Only the user can read it.
            output = Files.createTempFile("catalog-editor", null);
            ProcessBuilder builder = new ProcessBuilder("git", "credential", action)
                    .directory(Path.of(System.getProperty("user.home")).toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectOutput(output.toFile());
            builder.environment().put("GIT_TERMINAL_PROMPT", "0");
            builder.environment().put("GCM_INTERACTIVE", "never");
            builder.environment().put("GIT_ASKPASS", "");
            builder.environment().putAll(environment);
            Process process = builder.start();
            try (OutputStream stream = process.getOutputStream()) {
                stream.write(input.getBytes(StandardCharsets.UTF_8));
            }
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                LOGGER.warn("git credential {} did not complete", action);
                return null;
            }
            return process.exitValue() == 0 ? Files.readString(output) : null;
        } catch (IOException ex) {
            LOGGER.warn("Unable to run git credential {}: {}", action, ex.getMessage());
            return null;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            delete(output);
        }
    }

    private static void delete(Path file) {
        if (file != null) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ex) {
                LOGGER.warn("Unable to delete {}", file, ex);
            }
        }
    }
}
