package io.micronaut.nats.docs.rpc

import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requires
import io.micronaut.nats.annotation.NatsListener
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.exception.NatsListenerException
import io.micronaut.nats.exception.NatsListenerExceptionHandler
import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import io.nats.client.Connection
import jakarta.inject.Inject
import kotlinx.coroutines.delay
import reactor.core.publisher.Mono
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds

@MicronautTest
@Property(name = "spec.name", value = "RpcUppercaseSpec")
class RpcUppercaseSpec : BehaviorSpec(), TestPropertyProvider {

    @Inject
    lateinit var productClient: ProductClient

    @Inject
    lateinit var connection: Connection

    @Inject
    lateinit var suspendListener: SuspendListener

    init {
        given("A basic producer and consumer") {
            `when`("the message is published") {
                then("the message is consumed") {
                    productClient.send("hello") shouldBe "HELLO"
                    Mono.from(productClient.sendReactive("world")).block() shouldBe "WORLD"
                }
            }
        }

        given("A suspend listener") {
            `when`("it returns a value, after it suspended or without suspending") {
                then("the value is the reply") {
                    mapOf("hello" to "HELLO", "direct" to "DIRECT").forEach { (data, expected) ->
                        val reply = connection.request("suspend.uppercase", data.toByteArray(), Duration.ofSeconds(3))
                        String(reply!!.data) shouldBe expected
                    }
                    suspendListener.resumedOn.single() shouldStartWith "DefaultDispatcher-worker"
                }
            }
            `when`("it returns nothing after it suspended") {
                then("there is no reply") {
                    connection.request("suspend.unit", "hello".toByteArray(), Duration.ofMillis(500)) shouldBe null
                    suspendListener.received shouldContain "hello"
                }
            }
            `when`("it fails after it suspended") {
                then("the exception handler gets the exception") {
                    connection.publish("suspend.failure", "hello".toByteArray())
                    eventually(5.seconds) {
                        suspendListener.errors shouldHaveSize 1
                    }
                    suspendListener.errors[0].cause.shouldBeInstanceOf<IllegalStateException>().message shouldBe "boom hello"
                }
            }
        }
    }

    override fun getProperties(): Map<String, String> = Nats.getProperties() + mapOf(
        "micronaut.executors.consumer.type" to "fixed",
        "micronaut.executors.consumer.n-threads" to "20"
    )
}

@Requires(property = "spec.name", value = "RpcUppercaseSpec")
@NatsListener
class SuspendListener : NatsListenerExceptionHandler {

    val resumedOn = CopyOnWriteArrayList<String>()
    val received = CopyOnWriteArrayList<String>()
    val errors = CopyOnWriteArrayList<NatsListenerException>()

    @Subject("suspend.uppercase")
    suspend fun uppercase(data: String): String {
        if (data != "direct") {
            delay(100)
            resumedOn.add(Thread.currentThread().name)
        }
        return data.uppercase()
    }

    @Subject("suspend.unit")
    suspend fun unit(data: String) {
        delay(100)
        received.add(data)
    }

    @Subject("suspend.failure")
    suspend fun failure(data: String): String {
        delay(100)
        throw IllegalStateException("boom $data")
    }

    override fun handle(exception: NatsListenerException) {
        errors.add(exception)
    }
}
