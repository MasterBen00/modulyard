package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.construction.internal.Pages.blank;
import static com.modulyard.construction.internal.Pages.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.projects.Projects;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** From what an hour and a bag cost to the price for the client, and from a yes to the project. */
@Component
class Prices {

    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** The cost and the hours of labour in one unit of a rate. */
    private static final String BUILT = "SELECT coalesce(sum(l.quantity * r.cost * (1 + r.waste / 100)), 0), coalesce(sum(l.quantity) FILTER (WHERE r.kind = 'LABOUR'), 0) FROM construction.rate_line l JOIN construction.resource r ON r.id = l.resource_id WHERE l.parent_id = ?::uuid";

    /** @param billing MEASURED or FIXED */
    record Start(UUID managerId, LocalDate startsOn, LocalDate endsOn, String billing) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Settings settings;
    private final Pages pages;

    Prices(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Settings settings, Pages pages) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.settings = settings;
        this.pages = pages;
    }

    // ---- the price book

    void checkResource(Draft d) {
        d.setIfEmpty("cost", BigDecimal.ZERO);
        d.setIfEmpty("waste", BigDecimal.ZERO);
        if (d.number("cost").signum() < 0) d.problem("cost", "Use 0 or more.");
        percent(d, "waste");
        if (d.isNew() || d.number("cost").compareTo(d.before().number("cost")) != 0) d.set("checkedOn", companies.get().today());
    }
    /** A new cost goes into every rate that uses it. Estimates keep the cost they were worked out with. */
    void savedResource(Rec r) {
        for (var id : db.fetch("SELECT DISTINCT parent_id FROM construction.rate_line WHERE resource_id = ?::uuid", r.id()).getValues(0, UUID.class)) rebuild(id);
    }
    void archiveResource(Rec r) {
        if (db.fetchOne("SELECT 1 FROM construction.rate_line l JOIN construction.rate t ON t.id = l.parent_id WHERE l.resource_id = ?::uuid AND t.archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("Rates of work are made with this. Take it out of them first.");
    }
    void checkRate(Draft d) {
        if (d.text("code") != null && db.fetchOne("SELECT 1 FROM construction.rate WHERE lower(code) = lower(?) AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("code"), d.isNew() ? null : d.before().id()) != null) d.problem("code", "Another rate has this code.");
        if (d.lines("lines").isEmpty()) d.problem("lines", "Say what goes into one unit.");
        for (int i = 0; i < d.lines("lines").size(); i++) if (d.lines("lines").get(i).get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter more than 0.");
        d.setIfEmpty("cost", BigDecimal.ZERO);
        d.setIfEmpty("hours", BigDecimal.ZERO);
    }
    void savedRate(Rec r) { rebuild(r.id()); }
    private void rebuild(UUID rate) {
        var built = db.fetchSingle(BUILT, rate);
        db.execute("UPDATE construction.rate SET cost = trim_scale(round(?::numeric, 6)), hours = trim_scale(round(?::numeric, 6)) WHERE id = ?::uuid", built.get(0), built.get(1), rate);
    }

    // ---- estimates

    private static void percent(Draft d, String field) {
        if (d.number(field).signum() < 0 || d.number(field).compareTo(BigDecimal.valueOf(200)) > 0) d.problem(field, "Use 0 to 200.");
    }

    void check(Draft d) {
        var s = settings.get();
        var today = companies.get().today();
        if (d.isNew()) {
            d.set("number", numbers.next("EST", today));
            d.set("state", "DRAFT");
            d.setIfEmpty("validUntil", today.plusDays(s.validDays()));
            d.setIfEmpty("terms", s.terms());
        }
        d.setIfEmpty("overhead", s.overhead());
        d.setIfEmpty("risk", s.risk());
        d.setIfEmpty("profit", s.profit());
        for (var f : List.of("overhead", "risk", "profit")) percent(d, f);
        var on = BigDecimal.ONE.add(d.number("overhead").add(d.number("risk")).add(d.number("profit")).divide(HUNDRED, 6, RoundingMode.HALF_UP));
        var lines = d.lines("lines");
        var codes = new HashSet<String>();
        for (var l : lines) if (blank((String) l.get("code")) != null) codes.add(((String) l.get("code")).strip().toLowerCase());
        var sections = new LinkedHashMap<String, Integer>();
        BigDecimal cost = BigDecimal.ZERO, total = BigDecimal.ZERO, hours = BigDecimal.ZERO;
        var seen = new HashSet<String>();
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            if (l.get("rateId") != null) {
                var r = db.fetchSingle("SELECT name, unit, cost, hours, section FROM construction.rate WHERE id = ?::uuid", l.get("rateId"));
                if (blank((String) l.get("name")) == null) l.put("name", r.get(0));
                if (blank((String) l.get("unit")) == null) l.put("unit", r.get(1));
                if (l.get("cost") == null) l.put("cost", r.get(2, BigDecimal.class).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros());
                if (l.get("hours") == null) l.put("hours", r.get(3));
                if (blank((String) l.get("section")) == null) l.put("section", r.get(4));
            }
            for (var f : List.of("name", "unit")) if (blank((String) l.get(f)) == null) d.problem("lines." + i + "." + f, "Enter this, or choose a rate.");
            for (var f : List.of("cost", "hours")) if (l.get(f) == null) l.put(f, BigDecimal.ZERO);
            for (var f : List.of("cost", "ownPrice")) if (l.get(f) instanceof BigDecimal n && n.signum() < 0) d.problem("lines." + i + "." + f, "Use 0 or more.");
            if (l.get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter more than 0.");
            for (var f : List.of("optional", "chosen")) if (l.get(f) == null) l.put(f, false);
            // Parts of the work are counted in the order in which they first appear: 1.1, 1.2, 2.1.
            int part = sections.computeIfAbsent(String.valueOf(blank((String) l.get("section"))), k -> sections.size() + 1);
            if (blank((String) l.get("code")) == null) {
                int n = 1;
                while (codes.contains(part + "." + n)) n++;
                l.put("code", part + "." + n);
                codes.add(part + "." + n);
            }
            if (!seen.add(((String) l.get("code")).strip().toLowerCase())) d.problem("lines." + i + ".code", "Another line has this number.");
            var each = (BigDecimal) l.get("cost");
            l.put("price", l.get("ownPrice") != null ? l.get("ownPrice") : pages.round(each.multiply(on)));
            if (l.get("quantity") instanceof BigDecimal q && (!Boolean.TRUE.equals(l.get("optional")) || Boolean.TRUE.equals(l.get("chosen")))) {
                cost = cost.add(q.multiply(each));
                total = total.add(pages.round(q.multiply((BigDecimal) l.get("price"))));
                hours = hours.add(q.multiply((BigDecimal) l.get("hours")));
            }
        }
        if (d.problems().isEmpty()) d.set("lines", lines);
        d.set("cost", pages.round(cost));
        d.set("total", total);
        d.set("hours", hours.setScale(2, RoundingMode.HALF_UP));
    }
    void set(Rec e, Map<String, Object> values, String did) { records.getObject().set(ESTIMATE, e.id(), values, did); }
    /** Two clicks at the same moment come one after the other. */
    Rec hold(UUID id) {
        db.execute("SELECT 1 FROM construction.estimate WHERE id = ?::uuid FOR UPDATE", id);
        return records.getObject().get(ESTIMATE, id);
    }
    void archive(Rec e) { if (e.link("projectId") != null) throw Problem.conflict("A project was started from this estimate, so it stays."); }

    void send(Rec e) {
        if (e.lines("lines").isEmpty()) throw Problem.conflict("Add the work first.");
        if (e.date("validUntil") != null && e.date("validUntil").isBefore(companies.get().today())) throw Problem.conflict("The price is valid until a day that is over. Choose a new day first.");
        pages.mail(ESTIMATE, e, e.link("contactId"), "Our price for " + e.text("name"), "here is our price for " + e.text("name") + ": " + pages.money(e.number("total")) + ", without tax."
                + (e.date("validUntil") == null ? "" : "\nIt is valid until " + companies.get().date(e.date("validUntil")) + ".") + "\n\nRead everything, and say yes or no, here:");
        set(e, with("state", "SENT", "sentAt", OffsetDateTime.now()), "sent to the client");
    }
    /** @param chosen extras the client wants, or null to leave them as they are */
    void yes(Rec e, String by, List<UUID> chosen) {
        if (!e.is("state", "SENT") && !e.is("state", "DRAFT")) throw Problem.conflict("This was answered already.");
        if (e.lines("lines").isEmpty()) throw Problem.conflict("Add the work first.");
        var values = with("state", "WON", "answeredAt", OffsetDateTime.now(), "answeredBy", by);
        if (chosen != null) {
            BigDecimal cost = BigDecimal.ZERO, total = BigDecimal.ZERO, hours = BigDecimal.ZERO;
            var lines = new ArrayList<Map<String, Object>>();
            for (var line : e.lines("lines")) {
                var l = new java.util.HashMap<>(line);
                if (Boolean.TRUE.equals(l.get("optional"))) l.put("chosen", chosen.contains((UUID) l.get("id")));
                if (!Boolean.TRUE.equals(l.get("optional")) || Boolean.TRUE.equals(l.get("chosen"))) {
                    var q = (BigDecimal) l.get("quantity");
                    cost = cost.add(q.multiply((BigDecimal) l.get("cost")));
                    total = total.add(pages.round(q.multiply((BigDecimal) l.get("price"))));
                    hours = hours.add(q.multiply((BigDecimal) l.get("hours")));
                }
                lines.add(l);
            }
            values.putAll(with("lines", lines, "cost", pages.round(cost), "total", total, "hours", hours.setScale(2, RoundingMode.HALF_UP)));
        }
        set(e, values, "accepted by " + by);
        pages.tell(ESTIMATE, e, by + " said yes to " + e.text("number") + ", " + e.text("name"));
    }
    void no(Rec e, String by, String why) {
        if (!e.is("state", "SENT") && !e.is("state", "DRAFT")) throw Problem.conflict("This was answered already.");
        set(e, with("state", "LOST", "answeredAt", OffsetDateTime.now(), "answeredBy", by, "lostWhy", blank(why)), "refused by " + by);
        pages.tell(ESTIMATE, e, by + " said no to " + e.text("number") + ", " + e.text("name"));
    }
    void open(Rec e) {
        if (e.link("projectId") != null) throw Problem.conflict("A project was started from this estimate. Write a variation there.");
        set(e, with("state", "DRAFT", "answeredAt", null, "answeredBy", null, "lostWhy", null), "opened again");
    }
    /** The rates may have changed since. Lines with an own price keep it. */
    void reprice(Rec e) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : e.lines("lines")) {
            var l = new java.util.HashMap<>(line);
            if (l.get("rateId") != null) { l.put("cost", null); l.put("hours", null); }
            lines.add(l);
        }
        records.getObject().change(ESTIMATE, e.id(), e.version(), with("lines", lines));
    }
    UUID copy(Rec e) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : e.lines("lines")) {
            var l = new java.util.HashMap<>(line);
            l.keySet().removeAll(List.of("id", "price"));
            l.put("chosen", false);
            lines.add(l);
        }
        return records.getObject().make(ESTIMATE, with("name", e.text("name"), "contactId", e.link("contactId"), "address", e.text("address"), "overhead", e.number("overhead"), "risk", e.number("risk"), "profit", e.number("profit"), "intro", e.text("intro"), "terms", e.text("terms"), "note", e.text("note"), "beforeId", e.id(), "lines", lines));
    }

    /** The project with its work items, so measuring, billing and buying can begin. */
    UUID start(Rec e, Start s) {
        if (!e.is("state", "WON")) throw Problem.conflict("The client has to say yes first.");
        if (e.link("projectId") != null) throw Problem.conflict("The project was started already.");
        if (s.billing() == null || !s.billing().matches("MEASURED|FIXED")) throw Problem.invalidField("billing", "Choose how it is billed.");
        var starts = s.startsOn() == null ? companies.get().today() : s.startsOn();
        if (s.endsOn() != null && s.endsOn().isBefore(starts)) throw Problem.invalidField("endsOn", "This is before the start.");
        var hold = settings.get().holdPercent();
        var project = Actor.withModuleRights(() -> {
            var id = records.getObject().make(Projects.PROJECT, with("name", e.text("name"), "contactId", e.link("contactId"), "managerId", s.managerId() == null ? Actor.current().userId() : s.managerId(), "state", "ACTIVE", "startsOn", starts, "endsOn", s.endsOn(), "billing", s.billing(),
                    "price", s.billing().equals("FIXED") ? e.number("total") : null, "budget", e.number("cost"), "budgetHours", e.number("hours"), "holdPercent", hold.signum() == 0 ? null : hold, "description", e.text("address")));
            for (var l : e.lines("lines")) {
                if (Boolean.TRUE.equals(l.get("optional")) && !Boolean.TRUE.equals(l.get("chosen"))) continue;
                records.getObject().make(Projects.WORK_ITEM, with("projectId", id, "code", l.get("code"), "name", l.get("name"), "section", l.get("section"), "unit", l.get("unit"), "quantity", l.get("quantity"), "price", l.get("price"), "costPrice", l.get("cost")));
            }
            return id;
        });
        set(e, with("projectId", project), "started the project");
        return project;
    }
}
