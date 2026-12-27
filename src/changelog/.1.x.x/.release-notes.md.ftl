<#--
  ~ Licensed to the Apache Software Foundation (ASF) under one or more
  ~ contributor license agreements.  See the NOTICE file distributed with
  ~ this work for additional information regarding copyright ownership.
  ~ The ASF licenses this file to you under the Apache License, Version 2.0
  ~ (the "License"); you may not use this file except in compliance with
  ~ the License.  You may obtain a copy of the License at
  ~
  ~      http://www.apache.org/licenses/LICENSE-2.0
  ~
  ~ Unless required by applicable law or agreed to in writing, software
  ~ distributed under the License is distributed on an "AS IS" BASIS,
  ~ WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  ~ See the License for the specific language governing permissions and
  ~ limitations under the License.
  -->
# Apache Log4j Audit ${release.version} Release Notes

<#if release.date?has_content>Release date: ${release.date}

</#if>
Apache Log4j Audit is a framework for performing audit logging using a predefined catalog of audit events. It
provides a tool to create and edit audit events. It also provides a REST service to perform the logging so
that non-Java applications can use a common auditing facility.

This release updates Log4j Audit to Spring Boot 4 and Jackson 3, and makes the catalog editor easier to use as a
local application.

Thanks to Andrei Ivanov, Eugene Chan and sullis for contributing to this release.

Apache Log4j Audit ${release.version} requires a minimum of Java 17 to build and run.

<#include "../.changelog.md.ftl">
