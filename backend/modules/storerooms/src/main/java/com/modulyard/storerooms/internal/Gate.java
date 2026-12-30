package com.modulyard.storerooms.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Signatures;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Answers the controller of a gate: may this code come in now? */
@Component
class Gate {

    /** @param at seconds since 1970; @param nonce another one for every question; @param signature HMAC-SHA256 with the key of the house over "code.at.nonce", as hex */
    record Question(String code, String at, UUID nonce, String signature) {}
    record Answer(boolean open, String reason) {}
    record Visit(OffsetDateTime at, String who, boolean allowed, String contract) {}

    private final DSLContext db;
    private final StorageContracts contracts;
    private final Company.Current companies;

    Gate(DSLContext db, StorageContracts contracts, Company.Current companies) {
        this.db = db;
        this.contracts = contracts;
        this.companies = companies;
    }

    Answer ask(UUID house, Question q) {
        var h = db.fetchOne("SELECT gate_key, opens, closes FROM storerooms.house WHERE id = ?::uuid AND archived_at IS NULL", house);
        // An unknown house and a wrong signature sound the same.
        if (h == null || q.code() == null || q.nonce() == null || !Signatures.recent(q.at(), Duration.ofMinutes(5))
                || !Signatures.same(Signatures.hmacSha256(h.get(0, String.class), (q.code() + "." + q.at() + "." + q.nonce()).getBytes(StandardCharsets.UTF_8)), q.signature())) throw Problem.notAllowed("The signature is not right.");
        var pass = db.fetchOne("""
                SELECT p.id, p.disabled, c.state, c.starts_on, c.ends_on, """ + " " + LatePayers.BLOCKED + " FROM storerooms.access_pass p JOIN storerooms.contract c ON c.id = p.contract_id WHERE p.house_id = ?::uuid AND p.code = ?", house, q.code());
        var today = contracts.today();
        var now = OffsetDateTime.now().atZoneSameInstant(companies.get().timeZone()).toLocalTime();
        LocalTime opens = LocalTime.parse(h.get(1, String.class)), closes = LocalTime.parse(h.get(2, String.class));
        String reason;
        if (pass == null) reason = "UNKNOWN";
        else if (pass.get(1, Boolean.class) || !"ACTIVE".equals(pass.get(2)) || today.isBefore(pass.get(3, java.time.LocalDate.class)) || pass.get(4) != null && !today.isBefore(pass.get(4, java.time.LocalDate.class))) reason = "ENDED";
        else if (pass.get(5, Boolean.class)) reason = "BLOCKED";
        // A house that closes after midnight, or that never closes when both times are the same.
        else if (!opens.equals(closes) && (opens.isBefore(closes) ? now.isBefore(opens) || !now.isBefore(closes) : now.isBefore(opens) && !now.isBefore(closes))) reason = "CLOSED";
        else reason = null;
        if (db.execute("INSERT INTO storerooms.gate_log (company_id, house_id, pass_id, nonce, allowed) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT DO NOTHING", contracts.company(), house, pass == null ? null : pass.get(0), q.nonce(), reason == null) == 0)
            throw Problem.conflict("This question was asked before. Use another nonce.");
        return new Answer(reason == null, reason);
    }

    List<Visit> visits(UUID house, UUID contract) {
        return db.fetch("""
                SELECT g.asked_at, CASE WHEN p.id IS NULL THEN 'Unknown code' WHEN p.person = 'RENTER' THEN k.name WHEN p.person = 'SECOND' THEN c.second_name ELSE 'Old code' END, g.allowed, c.name
                  FROM storerooms.gate_log g LEFT JOIN storerooms.access_pass p ON p.id = g.pass_id LEFT JOIN storerooms.contract c ON c.id = p.contract_id LEFT JOIN contacts.contact k ON k.id = c.contact_id
                 WHERE (?::uuid IS NULL OR g.house_id = ?::uuid) AND (?::uuid IS NULL OR p.contract_id = ?::uuid) ORDER BY g.asked_at DESC LIMIT 50""", house, house, contract, contract)
                .map(r -> new Visit(r.get(0, OffsetDateTime.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, String.class)));
    }

    String key(UUID house) { return contracts.house(house).get("gate_key", String.class); }
    String renew(UUID house) {
        contracts.house(house);
        return db.fetchSingle("UPDATE storerooms.house SET gate_key = replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', '') WHERE id = ?::uuid RETURNING gate_key", house).get(0, String.class);
    }

    /** Who came when is kept for a year. */
    void forget() { db.execute("DELETE FROM storerooms.gate_log WHERE asked_at < now() - interval '1 year'"); }
}
