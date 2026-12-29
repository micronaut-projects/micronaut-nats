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
package io.micronaut.nats.jetstream

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.type.Argument
import io.micronaut.messaging.annotation.MessageBody
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.jetstream.annotation.JetStreamClient
import io.micronaut.nats.exception.NatsClientException
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import io.micronaut.nats.jetstream.annotation.MessageTtl
import io.micronaut.nats.jetstream.annotation.PushConsumer
import io.micronaut.nats.serdes.NatsMessageSerDes
import io.nats.client.JetStreamApiException
import io.nats.client.JetStreamManagement
import io.nats.client.Message
import io.nats.client.PublishOptions
import io.nats.client.api.AckPolicy
import io.nats.client.api.PublishAck
import io.nats.client.api.StreamInfo
import jakarta.inject.Singleton
import spock.lang.Unroll
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException

class JetStreamPublisherSpec extends AbstractJetstreamTest {

    void "simple publishing"() {
        given:
        ApplicationContext context = startContext()
        MyProducer producer = context.getBean(MyProducer)
        MyConsumer consumer = context.getBean(MyConsumer)
        PollingConditions conditions = new PollingConditions(timeout: 3)
        JetStreamManagement jsm = context.getBean(JetStreamManagement)

        when:
        producer.one("abc".bytes, null)
        producer.one("def".bytes, null)

        then:
        conditions.eventually {
            StreamInfo streamInfo = jsm.getStreamInfo("widgets")
            streamInfo.streamState.msgCount == 2
            consumer.messages.size() == 2
        }

        cleanup:
        consumer.messages.clear()
        jsm.deleteStream("widgets")
        context.close()
    }

    void "simple publishing with options"() {
        given:
        ApplicationContext context = startContext()
        MyProducer producer = context.getBean(MyProducer)
        MyConsumer consumer = context.getBean(MyConsumer)
        PollingConditions conditions = new PollingConditions(timeout: 3)
        JetStreamManagement jsm = context.getBean(JetStreamManagement)

        when:
        PublishAck pa = producer.two("ghi".bytes, PublishOptions.builder()
                .stream("widgets")
                .messageId("id00001")
                .expectedStream("widgets")
                .build())
        producer.two("jkl".bytes, PublishOptions.builder()
                .stream("widgets")
                .messageId("id00002")
                .expectedStream("widgets")
                .expectedLastMsgId("id00001")
                .expectedLastSequence(pa.getSeqno())
                .build())

        then:
        conditions.eventually {
            StreamInfo streamInfo = jsm.getStreamInfo("widgets")
            streamInfo.streamState.msgCount == 2
            consumer.messages.size() == 2
        }

        cleanup:
        consumer.messages.clear()
        jsm.deleteStream("widgets")
        context.close()
    }

    void "messages with a ttl expire"() {
        given:
        ApplicationContext context = startContext(ttlStreamConfig)
        TtlProducer producer = context.getBean(TtlProducer)
        JetStreamManagement jsm = context.getBean(JetStreamManagement)
        PollingConditions conditions = new PollingConditions(timeout: 10)

        when:
        PublishAck expiring = producer.shortLived("abc".bytes)
        PublishAck staying = producer.argument(null, "def".bytes)

        then:
        conditions.eventually {
            !stored(jsm, expiring.seqno)
        }
        stored(jsm, staying.seqno)
        jsm.getStreamInfo("ttlstream").configuration.subjectDeleteMarkerTtl == Duration.ofSeconds(1)

        cleanup:
        context.close()
    }

    @Unroll
    void "ttl header for #name is #expected"() {
        given:
        ApplicationContext context = startContext(ttlStreamConfig)
        TtlProducer producer = context.getBean(TtlProducer)
        JetStreamManagement jsm = context.getBean(JetStreamManagement)

        when:
        PublishAck ack = producer."$name"(*args)

        then:
        jsm.getMessage("ttlstream", ack.seqno).headers?.getFirst("Nats-TTL") == expected

        cleanup:
        context.close()

        where:
        name          | args                                                                                  | expected
        "typeLevel"   | ["abc".bytes]                                                                         | "60s"
        "methodLevel" | ["abc".bytes]                                                                         | "120s"
        "argument"    | [Duration.ofSeconds(30), "abc".bytes]                                                 | "30s"
        "natsTtl"     | [io.nats.client.MessageTtl.seconds(45), "abc".bytes]                                  | "45s"
        "argument"    | [null, "abc".bytes]                                                                   | null
        "convertible" | ["never", "abc".bytes]                                                                | "never"
        "ttlBody"     | [io.nats.client.MessageTtl.seconds(45), Duration.ofSeconds(30)]                       | "30s"
        "onlyTtlBody" | [io.nats.client.MessageTtl.seconds(45)]                                               | "60s"
        "twoTtls"     | [io.nats.client.MessageTtl.seconds(45), Duration.ofSeconds(30), "abc".bytes]          | "30s"
        "withOptions" | ["abc".bytes, PublishOptions.builder().build()]                                       | "60s"
        "withOptions" | ["abc".bytes, PublishOptions.builder().messageTtlSeconds(90).build()]                 | "90s"
    }

    @Unroll
    void "invalid ttl #name #value fails"() {
        given:
        ApplicationContext context = startContext(ttlStreamConfig)
        TtlProducer producer = context.getBean(TtlProducer)

        when:
        producer."$name"(value, "abc".bytes)

        then:
        thrown(NatsClientException)

        when:
        producer.async(value instanceof Duration ? value.toString() : value, "abc".bytes).get()

        then:
        ExecutionException e = thrown()
        e.cause instanceof NatsClientException

        cleanup:
        context.close()

        where:
        name          | value
        "argument"    | Duration.ofMillis(500)
        "argument"    | Duration.ofMillis(1500)
        "argument"    | Duration.ofSeconds(Integer.MAX_VALUE + 1L)
        "convertible" | "abc"
    }

    void "invalid static ttl fails the future"() {
        given:
        ApplicationContext context = startContext(ttlStreamConfig)
        InvalidTtlProducer producer = context.getBean(InvalidTtlProducer)

        when:
        producer.async("abc".bytes).get()

        then:
        ExecutionException e = thrown()
        e.cause instanceof NatsClientException

        when:
        producer.sync("abc".bytes)

        then:
        thrown(NatsClientException)

        cleanup:
        context.close()
    }

    private static boolean stored(JetStreamManagement jsm, long seqno) {
        try {
            jsm.getMessage("ttlstream", seqno)
            true
        } catch (JetStreamApiException e) {
            if (e.apiErrorCode == 10037) {
                return false
            }
            throw e
        }
    }

    private static Map getTtlStreamConfig() {
        ["nats.default.jetstream.streams.ttlstream.storage-type"                  : "Memory",
         "nats.default.jetstream.streams.ttlstream.subjects"                      : ["ttl.>"],
         "nats.default.jetstream.streams.ttlstream.allow-message-ttl"             : true,
         "nats.default.jetstream.streams.ttlstream.subject-delete-marker-ttl"     : "1s"]
    }

    @Requires(property = "spec.name", value = "JetStreamPublisherSpec")
    @JetStreamClient
    @MessageTtl('${ttl.default:1m}')
    static interface TtlProducer {

        @Subject("ttl.type")
        PublishAck typeLevel(@MessageBody byte[] data)

        @Subject("ttl.method")
        @MessageTtl("2m")
        PublishAck methodLevel(@MessageBody byte[] data)

        @Subject("ttl.short")
        @MessageTtl("1s")
        PublishAck shortLived(@MessageBody byte[] data)

        @Subject("ttl.argument")
        PublishAck argument(@MessageTtl Duration ttl, byte[] data)

        @Subject("ttl.nats")
        PublishAck natsTtl(io.nats.client.MessageTtl ttl, byte[] data)

        @Subject("ttl.body")
        PublishAck ttlBody(@MessageBody io.nats.client.MessageTtl payload, @MessageTtl Duration ttl)

        @Subject("ttl.body.only")
        PublishAck onlyTtlBody(@MessageBody io.nats.client.MessageTtl payload)

        @Subject("ttl.two")
        PublishAck twoTtls(io.nats.client.MessageTtl ignored, @MessageTtl Duration ttl, @MessageBody byte[] data)

        @Subject("ttl.convertible")
        PublishAck convertible(@MessageTtl String ttl, byte[] data)

        @Subject("ttl.options")
        PublishAck withOptions(byte[] data, PublishOptions publishOptions)

        @Subject("ttl.async")
        CompletableFuture<PublishAck> async(@MessageTtl String ttl, byte[] data)
    }

    @Singleton
    @Requires(property = "spec.name", value = "JetStreamPublisherSpec")
    static class TtlBodySerDes implements NatsMessageSerDes<io.nats.client.MessageTtl> {

        @Override
        io.nats.client.MessageTtl deserialize(Message message, Argument<io.nats.client.MessageTtl> type) {
            return null
        }

        @Override
        byte[] serialize(io.nats.client.MessageTtl data) {
            return data.ttlString.bytes
        }

        @Override
        boolean supports(Argument<io.nats.client.MessageTtl> type) {
            return type.type == io.nats.client.MessageTtl
        }
    }

    @Requires(property = "spec.name", value = "JetStreamPublisherSpec")
    @JetStreamClient
    static interface InvalidTtlProducer {

        @Subject("ttl.invalid.async")
        @MessageTtl("500ms")
        CompletableFuture<PublishAck> async(@MessageBody byte[] data)

        @Subject("ttl.invalid.sync")
        @MessageTtl("500ms")
        PublishAck sync(@MessageBody byte[] data)
    }

    @Requires(property = "spec.name", value = "JetStreamPublisherSpec")
    @JetStreamClient
    static interface MyProducer {

        @Subject("subject.one")
        PublishAck one(@MessageBody byte[] data, PublishOptions publishOptions)

        @Subject("subject.two")
        PublishAck two(@MessageBody byte[] data, PublishOptions publishOptions)

    }

    @Requires(property = "spec.name", value = "JetStreamPublisherSpec")
    @JetStreamListener
    static class MyConsumer {

        List<byte[]> messages = new CopyOnWriteArrayList<>()

        @PushConsumer(value = "widgets", subject = "subject.>", durable = "test", ackPolicy = AckPolicy.All)
        void listen(byte[] data) {
            messages.add(data)
        }
    }
}
