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

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.logging.log4j.catalog.api.CatalogData;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class GitCatalogDaoTest {
    private static final int THREADS = 4;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test(timeout = 60_000)
    public void testConcurrentUse() throws Exception {
        File directory = folder.newFolder("origin");
        File clone = new File(folder.getRoot(), "clone");
        try (Git origin =
                Git.init().setDirectory(directory).setInitialBranch("main").call()) {
            Files.writeString(directory.toPath().resolve("catalog.json"), "{}");
            origin.add().addFilepattern("catalog.json").call();
            origin.commit().setMessage("Initial").setSign(false).call();
            GitCatalogDao dao = new GitCatalogDao();
            dao.setRemoteRepoUri(directory.toURI().toString());
            dao.setLocalRepoPath(clone.getPath());
            dao.setCatalogPath("catalog.json");
            CatalogData data = dao.read();
            try (Git git = Git.open(clone)) {
                StoredConfig config = git.getRepository().getConfig();
                config.setBoolean("commit", null, "gpgSign", false);
                config.save();
            }
            ExecutorService executor = Executors.newFixedThreadPool(THREADS);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int i = 0; i < THREADS; ++i) {
                    futures.add(executor.submit(() -> dao.write(data)));
                    futures.add(executor.submit(dao::read));
                    futures.add(executor.submit(dao::getLastUpdated));
                }
                for (Future<?> future : futures) {
                    future.get();
                }
            } finally {
                executor.shutdownNow();
            }
            int commits = 0;
            for (RevCommit commit :
                    origin.log().add(origin.getRepository().resolve("main")).call()) {
                commits++;
            }
            assertEquals(THREADS + 1, commits);
        }
    }
}
