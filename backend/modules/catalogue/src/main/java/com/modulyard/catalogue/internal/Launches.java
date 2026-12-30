package com.modulyard.catalogue.internal;

import static com.modulyard.catalogue.Catalogue.ITEM;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class Launches implements Daily {
    static final String APPROVE = "catalogue.item.approve_launch";
    private final DSLContext db;
    private final Company.Current companies;
    private final ObjectProvider<Records> records;

    Launches(DSLContext db, Company.Current companies, ObjectProvider<Records> records) {
        this.db = db;
        this.companies = companies;
        this.records = records;
    }

    void check(Draft draft) {
        var before = draft.before();
        var launch = draft.date("launchOn");
        if (before != null && before.get("launchedAt") != null) {
            if (!java.util.Objects.equals(launch, before.date("launchOn"))) draft.problem("launchOn", "This item has already been released.");
            return;
        }
        if (before != null && before.get("launchOn") != null && launch == null) {
            draft.problem("launchOn", "Use Cancel scheduled release to withdraw the launch.");
            return;
        }
        if (launch == null) return;
        if (!"DRAFT".equals(draft.text("state"))) draft.problem("state", "A scheduled item stays in draft until published.");
        if (launch.isBefore(companies.get().today()) && (before == null || !launch.equals(before.date("launchOn"))))
            draft.problem("launchOn", "Choose today or a later date.");
        draft.set("launchRequestedById", Actor.current().userId());
        if (Actor.current().userId() == null) draft.problem("launchOn", "A staff member must request a scheduled release.");
    }

    Optional<String> locked(Rec item) {
        return item.get("launchApprovedById") != null && item.get("launchedAt") == null
                ? Optional.of("The scheduled launch was approved. Withdraw it before changing these details.") : Optional.empty();
    }

    boolean pending(Rec item) { return item.get("launchOn") != null && item.get("launchedAt") == null; }

    void approve(Rec item) {
        if (Actor.current().userId() == null || Actor.current().userId().equals(item.get("launchRequestedById")))
            throw Problem.notAllowed("Another person must approve this launch.");
        records.getObject().set(ITEM, item.id(), Map.of("launchApprovedById", Actor.current().userId()), "scheduled release approved");
        if (!item.date("launchOn").isAfter(companies.get().today())) release(item.id());
    }

    void cancel(Rec item) {
        var values = new HashMap<String, Object>();
        values.put("launchOn", null);
        values.put("launchRequestedById", null);
        values.put("launchApprovedById", null);
        records.getObject().set(ITEM, item.id(), values, "scheduled release cancelled");
    }

    @Override
    public void run(LocalDate day) {
        for (var id : db.fetch("""
                SELECT id FROM catalogue.item WHERE state = 'DRAFT' AND archived_at IS NULL
                   AND launch_approved_by_id IS NOT NULL AND launched_at IS NULL AND launch_on <= ?::date
                 ORDER BY id FOR UPDATE
                """, day).getValues(0, UUID.class)) release(id);
    }

    private void release(UUID item) {
        records.getObject().set(ITEM, item, Map.of("state", "ACTIVE", "launchedAt", OffsetDateTime.now(ZoneOffset.UTC)), "scheduled release published");
    }
}
