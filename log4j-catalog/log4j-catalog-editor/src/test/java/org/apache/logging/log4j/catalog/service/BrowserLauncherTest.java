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

import static org.junit.Assert.assertEquals;

import java.util.List;
import org.junit.Test;

public class BrowserLauncherTest {
    private static final String URL = "http://127.0.0.1:8080/";

    @Test
    public void testUrl() {
        assertEquals("http://localhost:8080/", BrowserLauncher.getUrl("localhost", "8080", ""));
        assertEquals("http://127.0.0.1:8080/editor/", BrowserLauncher.getUrl("127.0.0.1", "8080", "/editor"));
        assertEquals("http://[::1]:8080/", BrowserLauncher.getUrl("::1", "8080", ""));
        assertEquals("http://[::1]:8080/", BrowserLauncher.getUrl("[::1]", "8080", ""));
    }

    @Test
    public void testCommands() {
        assertEquals(List.of("open", URL), BrowserLauncher.getCommand("Mac OS X", URL));
        assertEquals(
                List.of("rundll32", "url.dll,FileProtocolHandler", URL), BrowserLauncher.getCommand("Windows 11", URL));
        assertEquals(List.of("xdg-open", URL), BrowserLauncher.getCommand("Linux", URL));
    }
}
