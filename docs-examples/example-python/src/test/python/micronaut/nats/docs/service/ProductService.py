from micronaut.context.annotation import Requires
# tag::imports[]
from micronaut.nats.service import NatsServiceException
from micronaut.nats.service.annotation import NatsService
# end::imports[]

from .ProductOperations import ProductOperations


@Requires(property="spec.name", value="ProductServiceSpec")
# tag::clazz[]
@NatsService(name="ProductService", version="1.0.0", description="Finds products")  # <1>
class ProductService(ProductOperations):

    def find(self, name: str) -> str:
        if name != "apple":
            raise NatsServiceException(404, "No such product")  # <2>
        return "A red apple"  # <3>
# end::clazz[]
