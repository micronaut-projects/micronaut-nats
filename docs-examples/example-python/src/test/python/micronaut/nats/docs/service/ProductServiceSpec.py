from typing import Annotated

from jakarta.inject import Inject
from java.time import Duration
from micronaut.context.annotation import Property
from micronaut.test.extensions.junit5.annotation import MicronautTest
from io.nats.client import Connection
from org.junit.jupiter.api import Test


@Property(name="spec.name", value="ProductServiceSpec")
@MicronautTest(environments=["nats"])
class ProductServiceSpec:
    connection: Annotated[Connection, Inject]

    @Test
    def test_product_service(self):
        # tag::request[]
        reply = self.connection.request("products.find", b"apple", Duration.ofSeconds(5))
        assert bytes(reply.getData()) == b"A red apple"

        error = self.connection.request("products.find", b"pear", Duration.ofSeconds(5))
        assert error.getHeaders().getFirst("Nats-Service-Error-Code") == "404"
        assert error.getHeaders().getFirst("Nats-Service-Error") == "No such product"
        # end::request[]
