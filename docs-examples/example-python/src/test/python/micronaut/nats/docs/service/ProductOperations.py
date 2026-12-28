from abc import ABC, abstractmethod

# tag::imports[]
from micronaut.context.annotation import Executable
from micronaut.nats.service.annotation import NatsEndpoint
# end::imports[]


# tag::clazz[]
@Executable
class ProductOperations(ABC):

    @NatsEndpoint(subject="products.find")  # <1>
    @abstractmethod
    def find(self, name: str) -> str:
        ...
# end::clazz[]
