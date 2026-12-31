package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.*;

import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Puts goods aside for a customer. What they pay is their credit in the books, and the receipt when they collect uses it up.
 * So no sale and no income exists before the goods leave. All of it needs a connection.
 */
@Component
class Layaways {

    record Line(UUID itemId, UUID unitId, String description, BigDecimal quantity, BigDecimal price, BigDecimal listPrice, BigDecimal discount, String note) {}
    record Paid(UUID methodId, BigDecimal amount, String reference) {}
    record New(UUID key, UUID shiftId, UUID cashierId, UUID contactId, UUID approvalId, LocalDate keepUntil, String note, List<Line> lines, Paid deposit) {}
    record More(UUID key, UUID shiftId, UUID cashierId, Paid deposit) {}
    /** @param methodId how the money goes back, or null to keep it as store credit */
    record Stop(UUID key, UUID shiftId, UUID cashierId, UUID approvalId, UUID methodId) {}
    record Until(LocalDate keepUntil) {}
    record Deposit(OffsetDateTime at, String method, BigDecimal amount) {}
    /** @param missing names of goods that are not all in stock yet */
    record View(UUID id, String number, String state, UUID contactId, String contact, String phone, LocalDate date, LocalDate keepUntil, boolean late, BigDecimal total, BigDecimal paid, String note, List<Line> lines, List<Deposit> deposits, List<String> missing) {}

    private final DSLContext db;
    private final Records records;
    private final Ledger ledger;
    private final Settlements settlements;
    private final ItemLookup items;
    private final Company.Current companies;
    private final PosRules rules;
    private final SaleGoods saleGoods;
    private final ObjectProvider<Goods> goods;

    Layaways(DSLContext db, Records records, Ledger ledger, Settlements settlements, ItemLookup items, Company.Current companies, PosRules rules, SaleGoods saleGoods, ObjectProvider<Goods> goods) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.items = items;
        this.companies = companies;
        this.rules = rules;
        this.saleGoods = saleGoods;
        this.goods = goods;
    }

    List<View> open(String find) {
        var like = "%" + (find == null ? "" : find.strip()).replaceAll("([\\\\%_])", "\\\\$1") + "%";
        return db.fetch("SELECT l.id FROM pos.layaway l JOIN contacts.contact c ON c.id = l.contact_id WHERE l.state = 'OPEN' AND l.archived_at IS NULL AND (l.number ILIKE ? OR c.name ILIKE ? OR c.phone ILIKE ?) ORDER BY l.keep_until, l.id LIMIT 50", like, like, like)
                .getValues(0, UUID.class).stream().map(this::view).toList();
    }

    View view(UUID id) {
        var r = db.fetchOne("SELECT l.number, l.state, l.contact_id, c.name, c.phone, l.date, l.keep_until, l.total, l.paid, l.note, l.goods_type, l.goods_id FROM pos.layaway l JOIN contacts.contact c ON c.id = l.contact_id WHERE l.id = ?::uuid", id);
        if (r == null) throw Problem.notFound();
        boolean open = r.get(1).equals("OPEN");
        var missing = open && r.get(11) != null && goods.getIfAvailable() != null ? goods.getObject().missing(r.get(10, String.class), r.get(11, UUID.class)).stream().map(i -> items.get(i).name()).sorted().toList() : List.<String>of();
        return new View(id, r.get(0, String.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, LocalDate.class), open && r.get(6, LocalDate.class).isBefore(companies.get().today()),
                r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, String.class), lines(id),
                db.resultQuery("SELECT d.at, m.name, d.amount FROM pos.deposit d JOIN pos.method m ON m.id = d.method_id WHERE d.layaway_id = ?::uuid ORDER BY d.at, d.id", id).fetch(d -> new Deposit(d.get(0, OffsetDateTime.class), d.get(1, String.class), d.get(2, BigDecimal.class))), missing);
    }

    private List<Line> lines(UUID id) {
        return db.resultQuery("SELECT item_id, unit_id, description, quantity, price, list_price, discount, note FROM pos.layaway_line WHERE parent_id = ?::uuid ORDER BY position", id).fetch(l -> new Line(l.get(0, UUID.class), l.get(1, UUID.class), l.get(2, String.class),
                l.get(3, BigDecimal.class), l.get(4, BigDecimal.class), l.get(5, BigDecimal.class), l.get(6, BigDecimal.class), l.get(7, String.class)));
    }

    /** Money customers paid for things that still wait. Nobody may spend it on something else. */
    BigDecimal kept(UUID contact, UUID except) {
        return db.fetchSingle("SELECT coalesce(sum(paid), 0) FROM pos.layaway WHERE state = 'OPEN' AND contact_id = ?::uuid AND id IS DISTINCT FROM ?::uuid", contact, except).get(0, BigDecimal.class);
    }

    private Rec shift(UUID key, UUID id) {
        if (key == null) throw Problem.invalid("This has no key.");
        var shift = records.lock(SHIFT, id);
        if (!shift.is("state", "OPEN")) throw Problem.conflict("This shift is closed. Open the till again.");
        return shift;
    }

    View start(New n) {
        var shift = shift(n.key(), n.shiftId());
        var known = db.fetchOne("SELECT id FROM pos.layaway WHERE client_key = ?", n.key().toString());
        if (known != null) return view(known.get(0, UUID.class));
        var company = companies.get();
        var cashier = rules.cashier(n.cashierId());
        var till = records.get(TILL, shift.link("tillId"));
        var settings = rules.settings(till.id());
        if (n.contactId() == null || n.contactId().equals(rules.walkIn())) throw Problem.invalid("Choose the customer first.");
        var today = company.today();
        if (n.keepUntil() == null || n.keepUntil().isBefore(today) || n.keepUntil().isAfter(today.plusYears(2))) throw Problem.invalidField("keepUntil", "Choose a day from today on.");
        if (n.lines() == null || n.lines().isEmpty() || n.lines().size() > 200) throw Problem.invalid("Add the goods first.");
        int decimals = Company.decimals(company.currencyCode());
        var least = BigDecimal.valueOf(100).subtract(settings.maxDiscount()).movePointLeft(2);
        boolean needsManager = false;
        var all = BigDecimal.ZERO;
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : n.lines()) {
            if (l.quantity() == null || l.quantity().signum() <= 0 || l.price() == null || l.price().signum() < 0) throw Problem.invalid("Every item needs a quantity and a price.");
            if (l.discount() != null && (l.discount().signum() < 0 || l.discount().compareTo(BigDecimal.valueOf(100)) > 0)) throw Problem.invalid("A discount is between 0 and 100%.");
            var item = items.get(l.itemId());
            if (item.id().equals(settings.giftItemId())) throw Problem.invalid("A gift card cannot be put aside.");
            var unit = l.unitId() == null ? item.unit() : l.unitId();
            items.pack(item, unit);
            var charged = l.price().multiply(BigDecimal.valueOf(100).subtract(PosTypes.zero(l.discount())).movePointLeft(2));
            needsManager |= l.listPrice() != null && charged.compareTo(l.listPrice().multiply(least)) < 0;
            var percent = item.taxGroup() == null ? null : items.taxPercent(item.taxGroup(), today).orElse(null);
            var sums = com.modulyard.accounting.Sums.line(l.quantity(), l.price(), l.discount(), percent, settings.taxIncluded(), decimals);
            all = all.add(sums.net()).add(sums.tax());
            var line = new HashMap<String, Object>(Map.of("itemId", item.id(), "unitId", unit, "description", l.description() == null || l.description().isBlank() ? item.name() : l.description().strip(), "quantity", l.quantity(), "price", l.price()));
            line.put("listPrice", l.listPrice());
            line.put("discount", l.discount() == null || l.discount().signum() == 0 ? null : l.discount());
            line.put("note", l.note());
            lines.add(line);
        }
        if (needsManager && !cashier.manager() && rules.use(n.approvalId(), shift.id()) == null) throw Problem.notAllowed("A manager must approve this first.");
        var step = db.fetchOne("SELECT round_to FROM accounting.settings");
        if (step == null) throw Problem.conflict("Set up accounting first.");
        var total = all.add(com.modulyard.accounting.Sums.rounding(all, step.get(0, BigDecimal.class)));
        if (total.signum() <= 0) throw Problem.invalid("This costs nothing, so there is nothing to put aside for.");
        int count = db.fetchSingle("SELECT count(*) + 1 FROM pos.layaway WHERE till_id = ?::uuid", till.id()).get(0, Integer.class);
        var number = till.text("code") + "-L" + String.format("%04d", count);
        var values = new HashMap<String, Object>(Map.of("number", number, "state", "OPEN", "contactId", n.contactId(), "tillId", till.id(), "cashierId", cashier.id(), "date", today, "keepUntil", n.keepUntil(), "total", total, "paid", BigDecimal.ZERO, "taxIncluded", settings.taxIncluded()));
        values.put("clientKey", n.key().toString());
        values.put("note", n.note() == null || n.note().isBlank() ? null : n.note().strip());
        values.put("lines", lines);
        var id = Actor.withModuleRights(() -> records.make(LAYAWAY, values));
        var kept = saleGoods.putAside(n.contactId(), till.link("warehouseId"), number, n.keepUntil(), lines(id));
        if (kept != null) db.execute("UPDATE pos.layaway SET goods_type = ?, goods_id = ?::uuid WHERE id = ?::uuid", kept.type(), kept.id(), id);
        if (n.deposit() != null && n.deposit().amount() != null && n.deposit().amount().signum() != 0) take(shift, cashier.id(), n.key().toString(), id, n.deposit());
        return view(id);
    }

    View more(UUID id, More m) {
        var shift = shift(m.key(), m.shiftId());
        if (db.fetchOne("SELECT 1 FROM pos.deposit WHERE client_key = ? LIMIT 1", m.key().toString()) != null) return view(id);
        if (m.deposit() == null) throw Problem.invalidField("amount", "Enter an amount.");
        take(shift, rules.cashier(m.cashierId()).id(), m.key().toString(), id, m.deposit());
        return view(id);
    }

    private Rec waiting(UUID id) {
        var layaway = records.lock(LAYAWAY, id);
        if (!layaway.is("state", "OPEN")) throw Problem.conflict(layaway.is("state", "COLLECTED") ? "This was collected already." : "This was cancelled.");
        return layaway;
    }

    private void take(Rec shift, UUID cashier, String key, UUID id, Paid paid) {
        var layaway = waiting(id);
        var company = companies.get();
        if (paid.amount() == null || paid.amount().signum() <= 0) throw Problem.invalidField("amount", "Enter an amount above zero.");
        var left = layaway.number("total").subtract(layaway.number("paid"));
        if (paid.amount().compareTo(left) > 0) throw Problem.invalidField("amount", "Only " + company.money(left) + " is left to pay.");
        if (db.fetchOne("SELECT 1 FROM pos.method WHERE kind = 'CREDIT' AND archived_at IS NULL LIMIT 1") == null) throw Problem.conflict("Add a way to pay of the kind Store credit first. The deposit is used with it when the goods are collected.");
        move(shift, cashier, key, layaway, paid.methodId(), paid.amount(), paid.reference());
    }

    private void move(Rec shift, UUID cashier, String key, Rec layaway, UUID methodId, BigDecimal amount, String reference) {
        if (methodId == null) throw Problem.invalidField("methodId", "Choose how it is paid.");
        if (amount.stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("amount", "This has too many digits after the point.");
        var method = records.get(METHOD, methodId);
        if (!List.of("CASH", "CARD", "WALLET").contains(method.text("kind"))) throw Problem.invalidField("methodId", "A deposit is paid in cash, by card or with a wallet.");
        var account = method.is("kind", "CASH") ? records.get(TILL, shift.link("tillId")).link("accountId") : method.link("accountId");
        var today = companies.get().today();
        db.execute("INSERT INTO pos.deposit (company_id, layaway_id, shift_id, cashier_id, method_id, amount, reference, client_key) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?)", Actor.current().requireCompany(), layaway.id(), shift.id(), cashier, methodId, amount,
                reference == null || reference.isBlank() ? null : reference.strip(), key);
        records.set(LAYAWAY, layaway.id(), Map.of("paid", layaway.number("paid").add(amount)), amount.signum() > 0 ? "paid " + companies.get().money(amount) : "gave back " + companies.get().money(amount.negate()));
        ledger.post(new Ledger.Posting(today, "SALES", (amount.signum() > 0 ? "Deposit for " : "Deposit back for ") + layaway.text("number"), new Ledger.Source(LAYAWAY, layaway.id(), layaway.text("number")),
                List.of(Ledger.Line.of(account, amount).about(reference, null), Ledger.Line.of(ledger.account("RECEIVABLE"), amount.negate()).contact(layaway.link("contactId"), today)), List.of()));
    }

    View keepUntil(UUID id, LocalDate day) {
        waiting(id);
        var today = companies.get().today();
        if (day == null || day.isBefore(today) || day.isAfter(today.plusYears(2))) throw Problem.invalidField("keepUntil", "Choose a day from today on.");
        records.set(LAYAWAY, id, Map.of("keepUntil", day), "kept longer");
        return view(id);
    }

    View cancel(UUID id, Stop s) {
        var shift = shift(s.key(), s.shiftId());
        var layaway = records.lock(LAYAWAY, id);
        if (layaway.is("state", "CANCELLED")) return view(id);
        waiting(id);
        var cashier = rules.cashier(s.cashierId());
        var paid = layaway.number("paid");
        if (paid.signum() > 0 && s.methodId() != null) {
            if (rules.settings(shift.link("tillId")).returnsByManagers() && !cashier.manager() && rules.use(s.approvalId(), shift.id()) == null) throw Problem.notAllowed("A manager must approve this first.");
            move(shift, cashier.id(), s.key().toString(), layaway, s.methodId(), paid.negate(), null);
            settleBack(layaway, paid);
        }
        letGo(layaway.id());
        records.set(LAYAWAY, id, Map.of("state", "CANCELLED", "paid", BigDecimal.ZERO), paid.signum() == 0 || s.methodId() != null ? "cancelled" : "cancelled, " + companies.get().money(paid) + " stays as store credit");
        return view(id);
    }

    /** The money that went back uses up the deposits, so nothing stays open for the customer. */
    private void settleBack(Rec layaway, BigDecimal paid) {
        var first = settlements.of(layaway.id());
        var debt = settlements.opposite(first).stream().filter(i -> layaway.id().equals(i.sourceId())).findFirst().orElseThrow(() -> Problem.conflict("The deposit was used for something else in the books. Give the money back there."));
        var left = paid;
        for (var credit : settlements.opposite(debt).stream().filter(i -> layaway.id().equals(i.sourceId())).toList()) {
            var part = left.min(credit.balance());
            if (part.signum() > 0) settlements.settle(debt.id(), credit.id(), part, companies.get().today(), true);
            left = left.subtract(part);
        }
        if (left.signum() > 0) throw Problem.conflict("A part of the deposit was used for something else in the books. Give the money back there.");
    }

    /** Frees the goods. The receipt takes them out by itself. */
    private void letGo(UUID id) {
        var kept = db.fetchSingle("SELECT goods_type, goods_id FROM pos.layaway WHERE id = ?::uuid", id);
        if (kept.get(1) == null) return;
        db.execute("UPDATE pos.layaway SET goods_type = NULL, goods_id = NULL WHERE id = ?::uuid", id);
        if (goods.getIfAvailable() != null) goods.getObject().cancel(kept.get(0, String.class), kept.get(1, UUID.class));
    }

    /** @return what was agreed, or null when an offline till sold something that is not waiting any more */
    List<Line> collecting(UUID id, UUID contact, boolean offline, List<String> check) {
        var layaway = records.lock(LAYAWAY, id);
        if (!layaway.is("state", "OPEN")) {
            if (!offline) waiting(id);
            check.add(layaway.text("number") + " was not waiting any more.");
            return null;
        }
        if (!layaway.link("contactId").equals(contact)) throw Problem.invalid("These goods wait for another customer.");
        return lines(id);
    }

    static boolean agreed(List<Line> lines, Tills.SoldLine sold) {
        return lines != null && lines.stream().anyMatch(l -> l.itemId().equals(sold.itemId()) && (sold.unitId() == null || l.unitId().equals(sold.unitId())) && l.price().compareTo(sold.price()) == 0
                && PosTypes.zero(l.discount()).compareTo(PosTypes.zero(sold.discount())) == 0 && sold.quantity().compareTo(l.quantity()) <= 0);
    }

    void collected(UUID id, UUID sale) {
        letGo(id);
        records.set(LAYAWAY, id, Map.of("state", "COLLECTED", "saleId", sale), "collected");
    }

    /** The credits of this one first, so that a deposit pays for what it was given for. */
    static Comparator<Settlements.Item> ownFirst(UUID layaway) { return Comparator.comparing(i -> !i.sourceId().equals(layaway)); }

    /** Somebody in the stock room could send the kept goods away. Then the customer would find nothing. */
    @EventListener
    void moved(Goods.Done done) {
        var row = db.fetchOne("SELECT number FROM pos.layaway WHERE goods_id = ?::uuid AND state = 'OPEN' LIMIT 1", done.id());
        if (row == null) return;
        if (!done.cancelled()) throw Problem.conflict("These goods are kept at the till as " + row.get(0) + ". They leave when the customer collects them there.");
        db.execute("UPDATE pos.layaway SET goods_type = NULL, goods_id = NULL WHERE goods_id = ?::uuid", done.id());
    }

    @Configuration
    static class Types {
        @Bean
        RecordType posLayaway() {
            return new RecordType(LAYAWAY, "Kept for a customer", "Kept for customers", "pos.layaway", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.choice("state", "State", "OPEN", "Waits", "COLLECTED", "Collected", "CANCELLED", "Cancelled").asReadOnly(),
                    Field.link("contactId", "Customer", Contacts.CONTACT).asReadOnly(), Field.of("keepUntil", "Kept until", Kind.DATE).asReadOnly(), Field.of("total", "Total", Kind.MONEY).asReadOnly(), Field.of("paid", "Paid so far", Kind.MONEY).asReadOnly(),
                    Field.of("date", "Date", Kind.DATE).asReadOnly().hiddenInList(), Field.link("tillId", "Till", TILL).asReadOnly().hiddenInList(), Field.link("cashierId", "Cashier", CASHIER).asReadOnly().hiddenInList(), Field.link("saleId", "Receipt", SALE).asReadOnly().hiddenInList(),
                    Field.lines("lines", "Goods", "pos.layaway_line", Field.link("itemId", "Item", Catalogue.ITEM), Field.text("description", "Description"), Field.of("quantity", "Quantity", Kind.DECIMAL), Field.link("unitId", "Unit", Catalogue.UNIT), Field.of("price", "Price", Kind.MONEY),
                            Field.of("listPrice", "Usual price", Kind.MONEY), Field.of("discount", "Discount %", Kind.DECIMAL), Field.text("note", "Note")).asReadOnly(),
                    Field.of("note", "Note", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("taxIncluded", "Prices include tax", Kind.YES_NO).asReadOnly().hiddenInList(), Field.text("clientKey", "Till's own key").asReadOnly().hiddenInList())
                    .createdBySystem().sortedBy("-date").lockedWhen(r -> Optional.of("This is changed at the till.")).beforeArchive(r -> { if (r.is("state", "OPEN")) throw Problem.conflict("Cancel it at the till first."); })
                    .printed(r -> "Kept for you", r -> null, "tillId", "cashierId", "saleId", "taxIncluded", "clientKey", "lines.itemId", "lines.listPrice");
        }
    }
}
