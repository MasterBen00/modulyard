package com.modulyard.platform.internal.approvals;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.records.RecordFields;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@RestController
class ApprovalController {

    /** @param canDecide whether the person who asks may answer this one */
    record Approval(UUID id, String title, String approver, String state, String decidedBy, OffsetDateTime at, String note, boolean canDecide, String recordType, UUID recordId) {}
    record Version(int number, String person, OffsetDateTime at) {}
    record More(List<Approval> approvals, List<Version> versions) {}
    record Decision(boolean approve, String note) {}

    private static final String SELECT = """
            SELECT a.id, a.title, coalesce(p.name, 'Anyone with the role "' || r.name || '"'), a.state, d.name, coalesce(a.decided_at, a.asked_at), a.note, platform.asks(a, ?::uuid), a.requester_id, a.own_ok, a.record_type, a.record_id
              FROM platform.approval a LEFT JOIN platform.app_user p ON p.id = a.approver_id LEFT JOIN platform.role r ON r.id = a.role_id LEFT JOIN platform.app_user d ON d.id = a.decided_by WHERE""";

    private final DSLContext db;
    private final Records records;
    private final RecordFields fields;
    private final Approvals approvals;
    private final JsonMapper json;

    ApprovalController(DSLContext db, Records records, RecordFields fields, Approvals approvals, JsonMapper json) {
        this.db = db;
        this.records = records;
        this.fields = fields;
        this.approvals = approvals;
        this.json = json;
    }

    private List<Approval> list(String where, Object... values) {
        var actor = Actor.current();
        var bound = new java.util.ArrayList<Object>(List.of(actor.userId() == null ? new UUID(0, 0) : actor.userId()));
        bound.addAll(List.of(values));
        return db.resultQuery(SELECT + where, bound.toArray()).fetch(r -> new Approval(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, OffsetDateTime.class), r.get(6, String.class),
                r.get(3).equals("WAITING") && (r.get(7, Boolean.class) || actor.can(Approvals.ANY)) && (r.get(9, Boolean.class) || !actor.userId().equals(r.get(8))), r.get(10, String.class), r.get(11, UUID.class)));
    }

    @GetMapping("/api/my-approvals")
    @Transactional(readOnly = true)
    public List<Approval> mine() {
        Actor.current().requireCompany();
        return list(" a.state = 'WAITING' AND platform.asks(a, ?::uuid) AND (a.own_ok OR a.requester_id IS DISTINCT FROM ?::uuid OR a.approver_id IS NOT NULL) ORDER BY a.id LIMIT 100", Actor.current().userId(), Actor.current().userId());
    }

    @GetMapping("/api/records/{type}/{id}/more")
    @Transactional(readOnly = true)
    public More more(@PathVariable String type, @PathVariable UUID id) {
        records.get(type, id);
        return new More(list(" a.record_type = ? AND a.record_id = ?::uuid AND a.state <> 'DROPPED' ORDER BY a.asked_at DESC, a.step DESC, a.id DESC LIMIT 50", type, id),
                db.resultQuery("SELECT v.number, u.name, v.at FROM platform.record_version v LEFT JOIN platform.app_user u ON u.id = v.user_id WHERE v.record_type = ? AND v.record_id = ?::uuid ORDER BY v.number DESC LIMIT 100", type, id)
                        .fetch(r -> new Version(r.get(0, Integer.class), r.get(1, String.class), r.get(2, OffsetDateTime.class))));
    }

    @GetMapping("/api/records/{type}/{id}/versions/{number}")
    @Transactional(readOnly = true)
    public Map<String, Object> version(@PathVariable String type, @PathVariable UUID id, @PathVariable int number) {
        records.get(type, id);
        var row = db.fetchOne("SELECT content::text FROM platform.record_version WHERE record_type = ? AND record_id = ?::uuid AND number = ?", type, id, number);
        if (row == null) throw Problem.notFound();
        var content = json.readTree(row.get(0, String.class));
        var visible = fields.visible(type).stream().map(f -> f.name()).collect(Collectors.toSet());
        ((ObjectNode) content.get("values")).retain(visible);
        ((ObjectNode) content.get("labels")).retain(visible);
        return Map.of("values", content.get("values"), "labels", content.get("labels"));
    }

    /** Who decides for me while I am away. Everything is empty when nobody does. */
    record StandIn(UUID personId, String person, LocalDate from, LocalDate until) {}

    @GetMapping("/api/my-stand-in")
    @Transactional(readOnly = true)
    public StandIn standIn() {
        Actor.current().requireCompany();
        return db.fetchOptional("SELECT s.stand_in_id, u.name, s.starts_on, s.ends_on FROM platform.stand_in s JOIN platform.app_user u ON u.id = s.stand_in_id WHERE s.user_id = ?::uuid", Actor.current().userId())
                .map(r -> new StandIn(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class))).orElse(new StandIn(null, null, null, null));
    }

    @PutMapping("/api/my-stand-in")
    @Transactional
    public void standIn(@RequestBody StandIn asked) {
        var me = Actor.current().userId();
        var company = Actor.current().requireCompany();
        if (me == null) throw Problem.notAllowed("Only a person can be away.");
        if (asked.personId() == null) {
            db.execute("DELETE FROM platform.stand_in WHERE user_id = ?::uuid", me);
            return;
        }
        if (asked.personId().equals(me)) throw Problem.invalidField("personId", "Choose somebody else.");
        if (db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = ?::uuid AND user_id = ?::uuid AND active LIMIT 1", company, asked.personId()) == null) throw Problem.invalidField("personId", "Choose someone from the list.");
        if (asked.from() == null) throw Problem.invalidField("from", "Enter a date.");
        if (asked.until() == null || asked.until().isBefore(asked.from())) throw Problem.invalidField("until", "This must be on or after the first day.");
        db.execute("INSERT INTO platform.stand_in (company_id, user_id, stand_in_id, starts_on, ends_on) VALUES (?::uuid, ?::uuid, ?::uuid, ?::date, ?::date) ON CONFLICT (company_id, user_id) DO UPDATE SET stand_in_id = excluded.stand_in_id, starts_on = excluded.starts_on, ends_on = excluded.ends_on",
                company, me, asked.personId(), asked.from(), asked.until());
    }

    @PostMapping("/api/approvals/{id}")
    public void decide(@PathVariable UUID id, @RequestBody Decision decision) {
        approvals.decide(id, decision.approve(), decision.note());
    }
}
