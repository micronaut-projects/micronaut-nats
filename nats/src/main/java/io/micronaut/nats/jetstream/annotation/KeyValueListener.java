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
import io.micronaut.context.annotation.Executable;
import io.micronaut.nats.annotation.NatsConnection;
import io.nats.client.api.KeyValueWatchOption;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Method level annotation to watch the entries of a key value bucket. The method is called for every entry the watch
 * delivers. Unless {@code use-dispatcher-with-executor} is enabled on the connection, it is called for one entry at a
 * time, and a returned {@code CompletionStage} or reactive type, and the result of a Kotlin {@code suspend} function,
 * are waited for before the next entry.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Documented
@Retention(RUNTIME)
@Target(METHOD)
@Executable(processOnStartup = true)
public @interface KeyValueListener {

    /**
     * The name of the key value store/bucket.
     * @return The name of the key value store.
     */
    String value() default "";

    /**
     * This is an alias for value.
     * @return the bucket name to use.
     */
    @AliasFor(member = "value")
    String bucket() default "";

    /**
     * The keys to watch, wildcards included. All keys are watched if none is given.
     * @return The keys to watch.
     */
    String[] keys() default {};

    /**
     * The options of the watch.
     * @return The watch options.
     */
    KeyValueWatchOption[] options() default {};

    /**
     * The nats connection to use.
     * @return The connection to use.
     * @see NatsConnection#connection()
     */
    @AliasFor(annotation = NatsConnection.class, member = "connection")
    String connection() default "";

}
