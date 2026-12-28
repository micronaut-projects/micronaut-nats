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
package io.micronaut.nats.observation;

import io.micronaut.core.annotation.Internal;

/**
 * Observes the messages of the listener methods, the publishes and requests of the NATS clients, the publishes of the
 * JetStream clients, the requests of the service endpoints, the calls of the service clients and the entries of the
 * bucket listener methods.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
public interface NatsObserver {

    /**
     * @param connection The name of the connection
     * @param subject    The subscribed subject
     * @param listener   The listener method
     * @return The observation of a message which a {@code @NatsListener} method is about to process
     */
    NatsObservation listener(String connection, String subject, String listener);

    /**
     * @param connection The name of the connection
     * @param client     The client method
     * @return The observation of a message which a {@code @NatsClient} method is about to publish
     */
    NatsObservation publish(String connection, String client);

    /**
     * @param connection The name of the connection
     * @param client     The client method
     * @return The observation of a request which a {@code @NatsClient} method is about to send
     */
    NatsObservation request(String connection, String client);

    /**
     * @param connection The name of the connection
     * @param stream     The name of the stream
     * @param consumer   The name of the consumer
     * @param listener   The listener method
     * @return The observation of a message which a JetStream listener method is about to process
     */
    NatsObservation jetStreamListener(String connection, String stream, String consumer, String listener);

    /**
     * @param connection The name of the connection
     * @param client     The client method
     * @return The observation of a message which a {@code @JetStreamClient} method is about to publish
     */
    NatsObservation jetStreamPublish(String connection, String client);

    /**
     * @param connection The name of the connection
     * @param service    The name of the service
     * @param endpoint   The name of the endpoint
     * @return The observation of a request which a {@code @NatsService} endpoint is about to handle
     */
    NatsObservation serviceEndpoint(String connection, String service, String endpoint);

    /**
     * @param connection The name of the connection
     * @param service    The name of the service
     * @param endpoint   The name of the endpoint
     * @return The observation of a request which a {@code @NatsServiceClient} method is about to send
     */
    NatsObservation serviceClient(String connection, String service, String endpoint);

    /**
     * @param connection The name of the connection
     * @param bucket     The name of the bucket
     * @param listener   The listener method
     * @return The observation of an entry which a {@code @KeyValueListener} method is about to process
     */
    NatsObservation keyValueListener(String connection, String bucket, String listener);

    /**
     * @param connection The name of the connection
     * @param bucket     The name of the bucket
     * @param listener   The listener method
     * @return The observation of an object which an {@code @ObjectStoreListener} method is about to process
     */
    NatsObservation objectStoreListener(String connection, String bucket, String listener);
}
