package com.parkview.ruleengine.client.jpa;

import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.readmodel.ZoneRuleView;
import com.parkview.ruleengine.readmodel.ZoneRuleViewRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The mapping of the day types, stages and limit_from columns (ADR 0044) and of the validity dates and season (ADR 0047) without a database; the
 * read model itself is covered by ReadModelsTest.
 */
class JpaZoneRuleDirectoryMappingTest {

    private final ZoneRuleViewRepository views = mock(ZoneRuleViewRepository.class);
    private final JpaZoneRuleDirectory directory = new JpaZoneRuleDirectory(views, JsonMapper.builder().build());

    private static ZoneRuleView view(String dayTypes, String stages, String limitFrom) {
        try {
            var constructor = ZoneRuleView.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            ZoneRuleView v = constructor.newInstance();
            ReflectionTestUtils.setField(v, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(v, "zoneId", "z1");
            ReflectionTestUtils.setField(v, "label", "Disc");
            ReflectionTestUtils.setField(v, "startTime", "08:00:00");
            ReflectionTestUtils.setField(v, "endTime", "18:00:00");
            ReflectionTestUtils.setField(v, "weekdays", new Integer[]{1, 2, 3, 4, 5});
            ReflectionTestUtils.setField(v, "dayTypes", dayTypes == null ? null : dayTypes.split(","));
            ReflectionTestUtils.setField(v, "stages", stages);
            ReflectionTestUtils.setField(v, "limitFrom", limitFrom);
            ReflectionTestUtils.setField(v, "dailyCap", new BigDecimal("90"));
            return v;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<ZoneRule> read(ZoneRuleView... found) {
        when(views.findByZoneIdAndEnabledTrue("z1")).thenReturn(List.of(found));
        return directory.enabledRulesOf("z1");
    }

    @Test
    void aLegacyRuleHasNoDayTypesAndNoStagesAndCountsFromArrival() {
        ZoneRule rule = read(view(null, null, null)).get(0);

        assertThat(rule.dayTypes()).isNull();
        assertThat(rule.stages()).isNull();
        assertThat(rule.limitFrom()).isEqualTo(LimitFrom.ARRIVAL);
    }

    @Test
    void dayTypesStagesAndLimitFromAreRead() {
        ZoneRule rule = read(view("WEEKDAY,DAY_BEFORE_HOLIDAY",
                "[{\"minutes\":120,\"kind\":\"DISC\"},{\"minutes\":null,\"kind\":\"FEE\",\"pricePerHour\":15}]", "WINDOW_START")).get(0);

        assertThat(rule.dayTypes()).containsExactlyInAnyOrder(DayType.WEEKDAY, DayType.DAY_BEFORE_HOLIDAY);
        assertThat(rule.stages()).containsExactly(
                new RuleStage(120, RuleStage.Kind.DISC, null),
                new RuleStage(null, RuleStage.Kind.FEE, new BigDecimal("15")));
        assertThat(rule.limitFrom()).isEqualTo(LimitFrom.WINDOW_START);
        assertThat(rule.dailyCap()).isEqualByComparingTo("90");
        assertThat(rule.definedMaxMinutes()).isZero();
        assertThat(rule.definesMaxMinutes()).isTrue();
    }

    @Test
    void aRuleWithUnreadableDayTypesOrStagesIsSkippedNotReadAsALegacyRule() {
        assertThat(read(view("WEEKDAY,FUNDAY", null, null))).isEmpty();
        assertThat(read(view(null, "not json", null))).isEmpty();
    }

    private static ZoneRuleView withValidity(ZoneRuleView v, String validFrom, String validTo, String seasonFrom, String seasonTo) {
        ReflectionTestUtils.setField(v, "validFrom", validFrom);
        ReflectionTestUtils.setField(v, "validTo", validTo);
        ReflectionTestUtils.setField(v, "seasonFrom", seasonFrom);
        ReflectionTestUtils.setField(v, "seasonTo", seasonTo);
        return v;
    }

    @Test
    void aRuleWithoutValidityColumnsIsInForceEveryDay() {
        ZoneRule rule = read(view(null, null, null)).get(0);

        assertThat(rule.validFrom()).isNull();
        assertThat(rule.validTo()).isNull();
        assertThat(rule.seasonFrom()).isNull();
        assertThat(rule.seasonTo()).isNull();
        assertThat(rule.hasValidity()).isFalse();
    }

    @Test
    void validityDatesAndSeasonAreRead() {
        ZoneRule rule = read(withValidity(view(null, null, null), "2026-12-28", "2028-03-31", "11-01", "03-31")).get(0);

        assertThat(rule.validFrom()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(rule.validTo()).isEqualTo(LocalDate.of(2028, 3, 31));
        assertThat(rule.seasonFrom()).isEqualTo(MonthDay.of(11, 1));
        assertThat(rule.seasonTo()).isEqualTo(MonthDay.of(3, 31));
        assertThat(rule.hasValidity()).isTrue();
    }

    @Test
    void oneSideOfTheDatesCanBeEmpty() {
        ZoneRule from = read(withValidity(view(null, null, null), "2026-12-28", null, null, null)).get(0);
        ZoneRule to = read(withValidity(view(null, null, null), null, "2027-03-31", null, null)).get(0);

        assertThat(from.validFrom()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(from.validTo()).isNull();
        assertThat(to.validFrom()).isNull();
        assertThat(to.validTo()).isEqualTo(LocalDate.of(2027, 3, 31));
    }

    @Test
    void blankValidityColumnsAreNoLimit() {
        ZoneRule rule = read(withValidity(view(null, null, null), " ", "", " ", "")).get(0);

        assertThat(rule.hasValidity()).isFalse();
    }

    @Test
    void aRuleWithAnUnreadableDateOrSeasonIsSkippedNotReadAsInForceEveryDay() {
        assertThat(read(withValidity(view(null, null, null), "28/12/2026", null, null, null))).isEmpty();
        assertThat(read(withValidity(view(null, null, null), null, "2027-02-29", null, null))).isEmpty();
        assertThat(read(withValidity(view(null, null, null), null, null, "13-01", "03-31"))).isEmpty();
        assertThat(read(withValidity(view(null, null, null), null, null, "11-01", "04-31"))).isEmpty();
        assertThat(read(withValidity(view(null, null, null), null, null, "1-5", "03-31"))).isEmpty();
        assertThat(read(withValidity(view(null, null, null), null, null, "02-29", "03-31"))).isEmpty();
    }

    @Test
    void aSeasonWithOnlyOneSideIsSkipped() {
        assertThat(read(withValidity(view(null, null, null), null, null, "11-01", null))).isEmpty();
        assertThat(read(withValidity(view(null, null, null), null, null, null, "03-31"))).isEmpty();
    }

    @Test
    void anUnreadableRuleDoesNotHideTheReadableOnesNextToIt() {
        ZoneRuleView good = withValidity(view(null, null, null), "2026-12-28", null, null, null);
        ZoneRuleView bad = withValidity(view(null, null, null), "not a date", null, null, null);

        assertThat(read(bad, good)).singleElement().satisfies(rule -> assertThat(rule.validFrom()).isEqualTo(LocalDate.of(2026, 12, 28)));
    }

    // ---- validityCases of rule-cases.json, the table mapping-service validates its input against (ADR 0047)

    static Stream<Arguments> validityCases() {
        try (InputStream in = JpaZoneRuleDirectoryMappingTest.class.getResourceAsStream("/rule-cases.json")) {
            JsonNode table = JsonMapper.builder().build().readTree(in).get("validityCases");
            return Stream.of(table).flatMap(cases -> {
                List<Arguments> list = new java.util.ArrayList<>();
                cases.forEach(c -> list.add(Arguments.of(c.get("name").asString(), c)));
                return list.stream();
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String text(JsonNode c, String field) {
        return c.get(field).isNull() ? null : c.get(field).asString();
    }

    /**
     * The table says what mapping-service accepts. A row it accepts must be read here with the same dates and season; a row it refuses with a
     * date or season error is one this reader would skip too; a backwards range is refused by a database check before it can be read, but if it
     * were read, no day is inside it.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("validityCases")
    void everyRowOfTheValidityTableIsReadTheWayMappingServiceMeansIt(String name, JsonNode c) {
        ZoneRuleView v = withValidity(view(null, null, null), text(c, "validFrom"), text(c, "validTo"), text(c, "seasonFrom"), text(c, "seasonTo"));
        List<ZoneRule> read = read(v);

        if (c.get("valid").booleanValue()) {
            assertThat(read).hasSize(1);
            ZoneRule rule = read.get(0);
            assertThat(rule.validFrom()).isEqualTo(text(c, "validFrom") == null ? null : LocalDate.parse(text(c, "validFrom")));
            assertThat(rule.validTo()).isEqualTo(text(c, "validTo") == null ? null : LocalDate.parse(text(c, "validTo")));
            assertThat(rule.seasonFrom()).isEqualTo(text(c, "seasonFrom") == null ? null : MonthDay.parse("--" + text(c, "seasonFrom")));
            assertThat(rule.seasonTo()).isEqualTo(text(c, "seasonTo") == null ? null : MonthDay.parse("--" + text(c, "seasonTo")));
        } else if ("zoneRule.validityOrder".equals(c.get("error").asString())) {
            assertThat(read).hasSize(1);
            LocalDate from = LocalDate.parse(text(c, "validFrom"));
            for (int d = -3; d <= 3; d++) {
                assertThat(read.get(0).inForceOn(from.plusDays(d))).as("day " + d).isFalse();
            }
        } else {
            assertThat(read).isEmpty();
        }
    }
}
