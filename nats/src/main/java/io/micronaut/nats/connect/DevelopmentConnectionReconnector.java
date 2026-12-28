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
import io.micronaut.context.WatchableBeanContext;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Order;
import io.micronaut.core.order.Ordered;
import io.micronaut.nats.intercept.NatsConsumerAdvice;
import io.micronaut.nats.intercept.NatsIntroductionAdvice;
import io.micronaut.nats.intercept.NatsServiceIntroductionAdvice;
import io.micronaut.nats.jetstream.intercept.JetStreamConsumerAdvice;
import io.micronaut.nats.jetstream.intercept.JetStreamIntroductionAdvice;
import io.micronaut.nats.jetstream.intercept.JetStreamPushConsumerAdvice;
import io.micronaut.nats.jetstream.intercept.KeyValueListenerAdvice;
import io.micronaut.nats.jetstream.intercept.ObjectStoreListenerAdvice;
import io.micronaut.nats.service.NatsServiceProcessor;
import io.nats.client.Connection;
import io.nats.client.ConsumerContext;
import io.nats.client.JetStream;
import io.nats.client.JetStreamManagement;
import io.nats.client.KeyValue;
import io.nats.client.KeyValueManagement;
import io.nats.client.ObjectStore;
import io.nats.client.ObjectStoreManagement;
import io.nats.client.OrderedConsumerContext;
import io.nats.service.Discovery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Connects again, as the generation starts, in place of a connection it adopted from the generation before it although
 * it cannot retain the connections, so that the new connection is made with what may change its configuration now.
 * <p>
 * A generation retains the connections while nothing of the application may change their configuration, as
 * {@link RetainedConnectionCondition} tells. When a restart brings the first listener or bean that may, the stopped
 * generation has retained its connection already, and the new one adopts it under the definition that would connect
 * again, without calling it, so the listener would never see that connection. The adopted connection is recreated:
 * it is closed, and the definition connects again, with the listener applied. What the context made over it before
 * this bean, the JetStream beans, the discovery bean, the client advices and the consumer advices, is made again over
 * the new connection.
 * It is created before the other beans created at startup, those that ask to be created first aside, so that what
 * they look up or publish with is made over the new connection. A client called by a bean created before it publishes
 * on the new connection too, its advice being made again, but a key-value or object store handle or a consumer context
 * such a bean holds, made for the bean that receives it and not recreated with the connection, stays one of the closed
 * connection.
 *
 * @author graemerocher
 * @since 5.2.0
 */
@Internal
@Context
@DevelopmentActive
@Order(DevelopmentConnectionReconnector.ORDER)
@SuppressWarnings("removal")
final class DevelopmentConnectionReconnector {

    /**
     * Before the beans created at startup, the beans of the application among them, unless they ask to be created
     * first.
     */
    static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    private static final Logger LOG = LoggerFactory.getLogger(DevelopmentConnectionReconnector.class);

    /**
     * What is made over a connection, in the order it is made again: the JetStream beans, the discovery bean, the
     * client advices, that of the service clients among them, which cache by method the publisher they looked up on the
     * connection, so that a client called before this bean publishes on the new connection, then the consumer advices
     * and the processor of the services.
     */
    private static final List<Class<?>> OVER_THE_CONNECTION = List.of(
        JetStream.class, JetStreamManagement.class, KeyValue.class, KeyValueManagement.class, ObjectStore.class,
        ObjectStoreManagement.class, ConsumerContext.class, OrderedConsumerContext.class, Discovery.class,
        NatsIntroductionAdvice.class, NatsServiceIntroductionAdvice.class, JetStreamIntroductionAdvice.class,
        NatsConsumerAdvice.class, JetStreamPushConsumerAdvice.class, JetStreamConsumerAdvice.class,
        NatsServiceProcessor.class, KeyValueListenerAdvice.class, ObjectStoreListenerAdvice.class);

    /**
     * @param beanContext The context
     */
    DevelopmentConnectionReconnector(BeanContext beanContext) {
        if (!(beanContext instanceof WatchableBeanContext watchable)) {
            return;
        }
        String reason = RetainedConnectionCondition.notRetainable(beanContext);
        if (reason == null) {
            return;
        }
        boolean reconnected = false;
        for (BeanRegistration<Connection> registration : beanContext.getActiveBeanRegistrations(Connection.class)) {
            Connection connection = registration.bean();
            if (NatsConnectionFactory.madeForRetention(connection)) {
                LOG.debug("Connecting to NATS again in place of the retained connection, since {}", reason);
                watchable.recreate(connection);
                reconnected = true;
            }
        }
        if (!reconnected) {
            return;
        }
        // what the context made over the adopted connection before this bean, which looks the connection up rather
        // than receive it, is made again over the new one: the JetStream beans, then the consumer advices, which the
        // context gives their methods again, so that they subscribe on the new connection
        for (Class<?> type : OVER_THE_CONNECTION) {
            for (BeanRegistration<?> registration : List.copyOf(beanContext.getActiveBeanRegistrations(type))) {
                // false for a bean destroyed already with one recreated before it
                watchable.recreate(registration.bean());
            }
        }
    }
}
