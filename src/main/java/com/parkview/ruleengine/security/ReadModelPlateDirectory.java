package com.parkview.ruleengine.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import com.parkview.platform.domain.Uuids;
import com.parkview.platform.security.PlateDirectory;
import com.parkview.platform.security.Plates;
import com.parkview.platform.security.servlet.AccessProperties;
import com.parkview.ruleengine.readmodel.PlateOwnerView;
import com.parkview.ruleengine.readmodel.PlateOwnerViewRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * {@link PlateDirectory} over the published view {@code identity.v_user_plates} ({@link PlateOwnerView}), cached per user for
 * {@code parkview.access.plates-cache-ttl}: no entry outlives it, so a newly registered plate is visible within that time. A plate is
 * (country, plate): {@link #countryPlateKeysOf} answers with the country of each plate, which is what the access checks ask (ADR 0025 D9).
 */
@Component
public class ReadModelPlateDirectory implements PlateDirectory {

    private final PlateOwnerViewRepository plates;
    private final Cache<UUID, Owned> cache;

    @Autowired
    public ReadModelPlateDirectory(PlateOwnerViewRepository plates, AccessProperties properties) {
        this(plates, properties, Ticker.systemTicker());
    }

    ReadModelPlateDirectory(PlateOwnerViewRepository plates, AccessProperties properties, Ticker ticker) {
        this.plates = plates;
        this.cache = Caffeine.newBuilder()
                .maximumSize(properties.platesCacheMax())
                .expireAfterWrite(properties.platesCacheTtl())
                .ticker(ticker)
                .build();
    }

    @Override
    public Set<String> platesOf(String userId) {
        UUID id = Uuids.parseOrNull(userId);
        return id == null ? Set.of() : cache.get(id, this::load).plates();
    }

    /** The plates of the user with the country each is registered in, as {@link Plates#key} strings ({@code SE:ABC123}; ADR 0025 D9). */
    @Override
    public Set<String> countryPlateKeysOf(String userId) {
        UUID id = Uuids.parseOrNull(userId);
        return id == null ? Set.of() : cache.get(id, this::load).keys();
    }

    private Owned load(UUID userId) {
        List<PlateOwnerView> registered = plates.findByUserId(userId);
        return new Owned(
                registered.stream().map(PlateOwnerView::getPlate).map(Plates::normalize).collect(Collectors.toUnmodifiableSet()),
                registered.stream().map(ReadModelPlateDirectory::keyOf).collect(Collectors.toUnmodifiableSet()));
    }

    /** A row without a country (a view that predates it) is Swedish, like every plate before it carried its country. */
    private static String keyOf(PlateOwnerView view) {
        String country = view.getCountry() == null || view.getCountry().isBlank() ? Plates.DEFAULT_COUNTRY : view.getCountry();
        return Plates.key(country, Plates.normalize(view.getPlate()));
    }

    /** What one user owns, read once: the normalised plates, and the same with their countries. */
    private record Owned(Set<String> plates, Set<String> keys) {
    }
}
