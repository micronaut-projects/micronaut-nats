/*
 * Copyright 2017-2022 original authors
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
package io.micronaut.nats.jetstream.bind;

import org.jspecify.annotations.NonNull;
import io.micronaut.messaging.Acknowledgement;
import io.micronaut.messaging.exceptions.MessageAcknowledgementException;

import java.time.Duration;

/**
 * A contract for acknowleding or rejecting messages.
 *
 * @author Joachim Grimm
 * @since 4.0.0
 */
public interface NatsAcknowledgement extends Acknowledgement {

    /**
     * nak acknowledges a JetStream message has been received but indicates that the message is not completely processed and should be sent again later, after at least the delay amount.
     *
     * @param duration {@link Duration}
     */
    void nackWithDelay(@NonNull Duration duration);

    /**
     * Terminates the message: the server will not redeliver it. Does nothing for core NATS messages.
     * Throws {@link UnsupportedOperationException} unless implemented.
     *
     * @throws MessageAcknowledgementException if the acknowledgement fails
     * @since 5.2.0
     */
    default void term() throws MessageAcknowledgementException {
        throw new UnsupportedOperationException("term is not supported by this acknowledgement");
    }

    /**
     * Tells the server the message is still being processed, which resets the ack wait timer. Does nothing for core NATS messages.
     * Throws {@link UnsupportedOperationException} unless implemented.
     *
     * @throws MessageAcknowledgementException if the acknowledgement fails
     * @since 5.2.0
     */
    default void inProgress() throws MessageAcknowledgementException {
        throw new UnsupportedOperationException("inProgress is not supported by this acknowledgement");
    }

    /**
     * Acknowledges the message and waits until the server confirmed it. Does nothing for core NATS messages.
     * If the message was already acknowledged with {@link #ack()}, {@link #nack()}, {@link #nackWithDelay(Duration)} or {@link #term()},
     * this returns immediately without a confirmation from the server. Call it instead of {@link #ack()}, not after it, when the confirmation is needed.
     * Throws {@link UnsupportedOperationException} unless implemented.
     *
     * @param timeout the maximum time to wait for the confirmation
     * @throws MessageAcknowledgementException if the acknowledgement fails, times out or the thread is interrupted
     * @since 5.2.0
     */
    default void ackSync(@NonNull Duration timeout) throws MessageAcknowledgementException {
        throw new UnsupportedOperationException("ackSync is not supported by this acknowledgement");
    }

}
