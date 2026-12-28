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
package org.apache.logging.log4j.audit.service.config;

import java.io.IOException;
import org.apache.logging.log4j.audit.AuditLogger;
import org.apache.logging.log4j.audit.service.catalog.AuditCatalogManager;
import org.apache.logging.log4j.audit.service.catalog.AuditManager;
import org.apache.logging.log4j.audit.service.security.LocalAuthorizationInterceptor;
import org.apache.logging.log4j.audit.util.JsonObjectMapperFactory;
import org.apache.logging.log4j.catalog.api.CatalogReader;
import org.apache.logging.log4j.catalog.api.dao.ClassPathCatalogReader;
import org.apache.logging.log4j.catalog.api.util.CatalogEventFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.ser.std.SimpleFilterProvider;

/**
 * Configures the REST endpoints and the beans they use.
 */
@Configuration
public class WebMvcAppContext implements WebMvcConfigurer {

    private final ConfigurationService configurationService;

    public WebMvcAppContext(ConfigurationService configurationService) {
        this.configurationService = configurationService;
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.withJsonConverter(new JacksonJsonHttpMessageConverter(objectMapper()));
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new LocalAuthorizationInterceptor(configurationService.getAuditServiceAuthToken()))
                .addPathPatterns("/api/**", "/catalog/**", "/event/**");
    }

    private static JsonMapper objectMapper() {
        SimpleFilterProvider filterProvider = new SimpleFilterProvider();
        filterProvider.addFilter("catalogEvent", new CatalogEventFilter());
        return JsonObjectMapperFactory.createMapper()
                .rebuild()
                .filterProvider(filterProvider)
                .build();
    }

    @Bean
    public CatalogReader catalogReader() throws IOException {
        return new ClassPathCatalogReader();
    }

    @Bean
    public AuditManager auditManager(CatalogReader catalogReader) {
        return new AuditCatalogManager(catalogReader);
    }

    @Bean
    public AuditLogger auditLogger(AuditManager auditManager) {
        AuditLogger auditLogger = new AuditLogger();
        auditLogger.setCatalogManager(auditManager);
        return auditLogger;
    }
}
