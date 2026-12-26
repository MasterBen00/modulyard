package com.modulyard.platform.internal.jobs;

import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import java.time.LocalDate;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Queues one job per company and kind of daily work, so one failure does not stop the rest. */
@Component
public class DailyWork implements Jobs.Handler<DailyWork.Payload> {

    private static final int HOUR = 7;

    record Payload(String work, LocalDate day) {}

    private final List<Daily> all;
    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    DailyWork(org.springframework.beans.factory.ObjectProvider<Daily> all, DSLContext db, TransactionTemplate transaction, JsonMapper json) {
        this.all = all.stream().toList();
        this.db = db;
        this.transaction = transaction;
        this.json = json;
    }

    @Scheduled(initialDelayString = "${modulyard.jobs.delay:1m}", fixedDelayString = "10m")
    public void queue() {
        transaction.executeWithoutResult(s -> {
            db.execute("SELECT set_config('modulyard.worker', 'on', true)");
            var due = db.fetch("""
                    UPDATE platform.company SET daily_on = (now() AT TIME ZONE time_zone)::date
                     WHERE daily_on IS DISTINCT FROM (now() AT TIME ZONE time_zone)::date AND extract(hour FROM now() AT TIME ZONE time_zone) >= ?
                    RETURNING id, daily_on""", HOUR);
            for (var company : due) for (var work : all) {
                db.execute("INSERT INTO platform.job (company_id, kind, payload) VALUES (?::uuid, ?, ?::jsonb)", company.get(0), kind(),
                        json.writeValueAsString(new Payload(name(work), company.get(1, LocalDate.class))));
            }
        });
    }

    @Override public String kind() { return "daily"; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) {
        all.stream().filter(d -> name(d).equals(payload.work())).forEach(d -> transaction.executeWithoutResult(s -> d.run(payload.day())));
    }

    private static String name(Daily work) {
        return org.springframework.aop.support.AopUtils.getTargetClass(work).getSimpleName();
    }
}
