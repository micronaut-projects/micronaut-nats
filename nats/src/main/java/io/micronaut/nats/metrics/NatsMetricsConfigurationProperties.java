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
package io.micronaut.nats.metrics;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;

import java.time.Duration;

import static io.micronaut.configuration.metrics.micrometer.MeterRegistryFactory.MICRONAUT_METRICS_BINDERS;

/**
 * Configuration of the NATS metrics.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@ConfigurationProperties(NatsMetricsConfigurationProperties.PREFIX)
public class NatsMetricsConfigurationProperties {

    /**
     * Prefix of the configuration of the NATS metrics.
     */
    public static final String PREFIX = MICRONAUT_METRICS_BINDERS + ".nats";

    private boolean enabled = true;

    private Duration consumerInfoInterval = Duration.ofSeconds(30);

    /**
     * @return Whether the NATS meters are registered. Defaults to {@code true}.
     */
    @Bindable(defaultValue = "true")
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @param enabled Whether the NATS meters are registered
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * @return How often the gauges of the JetStream consumers are refreshed. Defaults to {@code 30s}, zero disables
     * these gauges.
     */
    @Bindable(defaultValue = "30s")
    public Duration getConsumerInfoInterval() {
        return consumerInfoInterval;
    }

    /**
     * @param consumerInfoInterval How often the gauges of the JetStream consumers are refreshed
     */
    public void setConsumerInfoInterval(Duration consumerInfoInterval) {
        this.consumerInfoInterval = consumerInfoInterval;
    }
}
