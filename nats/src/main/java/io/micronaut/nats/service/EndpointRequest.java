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

import io.nats.client.Connection;
import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import io.nats.service.ServiceMessage;

/**
 * The request of an endpoint as a message that the arguments of the method are bound from. It always has headers, so
 * that a request without any binds like one without the header that is asked for.
 *
 * @since 5.2.0
 */
final class EndpointRequest extends NatsMessage {

    private final Connection connection;

    private final ServiceMessage serviceMessage;

    EndpointRequest(Connection connection, ServiceMessage serviceMessage) {
        super(serviceMessage.getSubject(), serviceMessage.getReplyTo(),
            serviceMessage.hasHeaders() ? serviceMessage.getHeaders() : new Headers(), serviceMessage.getData());
        this.connection = connection;
        this.serviceMessage = serviceMessage;
    }

    @Override
    public Connection getConnection() {
        return connection;
    }

    ServiceMessage serviceMessage() {
        return serviceMessage;
    }
}
