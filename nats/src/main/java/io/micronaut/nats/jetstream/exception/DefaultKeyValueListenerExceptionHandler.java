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
package io.micronaut.nats.jetstream.exception;

import io.micronaut.context.annotation.Primary;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The default ExceptionHandler used when a
 * {@link io.micronaut.nats.jetstream.annotation.KeyValueListener}
 * fails to process a key value entry.
 * By default just logs the error.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Singleton
@Primary
public class DefaultKeyValueListenerExceptionHandler implements KeyValueListenerExceptionHandler {

    private static final Logger LOG =
        LoggerFactory.getLogger(DefaultKeyValueListenerExceptionHandler.class);

    @Override
    public void handle(KeyValueListenerException exception) {
        LOG.error("Error processing an entry for KeyValue listener [{}]", exception.getListener(), exception);
    }
}
