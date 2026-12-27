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

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.annotation.PostConstruct;
import java.net.URISyntaxException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.catalog.git.dao.GitCatalogDao;
import org.apache.logging.log4j.catalog.service.CatalogInitializer;
import org.eclipse.jgit.api.TransportConfigCallback;
import org.eclipse.jgit.errors.NotSupportedException;
import org.eclipse.jgit.errors.TransportException;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.PushConnection;
import org.eclipse.jgit.transport.SshTransport;
import org.eclipse.jgit.transport.Transport;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.eclipse.jgit.transport.sshd.SshdSessionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The user's access to the remote Git repository. The catalog is loaded once the user is known to be allowed to
 * update the repository. The configured credentials are tried first, then the ones saved on the local machine. If
 * neither can be used the user has to sign in.
 */
@Component("gitSession")
@SuppressFBWarnings("EI_EXPOSE_REP2")
public class GitSession {
    private static final Logger LOGGER = LogManager.getLogger(GitSession.class);
    private static final int TIMEOUT_SECONDS = 30;

    private enum Access {
        PASSWORD,
        SSH,
        NONE
    }

    private final GitCatalogDao catalogDao;
    private final CatalogInitializer catalogInitializer;
    private final GitCredentialHelper credentialHelper;
    private final URIish uri;
    private final Access access;

    @Value("${gitUserName:#{null}}")
    private String gitUserName;

    @Value("${gitPassword:#{null}}")
    private String gitPassword;

    @Value("${gitPassPhrase:#{null}}")
    private String gitPassPhrase;

    @Value("${privateKey:#{null}}")
    private String privateKey;

    @Value("${privateKeyPath:#{null}}")
    private String privateKeyPath;

    @Value("${knownHostsPath:#{null}}")
    private String knownHostsPath;

    private volatile boolean ready;
    private volatile String error;

    public GitSession(
            GitCatalogDao catalogDao, CatalogInitializer catalogInitializer, GitCredentialHelper credentialHelper)
            throws URISyntaxException {
        this.catalogDao = catalogDao;
        this.catalogInitializer = catalogInitializer;
        this.credentialHelper = credentialHelper;
        this.uri = new URIish(catalogDao.getRemoteRepoUri());
        this.access = getAccess(uri);
    }

    private static Access getAccess(URIish uri) {
        String scheme = uri.getScheme();
        if (scheme == null) {
            // Either user@host:path or a local directory.
            return uri.getHost() == null ? Access.NONE : Access.SSH;
        }
        switch (scheme.toLowerCase()) {
            case "http":
            case "https":
                return Access.PASSWORD;
            case "ssh":
            case "ssh+git":
            case "git+ssh":
                return Access.SSH;
            default:
                return Access.NONE;
        }
    }

    @PostConstruct
    synchronized void start() {
        switch (access) {
            case PASSWORD:
                startWithPassword();
                break;
            case SSH:
                connectWithSsh(gitPassPhrase);
                break;
            default:
                loadCatalog();
        }
    }

    private void startWithPassword() {
        if (isNotBlank(gitUserName) && isNotBlank(gitPassword)) {
            if (connect(provider(new GitCredentials(gitUserName, gitPassword)), null)) {
                return;
            }
        }
        String userName = isNotBlank(gitUserName) ? gitUserName : uri.getUser();
        credentialHelper.find(uri, userName).ifPresent(credentials -> connect(provider(credentials), null));
    }

    /**
     * Sign in to the remote repository.
     * @param userName The user name. Not used with SSH.
     * @param secret The password or access token or, with SSH, the pass phrase of the private key.
     * @param remember true if Git should save the credentials. Not used with SSH.
     * @return true if the user can update the repository.
     */
    public synchronized boolean login(String userName, String secret, boolean remember) {
        if (access == Access.SSH) {
            return connectWithSsh(secret);
        }
        if (access == Access.NONE) {
            return ready;
        }
        if (!isNotBlank(userName) || !isNotBlank(secret)) {
            error = "A user name and a password or access token are required.";
            return false;
        }
        GitCredentials credentials = new GitCredentials(userName.trim(), secret);
        if (!connect(provider(credentials), null)) {
            return false;
        }
        if (remember) {
            credentialHelper.save(uri, credentials);
        }
        return true;
    }

    private boolean connectWithSsh(String passPhrase) {
        TransportConfigCallback callback;
        try {
            callback = sshCallback(passPhrase);
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Unable to load the SSH key", ex);
            error = ex.getMessage();
            return false;
        }
        return connect(null, callback);
    }

    private boolean connect(CredentialsProvider provider, TransportConfigCallback callback) {
        try {
            verify(provider, callback);
        } catch (TransportException | NotSupportedException | RuntimeException ex) {
            LOGGER.warn("Unable to sign in to {}", getRepository(), ex);
            error = "Unable to sign in to " + getRepository() + ": " + getReason(ex);
            return false;
        }
        catalogDao.setCredentialsProvider(provider);
        catalogDao.setTransportConfigCallback(callback);
        try {
            loadCatalog();
        } catch (RuntimeException ex) {
            LOGGER.error("Unable to load the catalog from {}", getRepository(), ex);
            error = "Unable to load the catalog from " + getRepository() + ": " + getReason(ex);
            return false;
        }
        return true;
    }

    /**
     * Verify the user is allowed to push. Reading is not sufficient since public repositories allow it to anyone.
     */
    private void verify(CredentialsProvider provider, TransportConfigCallback callback)
            throws TransportException, NotSupportedException {
        try (Transport transport = Transport.open(uri)) {
            transport.setTimeout(TIMEOUT_SECONDS);
            if (provider != null) {
                transport.setCredentialsProvider(provider);
            }
            if (callback != null) {
                callback.configure(transport);
            }
            PushConnection connection = transport.openPush();
            connection.close();
        }
    }

    private void loadCatalog() {
        if (!ready) {
            catalogInitializer.initialize();
            ready = true;
        }
        error = null;
    }

    private TransportConfigCallback sshCallback(String passPhrase) {
        SshdSessionFactory factory =
                GitSshSessionFactory.create(privateKey, privateKeyPath, passPhrase, knownHostsPath);
        return transport -> {
            if (transport instanceof SshTransport) {
                ((SshTransport) transport).setSshSessionFactory(factory);
            }
        };
    }

    private static CredentialsProvider provider(GitCredentials credentials) {
        return new UsernamePasswordCredentialsProvider(credentials.userName(), credentials.password());
    }

    private static String getReason(Throwable throwable) {
        Throwable cause = throwable;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    /**
     * Determine whether the catalog has been loaded.
     * @return true if the catalog can be edited.
     */
    public boolean isReady() {
        return ready;
    }

    public boolean isLoginSupported() {
        return access != Access.NONE;
    }

    public boolean isSsh() {
        return access == Access.SSH;
    }

    public String getUserName() {
        return isNotBlank(gitUserName) ? gitUserName : uri.getUser();
    }

    /**
     * Get the location of the remote repository without any credentials.
     * @return the location of the remote repository.
     */
    public String getRepository() {
        return uri.setPass(null).toString();
    }

    public String getError() {
        return error;
    }
}
