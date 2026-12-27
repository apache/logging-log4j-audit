<!-- vim: set syn=markdown : -->
<!--
    Licensed to the Apache Software Foundation (ASF) under one or more
    contributor license agreements.  See the NOTICE file distributed with
    this work for additional information regarding copyright ownership.
    The ASF licenses this file to You under the Apache License, Version 2.0
    (the "License"); you may not use this file except in compliance with
    the License.  You may obtain a copy of the License at

         http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.
-->

# Log4j Audit Service

The Log4j Audit Service is a Spring Boot application that allows remote applications to perform audit logging and
to manage dynamic catalog entries. It is packaged as an executable jar with an embedded web server. The service
requires a `catalog.json` on its class path and does not start without one. Once it is running, navigating to
http://localhost:8080/swagger-ui.html in a web browser will show the REST endpoints that may be accessed.

The catalog can be supplied without rebuilding the service by placing `catalog.json` in a directory, here `config`:

```
java -Dloader.path=config -cp log4j-audit-service.jar org.springframework.boot.loader.launch.PropertiesLauncher
```

## Configuration

Properties may be specified as system properties, environment variables or in a `catalog-config.properties` file on
the class path.

| Property | Description |
| --- | --- |
| auditServiceAuthToken | The value clients must send in the `Authorization` header. The default, `LabAuditService`, is public and must be changed for production use. |
| jdbcUrl, dbUserName, dbPassword | The database for dynamic catalog entries. An in-memory HSQL database is used if jdbcUrl is not specified. |
| spring.profiles.active | The JPA provider, `eclipseLink` (the default) or `hibernate`. |
| server.port | The port to listen on. The default is 8080. |

## Authorization

Requests to `/catalog/**` and `/event/**` must include the token in the `Authorization` header. Requests without
it are rejected with a status of 401.

## Requirements

Log4j Audit Service requires Java 17.
