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
package io.micronaut.nats.connect;

import io.micronaut.context.condition.Condition;
import io.micronaut.context.condition.ConditionContext;
import io.micronaut.context.env.DevelopmentMode;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Introspected;

/**
 * Whether the NATS connections are built without retention: outside development mode, and in development mode when
 * something may change their configuration, as {@link RetainedConnectionCondition} tells.
 *
 * @author graemerocher
 * @since 5.2.0
 */
@Internal
@Introspected
public final class EffectiveConnectionCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context) {
        if (!DevelopmentMode.isEnabled(context)) {
            return true;
        }
        if (RetainedConnectionCondition.notRetainable(context.getBeanContext()) == null) {
            context.fail("Development mode retains the NATS connections");
            return false;
        }
        return true;
    }
}
