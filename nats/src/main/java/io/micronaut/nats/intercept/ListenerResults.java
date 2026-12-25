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
package io.micronaut.nats.intercept;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.ReturnType;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;

/**
 * The results of listener methods, which an asynchronous one returns as a {@link CompletionStage}.
 *
 * @since 5.2.0
 */
@Internal
public final class ListenerResults {

    private ListenerResults() {
    }

    /**
     * Waits for the result of an asynchronous listener on the current thread, the one that delivered the message, so
     * that the next message is delivered, and this one acknowledged, only once the listener is done.
     *
     * @param returnedValue The value that the listener returned
     * @return What its stage completed with, or the value itself if it is not a stage
     * @throws Exception The failure of the listener, or a {@link StoppedException} if the consumer was stopped
     */
    @SuppressWarnings("java:S112") // the listener can fail with any exception
    public static @Nullable Object await(@Nullable Object returnedValue) throws Exception {
        if (!(returnedValue instanceof CompletionStage<?> stage)) {
            return returnedValue;
        }
        try {
            return stage.toCompletableFuture().get();
        } catch (InterruptedException e) {
            throw new StoppedException();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            throw cause instanceof Exception exception ? exception : e;
        }
    }

    /**
     * @param returnType The return type of a listener
     * @return The type of its result, which for an asynchronous one is what the stage completes with, or {@code null}
     * if the return type doesn't tell
     */
    @SuppressWarnings("java:S1452") // a listener can return any type
    public static @Nullable Argument<?> resultType(ReturnType<?> returnType) {
        return returnType.isAsync() ? completesWith(returnType) : returnType.asArgument();
    }

    /**
     * @param returnType The return type of an asynchronous method
     * @return What its stage completes with, or {@code null} if the type doesn't tell. A subtype of
     * {@link CompletionStage} can have type variables of its own, so what it says of the one of the stage is followed.
     */
    private static @Nullable Argument<?> completesWith(ReturnType<?> returnType) {
        Class<?> type = returnType.getType();
        Map<String, Argument<?>> variables = returnType.getTypeVariables();
        while (type != CompletableFuture.class && type != CompletionStage.class) {
            Type stage = stageSupertype(type);
            if (stage instanceof Class<?> plain) {
                // it has no type variables, and extends one that has
                type = plain;
                variables = Map.of();
                continue;
            }
            if (!(stage instanceof ParameterizedType supertype)) {
                return null;
            }
            type = (Class<?>) supertype.getRawType();
            Type[] arguments = supertype.getActualTypeArguments();
            Map<String, Argument<?>> declared = new HashMap<>();
            for (int i = 0; i < arguments.length; i++) {
                Argument<?> argument = argument(arguments[i], type.getTypeParameters()[i].getName(), variables);
                if (argument != null) {
                    declared.put(argument.getName(), argument);
                }
            }
            variables = declared;
        }
        return variables.get("T");
    }

    /**
     * @param type      A type argument
     * @param name      The name of the type variable that it is for
     * @param variables The type variables that it can mention
     * @return The argument with its own type arguments, or {@code null} if it doesn't tell what it is
     */
    private static @Nullable Argument<?> argument(Type type, String name, Map<String, Argument<?>> variables) {
        if (type instanceof Class<?> known) {
            return Argument.of(known, name);
        }
        if (type instanceof WildcardType wildcard) {
            return argument(wildcard.getUpperBounds()[0], name, variables);
        }
        if (type instanceof TypeVariable<?> variable) {
            Argument<?> argument = variables.get(variable.getName());
            return argument == null ? null : Argument.of(argument.getType(), name, argument.getTypeParameters());
        }
        if (type instanceof ParameterizedType parameterized) {
            Class<?> raw = (Class<?>) parameterized.getRawType();
            Type[] arguments = parameterized.getActualTypeArguments();
            Argument<?>[] parameters = new Argument<?>[arguments.length];
            for (int i = 0; i < arguments.length; i++) {
                String parameter = raw.getTypeParameters()[i].getName();
                Argument<?> argument = argument(arguments[i], parameter, variables);
                parameters[i] = argument == null ? Argument.of(Object.class, parameter) : argument;
            }
            return Argument.of(raw, name, parameters);
        }
        return null;
    }

    private static @Nullable Type stageSupertype(Class<?> type) {
        Class<?> superclass = type.getSuperclass();
        if (superclass != null && CompletionStage.class.isAssignableFrom(superclass)) {
            return type.getGenericSuperclass();
        }
        for (Type implemented : type.getGenericInterfaces()) {
            Type raw = implemented instanceof ParameterizedType parameterized ? parameterized.getRawType() : implemented;
            if (raw instanceof Class<?> known && CompletionStage.class.isAssignableFrom(known)) {
                return implemented;
            }
        }
        return null;
    }

    /**
     * The consumer was stopped while it waited for a listener. A listener can fail with an
     * {@link InterruptedException} of its own, which is a failure like any other.
     */
    public static final class StoppedException extends InterruptedException {

        StoppedException() {
            super("The consumer was stopped before the listener was done");
        }
    }
}
