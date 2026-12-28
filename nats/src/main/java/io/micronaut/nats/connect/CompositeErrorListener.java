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
import io.nats.client.Consumer;
import io.nats.client.ErrorListener;
import io.nats.client.JetStreamSubscription;
import io.nats.client.Message;
import io.nats.client.support.Status;

import java.util.List;

/**
 * Passes the errors of a connection to several listeners.
 *
 * @param listeners The listeners, in the order they are called
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
record CompositeErrorListener(List<ErrorListener> listeners) implements ErrorListener {

    @Override
    public void errorOccurred(Connection conn, String error) {
        ListenerCalls.forEach(listeners, listener -> listener.errorOccurred(conn, error));
    }

    @Override
    public void exceptionOccurred(Connection conn, Exception exp) {
        ListenerCalls.forEach(listeners, listener -> listener.exceptionOccurred(conn, exp));
    }

    @Override
    public void slowConsumerDetected(Connection conn, Consumer consumer) {
        ListenerCalls.forEach(listeners, listener -> listener.slowConsumerDetected(conn, consumer));
    }

    @Override
    public void messageDiscarded(Connection conn, Message msg) {
        ListenerCalls.forEach(listeners, listener -> listener.messageDiscarded(conn, msg));
    }

    @Override
    public void heartbeatAlarm(Connection conn, JetStreamSubscription sub, long lastStreamSequence, long lastConsumerSequence) {
        ListenerCalls.forEach(listeners, listener -> listener.heartbeatAlarm(conn, sub, lastStreamSequence, lastConsumerSequence));
    }

    @Override
    public void unhandledStatus(Connection conn, JetStreamSubscription sub, Status status) {
        ListenerCalls.forEach(listeners, listener -> listener.unhandledStatus(conn, sub, status));
    }

    @Override
    public void pullStatusWarning(Connection conn, JetStreamSubscription sub, Status status) {
        ListenerCalls.forEach(listeners, listener -> listener.pullStatusWarning(conn, sub, status));
    }

    @Override
    public void pullStatusError(Connection conn, JetStreamSubscription sub, Status status) {
        ListenerCalls.forEach(listeners, listener -> listener.pullStatusError(conn, sub, status));
    }

    @Override
    public void flowControlProcessed(Connection conn, JetStreamSubscription sub, String subject, FlowControlSource source) {
        ListenerCalls.forEach(listeners, listener -> listener.flowControlProcessed(conn, sub, subject, source));
    }

    @Override
    public void socketWriteTimeout(Connection conn) {
        ListenerCalls.forEach(listeners, listener -> listener.socketWriteTimeout(conn));
    }

    @Override
    public void serverRejected(Connection conn, String server, String reason) {
        ListenerCalls.forEach(listeners, listener -> listener.serverRejected(conn, server, reason));
    }

    @Override
    public void discoveredServerSkipped(Connection conn, String entry, String reason) {
        ListenerCalls.forEach(listeners, listener -> listener.discoveredServerSkipped(conn, entry, reason));
    }
}
