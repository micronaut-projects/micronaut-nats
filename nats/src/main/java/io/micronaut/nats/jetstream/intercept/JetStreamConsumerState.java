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
package io.micronaut.nats.jetstream.intercept;

import io.micronaut.nats.jetstream.ConsumerResolver;
import io.nats.client.Connection;
import io.nats.client.ConsumeOptions;
import io.nats.client.Dispatcher;
import io.nats.client.JetStreamApiException;
import io.nats.client.Message;
import io.nats.client.MessageConsumer;
import io.nats.client.MessageHandler;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The consumption of one listener method.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
final class JetStreamConsumerState {

    private static final Logger LOG = LoggerFactory.getLogger(JetStreamConsumerState.class);

    private final Connection connection;
    private final ConsumerResolver.ResolvedConsumer consumer;
    private final Dispatcher dispatcher;
    private final AtomicInteger active = new AtomicInteger();
    private volatile @Nullable MessageConsumer messageConsumer;
    private volatile boolean closed;

    JetStreamConsumerState(Connection connection,
                           ConsumerResolver.ResolvedConsumer consumer,
                           Dispatcher dispatcher) {
        this.connection = connection;
        this.consumer = consumer;
        this.dispatcher = dispatcher;
    }

    void start(ConsumeOptions options, MessageHandler handler) throws IOException, JetStreamApiException {
        messageConsumer = consumer.context()
            .consume(options, dispatcher, message -> handle(handler, message));
    }

    boolean consumes(ConsumerResolver.ResolvedConsumer other) {
        return consumer.connection().equals(other.connection())
            && consumer.stream().equals(other.stream())
            && consumer.name().equals(other.name());
    }

    void close() {
        closed = true;
        MessageConsumer started = messageConsumer;
        try {
            if (started != null) {
                started.close();
            }
        } catch (Exception e) {
            LOG.warn("Failed to close the {}", consumer.describe(), e);
        }
        try {
            if (connection.getStatus() != Connection.Status.CLOSED) {
                connection.closeDispatcher(dispatcher);
            }
        } catch (RuntimeException e) {
            LOG.warn("Failed to close the dispatcher of the {}", consumer.describe(), e);
        }
    }

    private void handle(MessageHandler handler, Message message) throws InterruptedException {
        active.incrementAndGet();
        try {
            if (!closed) {
                handler.onMessage(message);
            }
        } finally {
            active.decrementAndGet();
        }
    }
}
