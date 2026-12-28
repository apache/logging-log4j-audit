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

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.catalog.api.CatalogData;
import org.apache.logging.log4j.catalog.api.dao.AbstractCatalogReader;
import org.apache.logging.log4j.catalog.api.dao.CatalogDao;
import org.apache.logging.log4j.catalog.api.exception.CatalogModificationException;
import org.apache.logging.log4j.catalog.api.exception.CatalogNotFoundException;
import org.apache.logging.log4j.catalog.api.exception.CatalogReadException;
import org.apache.logging.log4j.catalog.api.util.CatalogEventFilter;
import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.PullCommand;
import org.eclipse.jgit.api.PushCommand;
import org.eclipse.jgit.api.TransportConfigCallback;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.internal.storage.file.FileRepository;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RemoteRefUpdate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.ser.std.SimpleFilterProvider;

@SuppressFBWarnings({"EI_EXPOSE_REP", "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE"})
public class GitCatalogDao extends AbstractCatalogReader implements CatalogDao {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final String DEFAULT_CATALOG_PATH = "src/main/resources/catalog.json";

    static {
        GpgProgramSigner.register();
    }

    private final JsonMapper mapper;

    private CredentialsProvider credentialsProvider = null;
    private TransportConfigCallback transportConfigCallback = null;
    private String remoteRepoUri = null;
    private String localRepoPath = null;
    private String catalogPath = DEFAULT_CATALOG_PATH;
    private String branch = null;

    private Repository localRepo = null;
    private Git git = null;
    private File catalogFile = null;

    public GitCatalogDao() {
        SimpleFilterProvider filterProvider = new SimpleFilterProvider();
        filterProvider.addFilter("catalogEvent", new CatalogEventFilter());
        mapper = JsonMapper.builderWithJackson2Defaults()
                .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
                .enable(SerializationFeature.INDENT_OUTPUT)
                .filterProvider(filterProvider)
                .build();
    }

    public synchronized CredentialsProvider getCredentialsProvider() {
        return credentialsProvider;
    }

    public synchronized void setCredentialsProvider(CredentialsProvider credentialsProvider) {
        this.credentialsProvider = credentialsProvider;
    }

    public synchronized TransportConfigCallback getTransportConfigCallback() {
        return transportConfigCallback;
    }

    public synchronized void setTransportConfigCallback(TransportConfigCallback transportConfigCallback) {
        this.transportConfigCallback = transportConfigCallback;
    }

    public synchronized String getRemoteRepoUri() {
        return remoteRepoUri;
    }

    public synchronized void setRemoteRepoUri(String remoteRepoUri) {
        this.remoteRepoUri = remoteRepoUri;
    }

    public synchronized String getLocalRepoPath() {
        return localRepoPath;
    }

    public synchronized void setLocalRepoPath(String localRepoPath) {
        this.localRepoPath = localRepoPath;
    }

    public synchronized String getCatalogPath() {
        return catalogPath;
    }

    public synchronized void setCatalogPath(String catalogPath) {
        this.catalogPath = catalogPath;
    }

    public synchronized String getBranch() {
        return branch;
    }

    public synchronized void setBranch(String branch) {
        this.branch = branch;
    }

    @Override
    public synchronized LocalDateTime getLastUpdated() {
        if (localRepo == null) {
            updateRepo();
        }
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(catalogFile.lastModified()), ZoneId.systemDefault());
    }

    @Override
    public synchronized CatalogData read() {
        updateRepo();
        if (catalogFile == null) {
            throw new CatalogNotFoundException();
        }

        if (!catalogFile.exists() || !catalogFile.canRead()) {
            throw new CatalogReadException("Catalog " + catalogFile.getAbsolutePath() + " is not readable.");
        }

        try {
            catalogData = mapper.readValue(catalogFile, CatalogData.class);
            return catalogData;
        } catch (JacksonException ex) {
            throw new CatalogReadException("Error reading catalog from " + catalogFile.getAbsolutePath(), ex);
        }
    }

    @Override
    public synchronized void write(CatalogData data) {
        File localRepoFile = new File(localRepoPath);
        if (!localRepoFile.exists() || !localRepoFile.canWrite()) {
            throw new CatalogModificationException("Catalog is not writable: " + localRepoFile.getAbsolutePath());
        }

        try (FileWriter writer = new FileWriter(catalogFile, StandardCharsets.UTF_8)) {
            String text = mapper.writeValueAsString(data);
            writer.write(text);
        } catch (IOException | JacksonException ex) {
            throw new CatalogModificationException("Unable to write catalog file.", ex);
        }

        try (Git git = Git.open(localRepoFile)) {
            git.add().addFilepattern(catalogPath).call();
            git.commit().setMessage("Catalog updated").call();
            updateRepo();
            PushCommand pushCommand = git.push();
            if (credentialsProvider != null) {
                pushCommand.setCredentialsProvider(credentialsProvider);
            }
            if (transportConfigCallback != null) {
                pushCommand.setTransportConfigCallback(transportConfigCallback);
            }
            verifyPush(pushCommand.call());
        } catch (GitAPIException | JGitInternalException | IOException ex) {
            throw new CatalogModificationException("Unable to modify catalog", ex);
        }
    }

    private static void verifyPush(Iterable<PushResult> results) {
        for (PushResult result : results) {
            for (RemoteRefUpdate update : result.getRemoteUpdates()) {
                RemoteRefUpdate.Status status = update.getStatus();
                if (status != RemoteRefUpdate.Status.OK && status != RemoteRefUpdate.Status.UP_TO_DATE) {
                    String reason = update.getMessage() == null ? "" : ": " + update.getMessage();
                    throw new CatalogModificationException("The remote repository did not accept the update of "
                            + update.getRemoteName() + " (" + status + ")" + reason);
                }
            }
        }
    }

    @Override
    public String readCatalog() {
        return null;
    }

    private void updateRepo() {

        File localRepoFile = new File(localRepoPath);
        if (!localRepoFile.exists()) {
            LOGGER.debug("local git repo {} does not exist - creating it", localRepoPath);
            localRepoFile.getParentFile().mkdirs();
            CloneCommand cloneCommand =
                    Git.cloneRepository().setURI(remoteRepoUri).setDirectory(localRepoFile);
            if (branch != null) {
                cloneCommand.setBranch(branch);
            }
            if (credentialsProvider != null) {
                cloneCommand.setCredentialsProvider(credentialsProvider);
            }
            if (transportConfigCallback != null) {
                cloneCommand.setTransportConfigCallback(transportConfigCallback);
            }
            try (Git git = cloneCommand.call()) {
                catalogFile = new File(localRepoFile, catalogPath);
            } catch (Exception ex) {
                throw new CatalogNotFoundException(
                        "Unable to clone remote catalog at " + remoteRepoUri + " to " + localRepoPath, ex);
            }
        } else {
            try {
                LOGGER.debug("local git repo {} exists - updating", localRepoPath);
                localRepo = new FileRepository(localRepoPath + "/.git");
                catalogFile = new File(localRepoFile, catalogPath);
                git = new Git(localRepo);
                PullCommand pullCommand = git.pull();
                try {
                    if (credentialsProvider != null) {
                        pullCommand.setCredentialsProvider(credentialsProvider);
                    }
                    if (transportConfigCallback != null) {
                        pullCommand.setTransportConfigCallback(transportConfigCallback);
                    }
                    pullCommand.call();
                } catch (GitAPIException gitApiException) {
                    LOGGER.error("Exception", gitApiException);
                }
            } catch (Exception exception) {
                throw new CatalogReadException(
                        "Unable to pull remote catalog at " + remoteRepoUri + " to " + localRepoPath, exception);
            }
        }
    }
}
