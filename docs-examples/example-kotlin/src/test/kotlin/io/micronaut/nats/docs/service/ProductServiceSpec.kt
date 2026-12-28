package io.micronaut.nats.docs.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requires
import io.micronaut.nats.service.NatsServiceErrorException
import io.micronaut.nats.service.annotation.NatsEndpoint
import io.micronaut.nats.service.annotation.NatsServiceClient
import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import io.nats.client.Connection
import jakarta.inject.Inject
import java.time.Duration

@MicronautTest
@Property(name = "spec.name", value = "ProductServiceSpec")
class ProductServiceSpec : BehaviorSpec(), TestPropertyProvider {

    @Inject
    lateinit var connection: Connection

    @Inject
    lateinit var client: ProductClient

    @Inject
    lateinit var suspendingClient: SuspendingProductClient

    init {
        given("A service") {
            `when`("its endpoint gets a request") {
                then("it replies with the result or with an error") {
                    // tag::request[]
                    val reply = connection.request("products.find", "apple".toByteArray(), Duration.ofSeconds(5))!!
                    String(reply.data) shouldBe "A red apple"

                    val error = connection.request("products.find", "pear".toByteArray(), Duration.ofSeconds(5))!!
                    error.headers.getFirst("Nats-Service-Error-Code") shouldBe "404"
                    error.headers.getFirst("Nats-Service-Error") shouldBe "No such product"
                    // end::request[]
                }
            }

            `when`("its client calls it") {
                then("it returns the result or throws the error") {
                    // tag::client[]
                    client.find("apple") shouldBe "A red apple"

                    val exception = shouldThrow<NatsServiceErrorException> { client.find("pear") }
                    exception.code shouldBe 404
                    // end::client[]
                }
            }

            `when`("its suspending client calls it") {
                then("it resumes with the result or with the error") {
                    suspendingClient.find("apple") shouldBe "A red apple"
                    suspendingClient.check("apple")

                    val exception = shouldThrow<NatsServiceErrorException> { suspendingClient.check("pear") }
                    exception.code shouldBe 404
                }
            }
        }
    }

    override fun getProperties(): Map<String, String> = Nats.getProperties()
}

@Requires(property = "spec.name", value = "ProductServiceSpec")
@NatsServiceClient("ProductService")
interface SuspendingProductClient {

    @NatsEndpoint(subject = "products.find")
    suspend fun find(name: String): String

    @NatsEndpoint(subject = "products.find", name = "find")
    suspend fun check(name: String)
}
