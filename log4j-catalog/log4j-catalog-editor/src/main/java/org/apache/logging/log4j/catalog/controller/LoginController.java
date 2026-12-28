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
package org.apache.logging.log4j.catalog.controller;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.logging.log4j.catalog.config.GitSession;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Allows the user to sign in to the Git repository.
 */
@Controller
@SuppressFBWarnings("EI_EXPOSE_REP2")
public class LoginController {

    private final GitSession gitSession;

    public LoginController(GitSession gitSession) {
        this.gitSession = gitSession;
    }

    @GetMapping("/login")
    public String showLogin() {
        return gitSession.isLoginSupported() ? "login" : "redirect:/";
    }

    @PostMapping("/login")
    public String login(
            @RequestParam(required = false) String userName,
            @RequestParam(required = false) String password,
            @RequestParam(defaultValue = "false") boolean remember,
            HttpServletResponse response) {
        if (gitSession.login(userName, password, remember)) {
            return "redirect:/";
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        return "login";
    }
}
