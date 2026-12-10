package com.parkview.ruleengine.service.violation;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.repository.FineRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/** What the violation lifecycle needs to know about fines already issued, so that {@link FineRepository} stays out of the lifecycle classes. */
@Component
@RequiredArgsConstructor
class FineHistory {

    private final FineRepository fines;

    /**
     * A fine of the plate (with its country) for the reason in the zone of the place, or, for a place without a zone, at its site outside the zones (a fine in a zone
     * does not count for the parts of the site outside the zones). Voided fines count: an operator decided about the stay already.
     */
    boolean finedRecently(Place place, ViolationType type, String country, String plate, Instant since) {
        return place.hasZone()
                ? fines.existsByCountryAndPlateAndZoneIdAndReasonAndIssuedAtGreaterThanEqual(country, plate, place.zoneId(), type, since)
                : fines.existsByCountryAndPlateAndSiteIdAndZoneIdIsNullAndReasonAndIssuedAtGreaterThanEqual(country, plate, place.siteId(),
                        type, since);
    }

    /** When the plate was fined for the reason at the place since {@code since} (same scope as {@link #finedRecently}), voided or not. */
    List<Instant> finesSince(Place place, ViolationType type, String country, String plate, Instant since) {
        return place.hasZone()
                ? fines.issuedAtOfZone(country, plate, place.zoneId(), type, since)
                : fines.issuedAtOfSite(country, plate, place.siteId(), type, since);
    }
}
