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
        Process process;
        try {
            process = new ProcessBuilder(program, "--status-fd=2", "-bsau", key).start();
        } catch (IOException ex) {
            // The user is shown the innermost message so it has to be complete.
            throw new IOException("The commit must be signed because commit.gpgsign is true, but " + program
                    + " could not be run: " + ex.getMessage());
        }
        IOException writeError = null;
        try (OutputStream stream = process.getOutputStream()) {
            stream.write(data);
        } catch (IOException ex) {
            // gpg exits without reading its input when it can't use the key. Its own message is more useful.
            writeError = ex;
        }
        byte[] signature = process.getInputStream().readAllBytes();
        String status = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        int exitCode;
        try {
            exitCode = process.waitFor();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while signing the commit", ex);
        }
        if (exitCode != 0 || writeError != null || !status.contains("[GNUPG:] SIG_CREATED ")) {
            throw new IOException(program + " could not sign the commit: " + getMessage(status), writeError);
        }
        return new GpgSignature(signature);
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
