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

import io.micronaut.context.BeanContext;
import io.micronaut.context.env.Environment;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.nats.annotation.RequestTimeout;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.micronaut.nats.exception.NatsClientException;
import io.micronaut.nats.reactive.ReactivePublisher;
import io.nats.client.Message;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;

import java.time.Duration;
import java.util.Optional;

/**
 * Looks up how long the client methods wait for a reply, which a method, its type or its connection sets.
 *
 * @since 5.2.0
 */
final class RequestTimeouts {

    private final BeanContext beanContext;

    private final ConversionService conversionService;

    RequestTimeouts(BeanContext beanContext, ConversionService conversionService) {
        this.beanContext = beanContext;
        this.conversionService = conversionService;
    }

    static Publisher<Message> request(ReactivePublisher publisher, Message request, @Nullable Duration timeout) {
        return timeout == null ? publisher.publishAndReply(request) : publisher.publishAndReply(request, timeout);
    }

    Optional<Duration> requestTimeout(ExecutableMethod<?, ?> method, String connection) {
        Optional<Duration> timeout = method.stringValue(RequestTimeout.class)
            .map(value -> conversionService.convert(value, Duration.class)
                .orElseThrow(() -> invalidRequestTimeout(method, value)))
            .or(() -> connectionRequestTimeout(method, connection));
        if (timeout.isPresent() && (timeout.get().isZero() || timeout.get().isNegative())) {
            throw invalidRequestTimeout(method, timeout.get());
        }
        return timeout;
    }

    private Optional<Duration> connectionRequestTimeout(ExecutableMethod<?, ?> method, String connection) {
        Optional<Duration> timeout = beanContext
            .findBean(NatsConnectionFactoryConfig.class, Qualifiers.byName(connection))
            .map(NatsConnectionFactoryConfig::getRequestTimeout);
        if (timeout.isEmpty()) {
            String property = NatsConnectionFactoryConfig.PREFIX + '.' + connection + ".request-timeout";
            beanContext.getBean(Environment.class).getProperty(property, String.class).ifPresent(unconvertible -> {
                throw invalidRequestTimeout(method, unconvertible);
            });
        }
        return timeout;
    }

    private static NatsClientException invalidRequestTimeout(ExecutableMethod<?, ?> method, Object value) {
        return new NatsClientException(
            String.format("The request timeout [%s] of method [%s] is not a positive duration", value, method));
    }
}
