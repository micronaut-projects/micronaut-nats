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
package io.micronaut.nats.jetstream;

import io.micronaut.context.exceptions.ConfigurationException;
import io.nats.client.ConsumerContext;
import io.nats.client.JetStreamApiException;
import io.nats.client.MessageConsumer;
import io.nats.client.api.ConsumerInfo;
import io.nats.client.api.ConsumerPauseResponse;

import java.io.IOException;
import java.time.ZonedDateTime;
import java.util.Set;

/**
 * A registry of the JetStream consumers of the application, which are declared or used by a
 * {@link io.micronaut.nats.jetstream.annotation.JetStreamConsumer} method.
 * <p>
 * A consumer referred to by its name only is one of the default connection. Its name has to be unique across the streams
 * of that connection, otherwise the connection, the stream and the name have to be given. An ordered consumer only exists
 * while it is consumed, only its message consumer is available.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
public interface JetStreamConsumerRegistry {

    /**
     * The running consumption of the listener method which uses a consumer.
     *
     * @param name The name of the consumer on the default connection
     * @return The message consumer
     * @throws ConfigurationException If the name is neither declared nor used by a listener method, or is so for more
     *        than one stream, or the default connection is not configured with JetStream
     * @throws IllegalArgumentException If no listener method uses the consumer
     */
    MessageConsumer getMessageConsumer(String name);

    /**
     * The running consumption of the listener method which uses a consumer.
     *
     * @param connection The name of the connection
     * @param stream     The name of the stream
     * @param name       The name of the consumer
     * @return The message consumer
     * @throws IllegalArgumentException If no listener method uses the consumer
     */
    MessageConsumer getMessageConsumer(String connection, String stream, String name);

    /**
     * The context of a durable consumer, to consume it directly.
     *
     * @param name The name of the consumer on the default connection
     * @return The consumer context
     * @throws ConfigurationException If the name is neither declared nor used by a listener method, or is so for more
     *        than one stream, if the consumer is ordered or does not exist on the server, or if the default
     *        connection is not configured with JetStream
     */
    ConsumerContext getConsumerContext(String name);

    /**
     * The context of a durable consumer, to consume it directly.
     *
     * @param connection The name of the connection
     * @param stream     The name of the stream
     * @param name       The name of the consumer
     * @return The consumer context
     * @throws ConfigurationException If the consumer is ordered or does not exist on the server, or the connection is
     *        not configured with JetStream
     */
    ConsumerContext getConsumerContext(String connection, String stream, String name);

    /**
     * @return The names of the consumers of the default connection, which are declared or used by a listener method
     * @throws ConfigurationException If the default connection is not configured with JetStream
     */
    Set<String> getConsumerNames();

    /**
     * The consumers of a connection which are declared or used by a listener method.
     *
     * @param connection The name of the connection
     * @return The names of the consumers
     * @throws ConfigurationException If the connection is not configured with JetStream
     */
    Set<String> getConsumerNames(String connection);

    /**
     * Pauses a consumer on the server, for every instance which uses it. Needs server 2.11.
     *
     * @param name The name of the consumer on the default connection
     * @param until When the consumer resumes on its own
     * @return The response of the server
     * @throws ConfigurationException If the name is neither declared nor used by a listener method, or is so for more
     *        than one stream, or the default connection is not configured with JetStream
     * @throws IllegalArgumentException If the consumer is ordered
     * @throws JetStreamApiException If the server rejects the request, for example because the consumer does not
     *        exist
     * @throws IOException In case of a connection error
     */
    ConsumerPauseResponse pause(String name, ZonedDateTime until)
        throws JetStreamApiException, IOException;

    /**
     * Pauses a consumer on the server, for every instance which uses it. Needs server 2.11.
     *
     * @param connection The name of the connection
     * @param stream     The name of the stream
     * @param name       The name of the consumer
     * @param until When the consumer resumes on its own
     * @return The response of the server
     * @throws ConfigurationException If the connection is not configured with JetStream
     * @throws IllegalArgumentException If the consumer is ordered
     * @throws JetStreamApiException If the server rejects the request, for example because the consumer does not
     *        exist
     * @throws IOException In case of a connection error
     */
    ConsumerPauseResponse pause(String connection, String stream, String name, ZonedDateTime until)
        throws JetStreamApiException, IOException;

    /**
     * Resumes a paused consumer on the server, for every instance which uses it.
     *
     * @param name The name of the consumer on the default connection
     * @return Whether the consumer was resumed
     * @throws ConfigurationException If the name is neither declared nor used by a listener method, or is so for more
     *        than one stream, or the default connection is not configured with JetStream
     * @throws IllegalArgumentException If the consumer is ordered
     * @throws JetStreamApiException If the server rejects the request, for example because the consumer does not
     *        exist
     * @throws IOException In case of a connection error
     */
    boolean resume(String name)
        throws JetStreamApiException, IOException;

    /**
     * Resumes a paused consumer on the server, for every instance which uses it.
     *
     * @param connection The name of the connection
     * @param stream     The name of the stream
     * @param name       The name of the consumer
     * @return Whether the consumer was resumed
     * @throws ConfigurationException If the connection is not configured with JetStream
     * @throws IllegalArgumentException If the consumer is ordered
     * @throws JetStreamApiException If the server rejects the request, for example because the consumer does not
     *        exist
     * @throws IOException In case of a connection error
     */
    boolean resume(String connection, String stream, String name)
        throws JetStreamApiException, IOException;

    /**
     * Resets a consumer on the server to its acknowledgement floor, so that unacknowledged messages are delivered
     * again, for every instance which uses it. Needs server 2.14.
     *
     * @param name The name of the consumer on the default connection
     * @return The information about the consumer
     * @throws ConfigurationException If the name is neither declared nor used by a listener method, or is so for more
     *        than one stream, or the default connection is not configured with JetStream
     * @throws IllegalArgumentException If the consumer is ordered
     * @throws JetStreamApiException If the server rejects the request, for example because the consumer does not
     *        exist
     * @throws IOException In case of a connection error
     */
    ConsumerInfo reset(String name)
        throws JetStreamApiException, IOException;

    /**
     * Resets a consumer on the server to its acknowledgement floor, so that unacknowledged messages are delivered
     * again, for every instance which uses it. Needs server 2.14.
     *
     * @param connection The name of the connection
     * @param stream     The name of the stream
     * @param name       The name of the consumer
     * @return The information about the consumer
     * @throws ConfigurationException If the connection is not configured with JetStream
     * @throws IllegalArgumentException If the consumer is ordered
     * @throws JetStreamApiException If the server rejects the request, for example because the consumer does not
     *        exist
     * @throws IOException In case of a connection error
     */
    ConsumerInfo reset(String connection, String stream, String name)
        throws JetStreamApiException, IOException;

    /**
     * Resets a consumer on the server to a stream sequence, so that the messages from there on are delivered again, for
     * every instance which uses it. Needs server 2.14.
     * <p>
     * The server only accepts a sequence for a consumer with the deliver policy {@code all}, {@code by_start_sequence} or
     * {@code by_start_time}, and none before its configured start.
     *
     * @param name The name of the consumer on the default connection
     * @param sequence The stream sequence to continue at
     * @return The information about the consumer
     * @throws ConfigurationException If the name is neither declared nor used by a listener method, or is so for more
     *        than one stream, or the default connection is not configured with JetStream
     * @throws IllegalArgumentException If the consumer is ordered
     * @throws JetStreamApiException If the server rejects the request, for example because the consumer does not
     *        exist
     * @throws IOException In case of a connection error
     */
    ConsumerInfo reset(String name, long sequence)
        throws JetStreamApiException, IOException;

    /**
     * Resets a consumer on the server to a stream sequence, so that the messages from there on are delivered again, for
     * every instance which uses it. Needs server 2.14.
     * <p>
     * The server only accepts a sequence for a consumer with the deliver policy {@code all}, {@code by_start_sequence} or
     * {@code by_start_time}, and none before its configured start.
     *
     * @param connection The name of the connection
     * @param stream     The name of the stream
     * @param name       The name of the consumer
     * @param sequence The stream sequence to continue at
     * @return The information about the consumer
     * @throws ConfigurationException If the connection is not configured with JetStream
     * @throws IllegalArgumentException If the consumer is ordered
     * @throws JetStreamApiException If the server rejects the request, for example because the consumer does not
     *        exist
     * @throws IOException In case of a connection error
     */
    ConsumerInfo reset(String connection, String stream, String name, long sequence)
        throws JetStreamApiException, IOException;
}
