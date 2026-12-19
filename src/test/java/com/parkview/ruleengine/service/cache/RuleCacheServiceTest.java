package com.parkview.ruleengine.service.cache;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.client.ZoneRuleDirectory;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.service.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RuleCacheServiceTest {

    private static final String ZONE = "zone-1";

    private final ZoneRuleDirectory ruleDirectory = mock(ZoneRuleDirectory.class);
    private final ZoneDirectory zoneDirectory = mock(ZoneDirectory.class);
    private final SiteDirectory siteDirectory = mock(SiteDirectory.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-10-12T08:00:00Z"));
    private RuleCacheService cache;

    @BeforeEach
    void setUp() {
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        cache = new RuleCacheService(ruleDirectory, zoneDirectory, siteDirectory, TestFixtures.properties(), clock);
    }

    @Test
    void rulesAreLoadedOnceAndReloadedAfterTheTtl() {
        ZoneRule before = new ZoneRule(UUID.randomUUID(), ZONE, "old", 1, List.of(), null, Set.of(1), LocalTime.MIDNIGHT,
                LocalTime.of(23, 59), true, 30, false);
        ZoneRule after = new ZoneRule(UUID.randomUUID(), ZONE, "new", 1, List.of(), null, Set.of(1), LocalTime.MIDNIGHT,
                LocalTime.of(23, 59), true, 60, false);
        when(ruleDirectory.enabledRulesOf(ZONE)).thenReturn(List.of(before)).thenReturn(List.of(after));

        assertThat(cache.rulesOf(Place.of(ZONE, ZONE))).containsExactly(before);
        now.set(now.get().plus(Duration.ofSeconds(59)));
        assertThat(cache.rulesOf(Place.of(ZONE, ZONE))).containsExactly(before);
        verify(ruleDirectory, times(1)).enabledRulesOf(ZONE);

        now.set(now.get().plus(Duration.ofSeconds(2)));
        assertThat(cache.rulesOf(Place.of(ZONE, ZONE))).containsExactly(after);
        verify(ruleDirectory, times(2)).enabledRulesOf(ZONE);
    }

    @Test
    void zonesAreCachedAndDefaultedWhenUnknown() {
        ZoneInfo oslo = new ZoneInfo("Storgatan 1", 60, "NO", ZoneId.of("Europe/Oslo"));
        when(zoneDirectory.infoOf(ZONE)).thenReturn(Optional.of(oslo));
        when(zoneDirectory.infoOf("ghost")).thenReturn(Optional.empty());

        assertThat(cache.zoneOf(ZONE)).isEqualTo(oslo);
        assertThat(cache.zoneOf(ZONE)).isEqualTo(oslo);
        assertThat(cache.zoneOf("ghost")).isEqualTo(ZoneInfo.unknown());
        assertThat(cache.zoneOf("ghost")).isEqualTo(ZoneInfo.unknown());

        verify(zoneDirectory, times(1)).infoOf(ZONE);
        verify(zoneDirectory, times(1)).infoOf("ghost");
    }

    @Test
    void aZoneWithoutRulesIsCachedToo() {
        when(ruleDirectory.enabledRulesOf(ZONE)).thenReturn(List.of());

        assertThat(cache.rulesOf(Place.of(ZONE, ZONE))).isEmpty();
        assertThat(cache.rulesOf(Place.of(ZONE, ZONE))).isEmpty();

        verify(ruleDirectory, times(1)).enabledRulesOf(ZONE);
    }

    @Test
    void aRulesLoadThatWasRunningWhileTheSiteWasEvictedIsNotCached() {
        ZoneRule stale = rule("stale");
        ZoneRule fresh = rule("fresh");
        Place place = Place.of("site-1", ZONE);
        when(ruleDirectory.enabledRulesOf(ZONE)).thenAnswer(inv -> {
            cache.evict(Place.of("site-1", null));    // map.updated arrives while the old rows are being read
            return List.of(stale);
        }).thenReturn(List.of(fresh));

        assertThat(cache.rulesOf(place)).containsExactly(stale);
        assertThat(cache.rulesOf(place)).as("the stale read was not kept, the next observation reloads").containsExactly(fresh);
        assertThat(cache.rulesOf(place)).as("and the fresh read is kept").containsExactly(fresh);
        verify(ruleDirectory, times(2)).enabledRulesOf(ZONE);
    }

    @Test
    void aSiteRulesLoadThatWasRunningWhileTheSiteWasEvictedIsNotCached() {
        ZoneRule stale = rule("stale");
        ZoneRule fresh = rule("fresh");
        Place place = Place.of("site-1", null);
        when(ruleDirectory.enabledSiteRulesOf("site-1")).thenAnswer(inv -> {
            cache.evict(place);
            return List.of(stale);
        }).thenReturn(List.of(fresh));

        assertThat(cache.rulesOf(place)).containsExactly(stale);
        assertThat(cache.rulesOf(place)).containsExactly(fresh);
        verify(ruleDirectory, times(2)).enabledSiteRulesOf("site-1");
    }

    @Test
    void theMasterDataOfAZoneAndOfASiteIsNotCachedFromALoadThatOverlappedAnEviction() {
        ZoneInfo stale = ZoneInfo.unknown();
        when(zoneDirectory.infoOf(ZONE)).thenAnswer(inv -> {
            cache.evict(Place.of("site-1", ZONE));
            return Optional.of(stale);
        }).thenReturn(Optional.empty());
        when(siteDirectory.infoOf("site-1")).thenAnswer(inv -> {
            cache.evict(Place.of("site-1", null));
            return Optional.of(ZoneInfo.unknownSite());
        }).thenReturn(Optional.empty());

        cache.zoneOf(ZONE);
        cache.zoneOf(ZONE);
        cache.siteOf("site-1");
        cache.siteOf("site-1");

        verify(zoneDirectory, times(2)).infoOf(ZONE);
        verify(siteDirectory, times(2)).infoOf("site-1");
    }

    @Test
    void anEvictionThatNothingOverlappedStillLetsTheNextLoadBeCached() {
        when(ruleDirectory.enabledRulesOf(ZONE)).thenReturn(List.of(rule("one")));
        Place place = Place.of("site-1", ZONE);

        cache.rulesOf(place);
        cache.evict(place);
        cache.rulesOf(place);
        cache.rulesOf(place);

        verify(ruleDirectory, times(2)).enabledRulesOf(ZONE);
    }

    private static ZoneRule rule(String name) {
        return new ZoneRule(UUID.randomUUID(), ZONE, name, 1, List.of(), null, Set.of(1), LocalTime.MIDNIGHT, LocalTime.of(23, 59), true, 30, false);
    }
}
