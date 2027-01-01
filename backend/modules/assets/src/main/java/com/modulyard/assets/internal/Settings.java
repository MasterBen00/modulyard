package com.modulyard.assets.internal;

import com.modulyard.accounting.Ledger;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** How assets work in this company, and the accounts they use. Without a saved row the usual values count. */
@Component
class Settings {

    /** @param alertUserId hears about each new breakdown; @param repairsAccountId where the cost of parts from stock goes */
    record Values(BigDecimal hourlyRate, UUID alertUserId, boolean autoDepreciation, UUID repairsAccountId) {}
    /** The same with names, for the screen. */
    record View(BigDecimal hourlyRate, UUID alertUserId, String alertUser, boolean autoDepreciation, UUID repairsAccountId, String repairsAccount) {}
    record Accounts(UUID asset, UUID depreciation, UUID expense) {}

    private final DSLContext db;
    private final Ledger ledger;
    private final ObjectProvider<Records> records;

    Settings(DSLContext db, Ledger ledger, ObjectProvider<Records> records) {
        this.db = db;
        this.ledger = ledger;
        this.records = records;
    }

    Values get() {
        var row = db.fetchOne("SELECT hourly_rate, alert_user_id, auto_depreciation, repairs_account_id FROM assets.settings");
        return row == null ? new Values(null, null, true, null) : new Values(row.get(0, BigDecimal.class), row.get(1, UUID.class), row.get(2, Boolean.class), row.get(3, UUID.class));
    }

    View view() {
        var v = get();
        var names = db.fetchSingle("SELECT (SELECT name FROM platform.app_user WHERE id = ?::uuid), (SELECT code || ' ' || name FROM accounting.account WHERE id = ?::uuid)", v.alertUserId(), v.repairsAccountId());
        return new View(v.hourlyRate(), v.alertUserId(), names.get(0, String.class), v.autoDepreciation(), v.repairsAccountId(), names.get(1, String.class));
    }

    void save(Values v) {
        if (v.hourlyRate() != null && v.hourlyRate().signum() < 0) throw Problem.invalidField("hourlyRate", "This cannot be below zero.");
        if (v.alertUserId() != null && db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", v.alertUserId()) == null) throw Problem.invalidField("alertUserId", "Choose one from the list.");
        if (v.repairsAccountId() != null && !java.util.Arrays.asList("EXPENSE", "COST_OF_SALES").contains(kind(v.repairsAccountId()))) throw Problem.invalidField("repairsAccountId", "Choose an account for costs.");
        db.execute("""
                INSERT INTO assets.settings (company_id, hourly_rate, alert_user_id, auto_depreciation, repairs_account_id) VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid)
                ON CONFLICT (company_id) DO UPDATE SET hourly_rate = excluded.hourly_rate, alert_user_id = excluded.alert_user_id, auto_depreciation = excluded.auto_depreciation, repairs_account_id = excluded.repairs_account_id""",
                Actor.current().requireCompany(), v.hourlyRate(), v.alertUserId(), v.autoDepreciation(), v.repairsAccountId());
    }

    /** The kind of an account, or null when it is not there. */
    String kind(UUID account) {
        var row = account == null ? null : db.fetchOne("SELECT kind FROM accounting.account WHERE id = ?::uuid AND archived_at IS NULL", account);
        return row == null ? null : row.get(0, String.class);
    }

    /** The account with this code when the company's chart has it, otherwise one of our own. */
    private UUID usual(String code, String kind, String role, String name) {
        var row = db.fetchOne("SELECT id FROM accounting.account WHERE code = ? AND kind = ? AND archived_at IS NULL", code, kind);
        return row != null ? row.get(0, UUID.class) : ledger.accountOrAdd(role, code, name, kind);
    }

    /** What the category says, and the usual accounts for what it leaves empty. */
    Accounts accounts(UUID category) {
        var row = db.fetchSingle("SELECT asset_account_id, depreciation_account_id, expense_account_id FROM assets.category WHERE id = ?::uuid", category);
        return new Accounts(row.get(0) != null ? row.get(0, UUID.class) : usual("1500", "FIXED_ASSET", "ASSETS", "Furniture and equipment"),
                row.get(1) != null ? row.get(1, UUID.class) : usual("1590", "FIXED_ASSET", "ASSETS_DEPRECIATED", "Accumulated depreciation"),
                row.get(2) != null ? row.get(2, UUID.class) : usual("6950", "EXPENSE", "DEPRECIATION", "Depreciation"));
    }

    UUID building() { return usual("1580", "FIXED_ASSET", "ASSETS_BUILDING", "Assets under construction"); }
    UUID losses() { return ledger.accountOrAdd("ASSET_LOSSES", "6960", "Loss in value of assets", "EXPENSE"); }
    UUID surplus() { return ledger.accountOrAdd("REVALUATION", "3200", "Revaluation surplus", "EQUITY"); }
    UUID realised() { return ledger.accountOrAdd("REVALUATION_REALISED", "3210", "Revaluation surplus of assets that left", "EQUITY"); }

    UUID gains() { return ledger.accountOrAdd("ASSET_GAINS", "4950", "Gain or loss on assets sold", "OTHER_INCOME"); }

    UUID repairs() {
        var own = get().repairsAccountId();
        return own != null ? own : usual("6700", "EXPENSE", "REPAIRS", "Repairs and maintenance");
    }

    boolean booksReady() { return db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") != null; }

    /** The books are closed up to and including this day, or null. */
    LocalDate closedUntil() {
        var row = db.fetchOne("SELECT locked_until FROM accounting.settings");
        return row == null ? null : row.get(0, LocalDate.class);
    }

    /** Stock leaves on a delivery, and a delivery needs a contact. Parts we use ourselves go to this one. */
    UUID ownUse() {
        var known = db.fetchOne("SELECT parts_contact_id FROM assets.settings WHERE parts_contact_id IS NOT NULL");
        if (known != null) return known.get(0, UUID.class);
        UUID id = Actor.withModuleRights(() -> records.getObject().make(Contacts.CONTACT, Map.of("name", "Our own maintenance", "kind", "ORGANISATION")));
        return db.fetchSingle("INSERT INTO assets.settings (company_id, parts_contact_id) VALUES (?::uuid, ?::uuid) ON CONFLICT (company_id) DO UPDATE SET parts_contact_id = coalesce(settings.parts_contact_id, excluded.parts_contact_id) RETURNING parts_contact_id",
                Actor.current().requireCompany(), id).get(0, UUID.class);
    }
}
