package com.modulyard.platform.internal.access;

import com.modulyard.platform.SampleData;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Adds members with the usual rights of Staff to a sample company. */
@Component
class SamplePeople implements SampleData.People {

    private final DSLContext db;
    private final Companies companies;
    private final PasswordEncoder passwords;
    private final String password;

    SamplePeople(DSLContext db, Companies companies, PasswordEncoder passwords, @Value("${modulyard.sample-password:}") String password) {
        this.db = db;
        this.companies = companies;
        this.passwords = passwords;
        this.password = password;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID colleague(String name) {
        var email = name.toLowerCase(Locale.ROOT).replace(' ', '.') + "@modulyard.test";
        var known = db.fetchOne("SELECT id FROM platform.app_user WHERE email = ?", email);
        // Without a sample password nobody can sign in as them.
        var id = known != null ? known.get(0, UUID.class) : db.fetchSingle("INSERT INTO platform.app_user (email, name, password_hash, email_confirmed_at) VALUES (?, ?, ?, now()) RETURNING id",
                email, name, passwords.encode(password.isBlank() ? UUID.randomUUID().toString() : password)).get(0, UUID.class);
        if (db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid LIMIT 1", id) == null) {
            companies.addMember(id, db.fetchSingle("SELECT id FROM platform.role WHERE NOT owner ORDER BY ready_made IS NOT DISTINCT FROM 'STAFF' DESC, name LIMIT 1").get(0, UUID.class));
        }
        return id;
    }
}
