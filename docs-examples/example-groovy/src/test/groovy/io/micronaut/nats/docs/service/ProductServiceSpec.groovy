package io.micronaut.nats.docs.service

import io.micronaut.context.annotation.Property
import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import io.nats.client.Connection
import io.nats.client.Message
import jakarta.inject.Inject
import spock.lang.Specification

import java.time.Duration

@MicronautTest
@Property(name = "spec.name", value = "ProductServiceSpec")
class ProductServiceSpec extends Specification implements TestPropertyProvider {
    @Inject Connection connection

    void "test product service"() {
        expect:
        // tag::request[]
        Message reply = connection.request("products.find", "apple".bytes, Duration.ofSeconds(5))
        new String(reply.data) == "A red apple"

        Message error = connection.request("products.find", "pear".bytes, Duration.ofSeconds(5))
        error.headers.getFirst("Nats-Service-Error-Code") == "404"
        error.headers.getFirst("Nats-Service-Error") == "No such product"
        // end::request[]
    }

    @Override
    Map<String, String> getProperties() {
        Nats.properties
    }
}
