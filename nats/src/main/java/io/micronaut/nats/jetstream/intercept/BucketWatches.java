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

import io.micronaut.context.BeanContext;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.messaging.exceptions.MessageListenerException;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.nats.client.Connection;
import io.nats.client.JetStreamApiException;
import io.nats.client.impl.NatsWatchSubscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * The watches a bucket listener advice started.
 *
 * @param <S> The subscription type
 * @author Joachim Grimm
 * @since 5.2.0
 */
final class BucketWatches<S extends NatsWatchSubscription<?>> {

    private static final Logger LOG = LoggerFactory.getLogger(BucketWatches.class);

    private final BeanContext beanContext;

    private final List<Watch<S>> watches = new CopyOnWriteArrayList<>();

    private final AtomicReference<WatchDeliveries> deliveries;

    BucketWatches(BeanContext beanContext) {
        this.beanContext = beanContext;
        this.deliveries = new AtomicReference<>(new WatchDeliveries(beanContext.getConversionService()));
    }

    void start(BucketListenerMethod<?> method, WatchCall<S> call) {
        String connectionName = method.connection();
        NatsConnectionFactoryConfig config = beanContext
            .findBean(NatsConnectionFactoryConfig.class, Qualifiers.byName(connectionName))
            .orElseThrow(() -> method.invalid("there is no NATS connection '" + connectionName + "'"));
        if (config.getJetstream() == null) {
            throw method.invalid("the NATS connection '" + connectionName + "' has no JetStream configuration");
        }
        try {
            Connection connection = beanContext.getBean(Connection.class, Qualifiers.byName(connectionName));
            watches.add(new Watch<>(connectionName, method.bucket(), connection, call.watch()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw startFailure(method, e);
        } catch (IOException | JetStreamApiException | RuntimeException e) {
            throw startFailure(method, e);
        }
    }

    WatchDeliveries deliveries() {
        return deliveries.get();
    }

    /**
     * @return The number of entries which the methods handle at the moment. The entries which jnats has buffered are
     * not counted, as they cannot be seen.
     */
    long activeTasks() {
        return deliveries.get().running();
    }

    Set<String> buckets(String connectionName) {
        return watches.stream()
            .filter(watch -> watch.connectionName().equals(connectionName))
            .map(Watch::bucket)
            .collect(Collectors.toUnmodifiableSet());
    }

    List<S> subscriptions(String connectionName, String bucket) {
        List<S> subscriptions = watches.stream()
            .filter(watch -> watch.connectionName().equals(connectionName) && watch.bucket().equals(bucket))
            .map(Watch::subscription)
            .toList();
        if (subscriptions.isEmpty()) {
            throw new IllegalArgumentException("No listener watches the bucket '" + bucket + "' on connection '"
                + connectionName + "'");
        }
        return subscriptions;
    }

    /**
     * Skips the entries which are not delivered yet, and closes the watches once the running ones are done, at the
     * latest after the limit, at once if the limit is not positive. Watches which are started after a {@link #close()}
     * in the meantime stay open.
     *
     * @param limit    How long the running entries are waited for
     * @param executor The executor to close the watches with
     * @return Completes once the watches are closed
     */
    CompletableFuture<Void> drain(Duration limit, Executor executor) {
        WatchDeliveries draining = deliveries.get();
        List<Watch<S>> started = List.copyOf(watches);
        draining.stop();
        if (!limit.isPositive()) {
            close(started, draining);
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> drained = new CompletableFuture<>();
        Runnable closeDrained = () -> {
            close(started, draining);
            drained.complete(null);
        };
        draining.idle()
            .orTimeout(limit.toNanos(), TimeUnit.NANOSECONDS)
            .whenComplete((idle, timeout) -> submit(executor, closeDrained));
        return drained;
    }

    void close() {
        WatchDeliveries closing = deliveries.get();
        closing.stop();
        close(List.copyOf(watches), closing);
        deliveries.set(new WatchDeliveries(beanContext.getConversionService()));
    }

    private void close(List<Watch<S>> closing, WatchDeliveries delivering) {
        closing.forEach(this::unsubscribe);
        delivering.close();
    }

    private void unsubscribe(Watch<S> watch) {
        if (!watches.remove(watch)) {
            return;
        }
        try {
            if (watch.connection().getStatus() != Connection.Status.CLOSED) {
                watch.subscription().unsubscribe();
            }
        } catch (RuntimeException e) {
            LOG.warn("Could not stop watching the bucket '{}' on connection '{}'", watch.bucket(),
                watch.connectionName(), e);
        }
    }

    private static void submit(Executor executor, Runnable task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            LOG.debug("The executor no longer accepts tasks", e);
            task.run();
        }
    }

    private static MessageListenerException startFailure(BucketListenerMethod<?> method, Exception cause) {
        return new MessageListenerException("Could not watch the bucket '" + method.bucket() + "' on connection '"
            + method.connection() + "' with " + method.name() + ": " + cause.getMessage(), cause);
    }

    /**
     * Opens a watch.
     *
     * @param <S> The subscription type
     */
    @FunctionalInterface
    interface WatchCall<S> {
        S watch() throws IOException, JetStreamApiException, InterruptedException;
    }

    private record Watch<S>(String connectionName, String bucket, Connection connection, S subscription) {
    }

}
