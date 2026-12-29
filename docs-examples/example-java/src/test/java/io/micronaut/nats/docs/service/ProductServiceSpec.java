package io.micronaut.nats.docs.service;

import io.micronaut.context.annotation.Property;
import io.micronaut.nats.service.NatsServiceErrorException;
import io.micronaut.nats.testcontainers.Nats;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import io.nats.client.Connection;
import io.nats.client.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@MicronautTest
@Property(name = "spec.name", value = "ProductServiceSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProductServiceSpec implements TestPropertyProvider {

    @Test
    void testProductService(Connection connection) throws InterruptedException {

// tag::request[]
Message reply = connection.request("products.find", "apple".getBytes(), Duration.ofSeconds(5));
assertEquals("A red apple", new String(reply.getData()));

Message error = connection.request("products.find", "pear".getBytes(), Duration.ofSeconds(5));
assertEquals("404", error.getHeaders().getFirst("Nats-Service-Error-Code"));
assertEquals("No such product", error.getHeaders().getFirst("Nats-Service-Error"));
// end::request[]
    }

    @Test
    void testProductClient(ProductClient client) {

// tag::client[]
assertEquals("A red apple", client.find("apple"));

NatsServiceErrorException exception = assertThrows(NatsServiceErrorException.class, () -> client.find("pear"));
assertEquals(404, exception.getCode());
// end::client[]
    }

    @Override
    public Map<String, String> getProperties() {
        return Nats.getProperties();
    }
}
