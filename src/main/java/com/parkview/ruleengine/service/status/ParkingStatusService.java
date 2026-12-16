package com.parkview.ruleengine.service.status;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.ActiveSessionDirectory;
import com.parkview.ruleengine.client.ActiveSessionDirectory.ActiveSession;
import com.parkview.ruleengine.client.TariffDirectory;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.engine.ParkingStatus;
import com.parkview.ruleengine.engine.ParkingStatusEvaluator;
import com.parkview.ruleengine.engine.ParkingStatusEvaluator.Subject;
import com.parkview.ruleengine.repository.ViolationRepository;
import com.parkview.ruleengine.service.cache.RuleCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What applies to the running parkings of a plate now (ADR 0026): the rules decide the mode and the next change, the open violation of the
 * parking (if any) adds what is wrong and how long is left before a fine is issued.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ParkingStatusService {

    private final ActiveSessionDirectory sessions;
    private final RuleCacheService ruleCache;
    private final TariffDirectory tariffs;
    private final ParkingStatusEvaluator evaluator;
    private final ViolationRepository violations;
    private final Clock clock;

    /**
     * The status of every active parking of the plate, most recently started first.
     *
     * @param siteScope the sites the caller may see, or null for all (a driver sees their own plate everywhere); an empty collection sees none
     */
    public List<ParkingStatus> ofPlate(String country, String normalizedPlate, Collection<String> siteScope) {
        Instant now = clock.instant();
        return sessions.activeSessionsOf(country, normalizedPlate).stream()
                .filter(s -> siteScope == null || siteScope.contains(s.siteId()))
                .map(s -> statusOf(country, normalizedPlate, s, now))
                .toList();
    }

    /**
     * What the rules say about one running parking at {@code now}, without the open violation: the mode, the limit and when it is reached. For the
     * notice before the longest stay (ADR 0036), which looks at parkings that have no violation yet.
     */
    public ParkingStatus ruleStatusOf(String country, String plate, ActiveSession session, Instant now) {
        Place place = Place.of(session.siteId(), session.zoneId());
        return evaluator.evaluate(new Subject(session.id(), plate, country, place, session.startedAt()),
                ruleCache.rulesOf(place), ruleCache.placeOf(place), tariffs.pricePerHourOf(place).orElse(null), now);
    }

    private ParkingStatus statusOf(String country, String plate, ActiveSession session, Instant now) {
        ParkingStatus status = ruleStatusOf(country, plate, session, now);
        return openViolationOf(country, plate, session)
                .map(v -> status.withViolation(v.getViolationType(), v.getGraceUntil()))
                .orElse(status);
    }

    /** The open violation of this parking: one linked to the session, else one at its place; the one whose grace ends first. */
    private Optional<Violation> openViolationOf(String country, String plate, ActiveSession session) {
        List<Violation> open = session.zoneId() == null
                ? violations.findActiveByPlateAndSite(country, plate, session.siteId())
                : violations.findActiveByPlateAndSiteAndZone(country, plate, session.siteId(), session.zoneId());
        Comparator<Violation> byGrace = Comparator.comparing(Violation::getGraceUntil);
        return open.stream().filter(v -> Objects.equals(v.getSessionId(), session.id())).min(byGrace)
                .or(() -> open.stream().filter(v -> v.getSessionId() == null).min(byGrace));
    }
}
