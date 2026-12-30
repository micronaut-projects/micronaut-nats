/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.nats.health;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.exceptions.BeanContextException;
import io.micronaut.context.exceptions.BeanInstantiationException;
import io.micronaut.core.annotation.AnnotationUtil;
import io.micronaut.core.naming.NameResolver;
import io.micronaut.core.naming.Named;
import io.micronaut.core.util.StringUtils;
import io.micronaut.health.HealthStatus;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.management.endpoint.health.HealthEndpoint;
import io.micronaut.management.health.indicator.AbstractHealthIndicator;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.nats.client.Connection;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamOptions;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link io.micronaut.management.health.indicator.HealthIndicator} for Nats. It reports every connection, opening
 * those not used yet, and is down when any of them is not connected. Credentials in the server addresses are masked.
 *
 * @author jgrimm
 * @since 1.0.0
 */
@Requires(property = HealthEndpoint.PREFIX + ".nats.enabled", notEquals = StringUtils.FALSE)
@Requires(beans = {HealthEndpoint.class, Connection.class})
@Singleton
public class NatsHealthIndicator extends AbstractHealthIndicator<Map<String, Object>> {

    private static final Logger LOG = LoggerFactory.getLogger(NatsHealthIndicator.class);
    private static final String DEFAULT_NAME = "default";
    private static final String STATUS = "status";
    private static final String SERVERS = "servers";
    private static final String LAST_ERROR = "lastError";
    private static final Pattern WORD = Pattern.compile("\\S++");
    private static final String INVALID_CONFIGURATION = "The configuration of the connection is invalid";

    private final List<CheckedConnection> connections;
    private final @Nullable String defaultConnection;
    private final List<OwnedConnection> ownedConnections = new ArrayList<>();

    /**
     * @param beanContext            The context to look up the connections in
     * @param jetStreamConfiguration The configuration of the JetStream check
     * @since 5.2.0
     */
    @Inject
    public NatsHealthIndicator(BeanContext beanContext, NatsJetStreamHealthConfiguration jetStreamConfiguration) {
        Map<String, CheckedConnection> byName = new TreeMap<>();
        Set<String> primaries = new TreeSet<>();
        Set<String> qualifiers = new TreeSet<>();
        beanContext.getBeanDefinitions(Connection.class).stream()
            .sorted(Comparator.comparing(definition -> nameOf(definition).isEmpty()))
            .forEach(definition -> {
                Optional<String> qualifier = nameOf(definition);
                String name = uniqueName(qualifier.orElse(DEFAULT_NAME), byName.keySet());
                byName.put(name, new CheckedConnection(name, connectionSupplier(beanContext, definition),
                    () -> jetStreamConfiguration.isEnabled() ? jetStreamOptions(beanContext, qualifier) : Optional.empty()));
                qualifier.ifPresent(qualifiers::add);
                if (definition.isPrimary()) {
                    primaries.add(name);
                }
            });
        this.connections = List.copyOf(byName.values());
        this.defaultConnection = qualifiers.contains(DEFAULT_NAME) ? DEFAULT_NAME
            : single(primaries.isEmpty() ? byName.keySet() : primaries);
    }

    /**
     * Checks a single connection, without JetStream.
     *
     * @param connection The connection to query for details
     * @deprecated Every connection is checked, use
     * {@link #NatsHealthIndicator(BeanContext, NatsJetStreamHealthConfiguration)}
     */
    @Deprecated(since = "5.2.0")
    public NatsHealthIndicator(Connection connection) {
        this.connections = List.of(new CheckedConnection(DEFAULT_NAME, () -> connection, Optional::empty));
        this.defaultConnection = DEFAULT_NAME;
    }

    @Override
    protected Map<String, Object> getHealthInformation() {
        boolean allUp = true;
        Map<String, Object> information = new LinkedHashMap<>();
        Map<String, Object> connectionDetails = new LinkedHashMap<>();
        for (CheckedConnection checked : connections) {
            Map<String, Object> details = new LinkedHashMap<>();
            allUp &= check(checked, details);
            connectionDetails.put(checked.name(), details);
            if (details.containsKey(SERVERS) && checked.name().equals(defaultConnection)) {
                information.put(SERVERS, details.get(SERVERS));
            }
        }
        information.put("connections", connectionDetails);
        healthStatus = allUp ? HealthStatus.UP : HealthStatus.DOWN;
        return information;
    }

    @Override
    protected String getName() {
        return "nats";
    }

    /**
     * Destroys the connections created for this indicator alone.
     */
    @PreDestroy
    void destroyOwnedConnections() {
        ownedConnections.forEach(OwnedConnection::destroy);
    }

    private static boolean check(CheckedConnection checked, Map<String, Object> details) {
        Connection connection;
        try {
            connection = checked.connection().get();
        } catch (BeanContextException e) {
            String error = describe(e);
            LOG.warn("The NATS connection [{}] cannot be opened: {}", checked.name(), error);
            details.put(STATUS, Connection.Status.DISCONNECTED.name());
            details.put(LAST_ERROR, error);
            return false;
        }
        Connection.Status status = connection.getStatus();
        details.put(STATUS, status.name());
        details.put(SERVERS, connection.getServers().stream().map(NatsHealthIndicator::maskCredentials).toList());
        String lastError = connection.getLastError();
        if (StringUtils.isNotEmpty(lastError)) {
            details.put(LAST_ERROR, maskCredentials(lastError));
        }
        if (status != Connection.Status.CONNECTED) {
            return false;
        }
        Optional<JetStreamOptions> jetStream = checked.jetStream().get();
        return jetStream.isEmpty() || checkJetStream(checked.name(), connection, jetStream.get(), details);
    }

    private static boolean checkJetStream(String name, Connection connection, JetStreamOptions options, Map<String, Object> details) {
        try {
            connection.jetStreamManagement(options).getAccountStatistics();
            details.put("jetstream", Map.of(STATUS, HealthStatus.NAME_UP));
            return true;
        } catch (IOException | JetStreamApiException | IllegalStateException e) {
            String error = describe(e);
            LOG.warn("JetStream is not available on the NATS connection [{}]: {}", name, error);
            details.put("jetstream", Map.of(STATUS, HealthStatus.NAME_DOWN, LAST_ERROR, error));
            return false;
        }
    }

    /**
     * Masks all that precedes the host of an address, as jnats does not recognize a password with a slash.
     */
    private static String maskCredentials(String text) {
        return WORD.matcher(text).replaceAll(word -> Matcher.quoteReplacement(maskUserInfo(word.group())));
    }

    private static String maskUserInfo(String word) {
        int host = word.lastIndexOf('@');
        if (host < 0) {
            return word;
        }
        int scheme = word.indexOf("://");
        String prefix = scheme >= 0 && scheme < host ? word.substring(0, scheme + 3) : "";
        return prefix + "***" + word.substring(host);
    }

    /**
     * Describes the error, without the message of an invalid configuration, which may quote an address whose
     * credentials cannot be masked.
     */
    private static String describe(Throwable error) {
        Throwable reported = error;
        while (reported instanceof BeanContextException && reported.getCause() != null) {
            reported = reported.getCause();
        }
        String message = reported instanceof IllegalArgumentException ? INVALID_CONFIGURATION : maskCredentials(String.valueOf(reported.getMessage()));
        return reported.getClass().getName() + ": " + message;
    }

    private Supplier<Connection> connectionSupplier(BeanContext beanContext, BeanDefinition<Connection> definition) {
        if (isCreatedPerLookup(definition)) {
            OwnedConnection owned = new OwnedConnection(beanContext, definition);
            ownedConnections.add(owned);
            return owned;
        }
        return () -> beanContext.getBean(definition);
    }

    private static Optional<JetStreamOptions> jetStreamOptions(BeanContext beanContext, Optional<String> name) {
        return name.flatMap(value -> beanContext.findBean(NatsConnectionFactoryConfig.class, Qualifiers.byName(value)))
            .map(NatsConnectionFactoryConfig::getJetstream)
            .map(NatsConnectionFactoryConfig.JetStreamConfiguration::toJetStreamOptions);
    }

    private static Optional<String> nameOf(BeanDefinition<Connection> definition) {
        if (definition instanceof NameResolver resolver) {
            Optional<String> name = resolver.resolveName();
            if (name.isPresent()) {
                return name;
            }
        }
        return definition.getDeclaredQualifier() instanceof Named named ? Optional.of(named.getName())
            : definition.stringValue(AnnotationUtil.NAMED);
    }

    private static boolean isCreatedPerLookup(BeanDefinition<Connection> definition) {
        return !definition.isSingleton()
            && definition.getScopeName().filter(scope -> !scope.equals(Prototype.class.getName())).isEmpty();
    }

    private static @Nullable String single(Set<String> names) {
        return names.size() == 1 ? names.iterator().next() : null;
    }

    private static String uniqueName(String name, Set<String> taken) {
        String unique = name;
        for (int i = 2; taken.contains(unique); i++) {
            unique = name + "-" + i;
        }
        return unique;
    }

    private record CheckedConnection(String name, Supplier<Connection> connection,
                                     Supplier<Optional<JetStreamOptions>> jetStream) {
    }

    /**
     * A connection without a scope that keeps it: it is created once for this indicator, and destroyed with it. It is
     * also closed, as its bean may have no destruction callback.
     */
    private static final class OwnedConnection implements Supplier<Connection> {

        private final BeanContext beanContext;
        private final BeanDefinition<Connection> definition;
        private @Nullable BeanRegistration<Connection> registration;
        private boolean destroyed;

        OwnedConnection(BeanContext beanContext, BeanDefinition<Connection> definition) {
            this.beanContext = beanContext;
            this.definition = definition;
        }

        @Override
        public synchronized Connection get() {
            if (destroyed) {
                throw new BeanInstantiationException("The health indicator is closed");
            }
            if (registration == null) {
                registration = beanContext.getBeanRegistration(definition);
            }
            return registration.bean();
        }

        synchronized void destroy() {
            destroyed = true;
            if (registration != null) {
                Connection connection = registration.bean();
                beanContext.destroyBean(registration);
                registration = null;
                closeIfOpen(connection);
            }
        }

        private static void closeIfOpen(Connection connection) {
            if (connection.getStatus() == Connection.Status.CLOSED) {
                return;
            }
            try {
                connection.close();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
