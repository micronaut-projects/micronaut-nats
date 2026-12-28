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
package io.micronaut.nats.service

import io.micronaut.aop.Around
import io.micronaut.aop.InterceptorBean
import io.micronaut.aop.MethodInterceptor
import io.micronaut.aop.MethodInvocationContext
import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requires
import io.micronaut.messaging.annotation.MessageHeader
import io.micronaut.nats.AbstractNatsTest
import io.micronaut.nats.exception.NatsListenerException
import io.micronaut.nats.exception.NatsListenerExceptionHandler
import io.micronaut.nats.service.annotation.NatsEndpoint
import io.micronaut.nats.service.annotation.NatsService
import io.micronaut.runtime.graceful.GracefulShutdownManager
import io.nats.client.Connection
import io.nats.client.Message
import io.nats.client.Subscription
import io.nats.service.Discovery
import io.nats.service.InfoResponse
import jakarta.inject.Singleton
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.util.concurrent.PollingConditions

import java.lang.annotation.ElementType
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.annotation.Target
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NatsServiceSpec extends AbstractNatsTest {

    private static final Map THREADS = ["micronaut.executors.consumer.type"     : "fixed",
                                        "micronaut.executors.consumer.n-threads": 20]

    @Shared
    @AutoCleanup
    ApplicationContext context = startContext(THREADS + [
        "nats.default.service-prefix": "ACME",
        "orders.subjects"            : "shop.orders",
        "orders.team"                : "checkout",
        "orders.format"              : "text"])

    PollingConditions conditions = new PollingConditions(timeout: 5)

    void "the endpoints of a contract are found by discovery and reply to requests"() {
        given:
        Connection connection = context.getBean(Connection)

        when:
        List<InfoResponse> services = new Discovery(connection, 1000, 10, "ACME").info("OrderService")

        then:
        services.size() == 1
        services[0].version == "1.2.3"
        services[0].description == "Handles orders"
        services[0].metadata == [team: "checkout"]
        services[0].endpoints.collect { [it.name, it.subject, it.queueGroup, it.metadata] } as Set == [
            ["create", "shop.orders.create", "q", [format: "text"]],
            ["cancel", "shop.orders.cancel", "cancellers", null],
            ["audit", "shop.orders.audit", null, null]
        ] as Set

        and:
        text(request(connection, "shop.orders.create", "one")) == "audited created one"
    }

    void "an endpoint which fails replies with an error: #subject"() {
        given:
        Connection connection = context.getBean(Connection)
        FailingService service = context.getBean(FailingService)
        service.handled.clear()

        when:
        Message reply = request(connection, subject, "42")

        then:
        reply.headers.getFirst("Nats-Service-Error-Code") == code
        reply.headers.getFirst("Nats-Service-Error").startsWith(error)
        text(reply) == body

        when:
        request(connection, subject, "42")

        then:
        conditions.eventually {
            assert service.handled*.message == reported * 2
        }

        where:
        subject               | code  | error                                                                                                                                       | body      | reported
        "fail.rejected"       | "404" | "No such order"                                                                                                                             | "gone 42" | []
        "fail.broken"         | "500" | "java.lang.IllegalStateException: broken f?r"                                                                                               | ""        | ["An error occurred processing the message"]
        "fail.header"         | "400" | "io.micronaut.core.bind.exceptions.UnsatisfiedArgumentException"                                                                            | ""        | ["An error occurred binding the message to the method"]
        "fail.unserializable" | "500" | "io.micronaut.core.serialize.exceptions.SerializationException: Could not find a serializer for the result of type [java.net.URI]"          | ""        | ["An error occurred processing the message"]
    }

    void "an endpoint replies once it has a result: #subject"() {
        when:
        Message reply = request(context.getBean(Connection), subject, "one")

        then:
        text(reply) == body
        !reply.hasHeaders()

        where:
        subject          | body
        "result.nothing" | ""
        "result.future"  | "later one"
    }

    void "each request gets exactly one reply"() {
        given:
        Connection connection = context.getBean(Connection)
        Subscription inbox = connection.subscribe("one.reply.inbox")

        when:
        ["broken", "large", "interrupted", "normal"].each {
            connection.publish("one.reply", "one.reply.inbox", it.bytes)
        }
        List<Message> replies = (1..4).collect { inbox.nextMessage(Duration.ofSeconds(5)) }

        then:
        replies.collect { [it.headers?.getFirst("Nats-Service-Error-Code"), text(it)] } == [
            ["500", ""],
            ["500", ""],
            [null, "interrupted"],
            [null, "normal"]
        ]
        replies[0].headers.getFirst("Nats-Service-Error") == "java.lang.IllegalStateException: broken"
        replies[1].headers.getFirst("Nats-Service-Error") ==
            "java.lang.IllegalArgumentException: Message payload size exceed server configuration 2097152 vs 1048576"
        inbox.nextMessage(Duration.ofMillis(500)) == null

        cleanup:
        inbox.unsubscribe()
    }

    void "a service which is declared wrongly fails the startup: #invalid"() {
        when:
        startContext(THREADS + ["spec.name": "NatsServiceSpec.invalid", "spec.invalid": invalid])

        then:
        Exception e = thrown()
        e.message.contains("Could not start the NATS service ${type.name}: ")
        e.message.contains(cause)

        where:
        invalid        | type                  | cause
        "version"      | InvalidVersionService | "Service Version"
        "name"         | InvalidNameService    | "Service Name"
        "overloads"    | OverloadedService     | "More than one endpoint is named echo"
        "subscription" | SubscribingService    | "The endpoint subscribe has a Subscription argument"
        "no endpoint"  | EmptyService          | "There is no method annotated with @NatsEndpoint"
    }

    void "a graceful shutdown replies to the running and the buffered requests and ends the discovery"() {
        given:
        ApplicationContext shutdownContext = startContext(THREADS + ["spec.name": "NatsServiceSpec.shutdown"])
        Connection connection = shutdownContext.getBean(Connection)
        SlowService service = shutdownContext.getBean(SlowService)
        Subscription inbox = connection.subscribe("slow.inbox")

        when:
        connection.publish("slow.work", "slow.inbox", "one".bytes)
        connection.publish("slow.work", "slow.inbox", "two".bytes)

        then:
        conditions.eventually {
            assert service.received == ["one"]
            assert shutdownContext.getBean(NatsServiceProcessor).reportActiveTasks().asLong == 2
        }

        when:
        CompletableFuture<?> shutdown = shutdownContext.getBean(GracefulShutdownManager)
            .shutdownGracefully().toCompletableFuture()

        then: "the service is not found anymore while it still handles the requests"
        conditions.eventually {
            assert new Discovery(connection, 500, 5).info("SlowService").empty
        }
        !shutdown.done

        when:
        service.release.countDown()
        shutdown.get(10, TimeUnit.SECONDS)

        then:
        (1..2).collect { text(inbox.nextMessage(Duration.ofSeconds(5))) } == ["done one", "done two"]

        cleanup:
        service?.release?.countDown()
        shutdownContext?.close()
    }

    private static Message request(Connection connection, String subject, String body) {
        Message reply = connection.request(subject, body.bytes, Duration.ofSeconds(5))
        assert reply != null
        return reply
    }

    private static String text(Message message) {
        new String(message.data)
    }

    static interface Operations<I, O> {

        @NatsEndpoint(subject = '${orders.subjects}.create', metadata = @Property(name = "format", value = '${orders.format}'))
        O create(I input)

        @NatsEndpoint(subject = '${orders.subjects}.cancel', queueGroup = "cancellers")
        O cancel(I input)

        @NatsEndpoint(subject = '${orders.subjects}.audit', queueGroupDisabled = true)
        O audit(I input)
    }

    @Audited
    @NatsService(name = "OrderService", version = "1.2.3", description = "Handles orders",
        metadata = @Property(name = "team", value = '${orders.team}'))
    @Requires(property = "spec.name", value = "NatsServiceSpec")
    static class OrderService implements Operations<String, String> {

        @Override
        String create(String input) {
            "created " + input
        }

        @Override
        String cancel(String input) {
            "cancelled " + input
        }

        @Override
        String audit(String input) {
            "noted " + input
        }
    }

    @Singleton
    @InterceptorBean(Audited)
    @Requires(property = "spec.name", value = "NatsServiceSpec")
    static class AuditInterceptor implements MethodInterceptor<Object, Object> {
        @Override
        Object intercept(MethodInvocationContext<Object, Object> invocation) {
            "audited " + invocation.proceed()
        }
    }

    @NatsService(name = "FailingService", version = "1.0.0")
    @Requires(property = "spec.name", value = "NatsServiceSpec")
    static class FailingService implements NatsListenerExceptionHandler {

        final List<NatsListenerException> handled = new CopyOnWriteArrayList<>()

        @NatsEndpoint(subject = "fail.rejected")
        String rejected(String id) {
            throw new NatsServiceException(404, "No such order", "gone " + id)
        }

        @NatsEndpoint(subject = "fail.broken")
        String broken(String id) {
            throw new IllegalStateException("broken\nfür")
        }

        @NatsEndpoint(subject = "fail.header")
        String header(@MessageHeader String tenant, String id) {
            tenant + id
        }

        @NatsEndpoint(subject = "fail.unserializable")
        URI unserializable(String id) {
            URI.create("orders:" + id)
        }

        @Override
        void handle(NatsListenerException exception) {
            handled.add(exception)
        }
    }

    @NatsService(name = "ResultService", version = "1.0.0")
    @Requires(property = "spec.name", value = "NatsServiceSpec")
    static class ResultService {

        @NatsEndpoint(subject = "result.nothing")
        void nothing(String value) {
        }

        @NatsEndpoint(subject = "result.future")
        CompletableFuture<String> future(String value) {
            CompletableFuture.supplyAsync { "later " + value }
        }
    }

    @NatsService(name = "OneReplyService", version = "1.0.0")
    @Requires(property = "spec.name", value = "NatsServiceSpec")
    static class OneReplyService implements NatsListenerExceptionHandler {

        @NatsEndpoint(subject = "one.reply")
        String reply(String kind) {
            if (kind == "broken") {
                throw new IllegalStateException("broken")
            }
            if (kind == "large") {
                return "x" * (2 * 1024 * 1024)
            }
            if (kind == "interrupted") {
                Thread.currentThread().interrupt()
            }
            return kind
        }

        @Override
        void handle(NatsListenerException exception) {
            throw new Error("the exception handler failed")
        }
    }

    @NatsService(name = "InvalidVersion", version = "1")
    @Requires(property = "spec.invalid", value = "version")
    static class InvalidVersionService {
        @NatsEndpoint(subject = "invalid.version")
        String echo(String value) {
            value
        }
    }

    @NatsService(name = "my service", version = "1.0.0")
    @Requires(property = "spec.invalid", value = "name")
    static class InvalidNameService {
        @NatsEndpoint(subject = "invalid.name")
        String echo(String value) {
            value
        }
    }

    @NatsService(name = "Overloaded", version = "1.0.0")
    @Requires(property = "spec.invalid", value = "overloads")
    static class OverloadedService {
        @NatsEndpoint(subject = "invalid.first")
        String echo(String value) {
            value
        }

        @NatsEndpoint(subject = "invalid.second")
        String echo(String value, Connection connection) {
            value
        }
    }

    @NatsService(name = "Subscribing", version = "1.0.0")
    @Requires(property = "spec.invalid", value = "subscription")
    static class SubscribingService {
        @NatsEndpoint(subject = "invalid.subscription")
        String subscribe(String value, Subscription subscription) {
            value
        }
    }

    @NatsService(name = "Empty", version = "1.0.0")
    @Requires(property = "spec.invalid", value = "no endpoint")
    static class EmptyService {
    }

    @NatsService(name = "SlowService", version = "1.0.0")
    @Requires(property = "spec.name", value = "NatsServiceSpec.shutdown")
    static class SlowService {

        final List<String> received = new CopyOnWriteArrayList<>()
        final CountDownLatch release = new CountDownLatch(1)

        @NatsEndpoint(subject = "slow.work")
        String work(String value) {
            received.add(value)
            release.await(10, TimeUnit.SECONDS)
            "done " + value
        }
    }
}

@Around
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@interface Audited {
}
