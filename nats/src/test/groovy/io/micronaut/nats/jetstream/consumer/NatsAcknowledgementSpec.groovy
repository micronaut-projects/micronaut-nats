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
package io.micronaut.nats.jetstream.consumer

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.convert.ArgumentConversionContext
import io.micronaut.core.convert.ConversionContext
import io.micronaut.core.type.Argument
import io.micronaut.core.bind.exceptions.UnsatisfiedArgumentException
import io.micronaut.messaging.annotation.MessageBody
import io.micronaut.messaging.exceptions.MessageAcknowledgementException
import io.micronaut.nats.annotation.NatsListener
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.exception.NatsListenerException
import io.micronaut.nats.exception.NatsListenerExceptionHandler
import io.micronaut.nats.jetstream.AbstractJetstreamTest
import io.micronaut.nats.jetstream.annotation.JetStreamClient
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import io.micronaut.nats.jetstream.annotation.PushConsumer
import io.micronaut.nats.jetstream.bind.NatsAcknowledgement
import io.micronaut.nats.jetstream.bind.NatsAcknowledgementBinder
import io.nats.client.Connection
import io.nats.client.JetStreamManagement
import io.nats.client.Message
import io.nats.client.api.AckPolicy
import io.nats.client.api.PublishAck
import io.nats.client.impl.NatsJetStreamMetaData
import jakarta.inject.Inject
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

class NatsAcknowledgementSpec extends AbstractJetstreamTest {

    void "term after nack stops the redelivery and the metadata counts the deliveries"() {
        given:
        ApplicationContext context = startContext()
        MyProducer producer = context.getBean(MyProducer)
        MyConsumer consumer = context.getBean(MyConsumer)

        when:
        producer.send("subject.ack.term", "term".bytes)

        then:
        new PollingConditions(timeout: 10).eventually {
            consumer.deliveredCounts == [1L, 2L]
        }

        when:
        Thread.sleep(2000)

        then:
        consumer.deliveredCounts == [1L, 2L]

        cleanup:
        context.close()
    }

    void "inProgress keeps a slow message from being redelivered"() {
        given:
        ApplicationContext context = startContext()
        MyProducer producer = context.getBean(MyProducer)
        MyConsumer consumer = context.getBean(MyConsumer)

        when:
        producer.send("subject.ack.progress", "slow".bytes)

        then:
        new PollingConditions(timeout: 10).eventually {
            consumer.slowFinished.get()
        }

        when:
        Thread.sleep(2500)

        then:
        consumer.slowDeliveries.get() == 1

        cleanup:
        context.close()
    }

    void "ackSync leaves no outstanding acknowledgements"() {
        given:
        ApplicationContext context = startContext()
        MyProducer producer = context.getBean(MyProducer)
        MyConsumer consumer = context.getBean(MyConsumer)

        when:
        producer.send("subject.ack.sync", "sync".bytes)

        then:
        new PollingConditions(timeout: 10).eventually {
            consumer.pendingAfterAckSync.get() == 0L
        }

        cleanup:
        context.close()
    }

    void "ackSync raises a MessageAcknowledgementException with the timeout as cause"() {
        given:
        TimeoutException timeout = new TimeoutException("no confirmation")
        Message message = Stub(Message) {
            ackSync(_) >> { throw timeout }
        }
        ArgumentConversionContext<NatsAcknowledgement> conversionContext = ConversionContext.of(Argument.of(NatsAcknowledgement))
        NatsAcknowledgement acknowledgement = new NatsAcknowledgementBinder().bind(conversionContext, message).value.get()

        when:
        acknowledgement.ackSync(Duration.ofSeconds(1))

        then:
        MessageAcknowledgementException e = thrown()
        e.cause.is(timeout)
    }

    void "an interrupted ackSync raises a MessageAcknowledgementException and keeps the thread interrupted"() {
        given:
        InterruptedException interruption = new InterruptedException("interrupted")
        Message message = Stub(Message) {
            ackSync(_) >> { throw interruption }
        }
        ArgumentConversionContext<NatsAcknowledgement> conversionContext = ConversionContext.of(Argument.of(NatsAcknowledgement))
        NatsAcknowledgement acknowledgement = new NatsAcknowledgementBinder().bind(conversionContext, message).value.get()

        when:
        acknowledgement.ackSync(Duration.ofSeconds(1))

        then:
        MessageAcknowledgementException e = thrown()
        e.cause.is(interruption)
        Thread.interrupted()

        cleanup:
        Thread.interrupted()
    }

    void "a core message outside every stream fails the binding of the metadata and skips the listener"() {
        given:
        ApplicationContext context = startContext()
        Connection connection = context.getBean(Connection)
        CoreConsumer consumer = context.getBean(CoreConsumer)

        when:
        connection.publish("core.outside.stream", "core".bytes)

        then:
        new PollingConditions(timeout: 10).eventually {
            consumer.errors.size() == 1
            consumer.errors[0].cause instanceof UnsatisfiedArgumentException
        }
        (consumer.errors[0].cause as UnsatisfiedArgumentException).argument.type == NatsJetStreamMetaData
        consumer.invocations.get() == 0

        cleanup:
        context.close()
    }

    @Requires(property = "spec.name", value = "NatsAcknowledgementSpec")
    @NatsListener
    static class CoreConsumer implements NatsListenerExceptionHandler {

        List<NatsListenerException> errors = new CopyOnWriteArrayList<>()

        AtomicInteger invocations = new AtomicInteger()

        @Subject("core.outside.stream")
        void listen(byte[] data, NatsJetStreamMetaData metaData) {
            invocations.incrementAndGet()
        }

        @Override
        void handle(NatsListenerException exception) {
            errors.add(exception)
        }
    }

    @Requires(property = "spec.name", value = "NatsAcknowledgementSpec")
    @JetStreamClient
    static interface MyProducer {

        PublishAck send(@Subject String subject, @MessageBody byte[] data)
    }

    @Requires(property = "spec.name", value = "NatsAcknowledgementSpec")
    @JetStreamListener
    static class MyConsumer {

        @Inject
        JetStreamManagement jsm

        List<Long> deliveredCounts = new CopyOnWriteArrayList<>()

        AtomicInteger slowDeliveries = new AtomicInteger()

        AtomicBoolean slowFinished = new AtomicBoolean()

        AtomicLong pendingAfterAckSync = new AtomicLong(-1)

        @PushConsumer(value = "widgets", durable = "ack-term", subject = "subject.ack.term", ackPolicy = AckPolicy.Explicit, ackWait = 1000L)
        void term(byte[] data, NatsAcknowledgement ack, NatsJetStreamMetaData metaData) {
            deliveredCounts.add(metaData.deliveredCount())
            if (metaData.deliveredCount() == 1) {
                ack.nack()
            } else {
                ack.term()
            }
        }

        @PushConsumer(value = "widgets", durable = "ack-progress", subject = "subject.ack.progress", ackPolicy = AckPolicy.Explicit, ackWait = 1000L)
        void slow(byte[] data, NatsAcknowledgement ack) {
            slowDeliveries.incrementAndGet()
            8.times {
                Thread.sleep(300)
                ack.inProgress()
            }
            ack.ack()
            slowFinished.set(true)
        }

        @PushConsumer(value = "widgets", durable = "ack-sync", subject = "subject.ack.sync", ackPolicy = AckPolicy.Explicit)
        void sync(byte[] data, NatsAcknowledgement ack) {
            ack.ackSync(Duration.ofSeconds(5))
            pendingAfterAckSync.set(jsm.getConsumerInfo("widgets", "ack-sync").getNumAckPending())
        }
    }
}
