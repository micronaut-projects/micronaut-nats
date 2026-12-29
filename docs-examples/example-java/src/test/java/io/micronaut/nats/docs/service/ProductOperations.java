package io.micronaut.nats.docs.service;

// tag::imports[]
import io.micronaut.nats.service.annotation.NatsEndpoint;
// end::imports[]

// tag::clazz[]
public interface ProductOperations {

    @NatsEndpoint(subject = "products.find") // <1>
    String find(String name);
}
// end::clazz[]
