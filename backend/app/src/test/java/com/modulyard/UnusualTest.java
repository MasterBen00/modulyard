package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What nobody asked about, but should look at. */
class UnusualTest extends IntegrationTest {

    @Autowired List<Jobs.Handler<?>> handlers;

    private static String of(Browser person, String key) {
        for (var r : person.get("/api/morning").ok().body()) if (r.get("key").asString().equals(key)) return r.toString();
        return "";
    }

    @Test
    @SuppressWarnings("unchecked")
    void aWeekFarFromTheOthersIsShownToWhoMaySeeTheFigure() throws Exception {
        var owner = signUp("Strange week");
        var today = LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
        var sunday = today.with(TemporalAdjusters.previous(DayOfWeek.SUNDAY));
        for (int week = 0; week <= 8; week++) for (int i = 0; i < (week == 0 ? 9 : 2); i++) {
            var id = Fill.add(owner, "contacts.contact", Map.of("name", "C" + week + "-" + i, "kind", "PERSON", "customer", true));
            everything().sql("UPDATE contacts.contact SET created_at = ?::date + interval '12 hours' WHERE id = ?::uuid").params(sunday.minusDays(1).minusWeeks(week), id).update();
        }
        assertThat(of(owner, "reports.unusual")).isEmpty();
        owner.daily();
        owner.daily();
        assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE company_id = ? AND kind = 'reports.unusual'").param(owner.companyId()).query(Integer.class).single()).isEqualTo(1);
        try (var ignored = Actor.enter(new Actor(null, owner.companyId(), null, true, Map.of()))) {
            var job = (Jobs.Handler<Object>) handlers.stream().filter(h -> h.kind().equals("reports.unusual")).findFirst().orElseThrow();
            job.run(json.readValue("{\"endsOn\": \"" + sunday + "\"}", job.payloadType()));
        }
        assertThat(of(owner, "reports.unusual")).contains("New customers: 9, much more than the usual 2", "/figures#contacts.new_customers");

        // The right to hear about them does not open the figures themselves.
        owner.post("/api/roles", Map.of("name", "Hears", "permissions", Map.of("reports.unusual.view", "ALL"))).ok();
        assertThat(of(addMember(owner, "Hears"), "reports.unusual")).isEmpty();
        assertThat(of(addMember(owner, "Staff"), "reports.unusual")).isEmpty();
    }

    @Test
    void aBillFarAboveTheOthersOfItsSupplierIsShown() {
        var owner = signUp("Odd bill");
        var books = new Books(owner);
        var mill = Fill.add(owner, "contacts.contact", Map.of("name", "Mill", "kind", "ORGANISATION", "supplier", true));
        var today = LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
        for (int i = 1; i <= 4; i++) bill(books, mill, today.minusDays(30L * i), "N" + i, 100 + i, true);
        bill(books, mill, today, "N5", 250, true);
        assertThat(of(owner, "accounting.odd_bill")).isEmpty();
        // A draft counts too, so that it is seen before it is paid.
        bill(books, mill, today, "N6", 1020, false);
        assertThat(of(owner, "accounting.odd_bill")).contains("Mill: 1020", "usually about 103");
    }

    private static void bill(Books books, String supplier, LocalDate date, String reference, int price, boolean post) {
        Map<String, Object> values = Map.of("contactId", supplier, "date", date.toString(), "reference", reference, "lines", List.of(Map.of("description", "Cloth", "price", price)));
        if (post) books.post("accounting.bill", values);
        else books.add("accounting.bill", values);
    }
}
