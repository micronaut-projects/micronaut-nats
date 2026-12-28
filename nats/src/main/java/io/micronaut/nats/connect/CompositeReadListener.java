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
import io.nats.client.Message;
import io.nats.client.ReadListener;

import java.util.List;

/**
 * Passes what a connection reads to several listeners.
 *
 * @param listeners The listeners, in the order they are called
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
record CompositeReadListener(List<ReadListener> listeners) implements ReadListener {

    @Override
    public void protocol(String op, String text) {
        ListenerCalls.forEach(listeners, listener -> listener.protocol(op, text));
    }

    @Override
    public void message(String op, Message message) {
        ListenerCalls.forEach(listeners, listener -> listener.message(op, message));
    }
}
