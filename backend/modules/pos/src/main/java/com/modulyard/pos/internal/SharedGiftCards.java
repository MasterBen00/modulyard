package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.GIFT_CARD;

import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.GiftCards;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The gift cards of the till for other ways to sell. */
@Component
class SharedGiftCards implements GiftCards {

    /** Without letters and digits that look alike. */
    private static final String SIGNS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DSLContext db;
    private final Rewards rewards;
    private final PosRules rules;
    private final Records records;
    private final Ledger ledger;
    private final ItemAccounts accounts;
    private final ItemLookup items;
    private final Company.Current companies;
    private final Settlements settlements;

    SharedGiftCards(DSLContext db, Rewards rewards, PosRules rules, Records records, Ledger ledger, ItemAccounts accounts, ItemLookup items, Company.Current companies, Settlements settlements) {
        this.settlements = settlements;
        this.db = db;
        this.rewards = rewards;
        this.rules = rules;
        this.records = records;
        this.ledger = ledger;
        this.accounts = accounts;
        this.items = items;
        this.companies = companies;
    }

    @Override
    @Transactional
    public UUID item() { return rules.settings().giftItemId(); }

    @Override
    // A basket shows the problem and goes on.
    @Transactional(noRollbackFor = Problem.class)
    public Card look(String code) {
        var card = rewards.card(code, companies.get().today());
        return new Card(card.code(), card.balance(), card.expiresOn());
    }

    private static String code() {
        var code = new StringBuilder("G");
        for (int i = 0; i < 12; i++) code.append(i % 4 == 0 ? "-" : "").append(SIGNS.charAt(RANDOM.nextInt(SIGNS.length())));
        return code.toString();
    }

    /** Moves it from the sales to what is owed. @param amount or below zero for the way back */
    private void book(BigDecimal amount, String text) {
        if (amount.signum() == 0) return;
        var sales = accounts.sales(items.get(item()));
        ledger.post(new Ledger.Posting(companies.get().today(), "GENERAL", text, null, List.of(Ledger.Line.of(sales, amount), Ledger.Line.of(rewards.giftAccount(), amount.negate())), List.of()));
    }

    @Override
    @Transactional
    public Card sell(BigDecimal value, UUID contact, String source) {
        LocalDate today = companies.get().today();
        var months = rules.settings().giftMonths();
        var values = new HashMap<String, Object>();
        values.put("code", code());
        values.put("value", value);
        values.put("balance", value);
        values.put("soldOn", today);
        values.put("expiresOn", months == null ? null : today.plusMonths(months));
        values.put("blocked", false);
        values.put("contactId", contact);
        UUID card = Actor.withModuleRights(() -> records.make(GIFT_CARD, values));
        rewards.move(card, null, today, value, source);
        book(value, "Gift card sold, " + source);
        return new Card((String) values.get("code"), value, (LocalDate) values.get("expiresOn"));
    }

    private void change(UUID card, BigDecimal amount, String source) {
        if (amount.signum() == 0) return;
        db.execute("UPDATE pos.gift_card SET balance = balance + ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid", amount, card);
        rewards.move(card, null, companies.get().today(), amount, source);
    }

    @Override
    @Transactional
    public UUID pay(String code, BigDecimal amount, UUID contact, String type, UUID id, String number) {
        var today = companies.get().today();
        var card = rewards.card(code, today);
        if (amount.signum() <= 0 || card.balance().compareTo(amount) < 0) throw Problem.invalid("This gift card has " + companies.get().money(card.balance()) + " left.");
        change(card.id(), amount.negate(), number);
        return ledger.post(new Ledger.Posting(today, "GENERAL", "Paid with a gift card, " + number, new Ledger.Source(type, id, number),
                List.of(Ledger.Line.of(rewards.giftAccount(), amount), Ledger.Line.of(ledger.account("RECEIVABLE"), amount.negate()).contact(contact, today)), List.of()));
    }

    private org.jooq.Record any(String code) {
        var row = db.fetchOne("SELECT id, balance, value FROM pos.gift_card WHERE code = ? FOR UPDATE", Rewards.tidy(code));
        if (row == null) throw Problem.notFound();
        return row;
    }

    @Override
    @Transactional
    public void giveBack(String code, BigDecimal amount, UUID entry, String source) {
        change(any(code).get(0, UUID.class), amount, source);
        ledger.reverse(entry, companies.get().today(), settlements);
    }

    @Override
    @Transactional
    public void withdraw(String code, String source) {
        var card = any(code);
        var left = card.get(1, BigDecimal.class);
        // Otherwise the customer would get money back for what was spent already.
        if (left.compareTo(card.get(2, BigDecimal.class)) < 0) throw Problem.conflict("The gift card of this order was used already, so the order cannot be cancelled.");
        change(card.get(0, UUID.class), left.negate(), source);
        book(left.negate(), "Gift card taken back, " + source);
    }
}
