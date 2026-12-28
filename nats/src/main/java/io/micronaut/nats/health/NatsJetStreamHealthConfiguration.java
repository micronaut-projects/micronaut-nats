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
package io.micronaut.nats.health;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.util.Toggleable;
import io.micronaut.management.endpoint.health.HealthEndpoint;

/**
 * Configuration of the JetStream check of the {@link NatsHealthIndicator}.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Requires(classes = HealthEndpoint.class)
@ConfigurationProperties(NatsJetStreamHealthConfiguration.PREFIX)
public class NatsJetStreamHealthConfiguration implements Toggleable {

    /**
     * The prefix of the configuration.
     */
    public static final String PREFIX = HealthEndpoint.PREFIX + ".nats.jetstream";

    /**
     * The default enable value.
     */
    public static final boolean DEFAULT_ENABLED = false;

    private boolean enabled = DEFAULT_ENABLED;

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Whether the health indicator requests the account statistics of each connection with JetStream. Default value
     * ({@value #DEFAULT_ENABLED}).
     *
     * @param enabled Whether JetStream is checked
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
