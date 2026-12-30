package com.modulyard;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class ReportsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var me = owner.me().get("userId").asString();
        var report = owner.post("/api/saved-reports", Map.of("name", "Contacts", "shared", true, "definition", Map.of("source", "contacts.contact", "measures", List.of(Map.of("how", "COUNT"))))).ok().body().get("id").asString();
        owner.post("/api/saved-reports/" + report + "/outside", Map.of("title", "Our contacts")).ok();
        owner.post("/api/dashboards", Map.of("name", "Mine", "shared", true, "widgets", List.of())).ok();
        owner.post("/api/figure-alerts", Map.of("figure", "contacts.new_customers", "way", "ABOVE", "amount", 5)).ok();
        owner.put("/api/figure-review", Map.of("month", "2026-01-01", "summary", "A calm month", "parts", List.of(Map.of("figure", "contacts.new_customers")))).ok();
        owner.post("/api/goals", Map.of("name", "More customers", "figure", "contacts.new_customers", "way", "AT_LEAST", "amount", 50, "from", "2026-01-01", "to", "2026-12-31", "ownerId", me)).ok();
        owner.put("/api/figures/targets", Map.of("figure", "contacts.new_customers", "month", "2026-01-01", "amount", 5)).ok();
        owner.post("/api/report-emails", Map.of("savedId", report, "preset", "LAST_MONTH", "format", "PDF", "every", "MONTHLY", "onDay", 1, "receivers", List.of(me))).ok();
        // The weekly look writes these, and it needs two months of figures first.
        var all = IntegrationTest.everything();
        all.sql("INSERT INTO reports.unusual_week (company_id, ends_on) VALUES (?, '2026-01-04') ON CONFLICT DO NOTHING").param(owner.companyId()).update();
        all.sql("INSERT INTO reports.unusual (company_id, ends_on, figure, value, usual, away) VALUES (?, '2026-01-04', 'contacts.new_customers', 9, 2, 7) ON CONFLICT DO NOTHING").param(owner.companyId()).update();
    }
}
