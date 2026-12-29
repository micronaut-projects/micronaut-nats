/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.nats.service;

import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.nats.service.annotation.NatsEndpoint;
import io.micronaut.nats.service.annotation.NatsService;
import io.nats.client.Subscription;
import io.nats.service.Endpoint;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

/**
 * What the annotations of a service and of an endpoint method declare about the endpoint.
 *
 * @param name       The name of the endpoint
 * @param subject    The subject of the endpoint
 * @param queueGroup The queue group, {@code null} to subscribe without one
 * @param metadata   The metadata of the endpoint
 * @since 5.2.0
 */
record EndpointDeclaration(String name, String subject, @Nullable String queueGroup, Map<String, String> metadata) {

    private static final String QUEUE_GROUP = "queueGroup";

    private static final String QUEUE_GROUP_DISABLED = "queueGroupDisabled";

    static EndpointDeclaration of(AnnotationValue<NatsService> service, ExecutableMethod<?, ?> method) {
        AnnotationValue<NatsEndpoint> endpoint = method.getAnnotation(NatsEndpoint.class);
        String name = text(endpoint, "name").orElse(method.getMethodName());
        String subject = text(endpoint, "subject").orElseThrow(
            () -> new IllegalArgumentException("The endpoint " + name + " has no subject"));
        if (Arrays.stream(method.getArguments())
                .anyMatch(argument -> Subscription.class.isAssignableFrom(argument.getType()))) {
            throw new IllegalArgumentException(
                "The endpoint " + name + " has a Subscription argument, which an endpoint can not bind");
        }
        return new EndpointDeclaration(name, subject, queueGroup(service, endpoint),
            endpoint.getProperties("metadata"));
    }

    private static @Nullable String queueGroup(AnnotationValue<NatsService> service,
                                               AnnotationValue<NatsEndpoint> endpoint) {
        if (endpoint.booleanValue(QUEUE_GROUP_DISABLED).orElse(false)) {
            return null;
        }
        Optional<String> own = text(endpoint, QUEUE_GROUP);
        if (own.isPresent()) {
            return own.get();
        }
        if (service.booleanValue(QUEUE_GROUP_DISABLED).orElse(false)) {
            return null;
        }
        return text(service, QUEUE_GROUP).orElse(Endpoint.DEFAULT_QGROUP);
    }

    private static Optional<String> text(AnnotationValue<? extends Annotation> annotation, String member) {
        return annotation.stringValue(member).filter(StringUtils::hasText);
    }
}
