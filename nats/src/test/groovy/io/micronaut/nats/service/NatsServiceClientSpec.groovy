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

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.annotation.Nullable
import io.micronaut.messaging.annotation.MessageHeader
import io.micronaut.nats.AbstractNatsTest
import io.micronaut.nats.annotation.RequestTimeout
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.exception.NatsClientException
import io.micronaut.nats.exception.NatsNoRespondersException
import io.micronaut.nats.exception.NatsRequestTimeoutException
import io.micronaut.nats.service.annotation.NatsEndpoint
import io.micronaut.nats.service.annotation.NatsService
import io.micronaut.nats.service.annotation.NatsServiceClient
import io.nats.client.Connection
import io.nats.client.Dispatcher
import io.nats.client.Message
import io.nats.client.impl.Headers
import io.nats.client.impl.NatsMessage
import org.reactivestreams.Publisher
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Shared

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class NatsServiceClientSpec extends AbstractNatsTest {

    private static final Map THREADS = ["micronaut.executors.consumer.type"     : "fixed",
                                        "micronaut.executors.consumer.n-threads": 20]

    @Shared
    @AutoCleanup
    ApplicationContext context = startContext(THREADS + ["stock.subjects": "shop.stock"])

    void "a client calls the endpoints of the contract that it shares with the service"() {
        given:
        StockClient client = context.getBean(StockClient)
        StockService service = context.getBean(StockService)
        service.removed.clear()

        expect:
        client.list() == ["apple", "pear"]
        client.find("apple") == "found apple"
        client.findLater("apple").get(5, TimeUnit.SECONDS) == "found apple"
        client.report("stock.report.daily") == "report of stock.report.daily"
        client.total() == 2L

        when:
        client.remove("apple")

        then:
        service.removed == ["apple"]

        and:
        client.removeForBytes("banana") == new byte[0]
    }

    void "a request has the headers of its client and of its own arguments only"() {
        given:
        StockClient client = context.getBean(StockClient)

        expect:
        client.tag("truck", new Headers().add("X-Batch", "7"), "apple") == "apple from truck, batch 7, client stock"
        client.tag(null, new Headers(), "pear") == "pear from null, batch null, client stock"
    }

    void "clients of the same contract keep their own headers, result types, timeouts and names"() {
        given:
        StockClient stock = context.getBean(StockClient)
        AuditClient audit = context.getBean(AuditClient)

        expect:
        stock.tag(null, new Headers(), "pear") == "pear from null, batch null, client stock"
        audit.tag(null, new Headers(), "pear") == "pear from null, batch null, client audit"
        stock.total() == 2L
        audit.total() == [0, 0, 0, 0, 0, 0, 0, 2] as byte[]

        when:
        stock.find("pear")

        then:
        NatsServiceErrorException stockError = thrown()
        stockError.service == "Stock"

        when:
        audit.find("pear")

        then:
        NatsServiceErrorException auditError = thrown()
        auditError.service == "Audit"

        when:
        stock.slow()

        then:
        noExceptionThrown()

        when:
        audit.slow()

        then:
        thrown(NatsRequestTimeoutException)
    }

    void "an error reply is thrown: #kind"() {
        when:
        call(context.getBean(StockClient))

        then:
        NatsServiceErrorException e = thrown()
        e.message == "The endpoint $endpoint of the NATS service Stock replied with the error 404: No such item"
        e.service == "Stock"
        e.endpoint == endpoint
        e.code == 404
        e.description == "No such item"
        e.getBody(String).get() == "gone pear"

        where:
        kind        | endpoint | call
        "blocking"  | "find"   | { StockClient client -> client.find("pear") }
        "void"      | "remove" | { StockClient client -> client.remove("pear") }
        "future"    | "find"   | { StockClient client -> result(client.findLater("pear")) }
        "publisher" | "find"   | { StockClient client -> Mono.from(client.findReactively("pear")).block() }
    }

    void "a reply of another responder is an error when it has a header of one, unless the message is returned"() {
        given:
        Connection connection = context.getBean(Connection)
        ForeignClient client = context.getBean(ForeignClient)
        Dispatcher responder = connection.createDispatcher { Message request ->
            Headers headers = request.subject == "foreign.description"
                ? new Headers().add("Nats-Service-Error", "Nope")
                : new Headers().add("Nats-Service-Error-Code", "E42")
            connection.publish(NatsMessage.builder().subject(request.replyTo).headers(headers).build())
        }
        responder.subscribe("foreign.*")

        when:
        client.description("one")

        then:
        NatsServiceErrorException described = thrown()
        described.code == null
        described.description == "Nope"
        !described.getBody(byte[]).present

        when:
        client.code("one")

        then:
        NatsServiceErrorException coded = thrown()
        coded.code == null
        coded.description == null

        and:
        client.message("one").headers.getFirst("Nats-Service-Error-Code") == "E42"

        cleanup:
        connection.closeDispatcher(responder)
    }

    void "a request that can not be made or that gets no reply fails"() {
        when:
        context.getBean(ForeignClient).nobody()

        then:
        thrown(NatsNoRespondersException)

        when:
        context.getBean(StockClient).unaddressed()

        then:
        NatsClientException wildcard = thrown()
        wildcard.message == "The subject [stock.report.*] of the endpoint [unaddressed] of the NATS service [Stock] " +
            "has wildcards: pass the subject to request as a @Subject argument"

        when:
        context.getBean(ForeignClient).twoBodies("one", "two")

        then:
        NatsClientException leftover = thrown()
        leftover.message.startsWith("The argument [second] of method [")
        leftover.message.endsWith("can not be sent: it is not a subject, a header or the only body")
    }

    private static Object result(CompletableFuture<?> future) {
        try {
            return future.get(5, TimeUnit.SECONDS)
        } catch (ExecutionException e) {
            throw e.cause
        }
    }

    static interface StockOperations<T> {

        @NatsEndpoint(subject = '${stock.subjects}.list')
        List<String> list()

        @NatsEndpoint(subject = "stock.tag")
        String tag(@Nullable @MessageHeader("X-Source") String source, Headers headers, String item)

        @NatsEndpoint(subject = "stock.find")
        String find(String item)

        @NatsEndpoint(subject = "stock.report.*")
        String report(@Subject String subject)

        @NatsEndpoint(subject = "stock.remove")
        void remove(String item)

        @NatsEndpoint(subject = "stock.total")
        T total()

        @NatsEndpoint(subject = "stock.slow")
        void slow()
    }

    @NatsService(name = "Stock", version = "1.0.0")
    @Requires(property = "spec.name", value = "NatsServiceClientSpec")
    static class StockService implements StockOperations<Long> {

        final List<String> removed = new CopyOnWriteArrayList<>()

        @Override
        List<String> list() {
            ["apple", "pear"]
        }

        @Override
        String tag(@Nullable String source, Headers headers, String item) {
            "$item from $source, batch ${headers.getFirst('X-Batch')}, client ${headers.getFirst('X-Client')}"
        }

        @Override
        String find(String item) {
            check(item)
            "found " + item
        }

        @Override
        String report(String subject) {
            "report of " + subject
        }

        @Override
        void remove(String item) {
            check(item)
            removed.add(item)
        }

        @Override
        Long total() {
            2L
        }

        @Override
        void slow() {
            sleep 600
        }

        private static void check(String item) {
            if (item == "pear") {
                throw new NatsServiceException(404, "No such item", "gone " + item)
            }
        }
    }

    @NatsServiceClient("Stock")
    @MessageHeader(name = "X-Client", value = "stock")
    @Requires(property = "spec.name", value = "NatsServiceClientSpec")
    static interface StockClient extends StockOperations<Long> {

        @NatsEndpoint(subject = "stock.find", name = "find")
        CompletableFuture<String> findLater(String item)

        @NatsEndpoint(subject = "stock.find", name = "find")
        Publisher<String> findReactively(String item)

        @NatsEndpoint(subject = "stock.report.*")
        String unaddressed()

        @NatsEndpoint(subject = "stock.remove", name = "remove")
        byte[] removeForBytes(String item)
    }

    @NatsServiceClient("Audit")
    @RequestTimeout("300ms")
    @MessageHeader(name = "X-Client", value = "audit")
    @Requires(property = "spec.name", value = "NatsServiceClientSpec")
    static interface AuditClient extends StockOperations<byte[]> {
    }

    @NatsServiceClient("Foreign")
    @Requires(property = "spec.name", value = "NatsServiceClientSpec")
    static interface ForeignClient {

        @NatsEndpoint(subject = "foreign.description")
        String description(String value)

        @NatsEndpoint(subject = "foreign.code")
        String code(String value)

        @NatsEndpoint(subject = "foreign.code")
        Message message(String value)

        @NatsEndpoint(subject = "nobody.listens")
        void nobody()

        @NatsEndpoint(subject = "nobody.listens")
        String twoBodies(String first, String second)
    }
}
