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

import io.micronaut.core.bind.BoundExecutable;
import io.micronaut.core.bind.DefaultExecutableBinder;
import io.micronaut.core.serialize.exceptions.SerializationException;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.nats.bind.NatsBinderRegistry;
import io.micronaut.nats.exception.NatsListenerException;
import io.micronaut.nats.exception.NatsListenerExceptionHandler;
import io.micronaut.nats.intercept.ListenerResults;
import io.micronaut.nats.observation.NatsObservation;
import io.micronaut.nats.serdes.NatsMessageSerDes;
import io.micronaut.nats.serdes.NatsMessageSerDesRegistry;
import io.nats.client.Message;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Handles the requests of one endpoint: it binds the arguments, calls the method and replies. Each request with a reply
 * subject gets one reply, so nothing is thrown once it is sent, as jnats would answer that with another one. An
 * interrupt that the method leaves behind is cleared, as jnats would discard the reply and stop the dispatcher.
 * The reply to an unexpected error does not say what it is, which only the exception handler is told.
 *
 * @since 5.2.0
 */
final class EndpointHandler {

    private static final Logger LOG = LoggerFactory.getLogger(EndpointHandler.class);

    private final Object bean;

    private final ExecutableMethod<Object, ?> method;

    private final NatsBinderRegistry binderRegistry;

    private final NatsMessageSerDesRegistry serDesRegistry;

    private final NatsListenerExceptionHandler exceptionHandler;

    private final ListenerResults results;

    private final Supplier<NatsObservation> observations;

    private final @Nullable Argument<?> resultType;

    private final boolean isVoid;

    EndpointHandler(Object bean,
                    ExecutableMethod<Object, ?> method,
                    NatsBinderRegistry binderRegistry,
                    NatsMessageSerDesRegistry serDesRegistry,
                    NatsListenerExceptionHandler exceptionHandler,
                    ListenerResults results,
                    Supplier<NatsObservation> observations) {
        this.bean = bean;
        this.method = method;
        this.binderRegistry = binderRegistry;
        this.serDesRegistry = serDesRegistry;
        this.exceptionHandler = exceptionHandler;
        this.results = results;
        this.observations = observations;
        this.resultType = ListenerResults.resultType(method);
        this.isVoid = resultType != null
            && (resultType.getType() == Void.class || resultType.getType() == void.class);
    }

    void handle(EndpointRequest request) {
        try {
            NatsObservation observation = observe();
            EndpointReply reply = send(request, reply(request));
            complete(observation, reply.error());
            NatsListenerException failure = reply.failure();
            if (failure != null) {
                handleException(failure);
            }
        } finally {
            Thread.interrupted();
        }
    }

    @SuppressWarnings("java:S1181")
    private NatsObservation observe() {
        try {
            return observations.get();
        } catch (Throwable e) {
            LOG.warn("Failed to start the observation of the NATS endpoint {}.{}",
                method.getDeclaringType().getName(), method.getMethodName(), e);
            return error -> { };
        }
    }

    @SuppressWarnings("java:S1181")
    private void complete(NatsObservation observation, @Nullable Throwable error) {
        try {
            observation.complete(error);
        } catch (Throwable e) {
            LOG.warn("Failed to complete the observation of the NATS endpoint {}.{}",
                method.getDeclaringType().getName(), method.getMethodName(), e);
        }
    }

    @SuppressWarnings("java:S1181")
    private EndpointReply send(EndpointRequest request, EndpointReply reply) {
        try {
            reply.sendTo(request);
            return reply;
        } catch (Throwable e) {
            NatsListenerException failure = reply.failure();
            if (failure != null) {
                failure.addSuppressed(e);
                return reply;
            }
            if (reply.error() != null) {
                e.addSuppressed(reply.error());
            }
            return send(request, internalError("An error occurred sending the reply", e, request));
        }
    }

    @SuppressWarnings("java:S1181")
    private EndpointReply reply(EndpointRequest request) {
        try {
            CompletableFuture<Object> suspended = method.isSuspend() ? new CompletableFuture<>() : null;
            BoundExecutable<Object, ?> bound;
            try {
                bound = bind(request, suspended);
            } catch (NatsServiceException e) {
                return serviceError(e, request);
            } catch (Exception e) {
                return invalidRequest(e, request);
            }
            Object returnedValue = results.await(bound.invoke(bean), suspended);
            return EndpointReply.success(isVoid ? null : serialize(returnedValue, resultType));
        } catch (NatsServiceException e) {
            return serviceError(e, request);
        } catch (Throwable e) {
            return internalError("An error occurred processing the message", e, request);
        }
    }

    private BoundExecutable<Object, ?> bind(EndpointRequest request, @Nullable CompletableFuture<Object> suspended) {
        DefaultExecutableBinder<Message> binder = suspended == null
            ? new DefaultExecutableBinder<>() : ListenerResults.continuationBinder(method, suspended);
        return binder.bind(method, binderRegistry, request);
    }

    @SuppressWarnings("java:S1181")
    private EndpointReply serviceError(NatsServiceException error, EndpointRequest request) {
        try {
            return EndpointReply.error(error, serialize(error.getBody(), null));
        } catch (Throwable e) {
            e.addSuppressed(error);
            return internalError("An error occurred serializing the body of the error", e, request);
        }
    }

    @SuppressWarnings("unchecked")
    private byte @Nullable [] serialize(@Nullable Object value, @Nullable Argument<?> declaredType) {
        if (value == null) {
            return null;
        }
        Argument<?> type = declaredType != null ? declaredType : Argument.of(value.getClass());
        NatsMessageSerDes<Object> serDes = serDesRegistry.findSerdes(type)
            .map(NatsMessageSerDes.class::cast)
            .orElseThrow(() -> new SerializationException(
                "Could not find a serializer for the result of type [" + value.getClass().getName() + "]"));
        return serDes.serialize(value);
    }

    private EndpointReply invalidRequest(Throwable error, EndpointRequest request) {
        return EndpointReply.failed(400, "Invalid request",
            new NatsListenerException("An error occurred binding the message to the method", error, bean, request));
    }

    private EndpointReply internalError(String message, Throwable error, EndpointRequest request) {
        return EndpointReply.failed(500, "Internal error",
            new NatsListenerException(message, error, bean, request));
    }

    @SuppressWarnings("java:S1181")
    private void handleException(NatsListenerException exception) {
        try {
            if (exception.getListener() instanceof NatsListenerExceptionHandler listener) {
                listener.handle(exception);
            } else {
                exceptionHandler.handle(exception);
            }
        } catch (Throwable e) {
            if (e != exception) {
                e.addSuppressed(exception);
            }
            LOG.error("Failed to handle an error of the NATS endpoint {}.{}",
                method.getDeclaringType().getName(), method.getMethodName(), e);
        }
    }
}
