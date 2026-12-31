package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.charity.internal.Settings.blank;
import static com.modulyard.charity.internal.Settings.with;

import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Help for people, grants from others, and what the tax office adds. */
@Component
class Helping {

    record Give(String kind, String what, BigDecimal amount, UUID fund, UUID accountId, LocalDate date, UUID requestId) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Ledger ledger;
    private final ObjectProvider<Settlements> settlements;
    private final Funds funds;
    private final Gifts gifts;
    private final Settings settings;
    private final Letters letters;

    Helping(DSLContext db, Company.Current companies, Numbers numbers, Ledger ledger, ObjectProvider<Settlements> settlements, Funds funds, Gifts gifts, Settings settings, Letters letters) {
        this.db = db;
        this.companies = companies;
        this.numbers = numbers;
        this.ledger = ledger;
        this.settlements = settlements;
        this.funds = funds;
        this.gifts = gifts;
        this.settings = settings;
        this.letters = letters;
    }

    // ---- requests for help

    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("HLP", companies.get().today()));
            d.setIfEmpty("madeBy", Actor.current().userId());
        }
    }
    BigDecimal given(UUID help) { return db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM charity.given WHERE help_id = ?::uuid AND state = 'GIVEN'", help).get(0, BigDecimal.class); }
    void decide(Rec asked, boolean yes, BigDecimal amount, UUID fund, String reason, boolean tell) {
        var h = gifts.lock(HELP, asked.id());
        if (!h.is("state", "ASKED")) throw Problem.conflict("This was decided already.");
        var me = Actor.current().userId();
        if (settings.get().twoPeople() && me != null && me.equals(h.link("madeBy"))) throw Problem.conflict("You wrote this down yourself, so somebody else has to decide.");
        if (yes && amount != null) Gifts.positive(amount, companies.get());
        if (fund != null && db.fetchOne("SELECT 1 FROM charity.fund WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", fund) == null) throw Problem.invalidField("fund", "Choose a fund.");
        gifts.set(HELP, h.id(), with("state", yes ? "AGREED" : "REFUSED", "amount", yes ? amount : null, "fundId", fund == null ? h.get("fundId") : fund, "reason", blank(reason), "decidedBy", me, "decidedOn", companies.get().today()), yes ? "agreed" : "refused");
        if (tell) letters.helpAnswer(gifts.get(HELP, h.id()));
    }
    UUID give(Rec asked, Give g) {
        var h = gifts.lock(HELP, asked.id());
        if (g.requestId() != null) {
            var before = db.fetchOne("SELECT id FROM charity.given WHERE request_id = ?::uuid AND help_id = ?::uuid", g.requestId(), h.id());
            if (before != null) return before.get(0, UUID.class);
        }
        if (!h.is("state", "AGREED")) throw Problem.conflict("Somebody has to agree to this request first.");
        if (g.kind() == null || !List.of("MONEY", "GOODS", "TIME").contains(g.kind())) throw Problem.invalidField("kind", "Choose what you give.");
        boolean money = g.kind().equals("MONEY");
        if (blank(g.what()) == null) throw Problem.invalidField("what", "Write down what you give.");
        if (money || g.amount() != null && g.amount().signum() != 0) Gifts.positive(g.amount(), companies.get());
        var amount = g.amount() == null ? BigDecimal.ZERO : g.amount();
        var today = companies.get().today();
        var date = g.date() == null ? today : g.date();
        if (date.isAfter(today)) throw Problem.invalidField("date", "This day is still to come.");
        if (h.number("amount") != null && given(h.id()).add(amount).compareTo(h.number("amount")) > 0) throw Problem.invalidField("amount", "Only " + companies.get().money(h.number("amount").subtract(given(h.id())).max(BigDecimal.ZERO)) + " of what was agreed is left.");
        var fund = g.fund() != null ? g.fund() : h.link("fundId") != null ? h.link("fundId") : funds.usual();
        var number = numbers.next("HGV", date);
        var id = gifts.make(GIVEN, with("number", number, "name", h.text("name"), "helpId", h.id(), "date", date, "kind", g.kind(), "what", g.what().strip(), "amount", amount, "fundId", fund, "state", "GIVEN"));
        db.execute("UPDATE charity.given SET request_id = ?::uuid WHERE id = ?::uuid", g.requestId(), id);
        if (money) {
            if (g.accountId() == null || db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND currency IS NULL AND archived_at IS NULL LIMIT 1", g.accountId()) == null) throw Problem.invalidField("accountId", "Choose where the money comes from.");
            funds.spend(fund, amount);
            // The number is enough in the books. Who needed help is nobody's business there.
            var text = "Help " + h.text("number") + ", " + number;
            var entry = ledger.post(new Ledger.Posting(date, "CASH", text, new Ledger.Source(GIVEN, id, number), List.of(Ledger.Line.of(ledger.accountOrAdd("HELP_GIVEN", "6950", "Help for people", "EXPENSE"), amount).about(text, funds.centre(fund)), Ledger.Line.of(g.accountId(), amount.negate()).about(text, null)), List.of()));
            gifts.set(GIVEN, id, Map.of("entryId", entry), "written in the books");
        }
        return id;
    }
    void undo(Rec given) {
        var g = gifts.lock(GIVEN, given.id());
        if (!g.is("state", "GIVEN")) throw Problem.conflict("This was taken back already.");
        if (g.link("entryId") != null) ledger.reverse(g.link("entryId"), companies.get().today(), settlements.getObject());
        gifts.set(GIVEN, g.id(), Map.of("state", "UNDONE"), "taken back");
    }

    // ---- what the tax office adds

    private static final String FREE = """
            \sFROM charity.gift g WHERE g.state = 'RECEIVED' AND g.kind = 'MONEY' AND g.tax AND g.claim_id IS NULL AND g.archived_at IS NULL AND g.date BETWEEN ?::date AND ?::date
              AND EXISTS (SELECT 1 FROM charity.giver p WHERE p.contact_id = g.contact_id AND p.archived_at IS NULL AND p.tax_from <= g.date AND (p.tax_until IS NULL OR p.tax_until >= g.date))""";
    record Claimable(int gifts, BigDecimal base, BigDecimal percent, BigDecimal amount) {}
    private BigDecimal part(BigDecimal base, BigDecimal percent) { return base.multiply(percent).divide(new BigDecimal(100), Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    Claimable claimable(LocalDate from, LocalDate to) {
        var percent = settings.get().taxPercent();
        if (percent == null) throw Problem.conflict("Write down in the settings what the tax office adds.");
        var r = db.fetchSingle("SELECT count(*)::int, coalesce(sum(g.amount), 0)" + FREE, from, to);
        return new Claimable(r.get(0, Integer.class), r.get(1, BigDecimal.class), percent, part(r.get(1, BigDecimal.class), percent));
    }
    UUID claim(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) throw Problem.invalidField("to", "Choose two days, the first one first.");
        // Two claims at once would both take the same gifts.
        db.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 2))", "charity claim " + Actor.current().requireCompany());
        db.fetch("SELECT g.id" + FREE + " ORDER BY g.id FOR UPDATE", from, to);
        var c = claimable(from, to);
        if (c.gifts() == 0) throw Problem.conflict("There are no gifts with a declaration on these days that were not claimed yet.");
        var id = gifts.make(CLAIM, with("number", numbers.next("TBK", companies.get().today()), "fromOn", from, "toOn", to, "gifts", c.gifts(), "base", c.base(), "percent", c.percent(), "amount", c.amount(), "state", "MADE"));
        db.execute("UPDATE charity.gift SET claim_id = ?::uuid WHERE id IN (SELECT g.id" + FREE + ")", id, from, to);
        return id;
    }
    /** The tax office paid. Each fund gets the part of its own gifts. */
    void claimPaid(Rec made, UUID account, LocalDate on) {
        var c = gifts.lock(CLAIM, made.id());
        if (!c.is("state", "MADE")) throw Problem.conflict("This claim is not open any more.");
        if (account == null || db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND currency IS NULL AND archived_at IS NULL LIMIT 1", account) == null) throw Problem.invalidField("accountId", "Choose where the money went.");
        var date = on == null ? companies.get().today() : on;
        if (date.isAfter(companies.get().today())) throw Problem.invalidField("date", "This day is still to come.");
        var text = "Tax on gifts, " + c.text("number");
        var lines = new ArrayList<Ledger.Line>(List.of(Ledger.Line.of(account, c.number("amount")).about(text, null)));
        var parts = db.fetch("SELECT fund_id, sum(amount) FROM charity.gift WHERE claim_id = ?::uuid GROUP BY fund_id ORDER BY sum(amount), fund_id", c.id());
        var rest = c.number("amount");
        for (int i = 0; i < parts.size(); i++) {
            var amount = i == parts.size() - 1 ? rest : part(parts.get(i).get(1, BigDecimal.class), c.number("percent")).min(rest);
            rest = rest.subtract(amount);
            if (amount.signum() > 0) lines.add(Ledger.Line.of(funds.income(), amount.negate()).about(text, funds.centre(parts.get(i).get(0, UUID.class))));
        }
        var entry = ledger.post(new Ledger.Posting(date, "CASH", text, new Ledger.Source(CLAIM, c.id(), c.text("number")), lines, List.of()));
        gifts.set(CLAIM, c.id(), with("state", "PAID", "paidOn", date, "entryId", entry), "paid by the tax office");
    }
    void claimCancel(Rec made) {
        var c = gifts.lock(CLAIM, made.id());
        if (!c.is("state", "MADE")) throw Problem.conflict("This claim is not open any more.");
        db.execute("UPDATE charity.gift SET claim_id = NULL WHERE claim_id = ?::uuid", c.id());
        gifts.set(CLAIM, c.id(), Map.of("state", "CANCELLED"), "cancelled");
    }
}
