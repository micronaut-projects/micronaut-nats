package io.micronaut.nats.docs.service;

import io.micronaut.context.annotation.Requires;
// tag::imports[]
import io.micronaut.nats.service.annotation.NatsServiceClient;
// end::imports[]

@Requires(property = "spec.name", value = "ProductServiceSpec")
// tag::clazz[]
@NatsServiceClient("ProductService") // <1>
public interface ProductClient extends ProductOperations {
}
// end::clazz[]
