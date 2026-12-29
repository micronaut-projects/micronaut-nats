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
package io.micronaut.nats.connect;

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.Qualifier;
import io.micronaut.context.annotation.Primary;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.context.exceptions.NonUniqueBeanException;
import io.micronaut.core.annotation.AnnotationUtil;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.naming.Named;
import io.micronaut.core.order.OrderUtil;
import io.micronaut.core.type.Argument;
import io.micronaut.core.value.PropertyResolver;
import io.micronaut.inject.BeanDefinition;
import io.nats.client.AuthHandler;
import io.nats.client.ConnectionListener;
import io.nats.client.ErrorListener;
import io.nats.client.Options;
import io.nats.client.ReadListener;
import io.nats.client.ReconnectDelayHandler;
import io.nats.client.ServerPool;
import io.nats.client.StatisticsCollector;
import io.nats.client.impl.SSLContextFactory;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Registers the jnats runtime objects that are defined as beans with the options of a connection. A bean named like
 * the connection applies to that connection only, a bean without a name applies to every connection. The listeners
 * that apply are combined, of the other types a named bean is preferred to one without a name.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
final class ConnectionOptionBeans {

    private static final Argument<Supplier<char[]>> TOKEN_SUPPLIER = tokenSupplierType();

    private static final List<Argument<?>> TYPES = List.of(
        Argument.of(ConnectionListener.class), Argument.of(ErrorListener.class), Argument.of(ReadListener.class),
        Argument.of(StatisticsCollector.class), Argument.of(AuthHandler.class), Argument.of(SSLContextFactory.class),
        Argument.of(ReconnectDelayHandler.class), Argument.of(ServerPool.class));

    private static final String REGISTERED = " is registered with the NATS connection";

    private final BeanContext beanContext;
    private final NatsConnectionFactoryConfig config;

    /**
     * @param beanContext The context
     * @param config The configuration of the connection
     */
    ConnectionOptionBeans(BeanContext beanContext, NatsConnectionFactoryConfig config) {
        this.beanContext = beanContext;
        this.config = config;
    }

    /**
     * Whether a bean is registered with a configured connection.
     *
     * @param beanContext The context
     * @return Which bean, or {@code null} if there is none
     */
    static @Nullable String firstOf(BeanContext beanContext) {
        Set<String> connections = connections(beanContext);
        for (String connection : connections) {
            String property = NatsConnectionFactoryConfig.PREFIX + '.' + connection + ".token-supplier";
            if (beanContext instanceof PropertyResolver properties && properties.containsProperty(property)) {
                return "the token supplier of " + property + REGISTERED;
            }
        }
        return TYPES.stream()
            .flatMap(type -> definitionsOf(beanContext, type).stream())
            .filter(definition -> {
                String name = nameOf(definition);
                return name == null || connections.contains(name);
            })
            .findFirst()
            .map(definition -> definition.getBeanType().getName() + REGISTERED)
            .orElse(null);
    }

    private static Set<String> connections(BeanContext beanContext) {
        return beanContext.getBeanDefinitions(NatsConnectionFactoryConfig.class).stream()
            .map(ConnectionOptionBeans::nameOf)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    }

    /**
     * Registers the beans with the options.
     *
     * @param builder The options builder, holding the configured options
     */
    void applyTo(Options.Builder builder) {
        Options configured = builder.build();

        combined(ConnectionListener.class, CompositeConnectionListener::new, builder::connectionListener);
        combined(ErrorListener.class, CompositeErrorListener::new, builder::errorListener);
        combined(ReadListener.class, CompositeReadListener::new, builder::readListener);
        single(Argument.of(StatisticsCollector.class), builder::statisticsCollector);
        single(Argument.of(ReconnectDelayHandler.class), builder::reconnectDelayHandler);
        serverPool(builder);
        if (configured.getAuthHandler() == null && configured.getUsernameChars() == null) {
            authentication(builder, configured);
        }
        if (!config.hasTls()) {
            single(Argument.of(SSLContextFactory.class), factory -> builder.sslContext(null).sslContextFactory(factory));
        }
    }

    private void authentication(Options.Builder builder, Options configured) {
        String tokenSupplier = config.tokenSupplierName();
        if (tokenSupplier != null) {
            tokenSupplier(builder, configured, tokenSupplier);
        } else if (builder instanceof TokenTrackingBuilder tracking && !tracking.hasToken() && !hasUserInfo(configured)) {
            single(Argument.of(AuthHandler.class), builder::authHandler);
        }
    }

    /**
     * Registers the named token supplier unless a token is set. A token in a server URL does not prevent it: jnats
     * sends that one instead of the supplied one, and the servers without one need the supplier. Next to a user and
     * password in a server URL jnats would send the supplied token as well, so that combination is rejected.
     */
    private void tokenSupplier(Options.Builder builder, Options configured, String name) {
        if (!(builder instanceof TokenTrackingBuilder tracking)) {
            throw new ConfigurationException("The token-supplier of the NATS connection '" + config.getName()
                + "' can not be used, because its configuration returns an options builder of its own, which may already "
                + "hold a token. Set the token supplier on that builder and remove token-supplier, or return the "
                + "builder of super.toOptionsBuilder()");
        }
        if (!tracking.hasToken()) {
            if (hasUserAndPassword(configured)) {
                throw new ConfigurationException("The token-supplier of the NATS connection '" + config.getName()
                    + "' can not be combined with a user and password in a server URL, because the token would be "
                    + "sent to that server too");
            }
            builder.tokenSupplier(beanContext.getBean(tokenSupplierOf(name)));
        }
    }

    private static boolean hasUserInfo(Options options) {
        return options.getNatsServerUris().stream().anyMatch(uri -> uri.getConnectUserInfo() != null);
    }

    private static boolean hasUserAndPassword(Options options) {
        return options.getNatsServerUris().stream()
            .anyMatch(uri -> uri.getConnectUserInfo() != null && uri.getConnectUserInfo().contains(":"));
    }

    /**
     * A supplier is not a type of NATS, and the context may hold one that supplies another secret: a connection uses
     * only the one its configuration names.
     */
    private BeanDefinition<Supplier<char[]>> tokenSupplierOf(String name) {
        List<BeanDefinition<Supplier<char[]>>> candidates = definitionsOf(beanContext, TOKEN_SUPPLIER).stream()
            .filter(definition -> suppliesCharacters(definition) && name.equals(nameOf(definition)))
            .toList();
        if (candidates.isEmpty()) {
            throw new ConfigurationException("The token supplier '" + name + "' of the NATS connection '"
                + config.getName() + "' is not a bean of type Supplier<char[]>");
        }
        return selectOne(TOKEN_SUPPLIER, candidates);
    }

    /**
     * Registers the server pool. A connection initializes its pool with its own servers, so connections can not share
     * one.
     */
    private void serverPool(Options.Builder builder) {
        BeanDefinition<ServerPool> definition = select(Argument.of(ServerPool.class));
        if (definition == null) {
            return;
        }
        if (nameOf(definition) == null && isShared(definition) && connections(beanContext).size() > 1) {
            throw new ConfigurationException("The ServerPool " + definition.getBeanType().getName()
                + " can not be shared by several NATS connections, name it like its connection or make it a @Prototype");
        }
        builder.serverPool(beanContext.getBean(definition));
    }

    private static boolean isShared(BeanDefinition<?> definition) {
        return definition.isSingleton()
            || definition.getScopeName().filter(scope -> !scope.equals(Prototype.class.getName())).isPresent();
    }

    private <T> void combined(Class<T> type, Function<List<T>, T> composite, Consumer<T> option) {
        List<BeanRegistration<T>> registrations = new ArrayList<>();
        for (BeanDefinition<T> definition : definitionsOf(beanContext, Argument.of(type))) {
            String name = nameOf(definition);
            if (name == null || name.equals(config.getName())) {
                registrations.add(beanContext.getBeanRegistration(definition));
            }
        }
        OrderUtil.sort(registrations);
        List<T> beans = registrations.stream().map(BeanRegistration::bean).toList();
        if (beans.size() == 1) {
            option.accept(beans.get(0));
        } else if (!beans.isEmpty()) {
            option.accept(composite.apply(beans));
        }
    }

    private <T> void single(Argument<T> type, Consumer<T> option) {
        BeanDefinition<T> definition = select(type);
        if (definition != null) {
            option.accept(beanContext.getBean(definition));
        }
    }

    private <T> @Nullable BeanDefinition<T> select(Argument<T> type) {
        List<BeanDefinition<T>> named = new ArrayList<>();
        List<BeanDefinition<T>> unnamed = new ArrayList<>();
        for (BeanDefinition<T> definition : definitionsOf(beanContext, type)) {
            String name = nameOf(definition);
            if (name == null) {
                unnamed.add(definition);
            } else if (name.equals(config.getName())) {
                named.add(definition);
            }
        }
        List<BeanDefinition<T>> candidates = named.isEmpty() ? unnamed : named;
        return candidates.isEmpty() ? null : selectOne(type, candidates);
    }

    private static <T> BeanDefinition<T> selectOne(Argument<T> type, List<BeanDefinition<T>> candidates) {
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        List<BeanDefinition<T>> primary = candidates.stream()
            .filter(definition -> definition.hasDeclaredStereotype(Primary.class))
            .toList();
        if (primary.size() == 1) {
            return primary.get(0);
        }
        throw new NonUniqueBeanException(type.getType(), candidates.iterator());
    }

    /**
     * The beans of a type, without those that are only indexed as the type and do not implement it.
     */
    private static <T> List<BeanDefinition<T>> definitionsOf(BeanContext beanContext, Argument<T> type) {
        return beanContext.getBeanDefinitions(type).stream()
            .filter(definition -> definition.isCandidateBean(type))
            .toList();
    }

    private static boolean suppliesCharacters(BeanDefinition<?> definition) {
        List<Argument<?>> typeArguments = definition.getTypeArguments(Supplier.class);
        return typeArguments.size() == 1 && typeArguments.get(0).getType() == char[].class;
    }

    private static <T> @Nullable String nameOf(BeanDefinition<T> definition) {
        return definition.stringValue(AnnotationUtil.NAMED).orElseGet(() -> {
            Qualifier<T> qualifier = definition.getDeclaredQualifier();
            return qualifier instanceof Named named ? named.getName() : null;
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Argument<Supplier<char[]>> tokenSupplierType() {
        return (Argument) Argument.of(Supplier.class, char[].class);
    }
}
