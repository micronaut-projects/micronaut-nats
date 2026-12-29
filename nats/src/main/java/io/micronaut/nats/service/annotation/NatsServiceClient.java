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

import io.micronaut.aop.Introduction;
import io.micronaut.context.annotation.AliasFor;
import io.micronaut.messaging.annotation.MessageProducer;
import io.micronaut.nats.annotation.NatsConnection;
import jakarta.inject.Scope;
import jakarta.inject.Singleton;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Implements an interface or abstract class as a client of a NATS service. Each of its {@link NatsEndpoint} methods
 * sends a request to the subject of the endpoint and waits for the reply, also a method that returns nothing. An error
 * reply is thrown as a {@link io.micronaut.nats.service.NatsServiceErrorException}, unless the method returns the
 * {@link io.nats.client.Message}. The name of the service doesn't route the request, and the queue group and the
 * metadata of an endpoint are ignored.
 *
 * @since 5.2.0
 */
@Documented
@Retention(RUNTIME)
@Target(ElementType.TYPE)
@Scope
@Introduction
@Singleton
@MessageProducer
public @interface NatsServiceClient {

    /**
     * @return The name of the service
     */
    String value();

    /**
     * @see NatsConnection#connection()
     * @return The connection to use
     */
    @AliasFor(annotation = NatsConnection.class, member = "connection")
    String connection() default "";
}
