package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Deals, the stages they go through, and what is wrong with them. */
@Component
class Deals {

    record Close(boolean won, UUID reasonId, String note) {}
    /** @param seconds spent there; it still grows while leftAt is null */
    record Visit(UUID stageId, String stage, OffsetDateTime enteredAt, OffsetDateTime leftAt, long seconds, String person) {}
    /** @param alerts what is wrong now, in words */
    /** @param guide what sellers do in the stage the deal is in, or null */
    record Progress(List<String> alerts, List<Visit> visits, String guide) {}
    /** @param overdue the expected date has passed */
    record Card(UUID id, int version, UUID stageId, String name, String customer, BigDecimal value, BigDecimal chance, LocalDate expectedOn, String nextStep, LocalDate nextStepOn, String owner, int days, List<String> alerts, boolean overdue) {}
    record Column(UUID id, String label, BigDecimal chance, long count, BigDecimal value, BigDecimal weighted, List<Card> deals) {}

    static final int ON_BOARD = 50;

    /** These two read a deal called d, with today and the time zone from a row called now_there. A date that has passed is no next step. */
    static final String NO_NEXT_STEP = """
            NOT ((d.next_step IS NOT NULL AND (d.next_step_on IS NULL OR d.next_step_on >= now_there.today))
                 OR EXISTS (SELECT 1 FROM crm.activity a WHERE a.deal_id = d.id AND NOT a.done AND a.archived_at IS NULL AND a.date >= now_there.today)
                 OR EXISTS (SELECT 1 FROM platform.record_task k WHERE k.record_type = 'crm.deal' AND k.record_id = d.id AND k.done_at IS NULL AND (k.due_on IS NULL OR k.due_on >= now_there.today)))""";
    static final String LAST_ACTIVITY = """
            greatest((SELECT (max(v.entered_at) AT TIME ZONE now_there.zone)::date FROM crm.stage_visit v WHERE v.deal_id = d.id), (SELECT max(a.date) FROM crm.activity a WHERE a.deal_id = d.id AND a.done AND a.archived_at IS NULL),
                     (SELECT (max(c.created_at) AT TIME ZONE now_there.zone)::date FROM platform.record_comment c WHERE c.record_type = 'crm.deal' AND c.record_id = d.id AND c.deleted_at IS NULL), (d.created_at AT TIME ZONE now_there.zone)::date)""";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Pipelines pipelines;
    private final Leads leads;
    private final Access access;
    private final Notifications notifications;
    private final Company.Current companies;
    private final Cares cares;

    Deals(DSLContext db, ObjectProvider<Records> records, Pipelines pipelines, Leads leads, Access access, Notifications notifications, Company.Current companies, Cares cares) {
        this.db = db;
        this.records = records;
        this.pipelines = pipelines;
        this.leads = leads;
        this.access = access;
        this.notifications = notifications;
        this.companies = companies;
        this.cares = cares;
    }

    private static boolean empty(Object value) { return value == null || value instanceof Object[] all && all.length == 0; }

    void check(Draft draft) {
        draft.setIfEmpty("state", "OPEN");
        if (draft.isNew() && draft.get("stageId") == null) draft.set("stageId", pipelines.first(null).id());
        if (draft.number("value") != null && draft.number("value").signum() < 0) draft.problem("value", "This cannot be below zero.");
        Pipelines.percent(draft, "chance");
        Pipelines.percent(draft, "partnerPercent");
        var sum = BigDecimal.ZERO;
        var people = new java.util.HashSet<Object>();
        for (int i = 0; i < draft.lines("shares").size(); i++) {
            var line = draft.lines("shares").get(i);
            if (line.get("personId") != null && (!people.add(line.get("personId")) || line.get("personId").equals(draft.get("ownerId")))) draft.problem("shares." + i + ".personId", line.get("personId").equals(draft.get("ownerId")) ? "The owner gets the rest already." : "This person is in the list twice.");
            if (!(line.get("percent") instanceof BigDecimal p)) continue;
            if (p.signum() <= 0) draft.problem("shares." + i + ".percent", "Enter more than 0.");
            sum = sum.add(p);
        }
        if (sum.compareTo(BigDecimal.valueOf(100)) > 0) draft.problem("shares", "Together this is more than 100%.");
        if (draft.link("partnerId") == null) draft.set("partnerPercent", null);
        else if (draft.get("partnerPercent") == null || !draft.isNew() && !draft.link("partnerId").equals(draft.before().link("partnerId")) && draft.get("partnerPercent").equals(draft.before().get("partnerPercent")))
            draft.set("partnerPercent", db.fetchSingle("SELECT percent FROM crm.partner WHERE id = ?::uuid", draft.link("partnerId")).get(0));
        var stage = draft.get("stageId") == null ? null : pipelines.stage(draft.link("stageId"));
        if (stage == null) {
            draft.problem("stageId", "Choose one from the list.");
            return;
        }
        var before = draft.isNew() ? null : pipelines.stage(draft.before().link("stageId"));
        boolean moved = before == null || !before.id().equals(stage.id());
        if (moved && stage.archived()) draft.problem("stageId", "This stage is no longer used. Choose another.");
        draft.set("pipelineId", stage.pipeline());
        boolean chanceTyped = draft.get("chance") != null && (draft.isNew() || draft.number("chance").compareTo(draft.before().number("chance")) != 0);
        if (draft.get("chance") == null || moved && !chanceTyped) draft.set("chance", stage.chance());
        boolean forward = before == null || moved && (!before.pipeline().equals(stage.pipeline()) || stage.position() > before.position());
        for (var need : pipelines.needsUpTo(stage)) {
            if (!empty(draft.get(need.field()))) continue;
            if (forward) draft.problem(need.field(), "Fill this in before the deal goes to " + stage.label() + ".");
            else if (!empty(draft.before().get(need.field()))) draft.problem(need.field(), "A deal in " + stage.label() + " needs this.");
        }
    }

    void saved(Rec deal) {
        var open = db.fetchOne("SELECT id, stage_id FROM crm.stage_visit WHERE deal_id = ?::uuid AND left_at IS NULL", deal.id());
        var wanted = deal.text("state").equals("OPEN") ? deal.link("stageId") : null;
        if (open == null ? wanted != null : !open.get(1, UUID.class).equals(wanted)) {
            // Not now(): that is when the transaction began, which can be before the change it waited for.
            var at = db.fetchSingle("SELECT clock_timestamp()").get(0, OffsetDateTime.class);
            if (open != null) db.execute("UPDATE crm.stage_visit SET left_at = greatest(?::timestamptz, entered_at) WHERE id = ?::uuid", at, open.get(0));
            if (wanted != null) db.execute("INSERT INTO crm.stage_visit (company_id, deal_id, stage_id, entered_at, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::timestamptz, ?::uuid)", Actor.current().requireCompany(), deal.id(), wanted, at, Actor.current().userId());
        }
        if (deal.version() == 1 && deal.link("ownerId") != null) notifications.send(Notifications.Kind.ALERT, List.of(deal.link("ownerId")), "New deal for you: " + deal.text("name"), DEAL, deal.id());
    }

    static Optional<String> locked(Rec deal) {
        return deal.text("state").equals("OPEN") ? Optional.empty() : Optional.of("This deal is " + (deal.text("state").equals("WON") ? "won" : "lost") + ". Open it again to change it.");
    }

    void close(UUID id, Close body) {
        var deal = records.getObject().lock(DEAL, id);
        access.edit(DEAL, deal);
        if (!deal.text("state").equals("OPEN")) throw Problem.conflict("This deal is already closed.");
        if (body.won()) {
            var missing = missing(deal, false);
            if (!missing.isEmpty()) throw Problem.invalid("Fill this in on the deal first: " + missing + ".");
        }
        end(deal, body.won(), leads.reason(body.reasonId(), body.won() ? "WON" : "LOST", !body.won(), Leads.clean(body.note(), 5000)));
    }

    /** A quote of this deal was accepted. */
    void accepted(UUID id, String quote, BigDecimal net) {
        var deal = records.getObject().lock(DEAL, id);
        if (!deal.is("state", "OPEN") || deal.archived()) return;
        records.getObject().set(DEAL, id, Map.of("value", net), "value taken from quote " + quote);
        deal = records.getObject().get(DEAL, id);
        var missing = missing(deal, true);
        if (missing.isEmpty()) end(deal, true, leads.reason(null, "WON", false, "Quote " + quote + " was accepted."));
        if (deal.link("ownerId") != null) notifications.send(Notifications.Kind.ALERT, List.of(deal.link("ownerId")), "Quote " + quote + " was accepted. " + (missing.isEmpty() ? "The deal is won: " + deal.text("name") : "Fill in " + missing + " to win the deal " + deal.text("name")), DEAL, id);
    }

    /** Winning is the last step forward, so it asks for what every stage asks for. A plan for the next step means nothing any more once the customer said yes. */
    private String missing(Rec deal, boolean saidYes) {
        var missing = pipelines.stages(deal.link("pipelineId")).stream().flatMap(s -> s.needs().stream()).distinct().filter(n -> empty(deal.get(n.field())) && !(saidYes && n.field().equals("nextStep"))).map(Pipelines.Need::title).collect(Collectors.joining(", "));
        if (deal.get("value") == null && !missing.contains("Value")) missing = missing.isEmpty() ? "Value" : "Value, " + missing;
        return missing;
    }

    private void end(Rec deal, boolean won, Map<String, Object> values) {
        values.putAll(Map.of("state", won ? "WON" : "LOST", "closedOn", companies.get().today(), "chance", won ? 100 : 0));
        records.getObject().set(DEAL, deal.id(), values, won ? "won" : "lost");
        cares.closed(deal.id(), won);
        if (won && !Actor.withModuleRights(() -> records.getObject().get(Contacts.CONTACT, deal.link("contactId"))).yes("customer")) records.getObject().set(Contacts.CONTACT, deal.link("contactId"), Map.of("customer", true), "became a customer");
    }

    void reopen(Rec deal) {
        access.edit(DEAL, deal);
        var stage = pipelines.stage(deal.link("stageId"));
        if (stage.archived()) stage = pipelines.first(stage.pipeline());
        var values = new HashMap<String, Object>(Map.of("state", "OPEN", "stageId", stage.id(), "chance", stage.chance()));
        for (var name : List.of("reasonId", "closeNote", "closedOn")) values.put(name, null);
        records.getObject().set(DEAL, deal.id(), values, "opened again");
    }

    Progress progress(UUID id) {
        var deal = records.getObject().get(DEAL, id);
        var company = companies.get();
        var alerts = !deal.text("state").equals("OPEN") || deal.archived() ? List.<String>of() : db.resultQuery("WITH now_there AS (SELECT ?::date AS today, ?::text AS zone) SELECT " + NO_NEXT_STEP + ", " + LAST_ACTIVITY + ", p.idle_days FROM crm.deal d CROSS JOIN now_there JOIN crm.pipeline p ON p.id = d.pipeline_id WHERE d.id = ?::uuid",
                company.today(), company.timeZone().getId(), id).fetchSingle(r -> alerts(r.get(0, Boolean.class), r.get(1, LocalDate.class), r.get(2, Integer.class), company.today()));
        return new Progress(alerts, visits(id), deal.text("state").equals("OPEN") ? db.fetchSingle("SELECT guide FROM crm.stage WHERE id = ?::uuid", deal.link("stageId")).get(0, String.class) : null);
    }

    List<Visit> visits(UUID id) {
        return db.resultQuery("""
                SELECT v.stage_id, s.label, v.entered_at, v.left_at, extract(epoch FROM coalesce(v.left_at, now()) - v.entered_at)::bigint, u.name FROM crm.stage_visit v JOIN crm.stage s ON s.id = v.stage_id LEFT JOIN platform.app_user u ON u.id = v.user_id
                 WHERE v.deal_id = ?::uuid ORDER BY v.entered_at, v.id""", id)
                .fetch(r -> new Visit(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, OffsetDateTime.class), Math.max(r.get(4, Long.class), 0), r.get(5, String.class)));
    }

    /** What is wrong with a deal, in words. */
    static List<String> alerts(boolean noNextStep, LocalDate last, int idleDays, LocalDate today) {
        var alerts = new ArrayList<String>();
        if (noNextStep) alerts.add("No next step");
        long days = java.time.temporal.ChronoUnit.DAYS.between(last, today);
        if (idleDays > 0 && days >= idleDays) alerts.add("Nothing happened for " + days + " days");
        return alerts;
    }

    List<Column> board(UUID pipeline, UUID owner) {
        var limit = access.limit(DEAL + ".view");
        var company = companies.get();
        var from = " FROM crm.deal t WHERE t.pipeline_id = ?::uuid AND t.state = 'OPEN' AND t.archived_at IS NULL AND (?::uuid IS NULL OR t.owner_id = ?::uuid)" + limit.sql();
        var values = new ArrayList<Object>(java.util.Arrays.asList(pipeline, owner, owner));
        values.addAll(limit.values());
        int decimals = Company.decimals(company.currencyCode());
        var sums = db.fetch("SELECT t.stage_id, count(*), coalesce(sum(t.value), 0), coalesce(sum(round(t.value * t.chance / 100, " + decimals + ")), 0)" + from + " GROUP BY 1", values.toArray()).intoMap(r -> r.get(0, UUID.class));
        values.addFirst(company.timeZone().getId());
        values.addFirst(company.today());
        values.add(ON_BOARD);
        var cards = db.resultQuery("WITH now_there AS (SELECT ?::date AS today, ?::text AS zone), top AS (SELECT t.*, row_number() OVER (PARTITION BY t.stage_id ORDER BY t.expected_on NULLS LAST, t.id) AS place" + from + ")"
                + " SELECT d.id, d.version, d.stage_id, d.name, c.name, d.value, d.chance, d.expected_on, d.next_step, d.next_step_on, u.name, extract(day FROM now() - (SELECT v.entered_at FROM crm.stage_visit v WHERE v.deal_id = d.id AND v.left_at IS NULL))::int, "
                + NO_NEXT_STEP + ", " + LAST_ACTIVITY + ", p.idle_days FROM top d CROSS JOIN now_there JOIN crm.pipeline p ON p.id = d.pipeline_id JOIN contacts.contact c ON c.id = d.contact_id LEFT JOIN platform.app_user u ON u.id = d.owner_id WHERE d.place <= ? ORDER BY d.place", values.toArray())
                .fetch(r -> new Card(r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, LocalDate.class), r.get(8, String.class), r.get(9, LocalDate.class),
                        r.get(10, String.class), r.get(11) == null ? 0 : r.get(11, Integer.class), alerts(r.get(12, Boolean.class), r.get(13, LocalDate.class), r.get(14, Integer.class), company.today()), r.get(7) != null && r.get(7, LocalDate.class).isBefore(company.today())))
                .stream().collect(Collectors.groupingBy(Card::stageId));
        return pipelines.stages(pipeline).stream().map(s -> {
            var sum = sums.get(s.id());
            return new Column(s.id(), s.label(), s.chance(), sum == null ? 0 : sum.get(1, Long.class), sum == null ? BigDecimal.ZERO : sum.get(2, BigDecimal.class), sum == null ? BigDecimal.ZERO : sum.get(3, BigDecimal.class), cards.getOrDefault(s.id(), List.of()));
        }).toList();
    }
}
