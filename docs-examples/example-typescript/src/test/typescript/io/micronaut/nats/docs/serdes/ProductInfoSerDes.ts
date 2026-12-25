import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { ConversionService } from "java:io.micronaut.core.convert";
import { Argument } from "java:io.micronaut.core.type";
import { NatsMessageSerDes } from "java:io.micronaut.nats.serdes";
import { Message } from "java:io.nats.client";
import { Singleton } from "java:jakarta.inject";
import { Boolean, Long } from "java:java.lang";
import type { bytes } from "micronaut";
import { ProductInfo } from "./ProductInfo";
// end::imports[]

@Requires({ property: "spec.name", value: "ProductInfoSerDesSpec" })
// tag::clazz[]
@Singleton // <1>
export class ProductInfoSerDes implements NatsMessageSerDes.Required<ProductInfo> { // <2>

    constructor(private readonly conversionService: ConversionService) { // <3>
    }

    deserialize(message: Message, argument: Argument<ProductInfo>): ProductInfo | null { // <4>
        const body = new TextDecoder().decode(new Uint8Array(message.getData()));
        const parts = body.split("|");
        if (parts.length === 3) {
            const size = parts[0] === "null" ? null : parts[0];

            const count = this.conversionService.convert(parts[1], Long);
            const sealed = this.conversionService.convert(parts[2], Boolean);

            if (count.isPresent() && sealed.isPresent()) {
                return new ProductInfo(size, count.get(), sealed.get());
            }
        }
        return null;
    }

    serialize(data: ProductInfo | null): bytes { // <5>
        if (data === null) {
            return new Uint8Array();
        }
        return new TextEncoder().encode(`${data.size}|${data.count}|${data.sealed}`);
    }

    supports(argument: Argument<ProductInfo>): boolean { // <6>
        return argument.equalsType(Argument.of(ProductInfo));
    }
}
// end::clazz[]
