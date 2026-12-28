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
package io.micronaut.nats.jetstream;

import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.context.annotation.Secondary;
import io.micronaut.context.exceptions.DisabledBeanException;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.inject.InjectionPoint;
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer;
import io.nats.client.ConsumerContext;
import io.nats.client.OrderedConsumerContext;
import org.jspecify.annotations.Nullable;

/**
 * Creates the consumer contexts of the injection points annotated with {@link JetStreamConsumer}.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Factory
final class ConsumerContextFactory {

    private final ConsumerResolver consumerResolver;

    ConsumerContextFactory(ConsumerResolver consumerResolver) {
        this.consumerResolver = consumerResolver;
    }

    /**
     * @param injectionPoint injection point
     * @return The context of a durable consumer
     */
    @Prototype
    @Secondary
    @JetStreamConsumer("")
    ConsumerContext consumerContext(@Nullable InjectionPoint<?> injectionPoint) {
        return consumerResolver.durableContext(reference(injectionPoint));
    }

    /**
     * @param injectionPoint injection point
     * @return The context of an ordered consumer
     */
    @Prototype
    @Secondary
    @JetStreamConsumer("")
    OrderedConsumerContext orderedConsumerContext(@Nullable InjectionPoint<?> injectionPoint) {
        return consumerResolver.orderedContext(reference(injectionPoint));
    }

    private static ConsumerResolver.Reference reference(@Nullable InjectionPoint<?> injectionPoint) {
        AnnotationMetadata metadata = injectionPoint == null
            ? AnnotationMetadata.EMPTY_METADATA
            : injectionPoint.getAnnotationMetadata();
        return ConsumerResolver.Reference.of(metadata)
            .orElseThrow(() -> new DisabledBeanException("A consumer context needs the name of a consumer"));
    }
}
