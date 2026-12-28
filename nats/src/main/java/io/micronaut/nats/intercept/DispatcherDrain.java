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
package io.micronaut.nats.intercept;

import io.micronaut.core.annotation.Internal;
import io.nats.client.Connection;
import io.nats.client.Dispatcher;
import io.nats.client.Message;
import io.nats.client.MessageHandler;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * Drains the dispatcher of a consumer: it stops receiving messages, the buffered ones are handled for a limited time,
 * and what the handlers published is flushed. The connection stays open. When the time is up, the remaining messages are
 * dropped and the waits for the results of the handlers end, also on threads that jnats does not interrupt.
 * <p>
 * Draining and flushing both send a ping, and the client reconnects when too many are unanswered, so the drains of a
 * connection take turns for these.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
public final class DispatcherDrain {

    private static final Logger LOG = LoggerFactory.getLogger(DispatcherDrain.class);

    private static final Map<Connection, ReentrantLock> PING_LOCKS = Collections.synchronizedMap(new WeakHashMap<>());

    private final Connection connection;
    private final Dispatcher dispatcher;
    private final Executor blockingExecutor;
    private final String description;
    private final Runnable stopConsuming;
    private final Runnable closeConsumer;
    private final @Nullable LongSupplier delivered;
    private final ListenerResults results;
    private final AtomicLong handled = new AtomicLong();
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final AtomicBoolean flushing = new AtomicBoolean();
    private final CompletableFuture<Void> drained = new CompletableFuture<>();
    private volatile long deadline;
    private volatile boolean queueDrained;
    private volatile boolean closed;

    /**
     * A drain of a consumer which consists of the dispatcher only. The drain also waits for the messages which are still
     * on their way to the {@link #counting(MessageHandler) counting} handler in the executor.
     *
     * @param connection       The connection of the dispatcher
     * @param dispatcher       The dispatcher
     * @param blockingExecutor The executor to drain with
     * @param description      The description of the consumer, for the logs
     * @param delivered        The number of messages delivered so far to the counting handler, without those for other
     *                         handlers of the dispatcher
     * @param results          The results that the handler waits for, closed when the drain takes longer than its limit
     * @since 5.2.0
     */
    public DispatcherDrain(Connection connection,
                           Dispatcher dispatcher,
                           Executor blockingExecutor,
                           String description,
                           LongSupplier delivered,
                           ListenerResults results) {
        this.connection = connection;
        this.dispatcher = dispatcher;
        this.blockingExecutor = blockingExecutor;
        this.description = description;
        this.stopConsuming = () -> { };
        this.closeConsumer = this::closeDispatcher;
        this.delivered = delivered;
        this.results = results;
    }

    /**
     * A drain of a consumer which consumes with something on top of the dispatcher, which can keep messages, such as
     * the status messages of JetStream, from the {@link #counting(MessageHandler) counting} handler. The drain waits
     * for the handlers which have started.
     *
     * @param connection       The connection of the dispatcher
     * @param dispatcher       The dispatcher
     * @param blockingExecutor The executor to drain with
     * @param description      The description of the consumer, for the logs
     * @param stopConsuming    Stops requesting messages before the dispatcher is drained
     * @param closeConsumer    Closes the consumer at once, the dispatcher included
     * @param results          The results that the handler waits for, closed when the drain takes longer than its limit
     * @since 5.2.0
     */
    public DispatcherDrain(Connection connection,
                           Dispatcher dispatcher,
                           Executor blockingExecutor,
                           String description,
                           Runnable stopConsuming,
                           Runnable closeConsumer,
                           ListenerResults results) {
        this.connection = connection;
        this.dispatcher = dispatcher;
        this.blockingExecutor = blockingExecutor;
        this.description = description;
        this.stopConsuming = stopConsuming;
        this.closeConsumer = closeConsumer;
        this.delivered = null;
        this.results = results;
    }

    /**
     * Counts the handler as an active task while it handles a message, so that the drain waits for it.
     *
     * @param handler The handler of the messages
     * @return The handler to subscribe with
     * @since 5.2.0
     */
    public MessageHandler counting(MessageHandler handler) {
        return message -> handle(handler, message);
    }

    /**
     * Drains the dispatcher. A consumer is closed at once when the connection is not connected or there is no time to
     * drain it.
     *
     * @param limit How long the buffered messages are handled
     * @return Completes once the consumer is drained or closed
     * @since 5.2.0
     */
    public CompletableFuture<Void> drain(Duration limit) {
        if (draining.compareAndSet(false, true)) {
            if (connection.getStatus() == Connection.Status.CONNECTED && limit.isPositive() && dispatcher.isActive()) {
                deadline = System.nanoTime() + limit.toNanos();
                submit(blockingExecutor, this::drainQueue, this::closeWithoutDraining);
                closeResultsUnlessDrainedWithin(limit);
            } else {
                closeWithoutDraining();
            }
        }
        return drained;
    }

    /**
     * @return The number of buffered messages and of the messages which are handled at the moment
     * @since 5.2.0
     */
    public long activeTasks() {
        return Math.max(0, dispatcher.getPendingMessageCount()) + unfinished();
    }

    /**
     * Closes the dispatcher at once, unless it is closed already. Failures are logged.
     *
     * @since 5.2.0
     */
    public void closeDispatcher() {
        closed = true;
        try {
            if (connection.getStatus() != Connection.Status.CLOSED && dispatcher.isActive()) {
                connection.closeDispatcher(dispatcher);
            }
        } catch (RuntimeException e) {
            LOG.warn("Failed to close the dispatcher of the {}", description, e);
        }
    }

    private void handle(MessageHandler handler, Message message) throws InterruptedException {
        active.incrementAndGet();
        try {
            if (!closed) {
                handler.onMessage(message);
            }
        } finally {
            handled.incrementAndGet();
            active.decrementAndGet();
            completeWhenIdle();
        }
    }

    private void closeResultsUnlessDrainedWithin(Duration limit) {
        drained.copy()
            .orTimeout(limit.toNanos(), TimeUnit.NANOSECONDS)
            .exceptionally(timeout -> {
                closeResults();
                return null;
            });
    }

    private void closeResults() {
        closed = true;
        submit(blockingExecutor, results::close, results::close);
    }

    private long unfinished() {
        return delivered == null ? active.get() : Math.max(0, delivered.getAsLong() - handled.get());
    }

    private void drainQueue() {
        try {
            stopConsuming.run();
            boolean started = withPingLock(remaining ->
                dispatcher.drain(remaining).whenComplete((result, error) -> onQueueDrained(error)));
            if (!started) {
                LOG.warn("No time left to drain the {}", description);
                closeWithoutDraining();
            }
        } catch (InterruptedException e) {
            failDrain(e);
            Thread.currentThread().interrupt();
        } catch (TimeoutException | RuntimeException e) {
            failDrain(e);
        }
    }

    private void onQueueDrained(@Nullable Throwable error) {
        if (error != null) {
            LOG.warn("Failed to drain the {}", description, error);
        }
        Runnable afterQueuedHandlers = () -> {
            queueDrained = true;
            completeWhenIdle();
        };
        submit(connection.getOptions().getExecutor(), afterQueuedHandlers, afterQueuedHandlers);
    }

    private void completeWhenIdle() {
        if (queueDrained && unfinished() == 0 && flushing.compareAndSet(false, true)) {
            submit(blockingExecutor, this::flush, this::completeDrain);
        }
    }

    private void flush() {
        try {
            if (connection.getStatus() == Connection.Status.CONNECTED && !withPingLock(connection::flush)) {
                LOG.warn("No time left to flush after draining the {}", description);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while flushing after draining the {}", description, e);
        } catch (TimeoutException | RuntimeException e) {
            LOG.warn("Failed to flush after draining the {}", description, e);
        }
        completeDrain();
    }

    private boolean withPingLock(PingingAction action) throws InterruptedException, TimeoutException {
        ReentrantLock lock = PING_LOCKS.computeIfAbsent(connection, key -> new ReentrantLock());
        if (!lock.tryLock(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
            return false;
        }
        try {
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            if (!remaining.isPositive()) {
                return false;
            }
            action.run(remaining);
            return true;
        } finally {
            lock.unlock();
        }
    }

    private void failDrain(Exception e) {
        LOG.warn("Failed to drain the {}", description, e);
        closeWithoutDraining();
    }

    private void closeWithoutDraining() {
        closeConsumer.run();
        closeResults();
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

    @FunctionalInterface
    private interface PingingAction {
        void run(Duration limit) throws InterruptedException, TimeoutException;
    }
}
