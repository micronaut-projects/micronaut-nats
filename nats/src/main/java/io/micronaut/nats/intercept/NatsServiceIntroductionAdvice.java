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

import io.micronaut.aop.InterceptedMethod;
import io.micronaut.aop.InterceptorBean;
import io.micronaut.aop.MethodInterceptor;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.nats.exception.NatsClientException;
import io.micronaut.nats.observation.NatsObservation;
import io.micronaut.nats.observation.NatsObservers;
import io.micronaut.nats.serdes.NatsMessageSerDes;
import io.micronaut.nats.serdes.NatsMessageSerDesRegistry;
import io.micronaut.nats.service.NatsServiceErrorException;
import io.micronaut.nats.service.annotation.NatsEndpoint;
import io.micronaut.nats.service.annotation.NatsServiceClient;
import io.micronaut.scheduling.TaskExecutors;
import io.nats.client.Message;
import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import io.nats.service.ServiceReplyMessage;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * Implementation of the {@link NatsServiceClient} advice annotation.
 *
 * @since 5.2.0
 */
@Internal
@Singleton
@InterceptorBean(NatsServiceClient.class)
public final class NatsServiceIntroductionAdvice extends AbstractIntroductionAdvice
    implements MethodInterceptor<Object, Object> {

    private final Map<ClientMethodKey, ServiceClientMethod> methods = new ConcurrentHashMap<>();

    private final RequestTimeouts requestTimeouts;

    private final NatsObservers observers;

    /**
     * @param beanContext       The bean context
     * @param conversionService The conversion service
     * @param serDesRegistry    The serialization/deserialization registry
     * @param executorService   The executor to execute reactive operations on
     * @param observers         The observers of the calls
     */
    public NatsServiceIntroductionAdvice(BeanContext beanContext,
                                         ConversionService conversionService,
                                         NatsMessageSerDesRegistry serDesRegistry,
                                         @Named(TaskExecutors.BLOCKING) ExecutorService executorService,
                                         NatsObservers observers) {
        super(beanContext, executorService, conversionService, serDesRegistry);
        this.requestTimeouts = new RequestTimeouts(beanContext, conversionService);
        this.observers = observers;
    }

    @Override
    public Object intercept(MethodInvocationContext<Object, Object> context) {
        if (!context.hasAnnotation(NatsServiceClient.class)) {
            return context.proceed();
        }
        InterceptedMethod intercepted = InterceptedMethod.of(context, conversionService);
        try {
            ClientMethodKey key = new ClientMethodKey(context.getTarget().getClass(), context.getExecutableMethod());
            ServiceClientMethod method = methods.computeIfAbsent(key, this::serviceClientMethod);
            Mono<Object> result = call(method, request(context, method));
            boolean blocking = intercepted.resultType() == InterceptedMethod.ResultType.SYNCHRONOUS;
            return handleResult(intercepted, blocking ? result : result.subscribeOn(scheduler));
        } catch (Exception e) {
            return intercepted.handleException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private ServiceClientMethod serviceClientMethod(ClientMethodKey key) {
        ExecutableMethod<?, ?> method = key.method();
        String service = method.stringValue(NatsServiceClient.class).orElse("");
        if (!method.hasAnnotation(NatsEndpoint.class)) {
            throw new NatsClientException(String.format(
                "The method [%s] of the NATS service [%s] has no @NatsEndpoint annotation", method, service));
        }
        String endpoint = method.stringValue(NatsEndpoint.class, "name")
            .filter(StringUtils::hasText)
            .orElse(method.getMethodName());
        String subject = method.stringValue(NatsEndpoint.class, "subject").orElse("");
        String connection = connectionName(method);
        Argument<?> body = ServiceClientMethod.bodyArgument(method);
        NatsMessageSerDes<Object> serDes = body == null ? null : (NatsMessageSerDes<Object>) bodySerDes(body);
        Argument<?> resultType = ListenerResults.resultType(method);
        return new ServiceClientMethod(service, endpoint, connection, subject, methodHeaders(method), body, serDes,
            resultType == null ? Argument.OBJECT_ARGUMENT : resultType, reactivePublisher(connection),
            requestTimeouts.requestTimeout(method, connection).orElse(null));
    }

    private Message request(MethodInvocationContext<Object, Object> context, ServiceClientMethod method) {
        Headers headers = new Headers(method.headers());
        bindHeaders(context, headers);
        return NatsMessage.builder()
            .subject(subject(context, method))
            .headers(headers)
            .data(body(context, method))
            .build();
    }

    private String subject(MethodInvocationContext<Object, Object> context, ServiceClientMethod method) {
        return findSubjectKey(context)
            .filter(StringUtils::hasText)
            .orElseGet(() -> declaredSubject(method));
    }

    private static String declaredSubject(ServiceClientMethod method) {
        if (method.hasWildcards()) {
            throw new NatsClientException(String.format(
                "The subject [%s] of the endpoint [%s] of the NATS service [%s] has wildcards: "
                    + "pass the subject to request as a @Subject argument",
                method.subject(), method.endpoint(), method.service()));
        }
        return method.subject();
    }

    private static byte @Nullable [] body(MethodInvocationContext<Object, Object> context,
                                          ServiceClientMethod method) {
        Argument<?> argument = method.bodyArgument();
        NatsMessageSerDes<Object> serDes = method.serDes();
        if (argument == null || serDes == null) {
            return null;
        }
        return serDes.serialize(context.getParameterValueMap().get(argument.getName()));
    }

    private Mono<Object> call(ServiceClientMethod method, Message request) {
        return observed(method, Mono.from(RequestTimeouts.request(method.publisher(), request, method.timeout()))
            .flatMap(reply -> result(method, reply)));
    }

    private Mono<Object> observed(ServiceClientMethod method, Mono<Object> call) {
        return Mono.defer(() -> {
            NatsObservation observation =
                observers.serviceClient(method.connection(), method.service(), method.endpoint());
            return call
                .doOnSuccess(result -> observation.complete(null))
                .doOnError(observation::complete)
                .doOnCancel(() -> observation.complete(new CancellationException()));
        });
    }

    private Mono<Object> result(ServiceClientMethod method, Message reply) {
        if (method.returnsMessage()) {
            return Mono.just(reply);
        }
        if (new ServiceReplyMessage(reply).isError()) {
            return Mono.error(
                new NatsServiceErrorException(method.service(), method.endpoint(), reply, serDesRegistry));
        }
        return method.isVoid() ? Mono.empty() : Mono.justOrEmpty(deserialize(reply, method.resultType()));
    }

    @SuppressWarnings("unchecked")
    private @Nullable Object deserialize(Message reply, Argument<?> type) {
        Argument<Object> resultType = (Argument<Object>) type;
        NatsMessageSerDes<Object> serDes = serDesRegistry.findSerdes(resultType).orElseThrow(
            () -> new NatsClientException(String.format("Could not find a deserializer for [%s]", type.getName())));
        return serDes.deserialize(reply, resultType);
    }

    /**
     * A method that clients inherit from the same interface is equal for all of them, but not what they annotate.
     *
     * @param client The class of the client
     * @param method The method
     */
    private record ClientMethodKey(Class<?> client, ExecutableMethod<?, ?> method) {
    }
}
