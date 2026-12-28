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
package org.apache.logging.log4j.catalog.jpa.service;

import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.catalog.api.Attribute;
import org.apache.logging.log4j.catalog.api.CatalogData;
import org.apache.logging.log4j.catalog.api.Category;
import org.apache.logging.log4j.catalog.api.Constraint;
import org.apache.logging.log4j.catalog.api.Event;
import org.apache.logging.log4j.catalog.api.Product;
import org.apache.logging.log4j.catalog.jpa.model.AttributeModel;
import org.apache.logging.log4j.catalog.jpa.model.ConstraintModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Matches a catalog that was saved from another database with the items in this one.
 */
@Component
public class CatalogReconciler {

    @Autowired
    private AttributeService attributeService;

    @Autowired
    private EventService eventService;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private ProductService productService;

    /**
     * Replace the ids in the catalog, which are only valid in the database it was saved from, with the ids of the
     * items in this database that have the same catalog id and name. Items that are not in this database will not
     * have an id.
     * @param catalogData The catalog to update.
     */
    public void reconcile(CatalogData catalogData) {
        catalogData.clearIds();
        if (catalogData.getAttributes() != null) {
            for (Attribute attribute : catalogData.getAttributes()) {
                attributeService
                        .getAttribute(attribute.getCatalogId(), attribute.getName())
                        .ifPresent(model -> reconcile(attribute, model));
            }
        }
        if (catalogData.getEvents() != null) {
            for (Event event : catalogData.getEvents()) {
                eventService
                        .getEvent(event.getCatalogId(), event.getName())
                        .ifPresent(model -> event.setId(model.getId()));
            }
        }
        if (catalogData.getCategories() != null) {
            for (Category category : catalogData.getCategories()) {
                categoryService
                        .getCategory(category.getCatalogId(), category.getName())
                        .ifPresent(model -> category.setId(model.getId()));
            }
        }
        if (catalogData.getProducts() != null) {
            for (Product product : catalogData.getProducts()) {
                productService
                        .getProduct(product.getCatalogId(), product.getName())
                        .ifPresent(model -> product.setId(model.getId()));
            }
        }
    }

    private static void reconcile(Attribute attribute, AttributeModel model) {
        attribute.setId(model.getId());
        if (attribute.getConstraints() == null || model.getConstraints() == null) {
            return;
        }
        List<ConstraintModel> available = new ArrayList<>(model.getConstraints());
        for (Constraint constraint : attribute.getConstraints()) {
            String type = constraint.getConstraintType().getName();
            available.stream()
                    .filter(candidate -> type.equals(candidate.getConstraintType()))
                    .findFirst()
                    .ifPresent(candidate -> {
                        constraint.setId(candidate.getId());
                        available.remove(candidate);
                    });
        }
    }
}
