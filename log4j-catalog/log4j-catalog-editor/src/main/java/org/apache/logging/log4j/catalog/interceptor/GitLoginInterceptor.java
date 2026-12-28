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
package org.apache.logging.log4j.catalog.interceptor;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.logging.log4j.catalog.config.GitSession;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Sends the user to the login page until the catalog has been loaded. Without this an empty catalog could be saved.
 */
@SuppressFBWarnings("EI_EXPOSE_REP2")
public class GitLoginInterceptor implements HandlerInterceptor {

    private final GitSession gitSession;

    public GitLoginInterceptor(GitSession gitSession) {
        this.gitSession = gitSession;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (gitSession.isReady()) {
            return true;
        }
        if ("GET".equals(request.getMethod()) && !request.getServletPath().startsWith("/api/")) {
            response.sendRedirect(request.getContextPath() + "/login");
        } else {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
        }
        return false;
    }
}
