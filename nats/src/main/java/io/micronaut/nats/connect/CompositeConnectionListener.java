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

import io.micronaut.core.annotation.Internal;
import io.nats.client.Connection;
import io.nats.client.ConnectionListener;

import java.util.List;

/**
 * Passes the events of a connection to several listeners.
 *
 * @param listeners The listeners, in the order they are called
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
record CompositeConnectionListener(List<ConnectionListener> listeners) implements ConnectionListener {

    @Override
    @SuppressWarnings("deprecation")
    public void connectionEvent(Connection connection, Events type) {
        ListenerCalls.forEach(listeners, listener -> listener.connectionEvent(connection, type));
    }

    @Override
    public void connectionEvent(Connection connection, Events type, Long time, String uriDetails) {
        ListenerCalls.forEach(listeners, listener -> listener.connectionEvent(connection, type, time, uriDetails));
    }
}
