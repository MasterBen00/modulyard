package com.modulyard.platform.internal.jobs;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.internal.ActorLookup;
import com.modulyard.platform.internal.developer.WorkWatch;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Takes waiting jobs and runs them. Several copies of the app can do this side by side. */
@Component
@EnableScheduling
public class JobWorker {

    private static final Logger log = LoggerFactory.getLogger(JobWorker.class);
    private static final int MAX_ATTEMPTS = 6;

    private record Waiting(UUID id, UUID companyId, UUID userId, String kind, String payload, int attempts) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final ActorLookup people;
    private final Map<String, Jobs.Handler<?>> handlers;

    JobWorker(DSLContext db, TransactionTemplate transaction, JsonMapper json, List<Jobs.Handler<?>> handlers, ActorLookup people) {
        this.people = people;
        this.db = db;
        this.transaction = transaction;
        this.json = json;
        this.handlers = handlers.stream().collect(Collectors.toMap(Jobs.Handler::kind, Function.identity()));
    }

    /** Emails, the work of the morning, work on many files or rows, and everything else each have their own line, so a sign-in email never waits for a long report. Within a line the order stays. */
    private enum Line { ALL, EMAIL, DAILY, LONG, OTHER }

    // The first run waits as well. In tests it would take a job at the start that a test is about to run itself.
    @Scheduled(initialDelayString = "${modulyard.jobs.delay:1s}", fixedDelayString = "${modulyard.jobs.delay:1s}")
    public void runEmails() { run(Line.EMAIL); }

    @Scheduled(initialDelayString = "${modulyard.jobs.delay:1s}", fixedDelayString = "${modulyard.jobs.delay:1s}")
    public void runMorning() { run(Line.DAILY); }

    @Scheduled(initialDelayString = "${modulyard.jobs.delay:1s}", fixedDelayString = "${modulyard.jobs.delay:1s}")
    public void runLong() { run(Line.LONG); }

    @Scheduled(initialDelayString = "${modulyard.jobs.delay:1s}", fixedDelayString = "${modulyard.jobs.delay:1s}")
    public void runOthers() { run(Line.OTHER); }

    /** All of it, one after another, for tests. */
    public void runWaiting() { run(Line.ALL); }

    private void run(Line line) {
        for (Waiting job; (job = take(line)) != null; ) run(job);
    }

    /** Finished work is kept for 30 days. */
    @Scheduled(initialDelayString = "${modulyard.jobs.delay:1m}", fixedDelayString = "1h")
    public void tidy() {
        asWorker(() -> db.execute("DELETE FROM platform.job WHERE status = 'done' AND finished_at < now() - interval '30 days'"));
    }

    private Waiting take(Line line) {
        return asWorker(() -> db.resultQuery("""
                UPDATE platform.job SET status = 'running', attempts = attempts + 1,
                       run_at = now() + interval '10 minutes'
                 WHERE id = (SELECT id FROM platform.job
                              WHERE status IN ('waiting', 'running') AND run_at <= now()
                                AND CASE ?::text WHEN 'EMAIL' THEN kind = 'email' WHEN 'DAILY' THEN kind = 'daily' WHEN 'LONG' THEN (kind LIKE 'long.%' OR kind IN ('import', 'trial.copy-files', 'trial.remove-files'))
                                    WHEN 'OTHER' THEN kind NOT IN ('email', 'daily', 'import', 'trial.copy-files', 'trial.remove-files') AND kind NOT LIKE 'long.%' ELSE true END
                              ORDER BY run_at, id LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING id, company_id, user_id, kind, payload::text, attempts
                """, line.name()).fetchOne(r -> new Waiting(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class),
                        r.get(3, String.class), r.get(4, String.class), r.get(5, Integer.class))));
    }

    private void run(Waiting job) {
        // A person's job runs with the access they have now, not the access they had when they started it.
        var actor = job.userId() == null ? new Actor(null, job.companyId(), null, true, Map.of())
                : people.actor(job.userId(), job.companyId(), null);
        try (var ignored = Actor.enter(actor); var watched = WorkWatch.start("JOB", job.kind())) {
            try {
                handle(handlers.get(job.kind()), job.payload());
            } catch (Exception e) {
                if (watched != null) watched.ended(e.getClass().getSimpleName(), false);
                throw e;
            }
        } catch (Exception e) {
            // The mail server says what is wrong in one line. Where in the code it happened helps nobody.
            if (e instanceof MailException) log.warn("Job {} ({}) failed on attempt {}: {}", job.id(), job.kind(), job.attempts(), oneLine(e));
            else log.warn("Job {} ({}) failed on attempt {}", job.id(), job.kind(), job.attempts(), e);
            boolean stop = job.attempts() >= MAX_ATTEMPTS;
            // Wait longer after each failure: 10 s, 40 s, 90 s and so on.
            asWorker(() -> db.execute("""
                    UPDATE platform.job SET status = ?, error = ?, run_at = now() + make_interval(secs => ?),
                           finished_at = CASE WHEN ? THEN now() END WHERE id = ?::uuid
                    """, stop ? "failed" : "waiting", e.getClass().getSimpleName() + ": " + e.getMessage(),
                    10 * job.attempts() * job.attempts(), stop, job.id()));
            return;
        }
        // The payload can hold private links, so it is not kept.
        asWorker(() -> db.execute("""
                UPDATE platform.job SET status = 'done', payload = '{}', error = NULL, finished_at = now()
                 WHERE id = ?::uuid""", job.id()));
    }

    static String oneLine(Exception e) {
        var text = String.valueOf(e.getMessage()).strip();
        return text.lines().findFirst().orElse(text).replaceFirst(";\\s*$", "");
    }

    private <T> void handle(Jobs.Handler<T> handler, String payload) throws Exception {
        if (handler == null) throw new IllegalStateException("No handler for this kind of job");
        handler.run(json.readValue(payload, handler.payloadType()));
    }

    private <T> T asWorker(java.util.function.Supplier<T> work) {
        return transaction.execute(status -> {
            db.execute("SELECT set_config('modulyard.worker', 'on', true)");
            return work.get();
        });
    }
}
