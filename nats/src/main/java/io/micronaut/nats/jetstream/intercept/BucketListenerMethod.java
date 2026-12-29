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

import io.micronaut.core.type.Argument;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.messaging.exceptions.MessageListenerException;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.intercept.ListenerResults;
import io.micronaut.nats.observation.NatsObservers;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

/**
 * A listener method that watches a bucket.
 *
 * @param method     The method
 * @param name       The class and method name, for messages and the observers
 * @param connection The connection name
 * @param bucket     The bucket name
 * @param <B>        The bean type
 * @author Joachim Grimm
 * @since 5.2.0
 */
record BucketListenerMethod<B>(ExecutableMethod<B, ?> method, String name, String connection, String bucket) {

    static <B> BucketListenerMethod<B> of(BeanDefinition<B> beanDefinition, ExecutableMethod<B, ?> method,
        Class<? extends Annotation> annotation) {
        BucketListenerMethod<B> listener = new BucketListenerMethod<>(method,
            NatsObservers.listenerName(beanDefinition, method),
            method.stringValue(NatsConnection.class, "connection").orElse(NatsConnection.DEFAULT_CONNECTION),
            method.stringValue(annotation).orElse(""));
        if (listener.bucket().isEmpty()) {
            throw listener.invalid("the bucket is missing");
        }
        return listener;
    }

    MessageListenerException invalid(String problem) {
        return new MessageListenerException("Invalid listener " + name + ": " + problem);
    }

    /**
     * @return The parameters of the method, without the continuation of a {@code suspend} function
     */
    @SuppressWarnings("java:S1452")
    Argument<?>[] arguments() {
        Argument<?>[] arguments = method.getArguments();
        return method.isSuspend() ? Arrays.copyOf(arguments, arguments.length - 1) : arguments;
    }

    void invoke(B bean, ListenerResults results, @Nullable Object... arguments) throws Throwable {
        if (method.isSuspend()) {
            CompletableFuture<Object> suspended = new CompletableFuture<>();
            @Nullable Object[] continued = Arrays.copyOf(arguments, arguments.length + 1);
            continued[arguments.length] = ListenerResults.continuation(suspended);
            results.await(method.invoke(bean, continued), suspended);
        } else {
            results.await(method.invoke(bean, arguments));
        }
    }

}
