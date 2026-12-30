import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { ArgumentConversionContext, ConversionService } from "java:io.micronaut.core.convert";
import { NatsAnnotatedArgumentBinder } from "java:io.micronaut.nats.bind";
import { Message } from "java:io.nats.client";
import { Singleton } from "java:jakarta.inject";
import type { JavaClass } from "micronaut";
import { SID } from "./SID";
// end::imports[]

@Requires({ property: "spec.name", value: "SIDSpec" })
// tag::clazz[]
@Singleton // <1>
export class SIDAnnotationBinder implements NatsAnnotatedArgumentBinder.Required<typeof SID> { // <2>

    constructor(private readonly conversionService: ConversionService) { // <3>
    }

    getAnnotationType(): JavaClass<typeof SID> {
        return SID;
    }

    bind(context: ArgumentConversionContext<any>, source: Message) {
        const sid = source.getSID(); // <4>
        return () => this.conversionService.convert(sid, context); // <5>
    }
}
// end::clazz[]
