/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.nats.discovery

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.nats.AbstractNatsTest
import io.micronaut.nats.service.annotation.NatsEndpoint
import io.micronaut.nats.service.annotation.NatsService
import io.nats.service.Discovery
import io.nats.service.InfoResponse
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.util.concurrent.PollingConditions

import java.time.Duration

class NatsDiscoverySpec extends AbstractNatsTest {

    private static final String PREFIX = "DISCOVERY" + System.nanoTime()

    @Shared
    @AutoCleanup
    ApplicationContext context = startContext([
        "micronaut.executors.consumer.type"     : "fixed",
        "micronaut.executors.consumer.n-threads": 20,
        "nats.default.service-prefix"           : PREFIX,
        "nats.default.discovery.max-wait"       : "500ms",
        "nats.limited.addresses"                : ["nats://localhost:${natsContainer.getMappedPort(4222)}"],
        "nats.limited.service-prefix"           : PREFIX,
        "nats.limited.discovery.max-results"    : 1])

    PollingConditions conditions = new PollingConditions(timeout: 5)

    void "each connection has a discovery with its own settings"() {
        expect:
        conditions.eventually {
            long started = System.nanoTime()
            List<InfoResponse> services = context.getBean(Discovery).info("inventory-service")
            assert services*.version.sort() == ["1.0.0", "1.1.0"]
            assert Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(1)
        }
        context.getBean(Discovery, Qualifiers.byName("limited")).info("inventory-service").size() == 1
    }

    @NatsService(name = "inventory-service", version = "1.0.0")
    @Requires(property = "spec.name", value = "NatsDiscoverySpec")
    static class InventoryService {
        @NatsEndpoint(subject = "discovery.inventory.count")
        String count(String item) {
            item
        }
    }

    @NatsService(name = "inventory-service", version = "1.1.0")
    @Requires(property = "spec.name", value = "NatsDiscoverySpec")
    static class NextInventoryService {
        @NatsEndpoint(subject = "discovery.inventory.count")
        String count(String item) {
            item
        }
    }
}
