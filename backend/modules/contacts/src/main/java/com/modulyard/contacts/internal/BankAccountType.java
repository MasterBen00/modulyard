package com.modulyard.contacts.internal;

import static com.modulyard.contacts.Contacts.BANK_ACCOUNT;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Thieves write in the name of a supplier: "our bank account has changed". So no change is used before a second person checked it. */
@Configuration
class BankAccountType {

    static final String APPROVE = BANK_ACCOUNT + ".approve";

    private final ObjectProvider<Records> records;
    private final DSLContext db;

    BankAccountType(ObjectProvider<Records> records, DSLContext db) {
        this.records = records;
        this.db = db;
    }

    @Bean
    RecordType contactsBankAccount() {
        return new RecordType(BANK_ACCOUNT, "Bank account", "Bank accounts of contacts", "contacts.bank_account", "accountName", Field.link("contactId", "Contact", Contacts.CONTACT).asRequired(), Field.text("accountName", "Name of the account").asRequired().searchable(),
                Field.text("accountNumber", "Account number or IBAN").asRequired(), Field.text("bank", "Bank").asRequired(), Field.text("branch", "Branch").hiddenInList(), Field.text("bankCode", "Routing number, SWIFT or sort code").hiddenInList(),
                Field.choice("state", "State", "WAITING", "Waiting for a check", "APPROVED", "Approved", "REFUSED", "Refused", "OLD", "Not used any more").startingWith("WAITING").asReadOnly(),
                Field.of("checkedHow", "How it was checked, such as a call to the number we already had", Kind.LONG_TEXT).hiddenInList(), Field.link("changedBy", "Last changed by", Field.MEMBER).asReadOnly().hiddenInList(),
                Field.link("approvedBy", "Approved by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("approvedAt", "Approved at", Kind.MOMENT).asReadOnly().hiddenInList())
                .beforeSave(BankAccountType::check)
                .lockedWhen(r -> r.is("state", "WAITING") ? java.util.Optional.empty() : java.util.Optional.of("Add a new bank account instead of changing this one. The new one replaces it when it is approved."))
                .action(new Action("approve", "Approve", APPROVE, true, r -> r.is("state", "WAITING"), this::approve))
                .action(new Action("refuse", "Refuse", APPROVE, true, r -> r.is("state", "WAITING"), r -> records.getObject().set(BANK_ACCOUNT, r.id(), Map.of("state", "REFUSED"), "refused")));
    }

    private static void check(Draft d) {
        d.setIfEmpty("state", "WAITING");
        var number = d.text("accountNumber");
        if (number != null) {
            var plain = number.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
            if (!plain.matches("[A-Z0-9]{4,34}")) d.problem("accountNumber", "Use 4 to 34 letters and digits.");
            else if (plain.matches("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}") && !iban(plain)) d.problem("accountNumber", "This IBAN has a mistake. Check each letter and digit.");
            else d.set("accountNumber", plain);
        }
        if (Actor.current().userId() != null) d.set("changedBy", Actor.current().userId());
    }

    /** The check digits of ISO 13616. */
    static boolean iban(String text) {
        int rest = 0;
        for (var c : (text.substring(4) + text.substring(0, 4)).toCharArray()) {
            int value = Character.digit(c, 36);
            rest = (rest * (value > 9 ? 100 : 10) + value) % 97;
        }
        return rest == 1;
    }

    private void approve(Rec r) {
        var actor = Actor.current();
        if (!actor.everything() && actor.userId() != null && actor.userId().equals(r.link("changedBy"))) throw Problem.notAllowed("Someone else has to approve a bank account you entered.");
        if (r.text("checkedHow") == null) throw Problem.conflict("Write down first how it was checked. Call the contact on a number you already had, not one from the message about the change.");
        // Two people who approve two accounts of one contact at the same time wait for each other here.
        db.fetch("SELECT 1 FROM contacts.contact WHERE id = ?::uuid FOR UPDATE", r.link("contactId"));
        for (var old : db.fetch("SELECT id FROM contacts.bank_account WHERE contact_id = ?::uuid AND state = 'APPROVED' AND archived_at IS NULL", r.link("contactId")).getValues(0, UUID.class))
            records.getObject().set(BANK_ACCOUNT, old, Map.of("state", "OLD"), "replaced by another account");
        var values = new java.util.HashMap<String, Object>(Map.of("state", "APPROVED", "approvedAt", java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)));
        values.put("approvedBy", actor.userId());
        records.getObject().set(BANK_ACCOUNT, r.id(), values, "approved");
    }
}
