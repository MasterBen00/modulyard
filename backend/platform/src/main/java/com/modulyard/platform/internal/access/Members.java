package com.modulyard.platform.internal.access;

import static com.modulyard.platform.internal.access.PlatformModule.MANAGE_MEMBERS;
import static com.modulyard.platform.internal.access.PlatformModule.MANAGE_ROLES;
import static com.modulyard.platform.internal.access.PlatformModule.VIEW_MEMBERS;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Email;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.MemberChanged;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.PlanRoom;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Who works in the company and what they may do. Nobody can hand out access they do not have. */
@RestController
class Members implements com.modulyard.platform.Guests {

    record Member(UUID id, UUID userId, String name, String email, boolean active, boolean twoStepOn, List<UUID> roleIds, UUID branchId, UUID departmentId) {}
    record Access(String permission, String title, Scope scope, List<String> from) {}
    record Invited(UUID id, String email, UUID roleId, OffsetDateTime expiresAt) {}
    record People(List<Member> members, List<Invited> invitations) {}
    record Invite(@NotBlank(message = "Enter an email.") @jakarta.validation.constraints.Email(message = "Enter a complete email address.") String email,
            @NotNull(message = "Choose a role.") UUID roleId) {}
    record MemberChange(boolean active, @NotEmpty(message = "Choose at least one role.") Set<UUID> roleIds, UUID branchId, UUID departmentId) {}
    record Role(UUID id, String name, boolean owner, Map<String, Scope> permissions, int members) {}
    record RoleChange(@NotBlank(message = "Enter a name.") @Size(max = 80, message = "Use at most 80 characters.") String name,
            @NotNull Map<String, Scope> permissions) {}
    record Roles(List<Role> roles, List<ModuleManifest> modules) {}

    private final String appName;
    private final DSLContext db;
    private final PlanRoom room;
    private final Companies companies;
    private final Secrets secrets;
    private final Jobs jobs;
    private final History history;
    private final List<ModuleManifest> modules;
    private final com.modulyard.platform.internal.records.OwnTypes own;
    private final String webUrl;
    private final ApplicationEventPublisher events;

    Members(PlanRoom room, DSLContext db, Companies companies, Secrets secrets, Jobs jobs, History history, List<ModuleManifest> modules, com.modulyard.platform.internal.records.OwnTypes own, ApplicationEventPublisher events,
            @Value("${spring.application.name}") String appName, @Value("${modulyard.web-url}") String webUrl) {
        this.appName = appName;
        this.events = events;
        this.db = db;
        this.room = room;
        this.companies = companies;
        this.secrets = secrets;
        this.jobs = jobs;
        this.history = history;
        this.modules = modules;
        this.own = own;
        this.webUrl = webUrl;
    }

    @GetMapping("/api/members")
    @Transactional(readOnly = true)
    public People people() {
        Actor.current().require(VIEW_MEMBERS);
        var members = db.resultQuery(MEMBERS + " GROUP BY m.id, u.id ORDER BY u.name, m.id", Actor.current().companyId())
                .fetch(Members::member);
        var invitations = db.resultQuery("SELECT id, email, role_id, expires_at FROM platform.invitation ORDER BY email")
                .fetch(r -> new Invited(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, OffsetDateTime.class)));
        return new People(members, invitations);
    }

    private static final String MEMBERS = """
            SELECT m.id, u.id, u.name, u.email, m.active, u.two_step_on_at IS NOT NULL,
                   coalesce(array_agg(mr.role_id) FILTER (WHERE mr.role_id IS NOT NULL), '{}'), m.branch_id, m.department_id
              FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id
              LEFT JOIN platform.membership_role mr ON mr.membership_id = m.id
             WHERE m.company_id = ?::uuid""";

    private static Member member(org.jooq.Record r) {
        return new Member(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class),
                r.get(4, Boolean.class), r.get(5, Boolean.class), Arrays.asList(r.get(6, UUID[].class)),
                r.get(7, UUID.class), r.get(8, UUID.class));
    }

    @PostMapping("/api/invitations")
    @Transactional
    public void invite(@Valid @RequestBody Invite body) {
        var actor = Actor.current();
        actor.require(MANAGE_MEMBERS);
        var role = role(body.roleId());
        checkMayGrant(role);
        var email = Accounts.clean(body.email());
        if (exists("""
                SELECT 1 FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id
                 WHERE m.company_id = ?::uuid AND u.email = ?""", actor.companyId(), email)) {
            throw Problem.invalidField("email", "This person is already a member.");
        }
        if (!exists("SELECT 1 FROM platform.invitation WHERE email = ? AND expires_at > now()", email)) room.onePersonMore();
        var token = actor.companyId() + "." + secrets.token();
        var id = db.fetchSingle("""
                INSERT INTO platform.invitation (company_id, email, role_id, token_hash, invited_by, expires_at)
                VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid, now() + interval '7 days')
                ON CONFLICT (company_id, email) DO UPDATE
                   SET role_id = excluded.role_id, token_hash = excluded.token_hash,
                       invited_by = excluded.invited_by, expires_at = excluded.expires_at
                RETURNING id
                """, actor.companyId(), email, role.id(), Secrets.hash(token), actor.userId()).get(0, UUID.class);
        var company = companies.settings().name();
        jobs.add(Email.KIND, new Email(email, "Join " + company + " on " + appName, """
                You have been invited to join %s as %s.

                Open this link to accept. It works for seven days:
                %s/invitation#%s
                """.formatted(company, role.name(), webUrl, token)));
        history.add("invitation", id, "sent", Map.of("email", new History.Change(null, email), "role", new History.Change(null, role.name())));
    }

    // Guests. The module that asks checks who may invite them.

    @Override
    @Transactional
    public void invite(String wanted, String roleName, Set<String> permissions, String into) {
        var actor = Actor.current();
        var email = Accounts.clean(wanted);
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw Problem.invalidField("email", "Enter a complete email address.");
        if (exists("SELECT 1 FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = ?::uuid AND u.email = ?", actor.companyId(), email)) throw Problem.invalidField("email", "This person is already in the company.");
        if (exists("SELECT 1 FROM platform.invitation WHERE email = ?", email)) throw Problem.invalidField("email", "This person is already invited. Take that invitation back first.");
        var found = db.fetchOne("SELECT id FROM platform.role WHERE name = ?", roleName);
        var role = found != null ? found.get(0, UUID.class) : companies.addRole(actor.companyId(), roleName, false, permissions.stream().collect(Collectors.toMap(p -> p, p -> Scope.ALL)));
        if (found == null) db.execute("UPDATE platform.role SET guest = true WHERE id = ?::uuid", role);
        if (!role(role).permissions().keySet().equals(permissions) || role(role).owner()) throw Problem.invalid("The role " + roleName + " was changed. Rename it in the settings, and a fresh one is made for guests.");
        var token = actor.companyId() + "." + secrets.token();
        var id = db.fetchSingle("INSERT INTO platform.invitation (company_id, email, role_id, token_hash, invited_by, expires_at) VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid, now() + interval '7 days') RETURNING id",
                actor.companyId(), email, role, Secrets.hash(token), actor.userId()).get(0, UUID.class);
        var company = companies.settings().name();
        jobs.add(Email.KIND, new Email(email, company + " invites you to " + into, """
                %s invites you to %s, as a guest.

                Open this link to accept. It works for seven days:
                %s/invitation#%s
                """.formatted(company, into, webUrl, token)));
        history.add("invitation", id, "sent", Map.of("email", new History.Change(null, email), "role", new History.Change(null, roleName)));
    }

    @Override
    @Transactional
    public void withdraw(String email) { db.execute("DELETE FROM platform.invitation WHERE email = ?", Accounts.clean(email)); }

    @Override
    @Transactional
    public void end(UUID user) {
        var member = db.fetchOne("UPDATE platform.membership SET active = false WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active RETURNING id", user);
        if (member == null) return;
        history.add("member", member.get(0, UUID.class), "changed", Map.of("active", new History.Change(true, false)));
        events.publishEvent(new MemberChanged(user));
    }

    @DeleteMapping("/api/invitations/{id}")
    @Transactional
    public void withdraw(@PathVariable UUID id) {
        Actor.current().require(MANAGE_MEMBERS);
        if (db.execute("DELETE FROM platform.invitation WHERE id = ?::uuid", id) == 0) throw Problem.notFound();
        history.add("invitation", id, "withdrawn");
    }

    @PutMapping("/api/members/{id}")
    @Transactional
    public void change(@PathVariable UUID id, @Valid @RequestBody MemberChange body) {
        var before = memberToManage(id);
        boolean branchChanged = !Objects.equals(before.branchId(), body.branchId());
        boolean departmentChanged = !Objects.equals(before.departmentId(), body.departmentId());
        // Branch and department assignments also set the scope of record permissions.
        if ((branchChanged || departmentChanged) && !Actor.current().everything()) {
            throw Problem.notAllowed("Only an owner can change a member's branch or department.");
        }
        var next = body.roleIds().stream().map(this::role).toList();
        var kept = Set.copyOf(before.roleIds());
        // Who comes back gets their roles again, so that counts like giving them.
        boolean back = body.active() && !before.active();
        next.stream().filter(r -> back || !kept.contains(r.id())).forEach(this::checkMayGrant);
        if (before.userId().equals(Actor.current().userId()) && !body.active()) {
            throw Problem.invalid("You cannot suspend yourself.");
        }
        if (body.branchId() != null && !exists("SELECT 1 FROM platform.branch WHERE id = ?::uuid", body.branchId())
                || body.departmentId() != null && !exists("SELECT 1 FROM platform.department WHERE id = ?::uuid", body.departmentId())) {
            throw Problem.invalid("Choose a branch and department from the list.");
        }
        if (body.active() && !before.active()) room.onePersonMore();
        db.execute("UPDATE platform.membership SET active = ?, branch_id = ?::uuid, department_id = ?::uuid WHERE id = ?::uuid",
                body.active(), body.branchId(), body.departmentId(), id);
        db.execute("DELETE FROM platform.membership_role WHERE membership_id = ?::uuid", id);
        next.forEach(r -> db.execute("INSERT INTO platform.membership_role VALUES (?::uuid, ?::uuid, ?::uuid)",
                Actor.current().companyId(), id, r.id()));
        checkOwnerRemains();
        var changes = new HashMap<String, History.Change>();
        if (before.active() != body.active()) changes.put("active", new History.Change(before.active(), body.active()));
        if (branchChanged) changes.put("branch", new History.Change(before.branchId(), body.branchId()));
        if (departmentChanged) changes.put("department", new History.Change(before.departmentId(), body.departmentId()));
        if (!kept.equals(body.roleIds())) changes.put("roles", new History.Change(
                before.roleIds().stream().map(r -> role(r).name()).sorted().toList(), next.stream().map(Role::name).sorted().toList()));
        if (!changes.isEmpty()) history.add("member", id, "changed", changes);
        events.publishEvent(new MemberChanged(before.userId()));
    }

    @DeleteMapping("/api/members/{id}")
    @Transactional
    public void remove(@PathVariable UUID id) {
        var member = memberToManage(id);
        db.execute("DELETE FROM platform.membership WHERE id = ?::uuid", id);
        checkOwnerRemains();
        history.add("member", id, "removed", Map.of("name", new History.Change(member.name(), null)));
        events.publishEvent(new MemberChanged(member.userId()));
    }

    private boolean exists(String sql, Object... values) {
        return db.fetchOne(sql, values) != null;
    }

    /** Locks the owner role first, so two owners cannot remove each other at the same moment. */
    private Member memberToManage(UUID id) {
        var actor = Actor.current();
        actor.require(MANAGE_MEMBERS);
        var ownerRole = db.fetchSingle("SELECT id FROM platform.role WHERE owner FOR UPDATE").get(0, UUID.class);
        var member = db.resultQuery(MEMBERS + " AND m.id = ?::uuid GROUP BY m.id, u.id", actor.companyId(), id).fetchOne(Members::member);
        if (member == null) throw Problem.notFound();
        if (member.roleIds().contains(ownerRole) && !actor.everything()) throw Problem.notAllowed("Only an owner can change another owner.");
        return member;
    }

    void checkOwnerRemains() {
        if (!exists("""
                SELECT 1 FROM platform.membership m JOIN platform.membership_role mr ON mr.membership_id = m.id
                  JOIN platform.role r ON r.id = mr.role_id WHERE r.owner AND m.active""")) {
            throw Problem.invalid("A company needs at least one active owner.");
        }
    }

    private void checkMayGrant(Role role) {
        var actor = Actor.current();
        if (role.owner() && !actor.everything()) throw Problem.notAllowed("Only an owner can add another owner.");
        checkMayGrant(role.permissions());
    }

    private static void checkMayGrant(Map<String, Scope> permissions) {
        var actor = Actor.current();
        if (actor.everything()) return;
        // Looks past modules that are turned off, so roles can still be edited meanwhile.
        permissions.forEach((key, scope) -> {
            if (!actor.permissions().containsKey(key) || !actor.permissions().get(key).covers(scope)) {
                throw Problem.notAllowed("You cannot give access that you do not have yourself.");
            }
        });
    }

    /** Answers "why can this person do that?", one line for each permission. */
    @GetMapping("/api/members/{id}/access")
    @Transactional(readOnly = true)
    public List<Access> access(@PathVariable UUID id) {
        var actor = Actor.current();
        actor.require(VIEW_MEMBERS);
        var member = db.resultQuery(MEMBERS + " AND m.id = ?::uuid GROUP BY m.id, u.id", actor.companyId(), id).fetchOne(Members::member);
        if (member == null) throw Problem.notFound();
        var roles = member.roleIds().stream().map(this::role).toList();
        var result = new java.util.ArrayList<Access>();
        for (var module : all()) for (var permission : module.permissions()) {
            var giving = roles.stream().filter(r -> r.owner() || r.permissions().containsKey(permission.key())).toList();
            var from = new java.util.ArrayList<>(giving.stream().map(Role::name).toList());
            var widest = giving.stream().map(r -> r.owner() ? Scope.ALL : r.permissions().get(permission.key())).reduce((a, b) -> a.covers(b) ? a : b);
            var reason = !member.active() ? "This person is suspended" : actor.modulesOff().contains(module.key()) ? module.title() + " is turned off" : null;
            result.add(new Access(permission.key(), permission.title(), reason == null ? widest.orElse(null) : null, reason == null ? from : List.of(reason)));
        }
        return result;
    }

    @GetMapping("/api/roles")
    @Transactional(readOnly = true)
    public Roles roles() {
        var actor = Actor.current();
        if (!actor.can(MANAGE_ROLES)) actor.require(VIEW_MEMBERS);
        var permissions = new HashMap<UUID, Map<String, Scope>>();
        db.fetch("SELECT role_id, permission, scope FROM platform.role_permission").forEach(r -> permissions
                .computeIfAbsent(r.get(0, UUID.class), k -> new TreeMap<>()).put(r.get(1, String.class), Scope.valueOf(r.get(2, String.class))));
        return new Roles(db.resultQuery("""
                SELECT r.id, r.name, r.owner, (SELECT count(*)::int FROM platform.membership_role mr WHERE mr.role_id = r.id)
                  FROM platform.role r ORDER BY r.owner DESC, r.name
                """).fetch(r -> new Role(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class),
                        permissions.getOrDefault(r.get(0, UUID.class), Map.of()), r.get(3, Integer.class))), all());
    }

    /** The modules, and the rights for the company's own kinds of records. */
    private List<ModuleManifest> all() { return java.util.stream.Stream.concat(modules.stream(), own.manifest().stream()).toList(); }

    private Role role(UUID id) {
        var row = db.fetchOne("SELECT name, owner FROM platform.role WHERE id = ?::uuid", id);
        if (row == null) throw Problem.invalidField("roleId", "Choose a role from the list.");
        var permissions = db.fetch("SELECT permission, scope FROM platform.role_permission WHERE role_id = ?::uuid", id).stream()
                .collect(Collectors.toMap(r -> r.get(0, String.class), r -> Scope.valueOf(r.get(1, String.class))));
        return new Role(id, row.get(0, String.class), row.get(1, Boolean.class), permissions, 0);
    }

    @PostMapping("/api/roles")
    @Transactional
    public Map<String, UUID> addRole(@Valid @RequestBody RoleChange body) {
        Actor.current().require(MANAGE_ROLES);
        checkRole(body, null);
        checkMayGrant(body.permissions());
        var id = companies.addRole(Actor.current().companyId(), body.name().strip(), false, body.permissions());
        history.add("role", id, "created", Map.of("permissions", new History.Change(null, body.permissions())));
        return Map.of("id", id);
    }

    @PutMapping("/api/roles/{id}")
    @Transactional
    public void changeRole(@PathVariable UUID id, @Valid @RequestBody RoleChange body) {
        Actor.current().require(MANAGE_ROLES);
        var before = editableRole(id);
        checkRole(body, id);
        // Also stops someone from cutting back a role that is stronger than their own.
        checkMayGrant(before.permissions());
        checkMayGrant(body.permissions());
        db.execute("UPDATE platform.role SET name = ? WHERE id = ?::uuid", body.name().strip(), id);
        db.execute("DELETE FROM platform.role_permission WHERE role_id = ?::uuid", id);
        body.permissions().forEach((key, scope) -> db.execute("INSERT INTO platform.role_permission VALUES (?::uuid, ?::uuid, ?, ?)",
                Actor.current().companyId(), id, key, scope.name()));
        history.add("role", id, "changed", Map.of("name", new History.Change(before.name(), body.name()),
                "permissions", new History.Change(before.permissions(), body.permissions())));
    }

    @DeleteMapping("/api/roles/{id}")
    @Transactional
    public void removeRole(@PathVariable UUID id) {
        Actor.current().require(MANAGE_ROLES);
        var role = editableRole(id);
        checkMayGrant(role.permissions());
        if (exists("SELECT 1 FROM platform.membership_role WHERE role_id = ?::uuid", id)) {
            throw Problem.invalid("Some members still have this role. Give them another one first.");
        }
        if (exists("SELECT 1 FROM platform.approval_rule WHERE role_id = ?::uuid UNION ALL SELECT 1 FROM platform.approval WHERE role_id = ?::uuid", id, id)) {
            throw Problem.invalid("This role approves things, so its name is needed for the history.");
        }
        db.execute("DELETE FROM platform.role WHERE id = ?::uuid", id);
        history.add("role", id, "removed", Map.of("name", new History.Change(role.name(), null)));
    }

    private Role editableRole(UUID id) {
        if (!exists("SELECT 1 FROM platform.role WHERE id = ?::uuid FOR UPDATE", id)) throw Problem.notFound();
        var role = role(id);
        if (role.owner()) throw Problem.invalid("The owner role always has full access and cannot be changed.");
        return role;
    }

    private void checkRole(RoleChange body, UUID id) {
        var known = all().stream().flatMap(m -> m.permissions().stream())
                .collect(Collectors.toMap(ModuleManifest.Permission::key, ModuleManifest.Permission::scoped));
        body.permissions().forEach((key, scope) -> {
            if (scope == null || !known.containsKey(key) || (!known.get(key) && scope != Scope.ALL)) {
                throw Problem.invalid("One of the permissions is not valid: " + key);
            }
        });
        if (exists("SELECT 1 FROM platform.role WHERE lower(name) = lower(?) AND id IS DISTINCT FROM ?::uuid",
                body.name().strip(), id)) throw Problem.invalidField("name", "Another role already has this name.");
    }
}
