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
import io.micronaut.nats.annotation.NatsListener
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.exception.NatsListenerException
import io.micronaut.nats.exception.NatsListenerExceptionHandler
import io.nats.client.Connection
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.util.concurrent.PollingConditions

import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList

class AsyncListenerSpec extends AbstractNatsTest {

    @Shared
    @AutoCleanup
    ApplicationContext context = startContext()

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

    /** The type variable is not what the future completes with. */
    static class TaggedFuture<T> extends CompletableFuture<String> {
    }

    /** The type variable is what the future completes with, whatever it is called. */
    static class Reply<R> extends CompletableFuture<R> {
    }

    /** What the future completes with is said by the class that this one extends. */
    static class Ack extends Reply<Void> {
    }

    static class NamedAck extends Ack {
    }

    private static byte[] bytes(String text) {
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
}
