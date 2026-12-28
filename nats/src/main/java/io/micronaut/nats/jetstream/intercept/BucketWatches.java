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
import io.micronaut.nats.intercept.ListenerResults;
import io.nats.client.Connection;
import io.nats.client.JetStreamApiException;
import io.nats.client.impl.NatsWatchSubscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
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

    private volatile ListenerResults results;

    BucketWatches(BeanContext beanContext) {
        this.beanContext = beanContext;
        this.results = new ListenerResults(beanContext.getConversionService());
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

    ListenerResults results() {
        return results;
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

    void close() {
        for (Watch<S> watch : watches) {
            try {
                if (watch.connection().getStatus() != Connection.Status.CLOSED) {
                    watch.subscription().unsubscribe();
                }
            } catch (RuntimeException e) {
                LOG.warn("Could not stop watching the bucket '{}' on connection '{}'", watch.bucket(),
                    watch.connectionName(), e);
            }
        }
        watches.clear();
        results.close();
        results = new ListenerResults(beanContext.getConversionService());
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
