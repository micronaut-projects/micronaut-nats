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
package io.micronaut.nats.jetstream.annotation;

import io.micronaut.context.annotation.AliasFor;
import io.micronaut.context.annotation.NonBinding;
import io.micronaut.nats.annotation.NatsConnection;
import jakarta.inject.Qualifier;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Refers to a JetStream consumer by its name.
 * <p>
 * At an injection point of a {@link io.nats.client.ConsumerContext}, or of an
 * {@link io.nats.client.OrderedConsumerContext} for an ordered consumer, it selects the consumer. On a factory method or
 * bean of a {@link io.nats.client.api.ConsumerConfiguration} it declares the consumer, which is then created or updated
 * at startup. On a method of a {@link JetStreamListener} bean the messages of the consumer are passed to the method.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Documented
@Qualifier
@Retention(RUNTIME)
@Target({METHOD, PARAMETER, FIELD})
public @interface JetStreamConsumer {

    /**
     * The name of the consumer.
     *
     * @return The name of the consumer.
     */
    @NonBinding
    String value();

    /**
     * The name of the stream of the consumer. Required for a {@link io.nats.client.api.ConsumerConfiguration} bean. At
     * an injection point it is only required for a consumer which is not declared, or whose name is declared for more
     * than one stream.
     *
     * @return The name of the stream.
     */
    @NonBinding
    String stream() default "";

    /**
     * The nats connection to use.
     *
     * @return The connection to use.
     * @see NatsConnection#connection()
     */
    @NonBinding
    @AliasFor(annotation = NatsConnection.class, member = "connection")
    String connection() default "";

    /**
     * How many messages a listener method requests from the server at once, and buffers. Without a value the default of
     * the client is used, limited by the {@code max-batch} of the consumer. Ignored at an injection point and on a
     * {@link io.nats.client.api.ConsumerConfiguration} bean.
     *
     * @return The batch size.
     */
    @NonBinding
    int batchSize() default 0;

}
