package com.parkview.ruleengine.engine;

import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.ViolationType;

import java.time.Instant;
import java.util.UUID;

/**
 * What applies to one running parking session now, and when that changes (ADR 0026).
 *
 * @param sessionId    the session
 * @param mode         what applies now
 * @param dayType      the kind of day it is at the place (country module)
 * @param pricePerHour price per started hour of the place, null when free; the amount is not decided here, it is the tariff of the place
 * @param maxMinutes   stay limit now, null when there is none
 * @param permitType   the permit that is demanded now, null when none is
 * @param ruleLabel    label of the rule that decides the mode (operator's own words), null when the place's own parameters decide
 * @param limitAt      the moment the stay limit is reached (start + limit), null without a limit
 * @param violation    the open violation of this parking, null when there is none
 * @param graceEndsAt  the end of the grace period of that violation: the moment a fine is issued if nothing is corrected; null without a violation
 * @param nextChange   the next time what applies changes, within the next seven days; null when it does not
 */
public record ParkingStatus(UUID sessionId, ParkingMode mode, DayType dayType, Integer pricePerHour, Integer maxMinutes, String permitType,
                            String ruleLabel, Instant limitAt, ViolationType violation, Instant graceEndsAt, Change nextChange) {

    /** A coming change: from {@code at} on {@code mode} applies, with this limit. */
    public record Change(Instant at, ParkingMode mode, Integer maxMinutes, String ruleLabel) {
    }

    /**
     * The same status with the open violation of the parking: its type and the end of its grace. A no-parking violation makes the mode
     * {@link ParkingMode#PROHIBITED} and a wrong-permit one {@link ParkingMode#PERMIT_MISSING}, whatever the rules of the place alone say
     * (the spot decided it).
     */
    public ParkingStatus withViolation(ViolationType type, Instant graceUntil) {
        ParkingMode adjusted = switch (type) {
            case NO_PARKING -> ParkingMode.PROHIBITED;
            case WRONG_PERMIT -> ParkingMode.PERMIT_MISSING;
            default -> mode;
        };
        return new ParkingStatus(sessionId, adjusted, dayType, pricePerHour, maxMinutes, permitType, ruleLabel, limitAt, type, graceUntil, nextChange);
    }
}
