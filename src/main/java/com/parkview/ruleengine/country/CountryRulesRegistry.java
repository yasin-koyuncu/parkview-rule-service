package com.parkview.ruleengine.country;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Finds the {@link CountryRules} of a country: its own module, else the generic rules. */
@Component
public class CountryRulesRegistry {

    private final Map<String, CountryRules> byCountry = new HashMap<>();
    private final CountryRules generic;

    public CountryRulesRegistry(List<CountryRules> modules, GenericRules generic) {
        this.generic = generic;
        modules.stream().filter(m -> m != generic).forEach(m -> byCountry.put(m.country().toUpperCase(Locale.ROOT), m));
    }

    public CountryRules forCountry(String country) {
        return country == null ? generic : byCountry.getOrDefault(country.trim().toUpperCase(Locale.ROOT), generic);
    }
}
