package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.charity.internal.Settings.with;

import com.modulyard.accounting.OnlinePayments;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Gifts that come again and again. From a saved card we take them, by bank we wait for them. Every try is written down once. */
@Component
class Promises implements Connections.Listener, Daily {

    private static final String CHARGE = "charge", REFERENCE = "charity gift ";
    private static final Map<String, Integer> MONTHS = Map.of("MONTH", 1, "QUARTER", 3, "YEAR", 12);

    record Start(UUID contact, BigDecimal amount, String every, String payBy, LocalDate startsOn, LocalDate untilOn, UUID fund, UUID appeal, boolean tax, String note) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final ObjectProvider<Connections> connections;
    private final ObjectProvider<OnlinePayments> online;
    private final Gifts gifts;
    private final Settings settings;
    private final Letters letters;
    private final People people;

    Promises(DSLContext db, Company.Current companies, ObjectProvider<Connections> connections, ObjectProvider<OnlinePayments> online, Gifts gifts, Settings settings, Letters letters, People people) {
        this.db = db;
        this.companies = companies;
        this.connections = connections;
        this.online = online;
        this.gifts = gifts;
        this.settings = settings;
        this.letters = letters;
        this.people = people;
    }

    /** The same day of the month, or the last one in a short month. */
    static LocalDate next(LocalDate from, String every, int day) {
        var month = from.withDayOfMonth(1).plusMonths(MONTHS.get(every));
        return month.withDayOfMonth(Math.min(day, month.lengthOfMonth()));
    }

    /** Whether we can keep a card and take later gifts from it. */
    boolean cards() { return settings.get().accountId() != null && online.getObject().ready(); }

    Rec start(Start s, String state) {
        Gifts.positive(s.amount(), companies.get());
        if (s.every() == null || !MONTHS.containsKey(s.every())) throw Problem.invalidField("every", "Choose how often.");
        if (s.payBy() == null || !List.of("CARD", "BANK").contains(s.payBy())) throw Problem.invalidField("payBy", "Choose how it is paid.");
        var from = s.startsOn() == null ? companies.get().today() : s.startsOn();
        if (from.isBefore(companies.get().today().minusYears(1)) || from.isAfter(companies.get().today().plusYears(2))) throw Problem.invalidField("startsOn", "Use a day within a year.");
        if (s.untilOn() != null && s.untilOn().isBefore(from)) throw Problem.invalidField("untilOn", "This is before it starts.");
        var giver = gifts.giver(s.contact());
        var id = gifts.make(PROMISE, with("name", giver.text("name"), "contactId", s.contact(), "amount", s.amount(), "every", s.every(), "payBy", s.payBy(), "state", state, "startsOn", from, "nextOn", from, "day", from.getDayOfMonth(), "untilOn", s.untilOn(), "fundId", s.fund(), "appealId", s.appeal(), "tax", s.tax(), "note", Settings.blank(s.note())));
        return gifts.get(PROMISE, id);
    }
    /** The gift that is due now, and the day of the next one. */
    Rec due(Rec p, String channel, boolean later, Gifts.New like) {
        var on = p.date("nextOn");
        var next = next(on, p.text("every"), (Integer) p.get("day"));
        var g = gifts.expect(new Gifts.New(p.link("contactId"), "MONEY", p.number("amount"), null, channel, p.link("fundId"), p.link("appealId"), like == null ? null : like.fundraiser(), p.id(), null, null, like != null && like.anonymous(), like == null ? null : like.inMemory(), like == null ? null : like.message(), p.yes("tax"), on, later, null, null));
        gifts.set(PROMISE, p.id(), with("nextOn", next), "next day set");
        return g;
    }

    void change(Rec promise, BigDecimal amount, String did) {
        var p = gifts.lock(PROMISE, promise.id());
        if (p.is("state", "ENDED")) throw Problem.conflict("This regular gift has ended.");
        Gifts.positive(amount, companies.get());
        gifts.set(PROMISE, p.id(), with("amount", amount), did);
    }
    void pause(Rec promise, String did) {
        var p = gifts.lock(PROMISE, promise.id());
        if (!p.is("state", "ACTIVE")) throw Problem.conflict("This regular gift is not running.");
        gifts.set(PROMISE, p.id(), with("state", "PAUSED"), did);
        drop(p);
    }
    void resume(Rec promise, String did) {
        var p = gifts.lock(PROMISE, promise.id());
        if (!p.is("state", "PAUSED")) throw Problem.conflict("This regular gift is not paused.");
        var today = companies.get().today();
        var next = p.date("nextOn");
        // What was missed meanwhile is not asked for.
        while (next.isBefore(today)) next = next(next, p.text("every"), (Integer) p.get("day"));
        gifts.set(PROMISE, p.id(), with("state", "ACTIVE", "nextOn", next, "trouble", null), did);
    }
    void end(Rec promise, String did) {
        var p = gifts.lock(PROMISE, promise.id());
        if (p.is("state", "ENDED")) return;
        gifts.set(PROMISE, p.id(), with("state", "ENDED", "payRef", null, "nextOn", null), did);
        drop(p);
    }
    private void drop(Rec p) {
        for (var id : db.fetch("SELECT id FROM charity.gift WHERE promise_id = ?::uuid AND state = 'EXPECTED' AND NOT asked", p.id()).getValues(0, UUID.class)) {
            var g = gifts.get(GIFT, id);
            if (!gifts.paying(g)) gifts.cancel(g, "the regular gift stopped");
        }
    }

    // ---- cards

    private void charge(Rec g) {
        var p = db.fetchSingle("SELECT pay_ref FROM charity.promise WHERE id = ?::uuid", g.link("promiseId"));
        var step = db.fetchOne("UPDATE charity.gift SET asked = true, tries = tries + 1, try_on = NULL WHERE id = ?::uuid AND state = 'EXPECTED' AND NOT asked RETURNING tries", g.id());
        if (step == null) return;
        connections.getObject().queue(Connector.Kind.PAYMENT, CHARGE, Map.of("to", p.get(0, String.class), "amount", g.number("amount").toPlainString(), "currency", companies.get().currencyCode(), "text", "Gift " + g.text("number")), REFERENCE + g.id() + " try " + step.get(0));
    }
    @Override public Connector.Kind kind() { return Connector.Kind.PAYMENT; }
    @Override
    public void finished(Connections.Result result) {
        if (!result.operation().equals(CHARGE) || !result.reference().startsWith(REFERENCE)) return;
        var parts = result.reference().substring(REFERENCE.length()).split(" try ");
        var id = UUID.fromString(parts[0]);
        var g = gifts.lock(GIFT, id);
        if (db.execute("UPDATE charity.gift SET asked = false WHERE id = ?::uuid AND asked AND tries = ?::int", id, parts[1]) == 0) return;
        if (result.error() == null) {
            var now = gifts.take(g, new Gifts.Paid(settings.get().accountId(), "CARD", null, null));
            online.getObject().charged(gifts.key(), id, g.link("contactId"), g.number("amount"), "Gift " + g.text("number"), result.answer() == null || result.answer().get("payment") == null ? null : result.answer().get("payment").toString(), now.link("receiptId"));
            return;
        }
        int tries = Integer.parseInt(parts[1]);
        var again = tries >= 3 ? null : companies.get().today().plusDays(tries == 1 ? 3 : 5);
        var giver = gifts.giver(g.link("contactId"));
        gifts.set(GIFT, id, with("trouble", result.error(), "state", again == null ? "CANCELLED" : "EXPECTED"), "the card was refused");
        db.execute("UPDATE charity.gift SET try_on = ?::date WHERE id = ?::uuid", again, id);
        if (again == null) gifts.set(PROMISE, g.link("promiseId"), with("state", "PAUSED", "trouble", "The card was refused: " + result.error()), "paused, the card was refused");
        letters.refused(g, giver, again);
    }

    // ---- each morning

    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("SELECT id FROM charity.promise WHERE state = 'ACTIVE' AND archived_at IS NULL AND next_on <= ?::date ORDER BY id", today).getValues(0, UUID.class)) {
            var p = gifts.lock(PROMISE, id);
            if (p.date("untilOn") != null && p.date("nextOn").isAfter(p.date("untilOn"))) { end(p, "ended"); continue; }
            boolean card = p.is("payBy", "CARD");
            // After a long break a card is asked once, not for every month at the same time.
            var on = p.date("nextOn");
            while (card && !next(on, p.text("every"), (Integer) p.get("day")).isAfter(today)) on = next(on, p.text("every"), (Integer) p.get("day"));
            if (!on.equals(p.date("nextOn"))) gifts.set(PROMISE, id, with("nextOn", on), "next day set");
            for (p = gifts.get(PROMISE, id); !p.date("nextOn").isAfter(today) && (p.date("untilOn") == null || !p.date("nextOn").isAfter(p.date("untilOn"))); p = gifts.get(PROMISE, id)) {
                var g = due(p, "REGULAR", !card, null);
                if (card) charge(g);
            }
        }
        for (var id : db.fetch("SELECT g.id FROM charity.gift g JOIN charity.promise p ON p.id = g.promise_id WHERE g.state = 'EXPECTED' AND NOT g.asked AND g.try_on <= ?::date AND p.state = 'ACTIVE' AND p.pay_by = 'CARD' AND p.pay_ref IS NOT NULL ORDER BY g.id", today).getValues(0, UUID.class)) {
            var g = gifts.get(GIFT, id);
            if (!gifts.paying(g)) charge(g);
        }
        // Nobody knows whether these were taken. The same reference again, so nothing is taken twice.
        for (var r : db.fetch("SELECT id, tries FROM charity.gift WHERE asked ORDER BY id")) connections.getObject().retry(Connector.Kind.PAYMENT, CHARGE, REFERENCE + r.get(0) + " try " + r.get(1));
        // Somebody looked at the payment page and went away.
        for (var id : db.fetch("SELECT id FROM charity.gift WHERE state = 'EXPECTED' AND channel = 'ONLINE' AND NOT later AND NOT asked AND created_at < now() - interval '2 days' ORDER BY id").getValues(0, UUID.class)) {
            var g = gifts.get(GIFT, id);
            if (gifts.paying(g)) continue;
            gifts.cancel(g, "was never paid");
            if (g.link("promiseId") != null && gifts.get(PROMISE, g.link("promiseId")).is("state", "NEW")) end(gifts.get(PROMISE, g.link("promiseId")), "was never paid");
        }
        if (settings.get().remind()) for (var id : db.fetch("UPDATE charity.gift SET reminded_on = ?::date WHERE state = 'EXPECTED' AND later AND channel IN ('ONLINE', 'DESK') AND promise_id IS NULL AND reminded_on IS NULL AND archived_at IS NULL AND due_on BETWEEN ?::date - 60 AND ?::date - 10 RETURNING id", today, today, today).getValues(0, UUID.class)) {
            var g = gifts.get(GIFT, id);
            letters.reminder(g, gifts.giver(g.link("contactId")));
        }
        people.daily(today);
    }
}
