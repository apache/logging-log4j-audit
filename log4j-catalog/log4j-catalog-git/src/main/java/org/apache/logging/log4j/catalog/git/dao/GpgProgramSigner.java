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

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.eclipse.jgit.lib.GpgConfig;
import org.eclipse.jgit.lib.GpgSignature;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.Signer;
import org.eclipse.jgit.lib.Signers;
import org.eclipse.jgit.transport.CredentialsProvider;

/**
 * Signs commits by running the user's gpg program, as Git does. JGit only uses it when commit.gpgsign is true.
 * The gpg agent asks the user for the pass phrase if it is needed.
 */
final class GpgProgramSigner implements Signer {
    private static final String DEFAULT_PROGRAM = "gpg";
    // Leaves the user time to enter the pass phrase.
    private static final long DEFAULT_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(5);

    private final long timeoutMillis;

    GpgProgramSigner() {
        this(DEFAULT_TIMEOUT_MILLIS);
    }

    GpgProgramSigner(long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * Use this signer unless another one is available.
     */
    static void register() {
        if (Signers.get(GpgConfig.GpgFormat.OPENPGP) == null) {
            Signers.set(GpgConfig.GpgFormat.OPENPGP, new GpgProgramSigner());
        }
    }

    @Override
    public GpgSignature sign(
            Repository repository,
            GpgConfig config,
            byte[] data,
            PersonIdent committer,
            String signingKey,
            CredentialsProvider credentialsProvider)
            throws IOException {
        String program = isBlank(config.getProgram()) ? DEFAULT_PROGRAM : config.getProgram();
        String key = isBlank(signingKey) ? config.getSigningKey() : signingKey;
        if (isBlank(key)) {
            key = committer.getName() + " <" + committer.getEmailAddress() + ">";
        }
        Process process = start(program, key);
        // The streams must be processed concurrently since gpg stops when the buffer of any of them is full.
        CompletableFuture<byte[]> output = start(() -> process.getInputStream().readAllBytes());
        CompletableFuture<byte[]> errors = start(() -> process.getErrorStream().readAllBytes());
        CompletableFuture<IOException> input = start(() -> write(process, data));
        byte[] signature;
        String status;
        IOException writeError;
        int exitCode;
        try {
            CompletableFuture.allOf(output, errors, input).get(timeoutMillis, TimeUnit.MILLISECONDS);
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                throw new TimeoutException();
            }
            signature = output.join();
            status = new String(errors.join(), StandardCharsets.UTF_8);
            writeError = input.join();
            exitCode = process.exitValue();
        } catch (TimeoutException ex) {
            throw new IOException("The commit was not signed because " + program + " did not complete within "
                    + TimeUnit.MILLISECONDS.toSeconds(timeoutMillis) + " seconds");
        } catch (ExecutionException ex) {
            throw new IOException("Unable to read the output of " + program, ex.getCause());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while signing the commit", ex);
        } finally {
            // Does nothing if the process has completed.
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
        if (exitCode != 0 || writeError != null || !status.contains("[GNUPG:] SIG_CREATED ")) {
            throw new IOException(program + " could not sign the commit: " + getMessage(status), writeError);
        }
        return new GpgSignature(signature);
    }

    private static Process start(String program, String key) throws IOException {
        try {
            return new ProcessBuilder(program, "--status-fd=2", "-bsau", key).start();
        } catch (IOException ex) {
            // The user is shown the innermost message so it has to be complete.
            throw new IOException("The commit must be signed because commit.gpgsign is true, but " + program
                    + " could not be run: " + ex.getMessage());
        }
    }

    private static IOException write(Process process, byte[] data) {
        try (OutputStream stream = process.getOutputStream()) {
            stream.write(data);
            return null;
        } catch (IOException ex) {
            // gpg exits without reading its input when it can't use the key. Its own message is more useful.
            return ex;
        }
    }

    private static <T> CompletableFuture<T> start(Callable<T> task) {
        CompletableFuture<T> future = new CompletableFuture<>();
        Thread thread = new Thread(
                () -> {
                    try {
                        future.complete(task.call());
                    } catch (Exception ex) {
                        future.completeExceptionally(ex);
                    }
                },
                "gpg-signer");
        thread.setDaemon(true);
        thread.start();
        return future;
    }

    private static String getMessage(String status) {
        StringBuilder sb = new StringBuilder();
        status.lines()
                .filter(line -> !line.startsWith("[GNUPG:]") && !line.isBlank())
                .forEach(line -> sb.append(sb.length() > 0 ? "; " : "").append(line.trim()));
        return sb.length() > 0 ? sb.toString() : "no reason was given";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Override
    public boolean canLocateSigningKey(
            Repository repository,
            GpgConfig config,
            PersonIdent committer,
            String signingKey,
            CredentialsProvider credentialsProvider) {
        // gpg reports a missing key when signing.
        return true;
    }
}
