package com.parkview.ruleengine.client.jpa;

import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.readmodel.ZoneRuleView;
import com.parkview.ruleengine.readmodel.ZoneRuleViewRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The mapping of the day types, stages and limit_from columns (ADR 0044) without a database; the read model itself is covered by ReadModelsTest. */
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
}
