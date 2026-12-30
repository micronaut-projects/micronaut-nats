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

import io.micronaut.context.BeanContext;
import io.micronaut.context.condition.Condition;
import io.micronaut.context.condition.ConditionContext;
import io.micronaut.context.env.DevelopmentMode;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.context.event.BeanInitializedEventListener;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.BeanDefinition;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Whether development mode retains the NATS connections across a restart. A connection is built from its
 * {@link NatsConnectionFactoryConfig}, and development mode releases a retained one only when the configuration under
 * {@code nats} changes. A {@link BeanCreatedEventListener} or {@link BeanInitializedEventListener} of that bean, or of
 * any type it is assignable to, {@code Object} and interfaces included, may give its options builder objects of the
 * application, such as a connection or error listener, which the connection would keep across the restart, with the classes of the stopped
 * generation; a bean or factory method that replaces the configuration may do the same, and a listener, handler or
 * factory defined as a bean is registered with the connection, as {@link ConnectionOptionBeans} tells. The connections are then
 * built as outside development mode, and not retained.
 *
 * @author graemerocher
 * @since 5.2.0
 */
@Internal
@Introspected
public final class RetainedConnectionCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context) {
        if (!DevelopmentMode.isEnabled(context)) {
            context.fail("Development mode is not enabled");
            return false;
        }
        String reason = notRetainable(context.getBeanContext());
        if (reason != null) {
            context.fail(reason);
            return false;
        }
        return true;
    }

    /**
     * Why the connections cannot be retained, if they cannot.
     *
     * @param beanContext The context
     * @return The reason, or {@code null} when they can
     */
    static @Nullable String notRetainable(BeanContext beanContext) {
        for (BeanDefinition<NatsConnectionFactoryConfig> definition : beanContext.getBeanDefinitions(NatsConnectionFactoryConfig.class)) {
            // a subclass, or the product of a factory method, whatever type the method declares: the declaring type of
            // the class itself is the class
            Class<?> declaringType = definition.getDeclaringType().orElse(definition.getBeanType());
            if (definition.getBeanType() != NatsConnectionFactoryConfig.class || declaringType != NatsConnectionFactoryConfig.class) {
                return declaringType.getName() + " replaces the NATS connection configuration";
            }
        }
        String listener = listenerOf(beanContext, BeanCreatedEventListener.class);
        if (listener == null) {
            listener = listenerOf(beanContext, BeanInitializedEventListener.class);
        }
        return listener != null ? listener : ConnectionOptionBeans.firstOf(beanContext);
    }

    /**
     * A listener of the given kind that receives the configuration, if there is one.
     *
     * @param beanContext The context
     * @param kind The kind of listener
     * @return Why it keeps the connections from being retained, or {@code null}
     */
    private static @Nullable String listenerOf(BeanContext beanContext, Class<?> kind) {
        Argument<?> listenerType = Argument.of(kind);
        for (BeanDefinition<?> listener : beanContext.getBeanDefinitions(listenerType)) {
            // the context delivers a bean to the listeners of every type it is assignable to, Object and interfaces
            // included, and takes a listener without a type argument as a listener of Object; a bean only indexed
            // as a listener, without implementing it, receives nothing
            if (!isCandidate(listener, listenerType)) {
                continue;
            }
            List<Argument<?>> typeArguments = listener.getTypeArguments(kind);
            Class<?> target = typeArguments.isEmpty() ? Object.class : typeArguments.get(typeArguments.size() - 1).getType();
            if (target.isAssignableFrom(NatsConnectionFactoryConfig.class)) {
                return listener.getBeanType().getName() + " may change the NATS connection configuration";
            }
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean isCandidate(BeanDefinition<?> listener, Argument<?> listenerType) {
        return ((BeanDefinition) listener).isCandidateBean((Argument) listenerType);
    }
}
