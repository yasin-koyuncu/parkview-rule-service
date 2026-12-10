package com.parkview.ruleengine.dto.response;

import com.parkview.ruleengine.engine.ParkingStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "What applies to a running parking now, and when that changes (ADR 0026). The client shows it and never works it out itself.")
public record ParkingStatusResponse(
        UUID sessionId,
        @Schema(description = "What applies now", allowableValues = {"PAID", "FREE", "FREE_TIMED", "PERMIT_OK", "PERMIT_MISSING", "PROHIBITED"}) String mode,
        @Schema(description = "The kind of day at the place, by the country's rules", allowableValues = {"WEEKDAY", "DAY_BEFORE_HOLIDAY", "HOLIDAY"}) String dayType,
        @Schema(description = "Price per started hour at the place; null when free") Integer pricePerHour,
        @Schema(description = "Stay limit in minutes now; null when there is none") Integer maxMinutes,
        @Schema(description = "Permit type that is demanded now (resident, disabled, ev, loading); null when none") String permitType,
        @Schema(description = "Label of the rule that decides the mode, in the operator's words; null when the place's own settings decide") String ruleLabel,
        @Schema(description = "When the stay limit is reached; null without a limit") Instant limitAt,
        @Schema(description = "Type of the open violation of this parking, null when there is none",
                allowableValues = {"NO_PARKING", "WRONG_VEHICLE_TYPE", "WRONG_PERMIT", "OVERSTAY", "BOUNDARY_EXCEEDED"}) String violation,
        @Schema(description = "When the grace period of that violation ends: a fine is issued then if it is not corrected; null without a violation") Instant graceEndsAt,
        @Schema(description = "The next change of what applies, within seven days; null when none") Change nextChange
) {

    @Schema(description = "From `at` on, `mode` applies with this limit")
    public record Change(Instant at, String mode, Integer maxMinutes, String ruleLabel) {
    }

    public static ParkingStatusResponse of(ParkingStatus s) {
        Change next = s.nextChange() == null ? null
                : new Change(s.nextChange().at(), s.nextChange().mode().name(), s.nextChange().maxMinutes(), s.nextChange().ruleLabel());
        return new ParkingStatusResponse(s.sessionId(), s.mode().name(), s.dayType().name(), s.pricePerHour(), s.maxMinutes(), s.permitType(),
                s.ruleLabel(), s.limitAt(), s.violation() == null ? null : s.violation().name(), s.graceEndsAt(), next);
    }
}
