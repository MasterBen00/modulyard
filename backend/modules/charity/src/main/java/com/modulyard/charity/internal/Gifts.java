package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.charity.internal.Settings.blank;
import static com.modulyard.charity.internal.Settings.with;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.OnlinePayments;
import com.modulyard.accounting.OnlineSubject;
import com.modulyard.accounting.Settlements;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Gifts, from the promise to the books. Money that arrives is a receipt from the giver, and the gift is the income that settles it. */
@Component
class Gifts implements OnlineSubject {

    /** @param later they pay with their bank, so nobody waits at the payment page; @param requestId the same click sent twice is one gift */
    record New(UUID contact, String kind, BigDecimal amount, String what, String channel, UUID fund, UUID appeal, UUID fundraiser, UUID promise, UUID grant, UUID box, boolean anonymous, String inMemory, String message, boolean tax, LocalDate date, boolean later, String note, UUID requestId) {}
    record Paid(UUID accountId, String method, String reference, LocalDate date) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Ledger ledger;
    private final ObjectProvider<Settlements> settlements;
    private final ObjectProvider<OnlinePayments> online;
    private final Funds funds;
    private final Settings settings;
    private final Letters letters;

    Gifts(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Ledger ledger, ObjectProvider<Settlements> settlements, ObjectProvider<OnlinePayments> online, Funds funds, Settings settings, Letters letters) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.ledger = ledger;
        this.settlements = settlements;
        this.online = online;
        this.funds = funds;
        this.settings = settings;
        this.letters = letters;
    }

    static void positive(BigDecimal amount, Company company) {
        if (amount == null || amount.signum() <= 0) throw Problem.invalidField("amount", "Enter an amount above zero.");
        if (amount.stripTrailingZeros().scale() > Company.decimals(company.currencyCode())) throw Problem.invalidField("amount", "This has too many decimals.");
        if (amount.precision() - amount.scale() > 12) throw Problem.invalidField("amount", "This is too much.");
    }
    Rec get(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().get(type, id)); }
    Rec lock(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().lock(type, id)); }
    void set(String type, UUID id, Map<String, Object> values, String did) { records.getObject().set(type, id, values, did); }
    UUID make(String type, Map<String, Object> values) { return Actor.withModuleRights(() -> records.getObject().make(type, values)); }

    // ---- who gives

    /** The person behind gifts, made with the first one. */
    Rec giver(UUID contact) {
        db.fetch("SELECT 1 FROM contacts.contact WHERE id = ?::uuid FOR UPDATE", contact);
        var known = db.fetchOne("SELECT id FROM charity.giver WHERE contact_id = ?::uuid AND archived_at IS NULL ORDER BY id LIMIT 1", contact);
        if (known != null) return get(GIVER, known.get(0, UUID.class));
        var c = db.fetchOne("SELECT name, email FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL", contact);
        if (c == null) throw Problem.invalidField("contactId", "Choose who gives.");
        return get(GIVER, make(GIVER, with("contactId", contact, "name", c.get(0), "thankBy", c.get(1) == null ? "LETTER" : "EMAIL", "statement", true, "anonymous", false)));
    }
    /** For coins in a box and gifts without a name. */
    UUID somebody() {
        var known = settings.get().somebodyId();
        if (known != null && db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", known) != null) return known;
        var id = make(Contacts.CONTACT, with("name", "Gifts without a name", "kind", "PERSON", "customer", true));
        settings.somebody(id);
        make(GIVER, with("contactId", id, "name", "Gifts without a name", "thankBy", "NOTHING", "statement", false, "anonymous", true));
        return id;
    }
    void count(UUID contact) {
        var g = giver(contact);
        var r = db.fetchSingle("SELECT coalesce(sum(amount), 0), count(*)::int, min(date), max(date), max(amount) FROM charity.gift WHERE contact_id = ?::uuid AND state = 'RECEIVED' AND archived_at IS NULL", contact);
        set(GIVER, g.id(), with("total", r.get(0), "gifts", r.get(1), "firstOn", r.get(2), "lastOn", r.get(3), "largest", r.get(4)), "added up the gifts");
    }
    /** Whether the tax office adds something to gifts of this person on this day. */
    boolean declared(Rec giver, LocalDate day) { return giver.date("taxFrom") != null && !day.isBefore(giver.date("taxFrom")) && (giver.date("taxUntil") == null || !day.isAfter(giver.date("taxUntil"))); }
    /**
     * Anybody can type the email address of somebody else, so an address we know stays as it is.
     * @return whether another address was typed, so a person can look at it
     */
    boolean declare(UUID contact, String address) {
        var g = giver(contact);
        var today = companies.get().today();
        var values = with("address", g.get("address") == null ? address.strip() : g.get("address"));
        if (!declared(g, today)) values.putAll(with("taxFrom", today, "taxUntil", null));
        set(GIVER, g.id(), values, "agreed to the declaration for the tax office");
        return !values.get("address").equals(address.strip());
    }

    // ---- a gift

    Rec expect(New n) {
        if (n.requestId() != null) {
            db.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 1))", n.requestId().toString());
            var before = db.fetchOne("SELECT id FROM charity.gift WHERE request_id = ?::uuid", n.requestId());
            if (before != null) return get(GIFT, before.get(0, UUID.class));
        }
        boolean goods = "GOODS".equals(n.kind());
        if (!goods) positive(n.amount(), companies.get());
        else if (blank(n.what()) == null) throw Problem.invalidField("what", "Write down what was given.");
        var fund = n.fund();
        for (var from : List.of(new Object[] {"grant_won", n.grant() == null ? "" : n.grant()}, new Object[] {"box", n.box() == null ? "" : n.box()}, new Object[] {"appeal", n.appeal() == null ? "" : n.appeal()})) {
            if (fund == null && from[1] instanceof UUID id) fund = db.fetchOptional("SELECT fund_id FROM charity." + from[0] + " WHERE id = ?::uuid", id).map(r -> r.get(0, UUID.class)).orElse(null);
        }
        if (fund == null) fund = funds.usual();
        if (db.fetchOne("SELECT 1 FROM charity.fund WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", fund) == null) throw Problem.invalidField("fundId", "Choose a fund.");
        var giver = giver(n.contact());
        var date = n.date() == null ? companies.get().today() : n.date();
        var id = make(GIFT, with("number", numbers.next("GIFT", date), "name", giver.text("name"), "contactId", n.contact(), "state", "EXPECTED", "kind", goods ? "GOODS" : "MONEY", "date", date, "dueOn", date, "amount", n.amount() == null ? BigDecimal.ZERO : n.amount(), "what", blank(n.what()), "channel", n.channel(),
                "fundId", fund, "appealId", n.appeal(), "fundraiserId", n.fundraiser(), "promiseId", n.promise(), "grantId", n.grant(), "boxId", n.box(), "anonymous", n.anonymous() || giver.yes("anonymous"), "inMemory", blank(n.inMemory()), "message", blank(n.message()),
                "tax", !goods && (n.tax() || settings.get().taxPercent() != null && declared(giver, date)), "note", blank(n.note())));
        db.execute("UPDATE charity.gift SET later = ?, request_id = ?::uuid WHERE id = ?::uuid", n.later(), n.requestId(), id);
        if (goods) return arrived(get(GIFT, id), date, null, null, null, null);
        return get(GIFT, id);
    }
    private UUID contactFor(Rec g) {
        var c = db.fetchSingle("SELECT customer FROM contacts.contact WHERE id = ?::uuid", g.link("contactId"));
        if (!c.get(0, Boolean.class)) set(Contacts.CONTACT, g.link("contactId"), Map.of("customer", true), "gave something");
        return g.link("contactId");
    }
    private UUID receipt(Rec g, Paid p, String kind) {
        if (p.accountId() == null) throw Problem.invalidField("accountId", "Choose where the money " + (kind.equals("REFUND") ? "comes from." : "went."));
        var values = with("contactId", contactFor(g), "kind", kind, "date", p.date() == null ? companies.get().today() : p.date(), "accountId", p.accountId(), "method", p.method(), "reference", blank(p.reference()) == null ? g.text("number") : p.reference().strip(), "amount", g.number("amount"), "note", "Gift " + g.text("number"), "lines", List.of());
        return Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
    }
    /** The money is here. */
    Rec receive(Rec given, Paid p) {
        var g = lock(GIFT, given.id());
        if (!g.is("state", "EXPECTED")) throw Problem.conflict("This gift is not expected any more.");
        if (asked(g)) throw Problem.conflict("We asked the payment service for this money and wait for the answer.");
        return take(g, p);
    }
    boolean asked(Rec g) { return db.fetchSingle("SELECT asked FROM charity.gift WHERE id = ?::uuid", g.id()).get(0, Boolean.class); }
    Rec take(Rec g, Paid p) {
        var today = companies.get().today();
        var date = p.date() == null ? today : p.date();
        if (date.isAfter(today)) throw Problem.invalidField("date", "This day is still to come.");
        var receipt = receipt(g, new Paid(p.accountId(), p.method(), p.reference(), date), "PAYMENT");
        var text = "Gift " + g.text("number") + (g.link("appealId") == null ? "" : ", " + db.fetchSingle("SELECT name FROM charity.appeal WHERE id = ?::uuid", g.link("appealId")).get(0));
        var amount = g.number("amount");
        var entry = ledger.post(new Ledger.Posting(date, "GENERAL", text, new Ledger.Source(GIFT, g.id(), g.text("number")), List.of(Ledger.Line.of(ledger.account("RECEIVABLE"), amount).contact(g.link("contactId"), date).about(text, null), Ledger.Line.of(funds.income(), amount.negate()).about(text, funds.centre(g.link("fundId")))), List.of()));
        var settle = settlements.getObject();
        settle.settle(settle.of(g.id()).id(), settle.of(receipt).id(), amount, null, true);
        return arrived(g, date, receipt, entry, p.method(), p.reference());
    }
    private Rec arrived(Rec g, LocalDate date, UUID receipt, UUID entry, String method, String reference) {
        var giver = giver(g.link("contactId"));
        var from = settings.get().callFrom();
        boolean personal = from != null && g.number("amount").compareTo(from) >= 0 && !giver.is("thankBy", "NOTHING");
        boolean mail = giver.is("thankBy", "EMAIL") && !personal;
        set(GIFT, g.id(), with("state", "RECEIVED", "date", date, "receiptId", receipt, "entryId", entry, "method", method, "reference", blank(reference), "trouble", null, "thankedOn", mail || giver.is("thankBy", "NOTHING") ? companies.get().today() : null), "received");
        count(g.link("contactId"));
        var now = get(GIFT, g.id());
        if (!giver.is("thankBy", "NOTHING")) letters.thanks(now, get(GIVER, giver.id()), mail);
        return now;
    }
    /** The gift goes back. What was paid online goes to the same card. */
    void giveBack(Rec given, UUID account, String why) {
        var g = lock(GIFT, given.id());
        if (!g.is("state", "RECEIVED")) throw Problem.conflict("This gift was not received, or went back already.");
        if (blank(why) == null) throw Problem.invalidField("why", "Write down why.");
        if (g.link("claimId") != null) throw Problem.conflict("Tax was claimed for this gift. Cancel the claim first.");
        if (g.is("kind", "MONEY")) {
            funds.spend(g.link("fundId"), g.number("amount"));
            var settle = settlements.getObject();
            settle.undoAll(settle.of(g.id()).id());
            ledger.reverse(g.link("entryId"), companies.get().today(), settle);
            var receipt = g.link("receiptId");
            if (!online.getObject().refund(receipt, g.number("amount"), "Gift " + g.text("number"))) {
                var back = receipt(g, new Paid(account, "BANK", g.text("number"), null), "REFUND");
                settle.settle(settle.of(back).id(), settle.of(receipt).id(), g.number("amount"), null, true);
            }
        }
        set(GIFT, g.id(), with("state", "RETURNED", "trouble", why.strip()), "gave it back");
        count(g.link("contactId"));
    }
    void cancel(Rec given, String why) {
        var g = lock(GIFT, given.id());
        if (!g.is("state", "EXPECTED")) throw Problem.conflict("This gift is not expected any more.");
        if (asked(g)) throw Problem.conflict("We asked the payment service for this money and wait for the answer.");
        set(GIFT, g.id(), with("state", "CANCELLED"), why);
    }

    // ---- on the page of the payment service

    OnlinePayments.Ask page(Rec g) {
        if (!canPay(g)) throw Problem.conflict("There is nothing to pay here at the moment.");
        var contact = db.fetchSingle("SELECT email FROM contacts.contact WHERE id = ?::uuid", g.link("contactId"));
        return new OnlinePayments.Ask(key(), g.id(), g.link("contactId"), g.number("amount"), "Gift " + g.text("number") + " to " + companies.get().name(), contact.get(0, String.class), letters.paying(g), 60, saves(g));
    }
    private boolean saves(Rec g) { return g.link("promiseId") != null && settings.get().accountId() != null && db.fetchOne("SELECT 1 FROM charity.promise WHERE id = ?::uuid AND pay_by = 'CARD' AND state <> 'ENDED' LIMIT 1", g.link("promiseId")) != null; }
    boolean canPay(Rec g) { return g.is("state", "EXPECTED") && !asked(g) && online.getObject().ready() && online.getObject().state(key(), g.id()) != OnlinePayments.State.PENDING; }
    boolean paying(Rec g) { return g.is("state", "EXPECTED") && online.getObject().state(key(), g.id()) != OnlinePayments.State.NONE; }

    @Override public String key() { return "charity_gift"; }
    @Override
    public UUID paid(UUID id, Money money) {
        var g = lock(GIFT, id);
        if (!g.is("state", "EXPECTED") || asked(g) || money.amount().compareTo(g.number("amount")) != 0) return null;
        var now = take(g, new Paid(money.account(), "CARD", money.number(), null));
        if (g.link("promiseId") != null) begin(lock(PROMISE, g.link("promiseId")), money.payRef());
        return now.link("receiptId");
    }
    /** The first gift of a promise arrived. Without a saved card, the next ones come by bank. */
    private void begin(Rec p, String card) {
        if (p.is("state", "ENDED")) return;
        boolean byCard = p.is("payBy", "CARD"), first = p.is("state", "NEW");
        if (!byCard && !first) return;
        var ref = card == null ? db.fetchSingle("SELECT pay_ref FROM charity.promise WHERE id = ?::uuid", p.id()).get(0, String.class) : card;
        set(PROMISE, p.id(), with("state", "ACTIVE", "payRef", ref, "payBy", byCard && ref != null ? "CARD" : "BANK", "trouble", byCard && ref == null ? "The payment service did not keep the card. Ask them for a standing order, or for a new gift by card." : null), first ? "started" : "the giver saved a card");
        if (first) letters.promised(get(PROMISE, p.id()), giver(p.link("contactId")));
    }
    @Override
    public void refunded(UUID id, UUID receipt, BigDecimal amount) { set(GIFT, id, Map.of("state", "RETURNED"), "the money went back to the card"); }
    @Override
    public void notRefunded(UUID id, String why) { set(GIFT, id, with("trouble", "The money could not go back to the card: " + why + " Give it back from the receipt."), "could not go back to the card"); }
}
