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
package org.apache.logging.log4j.catalog.service;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Opens the editor in the user's default browser when the application has started.
 */
@Component
public class BrowserLauncher {
    private static final Logger LOGGER = LogManager.getLogger(BrowserLauncher.class);

    @EventListener
    public void onReady(ApplicationReadyEvent event) {
        Environment environment = event.getApplicationContext().getEnvironment();
        // Not present when running in a servlet container.
        String port = environment.getProperty("local.server.port");
        if (port == null) {
            return;
        }
        String url = getUrl(
                environment.getProperty("server.address", "localhost"),
                port,
                environment.getProperty("server.servlet.context-path", ""));
        System.out.println("The Log4j Catalog Editor is running at " + url);
        if (environment.getProperty("openBrowser", Boolean.class, true)) {
            open(url);
        }
    }

    static String getUrl(String address, String port, String contextPath) {
        // The colons in an IPv6 address can't be told apart from the one before the port without brackets.
        String host = address.indexOf(':') >= 0 && !address.startsWith("[") ? "[" + address + "]" : address;
        return "http://" + host + ":" + port + contextPath + "/";
    }

    private static void open(String url) {
        try {
            new ProcessBuilder(getCommand(System.getProperty("os.name"), url))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException ex) {
            LOGGER.warn("Unable to open a browser. Navigate to {} instead", url, ex);
        }
    }

    static List<String> getCommand(String osName, String url) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.startsWith("mac")) {
            return List.of("open", url);
        }
        if (os.startsWith("windows")) {
            return List.of("rundll32", "url.dll,FileProtocolHandler", url);
        }
        return List.of("xdg-open", url);
    }
}
