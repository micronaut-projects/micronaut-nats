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
package io.micronaut.nats.jetstream

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.nats.client.Connection
import io.nats.client.ConsumerContext
import io.nats.client.JetStream
import io.nats.client.JetStreamManagement
import io.nats.client.Nats
import io.nats.client.OrderedConsumerContext
import io.nats.client.api.AckPolicy
import io.nats.client.api.ConsumerConfiguration
import io.nats.client.api.StorageType
import io.nats.client.api.StreamConfiguration
import jakarta.inject.Inject
import jakarta.inject.Singleton
import spock.lang.AutoCleanup

import java.time.Duration

class ConsumerConfigurationSpec extends AbstractJetstreamTest {

    @AutoCleanup
    Connection nats = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")

    void "declared consumers are created at startup and can be injected"() {
        when:
        ApplicationContext applicationContext = startContext([
                "nats.default.jetstream.streams.widgets.consumers.order-processor.name"           : "ORDER_PROCESSOR",
                "nats.default.jetstream.streams.widgets.consumers.order-processor.ack-policy"     : "explicit",
                "nats.default.jetstream.streams.widgets.consumers.order-processor.max-deliver"    : "5",
                "nats.default.jetstream.streams.widgets.consumers.order-processor.filter-subjects": ["subject.created", "subject.updated"],
                "nats.default.jetstream.streams.widgets.consumers.order-processor.backoff"        : ["1s", "5s", "30s"],
                "nats.default.jetstream.streams.gadgets.storage-type"                             : "Memory",
                "nats.default.jetstream.streams.gadgets.subjects"                                 : ["gadget.>"],
                "nats.default.jetstream.streams.gadgets.consumers.gadget-reader.ack-wait"         : "20s",
                "nats.default.jetstream.streams.gadgets.consumers.audit.ordered"                  : "true",
                "nats.default.jetstream.streams.gadgets.consumers.audit.filter-subject"           : "gadget.audit"
        ])
        JetStreamManagement jsm = nats.jetStreamManagement()

        then:
        jsm.getConsumerNames("widgets").toSorted() == ["ORDER_PROCESSOR", "from-code"]
        jsm.getConsumerNames("gadgets") == ["gadget-reader"]
        with(jsm.getConsumerInfo("widgets", "ORDER_PROCESSOR").consumerConfiguration) {
            maxDeliver == 5
            filterSubjects == ["subject.created", "subject.updated"]
            backoff == [Duration.ofSeconds(1), Duration.ofSeconds(5), Duration.ofSeconds(30)]
        }
        jsm.getConsumerInfo("widgets", "from-code").consumerConfiguration.maxDeliver == 7
        jsm.getConsumerInfo("gadgets", "gadget-reader").consumerConfiguration.ackWait == Duration.ofSeconds(20)

        when:
        Consumers consumers = applicationContext.getBean(Consumers)
        nats.jetStream().publish("gadget.audit", "audited".bytes)

        then:
        consumers.orderProcessor.consumerName == "ORDER_PROCESSOR"
        consumers.fromCode.consumerName == "from-code"
        consumers.userDefined.consumerName == "gadget-reader"
        new String(consumers.audit.next(Duration.ofSeconds(5)).data) == "audited"

        cleanup:
        applicationContext?.close()
    }

    void "consumers with create-or-update false leave the server untouched"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        createExternalStream(jsm)
        jsm.addOrUpdateConsumer("external", ConsumerConfiguration.builder().durable("bound").maxDeliver(3).build())

        when:
        ApplicationContext applicationContext = startContext([
                "nats.default.jetstream.streams.external.create-or-update"                  : "false",
                "nats.default.jetstream.streams.external.consumers.bound.create-or-update"  : "false",
                "nats.default.jetstream.streams.external.consumers.bound.max-deliver"       : "9",
                "nats.default.jetstream.streams.external.consumers.missing.create-or-update": "false"
        ])

        then:
        jsm.getConsumerNames("external") == ["bound"]
        jsm.getConsumerInfo("external", "bound").consumerConfiguration.maxDeliver == 3

        cleanup:
        applicationContext?.close()
    }

    void "a change the server rejects fails the startup"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        createExternalStream(jsm)
        jsm.addOrUpdateConsumer("external", ConsumerConfiguration.builder().durable("fixed").ackPolicy(AckPolicy.None).build())

        when:
        startContext([
                "nats.default.jetstream.streams.external.create-or-update"          : "false",
                "nats.default.jetstream.streams.external.consumers.fixed.ack-policy": "explicit"
        ])

        then:
        Exception e = thrown()
        List<String> messages = causes(e)*.message
        messages.any {
            it.startsWith("Could not create or update the consumer 'fixed' of stream 'external' on connection 'default': ")
                    && it.contains("ack policy can not be updated")
        }
    }

    private static void createExternalStream(JetStreamManagement jsm) {
        jsm.addStream(StreamConfiguration.builder()
                .name("external")
                .subjects("external.>")
                .storageType(StorageType.Memory)
                .build())
    }

    private static List<Throwable> causes(Throwable failure) {
        List<Throwable> causes = []
        for (Throwable cause = failure; cause != null; cause = cause.cause) {
            causes << cause
        }
        causes
    }

    @Requires(property = "spec.name", value = "ConsumerConfigurationSpec")
    @Factory
    static class CodeConsumers {

        @Singleton
        @JetStreamConsumer(value = "from-code", stream = "widgets")
        ConsumerConfiguration fromCode() {
            ConsumerConfiguration.builder().maxDeliver(7).build()
        }

        @Singleton
        ConsumerContext userDefined(JetStream jetStream) {
            jetStream.getConsumerContext("gadgets", "gadget-reader")
        }
    }

    @Requires(property = "spec.name", value = "ConsumerConfigurationSpec")
    @Singleton
    static class Consumers {

        @Inject
        ConsumerContext userDefined

        @Inject
        @JetStreamConsumer("ORDER_PROCESSOR")
        ConsumerContext orderProcessor

        @Inject
        @JetStreamConsumer("from-code")
        ConsumerContext fromCode

        @Inject
        @JetStreamConsumer("audit")
        OrderedConsumerContext audit
    }
}
