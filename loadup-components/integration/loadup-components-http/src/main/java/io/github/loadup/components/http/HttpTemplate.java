/*
 * Copyright (C) 2025-2026 LoadUp Cloud
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.loadup.components.http;

import io.github.loadup.commons.log.DigestLog;
import io.github.loadup.commons.log.LogUtil;
import io.github.loadup.components.runtime.deadline.DeadlineContext;
import io.github.loadup.components.runtime.deployment.DeploymentIdentity;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Configurable HTTP client supporting per-client policies and metrics. */
public final class HttpTemplate implements AutoCloseable {
    private final Supplier<RestClient.Builder> builders;
    private final JsonMapper mapper;
    private final HttpCredentialProvider credentials;
    private final SslBundles sslBundles;
    private final MeterRegistry metrics;
    private final HttpPoolMetrics poolMetrics;
    private final DeploymentIdentity deploymentIdentity;
    private static final String DEPLOYMENT_HEADER = "X-Tenant-Code";
    private static final Pattern BEARER_TOKEN = Pattern.compile("[A-Za-z0-9._~+/-]+=*");
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private Map<String, RuntimeClient> clients = Map.of();
    private Map<String, RuntimeClient> conventionalClients = Map.of();
    private int defaultPort = 8080;
    private long version;
    private boolean closed;

    public HttpTemplate(
            HttpProperties properties,
            Supplier<RestClient.Builder> builders,
            ObjectMapper mapper,
            HttpCredentialProvider credentials,
            SslBundles sslBundles,
            MeterRegistry metrics) {
        this(properties, builders, mapper, credentials, sslBundles, metrics, "application", null);
    }

    /** A fixed, unique scope separates templates sharing the same meter registry. */
    public HttpTemplate(
            HttpProperties properties,
            Supplier<RestClient.Builder> builders,
            ObjectMapper mapper,
            HttpCredentialProvider credentials,
            SslBundles sslBundles,
            MeterRegistry metrics,
            String metricScope) {
        this(properties, builders, mapper, credentials, sslBundles, metrics, metricScope, null);
    }

    /**
     * A template bound to one deployment. Only named internal service clients receive the fixed
     * deployment header; third-party targets and call-supplied values never do.
     */
    public HttpTemplate(
            HttpProperties properties,
            Supplier<RestClient.Builder> builders,
            ObjectMapper mapper,
            HttpCredentialProvider credentials,
            SslBundles sslBundles,
            MeterRegistry metrics,
            String metricScope,
            DeploymentIdentity deploymentIdentity) {
        name(metricScope);
        this.deploymentIdentity = deploymentIdentity;
        this.builders = builders;
        if (!(mapper instanceof JsonMapper jsonMapper)) {
            throw new IllegalArgumentException("HTTP JSON conversion requires a JsonMapper");
        }
        this.mapper = jsonMapper;
        this.credentials = credentials;
        this.sslBundles = sslBundles;
        this.metrics = metrics;
        this.poolMetrics = new HttpPoolMetrics(metrics, metricScope);
        refresh(properties);
    }

    static URI uri(URI base, String path, HttpCall call) {
        var builder = UriComponentsBuilder.fromUriString(base.toString()).path(path);
        Map<String, Object> values = new HashMap<>(call.pathVariables());
        int index = 0;
        for (var entry : call.query().entrySet()) {
            for (String value : entry.getValue()) {
                String key;
                do {
                    key = "loadupQuery" + index++;
                } while (values.containsKey(key));
                builder.queryParam(entry.getKey(), "{" + key + "}");
                values.put(key, value);
            }
        }
        URI uri = builder.encode().buildAndExpand(values).toUri();
        if (!base.getHost().equals(uri.getHost())
                || !base.getScheme().equals(uri.getScheme())
                || base.getPort() != uri.getPort()) {
            throw new IllegalArgumentException("HTTP operation cannot change origin");
        }
        return uri;
    }

    private static long copy(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > limit) {
                throw new HttpCallException(HttpCallException.Kind.SIZE_LIMIT);
            }
            output.write(buffer, 0, read);
        }
        return total;
    }

    private static HttpCallException classify(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException
                    || cause instanceof HttpTimeoutException
                    || cause.getClass().getSimpleName().contains("Timeout")) {
                return new HttpCallException(HttpCallException.Kind.TIMEOUT);
            }
            if (cause instanceof ConnectException || cause instanceof UnknownHostException) {
                return new HttpCallException(HttpCallException.Kind.CONNECTION);
            }
        }
        return new HttpCallException(HttpCallException.Kind.TRANSPORT);
    }

    private static Map<String, String> headers(Map<String, String> headers) {
        if (headers == null) {
            throw new IllegalArgumentException("HTTP headers must not be null");
        }
        for (var entry : headers.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (!key.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
                    || value.indexOf('\r') >= 0
                    || value.indexOf('\n') >= 0
                    || List.of(
                                    "host",
                                    "content-length",
                                    "transfer-encoding",
                                    "connection",
                                    "upgrade",
                                    "te",
                                    "trailer",
                                    "proxy-authorization",
                                    "keep-alive")
                            .contains(key.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Invalid or transport-owned HTTP header");
            }
        }
        return headers;
    }

    private static void name(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("Invalid HTTP configuration name");
        }
    }

    private static void release(Map<String, RuntimeClient> clients) {
        for (RuntimeClient client : clients.values()) {
            try {
                client.transport.close();
            } catch (IOException ignored) {
                // Continue closing the remaining clients.
            }
        }
    }

    /** Builds first, swaps only after active calls finish, then closes the previous pools. */
    public synchronized long refresh(HttpProperties properties) {
        if (properties == null || properties.clients().size() > 256) {
            throw new IllegalArgumentException("Invalid HTTP clients");
        }
        int port = properties.defaultPort();
        Map<String, RuntimeClient> replacement = new HashMap<>();
        Map<String, RuntimeClient> conventionalReplacement = new HashMap<>();
        try {
            for (var entry : properties.clients().entrySet()) {
                name(entry.getKey());
                HttpProperties.Client config = entry.getValue();
                if (config.operations().size() > 256) {
                    throw new IllegalArgumentException("Too many HTTP operations");
                }
                config.operations().forEach((operation, settings) -> {
                    name(operation);
                    headers(settings.headers());
                });
                headers(config.headers());
                if (config.credentialRef() != null && credentials == null) {
                    throw new IllegalArgumentException("HTTP credentials require a provider");
                }
                replacement.put(entry.getKey(), create(entry.getKey(), config, port));
            }
            for (String name : conventionalClients.keySet()) {
                if (!replacement.containsKey(name)) {
                    name(name);
                    conventionalReplacement.put(name, create(name, HttpProperties.Client.conventional(), port));
                }
            }
        } catch (RuntimeException failure) {
            release(replacement);
            release(conventionalReplacement);
            throw failure;
        }
        lock.writeLock().lock();
        try {
            if (closed) {
                release(replacement);
                release(conventionalReplacement);
                throw new IllegalStateException("HTTP template is closed");
            }
            Map<String, RuntimeClient> previous = clients;
            Map<String, RuntimeClient> previousConventional = conventionalClients;
            Map<String, HttpPoolMetrics.State> metricStates = new HashMap<>();
            replacement.forEach((name, client) -> metricStates.put(name, client.poolMetrics));
            conventionalReplacement.forEach((name, client) -> metricStates.put(name, client.poolMetrics));
            try {
                poolMetrics.activate(metricStates);
            } catch (RuntimeException failure) {
                release(replacement);
                release(conventionalReplacement);
                throw failure;
            }
            clients = Map.copyOf(replacement);
            conventionalClients = Map.copyOf(conventionalReplacement);
            defaultPort = port;
            version++;
            release(previous);
            release(previousConventional);
            return version;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public ResponseEntity<byte[]> exchange(String client, String operation, HttpCall call) {
        return exchange(client, operation, call, (HttpRequestSigner) null);
    }

    /**
     * Creates a synchronous Spring HTTP Service Client sharing this named client's managed resources.
     */
    public <T> T serviceClient(String client, Class<T> serviceType) {
        return HttpServiceClients.create(this, client, serviceType, null);
    }

    /** Binds a service token supplier to one named internal client and HTTP contract. */
    public <T> T authenticatedServiceClient(String client, Class<T> serviceType, Supplier<String> accessToken) {
        return HttpServiceClients.create(this, client, serviceType, Objects.requireNonNull(accessToken));
    }

    /**
     * Runs service-client calls made synchronously by {@code call} within one caller-owned total
     * budget based on {@link System#nanoTime()}. Nested calls keep the earliest deadline.
     */
    public <T> T withDeadline(Duration budget, Supplier<T> call) {
        if (call == null) {
            throw new IllegalArgumentException("call is required");
        }
        long deadline = DeadlineContext.limitFromBudget(budget);
        try {
            return DeadlineContext.callWithin(deadline, call::get);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Exception impossible) {
            throw new IllegalStateException("HTTP deadline call failed");
        }
    }

    private void recordCall(String name, String operation, String outcome, long started) {
        if (metrics == null) return;
        try {
            metrics.timer("loadup.http.calls", "client", name, "operation", operation, "outcome", outcome)
                    .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
        } catch (RuntimeException failure) {
            LogUtil.warn(
                    HttpTemplate.class,
                    "HTTP timer failed; type={}",
                    failure.getClass().getSimpleName());
        }
    }

    // Bind inside the invocation, which may run on a deadline worker.
    private static final ScopedValue<ResponseStatus> SERVICE_STATUS = ScopedValue.newInstance();

    private static final class ResponseStatus {
        private volatile int value;

        void record(DigestLog digest) {
            if (value > 0) digest.field("httpStatus", value);
        }
    }

    <S, T> T withServiceClient(
            String name, HttpServiceClients.Binding<S> binding, String operation, Function<S, T> action) {
        RuntimeClient runtime = acquireClient(name);
        long started = System.nanoTime();
        String outcome = "failure";
        var status = new ResponseStatus();
        // A null operation only initializes a proxy and sends no request.
        var digest = operation == null
                ? null
                : DigestLog.open(HttpTemplate.class, "http", operation).field("target", name);
        try {
            Supplier<T> invocation = () -> ScopedValue.where(SERVICE_STATUS, status)
                    .call(() -> action.apply(binding.target(version, runtime::createServiceProxy)));
            var deadline = DeadlineContext.currentDeadlineNanos();
            T result;
            if (deadline.isPresent()) {
                result = new HttpExchangeDeadline(deadline.getAsLong())
                        .run(
                                runtime.deadlineSlots(),
                                runtime.config().acquireTimeout(),
                                runtime.poolMetrics(),
                                invocation);
            } else {
                result = invocation.get();
            }
            outcome = "success";
            return result;
        } catch (ResourceAccessException failure) {
            throw classify(failure);
        } catch (HttpMessageNotWritableException failure) {
            throw new HttpCallException(HttpCallException.Kind.SERIALIZATION);
        } catch (HttpMessageConversionException failure) {
            throw new HttpCallException(HttpCallException.Kind.RESPONSE_DECODING);
        } catch (RestClientException failure) {
            throw new HttpCallException(HttpCallException.Kind.RESPONSE_DECODING);
        } finally {
            try {
                if (operation != null) recordCall(name, operation, outcome, started);
            } finally {
                lock.readLock().unlock();
                if (digest != null) {
                    status.record(digest);
                    if ("success".equals(outcome)) digest.success();
                    digest.close();
                }
            }
        }
    }

    /**
     * Returns a client while holding the template read lock for the caller. A service client named
     * after an application uses the framework default target {@code http://<name>:<default-port>}
     * unless it is configured explicitly.
     */
    private RuntimeClient acquireClient(String name) {
        while (true) {
            lock.readLock().lock();
            RuntimeClient runtime = clients.get(name);
            if (runtime == null) {
                runtime = conventionalClients.get(name);
            }
            if (runtime != null) {
                return runtime;
            }
            lock.readLock().unlock();
            createConventionalClient(name);
        }
    }

    private synchronized void createConventionalClient(String name) {
        name(name);
        lock.writeLock().lock();
        try {
            if (closed) {
                throw new IllegalStateException("HTTP template is closed");
            }
            if (clients.containsKey(name) || conventionalClients.containsKey(name)) {
                return;
            }
            RuntimeClient created = create(name, HttpProperties.Client.conventional(), defaultPort);
            Map<String, RuntimeClient> updated = new HashMap<>(conventionalClients);
            updated.put(name, created);
            Map<String, HttpPoolMetrics.State> metricStates = new HashMap<>();
            clients.forEach((clientName, client) -> metricStates.put(clientName, client.poolMetrics));
            updated.forEach((clientName, client) -> metricStates.put(clientName, client.poolMetrics));
            try {
                poolMetrics.activate(metricStates);
            } catch (RuntimeException failure) {
                release(Map.of(name, created));
                throw failure;
            }
            conventionalClients = Map.copyOf(updated);
            version++;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** The signer observes the same resolved target and wire bytes used by this exchange. */
    public ResponseEntity<byte[]> exchange(String client, String operation, HttpCall call, HttpRequestSigner signer) {
        return execute(client, operation, call, signer, null, HttpTemplate::readBytes);
    }

    /**
     * Runs the signed exchange within an absolute {@link System#nanoTime()} deadline.
     * The signer runs on a separate thread and must not depend on caller thread-local state.
     */
    public ResponseEntity<byte[]> exchangeUntil(
            String client, String operation, HttpCall call, HttpRequestSigner signer, long deadlineNanos) {
        return execute(
                client, operation, call, signer, new HttpExchangeDeadline(deadlineNanos), HttpTemplate::readBytes);
    }

    private static byte[] readBytes(InputStream response, long limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        copy(response, output, limit);
        return output.toByteArray();
    }

    public <T> ResponseEntity<T> exchange(String client, String operation, HttpCall call, Class<T> responseType) {
        return execute(client, operation, call, null, null, (input, limit) -> {
            byte[] body = readBytes(input, limit);
            try {
                return body.length == 0 ? null : mapper.readValue(body, responseType);
            } catch (RuntimeException failure) {
                throw new HttpCallException(HttpCallException.Kind.RESPONSE_DECODING);
            }
        });
    }

    /** Does not close the caller's output; failed transfers may have written partial data. */
    public ResponseEntity<Long> download(String client, String operation, HttpCall call, OutputStream output) {
        return download(client, operation, call, output, null);
    }

    /**
     * Signs the exact resolved URI and empty/body wire bytes before a bounded streamed download. Does
     * not close output.
     */
    public ResponseEntity<Long> download(
            String client, String operation, HttpCall call, OutputStream output, HttpRequestSigner signer) {
        if (output == null) {
            throw new IllegalArgumentException("output is required");
        }
        return execute(client, operation, call, signer, null, (response, limit) -> copy(response, output, limit));
    }

    private <T> ResponseEntity<T> execute(
            String name,
            String operation,
            HttpCall call,
            HttpRequestSigner signer,
            HttpExchangeDeadline deadline,
            BodyReader<T> reader) {
        if (deadline == null) {
            lock.readLock().lock();
        } else {
            deadline.lock(lock.readLock());
        }
        long started = System.nanoTime();
        String outcome = "failure";
        var status = new ResponseStatus();
        DigestLog digest = null;
        boolean configured = false;
        try {
            if (closed) {
                throw new IllegalStateException("HTTP template is closed");
            }
            RuntimeClient runtime = clients.get(name);
            if (runtime == null) {
                throw new IllegalArgumentException("Unknown HTTP client");
            }
            HttpProperties.Operation definition = runtime.config.operations().get(operation);
            if (definition == null) {
                throw new IllegalArgumentException("Unknown HTTP operation");
            }
            configured = true;
            digest = DigestLog.open(HttpTemplate.class, "http", operation).field("target", name);
            if (call == null) {
                throw new IllegalArgumentException("call is required");
            }
            ResponseEntity<T> result = deadline == null
                    ? exchangeLocked(runtime, definition, call, signer, reader, null, status)
                    : deadline.run(
                            runtime.deadlineSlots(),
                            runtime.config().acquireTimeout(),
                            runtime.poolMetrics(),
                            () -> exchangeLocked(runtime, definition, call, signer, reader, deadline, status));
            outcome = result.getStatusCode().is2xxSuccessful() ? "success" : "failure";
            digest.result(
                    "success".equals(outcome) ? "SUCCESS" : "SYS_FAILURE",
                    "HTTP_" + result.getStatusCode().value());
            return result;
        } catch (ResourceAccessException failure) {
            throw classify(failure);
        } finally {
            try {
                if (configured) recordCall(name, operation, outcome, started);
            } finally {
                lock.readLock().unlock();
                if (digest != null) {
                    status.record(digest);
                    digest.close();
                }
            }
        }
    }

    private <T> ResponseEntity<T> exchangeLocked(
            RuntimeClient runtime,
            HttpProperties.Operation definition,
            HttpCall call,
            HttpRequestSigner signer,
            BodyReader<T> reader,
            HttpExchangeDeadline deadline,
            ResponseStatus status) {
        URI uri = uri(runtime.baseUrl(), definition.path(), call);
        try {
            runtime.policy.resolve(uri.getHost());
        } catch (UnknownHostException blocked) {
            throw new HttpCallException(HttpCallException.Kind.CONNECTION);
        }
        HttpHeaders requestHeaders = new HttpHeaders();
        requestHeaders.setAll(headers(runtime.config.headers()));
        requestHeaders.setAll(headers(definition.headers()));
        requestHeaders.setAll(headers(call.headers()));
        if (runtime.config.credentialRef() != null) {
            requestHeaders.setAll(headers(credentials.headers(runtime.config.credentialRef())));
        }
        byte[] body = encode(call.body(), runtime.config.maxRequestBytes());
        if (body != null && !requestHeaders.containsHeader(HttpHeaders.CONTENT_TYPE)) {
            requestHeaders.setContentType(
                    call.body() instanceof byte[] || call.body() instanceof String
                            ? MediaType.APPLICATION_OCTET_STREAM
                            : MediaType.APPLICATION_JSON);
        }
        if (deadline != null) {
            deadline.check();
        }
        if (signer != null) {
            Map<String, String> signed =
                    signer.sign(definition.method(), uri, body == null ? new byte[0] : body.clone());
            requestHeaders.setAll(headers(signed));
        }
        if (deadline != null) {
            deadline.check();
        }
        Long deadlineNanos = deadline != null ? Long.valueOf(deadline.deadlineNanos()) : currentDeadline();
        applyBoundaryHeaders(runtime.config(), requestHeaders, deadlineNanos);
        RestClient.RequestBodySpec request =
                runtime.client.method(definition.method()).uri(uri).headers(h -> h.addAll(requestHeaders));
        if (body != null) {
            request.body(body);
        }
        return request.exchange((sent, response) -> {
            status.value = response.getStatusCode().value();
            if (response.getHeaders().getContentLength() > runtime.config.maxResponseBytes()) {
                throw new HttpCallException(HttpCallException.Kind.SIZE_LIMIT);
            }
            return new ResponseEntity<>(
                    reader.read(response.getBody(), runtime.config.maxResponseBytes()),
                    HttpHeaders.readOnlyHttpHeaders(response.getHeaders()),
                    response.getStatusCode());
        });
    }

    private RuntimeClient create(String name, HttpProperties.Client config, int defaultPort) {
        URI baseUrl = config.resolveBaseUrl(name, defaultPort);
        var policy = new HttpTargetPolicy(config.allowPrivateAddresses());
        var poolBuilder = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(policy)
                .setMaxConnTotal(config.maxConnections())
                .setMaxConnPerRoute(config.maxConnectionsPerRoute())
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(
                                Timeout.ofMilliseconds(config.connectTimeout().toMillis()))
                        .build())
                .setDefaultSocketConfig(SocketConfig.custom()
                        .setSoTimeout(
                                Timeout.ofMilliseconds(config.readTimeout().toMillis()))
                        .build());
        if (config.sslBundle() != null) {
            if (sslBundles == null) {
                throw new IllegalArgumentException("HTTP SSL bundle registry is unavailable");
            }
            poolBuilder.setTlsSocketStrategy(ClientTlsStrategyBuilder.create()
                    .setSslContext(sslBundles.getBundle(config.sslBundle()).createSslContext())
                    .buildClassic());
        }
        var pool = poolBuilder.build();
        var poolState = poolMetrics.candidate(name, pool);
        var transportBuilder = HttpClients.custom()
                .setConnectionManager(new MeteredConnectionManager(pool, poolState))
                .disableAutomaticRetries()
                .disableRedirectHandling()
                .disableCookieManagement()
                .disableAuthCaching()
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(
                                Timeout.ofMilliseconds(config.acquireTimeout().toMillis()))
                        .setResponseTimeout(
                                Timeout.ofMilliseconds(config.readTimeout().toMillis()))
                        .build());
        if (config.proxy() != null) {
            transportBuilder.setProxy(new HttpHost(
                    config.proxy().getScheme(),
                    config.proxy().getHost(),
                    config.proxy().getPort()));
        }
        CloseableHttpClient transport;
        try {
            transport = transportBuilder.build();
        } catch (RuntimeException failure) {
            pool.close();
            throw failure;
        }
        try {
            RestClient client = builders.get()
                    .clone()
                    .requestFactory(new HttpComponentsClientHttpRequestFactory(transport) {
                        @Override
                        protected void postProcessHttpRequest(ClassicHttpRequest request) {
                            HttpExchangeDeadline.attach(request);
                        }
                    })
                    .build();
            RestClient serviceClient = client.mutate()
                    .baseUrl(baseUrl.toString())
                    .configureMessageConverters(converters -> converters
                            .registerDefaults()
                            .withJsonConverter(new JacksonJsonHttpMessageConverter(mapper)))
                    .defaultHeaders(h -> h.setAll(config.headers()))
                    .requestInterceptor((request, body, execution) -> {
                        URI target = request.getURI();
                        URI base = baseUrl;
                        if (!base.getScheme().equals(target.getScheme())
                                || !base.getHost().equals(target.getHost())
                                || base.getPort() != target.getPort()
                                || target.getUserInfo() != null
                                || target.getFragment() != null) {
                            throw new IllegalArgumentException("HTTP service cannot change origin");
                        }
                        if (body.length > config.maxRequestBytes()) {
                            throw new HttpCallException(HttpCallException.Kind.SIZE_LIMIT);
                        }
                        policy.resolve(target.getHost());
                        if (config.credentialRef() != null) {
                            request.getHeaders().setAll(headers(credentials.headers(config.credentialRef())));
                        }
                        var active = HttpExchangeDeadline.activeDeadlineNanos();
                        Long deadlineNanos = active.isPresent() ? Long.valueOf(active.getAsLong()) : currentDeadline();
                        applyBoundaryHeaders(config, request.getHeaders(), deadlineNanos);
                        try (ClientHttpResponse response = execution.execute(request, body)) {
                            if (SERVICE_STATUS.isBound()) {
                                SERVICE_STATUS.get().value =
                                        response.getStatusCode().value();
                            }
                            if (response.getHeaders().getContentLength() > config.maxResponseBytes()) {
                                throw new HttpCallException(HttpCallException.Kind.SIZE_LIMIT);
                            }
                            ByteArrayOutputStream output = new ByteArrayOutputStream();
                            copy(response.getBody(), output, config.maxResponseBytes());
                            return new HttpServiceClients.BufferedResponse(
                                    response.getStatusCode(), response.getHeaders(), output.toByteArray());
                        }
                    })
                    .defaultStatusHandler(status -> !status.is2xxSuccessful(), (request, response) -> {
                        throw HttpCallException.forStatus(
                                response.getStatusCode().value());
                    })
                    .build();
            return new RuntimeClient(
                    config,
                    baseUrl,
                    client,
                    serviceClient,
                    transport,
                    policy,
                    poolState,
                    new Semaphore(config.maxConnections()));
        } catch (RuntimeException failure) {
            try {
                transport.close();
            } catch (IOException ignored) {
                // Preserve the original client initialization failure.
            }
            throw failure;
        }
    }

    private byte[] encode(Object body, int limit) {
        if (body == null) {
            return null;
        }
        byte[] bytes;
        try {
            bytes = body instanceof byte[] raw
                    ? raw.clone()
                    : body instanceof String text
                            ? text.getBytes(StandardCharsets.UTF_8)
                            : mapper.writeValueAsBytes(body);
        } catch (RuntimeException failure) {
            throw new HttpCallException(HttpCallException.Kind.SERIALIZATION);
        }
        if (bytes.length > limit) {
            throw new HttpCallException(HttpCallException.Kind.SIZE_LIMIT);
        }
        return bytes;
    }

    @Override
    public synchronized void close() {
        lock.writeLock().lock();
        try {
            closed = true;
            release(clients);
            release(conventionalClients);
            clients = Map.of();
            conventionalClients = Map.of();
            poolMetrics.close();
        } finally {
            lock.writeLock().unlock();
        }
    }

    @FunctionalInterface
    private interface BodyReader<T> {
        T read(InputStream body, long limit) throws IOException;
    }

    private void applyBoundaryHeaders(HttpProperties.Client config, HttpHeaders headers, Long deadlineNanos) {
        // Apply last: caller headers, credentials and signers cannot change deployment or deadline.
        headers.remove(DEPLOYMENT_HEADER);
        headers.remove(DeadlineContext.HEADER);
        if (!config.internalService()) {
            return;
        }
        if (deploymentIdentity != null) {
            headers.set(DEPLOYMENT_HEADER, deploymentIdentity.code());
        }
        if (deadlineNanos != null) {
            long remaining = DeadlineContext.remainingMillis(deadlineNanos);
            if (remaining <= 0) {
                throw new HttpCallException(HttpCallException.Kind.TIMEOUT);
            }
            headers.set(DeadlineContext.HEADER, Long.toString(remaining));
        }
    }

    private static Long currentDeadline() {
        var deadline = DeadlineContext.currentDeadlineNanos();
        return deadline.isPresent() ? deadline.getAsLong() : null;
    }

    private record RuntimeClient(
            HttpProperties.Client config,
            URI baseUrl,
            RestClient client,
            RestClient serviceClient,
            CloseableHttpClient transport,
            HttpTargetPolicy policy,
            HttpPoolMetrics.State poolMetrics,
            Semaphore deadlineSlots) {

        private <T> T createServiceProxy(HttpServiceClients.Binding<T> binding) {
            RestClient boundClient = serviceClient;
            if (binding.accessToken() != null) {
                if (!config.internalService() || config.credentialRef() != null) {
                    throw new IllegalArgumentException(
                            "Service authentication requires a dedicated internal HTTP client");
                }
                boundClient = serviceClient
                        .mutate()
                        // The named client's origin and network policy run before credentials are attached.
                        .requestInterceptor((request, body, execution) -> {
                            var headers = request.getHeaders();
                            if (headers.containsHeader(HttpHeaders.AUTHORIZATION)) {
                                throw new IllegalArgumentException("Conflicting HTTP service authorization");
                            }
                            String token;
                            try {
                                token = binding.accessToken().get();
                            } catch (RuntimeException failure) {
                                throw new IllegalStateException("HTTP service authorization unavailable");
                            }
                            if (token == null || !BEARER_TOKEN.matcher(token).matches()) {
                                throw new IllegalStateException("Invalid HTTP service access token");
                            }
                            headers.setBearerAuth(token);
                            return execution.execute(request, body);
                        })
                        .build();
            }
            return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(boundClient))
                    .build()
                    .createClient(binding.type());
        }
    }
}
