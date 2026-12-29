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

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.context.annotation.Secondary;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.context.exceptions.DisabledBeanException;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.InjectionPoint;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer;
import io.nats.client.ConsumerContext;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.OrderedConsumerContext;
import io.nats.client.api.OrderedConsumerConfiguration;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Creates the consumer contexts of the injection points annotated with {@link JetStreamConsumer}. A consumer is never
 * created here, except for an ordered one, which only exists while it is consumed.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Factory
final class ConsumerContextFactory {

    private final BeanContext beanContext;
    private final DeclaredConsumers declaredConsumers;

    ConsumerContextFactory(BeanContext beanContext, DeclaredConsumers declaredConsumers) {
        this.beanContext = beanContext;
        this.declaredConsumers = declaredConsumers;
    }

    /**
     * @param injectionPoint injection point
     * @return The context of a durable consumer
     */
    @Prototype
    @Secondary
    @JetStreamConsumer("")
    ConsumerContext consumerContext(@Nullable InjectionPoint<?> injectionPoint) {
        Reference reference = Reference.of(injectionPoint);
        JetStream jetStream = jetStream(reference);
        List<DeclaredConsumer> declared = declared(reference);
        Optional<DeclaredConsumer> consumer = single(reference, declared);
        if (consumer.filter(DeclaredConsumer::isOrdered).isPresent()) {
            throw new ConfigurationException("The " + reference.describe(consumer.get().stream())
                + " is ordered, inject an OrderedConsumerContext");
        }
        String stream = consumer.map(DeclaredConsumer::stream)
            .or(() -> Optional.ofNullable(reference.stream()))
            .orElseThrow(() -> notDeclared(reference, declared));
        try {
            return jetStream.getConsumerContext(stream, reference.name());
        } catch (IOException | JetStreamApiException e) {
            throw unavailable(reference, stream, declared, e);
        }
    }

    /**
     * @param injectionPoint injection point
     * @return The context of an ordered consumer
     */
    @Prototype
    @Secondary
    @JetStreamConsumer("")
    OrderedConsumerContext orderedConsumerContext(@Nullable InjectionPoint<?> injectionPoint) {
        Reference reference = Reference.of(injectionPoint);
        JetStream jetStream = jetStream(reference);
        List<DeclaredConsumer> declared = declared(reference);
        DeclaredConsumer consumer = single(reference, declared)
            .orElseThrow(() -> orderedNotDeclared(reference, declared));
        OrderedConsumerConfiguration ordered = consumer.ordered();
        if (ordered == null) {
            throw new ConfigurationException("The " + reference.describe(consumer.stream())
                + " is not ordered, inject a ConsumerContext");
        }
        try {
            return jetStream.getStreamContext(consumer.stream()).createOrderedConsumer(ordered);
        } catch (IOException | JetStreamApiException e) {
            throw unavailable(reference, consumer.stream(), declared, e);
        }
    }

    private JetStream jetStream(Reference reference) {
        declaredConsumers.jetStreamConfiguration(reference.connection());
        return beanContext.getBean(JetStream.class, Qualifiers.byName(reference.connection()));
    }

    private List<DeclaredConsumer> declared(Reference reference) {
        return declaredConsumers.of(declaredConsumers.jetStreamConfiguration(reference.connection()));
    }

    private static Optional<DeclaredConsumer> single(Reference reference, List<DeclaredConsumer> declared) {
        List<DeclaredConsumer> matches = declared.stream()
            .filter(reference::matches)
            .toList();
        if (matches.size() > 1) {
            throw new ConfigurationException("The consumer '" + reference.name() + "' on connection '"
                + reference.connection() + "' is declared for the streams "
                + matches.stream().map(DeclaredConsumer::stream).toList() + ", set the stream of @JetStreamConsumer");
        }
        return matches.stream().findFirst();
    }

    private static ConfigurationException notDeclared(Reference reference, List<DeclaredConsumer> declared) {
        String hint = reference.stream() == null ? " or set the stream of @JetStreamConsumer to use an existing one" : "";
        return notDeclared("consumer", reference, hint, declared);
    }

    private static ConfigurationException orderedNotDeclared(Reference reference, List<DeclaredConsumer> declared) {
        return notDeclared("ordered consumer", reference, " with `ordered: true`", declared);
    }

    private static ConfigurationException notDeclared(String kind,
                                                      Reference reference,
                                                      String hint,
                                                      List<DeclaredConsumer> declared) {
        String stream = reference.stream() == null ? "<stream>" : reference.stream();
        return new ConfigurationException("The " + kind + " '" + reference.name() + "' is not declared for "
            + (reference.stream() == null ? "a stream" : "the stream '" + reference.stream() + "'") + " on connection '"
            + reference.connection() + "'. Declare it under " + NatsConnectionFactoryConfig.PREFIX + "."
            + reference.connection() + ".jetstream.streams." + stream + ".consumers" + hint
            + ". Declared consumers: " + names(declared));
    }

    private static ConfigurationException unavailable(Reference reference,
                                                      String stream,
                                                      List<DeclaredConsumer> declared,
                                                      Exception cause) {
        return new ConfigurationException("Could not get the " + reference.describe(stream) + ": " + cause.getMessage()
            + ". Declared consumers: " + names(declared), cause);
    }

    private static List<String> names(List<DeclaredConsumer> declared) {
        return declared.stream()
            .map(consumer -> consumer.stream() + "/" + consumer.name())
            .toList();
    }

    private record Reference(String connection, String name, @Nullable String stream) {

        static Reference of(@Nullable InjectionPoint<?> injectionPoint) {
            AnnotationMetadata metadata = injectionPoint == null
                ? AnnotationMetadata.EMPTY_METADATA
                : injectionPoint.getAnnotationMetadata();
            String name = metadata.stringValue(JetStreamConsumer.class)
                .filter(StringUtils::isNotEmpty)
                .orElseThrow(() -> new DisabledBeanException("A consumer context needs the name of a consumer"));
            return new Reference(
                metadata.stringValue(NatsConnection.class, "connection")
                    .filter(StringUtils::isNotEmpty)
                    .orElse(NatsConnection.DEFAULT_CONNECTION),
                name,
                metadata.stringValue(JetStreamConsumer.class, "stream")
                    .filter(StringUtils::isNotEmpty)
                    .orElse(null));
        }

        boolean matches(DeclaredConsumer consumer) {
            return consumer.name().equals(name) && (stream == null || consumer.stream().equals(stream));
        }

        String describe(String resolvedStream) {
            return DeclaredConsumers.describe(connection, resolvedStream, name);
        }
    }
}
