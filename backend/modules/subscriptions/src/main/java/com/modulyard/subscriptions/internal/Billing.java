package com.modulyard.subscriptions.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.accounting.Sums;
import com.modulyard.accounting.Totals;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Pricing.Price;
import com.modulyard.subscriptions.internal.Store.Part;
import com.modulyard.subscriptions.internal.Store.Sub;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/** Works out what a subscription costs, and puts it on an invoice. A preview is the same bill, only not saved. */
@Component
class Billing {

    /** @param amount below zero for a credit; @param credit the prepaid credit that is used, or null; @param from the time it is for */
    record Line(String kind, UUID plan, UUID priceId, LocalDate from, LocalDate to, String description, BigDecimal quantity, BigDecimal price, BigDecimal discount, BigDecimal amount, UUID credit) {}
    /** @param counted the units whose usage is billed here, up to and with a day; @param total below zero when the customer gets money back */
    record Bill(String kind, int round, LocalDate from, LocalDate to, List<Line> lines, boolean discounted, Map<String, LocalDate> counted, BigDecimal net, BigDecimal tax, BigDecimal rounding, BigDecimal total) {}
    /** @param invoice the invoice or credit note, or null when there was nothing to pay */
    record Saved(UUID id, UUID invoice, BigDecimal total) {}

    private final DSLContext db;
    private final Store store;
    private final Totals totals;
    private final ItemLookup items;
    private final ItemAccounts accounts;
    private final Ledger ledger;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Settlements> settlements;
    private final Company.Current companies;
    private final Credits credits;

    Billing(DSLContext db, Store store, Totals totals, ItemLookup items, ItemAccounts accounts, Ledger ledger, ObjectProvider<Records> records, ObjectProvider<Settlements> settlements, Company.Current companies, Credits credits) {
        this.db = db;
        this.credits = credits;
        this.store = store;
        this.totals = totals;
        this.items = items;
        this.accounts = accounts;
        this.ledger = ledger;
        this.records = records;
        this.settlements = settlements;
        this.companies = companies;
    }

    // ---- lines

    private int decimals() { return Company.decimals(companies.get().currencyCode()); }

    private static String name(Part p) { return p.plan().name() + " (price version " + p.price().number() + p.price().why() + ")"; }

    private String dates(LocalDate from, LocalDate to) {
        var company = companies.get();
        return from.equals(to) ? company.date(from) : company.date(from) + " to " + company.date(to);
    }

    private String step(Pricing.Part part, String what) {
        if (part.from() == null) return "";
        var company = companies.get();
        return ", " + what + " " + company.number(part.from()) + (part.to() == null ? " and more" : " to " + company.number(part.to()));
    }

    private static boolean discounts(Sub s) { return s.coupon() != null && (s.coupon().plan() == null || s.coupon().plan().equals(s.main().plan().id())); }

    /** Whether the next full period still gets the coupon. Before the start nothing of it is used. */
    private static boolean discountsNext(Sub s) {
        var left = s.is("DRAFT") ? s.coupon() == null ? null : s.coupon().periods() : s.couponLeft();
        return discounts(s) && (left == null || left > 0);
    }

    /** What is paid ahead for one plan or add-on, from a day until the end of its period. */
    private List<Line> ahead(Sub s, Part p, LocalDate from, LocalDate start, LocalDate end, boolean discounted) {
        var company = companies.get();
        long days = Pricing.days(from, end), of = Pricing.days(start, end);
        var price = p.price();
        var percent = discounted ? s.coupon().percent() : null;
        var lines = new ArrayList<Line>();
        record Charge(String about, BigDecimal quantity, BigDecimal price) {}
        var charges = new ArrayList<Charge>();
        if (price.base().signum() > 0) charges.add(new Charge(price.kind().equals("FIXED") ? "" : ", fixed part", price.kind().equals("FIXED") && p.plan().kind().equals("ADD_ON") ? BigDecimal.valueOf(p.quantity()) : BigDecimal.ONE, price.base()));
        var what = price.unit() == null ? "people" : price.unit();
        if (price.person()) for (var part : Pricing.counted(price, BigDecimal.valueOf(p.quantity()), 1, 1)) {
            charges.add(new Charge(step(part, what) + (price.included().signum() > 0 ? ", " + company.number(price.included()) + " " + what + " included" : ""), part.quantity(), part.price()));
        }
        for (var c : charges) {
            var about = name(p) + c.about();
            // A part of a period is one amount, with its calculation in words.
            if (days == of) lines.add(line("TIME", p, from, end, about + ", " + dates(from, end), c.quantity(), c.price(), percent));
            else lines.add(line("TIME", p, from, end, about + ", " + (c.quantity().compareTo(BigDecimal.ONE) == 0 ? "" : company.number(c.quantity()) + " x ") + plain(c.price()) + " for " + days + " of " + of + " days, " + dates(from, end),
                    BigDecimal.ONE, Pricing.share(c.quantity().multiply(c.price()), days, of, decimals()), percent));
        }
        if (discounted && s.coupon().amount() != null && p.plan().id().equals(s.main().plan().id())) {
            var most = lines.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            var off = Pricing.share(s.coupon().amount(), days, of, decimals()).min(most);
            if (off.signum() > 0) lines.add(line("COUPON", p, from, end, "Coupon " + s.coupon().code() + (days == of ? "" : ", " + plain(s.coupon().amount()) + " for " + days + " of " + of + " days") + ", " + dates(from, end), BigDecimal.ONE, off.negate(), null));
        }
        return lines;
    }

    private String plain(BigDecimal price) { return price.stripTrailingZeros().scale() > decimals() ? companies.get().number(price) : companies.get().money(price); }

    private Line line(String kind, Part p, LocalDate from, LocalDate to, String about, BigDecimal quantity, BigDecimal price, BigDecimal discount) {
        return new Line(kind, p.plan().id(), p.price().id(), from, to, about, quantity, price, discount, Sums.line(quantity, price, discount, null, false, decimals()).shown(), null);
    }

    private List<Line> setup(Part p, LocalDate day) {
        return p.price().setup().signum() == 0 ? List.of() : List.of(line("SETUP", p, day, day, p.plan().name() + " (price version " + p.price().number() + "), set-up fee", BigDecimal.ONE, p.price().setup(), null));
    }

    /** Not billed yet, until the end of a day. Events that came late are in it too. */
    BigDecimal used(Sub s, String unit, LocalDate until) {
        return db.fetchSingle("SELECT coalesce(sum(quantity), 0) FROM subscriptions.usage_event WHERE subscription_id = ?::uuid AND bill_id IS NULL AND lower(unit) = lower(?) AND at < ?::timestamptz", s.id(), unit, after(until)).get(0, BigDecimal.class);
    }

    private java.time.OffsetDateTime after(LocalDate day) { return day.plusDays(1).atStartOfDay(companies.get().timeZone()).toOffsetDateTime(); }

    /** What was used in this period until the end of a day. Included units and steps are for a full period, and shrink with a shorter one. */
    private List<Line> used(Sub s, Part p, LocalDate until) {
        var price = p.price();
        var company = companies.get();
        var from = p.since() == null || p.since().isBefore(s.start()) ? s.start() : p.since();
        var quantity = used(s, price.unit(), until);
        if (quantity.signum() == 0) return List.of();
        long days = Math.max(1, Pricing.days(from, until)), of = Pricing.days(s.start(), s.end());
        var to = until.isBefore(from) ? from : until;
        var included = Pricing.shrink(price.included(), days, of);
        var about = name(p) + ", " + company.number(quantity) + " " + price.unit() + " used" + (included.signum() > 0 ? ", " + company.number(included.min(quantity)) + " included" : "");
        var prepaid = credits.cover(s.id(), price.unit(), until, day -> used(s, price.unit(), day).subtract(included).max(BigDecimal.ZERO));
        var lines = new ArrayList<Line>();
        for (var t : prepaid) lines.add(new Line("PREPAID", p.plan().id(), price.id(), from, to, "Paid with prepaid credits: " + company.number(t.quantity()) + " " + price.unit() + " from " + t.name(), t.quantity(), BigDecimal.ZERO, null, BigDecimal.ZERO, t.credit()));
        var parts = Pricing.counted(price, quantity.subtract(prepaid.stream().map(Credits.Taken::quantity).reduce(BigDecimal.ZERO, BigDecimal::add)), days, of);
        var when = ", " + dates(from, to) + (days < of && price.included().signum() + price.steps().size() > 0 ? " (" + days + " of " + of + " days)" : "");
        if (parts.isEmpty()) lines.addFirst(line("USAGE", p, from, to, about + when, BigDecimal.ONE, BigDecimal.ZERO, null));
        for (int i = 0; i < parts.size(); i++) lines.add(i, line("USAGE", p, from, to, about + step(parts.get(i), price.unit()) + when, parts.get(i).quantity(), parts.get(i).price(), null));
        return lines;
    }

    /** Gives back what was paid for the time from a day on. Earlier credits for the same time count too, so nothing is given back twice. */
    private List<Line> unused(Sub s, List<Part> parts, LocalDate day) {
        var lines = new ArrayList<Line>();
        for (var p : parts) {
            var r = db.fetchSingle("""
                    SELECT coalesce(sum(l.amount * (l.ends_on - greatest(l.starts_on, ?::date) + 1) / (l.ends_on - l.starts_on + 1)), 0), max(l.ends_on), max(l.ends_on - l.starts_on + 1)
                      FROM subscriptions.bill b JOIN subscriptions.bill_line l ON l.bill_id = b.id WHERE b.subscription_id = ?::uuid AND l.price_id = ?::uuid AND l.kind IN ('TIME', 'COUPON', 'CREDIT') AND l.ends_on >= ?::date""", day, s.id(), p.price().id(), day);
            var amount = r.get(0, BigDecimal.class).setScale(decimals(), RoundingMode.HALF_UP);
            if (amount.signum() <= 0) continue;
            var end = r.get(1, LocalDate.class);
            lines.add(line("CREDIT", p, day, end, "Unused time given back: " + name(p) + ", " + Pricing.days(day, end) + " of " + r.get(2) + " days, " + dates(day, end), BigDecimal.ONE, amount.negate(), null));
        }
        return lines;
    }

    // ---- bills

    private Bill bill(Sub s, String kind, int round, LocalDate from, LocalDate to, List<Line> lines, boolean discounted, Map<String, LocalDate> counted) {
        if (lines.isEmpty()) return new Bill(kind, round, from, to, lines, discounted, counted, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        boolean credit = credit(lines);
        var values = document(s, lines, credit);
        // The same rules as for a typed invoice, with its own copies of the lines as they are filled in.
        var draft = new Draft(null, values);
        totals.apply(draft, true, l -> false, l -> java.util.Optional.empty());
        if (!draft.problems().isEmpty()) throw Problem.invalid(draft.problems().values().iterator().next());
        java.util.function.Function<String, BigDecimal> sum = f -> credit ? draft.number(f).negate() : draft.number(f);
        return new Bill(kind, round, from, to, lines, discounted, counted, sum.apply("net"), sum.apply("tax"), sum.apply("rounding"), sum.apply("total"));
    }

    private static boolean credit(List<Line> lines) { return lines.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add).signum() < 0; }

    /** A credit note shows its amounts above zero, so there the signs turn around. */
    private Map<String, Object> document(Sub s, List<Line> lines, boolean credit) {
        var found = new HashMap<UUID, ItemLookup.Info>();
        var values = new HashMap<String, Object>(Map.of("contactId", s.payer(), "date", s.today(), "taxIncluded", s.taxIncluded(), "reference", s.number(), "kind", credit ? "CREDIT" : "NORMAL"));
        values.put("branchId", s.branch());
        values.put("lines", lines.stream().map(l -> {
            var line = new HashMap<String, Object>(Map.of("description", l.description(), "quantity", l.quantity(), "price", credit ? l.price().negate() : l.price()));
            line.put("discount", l.discount());
            var id = s.parts().stream().map(Part::plan).filter(p -> p.id().equals(l.plan())).findFirst().orElseGet(() -> store.plan(l.plan())).item();
            var item = id == null ? null : found.computeIfAbsent(id, items::get);
            if (item != null) line.put("taxGroupId", item.taxGroup());
            if (item != null && ((BigDecimal) line.get("price")).signum() >= 0) line.put("itemId", item.id());
            else line.put("accountId", item == null ? ledger.account("SALES") : accounts.sales(item));
            return line;
        }).toList());
        return values;
    }

    private static Map<String, LocalDate> counted(List<Part> parts, LocalDate until) {
        var counted = new LinkedHashMap<String, LocalDate>();
        for (var p : parts) if (p.price().usage()) counted.put(p.price().unit(), until);
        return counted;
    }

    /** What the usage of this period costs until today, before tax. */
    BigDecimal usedMoney(Sub s) { return !s.is("ACTIVE") || s.start() == null ? BigDecimal.ZERO : usage(s, s.parts(), s.today()).stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add); }

    private List<Line> usage(Sub s, List<Part> parts, LocalDate until) {
        // Usage during the trial is free. It is marked as billed, so the first period starts at zero.
        return s.is("TRIAL") ? List.of() : parts.stream().filter(p -> p.price().usage()).flatMap(p -> used(s, p, until).stream()).toList();
    }

    /** What a contract says usage costs at least. A shorter period needs less, and usage that was billed in between counts. */
    private List<Line> withLeast(Sub s, List<Line> usage, LocalDate until) {
        if (!s.is("ACTIVE") || s.start() == null) return usage;
        var r = db.fetchOne("SELECT least_usage, greatest(starts_on, ?::date) FROM subscriptions.term WHERE subscription_id = ?::uuid AND state = 'ACTIVE' AND least_usage IS NOT NULL AND starts_on <= ?::date", s.start(), s.id(), until);
        var part = s.parts().stream().filter(p -> p.price().usage()).findFirst().orElse(null);
        if (r == null || part == null) return usage;
        var from = r.get(1, LocalDate.class);
        long days = Pricing.days(from, until), of = Pricing.days(s.start(), s.end());
        var least = Pricing.share(r.get(0, BigDecimal.class), days, of, decimals());
        var billed = db.fetchSingle("SELECT coalesce(sum(l.amount), 0) FROM subscriptions.bill b JOIN subscriptions.bill_line l ON l.bill_id = b.id WHERE b.subscription_id = ?::uuid AND l.kind = 'USAGE' AND l.starts_on >= ?::date AND l.ends_on <= ?::date AND b.kind = 'CHANGE'", s.id(), s.start(), s.end()).get(0, BigDecimal.class);
        var missing = least.subtract(billed).subtract(usage.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        if (missing.signum() <= 0) return usage;
        var all = new ArrayList<>(usage);
        all.add(line("LEAST", part, from, until, "Up to the agreed minimum of " + companies.get().money(least) + " for usage, " + dates(from, until) + (days < of ? " (" + days + " of " + of + " days)" : ""), BigDecimal.ONE, missing, null));
        return all;
    }

    /** One full period, paid ahead, after what is still open from before. */
    private Bill period(Sub s, List<Part> parts, List<Line> before, Map<String, LocalDate> counted, LocalDate anchor, int period, int round, List<Part> added) {
        var plan = parts.getFirst().plan();
        LocalDate start = plan.start(anchor, period), end = plan.start(anchor, period + 1).minusDays(1);
        boolean discounted = discountsNext(s.with(parts)), first = db.fetchOne("SELECT 1 FROM subscriptions.bill WHERE subscription_id = ?::uuid AND kind = 'PERIOD' LIMIT 1", s.id()) == null;
        var lines = new ArrayList<>(before);
        for (var p : first ? parts : added) lines.addAll(setup(p, start));
        for (var p : parts) lines.addAll(ahead(s.with(parts), p, start, start, end, discounted));
        return bill(s, "PERIOD", round, start, end, lines, discounted, counted);
    }

    /** The first paid period, or the first one after a pause. */
    Bill first(Sub s, LocalDate day) {
        return period(s, s.parts(), List.of(), s.is("TRIAL") ? counted(s.parts(), day.minusDays(1)) : Map.of(), day, 0, s.is("PAUSED") ? s.round() + 1 : s.round(), List.of());
    }

    /** With the prices that were planned for the next period. */
    List<Part> moved(Sub s) { return s.parts().stream().map(p -> new Part(p.plan(), store.price(p.nextPrice() == null ? p.price().id() : p.nextPrice(), s.id(), s.nextOn()), p.quantity(), p.nextPrice() == null ? p.since() : s.nextOn(), null)).toList(); }

    /** What happens on the day the running period or trial is over: usage of the old one, and the next one unless it stops here. */
    Bill close(Sub s) {
        if (!s.atEnd().equals("RENEW")) return bill(s, "STOP", s.round(), s.start(), s.end(), withLeast(s, usage(s, s.parts(), s.end()), s.end()), false, counted(s.parts(), s.end()));
        var parts = moved(s);
        if (s.is("TRIAL")) return first(s.with(parts), s.nextOn());
        return period(s, parts, withLeast(s, usage(s, s.parts(), s.end()), s.end()), counted(s.parts(), s.end()), s.anchor(), s.periods() + 1, s.round(), List.of());
    }

    /** What the next bill looks like if nothing changes. Null when none is planned. */
    Bill upcoming(Sub s) {
        return switch (s.state()) {
            case "DRAFT", "PLANNED" -> first(s, (s.startsOn().isBefore(s.today()) ? s.today() : s.startsOn()).plusDays(s.trial()));
            case "TRIAL", "ACTIVE" -> close(s);
            case "PAUSED" -> s.resumeOn() == null ? null : first(s, s.resumeOn());
            default -> null;
        };
    }

    /** Other parts from today on. What stays the same is not touched. */
    Bill change(Sub s, List<Part> to) {
        var day = s.today();
        Predicate<Part> gone = p -> to.stream().noneMatch(p::same), fresh = p -> s.parts().stream().noneMatch(p::same);
        boolean sameLength = s.main().plan().sameLength(to.getFirst().plan());
        var old = sameLength ? s.parts().stream().filter(gone).toList() : s.parts();
        var added = to.stream().skip(1).filter(p -> s.parts().stream().noneMatch(q -> q.plan().id().equals(p.plan().id()))).toList();
        var lines = new ArrayList<>(usage(s, old, day.minusDays(1)));
        lines.addAll(unused(s, old, day));
        var counted = counted(old, day.minusDays(1));
        if (!sameLength) return period(s, to, lines, counted, day, 0, s.round() + 1, added);
        for (var p : added) lines.addAll(setup(p, day));
        // The coupon counts for the rest of this period if it counted for its beginning.
        boolean discounted = discounts(s.with(to)) && db.fetchOne("SELECT 1 FROM subscriptions.bill WHERE subscription_id = ?::uuid AND kind = 'PERIOD' AND round = ? AND starts_on = ?::date AND discounted LIMIT 1", s.id(), s.round(), s.start()) != null;
        for (var p : to) if (fresh.test(p)) lines.addAll(ahead(s.with(to), p, day, s.start(), s.end(), discounted));
        return bill(s, "CHANGE", s.round(), day, s.end(), lines, false, counted);
    }

    /** Stopping today: usage with today's, and the rest of the time back. */
    Bill stop(Sub s) {
        var lines = new ArrayList<>(withLeast(s, usage(s, s.parts(), s.today()), s.today()));
        if (s.is("ACTIVE")) lines.addAll(unused(s, s.parts(), s.today()));
        return bill(s, "STOP", s.round(), s.start(), s.today(), lines, false, counted(s.parts(), s.today()));
    }

    /** One full period of a plan or add-on without usage, tax and coupons, to compare prices. */
    BigDecimal period(Part p) {
        var price = p.price();
        var sum = price.kind().equals("FIXED") && p.plan().kind().equals("ADD_ON") ? price.base().multiply(BigDecimal.valueOf(p.quantity())) : price.base();
        if (price.person()) for (var part : Pricing.counted(price, BigDecimal.valueOf(p.quantity()), 1, 1)) sum = sum.add(part.amount());
        return sum.setScale(decimals(), RoundingMode.HALF_UP);
    }

    /** What it brings in a month before tax, without usage. Only a coupon that never ends makes it less. */
    BigDecimal monthly(Sub s, List<Part> parts) {
        var with = s.with(parts);
        var sum = BigDecimal.ZERO;
        var day = s.today();
        for (var p : parts) {
            var amount = ahead(with, p, day, day, day, discounts(with) && s.coupon().periods() == null).stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (s.taxIncluded() && p.plan().item() != null) {
                var group = items.get(p.plan().item()).taxGroup();
                var percent = group == null ? null : items.taxPercent(group, day).orElse(null);
                if (percent != null) amount = amount.multiply(BigDecimal.valueOf(100)).divide(percent.add(BigDecimal.valueOf(100)), 10, RoundingMode.HALF_UP);
            }
            sum = sum.add(amount);
        }
        return Pricing.monthly(sum, parts.getFirst().plan().unit(), parts.getFirst().plan().every(), decimals());
    }

    // ---- saving

    /** @param dueNow true when the money is collected at once */
    Saved save(Sub s, Bill b, boolean dueNow) {
        if (b.lines().isEmpty() && b.counted().isEmpty() && !b.kind().equals("PERIOD")) return new Saved(null, null, BigDecimal.ZERO);
        var company = Actor.current().requireCompany();
        UUID id;
        try {
            id = db.fetchSingle("INSERT INTO subscriptions.bill (company_id, subscription_id, kind, round, starts_on, ends_on, made_on, net, tax, rounding, total, discounted) VALUES (?::uuid, ?::uuid, ?, ?, ?::date, ?::date, ?::date, ?, ?, ?, ?, ?) RETURNING id",
                    company, s.id(), b.kind(), b.round(), b.from(), b.to(), s.today(), b.net(), b.tax(), b.rounding(), b.total(), b.discounted()).get(0, UUID.class);
        } catch (DuplicateKeyException e) {
            throw Problem.conflict("This period is billed already.");
        }
        int position = 0;
        for (var l : b.lines()) db.execute("INSERT INTO subscriptions.bill_line (company_id, bill_id, position, kind, plan_id, price_id, starts_on, ends_on, description, quantity, price, discount, amount) VALUES (?::uuid, ?::uuid, ?, ?, ?::uuid, ?::uuid, ?::date, ?::date, ?, ?, ?, ?, ?)",
                company, id, position++, l.kind(), l.plan(), l.priceId(), l.from(), l.to(), l.description(), l.quantity(), l.price(), l.discount(), l.amount());
        for (var l : b.lines()) if (l.credit() != null) credits.take(id, l.credit(), l.quantity());
        b.counted().forEach((unit, until) -> db.execute("UPDATE subscriptions.usage_event SET bill_id = ?::uuid WHERE subscription_id = ?::uuid AND bill_id IS NULL AND lower(unit) = lower(?) AND at < ?::timestamptz", id, s.id(), unit, after(until)));
        if (b.discounted() && b.kind().equals("PERIOD")) db.execute("UPDATE subscriptions.subscription SET coupon_left = coupon_left - 1 WHERE id = ?::uuid", s.id());
        if (s.test() || b.total().signum() == 0) return new Saved(id, null, b.total());
        var invoice = post(s, b.lines(), dueNow);
        db.execute("UPDATE subscriptions.bill SET invoice_id = ?::uuid WHERE id = ?::uuid", invoice, id);
        return new Saved(id, invoice, b.total());
    }

    /** After somebody credited the whole invoice, for example because the address on it was wrong. The lines stay the ones that were billed. */
    UUID again(Sub s, UUID bill) {
        var old = db.fetchOne("""
                SELECT i.id, i.number FROM subscriptions.bill b JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.id = ?::uuid AND b.subscription_id = ?::uuid AND i.kind = 'NORMAL' AND
                    i.total = (SELECT coalesce(sum(c.total), 0) FROM accounting.invoice c WHERE c.against_id = i.id AND c.kind = 'CREDIT' AND c.state <> 'DRAFT')""", bill, s.id());
        if (old == null) throw Problem.conflict("Credit the whole invoice first. Then it can be made again.");
        var lines = db.resultQuery("SELECT kind, plan_id, price_id, starts_on, ends_on, description, quantity, price, discount, amount FROM subscriptions.bill_line WHERE bill_id = ?::uuid ORDER BY position", bill)
                .fetch(r -> new Line(r.get(0, String.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, String.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class), null));
        var made = post(s, lines, false);
        db.execute("UPDATE subscriptions.bill SET invoice_id = ?::uuid WHERE id = ?::uuid", made, bill);
        return made;
    }

    /** A real invoice in the books, or a credit note against the newest invoice. */
    private UUID post(Sub s, List<Line> lines, boolean dueNow) {
        boolean credit = credit(lines);
        var values = document(s, lines, credit);
        if (dueNow || credit) values.put("dueOn", s.today());
        if (credit) values.put("againstId", db.fetchOptional("SELECT i.id FROM subscriptions.bill b JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.subscription_id = ?::uuid AND i.kind = 'NORMAL' AND i.contact_id = ?::uuid ORDER BY b.id DESC LIMIT 1", s.id(), s.payer()).map(r -> r.get(0, UUID.class)).orElse(null));
        var id = Actor.withModuleRights(() -> {
            var made = records.getObject().make(Accounting.INVOICE, values);
            records.getObject().act(Accounting.INVOICE, made, "post");
            return made;
        });
        if (credit) return id;
        var settle = settlements.getObject();
        for (var old : db.fetch("SELECT i.id FROM subscriptions.bill b JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.subscription_id = ?::uuid AND i.contact_id = ?::uuid AND i.kind = 'CREDIT' AND i.state = 'OPEN' ORDER BY b.id", s.id(), s.payer()).getValues(0, UUID.class)) {
            var debt = settle.of(id);
            var money = settle.of(old);
            var amount = debt.balance().min(money.balance());
            if (amount.signum() > 0) settle.settle(debt.id(), money.id(), amount, s.today(), true);
        }
        return id;
    }
}
