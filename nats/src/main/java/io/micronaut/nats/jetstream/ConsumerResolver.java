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
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer;
import io.nats.client.BaseConsumerContext;
import io.nats.client.ConsumerContext;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.OrderedConsumerContext;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.OrderedConsumerConfiguration;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Resolves the consumers referred to by {@link JetStreamConsumer}. A consumer is never created here, except for an
 * ordered one, which only exists while it is consumed.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
public final class ConsumerResolver {

    private final BeanContext beanContext;
    private final DeclaredConsumers declaredConsumers;

    ConsumerResolver(BeanContext beanContext, DeclaredConsumers declaredConsumers) {
        this.beanContext = beanContext;
        this.declaredConsumers = declaredConsumers;
    }

    /**
     * @param reference The reference to a durable or ordered consumer
     * @return The consumer
     */
    public ResolvedConsumer resolve(Reference reference) {
        JetStream jetStream = jetStream(reference);
        List<DeclaredConsumer> declared = declared(reference);
        Optional<DeclaredConsumer> consumer = single(reference, declared);
        if (consumer.filter(DeclaredConsumer::isOrdered).isPresent()) {
            DeclaredConsumer ordered = consumer.get();
            return new ResolvedConsumer(reference.connection(), ordered.stream(), reference.name(),
                orderedContext(jetStream, reference, ordered, declared), null);
        }
        String stream = stream(reference, consumer, declared);
        ConsumerContext context = durableContext(jetStream, reference, stream, declared);
        return new ResolvedConsumer(reference.connection(), stream, reference.name(), context,
            context.getCachedConsumerInfo().getConsumerConfiguration());
    }

    ConsumerContext durableContext(Reference reference) {
        JetStream jetStream = jetStream(reference);
        List<DeclaredConsumer> declared = declared(reference);
        Optional<DeclaredConsumer> consumer = single(reference, declared);
        if (consumer.filter(DeclaredConsumer::isOrdered).isPresent()) {
            throw new ConfigurationException("The " + reference.describe(consumer.get().stream())
                + " is ordered, inject an OrderedConsumerContext");
        }
        return durableContext(jetStream, reference, stream(reference, consumer, declared), declared);
    }

    OrderedConsumerContext orderedContext(Reference reference) {
        JetStream jetStream = jetStream(reference);
        List<DeclaredConsumer> declared = declared(reference);
        DeclaredConsumer consumer = single(reference, declared)
            .orElseThrow(() -> orderedNotDeclared(reference, declared));
        if (!consumer.isOrdered()) {
            throw new ConfigurationException("The " + reference.describe(consumer.stream())
                + " is not ordered, inject a ConsumerContext");
        }
        return orderedContext(jetStream, reference, consumer, declared);
    }

    private JetStream jetStream(Reference reference) {
        declaredConsumers.jetStreamConfiguration(reference.connection());
        return beanContext.getBean(JetStream.class, Qualifiers.byName(reference.connection()));
    }

    private List<DeclaredConsumer> declared(Reference reference) {
        return declaredConsumers.of(declaredConsumers.jetStreamConfiguration(reference.connection()));
    }

    private static String stream(Reference reference,
                                 Optional<DeclaredConsumer> consumer,
                                 List<DeclaredConsumer> declared) {
        return consumer.map(DeclaredConsumer::stream)
            .or(() -> Optional.ofNullable(reference.stream()))
            .orElseThrow(() -> notDeclared(reference, declared));
    }

    private static ConsumerContext durableContext(JetStream jetStream,
                                                  Reference reference,
                                                  String stream,
                                                  List<DeclaredConsumer> declared) {
        try {
            return jetStream.getConsumerContext(stream, reference.name());
        } catch (IOException | JetStreamApiException e) {
            throw unavailable(reference, stream, declared,
                ". Consumers are declared under " + consumersPath(reference.connection(), stream), e);
        }
    }

    private static OrderedConsumerContext orderedContext(JetStream jetStream,
                                                         Reference reference,
                                                         DeclaredConsumer consumer,
                                                         List<DeclaredConsumer> declared) {
        OrderedConsumerConfiguration ordered = consumer.ordered();
        try {
            return jetStream.getStreamContext(consumer.stream()).createOrderedConsumer(ordered);
        } catch (IOException | JetStreamApiException e) {
            throw unavailable(reference, consumer.stream(), declared, "", e);
        }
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
            + reference.connection() + "'. Declare it under " + consumersPath(reference.connection(), stream) + hint
            + ". Declared consumers: " + names(declared));
    }

    private static ConfigurationException unavailable(Reference reference,
                                                      String stream,
                                                      List<DeclaredConsumer> declared,
                                                      String hint,
                                                      Exception cause) {
        return new ConfigurationException("Could not get the " + reference.describe(stream) + ": " + cause.getMessage()
            + ". Declared consumers: " + names(declared) + hint, cause);
    }

    private static String consumersPath(String connection, String stream) {
        return NatsConnectionFactoryConfig.PREFIX + "." + connection + ".jetstream.streams." + stream + ".consumers";
    }

    private static List<String> names(List<DeclaredConsumer> declared) {
        return declared.stream()
            .map(consumer -> consumer.stream() + "/" + consumer.name())
            .toList();
    }

    /**
     * A reference to a consumer.
     *
     * @param connection The name of the connection
     * @param stream     The name of the stream, {@code null} if it is not set
     * @param name       The name of the consumer
     */
    public record Reference(String connection, @Nullable String stream, String name) {

        /**
         * @param metadata The metadata of an element annotated with {@link JetStreamConsumer}
         * @return The reference, empty if no consumer is named
         */
        public static Optional<Reference> of(AnnotationMetadata metadata) {
            return metadata.stringValue(JetStreamConsumer.class)
                .filter(StringUtils::isNotEmpty)
                .map(name -> new Reference(
                    metadata.stringValue(NatsConnection.class, "connection")
                        .filter(StringUtils::isNotEmpty)
                        .orElse(NatsConnection.DEFAULT_CONNECTION),
                    metadata.stringValue(JetStreamConsumer.class, "stream")
                        .filter(StringUtils::isNotEmpty)
                        .orElse(null),
                    name));
        }

        boolean matches(DeclaredConsumer consumer) {
            return consumer.name().equals(name) && (stream == null || consumer.stream().equals(stream));
        }

        String describe(String resolvedStream) {
            return DeclaredConsumers.describe(connection, resolvedStream, name);
        }
    }

    /**
     * A consumer on the server.
     *
     * @param connection    The name of the connection
     * @param stream        The name of the stream
     * @param name          The name of the consumer
     * @param context       The context to consume it with
     * @param configuration The configuration on the server, {@code null} for an ordered consumer
     */
    public record ResolvedConsumer(String connection,
                                   String stream,
                                   String name,
                                   BaseConsumerContext context,
                                   @Nullable ConsumerConfiguration configuration) {

        /**
         * @return A description of the consumer for messages
         */
        public String describe() {
            return DeclaredConsumers.describe(connection, stream, name);
        }
    }
}
