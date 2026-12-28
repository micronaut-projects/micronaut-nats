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
package io.micronaut.nats.jetstream.consumer

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.messaging.exceptions.MessageListenerException
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.jetstream.AbstractJetstreamTest
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import io.micronaut.nats.jetstream.annotation.PushConsumer
import io.micronaut.nats.jetstream.bind.NatsAcknowledgement
import io.nats.client.Connection
import io.nats.client.JetStreamManagement
import io.nats.client.Nats
import io.nats.client.api.ConsumerConfiguration
import io.nats.client.api.StorageType
import io.nats.client.api.StreamConfiguration
import spock.lang.Unroll

import java.util.concurrent.CopyOnWriteArrayList

class InvalidConsumerSpec extends AbstractJetstreamTest {

    static final String CONSUMER = "nats.default.jetstream.streams.widgets.consumers.listener"

    @Unroll
    void "invalid consumer #consumer"() {
        when:
        startContext(["consumer": consumer])

        then:
        thrown MessageListenerException

        where:
        consumer << ["invalidSubject", "emptySubject", "emptyStream"]
    }

    @Unroll
    void "invalid listener method: #consumer"() {
        when:
        startContext(["consumer": consumer] + settings.collectEntries { key, value -> [(CONSUMER + "." + key): value] })

        then:
        RuntimeException e = thrown()
        e.message.contains(message)

        where:
        consumer           | settings                                                  || message
        "duplicate"        | ["ack-wait": "30s"]                                       || "is already consumed by another listener method"
        "orderedWithAck"   | ["ordered": true]                                         || "is ordered, its messages are not acknowledged"
        "ackPolicyAll"     | ["ack-policy": "all"]                                     || "has the ack policy 'all'"
        "priorityGroups"   | ["priority-groups": ["jobs"], "priority-policy": "overflow"] || "has priority groups"
        "batchAboveMaximum" | ["max-batch": 10]                                        || "has a max-batch of 10, which is less than the batchSize of 20"
        "negativeBatchSize" | ["ack-wait": "30s"]                                      || "can not be consumed with a negative batchSize of -1"
        "shortMaxExpires"  | ["max-expires": "500ms"]                                  || "has a max-expires below 1s"
    }

    void "a push consumer can not be consumed by a listener method"() {
        given:
        withServer { JetStreamManagement jsm ->
            jsm.addStream(StreamConfiguration.builder()
                    .name("widgets")
                    .subjects("subject.>")
                    .storageType(StorageType.Memory)
                    .build())
            jsm.addOrUpdateConsumer("widgets", ConsumerConfiguration.builder()
                    .durable("pushed")
                    .deliverSubject("deliver.pushed")
                    .build())
        }

        when:
        startContext(["consumer": "push"])

        then:
        RuntimeException e = thrown()
        e.message.contains("the consumer 'pushed' of stream 'widgets' on connection 'default' is a push consumer")
    }

    void "a consumer which does not exist fails the startup and stops the consumers started before it"() {
        given:
        MissingConsumer.received.clear()

        when:
        startContext(["consumer": "missing", (CONSUMER + ".ack-wait"): "30s"])

        then:
        RuntimeException e = thrown()
        e.message.contains("The consumer 'missing' is not declared")

        when:
        withServer { JetStreamManagement jsm ->
            jsm.jetStream().publish("subject.one", "one".bytes)
        }
        sleep 1000

        then:
        MissingConsumer.received.empty
    }

    void "no @JetstreamListener annotation"() {
        when:
        ApplicationContext context = startContext(["consumer": "noListener"])

        then:
        context.getBeansOfType(Object.class, Qualifiers.byStereotype(JetStreamListener.class)).isEmpty()

        cleanup:
        context.close()
    }

    private static void withServer(Closure<?> action) {
        Connection connection = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")
        try {
            action.call(connection.jetStreamManagement())
            connection.flush(java.time.Duration.ofSeconds(5))
        } finally {
            connection.close()
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "duplicate")
    @JetStreamListener
    static class DuplicateConsumer {

        @JetStreamConsumer("listener")
        void first(byte[] data) {
        }

        @JetStreamConsumer("listener")
        void second(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "orderedWithAck")
    @JetStreamListener
    static class OrderedWithAckConsumer {

        @JetStreamConsumer("listener")
        void listen(byte[] data, NatsAcknowledgement acknowledgement) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "ackPolicyAll")
    @JetStreamListener
    static class AckPolicyAllConsumer {

        @JetStreamConsumer("listener")
        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "priorityGroups")
    @JetStreamListener
    static class PriorityGroupsConsumer {

        @JetStreamConsumer("listener")
        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "batchAboveMaximum")
    @JetStreamListener
    static class BatchAboveMaximumConsumer {

        @JetStreamConsumer(value = "listener", batchSize = 20)
        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "negativeBatchSize")
    @JetStreamListener
    static class NegativeBatchSizeConsumer {

        @JetStreamConsumer(value = "listener", batchSize = -1)
        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "shortMaxExpires")
    @JetStreamListener
    static class ShortMaxExpiresConsumer {

        @JetStreamConsumer("listener")
        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "push")
    @JetStreamListener
    static class PushedConsumer {

        @JetStreamConsumer(value = "pushed", stream = "widgets")
        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "missing")
    @JetStreamListener
    static class MissingConsumer {

        static final List<String> received = new CopyOnWriteArrayList<>()

        @JetStreamConsumer("listener")
        void valid(byte[] data) {
            received << new String(data)
        }

        @JetStreamConsumer("missing")
        void missing(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "invalidSubject")
    @JetStreamListener
    static class InvalidSubjectConsumer {

        @PushConsumer("widgets")

        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "emptySubject")
    @JetStreamListener
    static class EmptySubjectConsumer {

        @PushConsumer("widgets")
        @Subject("")
        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "emptyStream")
    @JetStreamListener
    static class EmptyStreamConsumer {

        @PushConsumer("")
        @Subject("subject.>")
        void listen(byte[] data) {
        }
    }

    @Requires(property = "spec.name", value = "InvalidConsumerSpec")
    @Requires(property = "consumer", value = "noListener")
    static class NoListenerConsumer {

        @PushConsumer("widgets")
        @Subject("subject.>")
        void listen(byte[] data) {
        }
    }
}
