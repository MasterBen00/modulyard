package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.DEAL;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/** The public link grants access only to this deal's shared commitments. */
@RestController
class DealPlans {
    record Commitment(UUID id, String title, LocalDate dueOn, String side, OffsetDateTime doneAt, String acknowledgedBy) {}
    record Add(String title, LocalDate dueOn, String side) {}
    record Acknowledgement(String name) {}
    record Link(String url, OffsetDateTime expiresAt) {}
    record Plan(List<Commitment> commitments, OffsetDateTime expiresAt) {}
    record Shared(String company, String deal, List<Commitment> commitments) {}

    private final DSLContext db;
    private final Records records;
    private final Access access;
    private final History history;
    private final Throttle throttle;
    private final Company.Current companies;
    private final TransactionTemplate transaction;
    private final String webUrl;

    DealPlans(DSLContext db, Records records, Access access, History history, Throttle throttle, Company.Current companies,
              TransactionTemplate transaction, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.access = access;
        this.history = history;
        this.throttle = throttle;
        this.companies = companies;
        this.transaction = transaction;
        this.webUrl = webUrl;
    }

    private List<Commitment> commitments(UUID deal) {
        return db.fetch("SELECT id, title, due_on, side, done_at, acknowledged_by FROM crm.deal_commitment WHERE deal_id = ?::uuid ORDER BY due_on, id", deal)
                .map(r -> new Commitment(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, String.class)));
    }

    private Rec editable(UUID id) {
        var deal = records.lock(DEAL, id);
        access.edit(DEAL, deal);
        return deal;
    }

    @GetMapping("/api/m/crm/deals/{id}/plan")
    @Transactional(readOnly = true)
    public Plan plan(@PathVariable UUID id) {
        var deal = records.get(DEAL, id);
        var link = db.fetchOne("SELECT expires_at FROM crm.deal_plan_link WHERE deal_id = ?::uuid AND contact_id = ?::uuid AND expires_at > now()", id, deal.link("contactId"));
        return new Plan(commitments(id), deal.archived() || link == null ? null : link.get(0, OffsetDateTime.class));
    }

    @PostMapping("/api/m/crm/deals/{id}/plan")
    @Transactional
    public Plan add(@PathVariable UUID id, @RequestBody Add add) {
        editable(id);
        var title = add.title() == null ? "" : add.title().strip();
        if (title.isEmpty() || title.length() > 240) throw Problem.invalidField("title", "Enter a commitment of up to 240 characters.");
        if (add.dueOn() == null) throw Problem.invalidField("dueOn", "Choose a due date.");
        if (!"AGENCY".equals(add.side()) && !"CUSTOMER".equals(add.side())) throw Problem.invalidField("side", "Choose who owns the commitment.");
        if (db.fetchSingle("SELECT count(*) FROM crm.deal_commitment WHERE deal_id = ?::uuid", id).get(0, Integer.class) >= 100)
            throw Problem.conflict("This plan already has 100 commitments.");
        db.execute("INSERT INTO crm.deal_commitment (company_id, deal_id, title, due_on, side) VALUES (?::uuid, ?::uuid, ?, ?::date, ?)",
                Actor.current().requireCompany(), id, title, add.dueOn(), add.side());
        history.add(DEAL, id, "added a commitment");
        return plan(id);
    }

    @PostMapping("/api/m/crm/deals/{id}/plan/{step}/complete")
    @Transactional
    public Plan complete(@PathVariable UUID id, @PathVariable UUID step) {
        editable(id);
        done(id, step, "AGENCY", null, "completed an agency commitment");
        return plan(id);
    }

    @PostMapping("/api/m/crm/deals/{id}/plan/share")
    @Transactional
    public Link share(@PathVariable UUID id) {
        var deal = editable(id);
        var token = Tokens.make();
        var expiry = db.fetchSingle("""
                INSERT INTO crm.deal_plan_link (company_id, deal_id, contact_id, token_hash, expires_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?, now() + interval '30 days')
                ON CONFLICT (company_id, deal_id) DO UPDATE SET contact_id = excluded.contact_id, token_hash = excluded.token_hash, expires_at = excluded.expires_at
                RETURNING expires_at
                """, Actor.current().requireCompany(), id, deal.link("contactId"), Tokens.hash(token)).get(0, OffsetDateTime.class);
        history.add(DEAL, id, "created a customer action plan link");
        return new Link(webUrl + "/open/crm/deal-plan/" + token, expiry);
    }

    @DeleteMapping("/api/m/crm/deals/{id}/plan/share")
    @Transactional
    public void revoke(@PathVariable UUID id) {
        editable(id);
        if (db.execute("DELETE FROM crm.deal_plan_link WHERE deal_id = ?::uuid", id) > 0) history.add(DEAL, id, "revoked the customer action plan link");
    }

    @GetMapping("/api/open/crm/deal-plan/{token}")
    Shared shared(@PathVariable String token, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return open(token, request, deal -> new Shared(companies.get().name(), deal.text("name"), commitments(deal.id())));
    }

    @PostMapping("/api/open/crm/deal-plan/{token}/{step}/acknowledge")
    Shared acknowledge(@PathVariable String token, @PathVariable UUID step, @RequestBody Acknowledgement answer,
                       HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return open(token, request, deal -> {
            var name = answer.name() == null ? "" : answer.name().strip();
            if (name.isEmpty() || name.length() > 120 || name.codePoints().anyMatch(Character::isISOControl))
                throw Problem.invalidField("name", "Enter your name, up to 120 characters.");
            done(deal.id(), step, "CUSTOMER", name, "customer acknowledged a commitment through their link");
            return new Shared(companies.get().name(), deal.text("name"), commitments(deal.id()));
        });
    }

    private <T> T open(String token, HttpServletRequest request, Function<Rec, T> work) {
        throttle.use("crm deal plan", request.getRemoteAddr());
        if (token.length() != 54) throw Problem.notFound();
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return transaction.execute(t -> {
                var link = db.fetchOne("SELECT deal_id FROM crm.deal_plan_link WHERE token_hash = ? AND expires_at > now()", Tokens.hash(token));
                if (link == null) throw Problem.notFound();
                var id = link.get(0, UUID.class);
                var deal = records.lock(DEAL, id);
                if (deal.archived() || db.fetchOne("""
                        SELECT 1 FROM crm.deal_plan_link l JOIN platform.company c ON c.id = l.company_id
                        WHERE l.deal_id = ?::uuid AND l.contact_id = ?::uuid AND l.token_hash = ? AND l.expires_at > now()
                          AND NOT 'crm' = ANY(c.modules_off)
                         LIMIT 1""", id, deal.link("contactId"), Tokens.hash(token)) == null) throw Problem.notFound();
                return work.apply(deal);
            });
        }
    }

    private void done(UUID deal, UUID step, String side, String name, String action) {
        var row = db.fetchOne("SELECT done_at FROM crm.deal_commitment WHERE id = ?::uuid AND deal_id = ?::uuid AND side = ?", step, deal, side);
        if (row == null) throw Problem.notFound();
        if (row.get(0) != null) return;
        db.execute("UPDATE crm.deal_commitment SET done_at = now(), acknowledged_by = ? WHERE id = ?::uuid", name, step);
        history.add(DEAL, deal, action);
    }
}
