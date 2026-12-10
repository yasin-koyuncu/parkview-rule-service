package com.parkview.ruleengine.service.violation;

import com.parkview.ruleengine.client.SpotDirectory;
import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.dto.response.MyPermitResponse;
import com.parkview.ruleengine.repository.PlatePermitRepository;
import com.parkview.ruleengine.service.cache.RuleCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * The permits a driver sees under Konto: those of the driver's own plates that have not ended, with the place in words. The plates come from the caller
 * (the plate directory, ADR 0011), never from the request, so a driver cannot read another plate's permits.
 */
@Service
@RequiredArgsConstructor
public class MyPermitService {

    private final PlatePermitRepository repository;
    private final RuleCacheService places;
    private final SpotDirectory spots;
    private final Clock clock;

    /** @param plateKeys {@code COUNTRY:PLATE} keys of the caller's plates ({@code Plates.key}) */
    @Transactional(readOnly = true)
    public List<MyPermitResponse> of(Collection<String> plateKeys) {
        var now = clock.instant();
        List<PlatePermit> found = new ArrayList<>();
        for (String key : plateKeys) {
            int colon = key.indexOf(':');
            if (colon <= 0 || colon == key.length() - 1) {
                continue;
            }
            found.addAll(repository.currentOf(key.substring(0, colon), key.substring(colon + 1), now));
        }
        return found.stream()
                .sorted(Comparator.comparing(PlatePermit::getValidFrom).thenComparing(PlatePermit::getPlate).thenComparing(PlatePermit::getId))
                .map(this::toResponse)
                .toList();
    }

    private MyPermitResponse toResponse(PlatePermit p) {
        String place = p.getZoneId() != null ? addressOf(places.zoneOf(p.getZoneId()).address())
                : p.getSiteId() != null ? addressOf(places.siteOf(p.getSiteId()).address()) : null;
        String spotLabel = p.getSpotId() == null ? null : spots.spotNumberOf(p.getSpotId()).filter(n -> !n.isBlank()).orElse(null);
        return new MyPermitResponse(p.getId(), p.getPlate(), p.getCountry(), p.getPermitType(), p.getSiteId(), p.getZoneId(), place,
                p.getSpotId(), spotLabel, p.getValidFrom(), p.getValidTo());
    }

    private static String addressOf(String address) {
        return address == null || address.isBlank() ? null : address;
    }
}
