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

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanDependencyResolver;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Property;
import io.micronaut.context.processor.BeanDefinitionProcessor;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.messaging.exceptions.MessageListenerException;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.bind.NatsBinderRegistry;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.micronaut.nats.exception.NatsListenerExceptionHandler;
import io.micronaut.nats.intercept.ListenerResults;
import io.micronaut.nats.observation.NatsObservers;
import io.micronaut.nats.serdes.NatsMessageSerDesRegistry;
import io.micronaut.nats.service.annotation.NatsEndpoint;
import io.micronaut.nats.service.annotation.NatsService;
import io.micronaut.runtime.graceful.GracefulShutdownCapable;
import io.micronaut.runtime.graceful.GracefulShutdownConfiguration;
import io.micronaut.scheduling.TaskExecutors;
import io.nats.client.Connection;
import io.nats.service.Service;
import io.nats.service.ServiceBuilder;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Named;

import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * Starts a NATS service for each bean annotated with {@link NatsService}, with an endpoint for each of its
 * {@link NatsEndpoint} methods. A graceful shutdown stops the discovery of the services and then processes the buffered
 * requests, closing closes the endpoints at once.
 * <p>
 * The binder and serializer registries and the exception handler are created for the first service, so that an
 * application without one does not create them. They are resolved as dependencies of this bean, so that it is destroyed,
 * and its services with it, when one of them is recreated.
 *
 * @since 5.2.0
 */
@Internal
@Context
public final class NatsServiceProcessor
    implements BeanDefinitionProcessor<NatsService>, GracefulShutdownCapable, AutoCloseable {

    private final BeanDependencyResolver dependencies;

    private final ExecutorService blockingExecutor;

    private final Duration gracePeriod;

    private final NatsObservers observers;

    private final Map<BeanDefinition<?>, RunningNatsService> services = new ConcurrentHashMap<>();

    /**
     * @param dependencies     Resolves the binder registry, the serializer registry and the exception handler
     * @param blockingExecutor The executor to shut the endpoints down with
     * @param gracePeriod      How long a graceful shutdown processes the buffered requests
     * @param observers        The observers of the requests
     */
    public NatsServiceProcessor(BeanDependencyResolver dependencies,
        @Named(TaskExecutors.BLOCKING) ExecutorService blockingExecutor,
        @Property(name = GracefulShutdownConfiguration.PREFIX + ".grace-period",
            defaultValue = "15s") Duration gracePeriod,
        NatsObservers observers) {
        this.dependencies = dependencies;
        this.blockingExecutor = blockingExecutor;
        this.gracePeriod = gracePeriod;
        this.observers = observers;
    }

    @Override
    public void process(BeanDefinition<?> beanDefinition, BeanContext beanContext) {
        try {
            RunningNatsService replaced = services.put(beanDefinition, start(beanDefinition, beanContext));
            if (replaced != null) {
                replaced.close();
            }
        } catch (RuntimeException e) {
            close();
            throw new MessageListenerException("Could not start the NATS service "
                + NatsObservers.targetType(beanDefinition).getName() + ": " + e.getMessage(), e);
        } catch (Error e) {
            close();
            throw e;
        }
    }

    @Override
    public CompletionStage<?> shutdownGracefully() {
        return CompletableFuture.allOf(services.values().stream()
            .map(service -> service.drain(gracePeriod))
            .toArray(CompletableFuture[]::new));
    }

    @Override
    public OptionalLong reportActiveTasks() {
        return OptionalLong.of(services.values().stream().mapToLong(RunningNatsService::activeTasks).sum());
    }

    @PreDestroy
    @Override
    public void close() {
        services.values().forEach(RunningNatsService::close);
        services.clear();
    }

    @SuppressWarnings("unchecked")
    private RunningNatsService start(BeanDefinition<?> definition, BeanContext beanContext) {
        AnnotationValue<NatsService> annotation = definition.getAnnotation(NatsService.class);
        Map<ExecutableMethod<Object, ?>, EndpointDeclaration> endpoints =
            endpoints(annotation, (BeanDefinition<Object>) definition);
        Object bean = beanContext.getBean(definition);
        String connectionName = definition.stringValue(NatsConnection.class, "connection")
            .filter(StringUtils::isNotEmpty)
            .orElse(NatsConnection.DEFAULT_CONNECTION);
        Connection connection = beanContext.getBean(Connection.class, Qualifiers.byName(connectionName));
        ListenerResults results = new ListenerResults(beanContext.getConversionService());
        RunningNatsService running = new RunningNatsService(connection, blockingExecutor, results);
        boolean started = false;
        try {
            ServiceBuilder builder = builder(annotation).connection(connection);
            beanContext.findBean(NatsConnectionFactoryConfig.class, Qualifiers.byName(connectionName))
                .ifPresent(config -> builder.prefix(config.getServicePrefix()));
            String serviceType = NatsObservers.targetType(definition).getName();
            String serviceName = annotation.stringValue("name").orElse("");
            NatsBinderRegistry binderRegistry = dependencies.getBean(NatsBinderRegistry.class);
            NatsMessageSerDesRegistry serDesRegistry = dependencies.getBean(NatsMessageSerDesRegistry.class);
            NatsListenerExceptionHandler exceptionHandler = dependencies.getBean(NatsListenerExceptionHandler.class);
            endpoints.forEach((method, declaration) -> {
                EndpointHandler handler = new EndpointHandler(bean, method, binderRegistry, serDesRegistry,
                    exceptionHandler, results,
                    () -> observers.serviceEndpoint(connectionName, serviceName, declaration.name()));
                builder.addServiceEndpoint(running.endpoint(declaration, handler, serviceType));
            });
            running.start(builder);
            started = true;
            return running;
        } finally {
            if (!started) {
                running.close();
            }
        }
    }

    private static ServiceBuilder builder(AnnotationValue<NatsService> annotation) {
        return Service.builder()
            .name(annotation.stringValue("name").orElse(""))
            .version(annotation.stringValue("version").orElse(""))
            .description(annotation.stringValue("description").filter(StringUtils::isNotEmpty).orElse(null))
            .metadata(annotation.getProperties("metadata"));
    }

    private static Map<ExecutableMethod<Object, ?>, EndpointDeclaration> endpoints(
            AnnotationValue<NatsService> service, BeanDefinition<Object> definition) {
        Map<ExecutableMethod<Object, ?>, EndpointDeclaration> endpoints = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (ExecutableMethod<Object, ?> method : definition.getExecutableMethods()) {
            if (method.hasAnnotation(NatsEndpoint.class)) {
                EndpointDeclaration declaration = EndpointDeclaration.of(service, method);
                if (!names.add(declaration.name())) {
                    throw new IllegalArgumentException("More than one endpoint is named " + declaration.name());
                }
                endpoints.put(method, declaration);
            }
        }
        if (endpoints.isEmpty()) {
            throw new IllegalArgumentException("There is no method annotated with @NatsEndpoint");
        }
        return endpoints;
    }
}
