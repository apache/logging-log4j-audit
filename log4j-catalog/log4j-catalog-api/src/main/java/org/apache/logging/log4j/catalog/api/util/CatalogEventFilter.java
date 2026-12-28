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
package org.apache.logging.log4j.catalog.api.util;

import static org.apache.logging.log4j.catalog.api.constant.Constants.DEFAULT_CATALOG;

import org.apache.logging.log4j.catalog.api.Event;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ser.PropertyWriter;
import tools.jackson.databind.ser.std.SimpleBeanPropertyFilter;

public class CatalogEventFilter extends SimpleBeanPropertyFilter {

    @Override
    public void serializeAsProperty(
            Object pojo, JsonGenerator jgen, SerializationContext context, PropertyWriter writer) throws Exception {
        if (writer.getName().equals("catalogId") && DEFAULT_CATALOG.equals(((Event) pojo).getCatalogId())) {
            return;
        }
        super.serializeAsProperty(pojo, jgen, context, writer);
    }
}
