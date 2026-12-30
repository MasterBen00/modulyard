package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.ApprovalDecided;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Versions;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Quotes, from a draft to an answer. */
@Component
class Quotes implements Daily {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Versions> versions;
    private final SalesRules rules;
    private final Approvals approvals;
    private final OpenLinks openLinks;
    private final Numbers numbers;
    private final Company.Current companies;

    Quotes(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Versions> versions, SalesRules rules, Approvals approvals, OpenLinks openLinks, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.versions = versions;
        this.rules = rules;
        this.approvals = approvals;
        this.openLinks = openLinks;
        this.numbers = numbers;
        this.companies = companies;
    }

    void check(Draft draft) {
        rules.common(draft);
        if (draft.get("validUntil") == null) draft.set("validUntil", draft.date("date").plusDays(rules.settings().quoteDays()));
        if (draft.date("validUntil").isBefore(draft.date("date"))) draft.problem("validUntil", "This is before the quote's own date.");
        if (!draft.lines("lines").isEmpty() && draft.lines("lines").stream().allMatch(l -> Boolean.TRUE.equals(l.get("optional")))) draft.problem("lines", "At least one line must not be optional.");
    }

    private Rec set(Rec quote, Map<String, Object> values, String action) {
        records.getObject().set(QUOTE, quote.id(), values, action);
        return Actor.withModuleRights(() -> records.getObject().get(QUOTE, quote.id()));
    }

    void finish(Rec quote) {
        if (quote.date("validUntil").isBefore(companies.get().today())) throw Problem.invalidField("validUntil", "This day has passed. Choose a later one.");
        rules.approve(quote, QUOTE, "Quote").ifPresentOrElse(approved -> ready(quote, approved), () -> set(quote, Map.of("state", "WAITING"), "asked for approval"));
    }

    @EventListener
    void decided(ApprovalDecided decided) {
        if (!decided.type().equals(QUOTE)) return;
        var quote = records.getObject().lock(QUOTE, decided.id());
        if (!quote.text("state").equals("WAITING")) return;
        if (decided.approved()) ready(quote, rules.approved(quote));
        else set(quote, Map.of("state", "DRAFT"), "not approved");
    }

    private void ready(Rec quote, Map<String, Object> approved) {
        var values = new HashMap<>(approved);
        values.put("number", quote.text("number").equals("Draft") ? numbers.next("QT", quote.date("date"), quote.link("branchId")) : quote.text("number"));
        values.put("versionNumber", (Integer) quote.get("versionNumber") + 1);
        values.put("state", "READY");
        set(quote, values, "finished");
        versions.getObject().keep(QUOTE, quote.id());
    }

    void send(Rec quote) {
        var contact = Actor.withModuleRights(() -> records.getObject().get(Contacts.CONTACT, quote.link("contactId")));
        long days = ChronoUnit.DAYS.between(companies.get().today(), quote.date("validUntil")) + 30;
        openLinks.send(QUOTE, quote.id(), Duration.ofDays(Math.max(days, 1)), contact.text("email"), "Quote " + quote.text("number") + (quote.get("title") == null ? "" : ", " + quote.text("title")),
                "Here is our quote for " + companies.get().money(quote.number("total")) + ", good until " + companies.get().date(quote.date("validUntil")) + ".\nOpen it here to read it, ask something, or accept it:");
        set(quote, Map.of(), "sent to " + contact.text("email"));
    }

    void change(Rec quote) {
        approvals.drop(QUOTE, quote.id());
        openLinks.stop(QUOTE, quote.id());
        set(quote, Map.of("state", "DRAFT"), "opened to change");
    }

    void cancel(Rec quote) {
        approvals.drop(QUOTE, quote.id());
        openLinks.stop(QUOTE, quote.id());
        set(quote, Map.of("state", "CANCELLED"), "cancelled");
    }

    boolean open(Rec quote) {
        return quote.text("state").equals("READY") && !quote.date("validUntil").isBefore(companies.get().today());
    }

    List<OpenDocument.Choice> choices(Rec quote) {
        return quote.lines("lines").stream().filter(l -> Boolean.TRUE.equals(l.get("optional")))
                .map(l -> new OpenDocument.Choice((UUID) l.get("id"), (String) l.get("description"), companies.get().money((java.math.BigDecimal) l.get("amount")), Boolean.TRUE.equals(l.get("chosen")))).toList();
    }

    void acceptHere(Rec quote) {
        if (!open(quote)) throw Problem.conflict("This quote ended on " + companies.get().date(quote.date("validUntil")) + ". Change it and choose a later day.");
        accept(quote, quote.lines("lines").stream().filter(l -> Boolean.TRUE.equals(l.get("chosen"))).map(l -> (UUID) l.get("id")).collect(Collectors.toSet()), null);
    }

    /** From here on the quote cannot change. The order is a copy with the same prices. */
    void accept(Rec quote, Set<UUID> chosen, String by) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : quote.lines("lines")) {
            var next = new HashMap<>(line);
            next.put("chosen", Boolean.TRUE.equals(line.get("optional")) && chosen.contains((UUID) line.get("id")));
            lines.add(next);
        }
        var sums = new Draft(null, new HashMap<>(quote.values()));
        sums.set("lines", lines);
        rules.add(sums);
        if (!sums.problems().isEmpty()) throw Problem.invalid(sums.problems().values().iterator().next());
        var values = new HashMap<String, Object>(Map.of("state", "ACCEPTED", "lines", lines, "answeredOn", companies.get().today()));
        for (var name : List.of("net", "tax", "rounding", "total")) values.put(name, sums.get(name));
        if (by != null) values.put("answeredBy", by);
        var accepted = set(quote, values, by == null ? "accepted" : "accepted by " + by);
        // The customer accepted these prices, so offers are not worked out again.
        var order = new HashMap<String, Object>(Map.of("quoteId", quote.id(), "offers", false));
        for (var name : List.of("contactId", "ownerId", "teamId", "areaId", "branchId", "taxIncluded", "billing", "depositPercent", "terms", "approvedTotal", "approvedPercent")) if (accepted.get(name) != null) order.put(name, accepted.get(name));
        if ("MILESTONES".equals(accepted.get("billing"))) order.put("milestones", List.of(Map.of("name", "Everything", "percent", 100)));
        order.put("lines", accepted.lines("lines").stream().filter(l -> !SalesRules.leftOut(l)).map(l -> {
            var next = new HashMap<String, Object>();
            for (var name : SalesRules.copied()) next.put(name, l.get(name));
            return next;
        }).toList());
        Actor.withModuleRights(() -> records.getObject().make(ORDER, order));
    }

    void decline(Rec quote, String by, String why) {
        var values = new HashMap<String, Object>(Map.of("state", "DECLINED", "answeredOn", companies.get().today()));
        if (by != null) values.put("answeredBy", by);
        if (why != null) values.put("lostReason", why);
        set(quote, values, by == null ? "declined" : "declined by " + by);
    }

    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("SELECT id FROM sales.quote WHERE state = 'READY' AND valid_until < ?::date AND archived_at IS NULL ORDER BY id", today).getValues(0, UUID.class)) {
            records.getObject().set(QUOTE, id, Map.of("state", "EXPIRED"), "ended without an answer");
        }
    }
}
