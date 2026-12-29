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

import io.micronaut.core.annotation.Experimental;
import io.micronaut.messaging.exceptions.MessageListenerException;
import io.nats.client.api.ObjectInfo;

/**
 * Exception thrown when an error occurs processing an object via a
 * {@link io.micronaut.nats.jetstream.annotation.ObjectStoreListener}.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Experimental
public class ObjectStoreListenerException extends MessageListenerException {

    private final transient Object listener;

    private final transient ObjectInfo objectInfo;

    /**
     * Creates a new exception.
     *
     * @param message    The message
     * @param cause      The cause
     * @param listener   The listener
     * @param objectInfo The object info
     */
    public ObjectStoreListenerException(String message, Throwable cause, Object listener, ObjectInfo objectInfo) {
        super(message, cause);
        this.listener = listener;
        this.objectInfo = objectInfo;
    }

    /**
     * @return The bean that is the listener
     */
    public Object getListener() {
        return listener;
    }

    /**
     * @return The object info that produced the error
     */
    public ObjectInfo getObjectInfo() {
        return objectInfo;
    }

}
