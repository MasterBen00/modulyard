package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.*;

import com.modulyard.accounting.Ledger;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Settings, PINs and approvals. */
@Component
class PosRules {

    record Settings(boolean taxIncluded, BigDecimal maxDiscount, boolean returnsByManagers, String weighPrefix, String receiptNote, UUID giftItemId, Integer giftMonths, BigDecimal pointsPer, BigDecimal pointValue, boolean tips, String menu, Integer pointMonths) {}
    record Cashier(UUID id, String name, boolean manager) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final PasswordEncoder passwords;
    private final Throttle throttle;
    private final Ledger ledger;

    PosRules(DSLContext db, ObjectProvider<Records> records, PasswordEncoder passwords, Throttle throttle, Ledger ledger) {
        this.db = db;
        this.records = records;
        this.passwords = passwords;
        this.throttle = throttle;
        this.ledger = ledger;
    }

    Settings settings() {
        var found = db.resultQuery("SELECT tax_included, max_discount, returns_by_managers, weigh_prefix, receipt_note, gift_item_id, gift_months, points_per, point_value, tips, menu, point_months FROM pos.settings")
                .fetchOne(r -> new Settings(r.get(0, Boolean.class), r.get(1, BigDecimal.class), r.get(2, Boolean.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, Integer.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, Boolean.class), r.get(10, String.class), r.get(11, Integer.class)));
        return found == null ? new Settings(true, BigDecimal.TEN, true, null, null, null, null, null, null, false, "OFF", null) : found;
    }

    /** What head office decided for the shop of a till. Null, or an empty list, where it is like everywhere. */
    record Shop(UUID priceList, BigDecimal maxDiscount, Boolean returnsByManagers, String receiptNote, List<Button> buttons, List<UUID> methods, Assortment assortment) {}
    record Assortment(UUID id, String name) {}
    record Button(UUID itemId, String name) {}

    java.util.Optional<Shop> shop(UUID till) {
        return db.resultQuery("""
                SELECT r.id, r.price_list_id, r.max_discount, r.returns_by_managers, r.receipt_note, a.id, a.name
                FROM pos.till t JOIN pos.shop_rules r ON r.id = t.rules_id
                LEFT JOIN pos.assortment a ON a.id = r.assortment_id
                WHERE t.id = ?::uuid AND r.archived_at IS NULL
                """, till)
                .fetchOptional(r -> new Shop(r.get(1, UUID.class), r.get(2, BigDecimal.class), r.get(3, String.class).equals("SAME") ? null : r.get(3, String.class).equals("YES"), r.get(4, String.class),
                        db.resultQuery("SELECT b.item_id, coalesce(b.name, i.name) FROM pos.shop_button b JOIN catalogue.item i ON i.id = b.item_id WHERE b.parent_id = ?::uuid AND i.archived_at IS NULL AND i.state = 'ACTIVE' ORDER BY b.position", r.get(0, UUID.class))
                                .fetch(b -> new Button(b.get(0, UUID.class), b.get(1, String.class))),
                        db.resultQuery("SELECT method_id FROM pos.shop_method WHERE parent_id = ?::uuid ORDER BY position", r.get(0, UUID.class)).fetch(m -> m.get(0, UUID.class)),
                        r.get(5) == null ? null : new Assortment(r.get(5, UUID.class), r.get(6, String.class))));
    }

    /** The settings that count at one till. */
    Settings settings(UUID till) {
        var all = settings();
        return shop(till).map(s -> new Settings(all.taxIncluded(), s.maxDiscount() == null ? all.maxDiscount() : s.maxDiscount(), s.returnsByManagers() == null ? all.returnsByManagers() : s.returnsByManagers(), all.weighPrefix(),
                s.receiptNote() == null ? all.receiptNote() : s.receiptNote(), all.giftItemId(), all.giftMonths(), all.pointsPer(), all.pointValue(), all.tips(), all.menu(), all.pointMonths())).orElse(all);
    }

    void change(Settings s) {
        if (s.maxDiscount() == null || s.maxDiscount().signum() < 0 || s.maxDiscount().compareTo(BigDecimal.valueOf(100)) > 0) throw Problem.invalidField("maxDiscount", "Use between 0 and 100.");
        var prefix = s.weighPrefix() == null || s.weighPrefix().isBlank() ? null : s.weighPrefix().strip();
        if (prefix != null && !prefix.matches("2[0-9]")) throw Problem.invalidField("weighPrefix", "Use two digits from 20 to 29, as the scale prints them.");
        if (s.giftMonths() != null && (s.giftMonths() < 1 || s.giftMonths() > 120)) throw Problem.invalidField("giftMonths", "Use between 1 and 120 months.");
        if (s.pointMonths() != null && (s.pointMonths() < 1 || s.pointMonths() > 120)) throw Problem.invalidField("pointMonths", "Use between 1 and 120 months.");
        if (s.pointsPer() != null && s.pointsPer().signum() <= 0) throw Problem.invalidField("pointsPer", "Use an amount above zero.");
        if (s.pointValue() != null && s.pointValue().signum() <= 0) throw Problem.invalidField("pointValue", "Use an amount above zero.");
        if (s.pointsPer() != null && s.pointValue() == null) throw Problem.invalidField("pointValue", "Say what a point is worth.");
        if (s.pointsPer() != null && s.pointValue().compareTo(s.pointsPer()) >= 0) throw Problem.invalidField("pointValue", "A point would be worth more than what is spent for it.");
        var menu = s.menu() == null ? "OFF" : s.menu();
        if (!java.util.List.of("OFF", "READ", "ORDER").contains(menu)) throw Problem.invalidField("menu", "Choose one.");
        // A card is money the customer already gave, so its item has no tax and no stock.
        if (s.giftItemId() != null && db.fetchOne("SELECT 1 FROM catalogue.item WHERE id = ?::uuid AND kind <> 'GOODS' AND tax_group_id IS NULL AND archived_at IS NULL LIMIT 1", s.giftItemId()) == null) throw Problem.invalidField("giftItemId", "Choose a service without tax. The tax is paid when the card is used.");
        db.execute("""
                INSERT INTO pos.settings (company_id, tax_included, max_discount, returns_by_managers, weigh_prefix, receipt_note, gift_item_id, gift_months, points_per, point_value, tips, menu, point_months) VALUES (?::uuid, ?, ?, ?, ?, ?, ?::uuid, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET tax_included = excluded.tax_included, max_discount = excluded.max_discount, returns_by_managers = excluded.returns_by_managers, weigh_prefix = excluded.weigh_prefix, receipt_note = excluded.receipt_note,
                    gift_item_id = excluded.gift_item_id, gift_months = excluded.gift_months, points_per = excluded.points_per, point_value = excluded.point_value, tips = excluded.tips, menu = excluded.menu, point_months = excluded.point_months
                """, Actor.current().requireCompany(), s.taxIncluded(), s.maxDiscount(), s.returnsByManagers(), prefix, s.receiptNote() == null || s.receiptNote().isBlank() ? null : s.receiptNote().strip(), s.giftItemId(), s.giftMonths(), s.pointsPer(), s.pointValue(), s.tips(), menu, s.pointMonths());
        if (s.giftItemId() != null) payWith("GIFT", "Gift card", 6);
        if (s.pointsPer() != null) payWith("POINTS", "Points", 7);
        if (s.tips()) {
            var account = tipAccount();
            if (db.fetchOne("SELECT 1 FROM pos.reason WHERE account_id = ?::uuid LIMIT 1", account) == null) Actor.withModuleRights(() -> records.getObject().create(REASON, Map.of("name", "Tips to the staff", "way", "OUT", "accountId", account)));
        }
    }

    /** Tips are kept for the staff until they get them. */
    UUID tipAccount() { return Actor.withModuleRights(() -> ledger.accountOrAdd("TIPS", "2195", "Tips for the staff", "CURRENT_LIABILITY")); }

    private void payWith(String kind, String name, int place) {
        if (db.fetchOne("SELECT 1 FROM pos.method WHERE kind = ? AND archived_at IS NULL LIMIT 1", kind) == null) Actor.withModuleRights(() -> records.getObject().create(METHOD, Map.of("name", name, "kind", kind, "place", place)));
    }

    /** Stands for customers we do not know, because a delivery needs somebody. */
    UUID walkIn() {
        var known = db.fetchOne("SELECT walk_in_id FROM pos.settings WHERE walk_in_id IS NOT NULL");
        if (known != null) return known.get(0, UUID.class);
        UUID id = Actor.withModuleRights(() -> records.getObject().make(Contacts.CONTACT, Map.of("name", "Walk-in customer", "kind", "PERSON")));
        db.execute("INSERT INTO pos.settings (company_id, walk_in_id) VALUES (?::uuid, ?::uuid) ON CONFLICT (company_id) DO UPDATE SET walk_in_id = coalesce(settings.walk_in_id, excluded.walk_in_id)", Actor.current().requireCompany(), id);
        return db.fetchSingle("SELECT walk_in_id FROM pos.settings").get(0, UUID.class);
    }

    /** What most shops start with. Leaves alone what is there already. */
    void addUsual() {
        var all = records.getObject();
        if (none("till")) all.create(TILL, Map.of("name", "Till 1", "code", "T1", "accountId", ledger.accountOrAdd("TILL_1", "1005", "Cash in till 1", "BANK")));
        if (none("cashier")) all.create(CASHIER, Map.of("name", db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", Actor.current().userId()).get(0, String.class), "manager", true));
        if (none("method")) {
            var wallet = db.fetchOne("SELECT id FROM accounting.account WHERE archived_at IS NULL AND kind = 'BANK' AND name LIKE 'Mobile wallet%' LIMIT 1");
            all.create(METHOD, Map.of("name", "Cash", "kind", "CASH", "place", 1));
            all.create(METHOD, Map.of("name", "Card", "kind", "CARD", "place", 2, "askReference", true, "accountId", ledger.accountOrAdd("CARDS", "1040", "Card payments on their way", "BANK")));
            all.create(METHOD, Map.of("name", "Mobile wallet", "kind", "WALLET", "place", 3, "askReference", true, "accountId", wallet != null ? wallet.get(0, UUID.class) : ledger.accountOrAdd("WALLET", "1035", "Mobile wallet", "BANK")));
            all.create(METHOD, Map.of("name", "On account", "kind", "ACCOUNT", "place", 4));
            all.create(METHOD, Map.of("name", "Store credit", "kind", "CREDIT", "place", 5));
        }
        if (none("reason")) {
            all.create(REASON, Map.of("name", "Change from the bank", "way", "IN", "accountId", ledger.account("BANK")));
            all.create(REASON, Map.of("name", "Taken to the bank", "way", "OUT", "accountId", ledger.account("BANK")));
            all.create(REASON, Map.of("name", "Small shop expense", "way", "OUT", "accountId", ledger.accountOrAdd("SHOP_EXPENSES", "6980", "Small shop expenses", "EXPENSE")));
        }
    }

    private boolean none(String table) { return db.fetchOne("SELECT 1 FROM pos." + table + " LIMIT 1") == null; }

    void setPin(UUID cashier, String pin) {
        records.getObject().get(CASHIER, cashier);
        if (pin == null || !pin.matches("[0-9]{4,8}")) throw Problem.invalidField("pin", "Use 4 to 8 digits.");
        if (pin.chars().distinct().count() == 1 || "0123456789".contains(pin) || "9876543210".contains(pin)) throw Problem.invalidField("pin", "This is too easy to guess.");
        db.execute("INSERT INTO pos.pin (company_id, cashier_id, hash) VALUES (?::uuid, ?::uuid, ?) ON CONFLICT (company_id, cashier_id) DO UPDATE SET hash = excluded.hash", Actor.current().requireCompany(), cashier, passwords.encode(pin));
    }

    List<UUID> withPin() { return db.fetch("SELECT cashier_id FROM pos.pin").getValues(0, UUID.class); }

    Cashier cashier(UUID id) {
        var found = id == null ? null : db.resultQuery("SELECT id, name, manager FROM pos.cashier WHERE id = ?::uuid", id).fetchOne(r -> new Cashier(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class)));
        if (found == null) throw Problem.invalidField("cashierId", "Choose a cashier.");
        return found;
    }

    /** Counts tries, so nobody can go through all PINs. */
    Cashier check(UUID cashier, String pin) {
        throttle.use("till pin", Actor.current().requireCompany() + " " + cashier, 15);
        var found = cashier(cashier);
        var hash = db.fetchOne("SELECT p.hash FROM pos.pin p JOIN pos.cashier c ON c.id = p.cashier_id WHERE p.cashier_id = ?::uuid AND c.archived_at IS NULL", cashier);
        if (hash == null) throw Problem.invalidField("pin", found.name() + " has no PIN yet. Set one under Till settings.");
        if (pin == null || !passwords.matches(pin, hash.get(0, String.class))) throw Problem.invalidField("pin", "This PIN is not right.");
        throttle.giveBack("till pin", Actor.current().requireCompany() + " " + cashier);
        return found;
    }

    /** A manager typed their PIN for one sale. It can be used once, within 15 minutes. */
    UUID approve(UUID shift, UUID manager, String pin) {
        if (!check(manager, pin).manager()) throw Problem.invalidField("cashierId", "Only a manager can approve this.");
        return db.fetchSingle("INSERT INTO pos.approval (company_id, manager_id, shift_id) VALUES (?::uuid, ?::uuid, ?::uuid) RETURNING id", Actor.current().requireCompany(), manager, shift).get(0, UUID.class);
    }

    /** @return the manager, or null when this approval is not there, too old or used */
    @Transactional(propagation = Propagation.MANDATORY)
    UUID use(UUID approval, UUID shift) {
        if (approval == null) return null;
        var row = db.fetchOne("UPDATE pos.approval SET used = true WHERE id = ?::uuid AND shift_id = ?::uuid AND NOT used AND made_at > now() - interval '15 minutes' RETURNING manager_id", approval, shift);
        return row == null ? null : row.get(0, UUID.class);
    }
}
