package io.micronaut.nats.docs.service

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.service.NatsServiceException
import io.micronaut.nats.service.annotation.NatsService
// end::imports[]

@Requires(property = "spec.name", value = "ProductServiceSpec")
// tag::clazz[]
@NatsService(name = "ProductService", version = "1.0.0", description = "Finds products") // <1>
class ProductService implements ProductOperations {

    @Override
    String find(String name) {
        if (name != "apple") {
            throw new NatsServiceException(404, "No such product") // <2>
        }
        "A red apple" // <3>
    }
}
// end::clazz[]
