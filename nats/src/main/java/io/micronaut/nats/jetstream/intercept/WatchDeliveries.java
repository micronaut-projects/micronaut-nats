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
package io.micronaut.nats.jetstream.intercept;

import io.micronaut.core.convert.ConversionService;
import io.micronaut.nats.intercept.ListenerResults;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * The entries that the watches of a bucket listener advice deliver to their methods. Once stopped, no further entry is
 * delivered, and the deliveries are idle as soon as the running ones are done. jnats does not give access to the
 * dispatcher of a watch, so the entries it has buffered cannot be drained.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
final class WatchDeliveries implements AutoCloseable {

    private final ListenerResults results;

    private final AtomicInteger active = new AtomicInteger();

    private final CompletableFuture<Void> idle = new CompletableFuture<>();

    private volatile boolean stopped;

    WatchDeliveries(ConversionService conversionService) {
        this.results = new ListenerResults(conversionService);
    }

    /**
     * Delivers an entry on the current thread, unless the deliveries are stopped.
     *
     * @param delivery Calls the method and waits for its result
     */
    void deliver(Consumer<ListenerResults> delivery) {
        active.incrementAndGet();
        try {
            if (!stopped) {
                delivery.accept(results);
            }
        } finally {
            if (active.decrementAndGet() == 0 && stopped) {
                idle.complete(null);
            }
        }
    }

    /**
     * Skips every entry which is not delivered yet.
     */
    void stop() {
        stopped = true;
        if (active.get() == 0) {
            idle.complete(null);
        }
    }

    /**
     * @return Completes once the deliveries are stopped and none is running
     */
    CompletableFuture<Void> idle() {
        return idle.copy();
    }

    /**
     * @return The number of entries which are delivered at the moment
     */
    int running() {
        return active.get();
    }

    /**
     * Stops the deliveries and ends the waits for the results of the running ones.
     */
    @Override
    public void close() {
        stop();
        results.close();
    }
}
