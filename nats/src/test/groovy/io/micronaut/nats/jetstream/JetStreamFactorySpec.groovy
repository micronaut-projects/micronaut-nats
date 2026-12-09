/*
 * Copyright 2017-2019 original authors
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
package io.micronaut.nats.jetstream

import io.micronaut.context.ApplicationContext
import io.micronaut.context.exceptions.BeanInstantiationException
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.nats.annotation.NatsConnection
import io.nats.client.JetStream
import io.nats.client.JetStreamManagement
import io.nats.client.Nats
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait

class JetStreamFactorySpec extends AbstractJetstreamTest {

    void "simple factory test"() {
        given:
        ApplicationContext applicationContext = startContext()
        JetStreamManagement jsm = applicationContext.getBean(JetStreamManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))

        expect:
        jsm != null
        applicationContext.getBean(JetStream, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION)) != null
        jsm.getStreamInfo("widgets") != null

        cleanup:
        applicationContext.close()
    }

    void "no creation or update of streams"() {
        given:
        ApplicationContext applicationContext = startContext(["nats.default.jetstream.streams.widgets.createOrUpdate": "false"])
        JetStreamManagement jsm = applicationContext.getBean(JetStreamManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))

        expect:
        jsm != null
        applicationContext.getBean(JetStream, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION)) != null
        !jsm.getStreams().contains("widgets")

        cleanup:
        applicationContext.close()
    }

    void "a connection without JetStream is not opened for the JetStream beans, so an offline server does not affect those of another connection"() {
        given: 'a second connection, without JetStream, to a server that is not running'
        int offlinePort = new ServerSocket(0).withCloseable { it.localPort }
        ApplicationContext applicationContext = startContext(["nats.offline.addresses": ["nats://localhost:${offlinePort}".toString()]])

        expect: 'the beans of the connection with JetStream, the JetStream bean creating the stream'
        applicationContext.getBean(JetStream, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION)) != null
        applicationContext.getBean(JetStreamManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION)).getStreamInfo("widgets") != null

        when: 'the JetStream bean of the connection without JetStream is asked for'
        applicationContext.getBean(JetStream, Qualifiers.byName("offline"))

        then: 'there is none, and its connection was not opened to find out'
        BeanInstantiationException jetStream = thrown()
        jetStream.message.contains("returned null")
        !jetStream.message.contains("Error creating connection")

        when:
        applicationContext.getBean(JetStreamManagement, Qualifiers.byName("offline"))

        then:
        BeanInstantiationException management = thrown()
        management.message.contains("returned null")
        !management.message.contains("Error creating connection")

        cleanup:
        applicationContext.close()
    }

    void "the JetStream beans of a second configuration create its streams on its own server"() {
        given: 'a second server with JetStream, and a stream configured only for it'
        GenericContainer second = new GenericContainer("nats:latest")
                .withCommand("--js")
                .withExposedPorts(4222)
                .waitingFor(Wait.forListeningPort())
        second.start()
        String secondAddress = "nats://localhost:${second.getMappedPort(4222)}".toString()
        ApplicationContext applicationContext = startContext([
                "nats.second.addresses"                          : [secondAddress],
                "nats.second.jetstream.streams.gadgets.storage-type": "Memory",
                "nats.second.jetstream.streams.gadgets.subjects"    : ['gadget.>']
        ])

        when:
        applicationContext.getBean(JetStream, Qualifiers.byName("second"))
        JetStreamManagement defaultManagement = applicationContext.getBean(JetStreamManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))
        def secondConnection = Nats.connect(secondAddress)

        then: 'the stream is on the second server, and the default server has only its own'
        secondConnection.jetStreamManagement().getStreamNames() == ["gadgets"]
        !defaultManagement.getStreamNames().contains("gadgets")
        applicationContext.getBean(JetStreamManagement, Qualifiers.byName("second")).getStreamNames() == ["gadgets"]

        cleanup:
        secondConnection?.close()
        applicationContext?.close()
        second.stop()
    }
}
