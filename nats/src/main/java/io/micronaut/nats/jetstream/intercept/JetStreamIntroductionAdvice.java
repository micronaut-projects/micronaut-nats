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
package io.micronaut.nats.jetstream.intercept;

import io.micronaut.aop.InterceptedMethod;
import io.micronaut.aop.InterceptorBean;
import io.micronaut.aop.MethodInterceptor;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.nats.exception.NatsClientException;
import io.micronaut.nats.intercept.AbstractIntroductionAdvice;
import io.micronaut.nats.intercept.StaticPublisherState;
import io.micronaut.nats.jetstream.annotation.JetStreamClient;
import io.micronaut.nats.jetstream.annotation.MessageTtl;
import io.micronaut.nats.jetstream.reactive.ReactivePublisher;
import io.micronaut.nats.observation.NatsObservation;
import io.micronaut.nats.observation.NatsObservers;
import io.micronaut.nats.serdes.NatsMessageSerDesRegistry;
import io.micronaut.scheduling.TaskExecutors;
import io.nats.client.Message;
import io.nats.client.PublishOptions;
import io.nats.client.api.PublishAck;
import io.nats.client.impl.Headers;
import io.nats.client.support.NatsJetStreamConstants;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * Implementation of the {@link JetStreamClient} advice annotation.
 *
 * @author jgrimm
 * @since 1.0.0
 */
@Singleton
@InterceptorBean(JetStreamClient.class)
public class JetStreamIntroductionAdvice extends AbstractIntroductionAdvice implements MethodInterceptor<Object, Object> {

    private static final Logger LOG = LoggerFactory.getLogger(JetStreamIntroductionAdvice.class);

    private static final String NEVER = "never";

    private final Map<ExecutableMethod<?, ?>, JetStreamPublisherState> publisherCache =
        new ConcurrentHashMap<>();

    private final NatsObservers observers;

    /**
     * Constructor without observers, so there are no metrics of the publishes.
     *
     * @param beanContext       The bean context
     * @param conversionService The conversion service
     * @param serDesRegistry    The serialization/deserialization registry
     * @param executorService   The executor to execute reactive operations on
     * @deprecated Use
     * {@link #JetStreamIntroductionAdvice(BeanContext, ConversionService, NatsMessageSerDesRegistry,
     * ExecutorService, NatsObservers)}
     */
    @Deprecated(since = "5.2.0")
    public JetStreamIntroductionAdvice(BeanContext beanContext,
                                       ConversionService conversionService,
                                       NatsMessageSerDesRegistry serDesRegistry,
                                       @Named(TaskExecutors.BLOCKING) ExecutorService executorService) {
        this(beanContext, conversionService, serDesRegistry, executorService, NatsObservers.NONE);
    }

    /**
     * Default constructor.
     *
     * @param beanContext       The bean context
     * @param conversionService The conversion service
     * @param serDesRegistry    The serialization/deserialization registry
     * @param executorService   The executor to execute reactive operations on
     * @param observers         The observers of the publishes
     * @since 5.2.0
     */
    @Inject
    public JetStreamIntroductionAdvice(BeanContext beanContext,
                                       ConversionService conversionService,
                                       NatsMessageSerDesRegistry serDesRegistry,
                                       @Named(TaskExecutors.BLOCKING) ExecutorService executorService,
                                       NatsObservers observers) {
        super(beanContext, executorService, conversionService, serDesRegistry);
        this.observers = observers;
    }

    @Override
    public Object intercept(MethodInvocationContext<Object, Object> context) {
        if (context.hasAnnotation(JetStreamClient.class)) {
            JetStreamPublisherState publisherState =
                publisherCache.computeIfAbsent(context.getExecutableMethod(), method -> {
                    final StaticPublisherState staticPublisherState = buildPublisherState(method);
                    ReactivePublisher reactivePublisher;
                    try {
                        reactivePublisher = beanContext.getBean(
                            ReactivePublisher.class,
                            Qualifiers.byName(staticPublisherState.getConnection()));
                    } catch (Exception e) {
                        throw new NatsClientException(
                            String.format(
                                "Failed to retrieve a publisher named [%s] to publish messages",
                                staticPublisherState.getConnection()),
                            e);
                    }

                    final Optional<Argument<?>> publishOptions =
                        Arrays.stream(method.getArguments())
                              .filter(
                                  arg -> PublishOptions.class.isAssignableFrom(
                                      arg.getType()))
                              .findFirst();

                    final Optional<String> messageTtl = method.stringValue(MessageTtl.class)
                        .filter(value -> !value.isBlank());

                    final Optional<Argument<?>> messageTtlArgument = findMessageTtlArgument(method);

                    return new JetStreamPublisherState(staticPublisherState, reactivePublisher,
                        publishOptions, messageTtl, messageTtlArgument);
                });

            InterceptedMethod interceptedMethod = InterceptedMethod.of(context, conversionService);
            Headers headers = publisherState.getHeaders();
            try {
                applyMessageTtl(context, publisherState, headers);
            } catch (Exception e) {
                return interceptedMethod.handleException(e);
            }

            Message message = buildNatsMessage(context, headers,
                publisherState.getBodyArgument(),
                publisherState.getSerDes(), publisherState.getSubject());
            ReactivePublisher reactivePublisher = publisherState.getJetstreanReactivePublisher();

            try {
                Mono<PublishAck> reactive;
                if (LOG.isDebugEnabled()) {
                    LOG.debug("Sending the message from context {}.", context);
                }
                final Optional<Argument<?>> publishOptionsOptional =
                    publisherState.getPublishOptions();
                if (publishOptionsOptional.isPresent()) {
                    final PublishOptions publishOptions = (PublishOptions)
                        context.getParameterValueMap().get(publishOptionsOptional.get().getName());
                    if (publishOptions != null) {
                        reactive = Mono.from(reactivePublisher.publish(message, publishOptions));
                    } else {
                        reactive = Mono.from(reactivePublisher.publish(message));
                    }
                } else {
                    reactive = Mono.from(reactivePublisher.publish(message));
                }

                reactive = observed(reactive, publisherState.getConnection(),
                    context.getDeclaringType().getSimpleName() + "." + context.getMethodName());

                reactive = reactive.onErrorMap(throwable -> new NatsClientException(
                    String.format(
                        "Failed to publish a message with subject: [%s]", message.getSubject()),
                    throwable, Collections.singletonList(message)));

                if (interceptedMethod.resultType() != InterceptedMethod.ResultType.SYNCHRONOUS) {
                    reactive = reactive.subscribeOn(scheduler);
                }

                return handleResult(interceptedMethod, reactive);
            } catch (Exception e) {
                return interceptedMethod.handleException(e);
            }
        } else {
            return context.proceed();
        }
    }

    @Override
    protected boolean canBeImplicitBody(Argument<?> argument) {
        return super.canBeImplicitBody(argument) && !isMessageTtlArgument(argument);
    }

    private static boolean isMessageTtlArgument(Argument<?> argument) {
        return argument.getAnnotationMetadata().hasAnnotation(MessageTtl.class)
            || io.nats.client.MessageTtl.class.isAssignableFrom(argument.getType());
    }

    private static Optional<Argument<?>> findMessageTtlArgument(ExecutableMethod<?, ?> method) {
        return Arrays.stream(method.getArguments())
            .filter(JetStreamIntroductionAdvice::isMessageTtlArgument)
            .findFirst();
    }

    private void applyMessageTtl(MethodInvocationContext<Object, Object> context,
                                 JetStreamPublisherState publisherState,
                                 Headers headers) {
        if (publisherState.getMessageTtlArgument().isPresent()) {
            Object value = context.getParameterValueMap()
                .get(publisherState.getMessageTtlArgument().get().getName());
            if (value == null) {
                headers.remove(NatsJetStreamConstants.MSG_TTL_HDR);
            } else {
                headers.put(NatsJetStreamConstants.MSG_TTL_HDR, toTtlHeaderValue(value));
            }
        } else {
            publisherState.getMessageTtl()
                .ifPresent(ttl -> headers.put(NatsJetStreamConstants.MSG_TTL_HDR, toTtlHeaderValue(ttl)));
        }
    }

    private String toTtlHeaderValue(Object value) {
        if (value instanceof io.nats.client.MessageTtl natsTtl) {
            return natsTtl.getTtlString();
        }
        if (value instanceof CharSequence text && NEVER.equalsIgnoreCase(text.toString().trim())) {
            return io.nats.client.MessageTtl.never().getTtlString();
        }
        return durationToHeaderValue(toDuration(value));
    }

    private Duration toDuration(Object value) {
        if (value instanceof Duration duration) {
            return duration;
        }
        try {
            return conversionService.convert(value, Duration.class).orElseThrow(
                () -> invalidTtl(value, null));
        } catch (NatsClientException e) {
            throw e;
        } catch (Exception e) {
            throw invalidTtl(value, e);
        }
    }

    private static String durationToHeaderValue(Duration duration) {
        if (duration.getSeconds() < 1) {
            throw new NatsClientException(
                "The message ttl must be at least one second but was [" + duration + "]");
        }
        if (duration.getNano() != 0) {
            throw new NatsClientException(
                "The message ttl must be a whole number of seconds but was [" + duration + "]");
        }
        if (duration.getSeconds() > Integer.MAX_VALUE) {
            throw new NatsClientException(
                "The message ttl must not exceed " + Integer.MAX_VALUE + " seconds but was [" + duration + "]");
        }
        return io.nats.client.MessageTtl.seconds((int) duration.getSeconds()).getTtlString();
    }

    private static NatsClientException invalidTtl(Object value, Exception cause) {
        String message = "The message ttl [" + value + "] is not a duration like [10s] or [never]";
        return cause == null ? new NatsClientException(message) : new NatsClientException(message, cause);
    }

    private Mono<PublishAck> observed(Mono<PublishAck> publish, String connection, String client) {
        return Mono.defer(() -> {
            NatsObservation observation = observers.jetStreamPublish(connection, client);
            return publish
                .doOnSuccess(ack -> observation.complete(null))
                .doOnError(error -> observation.complete(unwrap(error)))
                .doOnCancel(() -> observation.complete(new CancellationException()));
        });
    }

    private static Throwable unwrap(Throwable error) {
        Throwable cause = error.getCause();
        boolean wrapper = error instanceof CompletionException || error.getClass() == RuntimeException.class;
        return wrapper && cause != null ? unwrap(cause) : error;
    }

}
