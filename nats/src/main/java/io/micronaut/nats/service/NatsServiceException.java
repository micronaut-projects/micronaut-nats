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
package io.micronaut.nats.service;

import io.micronaut.core.util.ArgumentUtils;
import io.micronaut.messaging.exceptions.MessagingException;
import org.jspecify.annotations.Nullable;

/**
 * Thrown by an endpoint of a NATS service to reply with an error. The code and the description are sent as the headers
 * of a service error, so the exception is not passed to the exception handler.
 *
 * @since 5.2.0
 */
public class NatsServiceException extends MessagingException {

    private final int code;

    private final String description;

    private final transient @Nullable Object body;

    /**
     * An error reply without a body.
     *
     * @param code        The error code
     * @param description The error description
     */
    public NatsServiceException(int code, String description) {
        this(code, description, null);
    }

    /**
     * An error reply with a body, which is serialized like the result of an endpoint.
     *
     * @param code        The error code
     * @param description The error description
     * @param body        The body of the reply
     */
    public NatsServiceException(int code, String description, @Nullable Object body) {
        super(description);
        ArgumentUtils.requireNonNull("description", description);
        this.code = code;
        this.description = description;
        this.body = body;
    }

    /**
     * @return The error code
     */
    public int getCode() {
        return code;
    }

    /**
     * The description is sent as a header, so each character other than printable ASCII is replaced, and a description
     * of more than 1024 characters is cut. Use the {@link #getBody() body} for anything else.
     *
     * @return The error description
     */
    public String getDescription() {
        return description;
    }

    /**
     * @return The body of the reply
     */
    public @Nullable Object getBody() {
        return body;
    }
}
