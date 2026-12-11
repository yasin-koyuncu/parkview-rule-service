package com.parkview.ruleengine.dto.request;

import com.parkview.platform.domain.validation.ValidCountryPlate;
import com.parkview.platform.security.Plates;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "Grants a permit to a plate")
@ValidCountryPlate(country = "country", plate = "plate")
public record CreatePermitRequest(
        @Schema(description = "Plate; spaces and dashes are ignored. It must fit the plate format of its country", example = "ABC 123")
        @NotBlank
        String plate,

        @Schema(description = "Permit type as configured on the permit spots (parking_spots.permit_type)", example = "resident")
        @NotBlank @Size(max = 64)
        String permitType,

        @Schema(description = "Zone the permit is valid in; omit for the whole site. The zone's site is used when siteId is omitted")
        @Size(max = 64)
        String zoneId,

        @Schema(description = "Start of validity; defaults to now")
        Instant validFrom,

        @Schema(description = "End of validity (exclusive); omit for unlimited")
        Instant validTo,

        @Schema(description = "Site the permit is valid at; omit (and omit zoneId) for every site, administrators only")
        @Size(max = 64)
        String siteId,

        @Schema(description = "Registration country of the plate, ISO 3166-1 alpha-2 (ADR 0025 D9); omitted: SE. Not the country of the site",
                example = "SE", defaultValue = "SE")
        String country,

        @Schema(description = "Reserved parking: the one spot the permit covers (and no other). Its site and zone are used; a siteId or zoneId given "
                + "with it must be those of the spot (422 spot.otherPlace). Omit for a permit that covers a zone, a site or every site")
        UUID spotId
) {

    /** An absent country is Swedish, as every plate was before it carried its country; the plate is then checked against the Swedish format. */
    public CreatePermitRequest {
        country = country == null || country.isBlank() ? Plates.DEFAULT_COUNTRY : country.trim();
    }

    /** Same without a spot: a permit for a zone, a site or every site. */
    public CreatePermitRequest(String plate, String permitType, String zoneId, Instant validFrom, Instant validTo, String siteId, String country) {
        this(plate, permitType, zoneId, validFrom, validTo, siteId, country, null);
    }

    /** Same without a site, as sent before ADR 0009: the site is that of the zone, or every site without a zone. */
    public CreatePermitRequest(String plate, String permitType, String zoneId, Instant validFrom, Instant validTo) {
        this(plate, permitType, zoneId, validFrom, validTo, null, null, null);
    }

    /** Same without a country: a Swedish plate. */
    public CreatePermitRequest(String plate, String permitType, String zoneId, Instant validFrom, Instant validTo, String siteId) {
        this(plate, permitType, zoneId, validFrom, validTo, siteId, null, null);
    }
}
