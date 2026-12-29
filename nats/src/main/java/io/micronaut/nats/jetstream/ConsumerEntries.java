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
import io.micronaut.context.env.PropertySource;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.naming.conventions.StringConvention;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig.JetStreamConfiguration.StreamConfiguration;
import jakarta.inject.Singleton;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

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

    private static final Pattern INDEXED_LIST = Pattern.compile("(filter-subjects|backoff|priority-groups)-\\d+-?");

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
     * An environment variable such as {@code ..._FILTER_SUBJECTS_0} gives a property {@code filter-subjects.0}, which
     * is not an element of the list. It is ignored when the list is also set otherwise. Looks at the properties only,
     * to be called before the configuration of the connection is created.
     *
     * @param connection The name of the connection
     * @throws ConfigurationException if a list setting of a consumer of the connection has an indexed property
     */
    void requireNoIndexedLists(String connection) {
        String streams = NatsConnectionFactoryConfig.PREFIX + "." + connection + ".jetstream.streams";
        for (String stream : environment.getPropertyEntries(streams)) {
            String consumers = streams + "." + stream + ".consumers";
            for (String consumer : environment.getPropertyEntries(consumers)) {
                requireNoIndexedList(connection, stream, consumer, consumers + "." + consumer);
            }
        }
    }

    /**
     * The variable {@code ..._CONSUMERS_ORDER_METADATA_ACK_WAIT} sets the {@code ack-wait} of the consumer
     * {@code order-metadata}, and also the metadata {@code ack-wait} of the consumer {@code order}. Looks at the
     * properties only, to be called before the configuration of the connection is created.
     *
     * @param connection The name of the connection
     * @throws ConfigurationException if an environment variable is a setting of several declared consumers
     */
    void requireNoAmbiguousVariables(String connection) {
        String streams = NatsConnectionFactoryConfig.PREFIX + "." + connection + ".jetstream.streams";
        for (String stream : environment.getPropertyEntries(streams)) {
            String consumers = streams + "." + stream + ".consumers";
            List<String> keys = environment.getPropertyEntries(consumers).stream().sorted().toList();
            environmentVariables().forEach(variable ->
                requireOneConsumer(connection, stream, consumers + ".", keys, variable));
        }
    }

    private Stream<String> environmentVariables() {
        return environment.getPropertySources().stream()
            .filter(source -> source.getConvention() == PropertySource.PropertyConvention.ENVIRONMENT_VARIABLE)
            .flatMap(source -> StreamSupport.stream(source.spliterator(), false));
    }

    private void requireOneConsumer(String connection, String stream, String consumers, List<String> keys, String variable) {
        List<String> targets = keys.stream()
            .filter(key -> isSettingVariable(variable, consumers + key))
            .toList();
        if (targets.size() < 2) {
            return;
        }
        List<String> declared = targets.stream()
            .filter(key -> isDeclared(connection, stream, consumers, key, keys))
            .toList();
        if (declared.size() > 1) {
            throw new ConfigurationException("The environment variable " + variable
                + " is ambiguous, it is a setting of the consumers '" + String.join("' and '", declared)
                + "' of stream '" + stream + "' on connection '" + connection
                + "'. Remove it, and set the value in a configuration file instead");
        }
    }

    private static boolean isSettingVariable(String variable, String entry) {
        String prefix = environmentVariable(entry) + "_";
        String name = variable.toUpperCase(Locale.ENGLISH);
        if (!name.startsWith(prefix)) {
            return false;
        }
        String setting = name.substring(prefix.length()).toLowerCase(Locale.ENGLISH).replace('_', '-');
        return SETTINGS.contains(setting) || setting.startsWith("metadata-");
    }

    private void requireNoIndexedList(String connection, String stream, String consumer, String entry) {
        environment.getProperties(entry, StringConvention.HYPHENATED).keySet().stream()
            .map(property -> INDEXED_LIST.matcher(hyphenated(property)))
            .filter(Matcher::matches)
            .findFirst()
            .ifPresent(indexed -> {
                String setting = indexed.group(1);
                throw new ConfigurationException("The list setting '" + setting + "' of the "
                    + DeclaredConsumers.describe(connection, stream, consumer)
                    + " can not be set by indexed environment variables, set "
                    + environmentVariable(entry + "." + setting) + " to a comma separated value instead");
            });
    }

    private static String environmentVariable(String property) {
        return property.replace('.', '_').replace('-', '_').toUpperCase(Locale.ENGLISH);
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
