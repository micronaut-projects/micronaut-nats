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
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.context.exceptions.NonUniqueBeanException;
import io.micronaut.core.annotation.AnnotationUtil;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.naming.Named;
import io.micronaut.core.order.OrderUtil;
import io.micronaut.core.type.Argument;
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
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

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
        Argument.of(ReconnectDelayHandler.class), Argument.of(ServerPool.class), TOKEN_SUPPLIER);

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
     * Whether a bean may be registered with a connection.
     *
     * @param beanContext The context
     * @return Which bean, or {@code null} if there is none
     */
    static @Nullable String firstOf(BeanContext beanContext) {
        for (Argument<?> type : TYPES) {
            for (BeanDefinition<?> definition : definitionsOf(beanContext, type)) {
                return definition.getBeanType().getName() + " is registered with the NATS connection";
            }
        }
        return null;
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
        single(Argument.of(ServerPool.class), builder::serverPool);
        if (!isAuthenticated(configured)) {
            authentication(builder);
        }
        if (!config.hasTls()) {
            single(Argument.of(SSLContextFactory.class), factory -> builder.sslContext(null).sslContextFactory(factory));
        }
    }

    private static boolean isAuthenticated(Options options) {
        return options.getAuthHandler() != null || options.getUsernameChars() != null || options.getTokenChars() != null
            || options.getNatsServerUris().stream().anyMatch(uri -> uri.getConnectUserInfo() != null);
    }

    /**
     * Registers either a token supplier or an authentication handler: a connection with both would send the
     * credentials of both to the server. A token supplier is always named, so it is preferred to a handler without a
     * name.
     */
    private void authentication(Options.Builder builder) {
        BeanDefinition<Supplier<char[]>> tokenSupplier = select(TOKEN_SUPPLIER);
        BeanDefinition<AuthHandler> authHandler = select(Argument.of(AuthHandler.class));
        if (tokenSupplier != null && authHandler != null && nameOf(authHandler) != null) {
            throw new ConfigurationException("The NATS connection '" + config.getName()
                + "' has both an AuthHandler and a token supplier bean of its name");
        }
        if (tokenSupplier != null) {
            builder.tokenSupplier(beanContext.getBean(tokenSupplier));
        } else if (authHandler != null) {
            builder.authHandler(beanContext.getBean(authHandler));
        }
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
     * The definitions of a type. A supplier is not a type of NATS, and the context may hold one that supplies another
     * secret, which must not be sent to a server: it is a token supplier only when it is named.
     */
    private static <T> List<BeanDefinition<T>> definitionsOf(BeanContext beanContext, Argument<T> type) {
        return beanContext.getBeanDefinitions(type).stream()
            .filter(definition -> type != TOKEN_SUPPLIER || (suppliesCharacters(definition) && nameOf(definition) != null))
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
