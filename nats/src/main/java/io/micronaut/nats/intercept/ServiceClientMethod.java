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
package io.micronaut.nats.intercept;

import io.micronaut.core.bind.annotation.Bindable;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.messaging.annotation.MessageBody;
import io.micronaut.messaging.annotation.MessageHeader;
import io.micronaut.nats.annotation.Subject;
import io.micronaut.nats.exception.NatsClientException;
import io.micronaut.nats.reactive.ReactivePublisher;
import io.micronaut.nats.serdes.NatsMessageSerDes;
import io.nats.client.Message;
import io.nats.client.impl.Headers;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

/**
 * What a method of a NATS service client sends and what it returns.
 *
 * @param service      The name of the service
 * @param endpoint     The name of the endpoint
 * @param connection   The name of the connection
 * @param subject      The subject of the endpoint
 * @param headers      The headers that the annotations of the method declare, to be copied for each request
 * @param bodyArgument The argument that is sent as the body, {@code null} to send an empty one
 * @param serDes       The serializer of the body, {@code null} without a body argument
 * @param resultType   The type that the reply is deserialized to
 * @param publisher    The publisher of the connection
 * @param timeout      How long to wait for the reply, {@code null} to leave it to jnats
 * @since 5.2.0
 */
record ServiceClientMethod(String service,
                           String endpoint,
                           String connection,
                           String subject,
                           Headers headers,
                           @Nullable Argument<?> bodyArgument,
                           @Nullable NatsMessageSerDes<Object> serDes,
                           Argument<?> resultType,
                           ReactivePublisher publisher,
                           @Nullable Duration timeout) {

    /**
     * @param method A client method
     * @return The argument that is the body, {@code null} if there is none
     * @throws NatsClientException If an argument is neither a subject, a header nor the only body
     */
    @SuppressWarnings("java:S1452")
    static @Nullable Argument<?> bodyArgument(ExecutableMethod<?, ?> method) {
        Argument<?>[] declared = method.getArguments();
        Argument<?>[] arguments = method.isSuspend() ? Arrays.copyOf(declared, declared.length - 1) : declared;
        Optional<Argument<?>> body = Arrays.stream(arguments)
            .filter(argument -> argument.getAnnotationMetadata().hasAnnotation(MessageBody.class))
            .findFirst()
            .or(() -> Arrays.stream(arguments)
                .filter(argument -> !argument.getAnnotationMetadata().hasStereotype(Bindable.class)
                    && !isSubjectOrHeader(argument))
                .findFirst());
        for (Argument<?> argument : arguments) {
            if (body.orElse(null) != argument && !isSubjectOrHeader(argument)) {
                throw new NatsClientException(String.format(
                    "The argument [%s] of method [%s] can not be sent: it is not a subject, a header or the only body",
                    argument.getName(), method));
            }
        }
        return body.orElse(null);
    }

    private static boolean isSubjectOrHeader(Argument<?> argument) {
        return argument.getAnnotationMetadata().hasAnnotation(Subject.class)
            || argument.getAnnotation(MessageHeader.class) != null
            || argument.getType() == Headers.class;
    }

    boolean isVoid() {
        return resultType.getType() == void.class || resultType.getType() == Void.class;
    }

    boolean returnsMessage() {
        return resultType.getType() == Message.class;
    }

    boolean hasWildcards() {
        return Arrays.stream(subject.split("\\."))
            .anyMatch(token -> token.equals("*") || token.equals(">"));
    }
}
