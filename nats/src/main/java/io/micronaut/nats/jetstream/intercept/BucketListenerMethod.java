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

import io.micronaut.core.async.publisher.Publishers;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.messaging.exceptions.MessageListenerException;
import io.micronaut.nats.annotation.NatsConnection;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.concurrent.CompletionStage;

/**
 * A listener method that watches a bucket.
 *
 * @param method     The method
 * @param name       The class and method name, for messages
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
            beanDefinition.getBeanType().getSimpleName() + "." + method.getMethodName(),
            method.stringValue(NatsConnection.class, "connection").orElse(NatsConnection.DEFAULT_CONNECTION),
            method.stringValue(annotation).orElse(""));
        if (listener.bucket().isEmpty()) {
            throw listener.invalid("the bucket is missing");
        }
        if (method.isSuspend()) {
            throw listener.invalid("suspend functions are not supported, return a CompletionStage instead");
        }
        if (Publishers.isConvertibleToPublisher(method.getReturnType().getType())) {
            throw listener.invalid("reactive return types are not supported, return a CompletionStage instead");
        }
        return listener;
    }

    MessageListenerException invalid(String problem) {
        return new MessageListenerException("Invalid listener " + name + ": " + problem);
    }

    void invoke(B bean, StageWaits waits, @Nullable Object... arguments) throws Throwable {
        if (method.invoke(bean, arguments) instanceof CompletionStage<?> stage) {
            waits.await(stage);
        }
    }

}
