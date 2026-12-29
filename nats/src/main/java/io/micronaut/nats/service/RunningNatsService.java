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

import io.micronaut.nats.intercept.DispatcherDrain;
import io.micronaut.nats.intercept.ListenerResults;
import io.nats.client.Connection;
import io.nats.client.Dispatcher;
import io.nats.client.MessageHandler;
import io.nats.service.Endpoint;
import io.nats.service.Service;
import io.nats.service.ServiceBuilder;
import io.nats.service.ServiceEndpoint;
import io.nats.service.ServiceMessageHandler;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A NATS service with the dispatchers of its endpoints, one for each, so that a slow endpoint does not hold up the
 * others.
 *
 * @since 5.2.0
 */
final class RunningNatsService {

    private static final Logger LOG = LoggerFactory.getLogger(RunningNatsService.class);

    private final Connection connection;

    private final Executor blockingExecutor;

    private final ListenerResults results;

    private final List<DispatcherDrain> drains = new CopyOnWriteArrayList<>();

    private final AtomicReference<@Nullable Service> service = new AtomicReference<>();

    RunningNatsService(Connection connection, Executor blockingExecutor, ListenerResults results) {
        this.connection = connection;
        this.blockingExecutor = blockingExecutor;
        this.results = results;
    }

    ServiceEndpoint endpoint(EndpointDeclaration declaration, EndpointHandler handler, String serviceType) {
        Dispatcher dispatcher = connection.createDispatcher();
        DispatcherDrain drain = new DispatcherDrain(connection, dispatcher, blockingExecutor,
            "endpoint " + declaration.name() + " of " + serviceType, dispatcher::getDeliveredCount, results);
        drains.add(drain);
        MessageHandler counting = drain.counting(message -> handler.handle((EndpointRequest) message));
        ServiceMessageHandler serviceHandler = message -> {
            try {
                counting.onMessage(new EndpointRequest(connection, message));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        return ServiceEndpoint.builder()
            .endpoint(new Endpoint(declaration.name(), declaration.subject(), declaration.queueGroup(),
                declaration.metadata()))
            .dispatcher(dispatcher)
            .handler(serviceHandler)
            .build();
    }

    void start(ServiceBuilder builder) {
        Service built = builder.build();
        service.set(built);
        built.startService();
    }

    CompletableFuture<Void> drain(Duration limit) {
        stopDiscovery();
        return CompletableFuture.allOf(drains.stream()
            .map(drain -> drain.drain(limit))
            .toArray(CompletableFuture[]::new));
    }

    long activeTasks() {
        return drains.stream().mapToLong(DispatcherDrain::activeTasks).sum();
    }

    void close() {
        stopDiscovery();
        drains.forEach(DispatcherDrain::closeDispatcher);
        results.close();
    }

    private void stopDiscovery() {
        Service running = service.get();
        if (running != null && connection.getStatus() != Connection.Status.CLOSED) {
            try {
                running.stop(false);
            } catch (RuntimeException e) {
                LOG.warn("Failed to stop the discovery of the NATS service {}", running.getName(), e);
            }
        }
    }
}
