package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The sizes come from the published tables, and the chart limits from the differences between values. */
class SampleSizesTest extends IntegrationTest {

    @Test
    void aSampleDecidesAboutTheWholeLot() {
        var owner = signUp("Samples");
        var w = new Workshop(owner);
        var bolt = w.item("Bolt", 1);
        w.add(Workshop.PLAN, Map.of("name", "Bolts", "itemId", bolt, "moment", "RECEIPT", "sample", "A250", "questions", List.of(Map.of("question", "Width", "least", 9, "most", 11))));
        w.receive(Stockroom.line(bolt, 1000, "cost", 1));
        var check = w.waiting(bolt).getFirst();
        // Lot 501 to 1,200 is letter J: 80 pieces, and at AQL 2.5 at most 5 may be bad.
        assertThat(check.get("values").get("sampleSize").asInt()).isEqualTo(80);
        assertThat(check.get("values").get("mostBad").asInt()).isEqualTo(5);
        var id = check.get("id").asString();
        var answers = List.of(Map.of("id", w.get(Workshop.CHECK, check.get("id").asString()).get("values").get("answers").get(0).get("id").asString(), "measured", 10));
        assertThat(w.decide(id, Map.of("answers", answers, "accept", 1000)).status()).isEqualTo(422);
        assertThat(w.decide(id, Map.of("answers", answers, "accept", 1000, "bad", 6)).body().toString()).contains("Too many of the sample");
        w.decide(id, Map.of("answers", answers, "accept", 1000, "bad", 5)).ok();
        assertThat(w.get(Workshop.CHECK, id).get("values").get("foundBad").asInt()).isEqualTo(5);
        // Five pieces are as many as the smallest sample here, so all are looked at.
        w.receive(Stockroom.line(bolt, 5, "cost", 1));
        assertThat(w.waiting(bolt).getFirst().get("values").get("sampleSize").isNull()).isTrue();
    }

    @Test
    void aChartShowsWhatStandsOut() {
        var owner = signUp("Charts");
        var w = new Workshop(owner);
        var bolt = w.item("Bolt", 1);
        var plan = w.add(Workshop.PLAN, Map.of("name", "Bolts", "itemId", bolt, "moment", "RECEIPT", "questions", List.of(Map.of("question", "Width", "least", 9, "most", 11))));
        for (var width : List.of("10.0", "10.1", "9.9", "10.0", "10.1", "10.0", "9.9", "10.0", "10.1", "10.9")) {
            w.receive(Stockroom.line(bolt, 1, "cost", 1));
            var check = w.waiting(bolt).getFirst();
            w.decide(check.get("id").asString(), Map.of("answers", List.of(Map.of("id", w.get(Workshop.CHECK, check.get("id").asString()).get("values").get("answers").get(0).get("id").asString(), "measured", width)), "accept", 1)).ok();
        }
        var chart = owner.get("/api/manufacturing/quality-plans/" + plan + "/charts").ok().body().get(0);
        assertThat(chart.get("points")).hasSize(10);
        // The mean is 10.1 and the values move by 0.1889 on average, so the usual range is 10.1 plus and minus 0.5024.
        assertThat(chart.get("to").asString()).startsWith("10.602");
        assertThat(chart.get("points").valueStream().filter(p -> !p.get("odd").isNull()).map(p -> p.get("value").asString()).toList()).containsExactly("10.9");
        assertThat(chart.get("capability").asString()).isEqualTo("1.79");
    }
}
