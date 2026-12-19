package com.parkview.ruleengine.config;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Fails the start when the address hash of the public fine page has no key ({@code PUBLIC_LOOKUP_HASH_SALT} not set): without one the
 * stored value is a plain SHA-256 of the address, which can be worked out for an IPv4 address (2^32 values), and the rows link an address
 * to a fine number. The guard is on when the active profile is {@code prod} or {@code production}, or when
 * {@code parkview.public-lookup.require-hash-salt=true}; it is off otherwise, so local runs and tests are unaffected.
 */
@Component
public class PublicLookupSaltGuard {

    static final Profiles PRODUCTION = Profiles.of("prod", "production");

    public PublicLookupSaltGuard(PublicLookupProperties properties, Environment environment) {
        validate(properties, environment);
    }

    static void validate(PublicLookupProperties properties, Environment environment) {
        boolean required = properties.requireHashSalt() || environment.acceptsProfiles(PRODUCTION);
        if (required && (properties.hashSalt() == null || properties.hashSalt().isBlank())) {
            throw new IllegalStateException("parkview.public-lookup.hash-salt must be set in production "
                    + "(set PUBLIC_LOOKUP_HASH_SALT to a long random secret): without it the address hash can be worked out");
        }
    }
}
