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
package io.micronaut.nats.connect;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Retain;
import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.context.exceptions.BeanInstantiationException;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.executor.ExecutorConfiguration;
import io.nats.client.Connection;
import io.nats.client.Nats;
import io.nats.client.Options;
import jakarta.inject.Named;
import jakarta.inject.Singleton;

/**
 * A factory for creating a connection to nats.
 *
 * @author jgrimm
 * @since 1.0.0
 */
@Factory
public class NatsConnectionFactory {

    /**
     * The connections made for retention, in development mode only, which a later generation may adopt: held weakly,
     * so that a released connection is not kept. A generation that cannot retain the connections makes again one it
     * adopted, see {@link DevelopmentConnectionReconnector}.
     */
    private static final Set<Connection> RETAINABLE = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /**
     * Creates the connection: outside development mode, and in development mode when an application listener or bean
     * may change its configuration, as {@link EffectiveConnectionCondition} tells. The listeners, handlers and
     * factories defined as beans are registered with it.
     *
     * @param connectionFactory The factory to create the connection
     * @param executorService   The messaging executer service
     * @param beanContext       The context, to look up the beans to register
     * @return The connection
     */
    @Bean(preDestroy = "close")
    @Singleton
    @EachBean(NatsConnectionFactoryConfig.class)
    @Requires(condition = EffectiveConnectionCondition.class)
    Connection connection(NatsConnectionFactoryConfig connectionFactory,
            @Named(TaskExecutors.MESSAGE_CONSUMER) ExecutorService executorService,
            BeanContext beanContext) {
        ConnectionOptionBeans beans = new ConnectionOptionBeans(beanContext, connectionFactory);
        return connect(connectionFactory, executorService, beans::applyTo);
    }

    /**
     * Creates the connection in development mode, where it is retained across a restart, with the consumer executor
     * service it dispatches on, until the configuration of either changes: the consumers and subscriptions of the
     * stopped generation are closed as it stops, and the next generation subscribes on the same connection. It is used
     * only while nothing of the application may change the configuration, and so put objects of the stopped generation
     * into the connection, as {@link RetainedConnectionCondition} tells.
     *
     * @param connectionFactory The factory to create the connection
     * @param executorService   The messaging executer service
     * @return The connection
     * @since 5.2.0
     */
    @Bean(preDestroy = "close")
    @Singleton
    @EachBean(NatsConnectionFactoryConfig.class)
    @DevelopmentActive
    @Requires(condition = RetainedConnectionCondition.class)
    @Retain(invalidatedBy = {NatsConnectionFactoryConfig.PREFIX, ExecutorConfiguration.PREFIX_CONSUMER})
    Connection retainedConnection(NatsConnectionFactoryConfig connectionFactory,
            @Named(TaskExecutors.MESSAGE_CONSUMER) ExecutorService executorService) {
        Connection connection = connect(connectionFactory, executorService, builder -> { });
        RETAINABLE.add(connection);
        return connection;
    }

    /**
     * Whether the connection was made for retention, by a generation that could retain it.
     *
     * @param connection The connection
     * @return Whether it was made for retention
     */
    static boolean madeForRetention(Object connection) {
        return RETAINABLE.contains(connection);
    }

    private static Connection connect(NatsConnectionFactoryConfig connectionFactory, ExecutorService executorService,
            Consumer<Options.Builder> customizer) {
        try {
            Options.Builder builder = connectionFactory.toOptionsBuilder();
            customizer.accept(builder);
            return Nats.connect(builder.executor(executorService).build());
        } catch (IOException | InterruptedException | GeneralSecurityException e) {
            throw new BeanInstantiationException("Error creating connection to nats", e);
        }
    }

}
