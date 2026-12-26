package com.modulyard.property.internal;

import static com.modulyard.property.Property.PROPERTY;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Residents see the costs behind their charges. Never who pays what: only the building as a whole. */
@RestController
class OpenAccounts {

    record Link(String url) {}
    /** @param charged what residents and owners were billed for it; the rest stays with the owner of the building */
    record Cost(String number, String name, String building, LocalDate from, LocalDate to, String amount, String charged, String divided) {}
    record Page(String company, String property, int year, List<Integer> years, String total, String charged, List<Cost> costs) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final History history;
    private final Throttle throttle;
    private final TransactionTemplate transaction;
    private final String webUrl;

    OpenAccounts(DSLContext db, Records records, Company.Current companies, History history, Throttle throttle, TransactionTemplate transaction, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.history = history;
        this.throttle = throttle;
        this.transaction = transaction;
        this.webUrl = webUrl;
    }

    // ---- for staff

    private Rec property(UUID id) {
        Actor.current().require(PROPERTY + ".edit");
        return records.get(PROPERTY, id);
    }

    private Link link(UUID id) {
        var key = db.fetchSingle("SELECT accounts_key FROM property.property WHERE id = ?::uuid", id).get(0, String.class);
        return new Link(key == null ? null : webUrl + "/open/building/" + key);
    }

    @GetMapping("/api/property/properties/{id}/accounts")
    Link shown(@PathVariable UUID id) { return transaction.execute(t -> link(property(id).id())); }

    @PostMapping("/api/property/properties/{id}/accounts")
    Link open(@PathVariable UUID id) {
        return transaction.execute(t -> {
            if (property(id).archived()) throw Problem.conflict("This property is archived.");
            if (db.execute("UPDATE property.property SET accounts_key = ? WHERE id = ?::uuid AND accounts_key IS NULL", Tokens.make(), id) == 1) history.add(PROPERTY, id, "opened the accounts to residents");
            return link(id);
        });
    }

    @DeleteMapping("/api/property/properties/{id}/accounts")
    void close(@PathVariable UUID id) {
        transaction.executeWithoutResult(t -> {
            property(id);
            if (db.execute("UPDATE property.property SET accounts_key = NULL WHERE id = ?::uuid AND accounts_key IS NOT NULL", id) == 1) history.add(PROPERTY, id, "closed the accounts to residents");
        });
    }

    // ---- for residents

    @GetMapping("/api/open/property/{token}")
    ResponseEntity<Page> page(@PathVariable String token, @RequestParam(required = false) Integer year, HttpServletRequest request) {
        throttle.use("property accounts", request.getRemoteAddr(), 300);
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow").body(transaction.execute(t -> look(token, year)));
        }
    }

    private Page look(String token, Integer wish) {
        var p = db.fetchOne("SELECT id, name FROM property.property WHERE accounts_key = ? AND archived_at IS NULL AND EXISTS (SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'property' = ANY(modules_off))", token);
        if (p == null) throw Problem.notFound();
        var id = p.get(0, UUID.class);
        var years = db.fetch("SELECT DISTINCT extract(year FROM to_date)::integer AS y FROM property.cost WHERE property_id = ?::uuid AND state = 'SHARED' AND archived_at IS NULL ORDER BY y DESC", id).getValues(0, Integer.class);
        int year = wish != null && years.contains(wish) ? wish : years.isEmpty() ? companies.get().today().getYear() : years.getFirst();
        var company = companies.get();
        var rows = db.fetch("""
                SELECT c.number, c.name, b.name, c.from_date, c.to_date, c.amount, (SELECT coalesce(sum(s.amount), 0) FROM property.cost_share s WHERE s.cost_id = c.id AND s.charge_id IS NOT NULL), r.name
                  FROM property.cost c JOIN property.rule r ON r.id = c.rule_id LEFT JOIN property.building b ON b.id = c.building_id
                 WHERE c.property_id = ?::uuid AND c.state = 'SHARED' AND c.archived_at IS NULL AND extract(year FROM c.to_date) = ? ORDER BY c.to_date DESC, c.number DESC""", id, year);
        var total = rows.stream().map(r -> r.get(5, BigDecimal.class)).reduce(BigDecimal.ZERO, BigDecimal::add);
        var charged = rows.stream().map(r -> r.get(6, BigDecimal.class)).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Page(company.name(), p.get(1, String.class), year, years, company.money(total), company.money(charged), rows.map(r -> new Cost(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class),
                company.money(r.get(5, BigDecimal.class)), company.money(r.get(6, BigDecimal.class)), r.get(7, String.class))));
    }
}
