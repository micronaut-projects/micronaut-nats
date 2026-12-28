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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.nats.exception.NatsClientException;
import io.micronaut.nats.serdes.NatsMessageSerDes;
import io.micronaut.nats.serdes.NatsMessageSerDesRegistry;
import io.nats.client.Message;
import io.nats.service.ServiceReplyMessage;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * Thrown by a method of a {@link io.micronaut.nats.service.annotation.NatsServiceClient} when the service replies with
 * an error. {@link NatsServiceException} is what an endpoint throws to reply with one.
 *
 * @since 5.2.0
 */
public class NatsServiceErrorException extends NatsClientException {

    private final String service;

    private final String endpoint;

    private final @Nullable Integer code;

    private final @Nullable String description;

    private final transient @Nullable Message reply;

    private final transient @Nullable NatsMessageSerDesRegistry serDesRegistry;

    /**
     * @param service        The name of the service
     * @param endpoint       The name of the endpoint
     * @param reply          The error reply
     * @param serDesRegistry The registry to deserialize the body of the reply with
     */
    @Internal
    public NatsServiceErrorException(String service, String endpoint, Message reply,
                                     NatsMessageSerDesRegistry serDesRegistry) {
        this(service, endpoint, new ServiceReplyMessage(reply), reply, serDesRegistry);
    }

    private NatsServiceErrorException(String service, String endpoint, ServiceReplyMessage error, Message reply,
                                      NatsMessageSerDesRegistry serDesRegistry) {
        super(message(service, endpoint, error));
        this.service = service;
        this.endpoint = endpoint;
        this.code = error.getErrorCode();
        this.description = error.getErrorDescription();
        this.reply = reply;
        this.serDesRegistry = serDesRegistry;
    }

    /**
     * @return The name of the service
     */
    public String getService() {
        return service;
    }

    /**
     * @return The name of the endpoint
     */
    public String getEndpoint() {
        return endpoint;
    }

    /**
     * @return The error code, or {@code null} if the reply has none or one that is not a number
     */
    public @Nullable Integer getCode() {
        return code;
    }

    /**
     * @return The error description, or {@code null} if the reply has none
     */
    public @Nullable String getDescription() {
        return description;
    }

    /**
     * @return The error reply, or {@code null} if the exception was deserialized
     */
    public @Nullable Message getReply() {
        return reply;
    }

    /**
     * Like {@link #getBody(Argument)}.
     *
     * @param type The type of the body
     * @param <T>  The type of the body
     * @return The body of the reply
     */
    public <T> Optional<T> getBody(Class<T> type) {
        return getBody(Argument.of(type));
    }

    /**
     * Deserializes the body of the reply, see {@link NatsMessageSerDes}. A body that the deserializer can not decode
     * throws what the deserializer throws, such as a {@link io.micronaut.core.serialize.exceptions.SerializationException}.
     *
     * @param type The type of the body
     * @param <T>  The type of the body
     * @return The body of the reply, or empty if the reply has no body or the exception was deserialized
     * @throws NatsClientException If there is no deserializer for the type
     */
    public <T> Optional<T> getBody(Argument<T> type) {
        if (reply == null || serDesRegistry == null || reply.getData() == null || reply.getData().length == 0) {
            return Optional.empty();
        }
        NatsMessageSerDes<T> serDes = serDesRegistry.findSerdes(type).orElseThrow(
            () -> new NatsClientException(String.format("Could not find a deserializer for [%s]", type.getName())));
        return Optional.ofNullable(serDes.deserialize(reply, type));
    }

    private static String message(String service, String endpoint, ServiceReplyMessage error) {
        StringBuilder message = new StringBuilder("The endpoint ").append(endpoint)
            .append(" of the NATS service ").append(service)
            .append(" replied with the error");
        if (error.getErrorCode() != null) {
            message.append(' ').append(error.getErrorCode());
        }
        if (error.getErrorDescription() != null) {
            message.append(": ").append(error.getErrorDescription());
        }
        return message.toString();
    }
}
