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
import io.micronaut.context.env.Environment;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig.JetStreamConfiguration.StreamConfiguration;
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.OrderedConsumerConfiguration;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The consumers declared for the NATS connections, by the configuration and by {@link ConsumerConfiguration} beans
 * annotated with {@link JetStreamConsumer}.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
final class DeclaredConsumers {

    private final BeanContext beanContext;
    private final Environment environment;
    private final ConsumerEntries consumerEntries;

    DeclaredConsumers(BeanContext beanContext, Environment environment, ConsumerEntries consumerEntries) {
        this.beanContext = beanContext;
        this.environment = environment;
        this.consumerEntries = consumerEntries;
    }

    /**
     * Found without creating a configuration bean, so that the configuration of a connection without declared
     * consumers is not resolved at startup.
     *
     * @return The names of the connections which have declared consumers
     */
    Set<String> connections() {
        Set<String> connections = new LinkedHashSet<>();
        environment.getPropertyEntries(NatsConnectionFactoryConfig.PREFIX).stream()
            .filter(this::hasConfiguredConsumers)
            .forEach(connections::add);
        beanDefinitions().forEach(definition -> connections.add(connectionOf(definition)));
        return connections;
    }

    /**
     * @param connection The name of the connection
     * @return The configuration of the connection, which has JetStream
     */
    NatsConnectionFactoryConfig jetStreamConfiguration(String connection) {
        consumerEntries.requireNoIndexedLists(connection);
        consumerEntries.requireNoAmbiguousVariables(connection);
        return beanContext.findBean(NatsConnectionFactoryConfig.class, Qualifiers.byName(connection))
            .filter(config -> config.getJetstream() != null)
            .orElseThrow(() -> new ConfigurationException("A consumer refers to the NATS connection '" + connection
                + "', which is not configured with JetStream, see " + NatsConnectionFactoryConfig.PREFIX + "."
                + connection + ".jetstream"));
    }

    /**
     * Binds the configuration of every connection with declared consumers first, so that a value which can not be
     * bound, or an environment variable which is rejected, leaves the consumers of all connections untouched.
     *
     * @param config The configuration of a connection
     * @return The consumers declared for the connection
     */
    List<DeclaredConsumer> of(NatsConnectionFactoryConfig config) {
        String connection = config.getName();
        connections().forEach(this::jetStreamConfiguration);
        Map<String, DeclaredConsumer> consumers = new LinkedHashMap<>();
        for (StreamConfiguration stream : Objects.requireNonNull(config.getJetstream()).getStreams()) {
            for (StreamConfiguration.ConsumerConfiguration consumer : consumerEntries.declared(connection, stream)) {
                add(consumers, connection, fromConfiguration(connection, stream.getName(), consumer));
            }
        }
        for (BeanDefinition<ConsumerConfiguration> definition : beanDefinitions()) {
            if (connectionOf(definition).equals(connection)) {
                add(consumers, connection, fromBean(connection, definition));
            }
        }
        return List.copyOf(consumers.values());
    }

    static String describe(String connection, String stream, String name) {
        return "consumer '" + name + "' of stream '" + stream + "' on connection '" + connection + "'";
    }

    private boolean hasConfiguredConsumers(String connection) {
        String streams = NatsConnectionFactoryConfig.PREFIX + "." + connection + ".jetstream.streams";
        return environment.getPropertyEntries(streams).stream()
            .anyMatch(stream -> environment.containsProperties(streams + "." + stream + ".consumers"));
    }

    private List<BeanDefinition<ConsumerConfiguration>> beanDefinitions() {
        return beanContext.getBeanDefinitions(ConsumerConfiguration.class).stream()
            .filter(definition -> definition.hasAnnotation(JetStreamConsumer.class))
            .toList();
    }

    private static String connectionOf(BeanDefinition<?> definition) {
        return definition.stringValue(NatsConnection.class, "connection")
            .filter(StringUtils::isNotEmpty)
            .orElse(NatsConnection.DEFAULT_CONNECTION);
    }

    private static void add(Map<String, DeclaredConsumer> consumers, String connection, DeclaredConsumer consumer) {
        if (consumers.putIfAbsent(consumer.stream() + "/" + consumer.name(), consumer) != null) {
            throw new ConfigurationException("The " + describe(connection, consumer.stream(), consumer.name())
                + " is declared more than once");
        }
    }

    private DeclaredConsumer fromConfiguration(String connection,
                                               String stream,
                                               StreamConfiguration.ConsumerConfiguration consumer) {
        ConsumerConfiguration configuration = consumer.toConsumerConfiguration();
        OrderedConsumerConfiguration ordered = consumer.isOrdered()
            ? toOrdered(describe(connection, stream, consumer.getName()), configuration)
            : null;
        return new DeclaredConsumer(stream, consumer.getName(), consumer.isCreateOrUpdate(), configuration, ordered);
    }

    private DeclaredConsumer fromBean(String connection, BeanDefinition<ConsumerConfiguration> definition) {
        String name = requiredValue(definition, "value");
        String stream = requiredValue(definition, "stream");
        String description = describe(connection, stream, name);
        ConsumerConfiguration bean = beanContext.getBean(definition);
        requireSameName(description, name, bean.getDurable());
        requireSameName(description, name, bean.getName());
        requirePullConsumer(description, bean);
        ConsumerConfiguration configuration = ConsumerConfiguration.builder(bean).durable(name).build();
        return new DeclaredConsumer(stream, name, true, configuration, null);
    }

    private static String requiredValue(BeanDefinition<?> definition, String member) {
        return definition.stringValue(JetStreamConsumer.class, member)
            .filter(value -> !value.isBlank())
            .orElseThrow(() -> new ConfigurationException("@JetStreamConsumer on the ConsumerConfiguration bean of "
                + definition.getDeclaringType().orElse(definition.getBeanType()).getName() + " requires '" + member + "'"));
    }

    private static void requireSameName(String description, String name, String beanName) {
        if (beanName != null && !beanName.equals(name)) {
            throw new ConfigurationException("The ConsumerConfiguration bean of the " + description
                + " has the name '" + beanName + "', which must be '" + name + "' or unset");
        }
    }

    private static void requirePullConsumer(String description, ConsumerConfiguration configuration) {
        boolean push = configuration.getDeliverSubject() != null
            || configuration.getDeliverGroup() != null
            || configuration.getIdleHeartbeat() != null
            || configuration.flowControlWasSet()
            || configuration.rateLimitWasSet();
        if (push) {
            throw new ConfigurationException("The " + description + " has settings of a push consumer, "
                + "which are not supported");
        }
    }

    private static OrderedConsumerConfiguration toOrdered(String description, ConsumerConfiguration configuration) {
        List<String> unsupported = unsupportedForOrdered(configuration);
        if (!unsupported.isEmpty()) {
            throw new ConfigurationException("The ordered " + description + " can not be combined with: "
                + String.join(", ", unsupported));
        }
        OrderedConsumerConfiguration ordered = new OrderedConsumerConfiguration();
        if (configuration.getFilterSubjects() != null) {
            ordered.filterSubjects(configuration.getFilterSubjects());
        }
        if (configuration.deliverPolicyWasSet()) {
            ordered.deliverPolicy(configuration.getDeliverPolicy());
        }
        if (configuration.startSeqWasSet()) {
            ordered.startSequence(configuration.getStartSequence());
        }
        if (configuration.getStartTime() != null) {
            ordered.startTime(configuration.getStartTime());
        }
        if (configuration.replayPolicyWasSet()) {
            ordered.replayPolicy(configuration.getReplayPolicy());
        }
        if (configuration.headersOnlyWasSet()) {
            ordered.headersOnly(configuration.isHeadersOnly());
        }
        return ordered;
    }

    private static List<String> unsupportedForOrdered(ConsumerConfiguration configuration) {
        Map<String, Boolean> settings = new LinkedHashMap<>();
        settings.put("ack-policy", configuration.ackPolicyWasSet());
        settings.put("ack-wait", Objects.nonNull(configuration.getAckWait()));
        settings.put("backoff", configuration.backoffWasSet());
        settings.put("sample-frequency", Objects.nonNull(configuration.getSampleFrequency()));
        settings.put("max-deliver", configuration.maxDeliverWasSet());
        settings.put("max-ack-pending", configuration.maxAckPendingWasSet());
        settings.put("description", Objects.nonNull(configuration.getDescription()));
        settings.put("metadata", configuration.metadataWasSet());
        settings.put("num-replicas", configuration.numReplicasWasSet());
        settings.put("mem-storage", configuration.memStorageWasSet());
        settings.put("inactive-threshold", Objects.nonNull(configuration.getInactiveThreshold()));
        settings.put("max-expires", Objects.nonNull(configuration.getMaxExpires()));
        settings.put("max-pull-waiting", configuration.maxPullWaitingWasSet());
        settings.put("max-batch", configuration.maxBatchWasSet());
        settings.put("max-bytes", configuration.maxBytesWasSet());
        settings.put("pause-until", Objects.nonNull(configuration.getPauseUntil()));
        settings.put("priority-groups", Objects.nonNull(configuration.getPriorityGroups()));
        settings.put("priority-policy", configuration.priorityPolicyWasSet());
        settings.put("priority-timeout", configuration.priorityTimeoutWasSet());
        List<String> unsupported = new ArrayList<>();
        settings.forEach((setting, set) -> {
            if (Boolean.TRUE.equals(set)) {
                unsupported.add(setting);
            }
        });
        return unsupported;
    }
}
