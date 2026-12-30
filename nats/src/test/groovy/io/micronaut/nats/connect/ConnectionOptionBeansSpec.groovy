package io.micronaut.nats.connect

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.EachBean
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Parameter
import io.micronaut.context.annotation.Primary
import io.micronaut.context.annotation.Requires
import io.micronaut.context.exceptions.ConfigurationException
import io.micronaut.context.exceptions.NonUniqueBeanException
import io.micronaut.core.annotation.Order
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.nats.AbstractNatsTest
import io.nats.client.AuthHandler
import io.nats.client.Connection
import io.nats.client.ConnectionListener
import io.nats.client.ErrorListener
import io.nats.client.NKey
import io.nats.client.Options
import io.nats.client.ReadListener
import io.nats.client.ReconnectDelayHandler
import io.nats.client.ServerPool
import io.nats.client.impl.NatsServerPool
import io.nats.client.impl.SSLContextFactory
import io.nats.client.impl.SSLContextFactoryProperties
import jakarta.inject.Named
import jakarta.inject.Singleton
import spock.util.concurrent.PollingConditions

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Supplier

import javax.net.ssl.SSLContext

class ConnectionOptionBeansSpec extends AbstractNatsTest {

    void "beans are registered with the connections they apply to"() {
        given:
        ApplicationContext context = startContext([
                "nats.other.addresses"     : ["nats://localhost:${natsContainer.getMappedPort(4222)}"],
                "nats.other.token-supplier": "nats-token",
        ])
        Received received = context.getBean(Received)

        when:
        Options main = context.getBean(Connection).options
        Options other = context.getBean(Connection, Qualifiers.byName("other")).options

        then: "every connection listener that applies is called, although the first one fails"
        new PollingConditions(timeout: 5).eventually {
            assert received.names.count("all") == 2
            assert received.names.count("other") == 1
        }

        and: "a named bean is preferred to one without a name"
        main.reconnectDelayHandler.getWaitTime(1) == Duration.ofSeconds(1)
        other.reconnectDelayHandler.getWaitTime(1) == Duration.ofSeconds(2)

        and: "a bean made for each connection applies to its own"
        main.readListener.name == "default"
        other.readListener.name == "other"

        and: "a single listener is registered as it is"
        main.errorListener.is(context.getBean(ErrorListener))

        and: "only the configured supplier supplies the token"
        main.tokenChars == null
        new String(other.tokenChars) == "secret"

        cleanup:
        context.close()
    }

    void "configured authentication and tls are preferred to beans"() {
        given:
        NKey nkey = NKey.createUser(null)
        ApplicationContext context = ApplicationContext.run([
                "spec.name"                    : "ConnectionOptionBeansSpec.security",
                "nats.default.addresses"       : ["nats://localhost:4222"],
                "nats.url.addresses"           : ["nats://user:pass@localhost:4222"],
                "nats.supplier.addresses"      : ["nats://localhost:4222"],
                "nats.supplier.token-supplier" : "nats-token",
                "nats.nkey.addresses"          : ["nats://localhost:4222"],
                "nats.nkey.nkey-seed"          : new String(nkey.seed),
                "nats.nkey.jwt"                : "a.b.c",
                "nats.nkey.tls.trust-store-type": "PKIX",
        ], "test")

        when:
        Options beans = optionsOf(context, "default")
        Options configured = optionsOf(context, "nkey")
        Options url = optionsOf(context, "url")
        Options supplier = optionsOf(context, "supplier")

        then:
        beans.authHandler.is(context.getBean(AuthHandler))
        beans.sslContext.is(context.getBean(TestSslContextFactory).sslContext)
        new String(configured.authHandler.ID) == new String(nkey.publicKey)
        new String(configured.authHandler.JWT) == "a.b.c"
        !configured.sslContext.is(context.getBean(TestSslContextFactory).sslContext)
        url.authHandler == null

        and: "a configured token supplier is used instead of an authentication handler"
        new String(supplier.tokenChars) == "secret"
        supplier.authHandler == null

        cleanup:
        context.close()
    }

    void "a token supplier set on the builder is preferred to beans and not called before connecting"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                "spec.name"             : "ConnectionOptionBeansSpec.security",
                "nats.default.addresses": ["nats://localhost:4222"],
        ], "test")
        int calls = 0
        context.getBean(NatsConnectionFactoryConfig).builder.tokenSupplier({ calls++; "once".toCharArray() } as Supplier<char[]>)

        when:
        Options options = optionsOf(context, "default")

        then:
        calls == 0
        options.authHandler == null
        new String(options.tokenChars) == "once"

        cleanup:
        context.close()
    }

    void "a token in the properties of the builder is preferred to a configured token supplier"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                "spec.name"                  : "ConnectionOptionBeansSpec.security",
                "nats.default.addresses"     : ["nats://localhost:4222"],
                "nats.default.token-supplier": "nats-token",
        ], "test")
        context.getBean(NatsConnectionFactoryConfig).builder.properties(properties)

        when:
        Options options = optionsOf(context, "default")

        then:
        new String(options.tokenChars) == "from-properties"

        cleanup:
        context.close()

        where:
        properties << [
                propertiesOf("io.nats.client.token", "from-properties"),
                propertiesOf("token", "from-properties"),
                propertiesOf("token.supplier", PropertiesToken.name),
                new Properties(propertiesOf("io.nats.client.token", "from-properties")),
        ]
    }

    void "a configured token supplier supplies the servers whose URL holds no token"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                "spec.name"                  : "ConnectionOptionBeansSpec.security",
                "nats.default.addresses"     : ["nats://primary-token@primary:4222", "nats://secondary:4222"],
                "nats.default.token-supplier": "nats-token",
        ], "test")

        when:
        Options options = optionsOf(context, "default")
        List<String> connects = options.natsServerUris.collect {
            options.buildProtocolConnectOptionsString(it, true, null).toString()
        }

        then:
        connects[0].contains('"auth_token":"primary-token"')
        connects[1].contains('"auth_token":"secret"')

        cleanup:
        context.close()
    }

    void "a configured token supplier is rejected next to a user and password in a server URL"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                "spec.name"                  : "ConnectionOptionBeansSpec.security",
                "nats.default.addresses"     : ["nats://localhost:4222", "nats://user:pass@localhost:4223"],
                "nats.default.token-supplier": "nats-token",
        ], "test")

        when:
        optionsOf(context, "default")

        then:
        ConfigurationException e = thrown()
        e.message.contains("user and password")
        !e.message.contains("user:pass")

        cleanup:
        context.close()
    }

    void "an authentication handler is not registered with an options builder of a replacing configuration"() {
        given:
        ApplicationContext context = ApplicationContext.run(["spec.name": "ConnectionOptionBeansSpec.security"], "test")
        NatsConnectionFactoryConfig config = replacingConfig { new Options.Builder().token("own".toCharArray()) }
        config.tokenSupplier = null

        when:
        Options options = optionsOf(context, config)

        then:
        options.authHandler == null
        new String(options.tokenChars) == "own"

        cleanup:
        context.close()
    }

    void "a token that a replacing configuration sets is preferred to a configured token supplier"() {
        given:
        ApplicationContext context = ApplicationContext.run(["spec.name": "ConnectionOptionBeansSpec.security"], "test")
        int calls = 0
        Supplier<char[]> programmatic = { calls++; "programmatic".toCharArray() } as Supplier<char[]>
        NatsConnectionFactoryConfig config = replacingConfig { Options.Builder builder -> builder.tokenSupplier(programmatic) }

        when:
        Options options = optionsOf(context, config)

        then:
        calls == 0
        new String(options.tokenChars) == "programmatic"

        cleanup:
        context.close()
    }

    void "a configured token supplier is rejected for an options builder of a replacing configuration"() {
        given:
        ApplicationContext context = ApplicationContext.run(["spec.name": "ConnectionOptionBeansSpec.security"], "test")
        NatsConnectionFactoryConfig config = replacingConfig { new Options.Builder().token("own".toCharArray()) }

        when:
        optionsOf(context, config)

        then:
        ConfigurationException e = thrown()
        e.message.contains("token-supplier")

        cleanup:
        context.close()
    }

    void "of several token suppliers with the configured name the primary one is used"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                "spec.name"                  : "ConnectionOptionBeansSpec.suppliers",
                "primary-supplier"           : primary,
                "nats.default.addresses"     : ["nats://localhost:4222"],
                "nats.default.token-supplier": "nats-token",
        ], "test")

        when:
        String token = null
        Throwable failure = null
        try {
            token = new String(optionsOf(context, "default").tokenChars)
        } catch (NonUniqueBeanException e) {
            failure = e
        }

        then:
        token == expected
        (failure == null) == primary

        cleanup:
        context.close()

        where:
        primary | expected
        true    | "primary"
        false   | null
    }

    void "connections do not share a server pool"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                "spec.name"             : "ConnectionOptionBeansSpec.pool",
                "nats.default.addresses": ["nats://localhost:4222"],
        ] + others, "test")

        when:
        Throwable failure = null
        Options options = null
        try {
            options = optionsOf(context, "default")
        } catch (ConfigurationException e) {
            failure = e
        }

        then:
        (failure != null) == shared
        shared || options.serverPool.is(context.getBean(ServerPool))

        cleanup:
        context.close()

        where:
        others                                               | shared
        [:]                                                  | false
        ["nats.other.addresses": ["nats://localhost:4223"]] | true
    }

    void "a composite listener passes on every callback, also when a listener fails"() {
        given:
        List<String> called = []
        def recorder = { boolean fails ->
            Proxy.newProxyInstance(type.classLoader, [type] as Class[], { proxy, method, args ->
                if (method.name == "getClass" || method.name == "toString" || method.name == "hashCode") {
                    return method.name == "hashCode" ? 1 : "listener"
                }
                called << method.name
                if (fails) {
                    throw new IllegalStateException("expected")
                }
                return null
            } as InvocationHandler)
        }
        def composite = compositeType.getDeclaredConstructor(List).newInstance([recorder(true), recorder(false)])
        List<Method> callbacks = type.methods.findAll { it.returnType == void.class }

        when:
        callbacks.each { Method callback ->
            callback.invoke(composite, callback.parameterTypes.collect { it == long.class ? 0L : null } as Object[])
        }

        then:
        callbacks.size() > 1
        called == callbacks.collectMany { [it.name, it.name] }

        where:
        type               | compositeType
        ConnectionListener | CompositeConnectionListener
        ErrorListener      | CompositeErrorListener
        ReadListener       | CompositeReadListener
    }

    private static Options optionsOf(ApplicationContext context, String name) {
        return optionsOf(context, context.getBean(NatsConnectionFactoryConfig, Qualifiers.byName(name)))
    }

    private static Options optionsOf(ApplicationContext context, NatsConnectionFactoryConfig config) {
        Options.Builder builder = config.toOptionsBuilder()
        new ConnectionOptionBeans(context, config).applyTo(builder)
        return builder.build()
    }

    private static NatsConnectionFactoryConfig replacingConfig(Closure<Options.Builder> customizer) {
        NatsConnectionFactoryConfig config = new NatsConnectionFactoryConfig("default") {
            @Override
            Options.Builder toOptionsBuilder() {
                return customizer(super.toOptionsBuilder())
            }
        }
        config.addresses = ["nats://localhost:4222"]
        config.tokenSupplier = "nats-token"
        return config
    }

    private static Properties propertiesOf(String key, String value) {
        Properties properties = new Properties()
        properties.setProperty(key, value)
        return properties
    }

    @Singleton
    @Requires(property = "spec.name", value = "ConnectionOptionBeansSpec")
    static class Received {
        final List<String> names = new CopyOnWriteArrayList<>()
    }

    @Factory
    @Requires(property = "spec.name", value = "ConnectionOptionBeansSpec")
    static class Beans {

        @Singleton
        @Order(-1)
        ConnectionListener failing() {
            return { Connection connection, ConnectionListener.Events type -> throw new IllegalStateException("expected") } as ConnectionListener
        }

        @Singleton
        ConnectionListener all(Received received) {
            return new Recorder(received: received, name: "all")
        }

        @Singleton
        @Named("other")
        ConnectionListener other(Received received) {
            return new Recorder(received: received, name: "other")
        }

        @EachBean(NatsConnectionFactoryConfig)
        ReadListener readListener(@Parameter String name) {
            return new NamedReadListener(name: name)
        }

        @Singleton
        ErrorListener errorListener() {
            return new ErrorListener() { }
        }

        @Singleton
        ReconnectDelayHandler delay() {
            return new Delay(seconds: 1)
        }

        @Singleton
        @Named("other")
        ReconnectDelayHandler otherDelay() {
            return new Delay(seconds: 2)
        }

        @Singleton
        Supplier<char[]> unrelatedSecret() {
            return new Token(token: "unrelated")
        }

        @Singleton
        @Named("default")
        Supplier<char[]> secretOfTheSameName() {
            return new Token(token: "unrelated")
        }

        @Singleton
        @Named("nats-token")
        Supplier<char[]> token() {
            return new Token(token: "secret")
        }
    }

    static class Recorder implements ConnectionListener {
        Received received
        String name

        @Override
        void connectionEvent(Connection connection, ConnectionListener.Events type) {
            if (type == ConnectionListener.Events.CONNECTED) {
                received.names.add(name)
            }
        }
    }

    static class NamedReadListener implements ReadListener {
        String name
    }

    static class Delay implements ReconnectDelayHandler {
        long seconds

        @Override
        Duration getWaitTime(long totalTries) {
            return Duration.ofSeconds(seconds)
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "ConnectionOptionBeansSpec.pool")
    static class TestServerPool extends NatsServerPool {
    }

    @Singleton
    @Named("nats-token")
    @Requires(property = "spec.name", value = "ConnectionOptionBeansSpec.security")
    static class NamedToken extends Token {
        NamedToken() {
            token = "secret"
        }
    }

    static class PropertiesToken extends Token {
        PropertiesToken() {
            token = "from-properties"
        }
    }

    @Factory
    @Requires(property = "spec.name", value = "ConnectionOptionBeansSpec.suppliers")
    static class Suppliers {

        @Singleton
        @Named("nats-token")
        Supplier<char[]> first() {
            return new Token(token: "first")
        }

        @Singleton
        @Primary
        @Named("nats-token")
        @Requires(property = "primary-supplier", value = "true")
        Supplier<char[]> primary() {
            return new Token(token: "primary")
        }

        @Singleton
        @Named("nats-token")
        Supplier<char[]> last() {
            return new Token(token: "last")
        }
    }

    static class Token implements Supplier<char[]> {
        String token

        @Override
        char[] get() {
            return token.toCharArray()
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "ConnectionOptionBeansSpec.security")
    static class TestAuthHandler implements AuthHandler {
        @Override
        byte[] sign(byte[] nonce) {
            return new byte[0]
        }

        @Override
        char[] getID() {
            return new char[0]
        }

        @Override
        char[] getJWT() {
            return new char[0]
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "ConnectionOptionBeansSpec.security")
    static class TestSslContextFactory implements SSLContextFactory {
        final SSLContext sslContext = SSLContext.getInstance("TLS")

        @Override
        SSLContext createSSLContext(SSLContextFactoryProperties properties) {
            return sslContext
        }
    }
}
