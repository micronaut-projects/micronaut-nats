/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.nats.reactive;

import io.micronaut.nats.exception.NatsRequestTimeoutException;
import io.nats.client.Message;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.TimeoutException;

/**
 * A generic contract publishing message reactively.
 * @author jgrimm
 */
public interface ReactivePublisher {

    /**
     * Publish the message with the provided arguments and return
     * a reactive type that completes successfully when the message
     * is published.
     *
     * @param message The message to publish
     * @return the publisher
     */
    Publisher<Void> publish(Message message);

    /**
     * Publish the message with the provided arguments and return
     * a reactive type that completes successfully when the reply
     * is received from the reply to queue.
     *
     * @param message The message to publish
     * @return The publisher of the received reply
     */

    Publisher<Message> publishAndReply(Message message);

    /**
     * Like {@link #publishAndReply(Message)}, but fails with a {@link NatsRequestTimeoutException} if no reply is
     * received within the timeout.
     *
     * @param message The message to publish
     * @param timeout How long to wait for the reply
     * @return The publisher of the received reply
     * @since 5.2.0
     */
    default Publisher<Message> publishAndReply(Message message, Duration timeout) {
        return Mono.from(publishAndReply(message))
            .timeout(timeout)
            .onErrorMap(TimeoutException.class, failure -> new NatsRequestTimeoutException(
                String.format("No reply to the request with subject [%s] in time", message.getSubject()),
                failure, Collections.singletonList(message)));
    }
}
