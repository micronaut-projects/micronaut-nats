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

import io.micronaut.context.annotation.Executable;
import io.micronaut.context.annotation.Property;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Makes a method of a {@link NatsService} an endpoint, which replies to each request with what the method returns. It
 * can be declared on the method of an interface that the service implements. The reply to a method that returns nothing
 * or {@code null} is empty. A {@link io.nats.client.Subscription} argument is not supported.
 * <p>
 * On a method of a {@link NatsServiceClient} it declares the request that the method sends.
 *
 * @since 5.2.0
 */
@Documented
@Retention(RUNTIME)
@Target(ElementType.METHOD)
@Inherited
@Executable
public @interface NatsEndpoint {

    /**
     * @return The subject to subscribe to
     */
    String subject();

    /**
     * @return The name of the endpoint, made of letters, digits, {@code -} and {@code _}, by default the name of the
     * method
     */
    String name() default "";

    /**
     * @return The queue group of the endpoint, by default the one of the service
     */
    String queueGroup() default "";

    /**
     * @return Whether the endpoint subscribes without a queue group, so that every instance answers each request. It
     * wins over {@link #queueGroup()}.
     */
    boolean queueGroupDisabled() default false;

    /**
     * The metadata of the endpoint. The {@code name} of a property is the key and its {@code value} the value. Only the
     * value takes placeholders, the name does not, and the {@code defaultValue} is ignored.
     *
     * @return The metadata of the endpoint
     */
    Property[] metadata() default {};
}
