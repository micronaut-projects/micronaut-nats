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
import io.micronaut.nats.jetstream.AbstractJetstreamTest
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import io.micronaut.nats.jetstream.bind.NatsAcknowledgement
import io.micronaut.nats.jetstream.exception.JetStreamListenerException
import io.micronaut.nats.jetstream.exception.JetStreamListenerExceptionHandler
import io.nats.client.JetStream
import io.nats.client.JetStreamManagement
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList

class JetStreamConsumerSpec extends AbstractJetstreamTest {

    static final String CONSUMERS = "nats.default.jetstream.streams.widgets.consumers"

    PollingConditions conditions = new PollingConditions(timeout: 30)

    void "a message is acknowledged once its stage completes, and stays unacknowledged when the stage fails"() {
        given:
        ApplicationContext context = startContext(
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

    @Requires(property = "spec.name", value = "JetStreamConsumerSpec")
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
