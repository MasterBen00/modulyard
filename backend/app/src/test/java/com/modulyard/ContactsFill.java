package com.modulyard;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class ContactsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        owner.post("/api/records/contacts.contact", Map.of("name", "Rahim", "kind", "PERSON", "channels", List.of(Map.of("kind", "EMAIL", "value", "r@example.test")),
                "addresses", List.of(Map.of("purpose", "HOME", "line1", "1 Road")))).ok();
        var paid = Fill.add(owner, "contacts.contact", Map.of("name", "Paper maker", "kind", "ORGANISATION", "supplier", true));
        Fill.add(owner, "contacts.bank_account", Map.of("contactId", paid, "accountName", "Paper maker", "accountNumber", "123456", "bank", "City"));
        Fill.add(owner, "contacts.portal_person", Map.of("name", "Pia", "email", "pia@example.test", "contactId", paid));
        IntegrationTest.everything().sql("INSERT INTO contacts.portal_session (company_id, email, token_hash, ends_at) SELECT company_id, email, sha256(id::text::bytea), now() FROM contacts.portal_person WHERE company_id = ?::uuid").param(owner.companyId()).update();
        IntegrationTest.everything().sql("INSERT INTO contacts.portal_code (company_id, email, code_hash, ends_at) SELECT company_id, email, sha256(id::text::bytea), now() FROM contacts.portal_person WHERE company_id = ?::uuid").param(owner.companyId()).update();
        var group = Fill.add(owner, "contacts.contact", Map.of("name", "Paper group", "kind", "ORGANISATION"));
        Fill.add(owner, "contacts.relation", Map.of("contactId", group, "kind", "guarantor", "otherId", paid));
    }
}
