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

import io.micronaut.core.util.StringUtils;
import io.micronaut.nats.exception.NatsListenerException;
import io.nats.client.Connection;
import io.nats.client.impl.Headers;
import io.nats.service.ServiceMessage;
import org.jspecify.annotations.Nullable;

import java.util.regex.Pattern;

/**
 * The reply of an endpoint to a request.
 *
 * @param body        The body of the reply
 * @param code        The error code, {@code null} for a successful reply
 * @param description The error description, {@code null} for a successful reply
 * @param error       Why the endpoint replies with an error, {@code null} for a successful reply
 * @param failure     The unexpected error that the exception handler is given, if there is one
 * @since 5.2.0
 */
@SuppressWarnings("java:S6218")
record EndpointReply(byte @Nullable [] body,
                     @Nullable Integer code,
                     @Nullable String description,
                     @Nullable Throwable error,
                     @Nullable NatsListenerException failure) {

    private static final int MAX_DESCRIPTION_LENGTH = 1024;

    private static final String ELLIPSIS = "...";

    private static final Pattern WHITESPACE_CONTROLS = Pattern.compile("[\\r\\n\\t]+");

    private static final Pattern UNPRINTABLE = Pattern.compile("[^\\x20-\\x7E]");

    static EndpointReply success(byte @Nullable [] body) {
        return new EndpointReply(body, null, null, null, null);
    }

    static EndpointReply error(NatsServiceException error, byte @Nullable [] body) {
        return new EndpointReply(body, error.getCode(), headerText(error.getDescription()), error, null);
    }

    static EndpointReply failed(int code, String description, NatsListenerException failure) {
        return new EndpointReply(null, code, headerText(description), failure.getCause(), failure);
    }

    void sendTo(EndpointRequest request) {
        if (StringUtils.isEmpty(request.getReplyTo())) {
            return;
        }
        Thread.interrupted();
        respond(request.serviceMessage(), request.getConnection());
    }

    private void respond(ServiceMessage message, Connection connection) {
        if (code == null || description == null) {
            message.respond(connection, body, (Headers) null);
        } else {
            message.respondError(connection, code, description, body, (Headers) null);
        }
    }

    private static String headerText(String text) {
        String singleLine = WHITESPACE_CONTROLS.matcher(text).replaceAll(" ");
        String printable = UNPRINTABLE.matcher(singleLine).replaceAll("?");
        if (printable.length() <= MAX_DESCRIPTION_LENGTH) {
            return printable;
        }
        return printable.substring(0, MAX_DESCRIPTION_LENGTH - ELLIPSIS.length()) + ELLIPSIS;
    }
}
