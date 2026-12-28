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

import io.micronaut.nats.intercept.ListenerResults;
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
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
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
    private final Executor blockingExecutor;
    private final ListenerResults results;
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final AtomicBoolean flushing = new AtomicBoolean();
    private final CompletableFuture<Void> drained = new CompletableFuture<>();
    private volatile @Nullable MessageConsumer messageConsumer;
    private volatile @Nullable Duration drainLimit;
    private volatile boolean queueDrained;
    private volatile boolean closed;

    JetStreamConsumerState(Connection connection,
                           ConsumerResolver.ResolvedConsumer consumer,
                           Dispatcher dispatcher,
                           Executor blockingExecutor,
                           ListenerResults results) {
        this.connection = connection;
        this.consumer = consumer;
        this.dispatcher = dispatcher;
        this.blockingExecutor = blockingExecutor;
        this.results = results;
    }

    void start(ConsumeOptions options, MessageHandler handler) throws IOException, JetStreamApiException {
        messageConsumer = consumer.context()
            .consume(options, dispatcher, message -> handle(handler, message));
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
        if (draining.compareAndSet(false, true)) {
            if (connection.getStatus() == Connection.Status.CONNECTED && limit.isPositive() && dispatcher.isActive()) {
                drainLimit = limit;
                submit(blockingExecutor, () -> drainQueue(limit), this::closeWithoutDraining);
            } else {
                closeWithoutDraining();
            }
        }
        return drained;
    }

    long activeTasks() {
        return Math.max(0, dispatcher.getPendingMessageCount()) + active.get();
    }

    void close() {
        closed = true;
        try {
            closeMessageConsumer();
            closeDispatcher();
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

    private void closeDispatcher() {
        try {
            if (connection.getStatus() != Connection.Status.CLOSED && dispatcher.isActive()) {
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
            if (active.decrementAndGet() == 0) {
                completeWhenIdle();
            }
        }
    }

    private void drainQueue(Duration limit) {
        try {
            MessageConsumer started = messageConsumer;
            if (started != null) {
                started.stop();
            }
            dispatcher.drain(limit).whenComplete((result, error) -> onQueueDrained(error));
        } catch (InterruptedException e) {
            failDrain(e);
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            failDrain(e);
        }
    }

    private void onQueueDrained(@Nullable Throwable error) {
        if (error != null) {
            LOG.warn("Failed to drain the {}", consumer.describe(), error);
        }
        Runnable afterQueuedHandlers = () -> {
            queueDrained = true;
            completeWhenIdle();
        };
        submit(connection.getOptions().getExecutor(), afterQueuedHandlers, afterQueuedHandlers);
    }

    private void completeWhenIdle() {
        if (queueDrained && active.get() == 0 && flushing.compareAndSet(false, true)) {
            submit(blockingExecutor, this::flushAcknowledgements, this::completeDrain);
        }
    }

    private void flushAcknowledgements() {
        try {
            Duration limit = drainLimit;
            if (limit != null && connection.getStatus() == Connection.Status.CONNECTED) {
                connection.flush(limit);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while flushing the acknowledgements of the {}", consumer.describe(), e);
        } catch (TimeoutException | RuntimeException e) {
            LOG.warn("Failed to flush the acknowledgements of the {}", consumer.describe(), e);
        }
        completeDrain();
    }

    private void failDrain(Exception e) {
        LOG.warn("Failed to drain the {}", consumer.describe(), e);
        closeWithoutDraining();
    }

    private void closeWithoutDraining() {
        close();
        completeDrain();
    }

    private void completeDrain() {
        drained.complete(null);
    }

    private static void submit(Executor executor, Runnable task, Runnable whenRejected) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            LOG.debug("The executor no longer accepts tasks", e);
            whenRejected.run();
        }
    }
}
