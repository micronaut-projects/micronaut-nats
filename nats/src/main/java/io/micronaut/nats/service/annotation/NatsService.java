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
package io.micronaut.nats.service.annotation;

import io.micronaut.context.annotation.AliasFor;
import io.micronaut.context.annotation.Property;
import io.micronaut.messaging.annotation.MessageListener;
import io.micronaut.nats.annotation.NatsConnection;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Makes a bean a NATS service, whose {@link NatsEndpoint} methods answer requests. The service is found by NATS service
 * discovery, for instance with {@code nats service list}.
 *
 * @since 5.2.0
 */
@Documented
@Retention(RUNTIME)
@Target(ElementType.TYPE)
@MessageListener
public @interface NatsService {

    /**
     * @return The name of the service, made of letters, digits, {@code -} and {@code _}
     */
    String name();

    /**
     * @return The semantic version of the service, such as {@code 1.0.0}
     */
    String version();

    /**
     * @return The description of the service
     */
    String description() default "";

    /**
     * @see NatsConnection#connection()
     * @return The connection to use
     */
    @AliasFor(annotation = NatsConnection.class, member = "connection")
    String connection() default "";

    /**
     * @return The queue group of the endpoints which do not have one of their own, by default {@code q}
     */
    String queueGroup() default "";

    /**
     * @return Whether the endpoints without a queue group of their own subscribe without one, so that every instance
     * answers each request. It wins over {@link #queueGroup()}.
     */
    boolean queueGroupDisabled() default false;

    /**
     * The metadata of the service. The {@code name} of a property is the key and its {@code value} the value. Only the
     * value takes placeholders, the name does not, and the {@code defaultValue} is ignored.
     *
     * @return The metadata of the service
     */
    Property[] metadata() default {};
}
