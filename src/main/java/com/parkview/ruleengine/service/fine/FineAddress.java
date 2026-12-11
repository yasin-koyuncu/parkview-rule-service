package com.parkview.ruleengine.service.fine;

import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.FineEvidence;
import com.parkview.ruleengine.repository.FineEvidenceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * The address a person reads for a fine: the address of its zone, else of its site (ADR 0009). The addresses frozen with the
 * evidence when the fine was issued win over the zone and the site as they are now, as in {@link FineEvidenceService#explain}.
 * Also the name of its site, as it is now (what a driver calls the area). A place that is gone, or has a blank address or name, gives
 * {@code null}: both are a courtesy and never make a call fail.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FineAddress {

    private final FineEvidenceRepository evidence;
    private final ZoneDirectory zones;
    private final SiteDirectory sites;

    /**
     * What a person reads about where a fine was issued.
     *
     * @param address  the address of the zone, else of the site; {@code null} when neither has one
     * @param siteName the name of the site; {@code null} when the site is gone or has no name
     */
    public record Place(String address, String siteName) {
    }

    public Place of(Fine fine) {
        return new Place(addressOf(fine), sites.nameOf(fine.getSiteId()).orElse(null));
    }

    private String addressOf(Fine fine) {
        Optional<FineEvidence> frozen = evidence.findById(fine.getId());
        String zone = frozen.isPresent() ? frozen.get().getZoneAddress()
                : fine.getZoneId() == null ? null : zones.addressOf(fine.getZoneId()).orElse(null);
        if (hasText(zone)) {
            return zone;
        }
        String site = frozen.isPresent() ? frozen.get().getSiteAddress() : sites.addressOf(fine.getSiteId()).orElse(null);
        return hasText(site) ? site : null;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
