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

import io.micronaut.nats.intercept.DispatcherDrain;
import io.micronaut.nats.intercept.ListenerResults;
import io.micronaut.nats.jetstream.ConsumerResolver;
import io.nats.client.Connection;
import io.nats.client.ConsumeOptions;
import io.nats.client.Dispatcher;
import io.nats.client.JetStreamApiException;
import io.nats.client.MessageConsumer;
import io.nats.client.MessageHandler;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * The consumption of one listener method.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
final class JetStreamConsumerState {

    private static final Logger LOG = LoggerFactory.getLogger(JetStreamConsumerState.class);

    private final ConsumerResolver.ResolvedConsumer consumer;
    private final Dispatcher dispatcher;
    private final DispatcherDrain drain;
    private final ListenerResults results;
    private volatile @Nullable MessageConsumer messageConsumer;
    private volatile boolean closed;

    JetStreamConsumerState(Connection connection,
                           ConsumerResolver.ResolvedConsumer consumer,
                           Dispatcher dispatcher,
                           Executor blockingExecutor,
                           ListenerResults results) {
        this.consumer = consumer;
        this.dispatcher = dispatcher;
        this.results = results;
        this.drain = new DispatcherDrain(connection, dispatcher, blockingExecutor, consumer.describe(),
            this::stopConsuming, this::close, results);
    }

    void start(ConsumeOptions options, MessageHandler handler) throws IOException, JetStreamApiException {
        messageConsumer = consumer.context()
            .consume(options, dispatcher, drain.counting(message -> {
                if (!closed) {
                    handler.onMessage(message);
                }
            }));
    }

    boolean consumes(String connectionName, String stream, String name) {
        return consumer.connection().equals(connectionName)
            && consumer.stream().equals(stream)
            && consumer.name().equals(name);
    }

    ConsumerResolver.ResolvedConsumer consumer() {
        return consumer;
    }

    Optional<MessageConsumer> messageConsumer() {
        return Optional.ofNullable(messageConsumer);
    }

    CompletableFuture<Void> drain(Duration limit) {
        return drain.drain(limit);
    }

    long activeTasks() {
        return drain.activeTasks();
    }

    void close() {
        closed = true;
        try {
            closeMessageConsumer();
            drain.closeDispatcher();
        } finally {
            results.close();
        }
    }

    private void closeMessageConsumer() {
        MessageConsumer started = messageConsumer;
        try {
            if (started != null) {
                started.close();
            }
        } catch (Exception e) {
            LOG.warn("Failed to close the {}", consumer.describe(), e);
        }
    }

    private void stopConsuming() {
        MessageConsumer started = messageConsumer;
        if (started != null) {
            started.stop();
        }
    }
}
