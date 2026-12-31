package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Takes each person of an audience through steps: a mail, a wait, a question with two ways on. Steps only lead forward, so everybody arrives.
 * The mails are campaigns, so consent, quiet hours, weekly limits and returned mail work as everywhere.
 */
@Component
class Journeys implements Jobs.Handler<Journeys.Work> {

    static final String KIND = "marketing.journey";

    record Work(UUID company, UUID journey, UUID run) {}
    private record Step(UUID id, int index, Map<String, Object> values) {
        String kind() { return (String) values.get("kind"); }
        String name() { return (String) values.get("name"); }
        int number(String field) { return values.get(field) instanceof Number n ? n.intValue() : 0; }
    }
    record StepView(UUID id, String name, String kind, long here, long passed, long yes, long no) {}
    record PersonView(UUID contact, String name, String state, String step, OffsetDateTime dueAt, String reason, String mailState, String mailNote) {}
    record View(Map<String, Long> people, List<StepView> steps, List<PersonView> latest) {}

    private static final Duration TURN = Duration.ofSeconds(10);
    private static final Set<String> USABLE = Set.of("SCHEDULED", "SENDING", "PAUSED");
    private static final int MOST_STEPS = 50;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final Audiences audiences;
    private final Campaigns campaigns;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Notifications notifications;
    private final Access access;

    Journeys(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, Audiences audiences, Campaigns campaigns, Company.Current companies, Jobs jobs, Notifications notifications, Access access) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.audiences = audiences;
        this.campaigns = campaigns;
        this.companies = companies;
        this.jobs = jobs;
        this.notifications = notifications;
        this.access = access;
    }

    // Setting it up

    private void check(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        var steps = d.lines("steps");
        if (steps.size() > MOST_STEPS) d.problem("steps", "Use at most " + MOST_STEPS + " steps.");
        var places = new HashMap<String, Integer>();
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).get("name") instanceof String name && places.putIfAbsent(key(name), i) != null) d.problem("steps." + i + ".name", "Another step has this name.");
        for (int i = 0; i < steps.size(); i++) {
            var s = steps.get(i);
            var at = "steps." + i + ".";
            for (var field : List.of("otherwise", "nextStep")) if (s.get(field) instanceof String to && !to.isBlank()) {
                var place = places.get(key(to));
                if (place == null) d.problem(at + field, "There is no step with this name.");
                else if (place <= i) d.problem(at + field, "Go on to a later step. Nobody can go back.");
            }
            switch (String.valueOf(s.get("kind"))) {
                case "MAIL" -> {
                    if (s.get("campaignId") == null) d.problem(at + "campaignId", "Choose the campaign with the mail.");
                    else if (!Boolean.TRUE.equals(db.resultQuery("SELECT for_journeys FROM marketing.campaign WHERE id = ?::uuid", s.get("campaignId")).fetchOne(0, Boolean.class))) d.problem(at + "campaignId", "Choose a campaign that has \"Only used in journeys\" ticked.");
                }
                case "WAIT" -> {
                    if (!(s.get("days") instanceof Number days && days.intValue() > 0) && !(s.get("hours") instanceof Number hours && hours.intValue() > 0)) d.problem(at + "days", "Say how long to wait.");
                }
                case "IF" -> {
                    if (s.get("question") == null) d.problem(at + "question", "Choose what to look at.");
                    if ("AUDIENCE".equals(s.get("question")) && s.get("audienceId") == null) d.problem(at + "audienceId", "Choose an audience.");
                    if (!(s.get("otherwise") instanceof String to) || to.isBlank()) d.problem(at + "otherwise", "Say where to go when the answer is no.");
                }
                case "TELL" -> { if (s.get("memberId") == null) d.problem(at + "memberId", "Choose who is told."); }
                default -> {}
            }
        }
    }

    private static String key(String name) { return name.strip().toLowerCase(java.util.Locale.ROOT); }

    private static List<Step> steps(Rec journey) {
        var lines = journey.lines("steps");
        return java.util.stream.IntStream.range(0, lines.size()).mapToObj(i -> new Step((UUID) lines.get(i).get("id"), i, lines.get(i))).toList();
    }

    // The buttons

    private void start(Rec journey) {
        var steps = steps(journey);
        if (steps.isEmpty()) throw Problem.conflict("Add a step first.");
        Access.allContacts();
        boolean first = journey.is("state", "DRAFT");
        for (var s : steps) {
            if (!s.kind().equals("MAIL")) continue;
            var campaign = records.getObject().get(CAMPAIGN, (UUID) s.values().get("campaignId"));
            if (campaign.is("state", "DRAFT")) campaigns.schedule(campaign.id(), null);
            else if (!USABLE.contains(campaign.text("state"))) throw Problem.conflict("The campaign \"" + campaign.text("name") + "\" was stopped. Copy it and use the copy.");
        }
        if (first && journey.yes("onlyNew")) admit(journey, steps.getFirst().id(), "BEFORE", audiences.choose(audiences.get(journey.link("audienceId")), null, Integer.MAX_VALUE));
        set(journey.id(), first ? "started" : "continued", "state", "RUNNING", "stopReason", null, "startedAt", first ? OffsetDateTime.now() : journey.get("startedAt"));
        work(journey.id());
    }

    private void set(UUID id, String action, Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        records.getObject().set(JOURNEY, id, values, action);
    }

    private void work(UUID id) {
        var run = db.fetchSingle("UPDATE marketing.journey SET run = gen_random_uuid(), looked_at = NULL WHERE id = ?::uuid RETURNING run", id).get(0, UUID.class);
        jobs.add(KIND, new Work(Actor.current().requireCompany(), id, run));
    }

    private void pause(UUID id, String why) {
        set(id, why == null ? "paused" : "paused by itself: " + why, "state", "PAUSED", "stopReason", why);
        db.execute("UPDATE marketing.journey SET run = NULL WHERE id = ?::uuid", id);
        var journey = records.getObject().get(JOURNEY, id);
        if (why != null && journey.link("ownerId") != null) notifications.remind(Notifications.Kind.ALERT, List.of(journey.link("ownerId")), "Journey \"" + journey.text("name") + "\" was paused. " + why, JOURNEY, id);
    }

    private void end(Rec journey) {
        db.execute("UPDATE marketing.journey_person SET state = 'LEFT', reason = 'The journey was ended.', ended_at = now() WHERE journey_id = ?::uuid AND state = 'ON_WAY'", journey.id());
        set(journey.id(), "ended", "state", "ENDED");
        db.execute("UPDATE marketing.journey SET run = NULL WHERE id = ?::uuid", journey.id());
    }

    // The way

    @Override public String kind() { return KIND; }
    @Override public Class<Work> payloadType() { return Work.class; }

    @Override
    public void run(Work work) {
        try (var ignored = Actor.enter(Actor.system(work.company()))) {
            var end = OffsetDateTime.now().plus(TURN);
            var known = new HashMap<UUID, Set<UUID>>();
            Function<UUID, Set<UUID>> members = id -> known.computeIfAbsent(id, a -> audiences.choose(audiences.get(a), null, Integer.MAX_VALUE).stream().map(Audiences.Pick::contact).collect(Collectors.toSet()));
            if (!Boolean.TRUE.equals(transaction.execute(s -> look(work, members)))) return;
            while (OffsetDateTime.now().isBefore(end)) if (!Boolean.TRUE.equals(transaction.execute(s -> one(work, members)))) break;
            transaction.executeWithoutResult(s -> {
                if (mine(work) == null) return;
                // New people and goals are looked for once an hour. Whoever is due sooner is served sooner.
                jobs.addAt(KIND, work, db.fetchSingle("SELECT least(now() + interval '1 hour', greatest(now(), coalesce(min(due_at), now() + interval '1 hour'))) FROM marketing.journey_person WHERE journey_id = ?::uuid AND state = 'ON_WAY'", work.journey()).get(0, OffsetDateTime.class));
            });
        }
    }

    private Rec mine(Work work) {
        // One journey at a time in each company, so two of them never wait for each other's mails.
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('marketing.journey ' || ?, 0))", work.company().toString());
        var run = db.fetchOne("SELECT run FROM marketing.journey WHERE id = ?::uuid AND state = 'RUNNING' FOR UPDATE", work.journey());
        return run == null || !work.run().equals(run.get(0)) ? null : records.getObject().get(JOURNEY, work.journey());
    }

    /** Lets new people in and sees who reached the goal, at most every 55 minutes. @return false when this chain is over */
    private boolean look(Work work, Function<UUID, Set<UUID>> members) {
        var journey = mine(work);
        if (journey == null) return false;
        if (db.execute("UPDATE marketing.journey SET looked_at = now() WHERE id = ?::uuid AND (looked_at IS NULL OR looked_at < now() - interval '55 minutes')", journey.id()) == 0) return true;
        var steps = steps(journey);
        if (steps.isEmpty()) {
            pause(journey.id(), "It has no steps.");
            return false;
        }
        var goal = journey.link("goalId") == null ? Set.<UUID>of() : members.apply(journey.link("goalId"));
        if (!goal.isEmpty()) db.execute("UPDATE marketing.journey_person SET state = 'GOAL', ended_at = now() WHERE journey_id = ?::uuid AND state = 'ON_WAY' AND contact_id = ANY(?::uuid[])", journey.id(), goal.toArray(UUID[]::new));
        admit(journey, steps.getFirst().id(), "ON_WAY", audiences.choose(audiences.get(journey.link("audienceId")), null, Integer.MAX_VALUE).stream().filter(p -> p.included() && !goal.contains(p.contact())).toList());
        return true;
    }

    private void admit(Rec journey, UUID step, String state, List<Audiences.Pick> picks) {
        var company = Actor.current().requireCompany();
        var in = picks.stream().filter(Audiences.Pick::included).toList();
        for (int i = 0; i < in.size(); i += 500) {
            var batch = db.batch("INSERT INTO marketing.journey_person (company_id, journey_id, contact_id, consent_id, state, step_id, due_at) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?::uuid, now()) ON CONFLICT (company_id, journey_id, contact_id) DO NOTHING");
            for (var p : in.subList(i, Math.min(i + 500, in.size()))) batch = batch.bind(company, journey.id(), p.contact(), p.consent(), state, step);
            batch.execute();
        }
    }

    /** One step of one person. @return false when nobody is due */
    private boolean one(Work work, Function<UUID, Set<UUID>> members) {
        var journey = mine(work);
        if (journey == null) return false;
        var p = db.fetchOne("SELECT id, contact_id, consent_id, step_id, message_id FROM marketing.journey_person WHERE journey_id = ?::uuid AND state = 'ON_WAY' AND due_at <= now() ORDER BY due_at, id LIMIT 1 FOR UPDATE", journey.id());
        if (p == null) return false;
        UUID id = p.get(0, UUID.class), contact = p.get(1, UUID.class);
        var steps = steps(journey);
        var step = steps.stream().filter(s -> s.id().equals(p.get(3))).findFirst().orElse(null);
        if (step == null) return leave(id, "LEFT", "The next step was taken out of the journey.");
        // The same order as sending does it: first the permission, then the campaign.
        var may = db.fetchSingle("SELECT state = 'ALLOWED' AND blocked IS NULL, email FROM marketing.consent WHERE id = ?::uuid FOR UPDATE", p.get(2));
        if (!may.get(0, Boolean.class)) return leave(id, "LEFT", "Does not want mail any more, or the address does not work.");
        if (db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", contact) == null) return leave(id, "LEFT", "The contact was archived.");
        if (journey.link("goalId") != null && members.apply(journey.link("goalId")).contains(contact)) return leave(id, "GOAL", null);

        Boolean yes = null;
        var due = OffsetDateTime.now();
        switch (step.kind()) {
            case "MAIL" -> {
                var campaign = (UUID) step.values().get("campaignId");
                var state = db.fetchSingle("SELECT state FROM marketing.campaign WHERE id = ?::uuid FOR UPDATE", campaign).get(0, String.class);
                if (!USABLE.contains(state)) {
                    pause(journey.id(), "The campaign of step \"" + step.name() + "\" does not run.");
                    return false;
                }
                db.execute("UPDATE marketing.journey_person SET message_id = ?::uuid WHERE id = ?::uuid", campaigns.addOne(campaign, contact, p.get(2, UUID.class), may.get(1, String.class), journey.text("name")), id);
            }
            case "WAIT" -> due = due.atZoneSameInstant(companies.get().timeZone()).plusDays(step.number("days")).plusHours(step.number("hours")).toOffsetDateTime();
            case "IF" -> yes = answer(step, p.get(4, UUID.class), contact, members);
            case "TELL" -> {
                var name = db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", contact).get(0, String.class);
                var text = (String) step.values().get("text");
                notifications.remind(Notifications.Kind.TASK, List.of((UUID) step.values().get("memberId")), (text == null || text.isBlank() ? step.name() : text.strip()) + ": " + name, "contacts.contact", contact);
            }
            default -> {}
        }
        db.execute("INSERT INTO marketing.journey_pass (company_id, person_id, step_id, yes) VALUES (?::uuid, ?::uuid, ?::uuid, ?::boolean) ON CONFLICT DO NOTHING", work.company(), id, step.id(), yes);
        if (step.kind().equals("END")) return leave(id, "DONE", null);
        var to = (String) step.values().get(Boolean.FALSE.equals(yes) ? "otherwise" : "nextStep");
        var next = to != null && !to.isBlank() ? steps.stream().filter(s -> s.index() > step.index() && key(s.name()).equals(key(to))).findFirst().orElse(null) : step.index() + 1 < steps.size() ? steps.get(step.index() + 1) : null;
        if (next == null) return leave(id, "DONE", null);
        db.execute("UPDATE marketing.journey_person SET step_id = ?::uuid, due_at = ?::timestamptz WHERE id = ?::uuid", next.id(), due, id);
        return true;
    }

    private boolean answer(Step step, UUID message, UUID contact, Function<UUID, Set<UUID>> members) {
        var question = (String) step.values().get("question");
        if (question.equals("AUDIENCE")) return members.apply((UUID) step.values().get("audienceId")).contains(contact);
        var column = switch (question) { case "CLICKED" -> "clicked_at"; case "REPLIED" -> "replied_at"; default -> "coalesce(opened_at, clicked_at)"; };
        return message != null && db.fetchSingle("SELECT " + column + " IS NOT NULL FROM marketing.message WHERE id = ?::uuid", message).get(0, Boolean.class);
    }

    private boolean leave(UUID person, String state, String why) {
        db.execute("UPDATE marketing.journey_person SET state = ?, reason = ?, ended_at = now() WHERE id = ?::uuid", state, why, person);
        return true;
    }

    View view(UUID id) {
        var journey = access.see(JOURNEY, id);
        var here = db.fetch("SELECT step_id, count(*) FROM marketing.journey_person WHERE journey_id = ?::uuid AND state = 'ON_WAY' GROUP BY 1", id).intoMap(r -> r.get(0, UUID.class), r -> r.get(1, Long.class));
        var passed = db.fetch("SELECT s.step_id, count(*), count(*) FILTER (WHERE s.yes), count(*) FILTER (WHERE NOT s.yes) FROM marketing.journey_pass s JOIN marketing.journey_person p ON p.id = s.person_id WHERE p.journey_id = ?::uuid GROUP BY 1", id).intoMap(r -> r.get(0, UUID.class));
        var steps = steps(journey);
        var names = steps.stream().collect(Collectors.toMap(Step::id, Step::name));
        boolean all = Actor.current().scopeOf("contacts.contact.view").filter(s -> s == com.modulyard.platform.Scope.ALL).isPresent();
        return new View(db.fetch("SELECT state, count(*) FROM marketing.journey_person WHERE journey_id = ?::uuid GROUP BY 1", id).intoMap(r -> r.get(0, String.class), r -> r.get(1, Long.class)),
                steps.stream().map(s -> {
                    var r = passed.get(s.id());
                    return new StepView(s.id(), s.name(), s.kind(), here.getOrDefault(s.id(), 0L), r == null ? 0 : r.get(1, Long.class), r == null ? 0 : r.get(2, Long.class), r == null ? 0 : r.get(3, Long.class));
                }).toList(),
                !all ? List.of() : db.resultQuery("""
                        SELECT p.contact_id, c.name, p.state, p.step_id, p.due_at, p.reason, m.state, m.note
                          FROM marketing.journey_person p JOIN contacts.contact c ON c.id = p.contact_id
                          LEFT JOIN marketing.message m ON m.company_id = p.company_id AND m.id = p.message_id
                         WHERE p.journey_id = ?::uuid AND p.state <> 'BEFORE'
                         ORDER BY coalesce(p.ended_at, p.entered_at) DESC, p.id LIMIT 100
                        """, id).fetch(r -> new PersonView(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class),
                        "ON_WAY".equals(r.get(2)) ? names.get(r.get(3, UUID.class)) : null, r.get(4, OffsetDateTime.class),
                        r.get(5, String.class), r.get(6, String.class), r.get(7, String.class))));
    }

    @RestController
    @RequestMapping("/api/m/marketing/journeys")
    static class Web {

        private final Journeys journeys;

        Web(Journeys journeys) { this.journeys = journeys; }

        @GetMapping("/{id}")
        @Transactional(readOnly = true)
        public View view(@PathVariable UUID id) { return journeys.view(id); }
    }

    @Configuration
    static class Setup {

        @Bean
        RecordType marketingJourney(Journeys journeys) {
            return new RecordType(JOURNEY, "Journey", "Journeys", "marketing.journey", "name", Field.text("name", "Name").asRequired().searchable(),
                    Field.choice("state", "State", "DRAFT", "Draft", "RUNNING", "Running", "PAUSED", "Paused", "ENDED", "Ended").asReadOnly(), Field.link("audienceId", "Who takes part", AUDIENCE).asRequired(),
                    Field.of("onlyNew", "Only people who come into this audience after the start", Kind.YES_NO).hiddenInList(), Field.link("goalId", "Goal: ends when they are in this audience", AUDIENCE).hiddenInList(),
                    Field.of("startedAt", "Started", Kind.MOMENT).asReadOnly(), Field.text("stopReason", "Why it paused").asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(),
                    Field.lines("steps", "Steps, in order", "marketing.journey_step", Field.text("name", "Name of the step").asRequired(), Field.choice("kind", "What happens", "MAIL", "Send a mail", "WAIT", "Wait", "IF", "Ask a question", "TELL", "Tell a colleague", "END", "End here").asRequired(),
                            Field.link("campaignId", "Mail", CAMPAIGN), Field.of("days", "Days", Kind.WHOLE_NUMBER), Field.of("hours", "Hours", Kind.WHOLE_NUMBER),
                            Field.choice("question", "Question", "CLICKED", "Clicked in the last mail?", "OPENED", "Opened the last mail? (a guess)", "REPLIED", "Answered the last mail?", "AUDIENCE", "Is in this audience?"), Field.link("audienceId", "Audience", AUDIENCE),
                            Field.text("otherwise", "If no, go to"), Field.text("nextStep", "Then go to (empty: the next one)"), Field.link("memberId", "Colleague", Field.MEMBER), Field.text("text", "Message")))
                    .sortedBy("-createdAt").beforeSave(journeys::check)
                    .lockedWhen(r -> r.is("state", "RUNNING") ? java.util.Optional.of("Pause the journey to change it. Everybody waits where they are.") : r.is("state", "ENDED") ? java.util.Optional.of("This journey has ended.") : java.util.Optional.empty())
                    .action(new RecordType.Action("start", "Start", MarketingTypes.SEND, true, r -> r.is("state", "DRAFT"), journeys::start))
                    .action(new RecordType.Action("resume", "Continue", MarketingTypes.SEND, false, r -> r.is("state", "PAUSED"), journeys::start))
                    .action(new RecordType.Action("pause", "Pause", MarketingTypes.SEND, false, r -> r.is("state", "RUNNING"), r -> journeys.pause(r.id(), null)))
                    .action(new RecordType.Action("end", "End for good", MarketingTypes.SEND, true, r -> r.is("state", "RUNNING") || r.is("state", "PAUSED"), journeys::end));
        }
    }

    /** Picks up a journey whose chain of jobs broke. */
    @Component
    static class JourneyDaily implements Daily {
        private final DSLContext db;
        private final Journeys journeys;

        JourneyDaily(DSLContext db, Journeys journeys) {
            this.db = db;
            this.journeys = journeys;
        }

        @Override
        public void run(LocalDate today) {
            for (var j : db.fetch("SELECT id FROM marketing.journey WHERE state = 'RUNNING' AND (looked_at IS NULL OR looked_at < now() - interval '3 hours') FOR UPDATE SKIP LOCKED")) journeys.work(j.get(0, UUID.class));
        }
    }
}
