import { Property } from "java:io.micronaut.context.annotation";
import { TaskExecutors } from "java:io.micronaut.scheduling";
import { ExecuteOn } from "java:io.micronaut.scheduling.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { ByteArrayInputStream } from "java:java.io";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { ObjectStoreHolder } from "./ObjectStoreHolder";

// the store waits for the server
@ExecuteOn(TaskExecutors.BLOCKING)
@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "ObjectStoreTest" })
export class ObjectStoreTest {
    @Inject private readonly holder!: ObjectStoreHolder;

    @Test
    simpleTest(): void {
        this.holder.put("test", new ByteArrayInputStream(new TextEncoder().encode("myvalue")));

        Assertions.assertNotNull(this.holder.store.getInfo("test"));
    }
}
