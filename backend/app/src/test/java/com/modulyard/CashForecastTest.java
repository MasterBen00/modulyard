package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Today;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CashForecastTest extends IntegrationTest {

    @Test
    void theForecastAddsWhatIsKnownAndAnAuditorSeesItWithoutChangingAnything() {
        var b = new Books(signUp("Forecast"));
        var today = Today.in(java.time.ZoneId.of("Asia/Dhaka"));
        var shop = b.add("contacts.contact", Map.of("name", "Shop", "kind", "ORGANISATION", "customer", true));
        var mill = b.add("contacts.contact", Map.of("name", "Mill", "kind", "ORGANISATION", "supplier", true));
        // Late already, so it is expected in the first week.
        b.post("accounting.invoice", Map.of("contactId", shop, "date", today.minusDays(40).toString(), "dueOn", today.minusDays(10).toString(), "lines", List.of(Map.of("description", "Work", "price", 100))));
        var monthly = b.post("accounting.invoice", Map.of("contactId", shop, "date", today.toString(), "dueOn", today.plusDays(8).toString(), "lines", List.of(Map.of("description", "Care", "price", 30))));
        b.post("accounting.bill", Map.of("contactId", mill, "date", today.toString(), "dueOn", today.plusDays(8).toString(), "reference", "7", "lines", List.of(Map.of("description", "Cloth", "price", 250))));
        b.add("accounting.repeat", Map.of("name", "Care", "invoiceId", monthly, "every", "WEEK", "startsOn", today.plusDays(7).toString(), "post", false));

        var report = b.report("cash_forecast", "weeks=4");
        assertThat(b.figure(report, "Week 1", 4)).isEqualByComparingTo("100");
        // 30 comes and 250 goes; the first copy is paid 8 days after day 7.
        assertThat(b.figure(report, "Week 2", 4)).isEqualByComparingTo("-120");
        assertThat(b.figure(report, "Week 3", 4)).isEqualByComparingTo("-90");
        assertThat(b.figure(report, "Week 4", 4)).isEqualByComparingTo("-60");
        assertThat(report.get("problem").asString()).contains("runs out");
        // Customers who pay a week later move the money, and never the bills.
        var late = b.report("cash_forecast", "weeks=4&late=7");
        assertThat(b.figure(late, "Week 2", 4)).isEqualByComparingTo("-150");

        var auditor = addMember(b.owner, "Auditor");
        auditor.get("/api/reports/accounting.cash_forecast?weeks=4").ok();
        auditor.get("/api/reports/accounting.balance_sheet?on=" + today).ok();
        auditor.get("/api/records/accounting.invoice/" + monthly).ok();
        auditor.post("/api/records/accounting.invoice", Map.of("contactId", shop, "lines", List.of(Map.of("description", "x", "price", 1)))).is(403);
        auditor.post("/api/records/accounting.invoice/" + monthly + "/actions/credit").is(403);
        auditor.get("/api/accounting/settings").ok();
        auditor.put("/api/accounting/settings", Map.of("paymentDays", 1, "reminderDays", List.of())).is(403);
    }
}
