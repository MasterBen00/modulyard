package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CustomerReportsTest extends IntegrationTest {

    private static void sell(Books books, String contact, LocalDate date, int price) {
        books.post("accounting.invoice", Map.of("contactId", contact, "date", date.toString(), "lines", List.of(Map.of("description", "Work", "quantity", 1, "price", price))));
    }

    @Test
    void salesByCountryAndCustomersWhoComeBack() {
        var owner = signUp("Traveller");
        var books = new Books(owner);
        var near = Fill.add(owner, "contacts.contact", Map.of("name", "Near", "kind", "ORGANISATION", "customer", true, "addresses", List.of(Map.of("purpose", "DELIVERY", "line1", "Road 1", "countryCode", "BD"))));
        var far = Fill.add(owner, "contacts.contact", Map.of("name", "Far", "kind", "ORGANISATION", "customer", true));
        var month = LocalDate.now().withDayOfMonth(1);
        sell(books, near, month.minusMonths(2), 100);
        sell(books, far, month.minusMonths(2), 60);
        sell(books, near, month.minusMonths(1), 40);
        var rows = owner.get("/api/reports/accounting.by_country?from=" + month.minusMonths(3) + "&to=" + month).ok().body().get("result").get("rows");
        assertThat(rows.get(0).get("values").get(0).asString()).isEqualTo("Bangladesh");
        assertThat(rows.get(0).get("values").get(3).asDouble()).isEqualTo(140);
        assertThat(rows.get(0).get("values").get(4).asDouble()).isEqualTo(70);
        assertThat(rows.get(1).get("values").get(1).isNull()).isTrue();
        var groups = owner.get("/api/reports/accounting.coming_back").ok().body().get("result").get("rows");
        assertThat(groups).hasSize(1);
        var values = groups.get(0).get("values");
        assertThat(values.get(1).asInt()).isEqualTo(2);
        assertThat(values.get(2).asInt()).isEqualTo(50);
        assertThat(values.get(3).asInt()).isZero();
        assertThat(values.get(4).isNull()).as("still to come").isTrue();
    }
}
