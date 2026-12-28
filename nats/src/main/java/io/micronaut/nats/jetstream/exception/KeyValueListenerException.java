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

import io.micronaut.messaging.exceptions.MessageListenerException;
import io.nats.client.api.KeyValueEntry;

/**
 * Exception thrown when an error occurs processing a key value entry via a
 * {@link io.micronaut.nats.jetstream.annotation.KeyValueListener}.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
public class KeyValueListenerException extends MessageListenerException {

    private final transient Object listener;

    private final transient KeyValueEntry entry;

    /**
     * Creates a new exception.
     *
     * @param message  The message
     * @param cause    The cause
     * @param listener The listener
     * @param entry    The entry
     */
    public KeyValueListenerException(String message, Throwable cause, Object listener, KeyValueEntry entry) {
        super(message, cause);
        this.listener = listener;
        this.entry = entry;
    }

    /**
     * @return The bean that is the listener
     */
    public Object getListener() {
        return listener;
    }

    /**
     * @return The entry that produced the error
     */
    public KeyValueEntry getEntry() {
        return entry;
    }

}
