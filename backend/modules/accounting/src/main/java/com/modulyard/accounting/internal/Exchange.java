package com.modulyard.accounting.internal;

import static com.modulyard.accounting.internal.AccountingTypes.value;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Sums;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Other currencies: rates, documents and payments in them, and what they are worth at the end of a month. */
@Component
class Exchange {

    private final DSLContext db;
    private final Company.Current companies;
    private final Ledger ledger;

    Exchange(DSLContext db, Company.Current companies, Ledger ledger) {
        this.db = db;
        this.companies = companies;
        this.ledger = ledger;
    }

    /** The newest rate on that day, or null. */
    BigDecimal rate(String currency, LocalDate date) {
        var row = db.fetchOne("SELECT rate FROM accounting.exchange_rate WHERE currency = ? AND date <= ?::date AND archived_at IS NULL ORDER BY date DESC LIMIT 1", currency, date);
        return row == null ? null : row.get(0, BigDecimal.class);
    }

    static BigDecimal ours(BigDecimal amount, BigDecimal rate, int decimals) { return amount.multiply(rate).setScale(decimals, RoundingMode.HALF_UP); }

    private int own() { return Company.decimals(companies.get().currencyCode()); }

    /** Tidies the code. Our own currency, or nothing, means that the record is an ordinary one. */
    boolean foreign(Draft draft) {
        var typed = draft.text("currency");
        var code = typed == null ? "" : typed.strip().toUpperCase(Locale.ROOT);
        if (code.isEmpty() || code.equals(companies.get().currencyCode())) {
            draft.set("currency", null);
            return false;
        }
        draft.set("currency", code);
        try {
            Currency.getInstance(code);
        } catch (IllegalArgumentException e) {
            draft.problem("currency", "Use a three-letter code, such as USD.");
            return false;
        }
        return true;
    }

    // ---- invoices and bills

    /** Before the lines are added up: the prices in our own money follow from the ones in the other currency. */
    boolean start(Draft draft) {
        if (!foreign(draft)) {
            for (var name : List.of("rate", "foreignNet", "foreignTax", "foreignTotal", "foreignBalance")) draft.set(name, null);
            for (var line : draft.lines("lines")) for (var name : List.of("foreignPrice", "foreignAmount", "foreignTax")) line.put(name, null);
            return false;
        }
        if (draft.get("rate") == null) draft.set("rate", rate(draft.text("currency"), draft.date("date")));
        var rate = draft.number("rate");
        if (rate == null || rate.signum() <= 0) {
            draft.problem("rate", "Enter what 1 " + draft.text("currency") + " is in " + companies.get().currencyCode() + ".");
            return false;
        }
        for (var line : draft.lines("lines")) if (line.get("foreignPrice") != null) line.put("price", price((BigDecimal) line.get("foreignPrice"), rate));
        return true;
    }

    private static BigDecimal price(BigDecimal foreign, BigDecimal rate) {
        var price = foreign.multiply(rate).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
        return price.scale() < 0 ? price.setScale(0) : price;
    }

    /** After the lines are filled in: adds up in the other currency, and turns each line into our own money. */
    void finish(Draft draft) {
        int decimals = Company.decimals(draft.text("currency")), own = own();
        var rate = draft.number("rate");
        boolean included = draft.yes("taxIncluded");
        BigDecimal net = BigDecimal.ZERO, tax = net, ourNet = net, ourTax = net;
        for (var line : draft.lines("lines")) {
            var price = (BigDecimal) line.get("price");
            var quantity = (BigDecimal) line.get("quantity");
            if (price == null || quantity == null || quantity.signum() <= 0) return;
            if (line.get("foreignPrice") == null) line.put("foreignPrice", price.divide(rate, decimals, RoundingMode.HALF_UP));
            var foreign = (BigDecimal) line.get("foreignPrice");
            line.put("price", price(foreign, rate));
            var sums = Sums.line(quantity, foreign, (BigDecimal) line.get("discount"), (BigDecimal) line.get("taxPercent"), included, decimals);
            line.put("foreignAmount", sums.shown());
            line.put("foreignTax", sums.tax());
            line.put("amount", ours(sums.shown(), rate, own));
            line.put("tax", ours(sums.tax(), rate, own));
            net = net.add(sums.net());
            tax = tax.add(sums.tax());
            ourTax = ourTax.add((BigDecimal) line.get("tax"));
            ourNet = ourNet.add((BigDecimal) line.get("amount")).subtract(included ? (BigDecimal) line.get("tax") : BigDecimal.ZERO);
        }
        draft.set("foreignNet", net);
        draft.set("foreignTax", tax);
        draft.set("foreignTotal", net.add(tax));
        draft.set("net", ourNet);
        draft.set("tax", ourTax);
        draft.set("rounding", BigDecimal.ZERO);
        draft.set("total", ourNet.add(ourTax));
    }

    // ---- payments

    /** A payment is in the currency of its bank account, unless something else is chosen for one in our own money. */
    boolean startPayment(Draft draft) {
        var bank = draft.get("accountId") == null ? null : db.fetchSingle("SELECT currency FROM accounting.account WHERE id = ?::uuid", draft.get("accountId")).get(0, String.class);
        if (draft.get("currency") == null && bank != null) draft.set("currency", bank);
        boolean foreign = foreign(draft);
        if (bank != null && !bank.equals(draft.text("currency"))) draft.problem("accountId", "This account is kept in " + bank + ".");
        if (!foreign) for (var name : List.of("rate", "foreignAmount", "foreignWithheld", "foreignUnused")) draft.set(name, null);
        return foreign;
    }

    /** Whichever was typed last leads: the rate, or what the bank made of it in our own money. */
    void finishPayment(Draft draft) {
        var foreign = draft.number("foreignAmount");
        if (foreign == null) return;
        boolean amountTyped = changed(draft, "amount"), rateTyped = changed(draft, "rate");
        if (amountTyped && !rateTyped && foreign.signum() > 0 && draft.number("amount").signum() > 0) draft.set("rate", draft.number("amount").divide(foreign, 10, RoundingMode.HALF_UP).stripTrailingZeros());
        else if (draft.get("rate") == null) draft.set("rate", rate(draft.text("currency"), draft.date("date")));
        var rate = draft.number("rate");
        if (rate == null || rate.signum() <= 0) {
            draft.problem("rate", "Enter what 1 " + draft.text("currency") + " is in " + companies.get().currencyCode() + ", or the amount in " + companies.get().currencyCode() + ".");
            return;
        }
        if (rate.scale() < 0) draft.set("rate", rate = rate.setScale(0));
        if (!amountTyped || rateTyped) draft.set("amount", ours(foreign, rate, own()));
        draft.set("withheld", ours(value(draft.number("foreignWithheld")), rate, own()));
    }

    private static boolean changed(Draft draft, String field) {
        var now = draft.number(field);
        if (now == null) return false;
        if (draft.isNew()) return true;
        var before = draft.before().number(field);
        return before == null || before.compareTo(now) != 0;
    }

    /** For a transfer or a cash entry: the currency of the accounts, or null when all are in our own money. */
    String of(UUID... accounts) {
        var found = db.fetch("SELECT DISTINCT currency FROM accounting.account WHERE id = ANY(?::uuid[]) AND currency IS NOT NULL", (Object) accounts).getValues(0, String.class);
        if (found.size() > 1) throw Problem.invalid("These accounts are kept in two other currencies. Move the money through an account in " + companies.get().currencyCode() + ".");
        return found.isEmpty() ? null : found.getFirst();
    }

    /** The amount on a line of an account: beside our own money also in the currency of the account. */
    Ledger.Line line(UUID account, BigDecimal ours, BigDecimal foreign) {
        var line = Ledger.Line.of(account, ours);
        var currency = of(account);
        return currency == null ? line : line.in(currency, foreign);
    }

    // ---- what it is all worth on a day

    /** @param value at the rate of that day, or null without one; @param booked what the books say */
    record Standing(String currency, String what, BigDecimal foreign, BigDecimal booked, BigDecimal rate, LocalDate rateOf, BigDecimal value, BigDecimal difference, UUID account) {}

    /** What customers and suppliers owed on that day, and what was in each bank account. */
    List<Standing> standing(LocalDate on) {
        var all = new ArrayList<Standing>();
        db.fetch("""
                SELECT i.side, i.currency, sum(CASE WHEN i.owed = (i.side = 'CUSTOMER') THEN 1 ELSE -1 END * (i.foreign_amount - coalesce(s.foreign_amount, 0))),
                       sum(CASE WHEN i.owed = (i.side = 'CUSTOMER') THEN 1 ELSE -1 END * (i.amount - coalesce(s.amount, 0)))
                  FROM accounting.open_item i LEFT JOIN LATERAL (
                       SELECT sum(foreign_amount) AS foreign_amount, sum(CASE WHEN owed_id = i.id THEN amount ELSE paid_amount END) AS amount FROM accounting.settlement
                        WHERE i.id IN (owed_id, paid_id) AND undone_at IS NULL AND date <= ?::date) s ON true
                 WHERE i.currency IS NOT NULL AND i.date <= ?::date GROUP BY 1, 2 HAVING sum(CASE WHEN i.owed = (i.side = 'CUSTOMER') THEN 1 ELSE -1 END * (i.foreign_amount - coalesce(s.foreign_amount, 0))) <> 0 ORDER BY 2, 1""", on, on)
                .forEach(r -> all.add(standing(r.get(1, String.class), r.get(0, String.class).equals("CUSTOMER") ? "Owed by customers" : "Owed to suppliers", r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), null, on)));
        db.fetch("""
                SELECT a.id, a.name, a.currency, coalesce(sum(l.foreign_amount), 0), coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0)
                  FROM accounting.account a JOIN accounting.entry_line l ON l.account_id = a.id JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' AND e.date <= ?::date
                 WHERE a.currency IS NOT NULL GROUP BY a.id ORDER BY a.currency, a.name""", on)
                .forEach(r -> all.add(standing(r.get(2, String.class), r.get(1, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(0, UUID.class), on)));
        return all;
    }

    private Standing standing(String currency, String what, BigDecimal foreign, BigDecimal booked, UUID account, LocalDate on) {
        var row = db.fetchOne("SELECT rate, date FROM accounting.exchange_rate WHERE currency = ? AND date <= ?::date AND archived_at IS NULL ORDER BY date DESC LIMIT 1", currency, on);
        var value = row == null ? null : ours(foreign, row.get(0, BigDecimal.class), own());
        return new Standing(currency, what, foreign, booked, row == null ? null : row.get(0, BigDecimal.class), row == null ? null : row.get(1, LocalDate.class), value, value == null ? null : value.subtract(booked), account);
    }

    /**
     * Books what the other currencies are worth on a day. Money in the bank keeps its new value. What is still owed goes back the
     * next day, because the real gain or loss is booked when it is paid. Doing it again for the same day only books what changed.
     */
    void revalue(LocalDate on) {
        var all = standing(on);
        var missing = all.stream().filter(s -> s.rate() == null).map(Standing::currency).distinct().toList();
        if (!missing.isEmpty()) throw Problem.invalid("Enter an exchange rate for " + String.join(" and ", missing) + " first.");
        var result = ledger.accountOrAdd("EXCHANGE_DIFFERENCE", "7900", "Exchange gains and losses", "OTHER_INCOME");
        var lines = new ArrayList<Ledger.Line>();
        var total = BigDecimal.ZERO;
        for (var s : all) if (s.account() != null && s.difference().signum() != 0) {
            lines.add(Ledger.Line.of(s.account(), s.difference()).in(s.currency(), BigDecimal.ZERO).about("Worth at " + s.rate().toPlainString(), null));
            total = total.add(s.difference());
        }
        if (!lines.isEmpty()) {
            lines.add(Ledger.Line.of(result, total.negate()));
            // Two equal and opposite differences leave nothing for the result, and the entry is still right.
            ledger.post(new Ledger.Posting(on, "GENERAL", "Bank accounts in other currencies at the rate of " + companies.get().date(on), null, lines, List.of()));
        }
        var open = ledger.accountOrAdd("OPEN_EXCHANGE", "1190", "Open amounts in other currencies, difference", "CURRENT_ASSET");
        var wanted = all.stream().filter(s -> s.account() == null).map(Standing::difference).reduce(BigDecimal.ZERO, BigDecimal::add);
        var there = db.fetchSingle("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id WHERE e.state = 'POSTED' AND l.account_id = ?::uuid AND e.date <= ?::date", open, on).get(0, BigDecimal.class);
        var more = wanted.subtract(there);
        if (more.signum() == 0) return;
        var text = "Open amounts in other currencies at the rate of " + companies.get().date(on);
        ledger.post(new Ledger.Posting(on, "GENERAL", text, null, List.of(Ledger.Line.of(open, more), Ledger.Line.of(result, more.negate())), List.of()));
        ledger.post(new Ledger.Posting(on.plusDays(1), "GENERAL", text + ", taken back", null, List.of(Ledger.Line.of(open, more.negate()), Ledger.Line.of(result, more)), List.of()));
    }

    @RestController
    static class Web {
        record Ask(LocalDate date) {}

        private final Exchange exchange;

        Web(Exchange exchange) { this.exchange = exchange; }

        @GetMapping("/api/accounting/currencies")
        @Transactional(readOnly = true)
        public List<Standing> currencies(@RequestParam LocalDate on) {
            Actor.current().require(AccountingTypes.CLOSE);
            return exchange.standing(on);
        }

        @PostMapping("/api/accounting/currencies")
        @Transactional
        public void revalue(@RequestBody Ask ask) {
            Actor.current().require(AccountingTypes.CLOSE);
            if (ask.date() == null) throw Problem.invalidField("date", "Choose a day.");
            exchange.revalue(ask.date());
        }
    }

    @Configuration
    static class Types {

        static final String RATE = "accounting.exchange_rate";

        @Bean
        RecordType exchangeRate(DSLContext db, Company.Current companies) {
            return new RecordType(RATE, "Exchange rate", "Exchange rates", "accounting.exchange_rate", "name",
                    Field.text("name", "Rate for").asReadOnly().searchable(), Field.text("currency", "Currency").asRequired(), Field.of("date", "From", Kind.DATE).startingWith("TODAY").asRequired(),
                    Field.of("rate", "What one of it is in your own currency", Kind.DECIMAL).asRequired(), Field.text("source", "Where it is from")).sortedBy("-date")
                    .beforeSave(d -> {
                        var company = companies.get();
                        var code = d.text("currency") == null ? "" : d.text("currency").strip().toUpperCase(Locale.ROOT);
                        d.set("currency", code);
                        try {
                            Currency.getInstance(code);
                        } catch (IllegalArgumentException e) {
                            d.problem("currency", "Use a three-letter code, such as USD.");
                            return;
                        }
                        if (code.equals(company.currencyCode())) d.problem("currency", "This is your own currency.");
                        if (d.number("rate") != null && d.number("rate").signum() <= 0) d.problem("rate", "Enter a number above zero.");
                        if (d.get("date") == null) return;
                        d.set("name", code + ", " + company.date(d.date("date")));
                        if (db.fetchOne("SELECT 1 FROM accounting.exchange_rate WHERE currency = ? AND date = ?::date AND id IS DISTINCT FROM ?::uuid LIMIT 1", code, d.get("date"), d.isNew() ? null : d.before().id()) != null)
                            d.problem("date", "There is already a rate for this day.");
                    });
        }

        /** What is open in other currencies, and what it would be worth now. */
        @Bean
        Report foreignOpenReport(DSLContext db, Exchange exchange) {
            return new Report("accounting.foreign_open", "Open in other currencies", "What customers and suppliers still owe in another currency, and what it would be worth at the newest rate.", AccountingTypes.REPORTS, List.of(), a -> {
                var sheet = Report.sheet(Report.text("Contact"), Report.text("Number"), Report.date("Due"), Report.text("Currency"), Report.number("Still open"), Report.money("In the books"), Report.money("At the newest rate"), Report.money("Difference"));
                var today = exchange.companies.get().today();
                var totals = new LinkedHashMap<Boolean, BigDecimal[]>();
                for (var r : db.fetch("""
                        SELECT i.side = 'CUSTOMER', c.name, i.number, i.due_on, i.currency, (CASE WHEN i.owed THEN 1 ELSE -1 END) * i.foreign_balance, (CASE WHEN i.owed THEN 1 ELSE -1 END) * i.balance, i.source_type, i.source_id
                          FROM accounting.open_item i JOIN contacts.contact c ON c.id = i.contact_id WHERE i.currency IS NOT NULL AND i.foreign_balance > 0 ORDER BY 1 DESC, c.name, i.due_on, i.id""")) {
                    boolean customer = r.get(0, Boolean.class);
                    if (!totals.containsKey(customer)) {
                        end(sheet, totals);
                        sheet.heading(customer ? "Customers" : "Suppliers");
                        totals.put(customer, new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                    }
                    var rate = exchange.rate(r.get(4, String.class), today);
                    var booked = r.get(6, BigDecimal.class);
                    var now = rate == null ? null : ours(r.get(5, BigDecimal.class), rate, exchange.own());
                    sheet.row(1, r.get(7) == null ? null : "/r/" + r.get(7) + "/" + r.get(8), r.get(1), r.get(2), r.get(3, LocalDate.class), r.get(4), r.get(5, BigDecimal.class), booked, now, now == null ? null : customer ? now.subtract(booked) : booked.subtract(now));
                    var sum = totals.get(customer);
                    sum[0] = sum[0].add(booked);
                    sum[1] = now == null || sum[1] == null ? null : sum[1].add(now);
                }
                end(sheet, totals);
                return sheet.note("A difference above zero is good for you. It becomes a real gain or loss when it is paid.").done();
            });
        }

        private static void end(Report.Sheet sheet, Map<Boolean, BigDecimal[]> totals) {
            if (totals.isEmpty()) return;
            var last = List.copyOf(totals.entrySet()).getLast();
            var sum = last.getValue();
            sheet.total("Total", null, null, null, null, sum[0], sum[1], sum[1] == null ? null : last.getKey() ? sum[1].subtract(sum[0]) : sum[0].subtract(sum[1]));
        }
    }
}
