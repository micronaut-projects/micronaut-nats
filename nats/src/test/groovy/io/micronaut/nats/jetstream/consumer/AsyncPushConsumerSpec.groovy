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
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.jetstream.AbstractJetstreamTest
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import io.micronaut.nats.jetstream.annotation.PushConsumer
import io.micronaut.nats.jetstream.exception.JetStreamListenerException
import io.micronaut.nats.jetstream.exception.JetStreamListenerExceptionHandler
import io.nats.client.Connection
import io.nats.client.Nats
import io.nats.client.api.AckPolicy
import io.nats.client.api.ConsumerConfiguration
import io.nats.client.api.StorageType
import io.nats.client.api.StreamConfiguration
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList

class AsyncPushConsumerSpec extends AbstractJetstreamTest {

    PollingConditions conditions = new PollingConditions(timeout: 5)

    void "a message is acknowledged once the future of the listener is complete"() {
        given:
        ApplicationContext context = startContext()
        AsyncConsumer consumer = context.getBean(AsyncConsumer)
        Connection connection = context.getBean(Connection)

        when:
        connection.jetStream().publish("subject.async", "first".bytes)
        connection.jetStream().publish("subject.async", "second".bytes)

        then:
        conditions.eventually {
            assert consumer.received == ["first"]
        }

        when: "there is time to acknowledge it and to deliver the other one"
        sleep(500)

        then:
        consumer.received == ["first"]
        acknowledged(connection) == 0

        when:
        consumer.done.complete(null)

        then:
        conditions.eventually {
            assert consumer.received == ["first", "second"]
            assert acknowledged(connection) == 2
        }

        cleanup:
        context.close()
    }

    void "a message is acknowledged once the future is complete without keeping a thread of the executor"() {
        given: "a reader, a writer, and the dispatchers of the consumer and of responses, which leave one thread for the listener"
        ApplicationContext context = startContext("nats.default.use-dispatcher-with-executor": true,
                "micronaut.executors.consumer.type": "fixed", "micronaut.executors.consumer.n-threads": 5)
        AsyncConsumer consumer = context.getBean(AsyncConsumer)
        Connection connection = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")

        when:
        connection.jetStream().publish("subject.async", "first".bytes)
        connection.jetStream().publish("subject.async", "second".bytes)

        then:
        conditions.eventually {
            assert consumer.received == ["first", "second"]
        }

        when: "there is time to acknowledge them"
        sleep(500)

        then:
        acknowledged(connection) == 0

        when:
        consumer.done.complete(null)

        then:
        conditions.eventually {
            assert acknowledged(connection) == 2
        }

        cleanup:
        connection?.close()
        context.close()
    }

    void "a message of an existing consumer that expects no acknowledgement is not acknowledged"() {
        given:
        Connection connection = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")
        connection.jetStreamManagement().addStream(StreamConfiguration.builder()
                .name("widgets").subjects("subject.>").storageType(StorageType.Memory).build())
        connection.jetStreamManagement().addOrUpdateConsumer("widgets", ConsumerConfiguration.builder()
                .durable("async-consumer").deliverSubject("async-deliver").filterSubject("subject.async").ackPolicy(AckPolicy.None).build())
        List<String> acknowledgements = new CopyOnWriteArrayList<>()
        connection.createDispatcher { acknowledgements.add(it.subject) }.subscribe('$JS.ACK.>')
        connection.flush(Duration.ofSeconds(2))
        ApplicationContext context = startContext("nats.default.use-dispatcher-with-executor": true)
        AsyncConsumer consumer = context.getBean(AsyncConsumer)
        consumer.done.complete(null)

        when:
        connection.jetStream().publish("subject.async", "first".bytes)

        then:
        conditions.eventually {
            assert consumer.received == ["first"]
        }

        when: "there is time to acknowledge it"
        sleep(500)

        then:
        acknowledgements.empty

        cleanup:
        context?.close()
        connection?.close()
    }

    void "a future that fails is handled as an exception of the listener"() {
        given:
        ApplicationContext context = startContext()
        AsyncConsumer consumer = context.getBean(AsyncConsumer)
        consumer.done.completeExceptionally(failure)
        Connection connection = context.getBean(Connection)

        when:
        connection.jetStream().publish("subject.async", "first".bytes)

        then:
        conditions.eventually {
            assert consumer.errors.size() == 1
            assert consumer.errors[0].cause.is(failure)
            assert acknowledged(connection) == 1
        }

        cleanup:
        context.close()

        where:
        failure << [new IllegalStateException("boom"), new InterruptedException("boom")]
    }

    void "a message is not acknowledged if the consumer stops before the listener is done"() {
        given:
        Connection connection = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")
        ApplicationContext context = startContext()
        AsyncConsumer consumer = context.getBean(AsyncConsumer)
        connection.jetStream().publish("subject.async", "first".bytes)
        conditions.eventually {
            assert consumer.received == ["first"]
        }

        when: "only the consumers are stopped, so that they could still acknowledge"
        context.getBean(io.micronaut.nats.jetstream.intercept.JetStreamPushConsumerAdvice).close()

        then:
        conditions.eventually {
            assert consumer.errors.size() == 1
            assert consumer.errors[0].cause instanceof InterruptedException
        }

        when: "there is time to acknowledge it"
        sleep(500)

        then:
        acknowledged(connection) == 0

        cleanup:
        context?.close()
        connection?.close()
    }

    private static long acknowledged(Connection connection) {
        connection.jetStreamManagement().getConsumerInfo("widgets", "async-consumer").ackFloor.consumerSequence
    }

    @Requires(property = "spec.name", value = "AsyncPushConsumerSpec")
    @JetStreamListener
    static class AsyncConsumer implements JetStreamListenerExceptionHandler {

        List<String> received = new CopyOnWriteArrayList<>()
        List<JetStreamListenerException> errors = new CopyOnWriteArrayList<>()
        CompletableFuture<Void> done = new CompletableFuture<>()

        @PushConsumer(value = "widgets", durable = "async-consumer")
        @Subject("subject.async")
        CompletionStage<Void> listen(byte[] data) {
            received.add(new String(data))
            return done
        }

        @Override
        void handle(JetStreamListenerException exception) {
            errors.add(exception)
        }
    }
}
