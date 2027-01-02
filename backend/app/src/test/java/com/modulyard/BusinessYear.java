package com.modulyard;

import com.modulyard.platform.Today;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;

/**
 * A made-up business year. Each of its days comes, with its work of the morning. Each month ends with a look at the books and is closed.
 * The test writes down by itself what every account should hold. The app must come to the same amounts.
 */
class BusinessYear implements AutoCloseable {

    final IntegrationTest.Browser owner;
    final Books books;
    /** The same numbers each time, so a mistake can be looked at again. */
    final Random random = new Random(2025);
    /** What each account should hold, by its code, or by what the app uses it for, such as STOCK, or by its name. What we have or spend is above zero, what we owe or earn is below. */
    final Map<String, BigDecimal> expected = new TreeMap<>();
    final LocalDate first;
    LocalDate today;
    /** Every how many days there is work. The first and the last day of a month, the fifth and what is due are always there. */
    private int step = 1;

    BusinessYear(IntegrationTest.Browser owner) { this(owner, LocalDate.of(2025, 1, 1)); }

    BusinessYear(IntegrationTest.Browser owner, LocalDate first) {
        this.owner = owner;
        this.first = today = first;
        // What is set up before the year begins is set up on its first day.
        Today.pretend(first);
        books = new Books(owner);
    }

    /** A quieter business, where not every day has something to do. The morning work catches up by itself. */
    BusinessYear everyDays(int days) {
        step = days;
        return this;
    }

    private boolean works() { return today.getDayOfMonth() % step == 1 % step || today.getDayOfMonth() == 5 || today.getDayOfMonth() == today.lengthOfMonth(); }

    private Runnable newYear = () -> {};
    /** What the first morning of the new year does by itself. */
    BusinessYear inTheNewYear(Runnable work) {
        newYear = work;
        return this;
    }

    /** Lives through all its days. */
    void live(Consumer<LocalDate> work) { live(work, _ -> {}); }

    /** @param monthEnd what is done on the last evening of a month, before the books are looked at */
    void live(Consumer<LocalDate> work, Consumer<LocalDate> monthEnd) {
        for (; today.isBefore(first.plusYears(1)); today = today.plusDays(1)) if (works()) on(today, () -> {
            Mornings.of(owner);
            work.accept(today);
            if (today.getDayOfMonth() == today.lengthOfMonth()) {
                monthEnd.accept(today);
                agree();
            }
            // The month before is closed on the fifth, as in an office. Nothing may still go into it after that.
            if (today.getDayOfMonth() == 5 && today.isAfter(first.plusMonths(1))) close(today.minusMonths(1));
        });
        // The new year starts at nothing for income and costs, and everything else goes on.
        on(today, () -> {
            Mornings.of(owner);
            newYear.run();
            agree();
            close(today.minusMonths(1));
        });
    }

    /** Back to the real day, also when something went wrong. */
    @Override public void close() { Today.pretend(null); }

    void on(LocalDate day, Runnable work) {
        today = day;
        Today.pretend(day);
        try {
            work.run();
        } catch (RuntimeException e) {
            throw new AssertionError("On " + day, e);
        } catch (AssertionError e) {
            throw new AssertionError("On " + day + ": " + e.getMessage(), e);
        }
    }

    private void close(LocalDate month) {
        var answer = owner.post("/api/accounting/months/close", Map.of("month", month.toString().substring(0, 7)));
        if (answer.status() != 409 || !answer.body().toString().contains("lready")) answer.ok();
    }

    /** Writes down one movement: this account has more by the amount, that one less. */
    void move(String debit, String credit, Object amount) {
        var much = new BigDecimal(amount.toString());
        expected.merge(debit, much, BigDecimal::add);
        expected.merge(credit, much.negate(), BigDecimal::add);
    }

    /** The books agree with themselves, with the goods and open bills, and with what was written down here. */
    void agree() {
        books.check();
        var should = new TreeMap<String, BigDecimal>();
        expected.forEach((account, amount) -> should.merge(IntegrationTest.everything().sql("SELECT code || ' ' || name || coalesce(' (' || role || ')', '') FROM accounting.account WHERE company_id = :company AND (code = :account OR role = :account OR name = :account)")
                .param("company", owner.companyId()).param("account", account).query(String.class).optional().orElse(account), amount, BigDecimal::add));
        var real = held();
        for (var account : should.keySet()) real.putIfAbsent(account, BigDecimal.ZERO);
        var wrong = new TreeMap<String, String>();
        real.forEach((account, amount) -> {
            var right = should.getOrDefault(account, BigDecimal.ZERO);
            if (amount.compareTo(right) != 0) wrong.put(account, "holds " + amount.toPlainString() + ", should be " + right.toPlainString());
        });
        if (!wrong.isEmpty()) throw new AssertionError("The books are not what was written down: " + wrong);
    }

    /** What the accounts hold today, from the first day on. */
    Map<String, BigDecimal> held() {
        var all = new TreeMap<String, BigDecimal>();
        IntegrationTest.everything().sql("""
                SELECT a.code || ' ' || a.name || coalesce(' (' || a.role || ')', ''), sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) much FROM accounting.entry e JOIN accounting.entry_line l ON l.parent_id = e.id JOIN accounting.account a ON a.id = l.account_id
                 WHERE e.company_id = ? AND e.state = 'POSTED' AND e.date <= ? GROUP BY 1""").params(owner.companyId(), today).query(r -> { all.put(r.getString(1), r.getBigDecimal(2)); });
        return all;
    }

    int some(int from, int to) { return from + random.nextInt(to - from + 1); }
    boolean chance(int percent) { return random.nextInt(100) < percent; }
    boolean weekday() { return today.getDayOfWeek().getValue() < 6; }
    boolean day(int ofMonth) { return today.getDayOfMonth() == ofMonth; }

    static BigDecimal money(Object amount) { return new BigDecimal(amount.toString()).setScale(2, java.math.RoundingMode.HALF_UP); }
    /** Money to start with, in the bank account. */
    void capital(int amount) {
        on(today, () -> books.post("accounting.entry", Map.of("date", today.toString(), "description", "Capital", "lines", java.util.List.of(Map.of("accountId", books.account("1020"), "debit", amount), Map.of("accountId", books.account("3000"), "credit", amount)))));
        move("1020", "3000", amount);
    }

    /** Posts a draft invoice, and looks whether it asks for this much in all. */
    void invoice(String id, Object total) {
        books.act("accounting.invoice", id, "post").ok();
        var real = money(books.get("accounting.invoice", id).get("total"));
        if (real.compareTo(money(total)) != 0) throw new AssertionError("The invoice asks for " + real + ", and should ask for " + total);
    }

    /** What is still open on an invoice. */
    BigDecimal open(String invoice) { return money(books.get("accounting.invoice", invoice).get("balance")); }

    /** The customer pays into the bank. */
    void paid(String invoice, Object amount) {
        books.post("accounting.receipt", Map.of("contactId", books.get("accounting.invoice", invoice).get("contactId").asString(), "accountId", books.account("1020"), "amount", amount, "lines", java.util.List.of(Map.of("documentId", invoice, "amount", amount))));
        move("1020", "1100", amount);
    }

    /** The bill that grows with a stay, a job or a member. */
    String bill(String type, String id) { return "/api/accounting/running/" + type + "/" + id; }
    BigDecimal charged(String type, String id) { return money(owner.get(bill(type, id)).ok().body().get("charged")); }
    /** Paid on such a bill, by bank. */
    void pays(String type, String id, Object amount) {
        owner.post(bill(type, id) + "/payments", Map.of("amount", amount, "accountId", books.account("1020"), "method", "BANK")).ok();
        move("1020", "1100", amount);
    }
    /** Everything on such a bill goes on an invoice that asks for this much. */
    String invoiced(String type, String id, Object total) {
        var invoice = owner.post(bill(type, id) + "/invoice", Map.of()).ok().body().get("id").asString();
        invoice(invoice, total);
        move("1100", "4000", total);
        return invoice;
    }

    /** What lies in the store, and what it cost. Whatever goes takes the average with it. */
    static final class Goods {
        int lie;
        BigDecimal worth = BigDecimal.ZERO;
        BigDecimal take(int quantity) {
            var cost = quantity == lie ? worth : share(worth, quantity, lie);
            lie -= quantity;
            worth = worth.subtract(cost);
            return cost;
        }
        void put(int quantity, BigDecimal cost) { lie += quantity; worth = worth.add(cost); }
    }

    /** This many of all of them. */
    static BigDecimal share(BigDecimal amount, int part, int all) { return amount.multiply(BigDecimal.valueOf(part)).divide(BigDecimal.valueOf(all), 2, java.math.RoundingMode.HALF_UP); }

    static BigDecimal money(JsonNode amount) { return money(amount.asString()); }
}
