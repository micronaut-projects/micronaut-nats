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
import io.micronaut.core.async.publisher.Publishers;
import io.micronaut.core.bind.DefaultExecutableBinder;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.ReturnType;
import io.micronaut.core.util.KotlinUtils;
import io.micronaut.inject.ExecutableMethod;
import kotlin.Unit;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.stream.Stream;

/**
 * The results of the listener methods of a consumer, which an asynchronous one returns as a {@link CompletionStage} or
 * as a {@link Publisher}, or a type that converts to one. A {@code suspend} one that suspends passes it to its
 * continuation. Closing it ends every wait for a result, also on threads that jnats does not interrupt.
 *
 * @since 5.2.0
 */
@Internal
public final class ListenerResults implements AutoCloseable {

    private final ConversionService conversionService;

    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();

    private volatile boolean closed;

    /**
     * @param conversionService Converts reactive types to a publisher
     */
    public ListenerResults(ConversionService conversionService) {
        this.conversionService = conversionService;
    }

    /**
     * Waits for the result of an asynchronous listener on the current thread, the one that delivered the message, so
     * that the next message is delivered, and this one acknowledged, only once the listener is done. A publisher is
     * subscribed to and runs until it completes; the subscription is cancelled if the consumer is stopped.
     *
     * @param returnedValue The value that the listener returned
     * @return What its stage completed with, the first item of its publisher, or the value itself if it is neither
     * @throws Exception The failure of the listener, or a {@link StoppedException} if the consumer was stopped
     */
    @SuppressWarnings("java:S112") // the listener can fail with any exception
    public @Nullable Object await(@Nullable Object returnedValue) throws Exception {
        if (returnedValue instanceof CompletionStage<?> stage) {
            return get(stage.toCompletableFuture());
        }
        if (!Publishers.isConvertibleToPublisher(returnedValue)) {
            return returnedValue;
        }
        Publisher<Object> publisher = Publishers.convertToPublisher(conversionService, returnedValue);
        CompletableFuture<Object> first = new CompletableFuture<>();
        return get(first, () -> subscribe(publisher, first));
    }

    /**
     * Like {@link #await(Object)}, for a listener that can be a {@code suspend} function. Stopping the consumer ends
     * the wait for a suspended function, but does not cancel its coroutine.
     *
     * @param returnedValue The value that the listener returned
     * @param suspended     Completed with the result of a {@code suspend} listener that suspends, {@code null} for any
     *                      other listener
     * @return The result of the listener
     * @throws Exception The failure of the listener, or a {@link StoppedException} if the consumer was stopped
     */
    @SuppressWarnings("java:S112") // the listener can fail with any exception
    public @Nullable Object await(@Nullable Object returnedValue, @Nullable CompletableFuture<Object> suspended)
            throws Exception {
        boolean isSuspended = suspended != null && KotlinUtils.isKotlinCoroutineSuspended(returnedValue);
        return await(isSuspended ? get(suspended) : returnedValue);
    }

    /**
     * Ends the waits for the listeners that are not done with a {@link StoppedException}.
     */
    @Override
    public void close() {
        closed = true;
        pending.forEach(ListenerResults::stop);
    }

    @SuppressWarnings("java:S112")
    private @Nullable Object get(CompletableFuture<?> future) throws Exception {
        return get(future.copy(), () -> { });
    }

    /**
     * @param result Completed with the result of the listener, or with a {@link StoppedException}
     * @param start  Starts what completes the result. It can block until the listener is done, so the result is
     *               registered before it runs.
     */
    @SuppressWarnings("java:S112")
    private @Nullable Object get(CompletableFuture<?> result, Runnable start) throws Exception {
        pending.add(result);
        if (closed) {
            stop(result);
        }
        try {
            if (!result.isDone()) {
                start.run();
            }
            return result.get();
        } catch (InterruptedException e) {
            stop(result);
            throw new StoppedException();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            throw cause instanceof Exception exception ? exception : e;
        } finally {
            pending.remove(result);
        }
    }

    private static void subscribe(Publisher<Object> publisher, CompletableFuture<Object> first) {
        Flux.from(publisher)
            .reduce((item, next) -> item)
            .doOnSubscribe(subscription -> first.whenComplete((item, failure) -> {
                if (failure instanceof StoppedException) {
                    subscription.cancel();
                }
            }))
            .subscribe(first::complete, first::completeExceptionally, () -> first.complete(null));
    }

    private static void stop(CompletableFuture<?> result) {
        result.completeExceptionally(new StoppedException());
    }

    /**
     * @param method    A {@code suspend} listener
     * @param suspended Completed with the result of the listener, if it suspends
     * @param <S>       The type of the source that the other arguments are bound from
     * @return A binder that calls the listener with a continuation that completes the future
     */
    public static <S> DefaultExecutableBinder<S> continuationBinder(ExecutableMethod<?, ?> method,
            CompletableFuture<Object> suspended) {
        Argument<?>[] arguments = method.getArguments();
        return new DefaultExecutableBinder<>(
            Map.of(arguments[arguments.length - 1], continuation(suspended)));
    }

    /**
     * @param suspended Completed with the result of a {@code suspend} listener, if it suspends
     * @return The continuation to call the listener with, as its last argument
     * @since 5.2.0
     */
    public static Object continuation(CompletableFuture<Object> suspended) {
        return new ListenerContinuation(suspended);
    }

    /**
     * @param method A listener
     * @return The type of its result, or {@code null} if its declared type doesn't tell
     */
    @SuppressWarnings("java:S1452") // a listener can return any type
    public static @Nullable Argument<?> resultType(ExecutableMethod<?, ?> method) {
        if (!method.isSuspend()) {
            return resultType(method.getReturnType());
        }
        Argument<?>[] arguments = method.getArguments();
        Argument<?> declared = arguments[arguments.length - 1].getFirstTypeVariable().orElse(null);
        if (declared == null) {
            return null;
        }
        if (declared.getType() == Unit.class) {
            return Argument.VOID_OBJECT;
        }
        return resultType(ReturnType.of(declared.getType(), declared.getTypeParameters()));
    }

    /**
     * @param returnType The return type of a listener
     * @return The type of its result, which for an asynchronous one is what the stage completes with or what the
     * publisher emits, or {@code null} if the return type doesn't tell
     */
    @SuppressWarnings("java:S1452") // a listener can return any type
    public static @Nullable Argument<?> resultType(ReturnType<?> returnType) {
        if (returnType.isCompletable()) {
            return Argument.VOID_OBJECT;
        }
        if (returnType.isAsync()) {
            return typeArgumentOf(CompletionStage.class, returnType);
        }
        Class<?> type = returnType.getType();
        if (!Publishers.isConvertibleToPublisher(type)) {
            return returnType.asArgument();
        }
        List<Class<?>> known = Publishers.getKnownReactiveTypes();
        if (known.contains(type)) {
            return returnType.getFirstTypeVariable().orElse(null);
        }
        return Stream.concat(Stream.of(Publisher.class, Flow.Publisher.class), known.stream())
            .filter(root -> root.isAssignableFrom(type))
            .findFirst()
            .map(root -> typeArgumentOf(root, returnType))
            .orElse(null);
    }

    /**
     * @param root       {@link CompletionStage} or a reactive type
     * @param returnType The return type of a method, which is a subtype of the root
     * @return The type argument that the return type has for the root, or {@code null} if the type doesn't tell. A
     * subtype can have type variables of its own, so what it says of the one of the root is followed.
     */
    private static @Nullable Argument<?> typeArgumentOf(Class<?> root, ReturnType<?> returnType) {
        Class<?> type = returnType.getType();
        Map<String, Argument<?>> variables = returnType.getTypeVariables();
        while (type != root && type != CompletableFuture.class) {
            Type parent = supertype(root, type);
            if (parent instanceof Class<?> plain) {
                // it has no type variables, and extends one that has
                type = plain;
                variables = Map.of();
                continue;
            }
            if (!(parent instanceof ParameterizedType parameterized)) {
                return null;
            }
            type = (Class<?>) parameterized.getRawType();
            Type[] arguments = parameterized.getActualTypeArguments();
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

    private static @Nullable Type supertype(Class<?> root, Class<?> type) {
        Class<?> superclass = type.getSuperclass();
        if (superclass != null && root.isAssignableFrom(superclass)) {
            return type.getGenericSuperclass();
        }
        for (Type implemented : type.getGenericInterfaces()) {
            Type raw = implemented instanceof ParameterizedType parameterized ? parameterized.getRawType() : implemented;
            if (raw instanceof Class<?> known && root.isAssignableFrom(known)) {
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
