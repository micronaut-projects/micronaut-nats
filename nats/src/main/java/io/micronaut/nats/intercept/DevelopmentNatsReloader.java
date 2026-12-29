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

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.Qualifier;
import io.micronaut.context.WatchableBeanContext;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.context.reload.ClassChange;
import io.micronaut.context.reload.ClassChangeEvent;
import io.micronaut.context.reload.ReloadStrategy;
import io.micronaut.context.watch.BeanDefinitionChange;
import io.micronaut.context.watch.BeanDefinitionWatcher;
import io.micronaut.context.watch.ClassChangeWatcher;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.order.Ordered;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanType;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.nats.annotation.NatsClient;
import io.micronaut.nats.annotation.NatsListener;
import io.micronaut.nats.annotation.Subject;
import io.micronaut.nats.bind.NatsArgumentBinder;
import io.micronaut.nats.bind.NatsBinderRegistry;
import io.micronaut.nats.jetstream.annotation.JetStreamClient;
import io.micronaut.nats.jetstream.annotation.JetStreamListener;
import io.micronaut.nats.jetstream.annotation.KeyValueListener;
import io.micronaut.nats.jetstream.annotation.ObjectStoreListener;
import io.micronaut.nats.jetstream.annotation.PushConsumer;
import io.micronaut.nats.jetstream.intercept.JetStreamConsumerAdvice;
import io.micronaut.nats.jetstream.intercept.JetStreamIntroductionAdvice;
import io.micronaut.nats.jetstream.intercept.JetStreamPushConsumerAdvice;
import io.micronaut.nats.jetstream.intercept.KeyValueListenerAdvice;
import io.micronaut.nats.jetstream.intercept.ObjectStoreListenerAdvice;
import io.micronaut.nats.serdes.NatsMessageSerDes;
import io.micronaut.nats.serdes.NatsMessageSerDesRegistry;
import io.micronaut.nats.service.NatsServiceProcessor;
import io.micronaut.nats.service.annotation.NatsEndpoint;
import io.micronaut.nats.service.annotation.NatsService;
import io.micronaut.nats.service.annotation.NatsServiceClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Keeps the NATS consumers, JetStream push consumers, services, publishers and serializers in step with the code in
 * development mode. It exists only in development mode, so nothing of it is on the path of a message consumed or
 * published.
 *
 * <ul>
 *     <li>A definition of a listener bean, with {@link NatsListener}, {@link JetStreamListener}, {@link Subject},
 *     {@link PushConsumer}, {@link NatsService} or {@link NatsEndpoint} on the class or on a method, registered or
 *     removed, or a listener class changed in place, restarts the consumers: the changed listener beans are recreated,
 *     then the {@link NatsConsumerAdvice}, the {@link JetStreamPushConsumerAdvice}, the
 *     {@link JetStreamConsumerAdvice} and the {@link NatsServiceProcessor}, which close the dispatcher of every
 *     consumer and endpoint they started.</li>
 *     <li>A {@link NatsMessageSerDes}, {@link NatsArgumentBinder}, {@link NatsClient}, {@link JetStreamClient} or
 *     {@link NatsServiceClient} definition registered or removed, a class of one of them, of a registry, or of a
 *     factory that produces one, changed in place, or a class change applied in place that retires a classloader,
 *     recreates the serializer registry, the binder registry, the {@link NatsIntroductionAdvice}, the
 *     {@link JetStreamIntroductionAdvice} and the {@link NatsServiceIntroductionAdvice}, which cache what they send
 *     by method. The beans that received them, the client beans and the consumer advices among them, are destroyed with
 *     them, as the dependency graph records, and the consumers are restarted. A serializer, binder or client created
 *     already whose class, or the factory that produces it, changed in place is recreated first, so that the new
 *     registries receive what its changed constructor or factory method makes now, not the instance made before.</li>
 *     <li>A class change applied in place that touches none of these recreates nothing.</li>
 * </ul>
 *
 * <p>A {@link KeyValueListener} or {@link ObjectStoreListener} method makes its bean a listener bean too, and the
 * {@link KeyValueListenerAdvice} and {@link ObjectStoreListenerAdvice}, which close their watches and start them again,
 * are restarted with the consumer advices.</p>
 *
 * <p>The context creates a recreated consumer advice, or one destroyed as a dependent of a recreated bean, again at
 * once, and gives it the {@link Subject} or {@link PushConsumer} methods it gave it at startup, so that it starts
 * the consumers again on top of the new beans. That covers a bean an advice received that another module recreates,
 * such as a JSON mapper.</p>
 *
 * <p>The context does not create a destroyed {@link NatsServiceProcessor} again by itself, so this reloader fetches it
 * after a change, which starts the services of the {@link NatsService} beans again.</p>
 *
 * <p>A change that restarts the application is ignored: the new context starts new consumers, and the one it
 * replaces closes its own as it stops. The consumer advices have no way to stop the consumers of one bean, so a
 * change of one listener restarts all of them. Each bean is recreated through
 * {@link WatchableBeanContext#recreate(Object)}; a context that does not track bean dependencies recreates
 * nothing, and the consumers keep running as they are until a restart.</p>
 *
 * <p>The watches run after those of other modules, so that a mapper another module recreates for the same change
 * is in place before this reloader restarts the consumers. It holds the context only, never a NATS bean: a bean
 * that received one is a dependent of it, which recreating it would destroy along with its watches.</p>
 *
 * @author graemerocher
 * @since 5.2.0
 */
@Internal
@Context
@DevelopmentActive
@SuppressWarnings("removal")
final class DevelopmentNatsReloader {

    private static final Logger LOG = LoggerFactory.getLogger(DevelopmentNatsReloader.class);

    /**
     * The class stereotypes of a listener.
     */
    private static final List<Class<? extends Annotation>> LISTENER_CLASSES = List.of(NatsListener.class, JetStreamListener.class, NatsService.class);

    /**
     * The stereotypes of a listener, on the class or a method.
     */
    private static final List<Class<? extends Annotation>> LISTENER_STEREOTYPES = List.of(NatsListener.class, JetStreamListener.class, Subject.class, PushConsumer.class, NatsService.class, NatsEndpoint.class, KeyValueListener.class, ObjectStoreListener.class);

    /**
     * The stereotypes of a client.
     */
    private static final List<Class<? extends Annotation>> CLIENTS = List.of(NatsClient.class, JetStreamClient.class, NatsServiceClient.class);

    /**
     * The beans that cache what they were built from: the serializer and binder registries, which hold the beans
     * registered when they were created, and the client advices, which cache what they send by method.
     */
    private static final List<Class<?>> REGISTRIES = List.of(NatsMessageSerDesRegistry.class, NatsBinderRegistry.class, NatsIntroductionAdvice.class, JetStreamIntroductionAdvice.class, NatsServiceIntroductionAdvice.class);

    /**
     * The types of a class whose change makes the registries stale.
     */
    private static final List<Class<?>> REGISTERED_TYPES = List.of(NatsMessageSerDes.class, NatsMessageSerDesRegistry.class, NatsArgumentBinder.class, NatsBinderRegistry.class);

    /**
     * The processors that start the consumers and the services.
     */
    private static final List<Class<?>> PROCESSORS = List.of(NatsConsumerAdvice.class, JetStreamPushConsumerAdvice.class, JetStreamConsumerAdvice.class, NatsServiceProcessor.class, KeyValueListenerAdvice.class, ObjectStoreListenerAdvice.class);

    /**
     * The listener beans: a {@link NatsListener}, {@link JetStreamListener}, {@link Subject}, {@link PushConsumer},
     * {@link NatsService} or {@link NatsEndpoint} on the class, or on an executable method.
     */
    private static final Qualifier<Object> LISTENERS = new ListenerQualifier();

    /**
     * The beans the registries are built from: the serializers, the binders, their registries and the clients.
     */
    private static final Qualifier<Object> REGISTERED = new RegisteredQualifier();

    private final BeanContext beanContext;

    /**
     * @param beanContext The context, watched when it can be
     */
    DevelopmentNatsReloader(BeanContext beanContext) {
        this.beanContext = beanContext;
        if (beanContext instanceof WatchableBeanContext watchable) {
            watchable.definitions().qualifier(LISTENERS).watch(new ListenerDefinitionsWatcher());
            // one watch, so that a bean that is several of these, such as a serializer that is a binder too, restarts once
            watchable.definitions().qualifier(REGISTERED).watch(new RegistryDefinitionsWatcher());
            watchable.classChanges().watch(new ClassWatcher());
        }
    }

    private void onClassChange(ClassChangeEvent change) {
        if (change.strategy() == ReloadStrategy.RESTART) {
            // the new context starts its own consumers, and the one it replaces closes these as it stops
            return;
        }
        if (!change.retiredLoaders().isEmpty()) {
            restartConsumers(List.of(), true, List.of(), "a reload retired a classloader");
            return;
        }
        List<String> listeners = new ArrayList<>();
        boolean classesTouchRegistries = collectChangedClasses(change, listeners);
        boolean definitionsTouchRegistries = collectChangedDefinitions(change, listeners);
        boolean registries = classesTouchRegistries || definitionsTouchRegistries;
        // a change that touches none of these needs nothing: a module that recreated a bean a consumer advice
        // received, such as a JSON mapper, destroyed the advice with it, and the context created it again and
        // restarted it
        if (registries || !listeners.isEmpty()) {
            List<Object> registered = registries ? changedRegisteredBeans(change) : List.of();
            restartConsumers(registered, registries, listeners, registries ? "a serializer, a binder or a NATS client changed" : listeners + " changed");
        } else {
            startServices();
        }
    }

    /**
     * Creates the {@link NatsServiceProcessor} again if it was destroyed, by this reloader or with a bean that another
     * module recreated, which starts the services.
     */
    private void startServices() {
        beanContext.findBean(NatsServiceProcessor.class);
    }

    /**
     * The serializers, binders, registries and clients created already that the change touches: their class, or the
     * factory that produces them. Each holds what its constructor or factory method gave it, so the registries built
     * again would receive the same instance, with the state of the code before the change, unless it is recreated.
     *
     * @param change The change
     * @return The beans, in the order the context holds them
     */
    private List<Object> changedRegisteredBeans(ClassChangeEvent change) {
        List<Object> beans = new ArrayList<>();
        for (BeanRegistration<?> registration : beanContext.getActiveBeanRegistrations(REGISTERED)) {
            if (change.affectsDefinition(registration.getBeanDefinition())) {
                add(beans, registration.bean());
            }
        }
        return beans;
    }

    /**
     * Adds the changed classes that are listeners, as the new classloader defines them.
     *
     * @param change The change
     * @param listeners The listener classes, added to
     * @return Whether a changed class is one the registries are built from, or a client
     */
    private static boolean collectChangedClasses(ClassChangeEvent change, List<String> listeners) {
        boolean registries = false;
        for (ClassChange classChange : change.changes()) {
            String className = classChange.className();
            Class<?> type = load(className, change.newLoader());
            if (isListener(type)) {
                listeners.add(className);
            }
            if (isRegisteredOrClient(type)) {
                registries = true;
            }
        }
        return registries;
    }

    /**
     * Adds the listeners among the definitions the change touches, as the beans were when the context was compiled: a
     * change applied in place leaves the definitions as they were.
     *
     * @param change The change
     * @param listeners The listener classes, added to
     * @return Whether a definition the change touches is one the registries are built from, or a client
     */
    private boolean collectChangedDefinitions(ClassChangeEvent change, List<String> listeners) {
        boolean registries = false;
        for (BeanDefinition<?> definition : changedDefinitions(change)) {
            String beanType = definition.getBeanType().getName();
            if (declares(definition, LISTENER_STEREOTYPES) && !listeners.contains(beanType)) {
                listeners.add(beanType);
            }
            if (isRegisteredBean(definition) || declares(definition, CLIENTS)) {
                registries = true;
            }
        }
        return registries;
    }

    private static Class<?> load(String className, ClassLoader loader) {
        try {
            return Class.forName(className, false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            // removed, or not loadable on its own: nothing of the new generation is built from it
            return null;
        }
    }

    private static boolean isListener(Class<?> type) {
        if (type == null) {
            return false;
        }
        if (hasAnnotation(type.getAnnotations(), LISTENER_CLASSES)) {
            return true;
        }
        try {
            // declared methods, of every visibility, through the hierarchy: a listener method need not be public
            for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
                for (Method method : current.getDeclaredMethods()) {
                    if (hasAnnotation(method.getAnnotations(), LISTENER_STEREOTYPES)) {
                        return true;
                    }
                }
            }
        } catch (LinkageError e) {
            // a method signature that does not resolve: the class cannot be a working listener
        }
        return false;
    }

    private static boolean isRegisteredOrClient(Class<?> type) {
        if (type == null) {
            return false;
        }
        for (Class<?> registeredType : REGISTERED_TYPES) {
            if (registeredType.isAssignableFrom(type)) {
                return true;
            }
        }
        return hasAnnotation(type.getAnnotations(), CLIENTS);
    }

    /**
     * Whether one of the annotations is present, or is the stereotype of one that is.
     */
    private static boolean hasAnnotation(Annotation[] annotations, List<Class<? extends Annotation>> wanted) {
        for (Annotation annotation : annotations) {
            Class<? extends Annotation> annotationType = annotation.annotationType();
            for (Class<? extends Annotation> type : wanted) {
                if (annotationType == type || annotationType.isAnnotationPresent(type)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The definitions of the context built from a class of a change applied in place: its bean type or a superclass
     * of it, the factory that declares it, or the class its advice intercepts, as the event tells.
     *
     * @param change The change
     * @return The definitions
     */
    private List<BeanDefinition<?>> changedDefinitions(ClassChangeEvent change) {
        List<BeanDefinition<?>> changed = new ArrayList<>();
        for (BeanDefinition<?> definition : beanContext.getAllBeanDefinitions()) {
            if (change.affectsDefinition(definition)) {
                changed.add(definition);
            }
        }
        return changed;
    }

    /**
     * Whether a definition carries one of the stereotypes, on the class or an executable method.
     *
     * @param definition The definition
     * @param stereotypes The stereotypes
     * @return Whether one is there
     */
    private static boolean declares(BeanDefinition<?> definition, List<Class<? extends Annotation>> stereotypes) {
        try {
            for (Class<? extends Annotation> stereotype : stereotypes) {
                if (definition.getAnnotationMetadata().hasStereotype(stereotype)) {
                    return true;
                }
            }
            for (ExecutableMethod<?, ?> method : definition.getExecutableMethods()) {
                for (Class<? extends Annotation> stereotype : stereotypes) {
                    if (method.getAnnotationMetadata().hasStereotype(stereotype)) {
                        return true;
                    }
                }
            }
            return false;
        } catch (RuntimeException | LinkageError e) {
            // a method that no longer resolves: what it was is unknown, so it counts
            return true;
        }
    }

    /**
     * Whether a bean is one the registries are built from: a serializer, a binder, a registry of them, or a client.
     */
    private static boolean isRegisteredBean(BeanType<?> candidate) {
        Class<?> beanType = candidate.getBeanType();
        for (Class<?> registeredType : REGISTERED_TYPES) {
            if (registeredType.isAssignableFrom(beanType)) {
                return true;
            }
        }
        AnnotationMetadata metadata = candidate.getAnnotationMetadata();
        for (Class<? extends Annotation> client : CLIENTS) {
            if (metadata.hasStereotype(client)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Recreates what changed and the consumer advices, which close every consumer. The context creates each advice
     * again at once and gives it its methods, as at startup, so that it starts the consumers again on top of the new
     * beans. Nothing is created that was not created already, but for the listener beans the advices start.
     *
     * @param registered The serializers, binders and clients whose code changed, recreated before the registries,
     * so that the registries built again receive the new instances
     * @param registries Whether to recreate the serializer and binder registries and the client advices, and the
     * beans that received them
     * @param listeners The listener classes that changed, whose beans are recreated
     * @param reason Why, for the log
     */
    private void restartConsumers(List<Object> registered, boolean registries, List<String> listeners, String reason) {
        if (!(beanContext instanceof WatchableBeanContext context)) {
            return;
        }
        // taken first: recreating one destroys the beans that received it, as the graph records them. The listener
        // beans go first, as an advice starts its consumers again as soon as it is recreated, on the listener beans
        // it finds then; a changed serializer, binder or client goes before the registries that hold it, which it
        // destroys with it; the advices go last, recreated already, and so skipped, when a registry they received was
        List<Object> beans = new ArrayList<>();
        if (!listeners.isEmpty()) {
            addListenerBeans(beans, listeners);
        }
        for (Object bean : registered) {
            add(beans, bean);
        }
        if (registries) {
            addActiveBeans(beans, REGISTRIES);
        }
        addActiveBeans(beans, PROCESSORS);
        if (!beans.isEmpty()) {
            LOG.debug("Restarting the NATS consumers: {}", reason);
            for (Object bean : beans) {
                // false for a bean destroyed with one recreated before it, and for all of them in a context that does
                // not track bean dependencies: they are kept, and the consumers keep running until a restart
                context.recreate(bean);
            }
        }
        startServices();
    }

    /**
     * Takes the listener beans of the changed listener classes.
     *
     * @param beans The beans to recreate, added to
     * @param listeners The listener classes that changed
     */
    private void addListenerBeans(List<Object> beans, List<String> listeners) {
        Set<String> names = new HashSet<>(listeners);
        for (BeanRegistration<?> registration : beanContext.getActiveBeanRegistrations(LISTENERS)) {
            if (names.contains(registration.getBeanDefinition().getBeanType().getName())) {
                add(beans, registration.bean());
            }
        }
    }

    /**
     * Takes the active beans of each of the types, in order.
     *
     * @param beans The beans to recreate, added to
     * @param types The types
     */
    private void addActiveBeans(List<Object> beans, List<Class<?>> types) {
        for (Class<?> type : types) {
            for (BeanRegistration<?> registration : beanContext.getActiveBeanRegistrations(type)) {
                add(beans, registration.bean());
            }
        }
    }

    private static void add(List<Object> beans, Object bean) {
        for (Object taken : beans) {
            if (taken == bean) {
                return;
            }
        }
        beans.add(bean);
    }

    private static List<String> names(BeanDefinitionChange<?> change) {
        List<String> changed = new ArrayList<>();
        for (BeanDefinition<?> definition : change.removed()) {
            changed.add(definition.getBeanType().getName());
        }
        for (BeanDefinition<?> definition : change.added()) {
            changed.add(definition.getBeanType().getName());
        }
        return changed;
    }

    private static boolean ignored(BeanDefinitionChange<?> change) {
        return change.initial() || (change.added().isEmpty() && change.removed().isEmpty());
    }

    /**
     * Restarts the consumers when a listener definition is registered or removed. The first batch is what the
     * consumer advices were given at startup.
     */
    private final class ListenerDefinitionsWatcher implements BeanDefinitionWatcher<Object>, Ordered {
        @Override
        public void onChange(BeanDefinitionChange<Object> change) {
            if (!ignored(change)) {
                restartConsumers(List.of(), false, names(change), "listener definitions changed");
            }
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }

    /**
     * Selects the listener beans, whether the listener stereotype is on the class or only on a method. The class
     * metadata of a bean is read first, which needs nothing loaded. The methods are read only for a bean that requires
     * method processing, as a bean whose methods a consumer advice receives does; that skips the executable methods of
     * every other bean, and the class that holds them. A reference, which has no methods to read, is kept when it
     * requires method processing.
     */
    private static final class ListenerQualifier implements Qualifier<Object> {
        @Override
        public <B extends BeanType<Object>> Stream<B> reduce(Class<Object> beanType, Stream<B> candidates) {
            return candidates.filter(ListenerQualifier::isListenerBean);
        }

        @Override
        public boolean doesQualify(Class<Object> beanType, BeanType<Object> candidate) {
            return isListenerBean(candidate);
        }

        private static boolean isListenerBean(BeanType<?> candidate) {
            if (hasStereotype(candidate.getAnnotationMetadata())) {
                return true;
            }
            if (!candidate.requiresMethodProcessing()) {
                return false;
            }
            if (!(candidate instanceof BeanDefinition<?> definition)) {
                return true;
            }
            for (ExecutableMethod<?, ?> method : definition.getExecutableMethods()) {
                if (hasStereotype(method.getAnnotationMetadata())) {
                    return true;
                }
            }
            return false;
        }

        private static boolean hasStereotype(AnnotationMetadata metadata) {
            for (Class<? extends Annotation> stereotype : LISTENER_STEREOTYPES) {
                if (metadata.hasStereotype(stereotype)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public String toString() {
            return "listeners";
        }
    }

    /**
     * Selects the beans the registries are built from: a serializer, a binder, a registry of them, or a client.
     */
    private static final class RegisteredQualifier implements Qualifier<Object> {
        @Override
        public <B extends BeanType<Object>> Stream<B> reduce(Class<Object> beanType, Stream<B> candidates) {
            return candidates.filter(DevelopmentNatsReloader::isRegisteredBean);
        }

        @Override
        public boolean doesQualify(Class<Object> beanType, BeanType<Object> candidate) {
            return isRegisteredBean(candidate);
        }

        @Override
        public String toString() {
            return "serializers, binders and clients";
        }
    }

    /**
     * Recreates the registries when a serializer, binder, registry or client definition is registered or removed. The
     * first batch is what they were built from.
     */
    private final class RegistryDefinitionsWatcher implements BeanDefinitionWatcher<Object>, Ordered {
        @Override
        public void onChange(BeanDefinitionChange<Object> change) {
            if (!ignored(change)) {
                restartConsumers(List.of(), true, List.of(), names(change) + " registered or removed");
            }
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }

    /**
     * Follows a class change applied in place.
     */
    private final class ClassWatcher implements ClassChangeWatcher, Ordered {
        @Override
        public void onChange(ClassChangeEvent change) {
            onClassChange(change);
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }

}
