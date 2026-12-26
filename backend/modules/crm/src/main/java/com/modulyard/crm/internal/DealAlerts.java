package com.modulyard.crm.internal;

import com.modulyard.crm.Crm;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Tells owners each morning about deals that stand still. The same thing is not repeated within a week. */
@Component
class DealAlerts implements Daily {

    private static final int AGAIN_AFTER = 7;

    private final DSLContext db;
    private final Notifications notifications;
    private final Company.Current companies;

    DealAlerts(DSLContext db, Notifications notifications, Company.Current companies) {
        this.db = db;
        this.notifications = notifications;
        this.companies = companies;
    }

    @Override
    public void run(LocalDate today) {
        var deals = db.fetch("WITH now_there AS (SELECT ?::date AS today, ?::text AS zone) SELECT d.id, d.name, d.owner_id, p.idle_days, " + Deals.NO_NEXT_STEP + ", " + Deals.LAST_ACTIVITY
                + " FROM crm.deal d CROSS JOIN now_there JOIN crm.pipeline p ON p.id = d.pipeline_id WHERE d.state = 'OPEN' AND d.archived_at IS NULL AND d.owner_id IS NOT NULL ORDER BY d.id", today, companies.get().timeZone().getId());
        for (var deal : deals) {
            boolean noNextStep = deal.get(4, Boolean.class);
            var idle = Deals.alerts(false, deal.get(5, LocalDate.class), deal.get(3, Integer.class), today);
            var news = new ArrayList<String>();
            if (tell(deal.get(0, UUID.class), "NO_NEXT_STEP", noNextStep, today)) news.add("No next step");
            if (tell(deal.get(0, UUID.class), "IDLE", !idle.isEmpty(), today)) news.addAll(idle);
            if (!news.isEmpty()) notifications.remind(Notifications.Kind.ALERT, List.of(deal.get(2, UUID.class)), deal.get(1) + ": " + String.join(". ", news), Crm.DEAL, deal.get(0, UUID.class));
        }
    }

    private boolean tell(UUID deal, String kind, boolean wrong, LocalDate today) {
        // Once it is put right it starts afresh, so it can be told about again.
        if (!wrong) {
            db.execute("DELETE FROM crm.deal_alert WHERE deal_id = ?::uuid AND kind = ?", deal, kind);
            return false;
        }
        return db.execute("INSERT INTO crm.deal_alert (company_id, deal_id, kind, told_on) VALUES (?::uuid, ?::uuid, ?, ?::date) ON CONFLICT (company_id, deal_id, kind) DO UPDATE SET told_on = excluded.told_on WHERE crm.deal_alert.told_on <= excluded.told_on - ?::int",
                Actor.current().requireCompany(), deal, kind, today, AGAIN_AFTER) > 0;
    }
}
