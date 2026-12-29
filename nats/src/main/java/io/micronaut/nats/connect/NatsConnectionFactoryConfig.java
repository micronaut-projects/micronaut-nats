/*
 * Copyright 2017-2020 original authors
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

import io.micronaut.context.annotation.ConfigurationBuilder;
import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.context.annotation.EachProperty;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import org.jspecify.annotations.Nullable;
import io.nats.client.JetStreamOptions;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.DeliverPolicy;
import io.nats.client.api.PriorityPolicy;
import io.nats.client.api.ReplayPolicy;
import io.nats.service.Service;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static io.nats.client.Options.Builder;
import static io.nats.client.Options.DEFAULT_INBOX_PREFIX;
import static io.nats.client.Options.DEFAULT_MAX_RECONNECT;
import static io.nats.client.Options.DEFAULT_PING_INTERVAL;
import static io.nats.client.Options.DEFAULT_RECONNECT_BUF_SIZE;
import static io.nats.client.Options.DEFAULT_RECONNECT_WAIT;
import static io.nats.client.Options.DEFAULT_SSL_PROTOCOL;
import static io.nats.client.Options.DEFAULT_URL;

/**
 * Base class for nats to be configured.
 *
 * @author jgrimm
 * @since 1.0.0
 */
@Requires(property = NatsConnectionFactoryConfig.PREFIX)
@EachProperty(value = NatsConnectionFactoryConfig.PREFIX, primary = "default")
public class NatsConnectionFactoryConfig {

    public static final String PREFIX = "nats";

    private final String name;

    private List<String> addresses = Collections.singletonList(DEFAULT_URL);

    private int maxReconnect = DEFAULT_MAX_RECONNECT;

    private Duration reconnectWait = DEFAULT_RECONNECT_WAIT;

    private Duration connectionTimeout = Options.DEFAULT_CONNECTION_TIMEOUT;

    private Duration pingInterval = DEFAULT_PING_INTERVAL;

    private Duration socketWriteTimeout = Options.DEFAULT_SOCKET_WRITE_TIMEOUT;

    private long reconnectBufferSize = DEFAULT_RECONNECT_BUF_SIZE;

    private String inboxPrefix = DEFAULT_INBOX_PREFIX;

    private boolean noEcho;

    private boolean utf8Support;

    private String username;

    private String password;

    private String token;

    private String credentials;

    private TLS tls;

    @Nullable
    private JetStreamConfiguration jetstream;

    @Nullable
    private Duration requestTimeout;

    private String servicePrefix = Service.RESERVED_SERVICE_PREFIX_TOKEN;

    private DiscoveryConfiguration discovery = new DiscoveryConfiguration();

    /**
     * Further connection options of {@link Options.Builder}. Options which are covered by the explicit properties of
     * this class, or which require a runtime object (executors, listeners, handlers, factories), are excluded.
     */
    @ConfigurationBuilder(prefixes = "", allowZeroArgs = true, excludes = {
        // covered by explicit properties
        "server", "servers", "connectionName", "maxReconnects", "reconnectWait", "connectionTimeout", "pingInterval",
        "reconnectBufferSize", "inboxPrefix", "socketWriteTimeout", "noEcho", "supportUTF8Subjects", "token", "tokenSupplier", "userInfo",
        "authHandler", "credentialPath", "sslContext", "sslContextFactory", "secure", "opentls",
        "keystorePath", "keystorePassword", "truststorePath", "truststorePassword", "tlsAlgorithm",
        // runtime objects
        "properties", "executor", "callbackExecutor", "connectExecutor", "readerExecutor", "writerExecutor",
        "scheduledExecutor", "callbackThreadFactory", "connectThreadFactory", "readerThreadFactory",
        "writerThreadFactory", "connectionListener", "errorListener", "readListener", "statisticsCollector",
        "timeTraceLogger", "dispatcherFactory", "serverPool", "proxy", "reconnectDelayHandler",
        "httpRequestInterceptor", "httpRequestInterceptors", "build"})
    private Builder builder = new Builder();

    /**
     * Default constructor.
     *
     * @param name The name of the configuration
     */
    public NatsConnectionFactoryConfig(@Parameter String name) {
        this.name = name;
    }

    /**
     * @return The name qualifier
     */
    public String getName() {
        return name;
    }

    /**
     * @return An optional list of addresses
     */
    public Optional<List<String>> getAddresses() {
        return Optional.ofNullable(addresses);
    }

    /**
     * @param addresses The list of addresses
     */
    public void setAddresses(@Nullable List<String> addresses) {
        this.addresses = addresses;
    }

    /**
     * @return the username for the connection
     */
    public Optional<String> getUsername() {
        return Optional.ofNullable(username);
    }

    /**
     * @return the password for the connection
     */
    public Optional<String> getPassword() {
        return Optional.ofNullable(password);
    }

    /**
     * @return the token for the connection
     */
    public Optional<String> getToken() {
        return Optional.ofNullable(token);
    }

    /**
     * @return the max reconnection tries
     */
    public int getMaxReconnect() {
        return maxReconnect;
    }

    /**
     * @return time to wait between reconnect attempts
     */
    public Duration getReconnectWait() {
        return reconnectWait;
    }

    /**
     * @return maximum time for initial connection
     */
    public Duration getConnectionTimeout() {
        return connectionTimeout;
    }

    /**
     * @return time between ping intervals
     */
    public Duration getPingInterval() {
        return pingInterval;
    }

    /**
     * @return how long {@code @NatsClient} and {@code @NatsServiceClient} methods wait for a reply, or {@code null} to
     * leave it to jnats
     * @since 5.2.0
     */
    public @Nullable Duration getRequestTimeout() {
        return requestTimeout;
    }

    /**
     * @param requestTimeout how long {@code @NatsClient} and {@code @NatsServiceClient} methods wait for a reply,
     *                       unless they or their type have a {@code @RequestTimeout}. It has to be positive. Without it,
     *                       jnats cancels a request that is still waiting at its request cleanup interval.
     * @since 5.2.0
     */
    public void setRequestTimeout(@Nullable Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /**
     * @return the subject prefix of the discovery of the NATS services
     * @since 5.2.0
     */
    public String getServicePrefix() {
        return servicePrefix;
    }

    /**
     * @param servicePrefix the subject prefix under which the {@code @NatsService} beans answer the discovery requests,
     *                      {@code $SRV} by default. Clients have to ask with the same prefix, and the subject of an
     *                      endpoint can not be under it.
     * @since 5.2.0
     */
    public void setServicePrefix(String servicePrefix) {
        this.servicePrefix = servicePrefix;
    }

    /**
     * @return size of the buffer, in bytes, used to store publish messages during reconnect
     */
    public long getReconnectBufferSize() {
        return reconnectBufferSize;
    }

    /**
     * @return prefix to use for request/reply inboxes
     */
    public String getInboxPrefix() {
        return inboxPrefix;
    }

    /**
     * @return whether or not to block echo messages, messages that were sent by this connection
     */
    public boolean isNoEcho() {
        return noEcho;
    }

    /**
     * @return whether or not the client should support for UTF8 subject names
     */
    public boolean isUtf8Support() {
        return utf8Support;
    }

    /**
     * @return path to the credentials file to use for authentication with an account enabled server
     */
    public String getCredentials() {
        return credentials;
    }

    /**
     * @param username the username
     */
    public void setUsername(@Nullable String username) {
        this.username = username;
    }

    /**
     * @param password the password
     */
    public void setPassword(@Nullable String password) {
        this.password = password;
    }

    /**
     * @param token the token
     */
    public void setToken(String token) {
        this.token = token;
    }

    /**
     * @param maxReconnect times to try reconnect
     */
    public void setMaxReconnect(int maxReconnect) {
        this.maxReconnect = maxReconnect;
    }

    /**
     * @param reconnectWait time to wait
     */
    public void setReconnectWait(Duration reconnectWait) {
        this.reconnectWait = reconnectWait;
    }

    /**
     * @param connectionTimeout maximumTime for inital connection
     */
    public void setConnectionTimeout(Duration connectionTimeout) {
        this.connectionTimeout = connectionTimeout;
    }

    /**
     * @param pingInterval time between server pings
     */
    public void setPingInterval(Duration pingInterval) {
        this.pingInterval = pingInterval;
    }

    /**
     * @param socketWriteTimeout the timeout for writing to the socket
     * @since 5.2.0
     */
    public void setSocketWriteTimeout(Duration socketWriteTimeout) {
        this.socketWriteTimeout = socketWriteTimeout;
    }

    /**
     * @param reconnectBufferSize size of the buffer, in bytes, used to store publish messages during reconnect
     */
    public void setReconnectBufferSize(long reconnectBufferSize) {
        this.reconnectBufferSize = reconnectBufferSize;
    }

    /**
     * @param inboxPrefix custom prefix for request/reply inboxes
     */
    public void setInboxPrefix(String inboxPrefix) {
        this.inboxPrefix = inboxPrefix;
    }

    /**
     * @param noEcho enable or disable echo messages, messages that are sent by this connection back to this connection
     */
    public void setNoEcho(boolean noEcho) {
        this.noEcho = noEcho;
    }

    /**
     * @param utf8Support whether or not the client should support for UTF8 subject names
     */
    public void setUtf8Support(boolean utf8Support) {
        this.utf8Support = utf8Support;
    }

    /**
     * @param credentials path to the credentials file to use for authentication with an account enabled server
     */
    public void setCredentials(String credentials) {
        this.credentials = credentials;
    }

    /**
     * @param tls The tls configuration
     */
    public void setTls(NatsConnectionFactoryConfig.@Nullable TLS tls) {
        this.tls = tls;
    }

    /**
     * Every call returns a new builder, containing the explicit properties of this configuration as well as the
     * further options configured on {@link #getBuilder()}.
     *
     * @return NATS options builder based on this set of properties, useful if other settings are required before
     * connect is called
     * @throws IOException              if there is a problem reading a file or setting up the SSL context
     * @throws GeneralSecurityException if there is a problem setting up the SSL context
     */
    public Builder toOptionsBuilder() throws IOException, GeneralSecurityException {
        Builder builder = this.builder;

        builder = builder.servers(this.addresses.toArray(new String[0]));
        builder = builder.maxReconnects(this.maxReconnect);
        builder = builder.reconnectWait(this.reconnectWait);
        builder = builder.connectionTimeout(this.connectionTimeout);
        builder = builder.connectionName(this.name);
        builder = builder.pingInterval(this.pingInterval);
        builder = builder.socketWriteTimeout(this.socketWriteTimeout);
        builder = builder.reconnectBufferSize(this.reconnectBufferSize);
        builder = builder.inboxPrefix(this.inboxPrefix);

        if (this.noEcho) {
            builder = builder.noEcho();
        }

        if (this.utf8Support) {
            builder = builder.supportUTF8Subjects();
        }

        if (this.credentials != null && !this.credentials.isEmpty()) {
            builder = builder.authHandler(Nats.credentials(this.credentials));
        } else if (this.token != null && !this.token.isEmpty()) {
            builder = builder.token(this.token.toCharArray());
        } else if (this.username != null && !this.username.isEmpty()) {
            builder = builder.userInfo(this.username, this.password);
        }

        if (this.tls != null) {
            builder.sslContext(this.tls.createTlsContext());
        }

        // return an independent builder, so changes of the caller do not leak into this configuration
        return new Builder(builder.build());
    }

    /**
     * get the options builder holding the further configured connection options. Use
     * {@link #toOptionsBuilder()} to obtain the complete options for a connection.
     *
     * @return the options builder
     * @since 5.2.0
     */
    public Builder getBuilder() {
        return builder;
    }

    /**
     * get the optional jetstream configuration.
     *
     * @return the jetstream configuration
     */
    @Nullable
    public JetStreamConfiguration getJetstream() {
        return jetstream;
    }

    /**
     * @param jetstream the jestream configuration
     */
    @ConfigurationProperties("jetstream")
    public void setJetstream(@Nullable JetStreamConfiguration jetstream) {
        this.jetstream = jetstream;
    }

    /**
     * @return how the NATS services of this connection are discovered
     * @since 5.2.0
     */
    public DiscoveryConfiguration getDiscovery() {
        return discovery;
    }

    /**
     * @param discovery how the NATS services of this connection are discovered, {@code null} for the defaults
     * @since 5.2.0
     */
    @ConfigurationProperties("discovery")
    public void setDiscovery(@Nullable DiscoveryConfiguration discovery) {
        this.discovery = discovery != null ? discovery : new DiscoveryConfiguration();
    }

    /**
     * How the NATS services of a connection are discovered.
     *
     * @since 5.2.0
     */
    @ConfigurationProperties("discovery")
    public static class DiscoveryConfiguration {

        private Duration maxWait = Duration.ofSeconds(1);

        private int maxResults = 100;

        /**
         * @return how long a discovery request waits for the replies, 1s by default
         */
        public Duration getMaxWait() {
            return maxWait;
        }

        /**
         * @param maxWait how long a discovery request waits for the replies, {@code 1s} by default. It has to be at
         *                least one millisecond.
         */
        public void setMaxWait(Duration maxWait) {
            if (maxWait.toMillis() < 1) {
                throw new ConfigurationException("The discovery max-wait has to be at least 1ms, not " + maxWait);
            }
            this.maxWait = maxWait;
        }

        /**
         * @return the number of replies after which a discovery request no longer waits, 100 by default
         */
        public int getMaxResults() {
            return maxResults;
        }

        /**
         * @param maxResults the number of replies after which a discovery request no longer waits, {@code 100} by
         *                   default. It has to be positive.
         */
        public void setMaxResults(int maxResults) {
            if (maxResults < 1) {
                throw new ConfigurationException("The discovery max-results has to be positive, not " + maxResults);
            }
            this.maxResults = maxResults;
        }
    }

    /**
     * TLS Configuration.
     */
    @ConfigurationProperties("tls")
    public static class TLS {

        private String trustStorePath;

        private String trustStorePassword;

        private String trustStoreType;

        private String certificatePath;

        private String keyStorePath;

        private String keyStorePassword;

        private String keyStoreType;

        /**
         * @param trustStorePath file path for the trust store
         */
        public void setTrustStorePath(String trustStorePath) {
            this.trustStorePath = trustStorePath;
        }

        /**
         * @param trustStorePassword used to unlock the trust store
         */
        public void setTrustStorePassword(String trustStorePassword) {
            this.trustStorePassword = trustStorePassword;
        }

        /**
         * @param trustStoreType generally the default, but available for special trust store
         *                       formats/types
         */
        public void setTrustStoreType(@Nullable String trustStoreType) {
            this.trustStoreType = trustStoreType;
        }

        /**
         * @param certificatePath the path to the certificate
         */
        public void setCertificatePath(String certificatePath) {
            this.certificatePath = certificatePath;
        }

        /**
         * @return file path for the trust store
         */
        public String getTrustStorePath() {
            return this.trustStorePath;
        }

        /**
         * @return password used to unlock the trust store
         */
        public String getTrustStorePassword() {
            return this.trustStorePassword;
        }

        /**
         * @return type of keystore to use for connections
         */
        public String getTrustStoreType() {
            return this.trustStoreType;
        }

        /**
         * @return the certificate path
         */
        public String getCertificatePath() {
            return certificatePath;
        }

        /**
         * @param keyStorePath file path for the key store holding the client certificate and key (mutual TLS)
         * @since 5.2.0
         */
        public void setKeyStorePath(@Nullable String keyStorePath) {
            this.keyStorePath = keyStorePath;
        }

        /**
         * @param keyStorePassword used to unlock the key store and its key
         * @since 5.2.0
         */
        public void setKeyStorePassword(@Nullable String keyStorePassword) {
            this.keyStorePassword = keyStorePassword;
        }

        /**
         * @param keyStoreType the type of the key store, defaults to {@link KeyStore#getDefaultType()}
         * @since 5.2.0
         */
        public void setKeyStoreType(@Nullable String keyStoreType) {
            this.keyStoreType = keyStoreType;
        }

        private SSLContext createTlsContext() throws IOException, GeneralSecurityException {
            SSLContext ctx = SSLContext.getInstance(DEFAULT_SSL_PROTOCOL);

            TrustManagerFactory factory = TrustManagerFactory.getInstance(Optional.ofNullable(trustStoreType)
                .orElse("SunX509"));
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            if (trustStorePath != null && !trustStorePath.isEmpty()) {
                try (BufferedInputStream in = new BufferedInputStream(Files.newInputStream(Paths.get(trustStorePath)))) {
                    ks.load(in, Optional.ofNullable(trustStorePassword)
                        .map(String::toCharArray)
                        .orElse(new char[0]));
                }
            } else {
                ks.load(null);
            }
            if (certificatePath != null && !certificatePath.isEmpty()) {
                try (BufferedInputStream in = new BufferedInputStream(Files.newInputStream(Paths.get(certificatePath)))) {
                    CertificateFactory cf = CertificateFactory.getInstance("X.509");
                    X509Certificate cert = (X509Certificate) cf.generateCertificate(in);
                    ks.setCertificateEntry("nats", cert);
                }
            }
            factory.init(ks);
            ctx.init(createKeyManagers(), factory.getTrustManagers(), new SecureRandom());

            return ctx;
        }

        private KeyManager @Nullable [] createKeyManagers() throws IOException, GeneralSecurityException {
            if (keyStorePath == null || keyStorePath.isEmpty()) {
                return null;
            }
            char[] password = Optional.ofNullable(keyStorePassword)
                .map(String::toCharArray)
                .orElse(new char[0]);
            KeyStore ks = KeyStore.getInstance(Optional.ofNullable(keyStoreType).orElse(KeyStore.getDefaultType()));
            try (BufferedInputStream in = new BufferedInputStream(Files.newInputStream(Paths.get(keyStorePath)))) {
                ks.load(in, password);
            }
            KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            factory.init(ks, password);
            return factory.getKeyManagers();
        }

    }

    /**
     * Manages the jetstream configuration.
     *
     * @author Joachim Grimm
     * @since 4.0.0
     */
    @ConfigurationProperties("jetstream")
    public static class JetStreamConfiguration {

        @ConfigurationBuilder(prefixes = "", excludes = {"build"})
        private JetStreamOptions.Builder builder = JetStreamOptions.builder(JetStreamOptions.defaultOptions());

        private List<StreamConfiguration> streams = new ArrayList<>();

        private List<KeyValueConfiguration> keyvalue = new ArrayList<>();

        private List<ObjectStoreConfiguration> objectstore = new ArrayList<>();

        /**
         * get the jetstream options builder.
         *
         * @return options builder
         */
        public JetStreamOptions.Builder getBuilder() {
            return builder;
        }

        /**
         * return the configuration as {@link JetStreamOptions}.
         *
         * @return jetstream options
         */
        public JetStreamOptions toJetStreamOptions() {
            return builder.build();
        }

        /**
         * get the stream configurations.
         *
         * @return list of streamConfigurations
         */
        public List<StreamConfiguration> getStreams() {
            return streams;
        }

        /**
         * set the stream configurations for the jetstream.
         *
         * @param streams the stream configurations
         */
        public void setStreams(List<StreamConfiguration> streams) {
            this.streams = streams;
        }

        /**
         * get the key value configurations.
         *
         * @return list of key value configurations
         */
        public List<KeyValueConfiguration> getKeyvalue() {
            return keyvalue;
        }

        /**
         * set the keyvalue configurations.
         *
         * @param keyvalue list of key value configurations
         */
        public void setKeyvalue(List<KeyValueConfiguration> keyvalue) {
            this.keyvalue = keyvalue;
        }

        /**
         * get the object store configurations.
         *
         * @return list of object store configurations
         */
        public List<ObjectStoreConfiguration> getObjectstore() {
            return objectstore;
        }

        /**
         * set the object store configurations.
         *
         * @param objectstore list of object store configurations
         */
        public void setObjectstore(List<ObjectStoreConfiguration> objectstore) {
            this.objectstore = objectstore;
        }

        private static String requireText(String name, String kind, String key) {
            if (name == null || name.isBlank()) {
                throw new ConfigurationException("The name of the " + kind + " '" + key + "' must not be blank");
            }
            return name;
        }

        /**
         * Manages a single stream configuration.
         */
        @EachProperty(value = "streams")
        public static class StreamConfiguration {

            private final String key;
            private String name;
            @ConfigurationBuilder(prefixes = "", excludes = {"addSubjects", "addSources", "addSource", "name", "subjects", "build", "placement", "subjectTransform", "republish", "mirror", "sources", "consumerLimits"})
            private io.nats.client.api.StreamConfiguration.Builder builder = io.nats.client.api.StreamConfiguration.builder();
            private List<String> subjects;

            private boolean createOrUpdate = true;

            private Placement placement;

            private SubjectTransform subjectTransform;

            private Mirror mirror;

            private List<Source> sources;

            private Republish republish;

            private ConsumerLimits consumerLimits;

            private List<ConsumerConfiguration> consumers = new ArrayList<>();

            public StreamConfiguration(@Parameter String name) {
                this.key = name;
                this.name = name;
            }

            /**
             * get the key of the configuration entry.
             *
             * @return the key of the configuration entry
             * @since 5.2.0
             */
            @Internal
            public String getKey() {
                return key;
            }

            /**
             * get the name of the stream.
             *
             * @return the name of the stream
             * @since 5.2.0
             */
            public String getName() {
                return name;
            }

            /**
             * set the name of the stream. Defaults to the key of the configuration entry, which is normalised to
             * kebab case.
             *
             * @param name the name of the stream
             * @since 5.2.0
             */
            public void setName(String name) {
                this.name = requireText(name, "stream", key);
            }

            /**
             * get the consumer configurations of the stream.
             *
             * @return the consumer configurations
             * @since 5.2.0
             */
            public List<ConsumerConfiguration> getConsumers() {
                return consumers;
            }

            /**
             * set the consumer configurations of the stream.
             *
             * @param consumers the consumer configurations
             * @since 5.2.0
             */
            public void setConsumers(List<ConsumerConfiguration> consumers) {
                this.consumers = consumers;
            }

            /**
             * get the stream configuration builder.
             *
             * @return stream configuration builder
             */
            public io.nats.client.api.StreamConfiguration.Builder getBuilder() {
                return builder;
            }

            /**
             * return the configuration as
             * {@link io.nats.client.api.StreamConfiguration}.
             *
             * @return nats stream configuration
             */
            public io.nats.client.api.StreamConfiguration toStreamConfiguration() {
                io.nats.client.api.StreamConfiguration.Builder streamBuilder = builder.name(name)
                    .subjects(subjects);
                if (sources != null) {
                    streamBuilder = streamBuilder.sources(sources.stream()
                        .map(io.micronaut.nats.connect.Source::build)
                        .toList());
                }
                if (mirror != null) {
                    streamBuilder = streamBuilder.mirror(mirror.build());
                }
                if (republish != null) {
                    streamBuilder = streamBuilder.republish(republish.build());
                }
                if (consumerLimits != null) {
                    streamBuilder = streamBuilder.consumerLimits(consumerLimits.build());
                }
                if (placement != null) {
                    streamBuilder = streamBuilder.placement(placement.build());
                }
                if (subjectTransform != null) {
                    streamBuilder = streamBuilder.subjectTransform(subjectTransform.build());
                }
                return streamBuilder.build();
            }

            /**
             * set the subjects.
             *
             * @param subjects list of subjects
             */
            public void setSubjects(List<String> subjects) {
                this.subjects = subjects;
            }

            /**
             * get the subjects of the stream.
             *
             * @return the subjects
             */
            public List<String> getSubjects() {
                return subjects;
            }

            /**
             * create or update stream during startup.
             *
             * @return true, if stream should be created or updated
             * @since 4.4.0
             */
            public boolean isCreateOrUpdate() {
                return createOrUpdate;
            }

            /**
             * create or update stream during startup.
             *
             * @param createOrUpdate true to create or update stream during startup
             * @since 4.4.0
             */
            public void setCreateOrUpdate(boolean createOrUpdate) {
                this.createOrUpdate = createOrUpdate;
            }

            /**
             * the Placement.
             *
             * @param placement {@link Placement}
             */
            public void setPlacement(Placement placement) {
                this.placement = placement;
            }

            /**
             * The Subject Transform.
             *
             * @param subjectTransform SubjectTransform
             */
            public void setSubjectTransform(SubjectTransform subjectTransform) {
                this.subjectTransform = subjectTransform;
            }

            /**
             * The mirror.
             *
             * @param mirror {@link Mirror}
             */
            public void setMirror(Mirror mirror) {
                this.mirror = mirror;
            }

            /**
             * Sources.
             *
             * @param sources list of sources
             */
            public void setSources(List<Source> sources) {
                this.sources = sources;
            }

            /**
             * Republish.
             *
             * @param republish {@link Republish}
             */
            public void setRepublish(Republish republish) {
                this.republish = republish;
            }

            /**
             * Consumer Limits.
             *
             * @param consumerLimits {@link ConsumerLimits}
             */
            public void setConsumerLimits(ConsumerLimits consumerLimits) {
                this.consumerLimits = consumerLimits;
            }

            /**
             * Manages a single consumer of a stream.
             *
             * @author Joachim Grimm
             * @since 5.2.0
             */
            @EachProperty(value = "consumers")
            public static class ConsumerConfiguration {

                private final String key;
                private String name;

                private boolean createOrUpdate = true;

                private boolean ordered;

                @ConfigurationBuilder(prefixes = "", excludes = {
                    "durable", "name", "json", "jsonValue", "build", "buildPushSubscribeOptions", "buildPullSubscribeOptions",
                    "deliverSubject", "deliverGroup", "flowControl", "idleHeartbeat", "rateLimit",
                    "deliverPolicy", "ackPolicy", "replayPolicy", "priorityPolicy",
                    "ackWait", "maxExpires", "inactiveThreshold", "priorityTimeout", "backoff", "startTime", "pauseUntil",
                    "filterSubjects", "priorityGroups",
                    "maxDeliver", "maxAckPending", "startSequence", "maxPullWaiting", "maxBatch", "maxBytes", "numReplicas",
                    "headersOnly", "memStorage"})
                private io.nats.client.api.ConsumerConfiguration.Builder builder = io.nats.client.api.ConsumerConfiguration.builder();

                /**
                 * @param name The key of the configuration entry
                 * @since 5.2.0
                 */
                public ConsumerConfiguration(@Parameter String name) {
                    this.key = name;
                    this.name = name;
                }

                /**
                 * get the key of the configuration entry.
                 *
                 * @return the key of the configuration entry
                 * @since 5.2.0
                 */
                @Internal
                public String getKey() {
                    return key;
                }

                /**
                 * get the consumer configuration builder.
                 *
                 * @return consumer configuration builder
                 * @since 5.2.0
                 */
                public io.nats.client.api.ConsumerConfiguration.Builder getBuilder() {
                    return builder;
                }

                /**
                 * return the configuration as {@link io.nats.client.api.ConsumerConfiguration}, a durable consumer
                 * unless it is ordered.
                 *
                 * @return nats consumer configuration
                 * @since 5.2.0
                 */
                public io.nats.client.api.ConsumerConfiguration toConsumerConfiguration() {
                    io.nats.client.api.ConsumerConfiguration configuration = builder.build();
                    if (ordered) {
                        return configuration;
                    }
                    return io.nats.client.api.ConsumerConfiguration.builder(configuration)
                        .durable(name)
                        .build();
                }

                /**
                 * get the name of the consumer.
                 *
                 * @return the durable name of the consumer, for an ordered consumer the name it is injected by
                 * @since 5.2.0
                 */
                public String getName() {
                    return name;
                }

                /**
                 * set the name of the consumer. Defaults to the key of the configuration entry, which is normalised to
                 * kebab case.
                 *
                 * @param name the name of the consumer
                 * @since 5.2.0
                 */
                public void setName(String name) {
                    this.name = requireText(name, "consumer", key);
                }

                /**
                 * create or update the consumer during startup.
                 *
                 * @return true, if the consumer should be created or updated
                 * @since 5.2.0
                 */
                public boolean isCreateOrUpdate() {
                    return createOrUpdate;
                }

                /**
                 * create or update the consumer during startup.
                 *
                 * @param createOrUpdate true to create or update the consumer during startup
                 * @since 5.2.0
                 */
                public void setCreateOrUpdate(boolean createOrUpdate) {
                    this.createOrUpdate = createOrUpdate;
                }

                /**
                 * whether this is an ordered consumer.
                 *
                 * @return true, if the consumer is ordered
                 * @since 5.2.0
                 */
                public boolean isOrdered() {
                    return ordered;
                }

                /**
                 * declare an ordered consumer.
                 *
                 * @param ordered true for an ordered consumer
                 * @since 5.2.0
                 */
                public void setOrdered(boolean ordered) {
                    this.ordered = ordered;
                }

                /**
                 * The builder takes a value that is too low for a limit that is not set.
                 */
                private Long requireLimit(Long limit, String setting) {
                    if (limit != null && limit < -1) {
                        throw new ConfigurationException("The " + setting + " of the consumer '" + key
                            + "' must be -1 or greater, but is " + limit);
                    }
                    return limit;
                }

                /**
                 * @param maxDeliver how often a message is delivered at most
                 * @since 5.2.0
                 */
                public void setMaxDeliver(Long maxDeliver) {
                    if (maxDeliver != null && maxDeliver == 0) {
                        throw new ConfigurationException("The max-deliver of the consumer '" + key
                            + "' must not be 0, use -1 for unlimited deliveries");
                    }
                    builder.maxDeliver(requireLimit(maxDeliver, "max-deliver"));
                }

                /**
                 * @param maxAckPending how many messages may wait for an acknowledgement
                 * @since 5.2.0
                 */
                public void setMaxAckPending(Long maxAckPending) {
                    builder.maxAckPending(requireLimit(maxAckPending, "max-ack-pending"));
                }

                /**
                 * @param startSequence the sequence of the first message to deliver
                 * @since 5.2.0
                 */
                public void setStartSequence(Long startSequence) {
                    builder.startSequence(startSequence);
                }

                /**
                 * @param maxPullWaiting how many pull requests may wait
                 * @since 5.2.0
                 */
                public void setMaxPullWaiting(Long maxPullWaiting) {
                    builder.maxPullWaiting(requireLimit(maxPullWaiting, "max-pull-waiting"));
                }

                /**
                 * @param maxBatch the largest batch of a pull request
                 * @since 5.2.0
                 */
                public void setMaxBatch(Long maxBatch) {
                    builder.maxBatch(requireLimit(maxBatch, "max-batch"));
                }

                /**
                 * @param maxBytes the largest size of a pull request
                 * @since 5.2.0
                 */
                public void setMaxBytes(Long maxBytes) {
                    builder.maxBytes(requireLimit(maxBytes, "max-bytes"));
                }

                /**
                 * @param numReplicas the number of replicas of the consumer state
                 * @since 5.2.0
                 */
                public void setNumReplicas(Integer numReplicas) {
                    builder.numReplicas(numReplicas);
                }

                /**
                 * @param headersOnly true to deliver only the headers of the messages
                 * @since 5.2.0
                 */
                public void setHeadersOnly(Boolean headersOnly) {
                    builder.headersOnly(headersOnly);
                }

                /**
                 * @param memStorage true to keep the consumer state in memory
                 * @since 5.2.0
                 */
                public void setMemStorage(Boolean memStorage) {
                    builder.memStorage(memStorage);
                }

                /**
                 * @param deliverPolicy where the consumer starts to deliver
                 * @since 5.2.0
                 */
                public void setDeliverPolicy(DeliverPolicy deliverPolicy) {
                    builder.deliverPolicy(deliverPolicy);
                }

                /**
                 * @param ackPolicy how messages are acknowledged
                 * @since 5.2.0
                 */
                public void setAckPolicy(AckPolicy ackPolicy) {
                    builder.ackPolicy(ackPolicy);
                }

                /**
                 * @param replayPolicy the pace of the delivery
                 * @since 5.2.0
                 */
                public void setReplayPolicy(ReplayPolicy replayPolicy) {
                    builder.replayPolicy(replayPolicy);
                }

                /**
                 * @param priorityPolicy the policy of the priority groups
                 * @since 5.2.0
                 */
                public void setPriorityPolicy(PriorityPolicy priorityPolicy) {
                    builder.priorityPolicy(priorityPolicy);
                }

                /**
                 * @param ackWait how long the server waits for an acknowledgement
                 * @since 5.2.0
                 */
                public void setAckWait(Duration ackWait) {
                    builder.ackWait(ackWait);
                }

                /**
                 * @param maxExpires the longest time a pull request may wait
                 * @since 5.2.0
                 */
                public void setMaxExpires(Duration maxExpires) {
                    builder.maxExpires(maxExpires);
                }

                /**
                 * @param inactiveThreshold how long the consumer may be inactive before it is removed
                 * @since 5.2.0
                 */
                public void setInactiveThreshold(Duration inactiveThreshold) {
                    builder.inactiveThreshold(inactiveThreshold);
                }

                /**
                 * @param priorityTimeout how long a pinned client may be inactive
                 * @since 5.2.0
                 */
                public void setPriorityTimeout(Duration priorityTimeout) {
                    builder.priorityTimeout(priorityTimeout);
                }

                /**
                 * @param startTime the time of the first message to deliver
                 * @since 5.2.0
                 */
                public void setStartTime(ZonedDateTime startTime) {
                    builder.startTime(startTime);
                }

                /**
                 * @param pauseUntil the time until which the consumer is paused
                 * @since 5.2.0
                 */
                public void setPauseUntil(ZonedDateTime pauseUntil) {
                    builder.pauseUntil(pauseUntil);
                }

                /**
                 * @param backoff the delays between redeliveries, as durations such as {@code 5s}
                 * @since 5.2.0
                 */
                public void setBackoff(List<String> backoff) {
                    builder.backoff(backoff.stream()
                        .map(delay -> ConversionService.SHARED.convertRequired(delay, Duration.class))
                        .toArray(Duration[]::new));
                }

                /**
                 * @param filterSubjects the subjects of the stream which are delivered
                 * @since 5.2.0
                 */
                public void setFilterSubjects(List<String> filterSubjects) {
                    builder.filterSubjects(filterSubjects);
                }

                /**
                 * @param priorityGroups the names of the priority groups
                 * @since 5.2.0
                 */
                public void setPriorityGroups(List<String> priorityGroups) {
                    builder.priorityGroups(priorityGroups);
                }
            }

            /**
             * Placement.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("placement")
            public static class Placement extends io.micronaut.nats.connect.Placement {
            }

            /**
             * Subject Transform.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("subject-transform")
            public static class SubjectTransform extends SubjectTransformBase {
            }

            /**
             * Republish.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("republish")
            public static class Republish extends io.micronaut.nats.connect.Republish {
            }

            /**
             * Republish.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("consumer-limits")
            public static class ConsumerLimits extends io.micronaut.nats.connect.ConsumerLimits {
            }

            /**
             * Mirror.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("mirror")
            public static class Mirror extends io.micronaut.nats.connect.Mirror<Mirror.SubjectTransform, Mirror.External> {

                /**
                 * Subject transformations.
                 *
                 * @author Joachim Grimm
                 * @since 4.8.0
                 */
                @EachProperty(value = "subject-transforms", list = true)
                public static class SubjectTransform extends SubjectTransformBase {
                }

                /**
                 * External.
                 *
                 * @author Joachim Grimm
                 * @since 4.1.0
                 */
                @ConfigurationProperties("external")
                public static class External extends io.micronaut.nats.connect.External {

                }
            }

            /**
             * Source.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @EachProperty(value = "sources", list = true)
            public static class Source extends io.micronaut.nats.connect.Source<Source.SubjectTransform, Source.External> {

                /**
                 * Subject transformations.
                 *
                 * @author Joachim Grimm
                 * @since 4.8.0
                 */
                @EachProperty(value = "subject-transforms", list = true)
                public static class SubjectTransform extends SubjectTransformBase {
                }

                /**
                 * External.
                 *
                 * @author Joachim Grimm
                 * @since 4.1.0
                 */
                @ConfigurationProperties("external")
                public static class External extends io.micronaut.nats.connect.External {

                }
            }

        }


        /**
         * Manages a single key value configuration.
         */
        @EachProperty(value = "keyvalue")
        public static class KeyValueConfiguration {

            private final String name;

            private Placement placement;

            private Mirror mirror;

            private List<Source> sources;

            @ConfigurationBuilder(prefixes = "", excludes = {"addSources", "addSource", "name", "sources", "build", "placement", "republish", "mirror"})
            private io.nats.client.api.KeyValueConfiguration.Builder builder = io.nats.client.api.KeyValueConfiguration.builder();

            private Republish republish;

            private boolean createOrUpdate = true;

            public KeyValueConfiguration(@Parameter String name) {
                this.name = name;
            }

            /**
             * get the key value configuration builder.
             *
             * @return key value configuration builder
             */
            public io.nats.client.api.KeyValueConfiguration.Builder getBuilder() {
                return builder;
            }

            /**
             * return the configuration as
             * {@link io.nats.client.api.KeyValueConfiguration}.
             *
             * @return nats key value configuration
             */
            public io.nats.client.api.KeyValueConfiguration toKeyValueConfiguration() {
                io.nats.client.api.KeyValueConfiguration.Builder keyValueBuilder = builder
                    .name(name);
                if (sources != null) {
                    keyValueBuilder = keyValueBuilder
                        .sources(sources.stream()
                            .map(io.micronaut.nats.connect.Source::build)
                            .toList());
                }
                if (mirror != null) {
                    keyValueBuilder = keyValueBuilder.mirror(mirror.build());
                }
                if (republish != null) {
                    keyValueBuilder = keyValueBuilder.republish(republish.build());
                }
                if (placement != null) {
                    keyValueBuilder = keyValueBuilder.placement(placement.build());
                }
                return keyValueBuilder.build();
            }

            /**
             * the Placement.
             *
             * @param placement {@link Placement}
             */
            public void setPlacement(Placement placement) {
                this.placement = placement;
            }

            /**
             * The mirror.
             *
             * @param mirror Mirror
             */
            public void setMirror(Mirror mirror) {
                this.mirror = mirror;
            }

            /**
             * sources.
             *
             * @param sources list of sources
             */
            public void setSources(List<Source> sources) {
                this.sources = sources;
            }

            /**
             * Republish.
             *
             * @param republish {@link Republish}
             */
            public void setRepublish(Republish republish) {
                this.republish = republish;
            }

            /**
             * create or update key/value store during startup.
             *
             * @return true, if key/value store should be created or updated
             * @since 4.4.0
             */
            public boolean isCreateOrUpdate() {
                return createOrUpdate;
            }

            /**
             * create or update key/value store during startup.
             *
             * @param createOrUpdate true to create or update key/value store during startup
             * @since 4.4.0
             */
            public void setCreateOrUpdate(boolean createOrUpdate) {
                this.createOrUpdate = createOrUpdate;
            }

            /**
             * Placement.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("placement")
            public static class Placement extends io.micronaut.nats.connect.Placement {
            }

            /**
             * Republish.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("republish")
            public static class Republish extends io.micronaut.nats.connect.Republish {
            }

            /**
             * Mirror.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("mirror")
            public static class Mirror extends io.micronaut.nats.connect.Mirror<Mirror.SubjectTransform, Mirror.External> {

                /**
                 * Subject transformations.
                 *
                 * @author Joachim Grimm
                 * @since 4.8.0
                 */
                @EachProperty(value = "subject-transforms", list = true)
                public static class SubjectTransform extends SubjectTransformBase {
                }

                /**
                 * External.
                 *
                 * @author Joachim Grimm
                 * @since 4.1.0
                 */
                @ConfigurationProperties("external")
                public static class External extends io.micronaut.nats.connect.External {

                }
            }

            /**
             * Sources.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @EachProperty(value = "sources", list = true)
            public static class Source extends io.micronaut.nats.connect.Source<Source.SubjectTransform, Source.External> {

                /**
                 * Subject transformations.
                 *
                 * @author Joachim Grimm
                 * @since 4.8.0
                 */
                @EachProperty(value = "subject-transforms", list = true)
                public static class SubjectTransform extends SubjectTransformBase {
                }

                /**
                 * External.
                 *
                 * @author Joachim Grimm
                 * @since 4.1.0
                 */
                @ConfigurationProperties("external")
                public static class External extends io.micronaut.nats.connect.External {

                }
            }
        }

        /**
         * Manages a single object store configuration.
         */
        @EachProperty(value = "objectstore")
        @Experimental
        public static class ObjectStoreConfiguration {

            private final String name;

            private Placement placement;

            @ConfigurationBuilder(prefixes = "", excludes = {"name", "build", "placement"})
            private io.nats.client.api.ObjectStoreConfiguration.Builder builder = io.nats.client.api.ObjectStoreConfiguration.builder();

            private boolean create = true;

            public ObjectStoreConfiguration(@Parameter String name) {
                this.name = name;
            }

            /**
             * get the object store configuration builder.
             *
             * @return object store configuration builder
             */
            public io.nats.client.api.ObjectStoreConfiguration.Builder getBuilder() {
                return builder;
            }

            /**
             * the Placement.
             *
             * @param placement {@link Placement}
             */
            public void setPlacement(Placement placement) {
                this.placement = placement;
            }

            /**
             * return the configuration as
             * {@link io.nats.client.api.ObjectStoreConfiguration}.
             *
             * @return nats object store configuration
             */
            public io.nats.client.api.ObjectStoreConfiguration toObjectStoreConfiguration() {
                io.nats.client.api.ObjectStoreConfiguration.Builder objectStoreBuilder = builder.name(name);
                if (placement != null) {
                    objectStoreBuilder = objectStoreBuilder.placement(placement.build());
                }
                return objectStoreBuilder.build();
            }

            /**
             * create object store during startup.
             *
             * @return true, if object store should be created at startup
             * @since 4.4.0
             */
            public boolean isCreate() {
                return create;
            }

            /**
             * create  store during startup.
             *
             * @param create true to create object store during startup
             * @since 4.4.0
             */
            public void setCreate(boolean create) {
                this.create = create;
            }

            /**
             * Placement.
             *
             * @author Joachim Grimm
             * @since 4.8.0
             */
            @ConfigurationProperties("placement")
            public static class Placement extends io.micronaut.nats.connect.Placement {
            }
        }
    }
}
