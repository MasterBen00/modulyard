package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.CERTIFICATE;
import static org.springframework.web.util.HtmlUtils.htmlEscape;

import com.modulyard.learning.internal.Progress.Enrolment;
import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Paper;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Certificates: only {@link Progress} issues them, everybody with the code can check them. */
@Component
class Certificates {

    record Mine(UUID id, String course, LocalDate issuedOn, LocalDate expiresOn, String state) {}
    /** All that the public check page learns. @param state VALID, EXPIRED or WITHDRAWN */
    record Check(String name, String course, LocalDate issuedOn, LocalDate expiresOn, String state) {}

    private static final String STATE = "CASE WHEN state = 'WITHDRAWN' THEN state WHEN expires_on < ?::date THEN 'EXPIRED' ELSE 'VALID' END";

    private final DSLContext db;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Paper paper;
    private final ObjectProvider<Records> records;
    private final String webUrl;

    Certificates(DSLContext db, Numbers numbers, Company.Current companies, Paper paper, ObjectProvider<Records> records, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.numbers = numbers;
        this.companies = companies;
        this.paper = paper;
        this.records = records;
        this.webUrl = webUrl;
    }

    /** The database refuses this when the course is not finished, or has a certificate already. */
    void issue(Enrolment e, Integer months, LocalDate today) {
        var values = new HashMap<String, Object>(Map.of("number", numbers.next("CRT", today), "enrolmentId", e.id(), "courseId", e.course(), "learner", e.learner(), "course", e.courseName(), "issuedOn", today, "code", Tokens.checkCode()));
        values.put("userId", e.who().user());
        values.put("contactId", e.who().contact());
        values.put("expiresOn", months == null ? null : today.plusMonths(months));
        values.put("ownerId", e.owner());
        Actor.withModuleRights(() -> records.getObject().make(CERTIFICATE, values));
    }

    void withdraw(Rec certificate) { records.getObject().set(CERTIFICATE, certificate.id(), Map.of("state", "WITHDRAWN"), "withdrawn"); }

    List<Mine> of(Who who) {
        return db.fetch("SELECT id, course, issued_on, expires_on, " + STATE + " FROM learning.certificate WHERE archived_at IS NULL AND user_id IS NOT DISTINCT FROM ?::uuid AND contact_id IS NOT DISTINCT FROM ?::uuid ORDER BY issued_on DESC, id DESC",
                companies.get().today(), who.user(), who.contact()).map(r -> new Mine(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(4, String.class)));
    }

    Check check(String typed) {
        var row = db.fetchOne("SELECT learner, course, issued_on, expires_on, " + STATE + " FROM learning.certificate WHERE code = ?", companies.get().today(), Tokens.typed(typed));
        if (row == null) throw Problem.notFound();
        return new Check(row.get(0, String.class), row.get(1, String.class), row.get(2, LocalDate.class), row.get(3, LocalDate.class), row.get(4, String.class));
    }

    String address(String code) { return webUrl + "/open/learning/check/" + Actor.current().requireCompany() + "/" + Tokens.grouped(code); }

    /** @param who the learner who asks, or null for staff whose access was checked */
    String page(UUID id, Who who) {
        var c = db.fetchOne("SELECT number, learner, course, issued_on, expires_on, state, code, user_id, contact_id FROM learning.certificate WHERE id = ?::uuid AND archived_at IS NULL", id);
        if (c == null || (who != null && !who.equals(new Who(c.get(7, UUID.class), c.get(8, UUID.class))))) throw Problem.notFound();
        if (c.get(5).equals("WITHDRAWN")) throw Problem.conflict("This certificate was withdrawn.");
        var company = companies.get();
        var code = c.get(6, String.class);
        return paper.page("Certificate", c.get(0, String.class), """
                <div style="text-align: center; padding: 28mm 0 20mm">
                  <p style="color: #5a655f; margin: 0">This is to certify that</p>
                  <p style="font-size: 26pt; line-height: 1.2; margin: 6mm 0; font-weight: 600; overflow-wrap: anywhere">%s</p>
                  <p style="color: #5a655f; margin: 0">has finished the course</p>
                  <p style="font-size: 18pt; line-height: 1.25; margin: 6mm 0 10mm; font-weight: 600; overflow-wrap: anywhere">%s</p>
                  <p style="margin: 0">%s</p>
                </div>
                <div style="text-align: center; border-top: .5pt solid #d5dbd7; padding-top: 6mm">
                  <p style="margin: 0">Check code: <strong style="font-variant-numeric: tabular-nums; letter-spacing: .5pt">%s</strong></p>
                  <p style="margin: 2mm 0 0; font-size: 8.5pt; overflow-wrap: anywhere"><a style="color: inherit" href="%s">%s</a></p>
                </div>""".formatted(htmlEscape(c.get(1, String.class)), htmlEscape(c.get(2, String.class)), htmlEscape("Issued on " + company.date(c.get(3, LocalDate.class)) + (c.get(4) == null ? "" : ", valid until " + company.date(c.get(4, LocalDate.class)))),
                Tokens.grouped(code), htmlEscape(address(code)), htmlEscape(address(code))));
    }

    byte[] pdf(String page) { return paper.pdf(page); }
}
