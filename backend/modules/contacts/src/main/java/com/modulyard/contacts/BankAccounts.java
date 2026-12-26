package com.modulyard.contacts;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Where to send money. Gives only approved accounts. Checks no permission. */
@Component
public class BankAccounts {

    public record Account(String name, String number, String bank, String branch, String bankCode) {}

    private final DSLContext db;

    BankAccounts(DSLContext db) { this.db = db; }

    /** By contact. A contact without an approved account is left out. */
    public Map<UUID, Account> approved(Collection<UUID> contacts) {
        var found = new HashMap<UUID, Account>();
        db.fetch("SELECT contact_id, account_name, account_number, bank, branch, bank_code FROM contacts.bank_account WHERE state = 'APPROVED' AND archived_at IS NULL AND contact_id = ANY (?::uuid[])", (Object) contacts.toArray(UUID[]::new))
                .forEach(r -> found.put(r.get(0, UUID.class), new Account(r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class))));
        return found;
    }
}
