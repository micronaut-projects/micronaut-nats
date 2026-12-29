from abc import ABC

from micronaut.context.annotation import Requires
# tag::imports[]
from micronaut.nats.service.annotation import NatsServiceClient
# end::imports[]

from .ProductOperations import ProductOperations


@Requires(property="spec.name", value="ProductServiceSpec")
# tag::clazz[]
@NatsServiceClient("ProductService")  # <1>
class ProductClient(ProductOperations, ABC):
    pass
# end::clazz[]
