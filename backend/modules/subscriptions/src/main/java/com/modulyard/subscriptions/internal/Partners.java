package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.Contacts;
import com.modulyard.contacts.PortalPart;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A reseller pays for its customers and gets a lower price. Another partner brings customers and gets a part of what they pay. */
@Configuration
class Partners {

    /** The agreement of a partner that counts on a day. Parameters: partner, day, day. */
    private static final String AGREED = """
            SELECT a.id, a.kind, a.percent FROM subscriptions.partner a WHERE a.contact_id = ?::uuid AND a.archived_at IS NULL AND a.starts_on <= ?::date AND (a.ends_on IS NULL OR a.ends_on >= ?::date)
             ORDER BY a.starts_on DESC, a.id DESC LIMIT 1""";
    private static final String ALLOWED = "SELECT 1 FROM subscriptions.partner a WHERE a.id = ?::uuid AND (NOT EXISTS (SELECT 1 FROM subscriptions.partner_plan p WHERE p.parent_id = a.id) OR EXISTS (SELECT 1 FROM subscriptions.partner_plan p WHERE p.parent_id = a.id AND p.plan_id = ?::uuid)) LIMIT 1";
    /** What a partner gets for the bills made from a day to another. Money given back lowers it, and an open invoice counts later. Parameters: partner or null twice, two days. */
    private static final String EARNED = """
            SELECT c.id, c.name, k.name, s.id, s.number, a.percent, sum(b.net) AS billed, coalesce(sum(b.net) FILTER (WHERE b.net < 0 OR i.state = 'PAID'), 0) AS paid,
                   coalesce(sum(b.net) FILTER (WHERE EXISTS (SELECT 1 FROM subscriptions.partner_payout_bill x WHERE x.bill_id = b.id)), 0) AS given,
                   array_agg(b.id) FILTER (WHERE (b.net < 0 OR i.state = 'PAID') AND NOT EXISTS (SELECT 1 FROM subscriptions.partner_payout_bill x WHERE x.bill_id = b.id)) AS open_bills,
                   coalesce(sum(b.net) FILTER (WHERE (b.net < 0 OR i.state = 'PAID') AND NOT EXISTS (SELECT 1 FROM subscriptions.partner_payout_bill x WHERE x.bill_id = b.id)), 0) AS open
              FROM subscriptions.bill b JOIN subscriptions.subscription s ON s.id = b.subscription_id JOIN contacts.contact c ON c.id = s.partner_id JOIN contacts.contact k ON k.id = s.contact_id JOIN accounting.invoice i ON i.id = b.invoice_id
              CROSS JOIN LATERAL (SELECT a.* FROM subscriptions.partner a WHERE a.contact_id = s.partner_id AND a.archived_at IS NULL AND a.starts_on <= b.made_on AND (a.ends_on IS NULL OR a.ends_on >= b.made_on) ORDER BY a.starts_on DESC, a.id DESC LIMIT 1) a
             WHERE a.kind = 'COMMISSION' AND (a.months IS NULL OR b.made_on < s.starts_on + make_interval(months => a.months)) AND (?::uuid IS NULL OR c.id = ?::uuid) AND b.made_on BETWEEN ?::date AND ?::date AND i.state IN ('OPEN', 'PAID')
               AND (NOT EXISTS (SELECT 1 FROM subscriptions.partner_plan p WHERE p.parent_id = a.id) OR EXISTS (SELECT 1 FROM subscriptions.partner_plan p WHERE p.parent_id = a.id AND p.plan_id = s.plan_id))
             GROUP BY c.id, c.name, k.name, s.id, s.number, a.percent ORDER BY c.name, k.name, s.number""";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Partners(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.companies = companies;
        this.db = db;
        this.records = records;
    }

    /** Percent off for the reseller that pays, or null. */
    static BigDecimal off(DSLContext db, UUID subscription, UUID plan, LocalDate day) {
        var partner = db.fetchSingle("SELECT partner_id FROM subscriptions.subscription WHERE id = ?::uuid", subscription).get(0, UUID.class);
        if (partner == null) return null;
        var a = db.fetchOne(AGREED, partner, day, day);
        return a == null || !"RESELLER".equals(a.get(1)) || db.fetchOne(ALLOWED, a.get(0), plan) == null ? null : a.get(2, BigDecimal.class);
    }

    /** A reseller pays for its customers, so it is filled in. */
    static void check(DSLContext db, Draft d) {
        var partner = d.link("partnerId");
        if (partner == null || d.date("startsOn") == null) return;
        if (partner.equals(d.link("contactId"))) d.problem("partnerId", "The partner is somebody else than the customer.");
        var a = db.fetchOne(AGREED, partner, d.date("startsOn"), d.date("startsOn"));
        if (a == null) d.problem("partnerId", "There is no partner agreement for this day. Make one first.");
        else if ("RESELLER".equals(a.get(1))) {
            if (d.link("payerId") != null && !d.link("payerId").equals(partner)) d.problem("payerId", "A reseller pays for its customers. Leave this empty.");
            if (d.link("planId") != null && db.fetchOne(ALLOWED, a.get(0), d.link("planId")) == null) d.problem("planId", "This partner does not sell this plan.");
            d.set("payerId", partner);
        }
    }

    @Bean
    RecordType subscriptionsPartner() {
        return new RecordType(PARTNER, "Partner agreement", "Partner agreements", "subscriptions.partner", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Partner", Contacts.CONTACT).asRequired(),
                Field.choice("kind", "How it works", "RESELLER", "Sells our plans and pays us, for less", "COMMISSION", "Brings customers and gets a part of what they pay").asRequired().startingWith("RESELLER"),
                Field.of("percent", "Percent", Kind.DECIMAL).asRequired(), Field.of("months", "A part of the first so many months of each customer. Empty for always", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.of("startsOn", "From", Kind.DATE).asRequired().startingWith("TODAY"), Field.of("endsOn", "Until", Kind.DATE), Field.lines("plans", "Plans and add-ons it is for. Empty for all", "subscriptions.partner_plan", Field.link("planId", "Plan", PLAN).asRequired()),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-startsOn").beforeSave(this::check).lockedWhen(r -> used(r.link("contactId"), r.date("startsOn")) ? Optional.of("Bills follow this agreement already. End it, and make a new one from a later day.") : Optional.empty())
                .action(new Action("end", "End today", PARTNER + ".edit", true, r -> !r.archived() && (r.date("endsOn") == null || r.date("endsOn").isAfter(today())) && !r.date("startsOn").isAfter(today()), r -> records.getObject().set(PARTNER, r.id(), Map.of("endsOn", today()), "ended")));
    }

    private LocalDate today() { return companies.get().today(); }

    private boolean used(UUID partner, LocalDate from) { return db.fetchOne("SELECT 1 FROM subscriptions.bill b JOIN subscriptions.subscription s ON s.id = b.subscription_id WHERE s.partner_id = ?::uuid AND b.made_on >= ?::date LIMIT 1", partner, from) != null; }

    private void check(Draft d) {
        var percent = d.number("percent");
        if (percent != null && (percent.signum() <= 0 || percent.compareTo(BigDecimal.valueOf(100)) >= 0)) d.problem("percent", "Enter more than 0 and less than 100.");
        if (d.text("kind") != null && d.text("kind").equals("RESELLER")) d.set("months", null);
        if (d.get("months") instanceof Integer n && (n < 1 || n > 240)) d.problem("months", "Enter between 1 and 240.");
        if (d.date("endsOn") != null && d.date("startsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (d.lines("plans").stream().map(l -> l.get("planId")).distinct().count() < d.lines("plans").size()) d.problem("plans", "A plan is here twice.");
        if (!d.problems().isEmpty() || d.link("contactId") == null || d.date("startsOn") == null || percent == null) return;
        var other = db.fetchOne("SELECT 1 FROM subscriptions.partner WHERE contact_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND starts_on <= coalesce(?::date, 'infinity') AND coalesce(ends_on, 'infinity') >= ?::date LIMIT 1", d.link("contactId"), d.isNew() ? null : d.before().id(), d.date("endsOn"), d.date("startsOn"));
        if (other != null) d.problem("startsOn", "This partner has another agreement in these days. End that one first.");
        var name = db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0, String.class);
        d.set("name", name + ", " + percent.stripTrailingZeros().toPlainString() + "% " + (d.text("kind").equals("RESELLER") ? "off" : "commission"));
    }

    // ---- paying them

    private static final LocalDate ALWAYS = LocalDate.of(1900, 1, 1);

    @Bean
    RecordType subscriptionsPartnerPayout() {
        return new RecordType(PARTNER_PAYOUT, "Commission payout", "Commission payouts", "subscriptions.partner_payout", "name", Field.text("name", "Payout").asReadOnly().searchable(), Field.link("partnerId", "Partner", Contacts.CONTACT).asRequired(),
                Field.of("until", "For bills made until", Kind.DATE).asRequired().startingWith("TODAY"), Field.link("accountId", "Account for commission", Accounting.ACCOUNT).choosingFrom("kind=EXPENSE").asRequired().hiddenInList(), Field.of("amount", "Commission", Kind.MONEY).asReadOnly(),
                Field.link("billId", "Bill to post and pay", Accounting.BILL).asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-until").beforeSave(this::checkPayout).afterSave(this::pay).lockedWhen(r -> r.archived() ? Optional.of("Make a new payout instead.") : billed(r) ? Optional.of("Change the bill instead. To start again, cancel or archive the bill, and then archive this.") : Optional.empty())
                .beforeArchive(r -> {
                    db.execute("DELETE FROM subscriptions.partner_payout_bill WHERE payout_id = ?::uuid", r.id());
                });
    }

    private boolean billed(Rec payout) {
        return payout.link("billId") != null && db.fetchOne("SELECT 1 FROM accounting.bill WHERE id = ?::uuid AND state <> 'CANCELLED' AND archived_at IS NULL LIMIT 1", payout.link("billId")) != null;
    }

    private org.jooq.Result<org.jooq.Record> open(UUID partner, LocalDate until) {
        var rows = db.fetch(EARNED, partner, partner, ALWAYS, until);
        rows.removeIf(r -> r.get("open_bills") == null);
        return rows;
    }

    private void checkPayout(Draft d) {
        if (!d.isNew()) {
            // Bringing it back would count the same bills again.
            throw Problem.conflict("Make a new payout instead.");
        }
        if (d.link("partnerId") == null || d.date("until") == null) return;
        if (d.date("until").isAfter(today())) d.problem("until", "This day is still to come.");
        // Two people at once would find the same bills.
        if (db.fetch("SELECT id FROM subscriptions.partner WHERE contact_id = ?::uuid AND kind = 'COMMISSION' FOR UPDATE", d.link("partnerId")).isEmpty()) d.problem("partnerId", "There is no agreement on commission with this partner.");
        if (!d.problems().isEmpty()) return;
        var decimals = Company.decimals(companies.get().currencyCode());
        var amount = open(d.link("partnerId"), d.date("until")).stream().map(r -> part(r.get("open", BigDecimal.class), r.get(5, BigDecimal.class), decimals)).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.signum() <= 0) {
            d.problem("until", amount.signum() < 0 ? "Money was given back, so the partner owes " + companies.get().money(amount.negate()) + ". It comes off the next commission." : "Nothing is left to pay for these days.");
            return;
        }
        d.set("amount", amount);
        d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("partnerId")).get(0) + ", until " + companies.get().date(d.date("until")));
    }

    /** Makes a draft bill from the partner with one line for each customer. Paying it is the usual work of accounting. */
    private void pay(Rec payout) {
        if (payout.link("billId") != null) return;
        var company = companies.get();
        var decimals = Company.decimals(company.currencyCode());
        var lines = new ArrayList<Map<String, Object>>();
        for (var r : open(payout.link("partnerId"), payout.date("until"))) {
            for (var bill : r.get("open_bills", UUID[].class)) db.execute("INSERT INTO subscriptions.partner_payout_bill (company_id, payout_id, bill_id) VALUES (?::uuid, ?::uuid, ?::uuid)", com.modulyard.platform.Actor.current().requireCompany(), payout.id(), bill);
            var part = part(r.get("open", BigDecimal.class), r.get(5, BigDecimal.class), decimals);
            if (part.signum() != 0) lines.add(Map.of("description", "Commission for " + r.get(2) + ", " + r.get(4) + ": " + company.number(r.get(5, BigDecimal.class)) + "% of " + company.money(r.get("open", BigDecimal.class)), "quantity", BigDecimal.ONE, "price", part, "accountId", payout.link("accountId")));
        }
        var bill = com.modulyard.platform.Actor.withModuleRights(() -> records.getObject().create(Accounting.BILL, new java.util.HashMap<>(Map.of("contactId", payout.link("partnerId"), "kind", "NORMAL", "date", today(), "reference", "Commission until " + company.date(payout.date("until")) + ", number " + db.fetchSingle("SELECT count(*) FROM subscriptions.partner_payout WHERE partner_id = ?::uuid", payout.link("partnerId")).get(0), "taxIncluded", false,
                "note", "Add the tax that the partner charges you, if any, before you post it.", "lines", lines))));
        records.getObject().set(PARTNER_PAYOUT, payout.id(), Map.of("billId", bill), "put into a bill");
    }

    /** What a partner was paid, in the portal. */
    @Bean
    PortalPart partnerPayoutPortal() {
        return new PortalPart() {
            @Override public About about() { return new About("partner_payouts", "Your commission", "subscriptions", 46); }
            @Override public List<Item> items(UUID contact) {
                var company = companies.get();
                return db.resultQuery("SELECT o.id, o.until, o.amount, b.state FROM subscriptions.partner_payout o JOIN accounting.bill b ON b.id = o.bill_id WHERE o.partner_id = ?::uuid AND o.archived_at IS NULL AND b.state <> 'CANCELLED' ORDER BY o.until DESC, o.id DESC LIMIT 60", contact)
                        .fetch(r -> new Item(r.get(0, UUID.class), "Commission until " + company.date(r.get(1, LocalDate.class)), r.get(1, LocalDate.class), company.currencyCode() + " " + company.money(r.get(2, BigDecimal.class)), "PAID".equals(r.get(3)) ? "Paid" : "On its way", false, List.of(), null, List.of()));
            }
        };
    }

    private static BigDecimal part(BigDecimal paid, BigDecimal percent, int decimals) { return paid.multiply(percent).movePointLeft(2).setScale(decimals, RoundingMode.HALF_UP); }

    @Bean
    Report subscriptionsPartners() {
        return new Report("subscriptions.partners", "Partner commission", "What partners get for the customers they brought, from bills made in these days. Only paid bills count. Pay it with a commission payout, which makes the bill.", SubscriptionsTypes.REPORTS,
                List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE), Field.link("partner", "Partner", Contacts.CONTACT)), a -> {
            var sheet = Report.sheet(Report.text("Partner"), Report.text("Customer"), Report.text("Subscription"), Report.money("Billed"), Report.money("Paid"), Report.number("Percent"), Report.money("Commission"), Report.money("Already in a payout"));
            var decimals = Company.decimals(companies.get().currencyCode());
            BigDecimal billed = BigDecimal.ZERO, paid = BigDecimal.ZERO, all = BigDecimal.ZERO, given = BigDecimal.ZERO;
            for (var r : db.fetch(EARNED, a.link("partner"), a.link("partner"), a.date("from"), a.date("to"))) {
                var part = part(r.get("paid", BigDecimal.class), r.get(5, BigDecimal.class), decimals);
                sheet.row(0, "/r/" + SUBSCRIPTION + "/" + r.get(3), r.get(1), r.get(2), r.get(4), r.get("billed"), r.get("paid"), r.get(5), part, part(r.get("given", BigDecimal.class), r.get(5, BigDecimal.class), decimals));
                billed = billed.add(r.get("billed", BigDecimal.class));
                paid = paid.add(r.get("paid", BigDecimal.class));
                all = all.add(part);
                given = given.add(part(r.get("given", BigDecimal.class), r.get(5, BigDecimal.class), decimals));
            }
            return sheet.total("Together", null, null, billed, paid, null, all, given).done();
        });
    }

    /** After signing in a partner sees its customers, and what it earned with each this year. */
    @Bean
    PortalPart partnerPortal() {
        return new PortalPart() {
            @Override public About about() { return new About("partner_customers", "Your customers with us", "subscriptions", 45); }
            @Override public List<Item> items(UUID contact) {
                var company = companies.get();
                var today = company.today();
                var earned = db.fetch(EARNED, contact, contact, today.withDayOfYear(1), today).intoMap(r -> r.get(3, UUID.class), r -> part(r.get("paid", BigDecimal.class), r.get(5, BigDecimal.class), Company.decimals(company.currencyCode())));
                return db.resultQuery("SELECT s.id, c.name, p.name, s.starts_on, s.state, s.next_on, s.monthly, s.payer_id = s.partner_id, s.at_end FROM subscriptions.subscription s JOIN contacts.contact c ON c.id = s.contact_id JOIN subscriptions.plan p ON p.id = s.plan_id WHERE s.partner_id = ?::uuid AND s.state <> 'DRAFT' AND NOT s.test AND s.archived_at IS NULL ORDER BY s.starts_on DESC, s.id DESC LIMIT 100", contact).fetch(r -> {
                    var about = new ArrayList<String>();
                    if (r.get(5) != null) about.add(("RENEW".equals(r.get(8)) ? "Next period on " : "Stops on ") + company.date(r.get(5, LocalDate.class)));
                    if (earned.containsKey(r.get(0, UUID.class))) about.add("You earned " + company.currencyCode() + " " + company.money(earned.get(r.get(0, UUID.class))) + " this year");
                    var state = switch (r.get(4, String.class)) { case "PLANNED" -> "Starts later"; case "TRIAL" -> "Free trial"; case "PAUSED" -> "Paused"; case "ENDED" -> "Ended"; default -> "Running"; };
                    return new Item(r.get(0, UUID.class), r.get(1) + ": " + r.get(2), r.get(3, LocalDate.class), Boolean.TRUE.equals(r.get(7, Boolean.class)) ? company.currencyCode() + " " + company.money(r.get(6, BigDecimal.class)) + " a month" : null, state, false, about, null, List.of());
                });
            }
        };
    }
}
