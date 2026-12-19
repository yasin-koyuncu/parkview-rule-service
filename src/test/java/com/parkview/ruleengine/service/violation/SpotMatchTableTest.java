package com.parkview.ruleengine.service.violation;

import com.parkview.ruleengine.domain.value.BoundaryCheckResult;
import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.geometry.Point;
import com.parkview.ruleengine.geometry.Polygon;
import com.parkview.ruleengine.service.TestFixtures;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which spot a vehicle stands in, against the table that detection-service ({@code tests/test_spot_match_cases.py}) is tested against too
 * (review F12). {@code spot-match-cases.json} is one of three identical copies (parkview-e2e {@code contracts/}, this module,
 * detection-service {@code tests/fixtures/}). The two geometric matchers do not give the same answer for every vehicle; the table pins what
 * each says today and where they disagree, so aligning them later is a visible change of the table and not a silent drift.
 */
class SpotMatchTableTest {

    private final BoundaryService service = new BoundaryService(TestFixtures.properties());

    private static JsonNode table() throws Exception {
        try (InputStream in = SpotMatchTableTest.class.getResourceAsStream("/spot-match-cases.json")) {
            return new ObjectMapper().readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Polygon polygon(JsonNode coordinates) {
        List<Point> points = new ArrayList<>();
        for (JsonNode pair : coordinates) {
            points.add(new Point(pair.get(0).asDouble(), pair.get(1).asDouble()));
        }
        return new Polygon(points);
    }

    private static String textOrNull(JsonNode node) {
        return node.isNull() ? null : node.asText();
    }

    @Test
    void theTableHasTheCasesThatMatter() throws Exception {
        JsonNode cases = table().get("cases");
        assertThat(cases.size()).isGreaterThanOrEqualTo(10);
        boolean anyDisagreement = false;
        for (JsonNode c : cases) {
            anyDisagreement |= !c.get("agree").asBoolean();
        }
        assertThat(anyDisagreement).as("the disagreements of review F12 are the point of the table").isTrue();
    }

    @Test
    void everyVehicleOfTheTableStandsInTheSpotAndFitsAsTheRuleServiceColumnSays() throws Exception {
        for (JsonNode c : table().get("cases")) {
            List<ParkingSpot> spots = new ArrayList<>();
            for (JsonNode s : c.get("spots")) {
                spots.add(new ParkingSpot(UUID.nameUUIDFromBytes(s.get("id").asText().getBytes(StandardCharsets.UTF_8)),
                        "site-1", "zone-1", s.get("id").asText(), "paid", null, polygon(s.get("polygon")), 0, 0, 0));
            }
            Optional<BoundaryCheckResult> result = service.check(polygon(c.get("vehicle")), spots);
            JsonNode expected = c.get("ruleService");
            String name = c.get("name").asText();

            assertThat(result.map(r -> r.spot().spotNumber()).orElse(null)).as(name).isEqualTo(textOrNull(expected.get("spot")));
            if (!expected.get("insideLines").isNull()) {
                assertThat(result.orElseThrow().insideLines()).as(name).isEqualTo(expected.get("insideLines").asBoolean());
            }
        }
    }

    @Test
    void theAgreeFlagSaysWhetherTheTwoColumnsNameTheSameSpot() throws Exception {
        for (JsonNode c : table().get("cases")) {
            String detection = textOrNull(c.get("detection").get("spot"));
            String rules = textOrNull(c.get("ruleService").get("spot"));
            assertThat(c.get("agree").asBoolean()).as(c.get("name").asText()).isEqualTo(java.util.Objects.equals(detection, rules));
        }
    }
}
