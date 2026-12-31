package com.modulyard.accounting.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Brings in the lines of a bank account by itself, each morning or when somebody asks. A person still matches every line. */
@Component
class BankFeeds implements Connections.Listener, Daily {

    private static final String READ = "accounting bank ";
    /** Banks add lines to days that are over, so the last days are always read again. */
    private static final int AGAIN = 10, MOST_YEARS = 2;

    /** @param ready a bank is connected; @param asking the bank has not answered yet */
    record View(boolean ready, String name, LocalDate since, OffsetDateTime heardAt, int added, String error, boolean asking) {}
    record Outside(String id, String name, String number, String currency, boolean fits) {}
    record Choice(String id, String name, LocalDate since) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Connections> connections;
    private final Company.Current companies;
    private final Exchange exchange;

    BankFeeds(DSLContext db, TransactionTemplate transaction, ObjectProvider<Connections> connections, Company.Current companies, Exchange exchange) {
        this.db = db;
        this.transaction = transaction;
        this.connections = connections;
        this.companies = companies;
        this.exchange = exchange;
    }

    @Override public Connector.Kind kind() { return Connector.Kind.BANK; }

    private String currency(UUID account) {
        var own = exchange.of(account);
        return own == null ? companies.get().currencyCode() : own;
    }

    View view(UUID account) {
        boolean ready = connections.getObject().ready(Connector.Kind.BANK);
        var r = db.fetchOne("SELECT name, since, heard_at, added, error, asked_at IS NOT NULL FROM accounting.bank_feed WHERE account_id = ?::uuid", account);
        return r == null ? new View(ready, null, null, null, 0, null, false) : new View(ready, r.get(0, String.class), r.get(1, LocalDate.class), r.get(2, OffsetDateTime.class), r.get(3, Integer.class), r.get(4, String.class), r.get(5, Boolean.class));
    }

    /** Asks the bank which accounts it shares. Not inside a transaction. */
    List<Outside> accounts(UUID account) {
        var own = transaction.execute(t -> currency(account));
        var all = new ArrayList<Outside>();
        for (var one : (List<?>) connections.getObject().ask(Connector.Kind.BANK, "accounts", Map.of()).getOrDefault("accounts", List.of())) {
            var a = (Map<?, ?>) one;
            var currency = String.valueOf(a.get("currency"));
            all.add(new Outside(String.valueOf(a.get("id")), String.valueOf(a.get("name")), String.valueOf(a.get("number")), currency, currency.isBlank() || currency.equals(own)));
        }
        return all;
    }

    void choose(UUID account, Choice c) {
        if (c.id() == null || c.id().isBlank() || c.id().length() > 500 || c.name() == null || c.name().isBlank() || c.name().length() > 300) throw Problem.invalid("Choose an account of the bank.");
        var today = companies.get().today();
        if (c.since() == null) throw Problem.invalidField("since", "Enter the first day to bring in.");
        if (c.since().isAfter(today) || c.since().isBefore(today.minusYears(MOST_YEARS))) throw Problem.invalidField("since", "Choose a day in the last " + MOST_YEARS + " years.");
        if (db.fetchOne("SELECT 1 FROM accounting.bank_feed WHERE outside_id = ? AND account_id <> ?::uuid LIMIT 1", c.id(), account) != null) throw Problem.conflict("This account of the bank already fills another account here.");
        db.execute("""
                INSERT INTO accounting.bank_feed (company_id, account_id, outside_id, name, since) VALUES (?::uuid, ?::uuid, ?, ?, ?::date)
                ON CONFLICT (company_id, account_id) DO UPDATE SET outside_id = excluded.outside_id, name = excluded.name, since = excluded.since, asked_at = NULL, heard_at = NULL, read_to = NULL, added = 0, error = NULL""",
                Actor.current().requireCompany(), account, c.id(), c.name().strip(), c.since());
        read(account);
    }

    void stop(UUID account) { db.execute("DELETE FROM accounting.bank_feed WHERE account_id = ?::uuid", account); }

    void read(UUID account) {
        var feed = db.fetchOne("SELECT outside_id, greatest(since, coalesce(read_to - ?::integer, since)) FROM accounting.bank_feed WHERE account_id = ?::uuid FOR UPDATE", AGAIN, account);
        if (feed == null) throw Problem.notFound();
        if (!connections.getObject().ready(Connector.Kind.BANK)) throw Problem.conflict("Connect your bank under Settings, Connections first.");
        db.execute("UPDATE accounting.bank_feed SET asked_at = now() WHERE account_id = ?::uuid", account);
        connections.getObject().queue(Connector.Kind.BANK, "lines", Map.of("account", feed.get(0, String.class), "from", feed.get(1, LocalDate.class).toString(), "currency", currency(account)), READ + account + " " + UUID.randomUUID());
    }

    @Override
    public void run(LocalDate today) {
        if (!connections.getObject().ready(Connector.Kind.BANK)) return;
        db.fetch("SELECT account_id FROM accounting.bank_feed WHERE asked_at IS NULL OR asked_at < now() - interval '20 hours' ORDER BY account_id").forEach(r -> read(r.get(0, UUID.class)));
    }

    @Override
    public void finished(Connections.Result result) {
        if (!result.reference().startsWith(READ)) return;
        var account = UUID.fromString(result.reference().substring(READ.length(), READ.length() + 36));
        var feed = db.fetchOne("SELECT since FROM accounting.bank_feed WHERE account_id = ?::uuid FOR UPDATE", account);
        // Somebody stopped it while the bank was thinking.
        if (feed == null) return;
        int added = 0;
        var error = result.error();
        if (error == null) {
            var own = currency(account);
            var since = feed.get(0, LocalDate.class);
            var lines = new ArrayList<BankFiles.Line>();
            for (var one : (List<?>) result.answer().getOrDefault("lines", List.of())) {
                var l = (Map<?, ?>) one;
                var date = LocalDate.parse(String.valueOf(l.get("date")));
                var amount = new BigDecimal(String.valueOf(l.get("amount")));
                if (date.isBefore(since) || amount.signum() == 0) continue;
                var currency = l.get("currency") == null ? "" : String.valueOf(l.get("currency"));
                if (!currency.isBlank() && !currency.equals(own)) {
                    error = "The bank sent payments in " + currency + ", but this account is kept in " + own + ".";
                    break;
                }
                var text = l.get("description") == null ? "" : String.valueOf(l.get("description")).strip();
                var reference = l.get("reference") == null || String.valueOf(l.get("reference")).isBlank() ? null : String.valueOf(l.get("reference")).strip();
                lines.add(new BankFiles.Line(date, text.isEmpty() ? "No description" : text.substring(0, Math.min(1000, text.length())), reference, amount));
            }
            if (error == null) added = BankController.keep(db, account, lines);
        }
        if (error != null) db.execute("UPDATE accounting.bank_feed SET asked_at = NULL, error = ? WHERE account_id = ?::uuid", error, account);
        else db.execute("UPDATE accounting.bank_feed SET asked_at = NULL, heard_at = now(), read_to = ?::date, added = ?, error = NULL WHERE account_id = ?::uuid", companies.get().today(), added, account);
    }

    @RestController
    @RequestMapping("/api/accounting/bank/{account}/feed")
    static class Web {

        private final BankFeeds feeds;
        private final TransactionTemplate transaction;

        Web(BankFeeds feeds, TransactionTemplate transaction) {
            this.feeds = feeds;
            this.transaction = transaction;
        }

        private void changing(UUID account, Runnable step) {
            transaction.executeWithoutResult(t -> {
                BankController.bank(feeds.db, account);
                step.run();
            });
        }

        @GetMapping
        View view(@PathVariable UUID account) {
            return transaction.execute(t -> {
                BankController.bank(feeds.db, account);
                return feeds.view(account);
            });
        }

        @GetMapping("/accounts")
        List<Outside> accounts(@PathVariable UUID account) {
            changing(account, () -> {});
            return feeds.accounts(account);
        }

        @PutMapping
        void choose(@PathVariable UUID account, @RequestBody Choice choice) { changing(account, () -> feeds.choose(account, choice)); }

        @DeleteMapping
        void stop(@PathVariable UUID account) { changing(account, () -> feeds.stop(account)); }

        @PostMapping("/now")
        void now(@PathVariable UUID account) { changing(account, () -> feeds.read(account)); }
    }
}
