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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.sshd.JGitKeyCache;
import org.eclipse.jgit.transport.sshd.KeyPasswordProvider;
import org.eclipse.jgit.transport.sshd.SshdSessionFactory;
import org.eclipse.jgit.transport.sshd.SshdSessionFactoryBuilder;
import org.eclipse.jgit.util.FS;

/**
 * Creates the Apache Mina SSHD session factory used to access the remote Git repository.
 */
final class GitSshSessionFactory {
    private static final String PUBLIC_KEY = "publickey";

    private GitSshSessionFactory() {}

    /**
     * Create the session factory. The server's host key must be present in the known hosts file.
     * @param privateKey The private key. Takes precedence over privateKeyPath.
     * @param privateKeyPath The location of the private key. If neither key is provided the default identities in the
     *                       user's .ssh directory are used.
     * @param passPhrase The pass phrase for the private key, if it has one.
     * @param knownHostsPath The known hosts file. If not provided the one in the user's .ssh directory is used.
     * @return The session factory.
     */
    static SshdSessionFactory create(
            String privateKey, String privateKeyPath, String passPhrase, String knownHostsPath) {
        return create(FS.DETECTED.userHome(), privateKey, privateKeyPath, passPhrase, knownHostsPath);
    }

    static SshdSessionFactory create(
            File home, String privateKey, String privateKeyPath, String passPhrase, String knownHostsPath) {
        SshdSessionFactoryBuilder builder = new SshdSessionFactoryBuilder()
                .setPreferredAuthentications(PUBLIC_KEY)
                .setHomeDirectory(home)
                .setSshDirectory(new File(home, ".ssh"))
                .setKeyPasswordProvider(ignored -> new PassPhraseProvider(passPhrase));
        if (isNotBlank(privateKey) || isNotBlank(privateKeyPath)) {
            List<KeyPair> keyPairs = loadKeyPairs(privateKey, privateKeyPath, passPhrase);
            builder.setDefaultKeysProvider(ignored -> keyPairs);
        }
        if (isNotBlank(knownHostsPath)) {
            List<Path> knownHosts = List.of(Path.of(knownHostsPath));
            builder.setDefaultKnownHostsFiles(ignored -> knownHosts);
        }
        return builder.build(new JGitKeyCache());
    }

    private static List<KeyPair> loadKeyPairs(String privateKey, String privateKeyPath, String passPhrase) {
        String source = isNotBlank(privateKey) ? "the privateKey property" : privateKeyPath;
        List<KeyPair> keyPairs = new ArrayList<>();
        try (InputStream stream = isNotBlank(privateKey)
                ? new ByteArrayInputStream(privateKey.getBytes(StandardCharsets.UTF_8))
                : Files.newInputStream(Path.of(privateKeyPath))) {
            Iterable<KeyPair> loaded = SecurityUtils.loadKeyPairIdentities(
                    null, null, stream, (session, resourceKey, retryIndex) -> passPhrase);
            if (loaded != null) {
                loaded.forEach(keyPairs::add);
            }
        } catch (IOException | GeneralSecurityException ex) {
            throw new IllegalArgumentException("Unable to load the SSH private key from " + source, ex);
        }
        if (keyPairs.isEmpty()) {
            throw new IllegalArgumentException("No supported SSH private key was found in " + source);
        }
        return keyPairs;
    }

    /**
     * Provides the configured pass phrase for the default identities.
     */
    private static final class PassPhraseProvider implements KeyPasswordProvider {
        private final String passPhrase;

        private PassPhraseProvider(String passPhrase) {
            this.passPhrase = passPhrase;
        }

        @Override
        public char[] getPassphrase(URIish uri, int attempt) {
            // The caller clears the array so a new one is required each time.
            return isNotBlank(passPhrase) ? passPhrase.toCharArray() : null;
        }

        @Override
        public void setAttempts(int maxNumberOfAttempts) {
            // The pass phrase is fixed so retrying is pointless.
        }

        @Override
        public boolean keyLoaded(URIish uri, int attempt, Exception error) {
            return false;
        }
    }
}
