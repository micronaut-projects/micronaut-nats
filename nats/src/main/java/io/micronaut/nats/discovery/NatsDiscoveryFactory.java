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
package io.micronaut.nats.discovery;

import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.core.annotation.Internal;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.nats.client.Connection;
import io.nats.service.Discovery;
import jakarta.inject.Singleton;

/**
 * Creates the {@link Discovery} of each connection, with its service prefix and discovery configuration.
 *
 * @since 5.2.0
 */
@Internal
@Factory
final class NatsDiscoveryFactory {

    @Singleton
    @EachBean(NatsConnectionFactoryConfig.class)
    Discovery discovery(NatsConnectionFactoryConfig config, BeanProvider<Connection> connectionProvider) {
        NatsConnectionFactoryConfig.DiscoveryConfiguration discovery = config.getDiscovery();
        return new Discovery(connectionProvider.get(Qualifiers.byName(config.getName())),
            discovery.getMaxWait().toMillis(), discovery.getMaxResults(), config.getServicePrefix());
    }
}
