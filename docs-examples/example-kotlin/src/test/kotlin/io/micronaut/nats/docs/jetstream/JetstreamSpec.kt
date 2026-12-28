package io.micronaut.nats.docs.jetstream

import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requires
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import io.nats.client.JetStreamManagement
import io.nats.client.PublishOptions
import jakarta.inject.Inject
import kotlinx.coroutines.delay
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

@MicronautTest
@Property(name = "spec.name", value = "JetstreamSpec")
@Property(name = "nats.default.jetstream.streams.events.consumers.order-processor.ack-wait", value = "30s")
@Property(name = "nats.default.jetstream.streams.myevents.consumers.order-listener.ack-wait", value = "30s")
@Property(name = "nats.default.jetstream.streams.myevents.consumers.suspending-listener.ack-wait", value = "30s")
class JetstreamSpec : BehaviorSpec(), TestPropertyProvider {

    @Inject
    lateinit var productClient: ProductClient

    @Inject
    lateinit var productListener: ProductListener

    @Inject
    lateinit var orderListener: OrderListener

    @Inject
    lateinit var suspendingListener: SuspendingListener

    @Inject
    lateinit var jsm: JetStreamManagement

    @Inject
    lateinit var pullConsumerHelper: PullConsumerHelper

    @Inject
    lateinit var consumerContextHelper: ConsumerContextHelper

    init {
        given("A basic producer and consumer") {
            `when`("The messages are published") {

                // tag::producer[]
                val pa = productClient.send(
                    "myevents.one", "ghi".toByteArray(),
                    PublishOptions.builder()
                        .messageId("id00001")
                        .expectedStream("myevents")
                        .build()
                )
                productClient.send(
                    "myevents.two", "jkl".toByteArray(),
                    PublishOptions.builder()
                        .messageId("id00002")
                        .expectedStream("myevents")
                        .expectedLastMsgId("id00001")
                        .expectedLastSequence(pa.seqno)
                        .build()
                )
                // end::producer[]

                then("The messages are received with pull consumer") {
                    eventually(10.seconds) {
                        productListener.messageLengths.size shouldBe 2
                        orderListener.orders.size shouldBe 2
                        jsm.getStreamInfo("myevents").streamState.msgCount shouldBe 2
                    }
                }

                then("A suspend listener is called and the messages are acknowledged") {
                    eventually(10.seconds) {
                        suspendingListener.messages.size shouldBe 2
                        jsm.getConsumerInfo("myevents", "suspending-listener").ackFloor.consumerSequence shouldBe 2
                    }
                }
            }
        }

        given("Pull consumer") {
            `when`("The messages are published") {
                // tag::producer[]
                val pa = productClient.send(
                    "events.three", "ghi".toByteArray(),
                    PublishOptions.builder()
                        .messageId("id00001")
                        .expectedStream("events")
                        .build()
                )
                productClient.send(
                    "events.four", "jkl".toByteArray(),
                    PublishOptions.builder()
                        .messageId("id00002")
                        .expectedStream("events")
                        .expectedLastMsgId("id00001")
                        .expectedLastSequence(pa.seqno)
                        .build()
                )
                // end::producer[]

                then("The messages are received") {
                    eventually(10.seconds) {
                        pullConsumerHelper.pullMessages().size shouldBe 2
                    }
                    consumerContextHelper.fetchMessages().size shouldBe 2
                }
            }
        }
    }

    override fun getProperties(): Map<String, String> = Nats.getProperties()
}

@Requires(property = "spec.name", value = "JetstreamSpec")
@JetStreamListener
class SuspendingListener {

    val messages: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())

    @JetStreamConsumer("suspending-listener")
    suspend fun receive(data: ByteArray) {
        delay(10)
        messages.add(data)
    }
}
