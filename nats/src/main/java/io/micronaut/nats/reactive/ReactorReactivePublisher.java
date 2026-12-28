/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.nats.reactive;

import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Internal;
import io.micronaut.nats.exception.NatsConnectionClosingException;
import io.micronaut.nats.exception.NatsNoRespondersException;
import io.micronaut.nats.exception.NatsRequestException;
import io.micronaut.nats.exception.NatsRequestTimeoutException;
import io.nats.client.Connection;
import io.nats.client.JetStreamStatusException;
import io.nats.client.Message;
import io.nats.client.support.NatsRequestCompletableFuture;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

/**
 * @author jgrimm
 */

@Internal
@EachBean(Connection.class)
public class ReactorReactivePublisher implements ReactivePublisher {

    private final Mono<Connection> connection;

    /**
     * Constructor.
     * @param connection The given connection
     */
    public ReactorReactivePublisher(@Parameter Connection connection) {
        this.connection = Mono.just(connection);
    }

    @Override
    public Publisher<Void> publish(Message message) {
        return connection.flatMap(con -> Mono.create(subscriber -> {
            con.publish(message);
            subscriber.success();
        }));
    }

    @Override
    public Publisher<Message> publishAndReply(Message message) {
        return connection.flatMap(con -> request(con, message, null));
    }

    @Override
    public Publisher<Message> publishAndReply(Message message, Duration timeout) {
        return connection.flatMap(con -> request(con, message, timeout));
    }

    private static Mono<Message> request(Connection connection, Message message, @Nullable Duration timeout) {
        CompletableFuture<Message> request;
        try {
            request = timeout == null ? connection.request(message) : connection.requestWithTimeout(message, timeout);
        } catch (RuntimeException e) {
            return Mono.error(rejected(connection, message, e));
        }
        Mono<Message> reply = Mono.fromFuture(request);
        if (timeout != null) {
            reply = reply.timeout(timeout);
        }
        return reply.onErrorMap(failure -> failed(request, message, failure));
    }

    private static NatsRequestException rejected(Connection connection, Message message, RuntimeException failure) {
        if (failure instanceof IllegalStateException
            && (connection.getStatus() == Connection.Status.CLOSED
                || "Connection is Draining".equals(failure.getMessage()))) {
            return closing(message, failure);
        }
        return unclassified(message, failure);
    }

    private static NatsRequestException failed(CompletableFuture<Message> request, Message message, Throwable failure) {
        NatsRequestCompletableFuture natsRequest =
            request instanceof NatsRequestCompletableFuture future ? future : null;
        if (failure instanceof TimeoutException || natsRequest != null && natsRequest.wasCancelledTimedOut()) {
            return new NatsRequestTimeoutException(
                String.format("No reply to the request with subject [%s] in time", message.getSubject()),
                failure, List.of(message));
        }
        if (natsRequest != null && natsRequest.wasCancelledClosing()) {
            return closing(message, failure);
        }
        if (failure instanceof JetStreamStatusException status && status.getStatus().getCode() == 503
            || failure instanceof CancellationException && natsRequest != null) {
            return new NatsNoRespondersException(
                String.format("There is no responder for the subject [%s]", message.getSubject()),
                failure, List.of(message));
        }
        return unclassified(message, failure);
    }

    private static NatsConnectionClosingException closing(Message message, Throwable failure) {
        return new NatsConnectionClosingException(
            String.format("The connection was closed before a reply to the request with subject [%s]",
                message.getSubject()),
            failure, List.of(message));
    }

    private static NatsRequestException unclassified(Message message, Throwable failure) {
        return new NatsRequestException(
            String.format("The request with subject [%s] failed", message.getSubject()),
            failure, List.of(message));
    }

}
