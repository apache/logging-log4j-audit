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
package org.apache.logging.log4j.catalog.api.plugins;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.logging.log4j.catalog.api.ConstraintType;
import org.apache.logging.log4j.catalog.api.exception.NameNotFoundException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 *
 */
@SuppressFBWarnings("SE_BAD_FIELD")
public class ConstraintTypeDeserializer extends StdDeserializer<ConstraintType> {

    final ConstraintPlugins plugins = ConstraintPlugins.getInstance();

    public ConstraintTypeDeserializer() {
        this(ConstraintType.class);
    }

    public ConstraintTypeDeserializer(Class<?> vc) {
        super(vc);
    }

    @Override
    public ConstraintType deserialize(JsonParser jp, DeserializationContext ctxt) {
        JsonNode node = ctxt.readTree(jp);
        String name = node.get("name").stringValue();
        ConstraintType type = plugins.findByName(name);
        if (type == null) {
            throw new NameNotFoundException("Unable to locate plugin for constraint type " + name);
        }
        return type;
    }
}
