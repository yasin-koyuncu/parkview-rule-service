package com.parkview.ruleengine.dto.request;

import com.parkview.platform.domain.validation.ValidCountryPlate;
import com.parkview.platform.security.Plates;
import jakarta.validation.constraints.NotBlank;

/**
 * The proof on the public fine page (ADR 0020): the plate, typed as printed (spaces, dashes and case do not matter), and the country that
 * registered it (ADR 0025 D9). A plate of another country is another plate, so the fine of a Norwegian plate is not found with the same
 * text as a Swedish one.
 *
 * @param country ISO 3166-1 alpha-2 in any case; omitted: {@code SE}
 */
@ValidCountryPlate(country = "country", plate = "plate")
public record PublicFineLookupRequest(@NotBlank String plate, String country) {

    /** An absent country is Swedish, as every plate was before it carried its country; the plate is then checked against the Swedish format. */
    public PublicFineLookupRequest {
        country = country == null || country.isBlank() ? Plates.DEFAULT_COUNTRY : country.trim();
    }

    /** Same without a country: a Swedish plate. */
    public PublicFineLookupRequest(String plate) {
        this(plate, null);
    }
}
