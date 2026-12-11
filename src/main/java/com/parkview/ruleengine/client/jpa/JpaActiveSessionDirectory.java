package com.parkview.ruleengine.client.jpa;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.ActiveSessionDirectory;
import com.parkview.ruleengine.readmodel.SessionView;
import com.parkview.ruleengine.readmodel.SessionViewRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
class JpaActiveSessionDirectory implements ActiveSessionDirectory {

    private final SessionViewRepository sessions;

    /**
     * A voided session (an operator corrected a wrong one) is not active: it must not cause an overstay. Always limited to the
     * site, so a spot without a zone never sees a session of another site.
     */
    @Override
    public Optional<Instant> startOfActiveSession(String country, String normalizedPlate, Place place) {
        return activeSession(country, normalizedPlate, place).map(SessionView::getStartedAt);
    }

    @Override
    public Optional<UUID> idOfActiveSession(String country, String normalizedPlate, Place place) {
        return activeSession(country, normalizedPlate, place).map(SessionView::getId);
    }

    private Optional<SessionView> activeSession(String country, String normalizedPlate, Place place) {
        if (!place.hasSite()) {
            return Optional.empty();
        }
        return place.hasZone()
                ? sessions.findFirstByCountryAndPlateAndSiteIdAndZoneIdAndEndedAtIsNullAndVoidedAtIsNullOrderByStartedAtDesc(
                        country, normalizedPlate, place.siteId(), place.zoneId())
                : sessions.findFirstByCountryAndPlateAndSiteIdAndEndedAtIsNullAndVoidedAtIsNullOrderByStartedAtDesc(
                        country, normalizedPlate, place.siteId());
    }

    @Override
    public List<ActiveSession> activeSessionsOf(String country, String normalizedPlate) {
        return sessions.findByCountryAndPlateAndEndedAtIsNullAndVoidedAtIsNullOrderByStartedAtDesc(country, normalizedPlate).stream()
                .map(s -> new ActiveSession(s.getId(), s.getSiteId(), s.getZoneId(), s.getStartedAt()))
                .toList();
    }
}
