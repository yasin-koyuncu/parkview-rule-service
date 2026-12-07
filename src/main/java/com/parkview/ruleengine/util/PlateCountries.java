package com.parkview.ruleengine.util;

import com.parkview.platform.domain.PlateRules;
import com.parkview.platform.security.Plates;

/**
 * The country of a plate in an API request (ADR 0025 D9): the optional {@code country} parameter of an endpoint that takes a plate. Not
 * the country of a site or zone. Absent or blank means {@link Plates#DEFAULT_COUNTRY}, as for every plate that existed before a plate
 * carried its country.
 */
public final class PlateCountries {

    /** The pattern of the {@code country} request parameter: empty (as absent) or two ASCII letters in any case. */
    public static final String PARAMETER_PATTERN = "^([A-Za-z]{2})?$";

    private PlateCountries() {
    }

    /**
     * @param country what the request named, may be {@code null} or blank
     * @return the upper-case two-letter code, {@link Plates#DEFAULT_COUNTRY} when none was named
     * @throws IllegalArgumentException when it is named and is not two ASCII letters (the controllers validate with {@link #PARAMETER_PATTERN} first)
     */
    public static String of(String country) {
        if (country == null || country.isBlank()) {
            return Plates.DEFAULT_COUNTRY;
        }
        String normalized = PlateRules.normalizeCountryOrNull(country.trim());
        if (normalized == null) {
            throw new IllegalArgumentException("country is not a two-letter code");
        }
        return normalized;
    }
}
