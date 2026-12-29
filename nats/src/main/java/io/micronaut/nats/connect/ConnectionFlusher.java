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
package io.micronaut.nats.connect;

import io.micronaut.context.event.BeanPreDestroyEvent;
import io.micronaut.context.event.BeanPreDestroyEventListener;
import io.micronaut.core.annotation.Internal;
import io.nats.client.Connection;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

/**
 * Flushes a connection before it is closed, as closing it can drop the publishes which are still in its outgoing queue.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
final class ConnectionFlusher implements BeanPreDestroyEventListener<Connection> {

    private static final Logger LOG = LoggerFactory.getLogger(ConnectionFlusher.class);

    private static final Duration LIMIT = Duration.ofSeconds(2);

    @Override
    public Connection onPreDestroy(BeanPreDestroyEvent<Connection> event) {
        Connection connection = event.getBean();
        try {
            if (connection.getStatus() == Connection.Status.CONNECTED) {
                connection.flush(LIMIT);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while flushing the NATS connection before closing it", e);
        } catch (TimeoutException | RuntimeException e) {
            LOG.warn("Failed to flush the NATS connection before closing it", e);
        }
        return connection;
    }
}
