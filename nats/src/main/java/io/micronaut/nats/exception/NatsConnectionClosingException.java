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
package io.micronaut.nats.exception;

import io.nats.client.Message;

import java.util.List;

/**
 * The connection of a request was closed, or is being closed, before a reply arrived.
 *
 * @since 5.2.0
 */
@SuppressWarnings("java:S110")
public class NatsConnectionClosingException extends NatsRequestException {

    /**
     * Creates a new exception.
     *
     * @param message  The message
     * @param cause    The cause
     * @param messages The requests that failed
     */
    public NatsConnectionClosingException(String message, Throwable cause, List<Message> messages) {
        super(message, cause, messages);
    }
}
