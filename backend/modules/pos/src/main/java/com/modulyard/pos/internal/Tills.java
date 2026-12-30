package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.*;

import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.accounting.Sums;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.catalogue.Prices;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * Saves what happened at a till. A sale that was made without a connection already happened: the customer has the goods and a receipt.
 * So it is always kept, and anything unusual about it is written down for somebody to check. With a connection the till is stopped first.
 */
@Component
class Tills {

    /** @param cardCode for a gift card that is sold, made by the till so that it also works without a connection @param returnsLine the line of an earlier sale; then the quantity is below zero @param listPrice what the till showed as the usual price */
    record SoldLine(UUID itemId, UUID unitId, String description, BigDecimal quantity, BigDecimal price, BigDecimal listPrice, BigDecimal discount, UUID taxGroupId, BigDecimal taxPercent, String note, UUID returnsLine, boolean damaged, String cardCode, UUID tableLine, List<String> lots) {}
    record Paid(UUID methodId, BigDecimal amount, BigDecimal received, String reference) {}
    /**
     * @param key made by the till, so sending it twice saves it once
     * @param coupon a discount code. Its percent is part of the discount of every line already
     * @param sequence counts the receipts of this shift
     * @param taxIncluded and roundTo what the till worked with, as the settings may have changed while it had no connection
     */
    record Sold(UUID key, UUID shiftId, int sequence, UUID cashierId, UUID contactId, OffsetDateTime soldAt, boolean offline, UUID approvalId, String note, boolean taxIncluded, BigDecimal roundTo, List<SoldLine> lines, List<Paid> payments, BigDecimal total, String coupon, BigDecimal tip, UUID guestOrderId, UUID layawayId, UUID assortmentId) {}
    record Saved(UUID id, String number, boolean again) {}
    record ReturnLine(UUID id, UUID itemId, UUID unitId, String description, BigDecimal quantity, BigDecimal left, BigDecimal price, BigDecimal discount, UUID taxGroupId, BigDecimal taxPercent, BigDecimal amount, List<String> lots) {}
    record Payment(String name, BigDecimal amount, BigDecimal received, BigDecimal change, String reference) {}
    record Receipt(UUID id, String number, OffsetDateTime soldAt, String cashier, UUID contactId, String contact, String email, boolean taxIncluded, BigDecimal net, BigDecimal tax, BigDecimal rounding, BigDecimal total, BigDecimal tip, List<ReturnLine> lines, List<Payment> payments,
                   String sourceTill, String sourceBranch, boolean crossStore) {}

    private final DSLContext db;
    private final Records records;
    private final Ledger ledger;
    private final Settlements settlements;
    private final ItemAccounts accounts;
    private final ItemLookup items;
    private final Prices prices;
    private final ContactLookup contacts;
    private final Company.Current companies;
    private final PosRules rules;
    private final Shifts shifts;
    private final SaleGoods goods;
    private final Rewards rewards;
    private final Restaurant restaurant;
    private final Layaways layaways;
    private final CardPayments readers;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.catalogue.SaleGuard> guards;

    Tills(DSLContext db, Records records, Ledger ledger, Settlements settlements, ItemAccounts accounts, ItemLookup items, Prices prices, ContactLookup contacts, Company.Current companies, PosRules rules, Shifts shifts, SaleGoods goods, CardPayments readers, Rewards rewards, Restaurant restaurant, Layaways layaways, org.springframework.context.ApplicationEventPublisher events, org.springframework.beans.factory.ObjectProvider<com.modulyard.catalogue.SaleGuard> guards) {
        this.guards = guards;
        this.readers = readers;
        this.events = events;
        this.restaurant = restaurant;
        this.layaways = layaways;
        this.rewards = rewards;
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.accounts = accounts;
        this.items = items;
        this.prices = prices;
        this.contacts = contacts;
        this.companies = companies;
        this.rules = rules;
        this.shifts = shifts;
        this.goods = goods;
    }

    private Saved known(Sold sold) {
        var row = db.fetchOne("SELECT id, number, total FROM pos.sale WHERE client_key = ?", sold.key().toString());
        if (row == null) return null;
        if (sold.total() == null || row.get(2, BigDecimal.class).compareTo(sold.total()) != 0) throw Problem.conflict("Another sale was saved with this key.");
        return new Saved(row.get(0, UUID.class), row.get(1, String.class), true);
    }

    Saved sell(Sold sold) {
        if (sold.key() == null || sold.lines() == null || sold.lines().isEmpty() || sold.lines().size() > 500) throw Problem.invalid("A sale needs items.");
        var again = known(sold);
        if (again != null) return again;
        // One sale of a till at a time. The same one sent twice at once is found by the second.
        var shift = records.lock(SHIFT, sold.shiftId());
        again = known(sold);
        if (again != null) return again;

        var company = companies.get();
        int decimals = Company.decimals(company.currencyCode());
        var cashier = rules.cashier(sold.cashierId());
        var till = records.get(TILL, shift.link("tillId"));
        var settings = rules.settings(till.id());
        var shop = rules.shop(till.id()).orElse(null);
        var soldAt = Shifts.within(sold.soldAt(), shift);
        var date = shifts.openDay(soldAt);
        var check = new ArrayList<String>();
        var assortment = shop == null ? null : shop.assortment();
        var release = assortment == null ? null : assortment.id();
        var soldItems = sold.lines().stream().filter(l -> l.returnsLine() == null && l.itemId() != null).map(SoldLine::itemId).distinct().toArray(UUID[]::new);
        if (release != null && sold.layawayId() == null && db.fetchOne("""
                SELECT 1 FROM catalogue.item WHERE id = ANY(?::uuid[]) AND NOT pos.in_assortment(?::uuid, id, variant_of_id) LIMIT 1
                """, (Object) soldItems, release) != null) {
            if (!sold.offline()) throw Problem.conflict("Some items are outside this shop’s current assortment. Get the latest items and check the bill.");
            check.add("The till sold items outside this shop’s current assortment.");
        } else if (sold.offline() && soldItems.length > 0 && !java.util.Objects.equals(release, sold.assortmentId())) {
            check.add("The till used an older shop assortment.");
        }
        var wanted = new HashMap<UUID, BigDecimal>();
        for (var l : sold.lines()) if (l.returnsLine() == null && l.itemId() != null && l.quantity() != null) wanted.merge(l.itemId(), l.quantity().multiply(holds(l)), BigDecimal::add);
        var refused = com.modulyard.catalogue.SaleGuard.ask(guards, wanted, com.modulyard.catalogue.SaleGuard.Where.TILL);
        if (!refused.isEmpty() && !sold.offline()) throw Problem.conflict(String.join(" ", refused.values()));
        // The customer left with it while the till had no connection.
        check.addAll(refused.values());
        if (sold.soldAt() != null && Duration.between(soldAt, sold.soldAt()).abs().toMinutes() > 10) check.add("The clock of the till was wrong.");
        boolean late = shift.is("state", "CLOSED");
        if (late && !sold.offline()) throw Problem.conflict("This shift is closed. Open the till again.");
        if (sold.sequence() < 1 || sold.sequence() > 999_999) throw Problem.invalid("This receipt number is not possible.");
        var number = shift.text("name") + "-" + String.format("%04d", sold.sequence());
        var customer = sold.contactId() == null ? null : contacts.get(sold.contactId());

        // What came back has to be on one earlier receipt, at the price that was paid.
        UUID original = null;
        boolean crossStore = false;
        boolean included = sold.taxIncluded();
        var steps = db.fetchOne("SELECT round_to FROM accounting.settings");
        var step = steps == null ? null : steps.get(0, BigDecimal.class);
        var back = sold.lines().stream().filter(l -> l.returnsLine() != null).toList();
        boolean changed = (back.size() != sold.lines().size() && included != settings.taxIncluded())
                || PosTypes.zero(step).compareTo(PosTypes.zero(sold.roundTo())) != 0;
        if (changed && !sold.offline()) throw Problem.conflict("The till settings changed. Reload the till, then try again.");
        if (changed) check.add("The till still used the old settings for tax or rounding.");
        if (sold.roundTo() != null && sold.roundTo().signum() <= 0) throw Problem.invalid("This rounding is not possible.");
        if (!back.isEmpty()) {
            var found = db.fetch("""
                    SELECT DISTINCT l.parent_id, s.tax_included, t.id, t.branch_id
                    FROM pos.sale_line l JOIN pos.sale s ON s.id = l.parent_id JOIN pos.till t ON t.id = s.till_id
                    WHERE l.id = ANY(?::uuid[])
                    """, (Object) back.stream().map(SoldLine::returnsLine).toArray(UUID[]::new));
            if (found.size() != 1) throw Problem.invalid("Take back the items of one receipt at a time.");
            original = found.getFirst().get(0, UUID.class);
            included = found.getFirst().get(1, Boolean.class);
            crossStore = otherStore(found.getFirst().get(2, UUID.class), found.getFirst().get(3, UUID.class), till);
            if (included != sold.taxIncluded() && back.size() < sold.lines().size()) throw Problem.invalid("Prices were with or without tax then, and it is the other way round now. Make the return and the new sale separately.");
            // Two tills taking back the same thing wait for each other here.
            db.execute("SELECT 1 FROM pos.sale_line WHERE parent_id = ?::uuid ORDER BY id FOR UPDATE", original);
        }

        var agreed = sold.layawayId() == null ? null : layaways.collecting(sold.layawayId(), sold.contactId(), sold.offline(), check);
        Rewards.Used coupon = null;
        if (sold.coupon() != null && !sold.coupon().isBlank()) {
            var before = BigDecimal.ZERO;
            for (var l : sold.lines()) if (l.returnsLine() == null && l.cardCode() == null && l.quantity() != null && l.price() != null) before = before.add(l.quantity().multiply(l.price()));
            coupon = rewards.use(sold.coupon(), sold.contactId(), date, before);
            var problem = coupon == null ? "There is no discount code " + sold.coupon() + "." : coupon.problem();
            if (problem != null && !sold.offline()) throw Problem.invalid(problem);
            if (problem != null) check.add(problem);
        }
        // What a cashier took off beside the code.
        var withCode = coupon == null ? BigDecimal.ONE : BigDecimal.valueOf(100).subtract(coupon.percent()).movePointLeft(2);
        var cards = new ArrayList<SoldLine>();
        var cardMoney = BigDecimal.ZERO;
        boolean needsManager = false;
        var returning = new HashMap<UUID, BigDecimal>();
        var lines = new ArrayList<Map<String, Object>>();
        var net = BigDecimal.ZERO.setScale(decimals);
        var tax = net;
        var perAccount = new LinkedHashMap<UUID, BigDecimal>();
        var taxes = new LinkedHashMap<List<Object>, Ledger.Tax>();
        boolean moves = false;
        for (var l : sold.lines()) {
            if (l.quantity() == null || l.quantity().signum() == 0 || l.price() == null || l.price().signum() < 0) throw Problem.invalid("Every item needs a quantity and a price.");
            if ((l.returnsLine() != null) != (l.quantity().signum() < 0)) throw Problem.invalid("Only items from an earlier receipt can come back.");
            if (l.discount() != null && (l.discount().signum() < 0 || l.discount().compareTo(BigDecimal.valueOf(100)) > 0)) throw Problem.invalid("A discount is between 0 and 100%.");
            var item = items.get(l.itemId());
            UUID unit = l.unitId() == null ? item.unit() : l.unitId();
            var card = l.returnsLine() == null ? l.cardCode() == null || l.cardCode().isBlank() ? null : Rewards.tidy(l.cardCode())
                    : db.fetchSingle("SELECT (SELECT card_code FROM pos.sale_line WHERE id = ?::uuid)", l.returnsLine()).get(0, String.class);
            if (l.returnsLine() == null && (card != null) != item.id().equals(settings.giftItemId())) {
                if (!sold.offline() || card == null) throw Problem.conflict("The till settings for gift cards changed. Reload the till, then try again.");
                check.add("The till still used the old settings for gift cards.");
            }
            if (card != null) {
                if (l.quantity().abs().compareTo(BigDecimal.ONE) != 0 || l.price().signum() <= 0 || PosTypes.zero(l.discount()).signum() != 0 || PosTypes.zero(l.taxPercent()).signum() != 0) throw Problem.invalid("A gift card is sold one by one, for what it is worth, and without tax.");
                if (!card.matches("[A-Z0-9-]{8,30}")) throw Problem.invalid("This is not a code for a gift card.");
                cards.add(new SoldLine(l.itemId(), l.unitId(), null, l.quantity(), l.price(), null, null, null, null, null, l.returnsLine(), false, card, null, null));
                cardMoney = cardMoney.add(l.price().multiply(l.quantity()));
            }
            boolean known = true;
            try {
                items.pack(item, unit);
            } catch (Problem gone) {
                if (!sold.offline() && l.returnsLine() == null) throw gone;
                known = false;
                if (l.returnsLine() == null) check.add(item.name() + " does not come in the unit it was sold in any more.");
            }
            if (l.returnsLine() != null) {
                sameAsSold(l, item, returning.merge(l.returnsLine(), l.quantity().negate(), BigDecimal::add));
                needsManager |= settings.returnsByManagers();
            } else if (card == null && !Layaways.agreed(agreed, l)) {
                var off = l.discount() == null ? BigDecimal.ONE : BigDecimal.valueOf(100).subtract(l.discount()).movePointLeft(2);
                var charged = l.price().multiply(off).divide(withCode, 8, java.math.RoundingMode.HALF_UP);
                var least = BigDecimal.valueOf(100).subtract(settings.maxDiscount()).movePointLeft(2);
                BigDecimal usual = null;
                if (known) try {
                    usual = prices.find(new Prices.Ask(item.id(), unit, l.quantity(), sold.contactId(), null, date, shop == null ? null : shop.priceList())).amount();
                } catch (Problem none) {
                    // An item without a price: the cashier typed one.
                }
                if (l.listPrice() != null && charged.compareTo(l.listPrice().multiply(least)) < 0) needsManager = true;
                else if (usual != null && charged.compareTo(usual.multiply(least)) < 0) check.add(item.name() + " was sold for " + company.money(charged) + ", and its price is " + company.money(usual) + ".");
                var percent = l.taxGroupId() == null ? null : items.taxPercent(l.taxGroupId(), date).orElse(null);
                if (!java.util.Objects.equals(l.taxGroupId(), item.taxGroup()) || PosTypes.zero(percent).compareTo(PosTypes.zero(l.taxPercent())) != 0) check.add("The till used another tax for " + item.name() + ".");
            }
            var sums = Sums.line(l.quantity(), l.price(), l.discount(), l.taxPercent(), included, decimals);
            net = net.add(sums.net());
            tax = tax.add(sums.tax());
            perAccount.merge(card != null ? giftAccount() : accounts.sales(item), sums.net(), BigDecimal::add);
            if (l.taxGroupId() != null) taxes.merge(List.of(l.taxGroupId(), PosTypes.zero(l.taxPercent()).stripTrailingZeros()), new Ledger.Tax("SALES", l.taxGroupId(), PosTypes.zero(l.taxPercent()), sums.net(), sums.tax(), true),
                    (a, b) -> new Ledger.Tax(a.side(), a.group(), a.percent(), a.base().add(b.base()), a.tax().add(b.tax()), true));
            moves |= goods.counted(item.id());
            var lots = List.<String>of();
            try {
                lots = goods.lots(item, unit, l.quantity(), l.lots(), l.returnsLine(), till.link("warehouseId"));
            } catch (Problem p) {
                // The customer has it already.
                if (!sold.offline()) throw p;
                check.add(p.getMessage());
            }
            var line = new HashMap<String, Object>();
            line.put("itemId", item.id());
            line.put("description", l.description() == null || l.description().isBlank() ? item.name() : l.description().strip());
            line.put("quantity", l.quantity());
            line.put("unitId", unit);
            line.put("price", l.price());
            line.put("listPrice", l.listPrice());
            line.put("discount", l.discount() == null || l.discount().signum() == 0 ? null : l.discount());
            line.put("taxGroupId", l.taxGroupId());
            line.put("taxPercent", l.taxPercent());
            line.put("tax", sums.tax());
            line.put("amount", sums.shown());
            line.put("note", l.note());
            line.put("returnsLine", l.returnsLine() == null ? null : l.returnsLine().toString());
            line.put("cardCode", card);
            line.put("damaged", l.damaged());
            line.put("moved", false);
            line.put("lots", lots.isEmpty() ? null : lots);
            lines.add(line);
        }
        var rounding = Sums.rounding(net.add(tax), sold.roundTo());
        var total = net.add(tax).add(rounding);
        if (sold.total() == null || total.compareTo(sold.total()) != 0) throw Problem.invalid("The till worked out another total: " + sold.total() + " instead of " + total.toPlainString() + ". Update the items on the till, then try again.");

        var tip = PosTypes.zero(sold.tip());
        if (tip.signum() < 0 || tip.stripTrailingZeros().scale() > decimals || tip.signum() > 0 && total.signum() <= 0) throw Problem.invalid("This tip is not possible.");
        restaurant.pay(sold, check);

        // ---- how it was paid
        var payments = new ArrayList<Map<String, Object>>();
        var books = new ArrayList<Ledger.Line>();
        BigDecimal paid = BigDecimal.ZERO, onAccount = BigDecimal.ZERO, fromCredit = BigDecimal.ZERO, inPoints = BigDecimal.ZERO;
        var onReader = new LinkedHashMap<UUID, BigDecimal>();
        var paidByCard = new LinkedHashMap<Rewards.Card, BigDecimal>();
        for (var p : sold.payments() == null ? List.<Paid>of() : sold.payments()) {
            if (p.amount() == null || p.amount().signum() == 0) continue;
            if (p.amount().signum() != total.signum() || p.amount().stripTrailingZeros().scale() > decimals) throw Problem.invalid("A payment has an amount that is not possible.");
            var method = records.get(METHOD, p.methodId());
            // Somebody already paid, so the sale counts, and head office sees it.
            if (shop != null && !shop.methods().isEmpty() && !shop.methods().contains(method.id())) check.add("This shop does not take " + method.text("name") + ".");
            paid = paid.add(p.amount());
            switch (method.text("kind")) {
                case "CASH" -> books.add(Ledger.Line.of(till.link("accountId"), p.amount()));
                case "ACCOUNT" -> onAccount = onAccount.add(p.amount());
                case "CREDIT" -> fromCredit = fromCredit.add(p.amount());
                case "GIFT" -> {
                    var card = rewards.card(p.reference(), date);
                    var all = paidByCard.merge(card, p.amount(), BigDecimal::add);
                    if (all.compareTo(card.balance()) > 0) {
                        if (!sold.offline()) throw Problem.invalid("This gift card has " + company.money(card.balance()) + " left.");
                        check.add("The gift card " + card.code() + " had only " + company.money(card.balance()) + " left.");
                    }
                    books.add(Ledger.Line.of(method.link("accountId"), p.amount()).about(card.code(), null));
                }
                case "POINTS" -> {
                    inPoints = inPoints.add(p.amount());
                    books.add(Ledger.Line.of(method.link("accountId"), p.amount()));
                }
                default -> {
                    if (method.is("kind", "CARD")) try {
                        var known = p.amount().signum() > 0 ? readers.forSale(p.reference(), p.amount()) : readers.forReturn(p.reference(), original, p.amount().negate());
                        if (known != null && onReader.put(known, p.amount()) != null) throw Problem.invalid("The same card payment is there twice.");
                    } catch (Problem no) {
                        if (!sold.offline()) throw no;
                        check.add(no.getMessage());
                    }
                    books.add(Ledger.Line.of(method.link("accountId"), p.amount()).about(p.reference(), null));
                }
            }
            var row = new HashMap<String, Object>(Map.of("methodId", method.id(), "amount", p.amount()));
            row.put("reference", p.reference());
            if (method.is("kind", "CASH") && p.received() != null && p.received().compareTo(p.amount()) >= 0 && p.amount().signum() > 0) {
                row.put("received", p.received());
                row.put("change", p.received().subtract(p.amount()));
            }
            payments.add(row);
        }
        if (paid.compareTo(total.add(tip)) != 0) throw Problem.invalid("The payments add up to " + company.money(paid) + ", and the total is " + company.money(total.add(tip)) + ".");
        var owed = onAccount.add(fromCredit);
        if (owed.signum() != 0) {
            if (customer == null) throw Problem.invalid("Choose the customer first.");
            if (fromCredit.signum() > 0) {
                db.execute("SELECT pg_advisory_xact_lock(hashtextextended('sales credit ' || ?::text, 0))", customer.id());
                var free = db.fetchSingle("SELECT coalesce(sum(balance), 0) FROM accounting.open_item WHERE side = 'CUSTOMER' AND NOT owed AND contact_id = ?::uuid", customer.id()).get(0, BigDecimal.class).subtract(layaways.kept(customer.id(), agreed == null ? null : sold.layawayId()));
                if (fromCredit.compareTo(free) > 0) throw Problem.invalid("The customer has " + company.money(free.max(BigDecimal.ZERO)) + " of store credit.");
            }
            if (onAccount.signum() > 0) {
                db.execute("SELECT pg_advisory_xact_lock(hashtextextended('sales credit ' || ?::text, 0))", customer.id());
                var standing = settlements.customer(customer.id(), date);
                String problem = customer.blocked() ? customer.name() + " is blocked. " + (customer.blockReason() == null ? "" : customer.blockReason())
                        : customer.creditLimit() != null && standing.owed().add(onAccount).compareTo(customer.creditLimit()) > 0 ? "They would owe " + company.money(standing.owed().add(onAccount)) + ", and their limit is " + company.money(customer.creditLimit()) + "." : null;
                if (problem != null && sold.offline()) check.add(problem);
                else if (problem != null && !manager(cashier, sold)) throw Problem.invalid(problem + " A manager can allow it.");
                else needsManager |= problem != null;
            }
            books.add(Ledger.Line.of(ledger.account("RECEIVABLE"), owed).contact(customer.id(), date.plusDays(onAccount.signum() > 0 && customer.paymentDays() != null ? customer.paymentDays() : 0)));
        }

        int used = 0;
        if (inPoints.signum() != 0) {
            if (customer == null) throw Problem.invalid("Choose the customer first.");
            db.execute("SELECT pg_advisory_xact_lock(hashtextextended('pos points ' || ?::text, 0))", customer.id());
            used = rewards.cost(inPoints);
            int has = rewards.points(customer.id());
            if (used > has && !sold.offline()) throw Problem.invalid(customer.name() + " has " + has + " points, and this takes " + used + ".");
            if (used > has) check.add(customer.name() + " had only " + has + " points.");
        }
        UUID approvedBy = null;
        if (crossStore || (needsManager && !cashier.manager())) {
            approvedBy = rules.use(sold.approvalId(), shift.id());
            if (approvedBy == null && crossStore) throw Problem.notAllowed("A manager must approve a return from another store.");
            if (approvedBy == null && !sold.offline()) throw Problem.notAllowed("A manager must approve this first.");
            if (approvedBy == null) check.add("No manager approved the discount or return.");
        }

        var values = new HashMap<String, Object>();
        values.put("clientKey", sold.key().toString());
        values.put("number", number);
        values.put("shiftId", shift.id());
        values.put("tillId", till.id());
        values.put("cashierId", cashier.id());
        values.put("contactId", sold.contactId());
        values.put("soldAt", soldAt);
        values.put("date", date);
        values.put("offline", sold.offline());
        values.put("returnOfId", original);
        values.put("couponId", coupon == null ? null : coupon.id());
        values.put("sharedCode", coupon == null || coupon.id() != null ? null : Rewards.tidy(sold.coupon()));
        values.put("approvedById", approvedBy);
        values.put("taxIncluded", included);
        values.put("net", net);
        values.put("tax", tax);
        values.put("rounding", rounding);
        values.put("total", total);
        values.put("tip", tip.signum() == 0 ? null : tip);
        values.put("guestOrder", sold.guestOrderId() == null ? null : sold.guestOrderId().toString());
        values.put("goods", moves ? "WAITING" : "NONE");
        values.put("toCheck", check.isEmpty() ? null : String.join(" ", check));
        values.put("note", sold.note() == null || sold.note().isBlank() ? null : sold.note().strip());
        values.put("lines", lines);
        values.put("payments", payments);
        if (db.fetchOne("SELECT 1 FROM pos.sale WHERE number = ? LIMIT 1", number) != null) throw Problem.conflict("Receipt " + number + " exists already. Close this shift and open the till again.");
        UUID id = Actor.withModuleRights(() -> records.make(SALE, values));

        onReader.forEach((payment, amount) -> {
            if (amount.signum() > 0) readers.sold(payment, id);
            else readers.giveBack(payment, amount.negate(), id, shift.id());
        });
        for (var c : cards) {
            if (c.returnsLine() == null) rewards.sellCard(id, date, c.cardCode(), c.price(), sold.contactId());
            else rewards.takeCardBack(id, date, c.cardCode());
        }
        // Without a connection somebody may have used the card elsewhere. Then only what was left can go.
        for (var p : paidByCard.entrySet()) rewards.changeCard(p.getKey(), id, date, p.getValue().min(p.getKey().balance()).negate());
        if (customer != null) rewards.points(customer.id(), id, original, date, total.subtract(cardMoney).subtract(inPoints), used);
        perAccount.forEach((account, amount) -> books.add(Ledger.Line.of(account, amount.negate())));
        if (tax.signum() != 0) books.add(Ledger.Line.of(ledger.account("TAX_OUT"), tax.negate()));
        if (rounding.signum() != 0) books.add(Ledger.Line.of(ledger.account("ROUNDING"), rounding.negate()));
        // It belongs to the staff, so it is owed to them and no income.
        if (tip.signum() != 0) books.add(Ledger.Line.of(rules.tipAccount(), tip.negate()));
        ledger.post(new Ledger.Posting(date, "SALES", "Receipt " + number + (customer == null ? "" : ", " + customer.name()), new Ledger.Source(SALE, id, number), books, List.copyOf(taxes.values())));
        if (owed.signum() != 0) settle(id, original, fromCredit, company, sold.layawayId());
        if (agreed != null) layaways.collected(sold.layawayId(), id);
        tellPaid(original == null ? id : original);
        if (late) {
            records.set(SHIFT, shift.id(), Map.of("late", ((Number) shift.get("late")).intValue() + 1), "a sale arrived after closing");
            shifts.compare(shift.id());
        }
        return new Saved(id, number, false);
    }

    /** How many of the item are in one of what was sold. */
    private BigDecimal holds(SoldLine l) {
        try {
            return items.pack(items.get(l.itemId()), l.unitId()).quantity();
        } catch (Problem gone) {
            return BigDecimal.ONE;
        }
    }
    private boolean manager(PosRules.Cashier cashier, Sold sold) {
        return cashier.manager() || sold.approvalId() != null;
    }

    /** What the customer has now from their first receipt, less what came back. A receipt that is still owed says nothing yet. */
    private void tellPaid(UUID first) {
        var sale = db.fetchSingle("SELECT contact_id, number, date FROM pos.sale WHERE id = ?::uuid", first);
        if (sale.get(0) == null) return;
        var open = settlements.of(first);
        var lines = open != null && open.owed() && open.left().signum() > 0 ? List.<com.modulyard.catalogue.ItemsPaid.Line>of() : db.fetch("""
                SELECT s.item_id, sum(s.quantity) FROM pos.sale_line s WHERE s.parent_id = ?::uuid AND s.quantity > 0 OR s.returns_id IN (SELECT id FROM pos.sale_line WHERE parent_id = ?::uuid) GROUP BY s.item_id HAVING sum(s.quantity) > 0""", first, first)
                .map(r -> new com.modulyard.catalogue.ItemsPaid.Line(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
        events.publishEvent(new com.modulyard.catalogue.ItemsPaid(sale.get(0, UUID.class), SALE, first, sale.get(1, String.class), sale.get(2, java.time.LocalDate.class), lines));
    }

    private UUID giftAccount() { return rewards.giftAccount(); }

    private static boolean otherStore(UUID sourceTill, UUID sourceBranch, Rec destination) {
        return !sourceTill.equals(destination.id()) && (sourceBranch == null || !sourceBranch.equals(destination.link("branchId")));
    }

    private void sameAsSold(SoldLine l, ItemLookup.Info item, BigDecimal returning) {
        var first = db.fetchSingle("""
                SELECT s.item_id, s.unit_id, s.price, coalesce(s.discount, 0), s.tax_group_id, coalesce(s.tax_percent, 0), s.quantity + coalesce((SELECT sum(b.quantity) FROM pos.sale_line b WHERE b.returns_id = s.id), 0)
                  FROM pos.sale_line s WHERE s.id = ?::uuid""", l.returnsLine());
        if (!first.get(0).equals(item.id()) || l.unitId() != null && !l.unitId().equals(first.get(1)) || first.get(2, BigDecimal.class).compareTo(l.price()) != 0 || first.get(3, BigDecimal.class).compareTo(PosTypes.zero(l.discount())) != 0
                || !java.util.Objects.equals(first.get(4), l.taxGroupId()) || first.get(5, BigDecimal.class).compareTo(PosTypes.zero(l.taxPercent())) != 0) throw Problem.invalid(item.name() + " can only come back at the price that was paid.");
        if (returning.compareTo(first.get(6, BigDecimal.class)) > 0) throw Problem.conflict(first.get(6, BigDecimal.class).signum() == 0 ? item.name() + " came back already." : "Only " + companies.get().number(first.get(6, BigDecimal.class)) + " of " + item.name() + " can still come back.");
    }

    /** Uses up store credit, or lowers what the customer still owes for the first receipt. */
    private void settle(UUID sale, UUID original, BigDecimal fromCredit, Company company, UUID layaway) {
        var own = settlements.of(sale);
        if (own == null) return;
        if (own.owed()) {
            var left = fromCredit;
            for (var credit : settlements.opposite(own).stream().sorted(Layaways.ownFirst(layaway)).toList()) {
                if (left.signum() <= 0) break;
                var part = left.min(credit.balance());
                settlements.settle(own.id(), credit.id(), part, own.date(), true);
                left = left.subtract(part);
            }
            if (left.signum() > 0) throw Problem.invalid("The customer has " + company.money(fromCredit.subtract(left)) + " of store credit.");
        } else if (original != null) {
            var debt = settlements.of(original);
            if (debt != null && debt.owed() && debt.balance().signum() > 0 && debt.contact().equals(own.contact())) settlements.settle(debt.id(), own.id(), debt.balance().min(own.balance()), own.date(), true);
        }
    }

    Receipt receipt(UUID id) {
        return receipt(id, null);
    }

    Receipt receipt(UUID id, Rec destination) {
        var s = db.fetchOne("""
                SELECT s.number, s.sold_at, k.name, s.contact_id, c.name, c.email, s.tax_included, s.net, s.tax, s.rounding, s.total, s.tip,
                       t.name, b.name, t.id, t.branch_id
                FROM pos.sale s JOIN pos.cashier k ON k.id = s.cashier_id JOIN pos.till t ON t.id = s.till_id
                LEFT JOIN platform.branch b ON b.id = t.branch_id LEFT JOIN contacts.contact c ON c.id = s.contact_id
                WHERE s.id = ?::uuid
                """, id);
        if (s == null) throw Problem.notFound();
        var lines = db.resultQuery("""
                SELECT l.id, l.item_id, l.unit_id, l.description, l.quantity, greatest(l.quantity + coalesce((SELECT sum(b.quantity) FROM pos.sale_line b WHERE b.returns_id = l.id), 0), 0), l.price, l.discount, l.tax_group_id, l.tax_percent, l.amount,
                       ARRAY(SELECT x FROM unnest(l.lots) x EXCEPT SELECT unnest(b.lots) FROM pos.sale_line b WHERE b.returns_id = l.id AND EXISTS (SELECT 1 FROM unnest(l.lots) OFFSET 1))
                  FROM pos.sale_line l WHERE l.parent_id = ?::uuid ORDER BY l.position""", id).fetch(r -> new ReturnLine(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class),
                r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, UUID.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), List.of(r.get(11, String[].class))));
        var payments = db.resultQuery("SELECT m.name, p.amount, p.received, p.change, p.reference FROM pos.payment p JOIN pos.method m ON m.id = p.method_id WHERE p.parent_id = ?::uuid ORDER BY p.position", id)
                .fetch(r -> new Payment(r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, String.class)));
        return new Receipt(id, s.get(0, String.class), s.get(1, OffsetDateTime.class), s.get(2, String.class), s.get(3, UUID.class), s.get(4, String.class), s.get(5, String.class), s.get(6, Boolean.class), s.get(7, BigDecimal.class), s.get(8, BigDecimal.class), s.get(9, BigDecimal.class),
                s.get(10, BigDecimal.class), s.get(11, BigDecimal.class), lines, payments, s.get(12, String.class), s.get(13, String.class),
                destination != null && otherStore(s.get(14, UUID.class), s.get(15, UUID.class), destination));
    }

    /** A receipt as plain text, for an email. */
    String text(Receipt r) {
        var c = companies.get();
        var t = new StringBuilder(c.name()).append('\n');
        if (c.printDetails() != null && !c.printDetails().isBlank()) t.append(c.printDetails()).append('\n');
        t.append("\n").append(r.total().signum() < 0 ? "Return receipt " : "Receipt ").append(r.number()).append("\n").append(c.moment(r.soldAt())).append("\n\n");
        for (var l : r.lines()) t.append(c.number(l.quantity())).append(" x ").append(l.description()).append(l.lots().isEmpty() ? "" : " (" + String.join(", ", l.lots()) + ")").append(l.discount() == null ? "" : ", less " + c.number(l.discount()) + "%").append(": ").append(c.money(l.amount())).append('\n');
        t.append('\n');
        if (r.tax().signum() != 0) t.append(r.taxIncluded() ? "Tax in the prices: " : "Tax: ").append(c.money(r.tax())).append('\n');
        if (r.rounding().signum() != 0) t.append("Rounding: ").append(c.money(r.rounding())).append('\n');
        t.append("Total: ").append(c.currencyCode()).append(' ').append(c.money(r.total())).append("\n");
        if (r.tip() != null) t.append("Tip: ").append(c.money(r.tip())).append('\n');
        t.append('\n');
        for (var p : r.payments()) t.append(p.name()).append(": ").append(c.money(p.amount())).append('\n');
        var note = rules.settings(db.fetchSingle("SELECT (SELECT s.till_id FROM pos.sale s WHERE s.id = ?::uuid)", r.id()).get(0, UUID.class)).receiptNote();
        return note == null ? t.toString() : t.append('\n').append(note).append('\n').toString();
    }
}
