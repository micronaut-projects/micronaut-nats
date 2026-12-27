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

import io.micronaut.context.env.Environment;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.naming.conventions.StringConvention;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig.JetStreamConfiguration.StreamConfiguration;
import jakarta.inject.Singleton;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Tells the consumer entries of a stream which the user declared from those which only come from environment variables.
 * The variable {@code ..._CONSUMERS_ORDER_PROCESSOR_ACK_WAIT} overrides the setting of the consumer
 * {@code order-processor}, and also gives an entry {@code order}, whose only property is the rest of the variable name,
 * {@code processor.ack.wait}.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
final class ConsumerEntries {

    private static final List<String> SETTINGS = List.of(
        "name", "durable", "create-or-update", "ordered", "description", "filter-subject", "filter-subjects",
        "sample-frequency", "metadata", "deliver-policy", "ack-policy", "replay-policy", "priority-policy",
        "priority-groups", "priority-timeout", "ack-wait", "max-expires", "inactive-threshold", "backoff",
        "start-time", "pause-until", "start-sequence", "max-deliver", "max-ack-pending", "max-pull-waiting",
        "max-batch", "max-bytes", "num-replicas", "headers-only", "mem-storage", "deliver-subject", "deliver-group",
        "flow-control", "idle-heartbeat", "rate-limit");

    private static final List<String> SWITCHES = List.of("create-or-update", "ordered", "headers-only", "mem-storage");

    private static final List<String> BOOLEANS = List.of("true", "yes", "y", "on", "false", "no", "n", "off");

    private final Environment environment;

    ConsumerEntries(Environment environment) {
        this.environment = environment;
    }

    /**
     * @param connection The name of the connection
     * @param stream     A stream of the connection
     * @return The consumer entries of the stream which the user declared
     * @throws ConfigurationException if a switch of such an entry is neither true nor false
     */
    List<StreamConfiguration.ConsumerConfiguration> declared(String connection, StreamConfiguration stream) {
        String consumers = NatsConnectionFactoryConfig.PREFIX + "." + connection + ".jetstream.streams."
            + stream.getKey() + ".consumers.";
        List<String> keys = stream.getConsumers().stream()
            .map(StreamConfiguration.ConsumerConfiguration::getKey)
            .toList();
        List<StreamConfiguration.ConsumerConfiguration> declared = stream.getConsumers().stream()
            .filter(consumer -> isDeclared(connection, stream.getName(), consumers, consumer.getKey(), keys))
            .toList();
        declared.forEach(consumer -> requireBooleans(consumers + consumer.getKey()));
        return declared;
    }

    /**
     * The conversion of Micronaut takes every other value for false.
     */
    private void requireBooleans(String entry) {
        for (String setting : SWITCHES) {
            String property = entry + "." + setting;
            environment.getProperty(property, String.class)
                .filter(value -> !BOOLEANS.contains(value.toLowerCase(Locale.ENGLISH)))
                .ifPresent(value -> {
                    throw new ConfigurationException("The value '" + value + "' of " + property
                        + " is not a boolean, use true or false");
                });
        }
    }

    private boolean isDeclared(String connection, String stream, String consumers, String key, List<String> keys) {
        String entry = consumers + key;
        if (environment.containsProperty(entry) || hasSetting(entry)) {
            return true;
        }
        Collection<String> properties = environment.getProperties(entry, StringConvention.HYPHENATED).keySet();
        if (isRestOfOthers(consumers, key, keys, properties)) {
            return false;
        }
        requireNoRestOfUndeclared(connection, stream, consumers, key, keys, properties);
        return true;
    }

    private boolean hasSetting(String entry) {
        return SETTINGS.stream().anyMatch(setting -> environment.containsProperty(entry + "." + setting));
    }

    private boolean isRestOfOthers(String consumers, String key, List<String> keys, Collection<String> properties) {
        return properties.stream().anyMatch(property -> !property.contains("."))
            && properties.stream().allMatch(property -> isRestOfOther(consumers, key, keys, property));
    }

    private boolean isRestOfOther(String consumers, String key, List<String> keys, String property) {
        String joined = key + "-" + hyphenated(property);
        return keys.stream().anyMatch(other -> isSettingOf(consumers, key, other, joined));
    }

    private boolean isSettingOf(String consumers, String key, String other, String property) {
        return other.startsWith(key + "-") && property.startsWith(other + "-")
            && environment.containsProperty(consumers + other + "." + property.substring(other.length() + 1));
    }

    private void requireNoRestOfUndeclared(String connection,
                                           String stream,
                                           String consumers,
                                           String key,
                                           List<String> keys,
                                           Collection<String> properties) {
        boolean nested = properties.stream().anyMatch(property -> property.contains("."));
        if (nested && !environment.containsProperties(consumers + key + ".metadata")) {
            List<String> unexplained = properties.stream()
                .filter(property -> !isRestOfOther(consumers, key, keys, property))
                .map(ConsumerEntries::hyphenated)
                .distinct()
                .toList();
            throw new ConfigurationException("The " + DeclaredConsumers.describe(connection, stream, key)
                + " has no consumer setting, and these properties belong to no other declared consumer: " + unexplained
                + ". A consumer whose key has several words can not be declared by environment variables alone, "
                + "declare it in a configuration file, its settings can then be overridden by environment variables");
        }
    }

    private static String hyphenated(String property) {
        return property.replace('.', '-');
    }
}
