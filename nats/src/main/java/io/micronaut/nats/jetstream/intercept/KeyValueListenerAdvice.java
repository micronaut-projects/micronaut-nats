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
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.processor.ExecutableMethodProcessor;
import io.micronaut.core.annotation.Internal;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.intercept.ListenerResults;
import io.micronaut.nats.jetstream.KeyValueFactory;
import io.micronaut.nats.jetstream.KeyValueListenerRegistry;
import io.micronaut.nats.jetstream.annotation.KeyValueListener;
import io.micronaut.nats.jetstream.bind.KeyValueEntryBinder;
import io.micronaut.nats.jetstream.exception.KeyValueListenerException;
import io.micronaut.nats.jetstream.exception.KeyValueListenerExceptionHandler;
import io.micronaut.nats.serdes.NatsMessageSerDesRegistry;
import io.nats.client.KeyValue;
import io.nats.client.api.KeyValueEntry;
import io.nats.client.api.KeyValueWatchOption;
import io.nats.client.api.KeyValueWatcher;
import io.nats.client.impl.NatsKeyValueWatchSubscription;
import jakarta.inject.Singleton;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * An {@link ExecutableMethodProcessor} that watches a key value bucket for every method annotated with
 * {@link KeyValueListener}.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
@Bean(preDestroy = "close")
public class KeyValueListenerAdvice
    implements ExecutableMethodProcessor<KeyValueListener>, KeyValueListenerRegistry, AutoCloseable {

    private final BeanContext beanContext;

    private final KeyValueFactory keyValueFactory;

    private final NatsMessageSerDesRegistry serDesRegistry;

    private final KeyValueListenerExceptionHandler exceptionHandler;

    private final BucketWatches<NatsKeyValueWatchSubscription> watches;

    /**
     * Default constructor.
     *
     * @param beanContext      The bean context
     * @param keyValueFactory  The factory of the buckets
     * @param serDesRegistry   The serializers that read the values
     * @param exceptionHandler The exception handler to use if the listener isn't a handler
     */
    public KeyValueListenerAdvice(BeanContext beanContext, KeyValueFactory keyValueFactory,
        NatsMessageSerDesRegistry serDesRegistry, KeyValueListenerExceptionHandler exceptionHandler) {
        this.beanContext = beanContext;
        this.keyValueFactory = keyValueFactory;
        this.serDesRegistry = serDesRegistry;
        this.exceptionHandler = exceptionHandler;
        this.watches = new BucketWatches<>(beanContext);
    }

    @Override
    public <B> void process(BeanDefinition<B> beanDefinition, ExecutableMethod<B, ?> method) {
        try {
            listen(beanDefinition, method);
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    @Override
    public Set<String> getBuckets() {
        return getBuckets(NatsConnection.DEFAULT_CONNECTION);
    }

    @Override
    public Set<String> getBuckets(String connectionName) {
        return watches.buckets(connectionName);
    }

    @Override
    public List<NatsKeyValueWatchSubscription> getSubscriptions(String bucket) {
        return getSubscriptions(NatsConnection.DEFAULT_CONNECTION, bucket);
    }

    @Override
    public List<NatsKeyValueWatchSubscription> getSubscriptions(String connectionName, String bucket) {
        return watches.subscriptions(connectionName, bucket);
    }

    @Override
    public void close() {
        watches.close();
    }

    private <B> void listen(BeanDefinition<B> beanDefinition, ExecutableMethod<B, ?> method) {
        BucketListenerMethod<B> listener = BucketListenerMethod.of(beanDefinition, method, KeyValueListener.class);
        String[] keys = method.stringValues(KeyValueListener.class, "keys");
        KeyValueWatchOption[] options = method.enumValues(KeyValueListener.class, "options", KeyValueWatchOption.class);
        List<KeyValueWatchOption> chosen = Arrays.asList(options);
        if (chosen.contains(KeyValueWatchOption.UPDATES_ONLY) && chosen.contains(KeyValueWatchOption.INCLUDE_HISTORY)) {
            throw listener.invalid("UPDATES_ONLY and INCLUDE_HISTORY cannot be combined");
        }
        KeyValueEntryBinder binder = binder(listener);
        if (chosen.contains(KeyValueWatchOption.META_ONLY) && binder.bindsValue()) {
            throw listener.invalid("META_ONLY delivers no values, remove the value parameter");
        }
        B bean = beanContext.getBean(beanDefinition);
        watches.start(listener, () -> {
            KeyValue keyValue = keyValueFactory.getKeyValue(listener.connection(), listener.bucket());
            KeyValueWatcher watcher = watcher(listener, bean, binder);
            return keys.length == 0
                ? keyValue.watchAll(watcher, options)
                : keyValue.watch(List.of(keys), watcher, options);
        });
    }

    private KeyValueEntryBinder binder(BucketListenerMethod<?> listener) {
        try {
            return KeyValueEntryBinder.of(listener.arguments(), serDesRegistry);
        } catch (IllegalArgumentException e) {
            throw listener.invalid(e.getMessage());
        }
    }

    private <B> KeyValueWatcher watcher(BucketListenerMethod<B> listener, B bean, KeyValueEntryBinder binder) {
        ListenerResults results = watches.results();
        return new KeyValueWatcher() {
            @Override
            public void watch(KeyValueEntry entry) {
                if (binder.accepts(entry)) {
                    deliver(listener, bean, binder, results, entry);
                }
            }

            @Override
            public void endOfData() {
            }
        };
    }

    private <B> void deliver(BucketListenerMethod<B> listener, B bean, KeyValueEntryBinder binder,
        ListenerResults results, KeyValueEntry entry) {
        try {
            listener.invoke(bean, results, binder.bind(entry));
        } catch (Throwable e) {
            handleException(new KeyValueListenerException("An error occurred processing the key '" + entry.getKey()
                + "' of the bucket '" + listener.bucket() + "' with " + listener.name(), e, bean, entry));
        }
    }

    private void handleException(KeyValueListenerException exception) {
        if (exception.getListener() instanceof KeyValueListenerExceptionHandler handler) {
            handler.handle(exception);
        } else {
            exceptionHandler.handle(exception);
        }
    }

}
