package com.parkview.ruleengine.client.http;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import com.parkview.platform.security.Plates;
import com.parkview.platform.web.UpstreamCall;
import com.parkview.ruleengine.client.VehicleDirectory;
import com.parkview.ruleengine.config.LookupProperties;
import com.parkview.ruleengine.domain.type.Fuel;
import com.parkview.ruleengine.domain.type.VehicleClass;
import com.parkview.ruleengine.domain.value.VehicleInfo;
import com.parkview.ruleengine.engine.EngineMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Optional;

/**
 * Vehicle registry data from lookup-service ({@code GET /internal/v1/vehicles/{plate}?country=}), authenticated
 * with {@code X-Internal-Api-Key} (the key of lookup-service, never the own key of this service). Explicit connect and read timeouts; no retries (a failed lookup means "cannot
 * judge" and the next observation of the plate asks again once the negative cache entry has expired).
 *
 * <p>Found vehicles are cached for {@code cache-ttl-minutes}; "not found" and failed lookups are cached for the
 * short {@code negative-cache-ttl-seconds} so that an unreachable lookup-service is not asked for every observation.
 */
@Slf4j
@Component
class HttpVehicleDirectory implements VehicleDirectory {

    static final String API_KEY_HEADER = "X-Internal-Api-Key";

    /** No retry: a failed lookup means "cannot judge", the next observation asks again once the negative cache entry has expired. */
    private static final UpstreamCall LOOKUP_SERVICE = UpstreamCall.to("lookup-service");

    private final RestClient client;
    private final EngineMetrics metrics;
    private final Cache<String, Optional<VehicleInfo>> cache;

    @Autowired
    HttpVehicleDirectory(LookupProperties properties, EngineMetrics metrics, RestClient.Builder clientBuilder) {
        this(buildClient(clientBuilder, properties), properties, metrics, Ticker.systemTicker());
    }

    HttpVehicleDirectory(RestClient client, LookupProperties properties, EngineMetrics metrics, Ticker ticker) {
        this.client = client;
        this.metrics = metrics;
        Duration positive = properties.cacheTtl();
        Duration negative = properties.negativeCacheTtl();
        this.cache = Caffeine.newBuilder()
                .maximumSize(properties.cacheMaxSize())
                .ticker(ticker)
                .expireAfter(new Expiry<String, Optional<VehicleInfo>>() {
                    @Override
                    public long expireAfterCreate(String key, Optional<VehicleInfo> value, long currentTime) {
                        return (value.isPresent() ? positive : negative).toNanos();
                    }

                    @Override
                    public long expireAfterUpdate(String key, Optional<VehicleInfo> value, long currentTime, long currentDuration) {
                        return currentDuration;
                    }

                    @Override
                    public long expireAfterRead(String key, Optional<VehicleInfo> value, long currentTime, long currentDuration) {
                        return currentDuration;
                    }
                })
                .build();
    }

    /** Built from Boot's builder so the call is observed and carries the {@code traceparent} when tracing is on. */
    private static RestClient buildClient(RestClient.Builder clientBuilder, LookupProperties properties) {
        var settings = ClientHttpRequestFactorySettings.defaults()
                .withConnectTimeout(Duration.ofMillis(properties.connectTimeoutMs()))
                .withReadTimeout(Duration.ofMillis(properties.readTimeoutMs()));
        RestClient.Builder builder = clientBuilder
                .baseUrl(properties.baseUrl())
                .requestFactory(ClientHttpRequestFactoryBuilder.simple().build(settings));
        String key = properties.internalApiKey();
        if (key != null && !key.isBlank()) {
            builder.defaultHeader(API_KEY_HEADER, key);
        } else {
            log.warn("LOOKUP_INTERNAL_API_KEY is not set: lookup-service will refuse every vehicle lookup");
        }
        return builder.build();
    }

    @Override
    public Optional<VehicleInfo> lookup(String normalizedPlate, String country) {
        return cache.get(country + ':' + normalizedPlate, key -> fetch(normalizedPlate, country));
    }

    /** The stable {@code code} of lookup-service when no provider handles the country of the plate (ADR 0025 D10). */
    static final String UNSUPPORTED_COUNTRY_CODE = "country.unsupported";

    /**
     * An unknown vehicle (404) and a country that has no registry provider (400 {@code country.unsupported}) are answers, not
     * failures: the registry only enriches a decision, so a plate from a country without a provider is judged on what the camera
     * saw (ADR 0025 D10). Every other problem (connection, timeout, 5xx through
     * {@link UpstreamCall}, another 4xx, an empty body) counts as a failed lookup and fails open.
     */
    private Optional<VehicleInfo> fetch(String plate, String country) {
        try {
            VehicleResponse body = LOOKUP_SERVICE.call(() -> client.get()
                    .uri("/internal/v1/vehicles/{plate}?country={country}", plate, country)
                    .retrieve()
                    .body(VehicleResponse.class));
            if (body == null) {
                return failed(plate, "lookup-service answered without a body");
            }
            return Optional.of(new VehicleInfo(
                    VehicleClass.fromRegistry(body.vehicleType()).orElse(null),
                    Fuel.fromRegistry(body.fuelType())));
        } catch (HttpClientErrorException.NotFound e) {
            log.debug("Vehicle {} is unknown to the registry", Plates.mask(plate));
            return Optional.empty();
        } catch (HttpClientErrorException.BadRequest e) {
            if (UNSUPPORTED_COUNTRY_CODE.equals(problemCode(e))) {
                log.debug("No registry for the country {}, the vehicle {} is judged on what the camera saw", country, Plates.mask(plate));
                return Optional.empty();
            }
            return failed(plate, e.toString());
        } catch (RuntimeException e) {
            return failed(plate, e.toString());
        }
    }

    /** The {@code code} of a problem+json answer, null when the body has none (the logic never reads the text). */
    private static String problemCode(HttpClientErrorException e) {
        try {
            ProblemBody body = e.getResponseBodyAs(ProblemBody.class);
            return body == null ? null : body.code();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private Optional<VehicleInfo> failed(String plate, String reason) {
        metrics.lookupFailed();
        log.debug("Vehicle lookup for {} failed, the vehicle cannot be judged: {}", Plates.mask(plate), reason);
        return Optional.empty();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ProblemBody(String code) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record VehicleResponse(String vehicleType, String fuelType) {
    }
}
