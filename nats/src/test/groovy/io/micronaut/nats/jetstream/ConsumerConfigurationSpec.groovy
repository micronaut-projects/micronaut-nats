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
import io.micronaut.context.BeanProvider
import io.micronaut.context.annotation.Context
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.context.env.PropertySource
import io.micronaut.core.annotation.Order
import io.micronaut.core.order.Ordered
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.nats.client.Connection
import io.nats.client.ConsumerContext
import io.nats.client.JetStream
import io.nats.client.JetStreamManagement
import io.nats.client.Message
import io.nats.client.Nats
import io.nats.client.OrderedConsumerContext
import io.nats.client.api.AckPolicy
import io.nats.client.api.ConsumerConfiguration
import io.nats.client.api.DeliverPolicy
import io.nats.client.api.PriorityPolicy
import io.nats.client.api.ReplayPolicy
import io.nats.client.api.StorageType
import io.nats.client.api.StreamConfiguration
import jakarta.inject.Inject
import jakarta.inject.Singleton
import spock.lang.AutoCleanup

import java.time.Duration
import java.time.Instant

class ConsumerConfigurationSpec extends AbstractJetstreamTest {

    @AutoCleanup
    Connection nats = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")

    void "declared consumers are created at startup and can be injected"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        Map<String, Object> configuration = [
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
        ]

        when:
        ApplicationContext applicationContext = startContext(configuration)

        then:
        jsm.getConsumerNames("widgets") == ["ORDER_PROCESSOR"]
        jsm.getConsumerNames("gadgets") == ["gadget-reader"]
        with(jsm.getConsumerInfo("widgets", "ORDER_PROCESSOR").consumerConfiguration) {
            maxDeliver == 5
            filterSubjects == ["subject.created", "subject.updated"]
            backoff == [Duration.ofSeconds(1), Duration.ofSeconds(5), Duration.ofSeconds(30)]
        }
        jsm.getConsumerInfo("gadgets", "gadget-reader").consumerConfiguration.ackWait == Duration.ofSeconds(20)

        when:
        applicationContext.close()
        applicationContext = startContext(configuration + ["consumers-in-code": "true"])
        Consumers consumers = applicationContext.getBean(Consumers)
        nats.jetStream().publish("gadget.audit", "audited".bytes)

        then:
        jsm.getConsumerInfo("widgets", "from-code").consumerConfiguration.maxDeliver == 7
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

    void "every setting of a consumer reaches the server"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        String consumers = "nats.default.jetstream.streams.orders.consumers."

        when:
        ApplicationContext applicationContext = startContext([
                "nats.default.jetstream.streams.orders.storage-type": "Memory",
                "nats.default.jetstream.streams.orders.subjects"    : ["orders.>"],
                (consumers + "full.name")                           : "FULL",
                (consumers + "full.create-or-update")               : "true",
                (consumers + "full.ordered")                        : "false",
                (consumers + "full.description")                    : "every setting",
                (consumers + "full.filter-subjects")                : ["orders.created", "orders.updated"],
                (consumers + "full.sample-frequency")               : "50%",
                (consumers + "full.metadata.owner")                 : "team-a",
                (consumers + "full.deliver-policy")                 : "by_start_sequence",
                (consumers + "full.start-sequence")                 : "2",
                (consumers + "full.ack-policy")                     : "explicit",
                (consumers + "full.replay-policy")                  : "original",
                (consumers + "full.priority-policy")                : "pinned_client",
                (consumers + "full.priority-groups")                : ["blue"],
                (consumers + "full.priority-timeout")               : "30s",
                (consumers + "full.backoff")                        : ["2s", "4s"],
                (consumers + "full.max-deliver")                    : "5",
                (consumers + "full.max-ack-pending")                : "7",
                (consumers + "full.max-pull-waiting")               : "9",
                (consumers + "full.max-batch")                      : "11",
                (consumers + "full.max-bytes")                      : "2048",
                (consumers + "full.max-expires")                    : "40s",
                (consumers + "full.inactive-threshold")             : "5m",
                (consumers + "full.headers-only")                   : "true",
                (consumers + "full.mem-storage")                    : "true",
                (consumers + "full.num-replicas")                   : "1",
                (consumers + "full.pause-until")                    : "2200-01-01T00:00:00Z",
                (consumers + "timed.ack-wait")                      : "45s",
                (consumers + "timed.filter-subject")                : "orders.timed",
                (consumers + "timed.deliver-policy")                : "by_start_time",
                (consumers + "timed.start-time")                    : "2020-01-01T00:00:00Z",
                (consumers + "replay.ordered")                      : "true",
                (consumers + "replay.filter-subjects")              : ["orders.replay"],
                (consumers + "replay.deliver-policy")               : "by_start_sequence",
                (consumers + "replay.start-sequence")               : "2",
                (consumers + "replay.replay-policy")                : "original",
                (consumers + "replay.headers-only")                 : "true",
                (consumers + "later.ordered")                       : "true",
                (consumers + "later.deliver-policy")                : "by_start_time",
                (consumers + "later.start-time")                    : "2200-01-01T00:00:00Z"
        ])

        then:
        with(jsm.getConsumerInfo("orders", "FULL").consumerConfiguration) {
            description == "every setting"
            filterSubjects == ["orders.created", "orders.updated"]
            sampleFrequency == "50%"
            metadata.owner == "team-a"
            deliverPolicy == DeliverPolicy.ByStartSequence
            startSequence == 2
            ackPolicy == AckPolicy.Explicit
            replayPolicy == ReplayPolicy.Original
            priorityPolicy == PriorityPolicy.PinnedClient
            priorityGroups == ["blue"]
            priorityTimeout == Duration.ofSeconds(30)
            backoff == [Duration.ofSeconds(2), Duration.ofSeconds(4)]
            maxDeliver == 5
            maxAckPending == 7
            maxPullWaiting == 9
            maxBatch == 11
            maxBytes == 2048
            maxExpires == Duration.ofSeconds(40)
            inactiveThreshold == Duration.ofMinutes(5)
            headersOnly
            memStorage
            numReplicas == 1
            pauseUntil.toInstant() == Instant.parse("2200-01-01T00:00:00Z")
        }
        with(jsm.getConsumerInfo("orders", "timed").consumerConfiguration) {
            ackWait == Duration.ofSeconds(45)
            filterSubject == "orders.timed"
            deliverPolicy == DeliverPolicy.ByStartTime
            startTime.toInstant() == Instant.parse("2020-01-01T00:00:00Z")
        }

        when:
        nats.jetStream().publish("orders.replay", "first".bytes)
        nats.jetStream().publish("orders.replay", "second".bytes)
        Lookups lookups = applicationContext.getBean(Lookups)
        OrderedConsumerContext replay = lookups.replay.get()
        Message message = replay.next(Duration.ofSeconds(5))

        then:
        message.metaData().streamSequence() == 2
        message.headers.getFirst("Nats-Msg-Size") == "6"
        with(jsm.getConsumerInfo("orders", replay.consumerName).consumerConfiguration) {
            filterSubjects == ["orders.replay"]
            replayPolicy == ReplayPolicy.Original
            headersOnly
        }
        lookups.later.get().next(Duration.ofSeconds(1)) == null

        cleanup:
        applicationContext?.close()
    }

    void "an invalid declaration fails the startup: #problem"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        createExternalStream(jsm)
        PropertySource file = PropertySource.of("file", [
                "nats.default.addresses"                                : "nats://localhost:${natsContainer.getMappedPort(4222)}".toString(),
                "nats.default.jetstream.streams.external.create-or-update": "false",
                "spec.name"                                             : "ConsumerConfigurationSpec",
                "invalid-bean"                                          : bean
        ] + declared.collectEntries { key, value -> [("nats.default.jetstream.streams." + key).toString(), value] })

        when:
        ApplicationContext.builder()
                .propertySources(file, PropertySource.of("variables", variables, PropertySource.PropertyConvention.ENVIRONMENT_VARIABLE))
                .start()

        then:
        Exception e = thrown()
        causes(e)*.message.any { it.contains(expected) }
        jsm.getConsumerNames("external") == []

        where:
        problem                     | declared                                                                                                                  | variables                                                                    | bean                 || expected
        "a limit is not a number"   | ["external.consumers.limited.max-deliver": "abc"]                                                                         | [:]                                                                          | "none"               || "Failed to inject value for parameter [maxDeliver]"
        "a limit is too low"        | ["external.consumers.valid.max-deliver": "-1", "external.consumers.limited.max-deliver": "-10"]                           | [:]                                                                          | "none"               || "The max-deliver of the consumer 'limited' must be -1 or greater, but is -10"
        "max-bytes is too low"      | ["external.consumers.limited.max-bytes": "-2"]                                                                            | [:]                                                                          | "none"               || "The max-bytes of the consumer 'limited' must be -1 or greater, but is -2"
        "max-deliver is zero"        | ["external.consumers.limited.max-deliver": "0"]                                                                          | [:]                                                                          | "none"               || "The max-deliver of the consumer 'limited' must not be 0"
        "a variable fits a durable" | ["external.consumers.order.max-deliver": "5", "external.consumers.order-metadata.ack-wait": "10s"]                        | [NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_ORDER_METADATA_ACK_WAIT: "20s"] | "none"               || "The environment variable NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_ORDER_METADATA_ACK_WAIT is ambiguous, it is a setting of the consumers 'order' and 'order-metadata'"
        "a variable fits an ordered" | ["external.consumers.order.ordered": "true", "external.consumers.order-metadata.ack-wait": "10s"]                         | [NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_ORDER_METADATA_ACK_WAIT: "20s"] | "none"               || "The environment variable NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_ORDER_METADATA_ACK_WAIT is ambiguous, it is a setting of the consumers 'order' and 'order-metadata'"
        "a consumer name is blank"  | ["external.consumers.limited.name": "   "]                                                                                | [:]                                                                          | "none"               || "The name of the consumer 'limited' must not be blank"
        "a switch is not a boolean" | ["external.consumers.limited.ordered": "typo"]                                                                            | [:]                                                                          | "none"               || "The value 'typo' of nats.default.jetstream.streams.external.consumers.limited.ordered is not a boolean"
        "ordered with acks"         | ["external.consumers.limited.ordered": "true", "external.consumers.limited.ack-policy": "explicit", "external.consumers.limited.ack-wait": "1s"] | [:]                                                | "none"               || "The ordered consumer 'limited' of stream 'external' on connection 'default' can not be combined with: ack-policy, ack-wait"
        "two consumers of one name" | ["external.consumers.first.name": "same", "external.consumers.second.name": "same"]                                       | [:]                                                                          | "none"               || "The consumer 'same' of stream 'external' on connection 'default' is declared more than once"
        "two streams of one name"   | ["other.name": "external", "external.consumers.limited.max-deliver": "1"]                                                 | [:]                                                                          | "none"               || "The stream 'external' on connection 'default' is declared more than once"
        "a stream name is blank"    | ["external.name": " ", "external.consumers.limited.max-deliver": "1"]                                                     | [:]                                                                          | "none"               || "The name of the stream 'external' must not be blank"
        "only variables, two words" | [:]                                                                                                                       | [NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_ORDER_PROCESSOR_ACK_WAIT: "20s"] | "none"       || "The consumer 'order' of stream 'external' on connection 'default' has no consumer setting, and these properties belong to no other declared consumer: [processor-ack-wait]"
        "a bean has another name"   | [:]                                                                                                                       | [:]                                                                          | "other-name"         || "has the name 'other', which must be 'coded' or unset"
        "a bean is a push consumer" | [:]                                                                                                                       | [:]                                                                          | "push"               || "The consumer 'coded' of stream 'external' on connection 'default' has settings of a push consumer"
        "a bean has no stream"      | [:]                                                                                                                       | [:]                                                                          | "no-stream"          || "requires 'stream'"
        "a bean declares again"     | ["external.consumers.coded.max-deliver": "1"]                                                                             | [:]                                                                          | "plain"              || "The consumer 'coded' of stream 'external' on connection 'default' is declared more than once"
        "a bean has no connection"  | [:]                                                                                                                       | [:]                                                                          | "unknown-connection" || "A consumer refers to the NATS connection 'missing', which is not configured with JetStream, see nats.missing.jetstream"
    }

    void "an injection which can not be satisfied fails: #problem"() {
        given:
        createExternalStream(nats.jetStreamManagement())
        ApplicationContext applicationContext = startContext([
                "nats.default.jetstream.streams.external.create-or-update"                 : "false",
                "nats.default.jetstream.streams.external.consumers.audit.ordered"          : "true",
                "nats.default.jetstream.streams.external.consumers.reader.create-or-update": "false",
                "nats.default.jetstream.streams.external.consumers.twin.create-or-update"  : "false",
                "nats.default.jetstream.streams.second.storage-type"                       : "Memory",
                "nats.default.jetstream.streams.second.subjects"                           : ["second.>"],
                "nats.default.jetstream.streams.second.consumers.twin.max-deliver"         : "1",
                "nats.default.jetstream.streams.absent.create-or-update"                   : "false",
                "nats.default.jetstream.streams.absent.consumers.orphan.ordered"           : "true"
        ])

        when:
        lookup(applicationContext.getBean(Lookups))

        then:
        Exception e = thrown()
        causes(e)*.message.any { it.contains(expected) }

        cleanup:
        applicationContext?.close()

        where:
        problem                       | lookup                                            || expected
        "undeclared"                  | { Lookups it -> it.undeclared.get() }             || "The consumer 'unknown' is not declared for a stream on connection 'default'. Declare it under nats.default.jetstream.streams.<stream>.consumers or set the stream of @JetStreamConsumer to use an existing one"
        "undeclared ordered"          | { Lookups it -> it.undeclaredOrdered.get() }      || "The ordered consumer 'unknown' is not declared for a stream on connection 'default'"
        "declared for two streams"    | { Lookups it -> it.twin.get() }                   || "The consumer 'twin' on connection 'default' is declared for the streams "
        "ordered injected as durable" | { Lookups it -> it.orderedAsDurable.get() }       || "The consumer 'audit' of stream 'external' on connection 'default' is ordered, inject an OrderedConsumerContext"
        "durable injected as ordered" | { Lookups it -> it.durableAsOrdered.get() }       || "The consumer 'reader' of stream 'external' on connection 'default' is not ordered, inject a ConsumerContext"
        "missing on the server"       | { Lookups it -> it.reader.get() }                 || "Could not get the consumer 'reader' of stream 'external' on connection 'default': "
        "ordered on a missing stream" | { Lookups it -> it.orderedOnMissingStream.get() } || "Could not get the consumer 'orphan' of stream 'absent' on connection 'default': "
    }

    void "only annotated injection points get an undeclared consumer which exists on the server"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        createExternalStream(jsm)
        jsm.addOrUpdateConsumer("external", ConsumerConfiguration.builder().durable("existing").build())

        when:
        ApplicationContext applicationContext = startContext(["nats.default.jetstream.streams.external.create-or-update": "false"])

        then:
        applicationContext.getBean(Lookups).existing.get().consumerName == "existing"
        !applicationContext.findBean(ConsumerContext).present
        !applicationContext.findBean(OrderedConsumerContext).present
        applicationContext.getBeansOfType(ConsumerContext).empty

        cleanup:
        applicationContext?.close()
    }

    void "environment variables override declared consumers without declaring another one"() {
        given:
        PropertySource file = PropertySource.of("file", [
                "nats.default.addresses"                                                 : "nats://localhost:${natsContainer.getMappedPort(4222)}".toString(),
                "nats.default.jetstream.streams.external.storage-type"                   : "Memory",
                "nats.default.jetstream.streams.external.subjects"                       : ["external.>"],
                "nats.default.jetstream.streams.external.consumers.order-processor.ack-wait": "10s",
                "nats.default.jetstream.streams.external.consumers.order-archiver.ack-wait" : "10s"
        ])
        PropertySource variables = PropertySource.of(
                "variables",
                [NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_ORDER_PROCESSOR_ACK_WAIT: "20s",
                 NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_ORDER_ARCHIVER_ACK_WAIT : "25s"],
                PropertySource.PropertyConvention.ENVIRONMENT_VARIABLE)

        when:
        ApplicationContext applicationContext = ApplicationContext.builder().propertySources(file, variables).start()
        JetStreamManagement jsm = nats.jetStreamManagement()

        then:
        jsm.getConsumerNames("external").toSorted() == ["order-archiver", "order-processor"]
        jsm.getConsumerInfo("external", "order-processor").consumerConfiguration.ackWait == Duration.ofSeconds(20)
        jsm.getConsumerInfo("external", "order-archiver").consumerConfiguration.ackWait == Duration.ofSeconds(25)

        cleanup:
        applicationContext?.close()
    }

    void "an indexed environment variable does not leave a list from a file active, JetStream created first: #jetStreamFirst"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        createExternalStream(jsm)
        PropertySource file = PropertySource.of("file", [
                "nats.default.addresses"                                                : "nats://localhost:${natsContainer.getMappedPort(4222)}".toString(),
                "nats.default.jetstream.streams.external.create-or-update"              : "false",
                "nats.default.jetstream.streams.external.consumers.reader.filter-subjects": ["external.old"],
                "spec.name"                                                             : "ConsumerConfigurationSpec",
                "jetstream-first"                                                       : jetStreamFirst
        ])
        PropertySource variables = PropertySource.of(
                "variables",
                [NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_READER_FILTER_SUBJECTS_0: "external.new"],
                PropertySource.PropertyConvention.ENVIRONMENT_VARIABLE)

        when:
        ApplicationContext.builder().propertySources(file, variables).start()

        then:
        Exception e = thrown()
        causes(e)*.message.any {
            it.contains("The list setting 'filter-subjects' of the consumer 'reader'")
                    && it.contains("NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_READER_FILTER_SUBJECTS to a comma separated value")
        }
        jsm.getConsumerNames("external") == []

        where:
        jetStreamFirst << ["false", "true"]
    }

    void "a metadata variable applies to its consumer only"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        createExternalStream(jsm)
        PropertySource file = PropertySource.of("file", [
                "nats.default.addresses"                                  : "nats://localhost:${natsContainer.getMappedPort(4222)}".toString(),
                "nats.default.jetstream.streams.external.create-or-update": "false",
        ] + declared.collectEntries { key, value -> [("nats.default.jetstream.streams.external.consumers." + key).toString(), value] })
        PropertySource variables = PropertySource.of(
                "variables",
                [NATS_DEFAULT_JETSTREAM_STREAMS_EXTERNAL_CONSUMERS_ORDER_METADATA_TEAM: "a"],
                PropertySource.PropertyConvention.ENVIRONMENT_VARIABLE)

        when:
        ApplicationContext applicationContext = ApplicationContext.builder().propertySources(file, variables).start()

        then:
        jsm.getConsumerNames("external").toSorted() == names
        jsm.getConsumerInfo("external", "order").consumerConfiguration.metadata.team == "a"

        cleanup:
        applicationContext?.close()

        where:
        declared                                                                                               || names
        ["order.max-deliver": "5"]                                                                             || ["order"]
        ["order.max-deliver": "5", "order.metadata.ack-wait": "none", "order-metadata.ack-wait": "10s"]        || ["order", "order-metadata"]
    }

    void "a limit that is too low on one connection leaves the consumers of all uncreated, JetStream created first: #jetStreamFirst"() {
        given:
        JetStreamManagement jsm = nats.jetStreamManagement()
        createExternalStream(jsm)
        Map<String, Object> configuration = ["spec.name": "ConsumerConfigurationSpec", "jetstream-first": jetStreamFirst]
        [default: "5", second: "-10"].each { connection, maxDeliver ->
            configuration["nats.${connection}.addresses".toString()] = "nats://localhost:${natsContainer.getMappedPort(4222)}".toString()
            configuration["nats.${connection}.jetstream.streams.external.create-or-update".toString()] = "false"
            configuration["nats.${connection}.jetstream.streams.external.consumers.${connection}.max-deliver".toString()] = maxDeliver
        }

        when:
        ApplicationContext.run(configuration)

        then:
        thrown(Exception)
        jsm.getConsumerNames("external") == []

        where:
        jetStreamFirst << ["false", "true"]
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
    @Requires(property = "jetstream-first", value = "true")
    @Context
    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class JetStreamFirst {

        JetStreamFirst(JetStream jetStream) {
        }
    }

    @Requires(property = "spec.name", value = "ConsumerConfigurationSpec")
    @Requires(property = "consumers-in-code", value = "true")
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
    @Factory
    static class InvalidConsumers {

        @Singleton
        @Requires(property = "invalid-bean", value = "other-name")
        @JetStreamConsumer(value = "coded", stream = "external")
        ConsumerConfiguration otherName() {
            ConsumerConfiguration.builder().durable("other").build()
        }

        @Singleton
        @Requires(property = "invalid-bean", value = "push")
        @JetStreamConsumer(value = "coded", stream = "external")
        ConsumerConfiguration push() {
            ConsumerConfiguration.builder().deliverSubject("external.push").build()
        }

        @Singleton
        @Requires(property = "invalid-bean", value = "no-stream")
        @JetStreamConsumer("coded")
        ConsumerConfiguration noStream() {
            ConsumerConfiguration.builder().build()
        }

        @Singleton
        @Requires(property = "invalid-bean", value = "plain")
        @JetStreamConsumer(value = "coded", stream = "external")
        ConsumerConfiguration plain() {
            ConsumerConfiguration.builder().build()
        }

        @Singleton
        @Requires(property = "invalid-bean", value = "unknown-connection")
        @JetStreamConsumer(value = "coded", stream = "external", connection = "missing")
        ConsumerConfiguration unknownConnection() {
            ConsumerConfiguration.builder().build()
        }
    }

    @Requires(property = "spec.name", value = "ConsumerConfigurationSpec")
    @Singleton
    static class Lookups {

        @Inject
        @JetStreamConsumer("unknown")
        BeanProvider<ConsumerContext> undeclared

        @Inject
        @JetStreamConsumer("unknown")
        BeanProvider<OrderedConsumerContext> undeclaredOrdered

        @Inject
        @JetStreamConsumer("twin")
        BeanProvider<ConsumerContext> twin

        @Inject
        @JetStreamConsumer("audit")
        BeanProvider<ConsumerContext> orderedAsDurable

        @Inject
        @JetStreamConsumer("reader")
        BeanProvider<OrderedConsumerContext> durableAsOrdered

        @Inject
        @JetStreamConsumer("reader")
        BeanProvider<ConsumerContext> reader

        @Inject
        @JetStreamConsumer("orphan")
        BeanProvider<OrderedConsumerContext> orderedOnMissingStream

        @Inject
        @JetStreamConsumer(value = "existing", stream = "external")
        BeanProvider<ConsumerContext> existing

        @Inject
        @JetStreamConsumer("replay")
        BeanProvider<OrderedConsumerContext> replay

        @Inject
        @JetStreamConsumer("later")
        BeanProvider<OrderedConsumerContext> later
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
