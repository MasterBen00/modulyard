package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BuildTest extends IntegrationTest {

    private static Map<String, Object> of(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    @Test
    void onlyWhatGoesTogetherGetsOnAQuote() {
        var d = new SalesDesk(signUp("Builds"));
        var unit = Fill.add(d.owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc", "decimals", 0));
        var desk = Fill.add(d.owner, "catalogue.item", Map.of("kind", "SERVICE", "unitId", unit, "name", "Desk", "state", "ACTIVE", "salesPrice", 100));
        var lamp = Fill.add(d.owner, "catalogue.item", Map.of("kind", "SERVICE", "unitId", unit, "name", "Lamp", "state", "ACTIVE", "salesPrice", 30));
        var values = of("name", "Our desk", "itemId", desk,
                "questions", List.of(of("question", "Top", "kind", "CHOICE"), of("question", "Legs", "kind", "CHOICE"), of("question", "Width", "kind", "NUMBER", "least", 100, "most", 200, "step", 20, "eachPrice", "0.5"), of("question", "Light", "kind", "CHOICE", "optional", true)),
                "choices", List.of(of("question", "Top", "name", "Oak", "extra", 40), of("question", "Top", "name", "Glass"), of("question", "Legs", "name", "Black"), of("question", "Legs", "name", "White", "extra", -5), of("question", "Light", "name", "With lamp", "extra", 25, "itemId", lamp, "itemQuantity", 2)),
                "rules", List.of(of("choice", "oak", "kind", "ONLY_WITH", "other", "Black"), of("choice", "Glass", "kind", "NOT_WITH", "other", "With lamp", "why", "The lamp needs holes.")));
        var wrong = new HashMap<>(values);
        wrong.put("rules", List.of(of("choice", "Pine", "kind", "NOT_WITH", "other", "Black")));
        d.owner.post("/api/records/sales.build", wrong).is(422);
        var build = Fill.add(d.owner, "sales.build", values);
        var customer = Fill.add(d.owner, "contacts.contact", Map.of("name", "Rima", "kind", "PERSON", "customer", true));
        var quote = d.draft("sales.quote", of("contactId", customer), List.of(SalesDesk.work("Advice", 10)));
        var road = "/api/sales/builds/" + build;

        var view = d.owner.post(road + "/try", of("type", "sales.quote", "record", quote, "answers", of("Top", "Oak"))).ok().body();
        assertThat(view.get("ready").asBoolean()).isFalse();
        assertThat(view.get("questions").get(1).get("choices").get(1).get("blocked").asString()).isEqualTo("Oak only goes with Black.");
        assertThat(view.get("questions").get(1).get("choices").get(0).get("blocked").isNull()).isTrue();
        view = d.owner.post(road + "/try", of("type", "sales.quote", "record", quote, "answers", of("Top", "Glass", "Light", "With lamp", "Width", "110"))).ok().body();
        assertThat(view.get("questions").get(3).get("problem").asString()).isEqualTo("The lamp needs holes.");
        assertThat(view.get("questions").get(2).get("problem").asString()).startsWith("It comes in steps of 20");

        d.owner.post(road + "/use", of("type", "sales.quote", "record", quote, "quantity", 3, "answers", of("Top", "Oak", "Legs", "White", "Width", "160"))).is(422);
        d.owner.post(road + "/use", of("type", "sales.quote", "record", quote, "quantity", 3, "answers", of("Top", "Oak", "Legs", "Black", "Width", "160", "Light", "With lamp"))).ok();
        var lines = d.get("sales.quote", quote).get("lines");
        assertThat(lines).hasSize(3);
        assertThat(lines.get(1).get("description").asString()).isEqualTo("Desk: Oak, Black, Width 160, With lamp");
        // 100 for the desk, 40 for oak, 160 times 0.5 and 25 for the lamp.
        assertThat(Books.number(lines.get(1).get("price"))).isEqualByComparingTo("245");
        assertThat(Books.number(lines.get(2).get("quantity"))).isEqualByComparingTo("6");
        assertThat(Books.number(lines.get(2).get("price"))).isEqualByComparingTo("0");
    }
}
