package io.micronaut.nats.docs.service

// tag::imports[]
import io.micronaut.nats.service.annotation.NatsEndpoint
// end::imports[]

// tag::clazz[]
interface ProductOperations {

    @NatsEndpoint(subject = "products.find") // <1>
    fun find(name: String): String
}
// end::clazz[]
