package com.modulyard.projects.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.projects.Projects.HOUR_PACK;
import static com.modulyard.projects.Projects.PROJECT;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Hours paid ahead. Approved work uses the hours that end first; what no pack covers is extra. Counted anew each time, so a correction always reaches it. */
@Component
class PrepaidHours implements Daily {

    record Pack(UUID id, String name, BigDecimal hours, BigDecimal used, LocalDate startsOn, LocalDate usableUntil, UUID invoiceId) {
        BigDecimal left() { return hours.subtract(used); }
    }
    /** @param left hours that can be used today; @param extra hours no pack covers; @param extraPrice null when some of them have no price */
    record State(List<Pack> packs, BigDecimal left, BigDecimal extra, BigDecimal extraPrice, LocalDate extraFrom, LocalDate extraTo) {}

    private static final class Open {
        final UUID id; final String name; final BigDecimal hours; final LocalDate from; final LocalDate until; final UUID invoice;
        BigDecimal left;
        Open(UUID id, String name, BigDecimal hours, LocalDate from, LocalDate until, UUID invoice) { this.id = id; this.name = name; this.hours = hours; this.from = from; this.until = until; this.invoice = invoice; left = hours; }
    }

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ItemLookup items;
    private final Company.Current companies;

    PrepaidHours(DSLContext db, ObjectProvider<Records> records, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.items = items;
        this.companies = companies;
    }

    State state(UUID project) {
        var packs = db.fetch("SELECT id, name, hours, starts_on, usable_until, invoice_id FROM projects.hour_pack WHERE project_id = ?::uuid AND archived_at IS NULL ORDER BY usable_until, starts_on, id", project)
                .map(r -> new Open(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, UUID.class)));
        BigDecimal extra = BigDecimal.ZERO, price = BigDecimal.ZERO;
        LocalDate from = null, to = null;
        for (var r : db.fetch("SELECT date, hours, rate FROM projects.time_entry WHERE project_id = ?::uuid AND state = 'APPROVED' AND archived_at IS NULL AND NOT not_billable AND hours > 0 ORDER BY date, id", project)) {
            var day = r.get(0, LocalDate.class);
            var rest = r.get(1, BigDecimal.class);
            for (var p : packs) {
                if (rest.signum() == 0) break;
                if (day.isBefore(p.from) || day.isAfter(p.until)) continue;
                var taken = rest.min(p.left);
                p.left = p.left.subtract(taken);
                rest = rest.subtract(taken);
            }
            if (rest.signum() == 0) continue;
            extra = extra.add(rest);
            if (from == null) from = day;
            to = day;
            var rate = r.get(2, BigDecimal.class);
            price = price == null || rate == null ? null : price.add(rest.multiply(rate));
        }
        var today = companies.get().today();
        var left = packs.stream().filter(p -> !today.isBefore(p.from) && !today.isAfter(p.until)).map(p -> p.left).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new State(packs.stream().map(p -> new Pack(p.id, p.name, p.hours, p.hours.subtract(p.left), p.from, p.until, p.invoice)).toList(), left, extra,
                price == null ? null : price.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP), from, to);
    }

    void check(Draft d) {
        if (d.get("projectId") == null) return;
        var project = Actor.withModuleRights(() -> records.getObject().get(PROJECT, d.link("projectId")));
        if (!d.isNew() && !d.get("projectId").equals(d.before().get("projectId"))) d.problem("projectId", "This cannot change. Archive this and make another one.");
        if (!project.text("billing").equals("PREPAID")) d.problem("projectId", "Set the billing of this project to prepaid hours first.");
        d.setIfEmpty("startsOn", companies.get().today());
        var starts = d.date("startsOn");
        if (d.yes("monthly")) {
            // Every month has a 28th, so the months never drift.
            if (starts.getDayOfMonth() > 28) d.problem("startsOn", "Start on day 1 to 28 of a month.");
            d.set("endsOn", starts.plusMonths(1).minusDays(1));
        } else d.setIfEmpty("endsOn", starts.plusYears(1).minusDays(1));
        if (d.date("endsOn").isBefore(starts)) d.problem("endsOn", "This is before the first day.");
        if (d.yes("carry") && !d.yes("monthly")) d.problem("carry", "Only hours of every month can move on.");
        d.set("usableUntil", d.yes("monthly") && d.yes("carry") ? starts.plusMonths(2).minusDays(1) : d.date("endsOn"));
        if (d.number("hours") != null && d.number("hours").signum() <= 0) d.problem("hours", "Enter more than zero.");
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
        if (!d.isNew() && billed(d.before().link("invoiceId"))) for (var name : List.of("hours", "price", "startsOn")) if (changed(d, name)) d.problem(name, "There is an invoice for this. Archive its draft first, or add another pack.");
        if (d.number("hours") != null) d.set("name", d.number("hours").stripTrailingZeros().toPlainString() + " hours from " + companies.get().date(starts));
    }

    private static boolean changed(Draft d, String name) {
        var now = d.get(name);
        var was = d.before().get(name);
        return now instanceof BigDecimal a && was instanceof BigDecimal b ? a.compareTo(b) != 0 : !java.util.Objects.equals(now, was);
    }

    private boolean billed(UUID invoice) { return invoice != null && db.fetchOne("SELECT 1 FROM accounting.invoice WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", invoice) != null; }

    void bill(Rec pack) {
        var project = Actor.withModuleRights(() -> records.getObject().get(PROJECT, pack.link("projectId")));
        if (project.get("contactId") == null) throw Problem.conflict("Choose the client of this project first.");
        var line = new HashMap<String, Object>(Map.of("quantity", 1, "price", pack.number("price"), "description", project.text("name") + ": " + pack.text("name"), "costCentreId", project.get("costCentreId")));
        if (project.get("itemId") != null) {
            line.put("itemId", project.get("itemId"));
            line.put("taxGroupId", items.get(project.link("itemId")).taxGroup());
        }
        var id = Actor.withModuleRights(() -> records.getObject().make(Accounting.INVOICE, Map.of("contactId", project.get("contactId"), "date", companies.get().today(), "lines", List.of(line))));
        records.getObject().set(HOUR_PACK, pack.id(), Map.of("invoiceId", id), "invoice started");
    }

    /** Extra hours become a pack of their own, exactly as large and for those days, so nothing is billed twice. */
    UUID billExtra(UUID id) {
        Actor.current().require(ProjectsTypes.BILL);
        records.getObject().get(PROJECT, id);
        var project = Actor.withModuleRights(() -> records.getObject().lock(PROJECT, id));
        if (!project.text("billing").equals("PREPAID")) throw Problem.conflict("This project has no prepaid hours.");
        var state = state(id);
        if (state.extra().signum() == 0) throw Problem.conflict("There are no extra hours to bill.");
        if (state.extraPrice() == null) throw Problem.conflict("Some of these hours have no price per hour. Add a rate, or sell a pack for them.");
        return Actor.withModuleRights(() -> {
            var pack = records.getObject().make(HOUR_PACK, Map.of("projectId", id, "hours", state.extra(), "price", state.extraPrice(), "startsOn", state.extraFrom(), "endsOn", state.extraTo(), "note", "Extra hours"));
            var made = records.getObject().get(HOUR_PACK, pack);
            if (made.number("price").signum() > 0) bill(made);
            return pack;
        });
    }

    /** The next month, with its draft invoice. */
    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("""
                SELECT h.id FROM projects.hour_pack h JOIN projects.project p ON p.id = h.project_id WHERE h.monthly AND NOT h.renewed AND h.archived_at IS NULL AND h.ends_on < ?::date
                   AND p.archived_at IS NULL AND p.state IN ('PLANNED', 'ACTIVE') AND p.billing = 'PREPAID' ORDER BY h.id""", today).getValues(0, UUID.class)) {
            var pack = records.getObject().lock(HOUR_PACK, id);
            // After a long pause every month that was missed is made, as each was agreed.
            for (int i = 0; i < 120 && pack.date("endsOn").isBefore(today); i++) {
                var values = new HashMap<String, Object>(Map.of("projectId", pack.get("projectId"), "hours", pack.get("hours"), "price", pack.get("price"), "startsOn", pack.date("endsOn").plusDays(1), "monthly", true, "carry", pack.yes("carry")));
                var next = records.getObject().make(HOUR_PACK, values);
                db.execute("UPDATE projects.hour_pack SET renewed = true WHERE id = ?::uuid", pack.id());
                pack = records.getObject().get(HOUR_PACK, next);
                boolean client = db.fetchOne("SELECT 1 FROM projects.project WHERE id = ?::uuid AND contact_id IS NOT NULL LIMIT 1", pack.get("projectId")) != null;
                if (client && pack.number("price").signum() > 0) bill(pack);
            }
        }
    }

    record Low(UUID project, String name, State state) {}

    private List<Low> all() {
        return db.fetch("SELECT id, name FROM projects.project WHERE billing = 'PREPAID' AND archived_at IS NULL AND state IN ('PLANNED', 'ACTIVE') ORDER BY name, id").map(r -> new Low(r.get(0, UUID.class), r.get(1, String.class), state(r.get(0, UUID.class))));
    }

    Watch low() {
        return new Watch("projects.prepaid", "Prepaid hours that are used up", Watch.Kind.UNUSUAL, "Less than a tenth is left, or there are extra hours. Sell more hours, or bill the extra ones.", ProjectsTypes.MONEY, day -> {
            var found = new ArrayList<Watch.Finding>();
            for (var p : all()) {
                var bought = p.state().packs().stream().filter(k -> !day.isBefore(k.startsOn()) && !day.isAfter(k.usableUntil())).map(Pack::hours).reduce(BigDecimal.ZERO, BigDecimal::add);
                boolean extra = p.state().extra().signum() > 0;
                if (!extra && (bought.signum() == 0 || p.state().left().multiply(BigDecimal.TEN).compareTo(bought) >= 0)) continue;
                if (found.size() < Watch.MOST) found.add(new Watch.Finding(p.name() + ": " + (extra ? plain(p.state().extra()) + " extra hours" : plain(p.state().left()) + " hours left"), "/r/" + PROJECT + "/" + p.project()));
            }
            return found;
        });
    }

    private static String plain(BigDecimal n) { return n.signum() == 0 ? "0" : n.stripTrailingZeros().toPlainString(); }

    @Configuration
    static class Types {

        @Bean
        RecordType projectHourPack(PrepaidHours prepaid) {
            return new RecordType(HOUR_PACK, "Prepaid hours", "Prepaid hours", "projects.hour_pack", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(),
                    Field.of("hours", "Hours", Kind.DECIMAL).asRequired(), Field.of("price", "Price before tax", Kind.MONEY).asRequired().sensitive(ProjectsTypes.MONEY), Field.of("startsOn", "First day", Kind.DATE).startingWith("TODAY"),
                    Field.of("endsOn", "Last day. Empty: a year", Kind.DATE), Field.of("monthly", "The same again every month", Kind.YES_NO), Field.of("carry", "Unused hours can be used one month longer", Kind.YES_NO).hiddenInList(),
                    Field.of("usableUntil", "Can be used until", Kind.DATE).asReadOnly().hiddenInList(), Field.link("invoiceId", "Invoice", Accounting.INVOICE).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-startsOn").beforeSave(prepaid::check).printed(r -> "Prepaid hours", r -> null, "price", "invoiceId", "note")
                    .beforeArchive(r -> { if (prepaid.billed(r.link("invoiceId"))) throw Problem.conflict("There is an invoice for this. Archive its draft, or credit it, first."); })
                    .action(new Action("bill", "Start an invoice", ProjectsTypes.BILL, false, r -> !r.archived() && r.number("price").signum() > 0 && !prepaid.billed(r.link("invoiceId")), prepaid::bill));
        }

        @Bean
        Report projectPrepaid(PrepaidHours prepaid) {
            return new Report("projects.prepaid", "Prepaid hours", "What was bought ahead, what is used and what is left, for projects that are not finished.", ProjectsTypes.REPORTS, List.of(), a -> {
                var sheet = sheet(text("Project"), text("Hours"), date("Can be used until"), number("Bought"), number("Used"), number("Left"));
                for (var p : prepaid.all()) {
                    for (var k : p.state().packs()) sheet.row(0, "/r/" + HOUR_PACK + "/" + k.id(), p.name(), k.name(), k.usableUntil(), k.hours(), k.used(), k.left());
                    if (p.state().extra().signum() > 0) sheet.row(0, "/r/" + PROJECT + "/" + p.project(), p.name(), "Extra hours", null, null, p.state().extra(), p.state().extra().negate());
                }
                return sheet.note("Only approved, billable hours count. The hours that end first are used first.").done();
            });
        }
    }
}
