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
package org.apache.logging.log4j.audit.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.logging.log4j.audit.service.catalog.AuditCatalogManager;
import org.apache.logging.log4j.catalog.api.Attribute;
import org.apache.logging.log4j.catalog.api.CatalogData;
import org.apache.logging.log4j.catalog.api.Event;
import org.apache.logging.log4j.catalog.api.EventAttribute;
import org.apache.logging.log4j.catalog.api.Versions;
import org.apache.logging.log4j.catalog.api.util.CatalogEventFilter;
import org.apache.logging.log4j.catalog.jpa.model.AttributeModel;
import org.apache.logging.log4j.catalog.jpa.model.CatalogModel;
import org.apache.logging.log4j.catalog.jpa.service.AttributeService;
import org.apache.logging.log4j.catalog.jpa.service.CatalogService;
import org.apache.logging.log4j.catalog.jpa.service.EventService;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.ser.std.SimpleFilterProvider;
import tools.jackson.databind.type.CollectionType;

@RunWith(SpringJUnit4ClassRunner.class)
@SpringBootTest
public class CatalogTest {

    private static final String TOKEN = "LabAuditService";

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private AuditCatalogManager auditManager;

    @Autowired
    private AttributeService attributeService;

    @Autowired
    private EventService eventService;

    @Autowired
    private CatalogService catalogService;

    @Before
    public void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(this.wac).build();
    }

    @Test
    public void testCatalogAPI() throws Exception {

        String result = mockMvc.perform(get("/catalog/TEST/attributes")
                        .header(HttpHeaders.AUTHORIZATION, TOKEN)
                        .accept(Versions.V1_0))
                .andExpect(status().is(HttpStatus.OK.value()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertNotNull("No result returned for TEST catalog", result);
        JsonMapper objectMapper = JsonMapper.builderWithJackson2Defaults().build();
        CollectionType typeReference =
                objectMapper.getTypeFactory().constructCollectionType(List.class, Attribute.class);
        List<Attribute> attributes = objectMapper.readValue(result, typeReference);
        assertNotNull("Result is not a list", attributes);
        assertEquals("Incorrect number of attributes in list", 0, attributes.size());
        result = mockMvc.perform(get("/catalog/DEFAULT/attributes")
                        .header(HttpHeaders.AUTHORIZATION, TOKEN)
                        .accept(Versions.V1_0))
                .andExpect(status().is(HttpStatus.OK.value()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertNotNull("No result returned for DEFAULT catalog", result);

        attributes = objectMapper.readValue(result, typeReference);
        assertNotNull("Result is not a list", attributes);
        assertEquals("Incorrect number of attributes in list", 10, attributes.size());
        result = mockMvc.perform(get("/catalog/DEFAULT/events")
                        .header(HttpHeaders.AUTHORIZATION, TOKEN)
                        .accept(Versions.V1_0))
                .andExpect(status().is(HttpStatus.OK.value()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertNotNull("No result returned for DEFAULT catalog", result);
        typeReference = objectMapper.getTypeFactory().constructCollectionType(List.class, Event.class);
        List<Event> events = objectMapper.readValue(result, typeReference);
        assertNotNull("Result is not a list", events);
        assertEquals("Incorrect number of events in list", 4, events.size());
        Event event = new Event();
        event.setName("createUser");
        event.setDescription("Create a User");
        event.setCatalogId("TEST");
        event.setDisplayName("Create User");
        List<EventAttribute> eventAttributes = new ArrayList<>();
        EventAttribute eventAttribute = new EventAttribute();
        eventAttribute.setName("loginId");
        eventAttribute.setRequired(true);
        eventAttributes.add(eventAttribute);
        eventAttribute = new EventAttribute();
        eventAttribute.setName("userId");
        eventAttribute.setRequired(true);
        eventAttributes.add(eventAttribute);
        event.setAttributes(eventAttributes);
        SimpleFilterProvider filterProvider = new SimpleFilterProvider();
        filterProvider.addFilter("catalogEvent", new CatalogEventFilter());
        JsonMapper mapper = JsonMapper.builder().filterProvider(filterProvider).build();
        String json = mapper.writeValueAsString(event);
        result = mockMvc.perform(post("/catalog/event")
                        .header(HttpHeaders.AUTHORIZATION, TOKEN)
                        .content(json)
                        .accept(Versions.V1_0)
                        .contentType(Versions.V1_0))
                .andExpect(status().is(HttpStatus.CREATED.value()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertNotNull("No content returned from create user", result);
        assertTrue("Missing catalog id", result.contains("\"catalogId\":\"TEST\""));
    }

    @Test
    public void testNewerCatalogUpdatesExistingDatabase() {
        CatalogData data = (CatalogData) ReflectionTestUtils.getField(auditManager, "catalogData");
        // The ids are the ones used by the database of the catalog editor.
        long id = data.getAttributes().size();
        for (Attribute attribute : data.getAttributes()) {
            attribute.setId(id--);
        }
        id = data.getEvents().size();
        for (Event event : data.getEvents()) {
            event.setId(id--);
        }
        Map<Long, String> attributes = getAttributeNames();
        int events = eventService.getEvents("DEFAULT").size();
        CatalogModel model = catalogService.getCatalogModel();
        model.setLastUpdate(new Timestamp(0));
        catalogService.saveCatalog(model);
        auditManager.initialize();
        assertEquals(attributes, getAttributeNames());
        assertEquals(events, eventService.getEvents("DEFAULT").size());
        assertTrue(catalogService.getCatalogModel().getLastUpdate().getTime() > 0);
    }

    private Map<Long, String> getAttributeNames() {
        return attributeService.getAttributes().stream()
                .collect(Collectors.toMap(AttributeModel::getId, AttributeModel::getName));
    }

    @Test
    public void testAuthorizationRequired() throws Exception {
        String body = "{\"eventName\":\"none\"}";
        mockMvc.perform(get("/catalog/DEFAULT/attributes")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/catalog/DEFAULT/attributes").header(HttpHeaders.AUTHORIZATION, "wrong"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/catalog/event").content(body).contentType(Versions.V1_0))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/event/log").content(body).contentType("application/json"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    public void testApiDocsArePublic() throws Exception {
        String docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(docs, docs.contains("Generate an Audit event") && docs.contains("[\"Audit\"]"));
    }

    @Test
    public void testLogEvent() throws Exception {
        String body = "{\"eventName\":\"deposit\",\"requestContextMap\":{\"accountNumber\":\"1\",\"userId\":\"2\","
                + "\"loginId\":\"3\"},\"properties\":{\"account\":\"4\",\"amount\":\"5\"}}";
        mockMvc.perform(post("/event/log")
                        .header(HttpHeaders.AUTHORIZATION, TOKEN)
                        .content(body)
                        .contentType("application/json"))
                .andExpect(status().isOk());
        String auditLog = Files.readString(Paths.get("target/logs/AuditService/audit.log"));
        assertTrue("Audit event was not written by Log4j", auditLog.contains("deposit"));
    }
}
