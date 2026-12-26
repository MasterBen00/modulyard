package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.PlanRoom;
import com.modulyard.platform.Problem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** What each company may use, and the page where an operator sets it. Operators are named in the settings of the server. */
@RestController
class Plans implements PlanRoom {

    record Plan(UUID id, @NotBlank @Size(max = 80) String name, @NotNull @Size(max = 500) String about, @Min(1) @Max(1_000_000) Integer people, @Min(1) @Max(100_000_000) Integer storageMb,
            @NotNull List<String> modulesOff, boolean forNew) {}
    record Tenant(UUID id, String name, String country, OffsetDateTime since, String ownerEmail, UUID planId, OffsetDateTime heldAt, String heldText, int people, long bytes, OffsetDateTime lastChange) {}
    record Overview(List<Plan> plans, List<Tenant> companies) {}
    record Change(UUID planId, boolean held, @Size(max = 300) String heldText) {}
    record Mine(String name, String about, Integer people, Integer storageMb, List<String> modulesOff, int usedPeople, long usedBytes, boolean held, String heldText) {}

    private static final String PLAN = "SELECT id, name, about, people, storage_mb, modules_off, for_new FROM platform.plan";

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Companies companies;
    private final Accounts accounts;
    private final History history;
    private final List<ModuleManifest> modules;
    private final Set<String> operators;

    Plans(DSLContext db, TransactionTemplate transaction, Companies companies, Accounts accounts, History history, List<ModuleManifest> modules, @Value("${modulyard.operators:}") String operators) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.accounts = accounts;
        this.history = history;
        this.modules = modules;
        this.operators = Stream.of(operators.split("[,;\\s]+")).filter(o -> !o.isBlank()).map(Accounts::clean).collect(Collectors.toSet());
    }

    /** Only with a confirmed address: anybody can type somebody else's. */
    boolean operator() {
        var actor = Actor.current();
        if (operators.isEmpty() || actor.userId() == null || actor.keyRole() != null) return false;
        var user = accounts.getUser(actor.userId());
        return user.confirmed() && operators.contains(Accounts.clean(user.email()));
    }

    private void requireOperator() {
        if (!operator()) throw Problem.notFound();
    }

    @GetMapping("/api/operator")
    Overview overview() {
        requireOperator();
        return transaction.execute(s -> new Overview(plans(), db.resultQuery("SELECT * FROM platform.operator_companies()").fetch(r -> new Tenant(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class),
                r.get(4, String.class), r.get(5, UUID.class), r.get(6, OffsetDateTime.class), r.get(7, String.class), r.get(8, Integer.class), r.get(9, Long.class), r.get(10, OffsetDateTime.class)))));
    }

    private List<Plan> plans() {
        return db.resultQuery(PLAN + " ORDER BY name").fetch(r -> new Plan(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), List.of(r.get(5, String[].class)), r.get(6, Boolean.class)));
    }

    @PostMapping("/api/operator/plans")
    Map<String, UUID> add(@Valid @RequestBody Plan plan) { return Map.of("id", save(null, plan)); }

    @PutMapping("/api/operator/plans/{id}")
    void change(@PathVariable UUID id, @Valid @RequestBody Plan plan) { save(id, plan); }

    private UUID save(UUID id, Plan plan) {
        requireOperator();
        companies.checkModules(Set.copyOf(plan.modulesOff()));
        return transaction.execute(s -> {
            if (db.fetchOne("SELECT 1 FROM platform.plan WHERE lower(name) = lower(?) AND id IS DISTINCT FROM ?::uuid LIMIT 1", plan.name().strip(), id) != null) throw Problem.invalidField("name", "There is already a plan with this name.");
            if (plan.forNew()) db.execute("UPDATE platform.plan SET for_new = false WHERE for_new AND id IS DISTINCT FROM ?::uuid", id);
            var off = plan.modulesOff().stream().distinct().sorted().toArray(String[]::new);
            var row = id == null
                    ? db.fetchOne("INSERT INTO platform.plan (name, about, people, storage_mb, modules_off, for_new) VALUES (?, ?, ?::integer, ?::integer, ?::text[], ?) RETURNING id", plan.name().strip(), plan.about().strip(), plan.people(), plan.storageMb(), (Object) off, plan.forNew())
                    : db.fetchOne("UPDATE platform.plan SET name = ?, about = ?, people = ?::integer, storage_mb = ?::integer, modules_off = ?::text[], for_new = ? WHERE id = ?::uuid RETURNING id", plan.name().strip(), plan.about().strip(), plan.people(), plan.storageMb(), (Object) off, plan.forNew(), id);
            if (row == null) throw Problem.notFound();
            return row.get(0, UUID.class);
        });
    }

    @DeleteMapping("/api/operator/plans/{id}")
    void remove(@PathVariable UUID id) {
        requireOperator();
        transaction.executeWithoutResult(s -> {
            if (db.fetchSingle("SELECT count(*) FROM platform.operator_companies() WHERE plan_id = ?::uuid", id).get(0, Integer.class) > 0) throw Problem.conflict("Companies still have this plan. Give them another one first.");
            db.execute("DELETE FROM platform.plan WHERE id = ?::uuid", id);
        });
    }

    @PutMapping("/api/operator/companies/{id}")
    void change(@PathVariable UUID id, @Valid @RequestBody Change body) {
        requireOperator();
        var me = Actor.current();
        var plan = transaction.execute(s -> {
            var found = body.planId() == null ? "no plan" : plans().stream().filter(p -> p.id().equals(body.planId())).findFirst().orElseThrow(() -> Problem.invalidField("planId", "This plan is gone.")).name();
            if (!db.fetchSingle("SELECT platform.operator_set(?::uuid, ?::uuid, ?::boolean, ?::text)", id, body.planId(), body.held(), body.heldText() == null || body.heldText().isBlank() ? null : body.heldText().strip()).get(0, Boolean.class)) throw Problem.notFound();
            return found;
        });
        // The company can see in its own history what was decided about it.
        try (var ignored = Actor.enter(new Actor(me.userId(), id, null, true, Map.of()))) {
            transaction.executeWithoutResult(s -> history.add("company", id, body.held() ? "put on hold by the operator, plan: " + plan : "plan set by the operator: " + plan));
        }
    }

    // ---- what the company itself sees, and is held to

    @GetMapping("/api/company/plan")
    Mine mine() {
        Actor.current().require(PlatformModule.EDIT_COMPANY);
        return transaction.execute(s -> {
            var row = own();
            return new Mine(row.get("name", String.class), row.get("about", String.class), row.get("people", Integer.class), row.get("storage_mb", Integer.class),
                    row.get("modules_off") == null ? List.of() : titles(List.of(row.get("modules_off", String[].class))), usedPeople(), usedBytes(), row.get("held_at") != null, row.get("held_text", String.class));
        });
    }

    private List<String> titles(List<String> keys) { return modules.stream().filter(m -> keys.contains(m.key())).map(ModuleManifest::title).toList(); }

    private org.jooq.Record own() {
        return db.fetchSingle("SELECT p.name, p.about, p.people, p.storage_mb, p.modules_off, c.held_at, c.held_text FROM platform.company c LEFT JOIN platform.plan p ON p.id = c.plan_id WHERE c.id = ?::uuid", Actor.current().requireCompany());
    }

    private int usedPeople() {
        // Guests only see what they are let into, so they take no place.
        return db.fetchSingle("""
                SELECT ((SELECT count(*) FROM platform.membership m WHERE m.company_id = ?::uuid AND m.active
                           AND NOT coalesce((SELECT bool_and(r.guest) FROM platform.membership_role mr JOIN platform.role r ON r.id = mr.role_id WHERE mr.membership_id = m.id), false))
                      + (SELECT count(*) FROM platform.invitation i JOIN platform.role r ON r.id = i.role_id WHERE i.company_id = ?::uuid AND i.expires_at > now() AND NOT r.guest))::integer""", Actor.current().companyId(), Actor.current().companyId()).get(0, Integer.class);
    }

    private long usedBytes() { return db.fetchSingle("SELECT coalesce(sum(size), 0)::bigint FROM platform.stored_file WHERE company_id = ?::uuid", Actor.current().companyId()).get(0, Long.class); }

    @Override
    public void onePersonMore() {
        var plan = own();
        var most = plan.get("people", Integer.class);
        if (most != null && usedPeople() >= most) throw Problem.conflict("The plan " + plan.get("name", String.class) + " is for " + most + (most == 1 ? " person" : " people") + ", invitations included. Suspend somebody or ask for a larger plan.");
    }

    @Override
    public void oneFileMore(long bytes) {
        var plan = own();
        var most = plan.get("storage_mb", Integer.class);
        if (most != null && usedBytes() + bytes > most * 1024L * 1024L) throw Problem.invalidField("file", "The plan " + plan.get("name", String.class) + " has room for " + most + " MB of files, and this one no longer fits.");
    }
}
