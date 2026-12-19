package com.parkview.ruleengine.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicLookupSaltGuardTest {

    private static PublicLookupProperties properties(String salt, boolean require) {
        return new PublicLookupProperties(5, Duration.ofMinutes(15), Duration.ofDays(30), salt, require, "0 35 3 * * *", 1000);
    }

    @Test
    void noSaltIsAcceptedWhenNothingRequiresOne() {
        var local = new MockEnvironment();
        local.setActiveProfiles("local");

        assertThatCode(() -> new PublicLookupSaltGuard(properties("", false), new MockEnvironment())).doesNotThrowAnyException();
        assertThatCode(() -> new PublicLookupSaltGuard(properties("", false), local)).doesNotThrowAnyException();
    }

    @Test
    void theProdAndProductionProfilesRefuseToStartWithoutASalt() {
        for (String profile : new String[]{"prod", "production"}) {
            var env = new MockEnvironment();
            env.setActiveProfiles(profile);
            for (String salt : new String[]{"", "   ", null}) {
                assertThatThrownBy(() -> new PublicLookupSaltGuard(properties(salt, false), env))
                        .isInstanceOf(IllegalStateException.class).hasMessageContaining("PUBLIC_LOOKUP_HASH_SALT");
            }
        }
    }

    @Test
    void theExplicitSwitchRefusesAMissingSaltInAnyProfile() {
        assertThatThrownBy(() -> new PublicLookupSaltGuard(properties("", true), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aSaltPassesEvenInProduction() {
        var env = new MockEnvironment();
        env.setActiveProfiles("prod");

        assertThatCode(() -> new PublicLookupSaltGuard(properties("a-long-random-secret", false), env)).doesNotThrowAnyException();
        assertThatCode(() -> new PublicLookupSaltGuard(properties("a-long-random-secret", true), new MockEnvironment()))
                .doesNotThrowAnyException();
    }
}
