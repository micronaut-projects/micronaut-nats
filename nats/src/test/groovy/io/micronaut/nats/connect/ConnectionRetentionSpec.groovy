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
package io.micronaut.nats.connect

import io.micronaut.context.ApplicationContext
import io.micronaut.context.BeanLocator
import io.micronaut.context.annotation.Requires
import io.micronaut.context.annotation.Retain
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.context.event.BeanCreatedEventListener
import io.micronaut.context.event.BeanInitializedEventListener
import io.micronaut.context.event.BeanInitializingEvent
import io.micronaut.context.event.ApplicationEventPublisher
import io.micronaut.core.annotation.Indexed
import io.micronaut.core.value.PropertyResolver
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.scheduling.TaskExecutors
import io.nats.client.Connection
import io.nats.client.ErrorListener
import io.nats.client.JetStream
import io.nats.client.JetStreamManagement
import jakarta.inject.Named
import jakarta.inject.Singleton
import spock.lang.Specification

import java.util.concurrent.ExecutorService

/**
 * Development mode retains a bean across a restart only when what it received, transitively, holds nothing bound to
 * the context: the connection, its factory and configuration, and the consumer executor service the connection
 * dispatches on. The JetStream beans receive a provider of the connection, which they resolve only for a configuration
 * with JetStream, so they are not retained: each generation makes them again over the retained connection. A connection
 * whose configuration an application listener may change is not retained either, as the listener may give it objects
 * of the stopped generation.
 */
class ConnectionRetentionSpec extends Specification {

    void "the connection carries @Retain and receives nothing bound to the context, and the JetStream beans are not retained"() {
        given:
        ApplicationContext context = devContext()

        when:
        List<BeanDefinition<?>> retained = [Connection].collect { context.getBeanDefinition(it) }
        List<BeanDefinition<?>> jetStream = [JetStream, JetStreamManagement].collect { context.getBeanDefinition(it) }
        List<BeanDefinition<?>> closure = retained + [
                context.getBeanDefinition(NatsConnectionFactory),
                context.getBeanDefinition(NatsConnectionFactoryConfig),
                context.getBeanDefinition(ExecutorService, Qualifiers.byName(TaskExecutors.MESSAGE_CONSUMER)),
        ]

        then:
        retained.every { it.getAnnotationMetadata().getDeclaredMetadata().stringValues(Retain, "invalidatedBy") as List == ['nats', 'micronaut.executors.consumer'] }
        jetStream.every { !it.getAnnotationMetadata().getDeclaredMetadata().hasAnnotation(Retain) }
        closure.every { BeanDefinition<?> definition ->
            !definition.isProxy() && definition.requiredComponents.every { Class<?> type ->
                !BeanLocator.isAssignableFrom(type)
                        && !PropertyResolver.isAssignableFrom(type)
                        && !ApplicationEventPublisher.isAssignableFrom(type)
            }
        }
        // the factory of the executor service, which the retained connection holds with it
        context.getBeanDefinition(io.micronaut.scheduling.executor.ExecutorFactory).requiredComponents.every { !BeanLocator.isAssignableFrom(it) }

        cleanup:
        context.close()
    }

    void "in development mode, the connection is built without retention when an application listener or bean may change its configuration"() {
        given:
        ApplicationContext context = devContext(['spec.customiser': customiser])

        expect:
        !retained(context)

        cleanup:
        context.close()

        where:
        customiser << ['config', 'object', 'raw', 'initialized', 'bean']
    }

    void "a listener of another type or connection does not keep the connection from being retained"() {
        given:
        ApplicationContext context = devContext(['spec.customiser': customiser])

        expect:
        retained(context)

        cleanup:
        context.close()

        where:
        customiser << ['other', 'unconfigured', 'indexed']
    }

    void "outside development mode the connection is built without retention"() {
        given:
        ApplicationContext context = ApplicationContext.run(['nats.default.addresses': ['nats://localhost:4222']])

        expect:
        !retained(context)

        cleanup:
        context.close()
    }

    private static ApplicationContext devContext(Map<String, Object> extra = [:]) {
        return ApplicationContext.run([
                'micronaut.dev.enabled'                        : true,
                'nats.default.addresses'                       : ['nats://localhost:4222'],
                'nats.default.jetstream.streams.events.subjects': ['events.>'],
        ] + extra)
    }

    private static boolean retained(ApplicationContext context) {
        return context.getBeanDefinition(Connection).getAnnotationMetadata().getDeclaredMetadata().hasAnnotation(Retain)
    }

    @Singleton
    @Requires(property = 'spec.customiser', value = 'config')
    static class ConfigCustomiser implements BeanCreatedEventListener<NatsConnectionFactoryConfig> {
        @Override
        NatsConnectionFactoryConfig onCreated(BeanCreatedEvent<NatsConnectionFactoryConfig> event) {
            return event.bean
        }
    }

    @Singleton
    @Requires(property = 'spec.customiser', value = 'object')
    static class ObjectCustomiser implements BeanCreatedEventListener<Object> {
        @Override
        Object onCreated(BeanCreatedEvent<Object> event) {
            return event.bean
        }
    }

    @Singleton
    @Requires(property = 'spec.customiser', value = 'raw')
    static class RawCustomiser implements BeanCreatedEventListener {
        @Override
        Object onCreated(BeanCreatedEvent event) {
            return event.bean
        }
    }

    @Singleton
    @Requires(property = 'spec.customiser', value = 'initialized')
    static class InitializedCustomiser implements BeanInitializedEventListener<NatsConnectionFactoryConfig> {
        @Override
        NatsConnectionFactoryConfig onInitialized(BeanInitializingEvent<NatsConnectionFactoryConfig> event) {
            return event.bean
        }
    }

    @Singleton
    @Requires(property = 'spec.customiser', value = 'bean')
    static class RegisteredErrorListener implements ErrorListener {
    }

    @Singleton
    @Named('unconfigured')
    @Requires(property = 'spec.customiser', value = 'unconfigured')
    static class ListenerOfAnotherConnection implements ErrorListener {
    }

    @Singleton
    @Indexed(ErrorListener)
    @Requires(property = 'spec.customiser', value = 'indexed')
    static class IndexedOnly {
    }

    @Singleton
    @Requires(property = 'spec.customiser', value = 'other')
    static class OtherListener implements BeanCreatedEventListener<StringBuilder> {
        @Override
        StringBuilder onCreated(BeanCreatedEvent<StringBuilder> event) {
            return event.bean
        }
    }
}
