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
package io.micronaut.nats

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.type.Argument
import io.micronaut.nats.annotation.NatsListener
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.exception.NatsListenerException
import io.micronaut.nats.exception.NatsListenerExceptionHandler
import io.micronaut.nats.serdes.NatsMessageSerDes
import io.micronaut.scheduling.TaskExecutors
import io.nats.client.Connection
import io.nats.client.Message
import io.nats.client.Nats
import jakarta.inject.Named
import jakarta.inject.Singleton
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.util.concurrent.PollingConditions

import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService

class AsyncListenerSpec extends AbstractNatsTest {

    // each listener method keeps a thread, and there are more of them than a small machine has by default
    @Shared
    @AutoCleanup
    ApplicationContext context = startContext("micronaut.executors.consumer.type": "fixed", "micronaut.executors.consumer.n-threads": 20)

    PollingConditions conditions = new PollingConditions(timeout: 5)

    void "the next message is delivered once the future of the listener is complete"() {
        given:
        Connection connection = context.getBean(Connection)
        AsyncConsumer consumer = context.getBean(AsyncConsumer)

        when:
        connection.publish("async-order", bytes("first"))
        connection.publish("async-order", bytes("second"))

        then:
        conditions.eventually {
            assert consumer.received == ["first"]
        }

        when: "there is time to deliver the other message"
        sleep(500)

        then:
        consumer.received == ["first"]

        when:
        consumer.done.complete(null)

        then:
        conditions.eventually {
            assert consumer.received == ["first", "second"]
        }
    }

    void "the reply is what the future completes with"() {
        given:
        Connection connection = context.getBean(Connection)

        expect:
        new String(connection.request("async-reply", bytes("abc"), Duration.ofSeconds(3)).data, StandardCharsets.UTF_8) == "ABC"
    }

    void "the reply is what a future with a type variable of its own completes with"() {
        given:
        Connection connection = context.getBean(Connection)

        expect:
        connection.request("async-tagged", bytes("abc"), Duration.ofSeconds(3)).data == bytes("ABC")
    }

    void "the serializer of a reply is told the type arguments of what the future completes with"() {
        given:
        Connection connection = context.getBean(Connection)

        expect:
        connection.request("async-orders", bytes("abc"), Duration.ofSeconds(3)).data == bytes("orders: abc-1, abc-2")
    }

    void "a listener whose future has no value does not reply"() {
        given:
        Connection connection = context.getBean(Connection)
        AsyncConsumer consumer = context.getBean(AsyncConsumer)

        expect:
        connection.request(subject, bytes(subject), Duration.ofMillis(500)) == null
        consumer.withoutReply.contains(subject)

        where:
        subject << ["async-void", "async-void-subtype", "async-void-class"]
    }

    void "a future that fails is handled as an exception of the listener"() {
        given:
        Connection connection = context.getBean(Connection)
        AsyncConsumer consumer = context.getBean(AsyncConsumer)

        when:
        connection.publish("async-failure", bytes("abc"))

        then:
        conditions.eventually {
            assert consumer.errors.size() == 1
            assert consumer.errors[0].cause instanceof IllegalStateException
            assert consumer.errors[0].cause.message == "boom abc"
            assert consumer.errors[0].messageState.isPresent()
        }
    }

    void "a listener can complete its future on the executor that calls it"() {
        given: "a reader, a writer and a dispatcher, which leave one thread for the listener"
        ApplicationContext context = startContext("spec.name": "AsyncListenerSpec-executor",
                "nats.default.use-dispatcher-with-executor": true,
                "micronaut.executors.consumer.type": "fixed", "micronaut.executors.consumer.n-threads": 4)
        Connection connection = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")

        expect:
        connection.request("async-executor", bytes("abc"), Duration.ofSeconds(3))?.data == bytes("ABC")

        cleanup:
        connection?.close()
        context.close()
    }

    /** The type variable is not what the future completes with. */
    static class TaggedFuture<T> extends CompletableFuture<String> {
    }

    static class Order {
        String name
    }

    static class Orders extends CompletableFuture<List<Order>> {
    }

    @Requires(property = "spec.name", value = "AsyncListenerSpec")
    @Singleton
    static class OrdersSerDes implements NatsMessageSerDes<List<Order>> {

        @Override
        List<Order> deserialize(Message message, Argument<List<Order>> argument) {
            throw new UnsupportedOperationException()
        }

        @Override
        byte[] serialize(List<Order> data) {
            return bytes("orders: " + data*.name.join(", "))
        }

        @Override
        boolean supports(Argument<List<Order>> type) {
            return type.type == List && type.firstTypeVariable.map { it.type == Order }.orElse(false)
        }

        @Override
        int getOrder() {
            return HIGHEST_PRECEDENCE
        }
    }

    /** The type variable is what the future completes with, whatever it is called. */
    static class Reply<R> extends CompletableFuture<R> {
    }

    /** What the future completes with is said by the class that this one extends. */
    static class Ack extends Reply<Void> {
    }

    static class NamedAck extends Ack {
    }

    static byte[] bytes(String text) {
        text.getBytes(StandardCharsets.UTF_8)
    }

    @Requires(property = "spec.name", value = "AsyncListenerSpec")
    @NatsListener
    static class AsyncConsumer implements NatsListenerExceptionHandler {

        List<String> received = new CopyOnWriteArrayList<>()
        List<String> withoutReply = new CopyOnWriteArrayList<>()
        List<NatsListenerException> errors = new CopyOnWriteArrayList<>()
        CompletableFuture<Void> done = new CompletableFuture<>()

        @Subject("async-order")
        CompletionStage<Void> listen(String data) {
            received.add(data)
            return done
        }

        @Subject("async-reply")
        CompletableFuture<String> reply(String data) {
            return CompletableFuture.supplyAsync { data.toUpperCase() }
        }

        @Subject("async-orders")
        Orders orders(String data) {
            Orders orders = new Orders()
            orders.complete([new Order(name: data + "-1"), new Order(name: data + "-2")])
            return orders
        }

        @Subject("async-tagged")
        TaggedFuture<Void> tagged(String data) {
            TaggedFuture<Void> future = new TaggedFuture<>()
            future.complete(data.toUpperCase())
            return future
        }

        @Subject("async-void")
        CompletionStage<Void> withoutReply(String data) {
            return CompletableFuture.runAsync { withoutReply.add(data) }
        }

        @Subject("async-void-subtype")
        Reply<Void> withoutReplyOfSubtype(String data) {
            withoutReply.add(data)
            Reply<Void> reply = new Reply<>()
            reply.complete(null)
            return reply
        }

        @Subject("async-void-class")
        NamedAck withoutReplyOfClass(String data) {
            withoutReply.add(data)
            NamedAck ack = new NamedAck()
            ack.complete(null)
            return ack
        }

        @Subject("async-failure")
        CompletionStage<Void> fail(String data) {
            return CompletableFuture.runAsync { throw new IllegalStateException("boom " + data) }
        }

        @Override
        void handle(NatsListenerException exception) {
            errors.add(exception)
        }
    }

    @Requires(property = "spec.name", value = "AsyncListenerSpec-executor")
    @NatsListener
    static class ExecutorConsumer {

        private final ExecutorService executor

        ExecutorConsumer(@Named(TaskExecutors.MESSAGE_CONSUMER) ExecutorService executor) {
            this.executor = executor
        }

        @Subject("async-executor")
        CompletionStage<String> reply(String data) {
            return CompletableFuture.supplyAsync({ data.toUpperCase() }, executor)
        }
    }
}
