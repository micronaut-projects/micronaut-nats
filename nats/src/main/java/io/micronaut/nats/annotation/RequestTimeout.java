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
package io.micronaut.nats.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * How long a method of a {@link NatsClient} or of a
 * {@link io.micronaut.nats.service.annotation.NatsServiceClient} waits for the reply to its request. It applies only to
 * the methods of these clients that wait for a reply: it has no effect on methods that only publish, on listeners or on
 * JetStream clients. On a method it takes precedence over the type, and both take precedence over the
 * {@code request-timeout} of the connection.
 *
 * @since 5.2.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@Inherited
public @interface RequestTimeout {

    /**
     * @return A positive duration, such as {@code 2s} or {@code 500ms}, or a property placeholder for one
     */
    String value();
}
