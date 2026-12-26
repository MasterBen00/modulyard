package com.modulyard.platform;

import com.modulyard.platform.internal.access.Secrets;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Makes secret addresses for people outside the company. See {@link OpenDocument}. */
@Component
public class OpenLinks {

    private final DSLContext db;
    private final Secrets secrets;
    private final Jobs jobs;
    private final String webUrl;

    OpenLinks(DSLContext db, Secrets secrets, Jobs jobs, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.secrets = secrets;
        this.jobs = jobs;
        this.webUrl = webUrl;
    }

    /** Checks no permission. The address works for the given time, and stops when a newer one is made. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String make(String type, UUID id, Duration time) {
        stop(type, id);
        return another(type, id, time);
    }

    /** Like {@link #make}, but addresses that were sent before keep working. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String another(String type, UUID id, Duration time) {
        var company = Actor.current().requireCompany();
        // The company is part of the token, so the row can be looked up inside that company like any other.
        var token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(48).putLong(company.getMostSignificantBits()).putLong(company.getLeastSignificantBits()).put(secrets.bytes(32)).array());
        db.execute("INSERT INTO platform.open_link (company_id, record_type, record_id, token_hash, made_by, ends_at) VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid, now() + ?::interval)",
                company, type, id, Secrets.hash(token), Actor.current().userId(), time.toSeconds() + " seconds");
        return webUrl + "/open/" + token;
    }

    /** The address no longer works, for example because the document is being changed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void stop(String type, UUID id) {
        db.execute("UPDATE platform.open_link SET ends_at = now() WHERE record_type = ? AND record_id = ?::uuid AND ends_at > now()", type, id);
    }

    /** Sends the address by email, with the company's name under it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void send(String type, UUID id, Duration time, String to, String subject, String text) {
        if (to == null || to.isBlank()) throw Problem.invalid("This contact has no email address. Add one first.");
        var company = db.fetchSingle("SELECT name FROM platform.company WHERE id = ?::uuid", Actor.current().requireCompany()).get(0, String.class);
        jobs.add(Email.KIND, new Email(to, subject.replaceAll("\\s+", " "), text + "\n\n" + make(type, id, time) + "\n\n" + company));
    }
}
