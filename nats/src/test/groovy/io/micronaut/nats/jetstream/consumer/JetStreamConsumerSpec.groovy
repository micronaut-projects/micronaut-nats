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
import io.micronaut.context.event.ApplicationEventListener
import io.micronaut.context.event.ShutdownEvent
import io.micronaut.context.exceptions.ConfigurationException
import io.micronaut.core.order.Ordered
import io.micronaut.nats.jetstream.AbstractJetstreamTest
import io.micronaut.nats.jetstream.JetStreamConsumerRegistry
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import io.micronaut.nats.jetstream.bind.NatsAcknowledgement
import io.micronaut.nats.jetstream.exception.JetStreamListenerException
import io.micronaut.nats.jetstream.exception.JetStreamListenerExceptionHandler
import io.micronaut.nats.jetstream.intercept.JetStreamConsumerAdvice
import io.micronaut.runtime.graceful.GracefulShutdownManager
import io.nats.client.Connection
import io.nats.client.JetStream
import io.nats.client.JetStreamManagement
import io.nats.client.Nats
import io.nats.client.api.ConsumerConfiguration
import io.nats.client.api.ConsumerInfo
import io.nats.client.api.StorageType
import io.nats.client.api.StreamConfiguration
import jakarta.inject.Singleton
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Unroll
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class JetStreamConsumerSpec extends AbstractJetstreamTest {

    static final String CONSUMERS = "nats.default.jetstream.streams.widgets.consumers"

    PollingConditions conditions = new PollingConditions(timeout: 30)

    void "a message is acknowledged once its stage completes, and stays unacknowledged when the stage fails"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "stage",
                (CONSUMERS + ".stage.filter-subject"): "subject.stage",
                (CONSUMERS + ".stage.ack-wait"): "10s",
                (CONSUMERS + ".manual.filter-subject"): "subject.manual",
                (CONSUMERS + ".manual.ack-wait"): "60s",
                (CONSUMERS + ".audit.ordered"): true,
                (CONSUMERS + ".audit.filter-subject"): "subject.audit")
        StageListener listener = context.getBean(StageListener)
        JetStream jetStream = context.getBean(JetStream)
        JetStreamManagement jsm = context.getBean(JetStreamManagement)

        when:
        jetStream.publish("subject.stage", "one".bytes)
        jetStream.publish("subject.manual", "one".bytes)

        then:
        conditions.eventually { assert listener.received == ["one"] }
        conditions.eventually { assert listener.manual == ["one"] }

        when: "the stage is still running"
        sleep 500

        then:
        jsm.getConsumerInfo("widgets", "stage").numAckPending == 1

        and: "a method with an acknowledgement argument is not acknowledged automatically"
        jsm.getConsumerInfo("widgets", "manual").numAckPending == 1

        when:
        listener.stages[0].complete(null)

        then:
        conditions.eventually { assert jsm.getConsumerInfo("widgets", "stage").numAckPending == 0 }

        when:
        jetStream.publish("subject.stage", "two".bytes)
        conditions.eventually { assert listener.received == ["one", "two"] }
        listener.stages[1].completeExceptionally(new AssertionError((Object) "broken"))

        then: "the handler gets the error and the message is redelivered"
        conditions.eventually { assert listener.failures*.message == ["broken"] }
        jsm.getConsumerInfo("widgets", "stage").numAckPending == 1
        conditions.eventually { assert listener.received == ["one", "two", "two"] }

        when:
        listener.stages[2].completeExceptionally(new InterruptedException())

        then: "a stage which failed with an InterruptedException does not stop the consumer"
        conditions.eventually { assert listener.received == ["one", "two", "two", "two"] }

        when:
        listener.stages[3].complete(null)
        ["a", "b", "c"].each { jetStream.publish("subject.audit", it.bytes) }

        then: "the ordered consumer of the same stream receives in order"
        conditions.eventually { assert listener.audited == ["a", "b", "c"] }
        conditions.eventually { assert jsm.getConsumerInfo("widgets", "stage").numAckPending == 0 }

        cleanup:
        context.close()
    }

    void "a message is acknowledged once its publisher completes, and stays unacknowledged when the publisher fails"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "publisher",
                (CONSUMERS + ".publisher.filter-subject"): "subject.publisher",
                (CONSUMERS + ".publisher.ack-wait"): "60s")
        PublisherListener listener = context.getBean(PublisherListener)
        JetStream jetStream = context.getBean(JetStream)

        when:
        jetStream.publish("subject.publisher", "one".bytes)
        conditions.eventually { assert listener.received == ["one"] }
        sleep 500

        then:
        consumerInfo("publisher").numAckPending == 1

        when:
        listener.results[0].complete(null)

        then:
        conditions.eventually { assert consumerInfo("publisher").numAckPending == 0 }

        when:
        jetStream.publish("subject.publisher", "two".bytes)
        conditions.eventually { assert listener.received == ["one", "two"] }
        listener.results[1].completeExceptionally(new IllegalStateException("broken"))

        then:
        conditions.eventually { assert listener.failures*.message == ["broken"] }
        consumerInfo("publisher").numAckPending == 1

        cleanup:
        context.close()
    }

    void "closing the consumers cancels a publisher which runs on an executor, and its message stays unacknowledged"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "endless",
                "nats.default.use-dispatcher-with-executor": true,
                (CONSUMERS + ".endless.filter-subject"): "subject.endless",
                (CONSUMERS + ".endless.ack-wait"): "60s")
        EndlessListener listener = context.getBean(EndlessListener)
        Connection connection = context.getBean(Connection)
        assert connection.options.useDispatcherWithExecutor()

        when:
        context.getBean(JetStream).publish("subject.endless", "one".bytes)

        then:
        conditions.eventually { assert listener.events == ["subscribed"] }

        when:
        context.getBean(JetStreamConsumerAdvice).close()

        then:
        conditions.eventually {
            assert listener.events == ["subscribed", "cancelled"]
            assert listener.failures.size() == 1
        }
        consumerInfo("endless").numAckPending == 1
        connection.status == Connection.Status.CONNECTED

        cleanup:
        context.close()
    }

    void "a graceful shutdown ends the wait for a publisher which runs on an executor after the grace period"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "endless",
                "nats.default.use-dispatcher-with-executor": true,
                "micronaut.lifecycle.graceful-shutdown.grace-period": "1s",
                (CONSUMERS + ".endless.filter-subject"): "subject.endless",
                (CONSUMERS + ".endless.ack-wait"): "60s")
        EndlessListener listener = context.getBean(EndlessListener)

        when:
        context.getBean(JetStream).publish("subject.endless", "one".bytes)

        then:
        conditions.eventually { assert listener.events == ["subscribed"] }

        when:
        context.getBean(GracefulShutdownManager).shutdownGracefully().toCompletableFuture().get(10, TimeUnit.SECONDS)

        then:
        conditions.eventually {
            assert listener.events == ["subscribed", "cancelled"]
            assert listener.failures.size() == 1
        }
        consumerInfo("endless").numAckPending == 1
        context.running

        cleanup:
        context.close()
    }

    void "a graceful shutdown processes and acknowledges the buffered messages"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "slow",
                "micronaut.lifecycle.graceful-shutdown.enabled": true,
                (CONSUMERS + ".slow.filter-subject"): "subject.slow",
                (CONSUMERS + ".slow.max-expires"): "1s")
        SlowListener listener = context.getBean(SlowListener)
        JetStream jetStream = context.getBean(JetStream)

        when: "an idle pull request expired before the messages arrive"
        sleep 1500
        (1..10).each { jetStream.publish("subject.slow", "$it".toString().bytes) }

        then: "all messages are delivered to the client, most of them still buffered"
        conditions.eventually { assert consumerInfo("slow").delivered.consumerSequence == 10 }
        listener.received.size() < 10

        when:
        long started = System.nanoTime()
        context.close()
        Duration shutdown = Duration.ofNanos(System.nanoTime() - started)

        then:
        listener.received == ["1", "2", "3", "4", "5", "6", "7", "8", "9", "10"]
        shutdown < Duration.ofSeconds(10)
        consumerInfo("slow").numAckPending == 0
        consumerInfo("slow").ackFloor.consumerSequence == 10
    }

    void "a graceful shutdown without a grace period stops consuming at once"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "controlled",
                "micronaut.lifecycle.graceful-shutdown.grace-period": "0s",
                (CONSUMERS + ".controlled.filter-subject"): "subject.controlled")
        ControlledListener listener = context.getBean(ControlledListener)
        JetStream jetStream = context.getBean(JetStream)
        jetStream.publish("subject.controlled", "one".bytes)
        conditions.eventually { assert listener.received == ["one"] }

        when:
        context.getBean(GracefulShutdownManager).shutdownGracefully().toCompletableFuture().get(5, TimeUnit.SECONDS)
        jetStream.publish("subject.controlled", "two".bytes)
        sleep 1000

        then:
        listener.received == ["one"]

        cleanup:
        context.close()
    }

    void "the registry pauses, resumes and resets the consumer of a listener method"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "controlled",
                (CONSUMERS + ".controlled.filter-subject"): "subject.controlled")
        ControlledListener listener = context.getBean(ControlledListener)
        JetStreamConsumerRegistry registry = context.getBean(JetStreamConsumerRegistry)
        JetStream jetStream = context.getBean(JetStream)

        when:
        jetStream.publish("subject.controlled", "one".bytes)

        then:
        conditions.eventually { assert listener.received == ["one"] }

        when:
        registry.pause("controlled", ZonedDateTime.now().plusMinutes(5))
        jetStream.publish("subject.controlled", "two".bytes)
        sleep 1000

        then:
        listener.received == ["one"]

        when:
        registry.resume("controlled")

        then:
        conditions.eventually { assert listener.received == ["one", "two"] }

        when:
        registry.reset("controlled", 1)

        then:
        conditions.eventually { assert listener.received == ["one", "two", "one", "two"] }

        cleanup:
        context.close()
    }

    void "a consumer name on two streams is only unique together with its stream"() {
        given:
        withServer { JetStreamManagement jsm ->
            jsm.addStream(StreamConfiguration.builder()
                    .name("gadgets")
                    .subjects("gadget.>")
                    .storageType(StorageType.Memory)
                    .build())
            jsm.addOrUpdateConsumer("gadgets", ConsumerConfiguration.builder()
                    .durable("twin")
                    .build())
        }
        ApplicationContext context = startContext(
                "consumer": "twin",
                (CONSUMERS + ".twin.filter-subject"): "subject.twin")
        JetStreamConsumerRegistry registry = context.getBean(JetStreamConsumerRegistry)
        ZonedDateTime until = ZonedDateTime.now().plusMinutes(5)

        when:
        registry.pause("twin", until)

        then:
        ConfigurationException e = thrown()
        e.message.contains("The consumer 'twin' on connection 'default' is declared for the streams [widgets, gadgets]")
        !consumerInfo("twin", "widgets").paused
        !consumerInfo("twin", "gadgets").paused

        when:
        registry.pause("default", "gadgets", "twin", until)

        then:
        consumerInfo("twin", "gadgets").paused
        !consumerInfo("twin", "widgets").paused

        cleanup:
        context.close()
    }

    @Unroll
    void "messages which a shutdown does not process stay unacknowledged, graceful shutdown enabled: #graceful"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "blocking",
                "micronaut.lifecycle.graceful-shutdown.enabled": graceful,
                "micronaut.lifecycle.graceful-shutdown.grace-period": "1s",
                (CONSUMERS + ".blocking.filter-subject"): "subject.blocking")
        BlockingListener listener = context.getBean(BlockingListener)
        JetStream jetStream = context.getBean(JetStream)

        when:
        ["one", "two", "three"].each { jetStream.publish("subject.blocking", it.bytes) }

        then:
        conditions.eventually {
            assert listener.received == ["one"]
            assert consumerInfo("blocking").numAckPending == 3
        }

        when: "the running method only returns during the shutdown, while the connection is still open"
        long started = System.nanoTime()
        context.close()
        Duration shutdown = Duration.ofNanos(System.nanoTime() - started)

        then:
        shutdown < Duration.ofSeconds(5)
        listener.received == ["one"]
        consumerInfo("blocking").numAckPending >= 2

        where:
        graceful << [true, false]
    }

    private static ConsumerInfo consumerInfo(String consumer, String stream = "widgets") {
        withServer { JetStreamManagement jsm -> jsm.getConsumerInfo(stream, consumer) }
    }

    private static <T> T withServer(Closure<T> action) {
        Connection connection = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")
        try {
            return action.call(connection.jetStreamManagement())
        } finally {
            connection.close()
        }
    }

    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
    @Requires(property = "consumer", value = "slow")
    @JetStreamListener
    static class SlowListener {

        final List<String> received = new CopyOnWriteArrayList<>()

        @JetStreamConsumer("slow")
        void receive(byte[] data) {
            sleep 200
            received << new String(data)
        }
    }

    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
    @Requires(property = "consumer", value = "blocking")
    @JetStreamListener
    static class BlockingListener {

        final List<String> received = new CopyOnWriteArrayList<>()
        final CountDownLatch release = new CountDownLatch(1)

        @JetStreamConsumer("blocking")
        void receive(byte[] data) {
            received << new String(data)
            release.await(30, TimeUnit.SECONDS)
        }
    }

    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
    @Requires(property = "consumer", value = "controlled")
    @JetStreamListener
    static class ControlledListener {

        final List<String> received = new CopyOnWriteArrayList<>()

        @JetStreamConsumer("controlled")
        void receive(byte[] data) {
            received << new String(data)
        }
    }

    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
    @Requires(property = "consumer", value = "twin")
    @JetStreamListener
    static class ExternalTwinListener {

        @JetStreamConsumer(value = "twin", stream = "gadgets")
        void receive(byte[] data) {
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
    @Requires(property = "consumer", value = "blocking")
    static class ReleaseOnShutdown implements ApplicationEventListener<ShutdownEvent>, Ordered {

        private final BlockingListener listener

        ReleaseOnShutdown(BlockingListener listener) {
            this.listener = listener
        }

        @Override
        void onApplicationEvent(ShutdownEvent event) {
            listener.release.countDown()
            sleep 1000
        }

        @Override
        int getOrder() {
            return Ordered.LOWEST_PRECEDENCE
        }
    }

    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
    @Requires(property = "consumer", value = "publisher")
    @JetStreamListener
    static class PublisherListener implements JetStreamListenerExceptionHandler {

        final List<String> received = new CopyOnWriteArrayList<>()
        final List<CompletableFuture<Void>> results = new CopyOnWriteArrayList<>()
        final List<Throwable> failures = new CopyOnWriteArrayList<>()

        @JetStreamConsumer("publisher")
        Mono<Void> receive(byte[] data) {
            CompletableFuture<Void> result = new CompletableFuture<>()
            results << result
            received << new String(data)
            return Mono.fromFuture(result)
        }

        @Override
        void handle(JetStreamListenerException exception) {
            failures << exception.cause
        }
    }

    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
    @Requires(property = "consumer", value = "endless")
    @JetStreamListener
    static class EndlessListener implements JetStreamListenerExceptionHandler {

        final List<String> events = new CopyOnWriteArrayList<>()
        final List<Throwable> failures = new CopyOnWriteArrayList<>()

        @JetStreamConsumer("endless")
        Flux<String> receive(byte[] data) {
            return Flux.<String> never()
                    .doOnSubscribe { events << "subscribed" }
                    .doOnCancel { events << "cancelled" }
        }

        @Override
        void handle(JetStreamListenerException exception) {
            failures << exception.cause
        }
    }

    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
    @Requires(property = "consumer", value = "stage")
    @JetStreamListener
    static class StageListener implements JetStreamListenerExceptionHandler {

        final List<String> received = new CopyOnWriteArrayList<>()
        final List<String> audited = new CopyOnWriteArrayList<>()
        final List<String> manual = new CopyOnWriteArrayList<>()
        final List<CompletableFuture<Void>> stages = new CopyOnWriteArrayList<>()
        final List<Throwable> failures = new CopyOnWriteArrayList<>()

        @JetStreamConsumer("stage")
        CompletionStage<Void> receive(byte[] data) {
            CompletableFuture<Void> stage = new CompletableFuture<>()
            stages << stage
            received << new String(data)
            return stage
        }

        @JetStreamConsumer("manual")
        void manual(byte[] data, NatsAcknowledgement acknowledgement) {
            manual << new String(data)
        }

        @JetStreamConsumer("audit")
        void audit(byte[] data) {
            audited << new String(data)
        }

        @Override
        void handle(JetStreamListenerException exception) {
            failures << exception.cause
        }
    }
}
