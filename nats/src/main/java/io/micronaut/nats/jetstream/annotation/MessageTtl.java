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

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Sets the time to live of the messages published by a {@link JetStreamClient}.
 *
 * <p>On a method or type the {@link #value()} is a duration like {@code 10s} (placeholders are supported)
 * or {@code never}. On a method argument the annotated value of type {@link java.time.Duration},
 * {@link String} or any type convertible to a duration is used per call and overrides the static value.
 * Arguments of the type {@link io.nats.client.MessageTtl} are detected without the annotation.</p>
 *
 * <p>The ttl is sent as {@code Nats-TTL} header. The stream needs {@code allow-message-ttl} enabled
 * and a NATS server 2.11 or newer. A method annotation overrides the one of the type.</p>
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Documented
@Retention(RUNTIME)
@Target({ElementType.METHOD, ElementType.PARAMETER, ElementType.TYPE})
public @interface MessageTtl {

    /**
     * The time to live of the message like {@code 10s} or {@code never}.
     * Not used on arguments.
     *
     * @return The time to live
     */
    String value() default "";
}
