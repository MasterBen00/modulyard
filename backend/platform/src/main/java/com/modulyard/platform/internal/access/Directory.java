package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.MemberChanged;
import com.modulyard.platform.PlanRoom;
import com.modulyard.platform.Problem;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * The company's directory adds people, suspends whoever leaves and puts them in roles, with SCIM 2.0 (RFC 7643 and 7644). A group there is a role
 * here: the directory decides who is in it, an owner here decides what it may do. The owner role is never the directory's business.
 */
@RestController
@RequestMapping(value = "/api/scim/v2", produces = {"application/scim+json", MediaType.APPLICATION_JSON_VALUE})
class Directory {

    private static final String CORE = "urn:ietf:params:scim:schemas:core:2.0:", API = "urn:ietf:params:scim:api:messages:2.0:";
    private static final Pattern FILTER = Pattern.compile("\\s*(userName|externalId|displayName|emails(?:\\[type eq \"work\"])?\\.value)\\s+eq\\s+\"([^\"]*)\"\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern ONE_MEMBER = Pattern.compile("members\\[value eq \"([0-9a-fA-F-]{36})\"]");

    private record Person(UUID id, UUID userId, String email, String name, boolean active, String externalId, boolean madeHere) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final CompanySignIn signIn;
    private final Companies companies;
    private final Members members;
    private final PlanRoom room;
    private final History history;
    private final RateLimit limit;
    private final ApplicationEventPublisher events;
    private final String webUrl;

    Directory(DSLContext db, TransactionTemplate transaction, CompanySignIn signIn, Companies companies, Members members, PlanRoom room, History history, RateLimit limit, ApplicationEventPublisher events, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.signIn = signIn;
        this.companies = companies;
        this.members = members;
        this.room = room;
        this.history = history;
        this.limit = limit;
        this.events = events;
        this.webUrl = webUrl;
    }

    // ---- who asks

    private <T> T in(HttpServletRequest request, Supplier<T> work) {
        limit.use("directory-address", request.getRemoteAddr(), 3_000, 60_000);
        var header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer sc_")) throw Problem.notSignedIn("This key is not known.");
        var token = header.substring("Bearer ".length());
        UUID company;
        try {
            company = UUID.fromString(token.substring(3).split("\\.", 2)[0]);
        } catch (IllegalArgumentException e) {
            throw Problem.notSignedIn("This key is not known.");
        }
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(t -> {
                // Also makes the directory's requests wait for each other.
                if (db.execute("UPDATE platform.sso SET directory_at = now() WHERE directory_hash = ?", (Object) Secrets.hash(token)) != 1) throw Problem.notSignedIn("This key is not known.");
                return work.get();
            });
        }
    }

    @ExceptionHandler
    ResponseEntity<Map<String, Object>> problem(Exception e) {
        int status = e instanceof Problem p ? p.status() == 422 ? 400 : p.status() : e instanceof IllegalArgumentException || e instanceof org.springframework.web.bind.ServletRequestBindingException || e instanceof org.springframework.http.converter.HttpMessageNotReadableException || e instanceof org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ? 400 : 500;
        if (status == 500) org.slf4j.LoggerFactory.getLogger(Directory.class).error("A directory request failed", e);
        var answer = new LinkedHashMap<String, Object>(Map.of("schemas", List.of(API + "Error"), "status", String.valueOf(status), "detail", e instanceof Problem ? e.getMessage() : status == 400 ? "This request cannot be read." : "Something went wrong here."));
        if (status == 409) answer.put("scimType", "uniqueness");
        return ResponseEntity.status(status).contentType(MediaType.parseMediaType("application/scim+json")).body(answer);
    }

    @GetMapping("/ServiceProviderConfig")
    Map<String, Object> about() {
        var no = Map.of("supported", false);
        return Map.of("schemas", List.of(CORE + "ServiceProviderConfig"), "patch", Map.of("supported", true), "bulk", Map.of("supported", false, "maxOperations", 0, "maxPayloadSize", 0), "filter", Map.of("supported", true, "maxResults", 200),
                "changePassword", no, "sort", no, "etag", no, "authenticationSchemes", List.of(Map.of("type", "oauthbearertoken", "name", "Key", "description", "The key from the settings, as a bearer token")));
    }

    @GetMapping("/ResourceTypes")
    Map<String, Object> kinds() {
        return list(1, 2, List.of(Map.of("schemas", List.of(CORE + "ResourceType"), "id", "User", "name", "User", "endpoint", "/Users", "schema", CORE + "User"), Map.of("schemas", List.of(CORE + "ResourceType"), "id", "Group", "name", "Group", "endpoint", "/Groups", "schema", CORE + "Group")));
    }

    private static Map<String, Object> list(int start, int all, List<?> some) { return Map.of("schemas", List.of(API + "ListResponse"), "totalResults", all, "startIndex", start, "itemsPerPage", some.size(), "Resources", some); }

    private static <T> Map<String, Object> page(List<T> all, Integer startIndex, Integer count, java.util.function.Function<T, ?> shown) {
        int from = Math.max(1, startIndex == null ? 1 : startIndex), most = Math.clamp(count == null ? 100 : count, 0, 200);
        return list(from, all.size(), all.stream().skip(from - 1L).limit(most).map(shown).toList());
    }

    /** @return the name asked for and its value, or null without a filter */
    private static String[] filter(String filter) {
        if (filter == null || filter.isBlank()) return null;
        var m = FILTER.matcher(filter);
        if (!m.matches()) throw Problem.invalid("Only filters such as userName eq \"name@example.com\" are known.");
        return new String[] {m.group(1).toLowerCase(java.util.Locale.ROOT), m.group(2)};
    }

    // ---- people

    private static final String PEOPLE = """
            SELECT m.id, m.user_id, u.email, u.name, m.active, p.external_id, coalesce(p.made_here, false) FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id
              LEFT JOIN platform.sso_person p ON p.user_id = m.user_id WHERE m.company_id = platform.current_company()""";
    private static Person person(org.jooq.Record r) { return new Person(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Boolean.class), r.get(5, String.class), r.get(6, Boolean.class)); }
    private Person get(UUID id) {
        var row = db.fetchOne(PEOPLE + " AND m.id = ?::uuid", id);
        if (row == null) throw Problem.notFound();
        return person(row);
    }

    private Map<String, Object> shown(Person p) {
        var v = new LinkedHashMap<String, Object>();
        v.put("schemas", List.of(CORE + "User"));
        v.put("id", p.id());
        if (p.externalId() != null) v.put("externalId", p.externalId());
        v.put("userName", p.email());
        v.put("name", Map.of("formatted", p.name()));
        v.put("displayName", p.name());
        v.put("emails", List.of(Map.of("value", p.email(), "type", "work", "primary", true)));
        v.put("active", p.active());
        v.put("meta", Map.of("resourceType", "User", "location", webUrl + "/api/scim/v2/Users/" + p.id()));
        return v;
    }

    @GetMapping("/Users")
    Map<String, Object> people(@RequestParam(required = false) String filter, @RequestParam(required = false) Integer startIndex, @RequestParam(required = false) Integer count, HttpServletRequest request) {
        return in(request, () -> {
            var by = filter(filter);
            var all = by == null ? db.fetch(PEOPLE + " ORDER BY m.id") : by[0].equals("externalid") ? db.fetch(PEOPLE + " AND p.external_id = ? ORDER BY m.id", by[1])
                    : by[0].equals("displayname") ? db.fetch(PEOPLE + " AND lower(u.name) = lower(?) ORDER BY m.id", by[1]) : db.fetch(PEOPLE + " AND u.email = ? ORDER BY m.id", Accounts.clean(by[1]));
            return page(all.map(Directory::person), startIndex, count, this::shown);
        });
    }

    @GetMapping("/Users/{id}")
    Map<String, Object> one(@PathVariable UUID id, HttpServletRequest request) { return in(request, () -> shown(get(id))); }

    private static String text(JsonNode n) { return n != null && n.isString() && !n.asString().isBlank() ? n.asString().strip() : null; }
    /** Some directories send the word instead of the value. */
    private static Boolean yes(JsonNode n) { return n == null || n.isNull() || n.isMissingNode() ? null : Boolean.valueOf(n.asString("").toLowerCase(java.util.Locale.ROOT)); }
    private static String email(JsonNode user) {
        var name = text(user.path("userName"));
        if (name != null && name.contains("@")) return Accounts.clean(name);
        for (var e : user.path("emails")) if (text(e.path("value")) != null) return Accounts.clean(e.path("value").asString());
        return null;
    }
    private static String name(JsonNode user) {
        var whole = text(user.path("name").path("formatted")) != null ? text(user.path("name").path("formatted")) : text(user.path("displayName"));
        if (whole != null) return whole;
        var parts = java.util.stream.Stream.of(text(user.path("name").path("givenName")), text(user.path("name").path("familyName"))).filter(java.util.Objects::nonNull).toList();
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    @PostMapping("/Users")
    ResponseEntity<Map<String, Object>> add(@RequestBody JsonNode user, HttpServletRequest request) {
        return in(request, () -> {
            var email = email(user);
            if (email == null || !email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw Problem.invalid("A person needs an email address as userName or in emails.");
            if (db.fetchOne("SELECT 1 FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND u.email = ? LIMIT 1", email) != null) throw Problem.conflict("This person is already here.");
            var set = db.fetchSingle("SELECT domains, role_id FROM platform.sso");
            if (!CompanySignIn.ours(Arrays.asList(set.get(0, String[].class)), email)) throw Problem.invalid("The settings do not name the end of this email address as one of the company's.");
            boolean known = db.fetchOne("SELECT 1 FROM platform.app_user WHERE email = ? LIMIT 1", email) != null;
            UUID id;
            try {
                id = signIn.join(email, name(user), set.get(1, UUID.class));
            } catch (Problem p) {
                throw p;
            } catch (RuntimeException full) {
                throw "full".equals(full.getMessage()) ? Problem.notAllowed("Your plan has no room for more people.") : full;
            }
            db.execute("INSERT INTO platform.sso_person (company_id, user_id, external_id, made_here) VALUES (platform.current_company(), ?::uuid, ?, ?) ON CONFLICT (company_id, user_id) DO UPDATE SET external_id = excluded.external_id", id, text(user.path("externalId")), !known);
            var member = person(db.fetchSingle(PEOPLE + " AND m.user_id = ?::uuid", id));
            if (Boolean.FALSE.equals(yes(user.get("active")))) active(member, false);
            return ResponseEntity.status(201).body(shown(get(member.id())));
        });
    }

    private void active(Person p, boolean active) {
        if (p.active() == active) return;
        if (active) room.onePersonMore();
        db.fetch("SELECT id FROM platform.role WHERE owner FOR UPDATE");
        db.execute("UPDATE platform.membership SET active = ? WHERE id = ?::uuid", active, p.id());
        members.checkOwnerRemains();
        history.add("member", p.id(), "changed", Map.of("active", new History.Change(!active, active), "by", new History.Change(null, "the directory")));
        events.publishEvent(new MemberChanged(p.userId()));
    }

    /** The account belongs to the person, so the directory names only people it brought here itself, and never changes an email address. */
    private void take(Person p, String email, String name, String externalId, Boolean active) {
        if (email != null && !email.equals(p.email())) throw Problem.invalid("An email address belongs to the person's own account and cannot be changed from outside.");
        if (name != null && p.madeHere() && !name.equals(p.name())) db.execute("UPDATE platform.app_user SET name = ? WHERE id = ?::uuid", name.length() > 120 ? name.substring(0, 120) : name, p.userId());
        if (externalId != null) db.execute("INSERT INTO platform.sso_person (company_id, user_id, external_id) VALUES (platform.current_company(), ?::uuid, ?) ON CONFLICT (company_id, user_id) DO UPDATE SET external_id = excluded.external_id", p.userId(), externalId);
        if (active != null) active(p, active);
    }

    @PutMapping("/Users/{id}")
    Map<String, Object> replace(@PathVariable UUID id, @RequestBody JsonNode user, HttpServletRequest request) {
        return in(request, () -> {
            take(get(id), email(user), name(user), text(user.path("externalId")), yes(user.get("active")));
            return shown(get(id));
        });
    }

    @PatchMapping("/Users/{id}")
    Map<String, Object> change(@PathVariable UUID id, @RequestBody JsonNode patch, HttpServletRequest request) {
        return in(request, () -> {
            for (var op : patch.path("Operations")) {
                if (op.path("op").asString("").equalsIgnoreCase("remove")) continue;
                var value = op.path("value");
                switch (op.path("path").asString("").toLowerCase(java.util.Locale.ROOT)) {
                    case "" -> {
                        // Some directories write the whole path as a name.
                        var name = name(value) != null ? name(value) : text(value.path("name.formatted"));
                        take(get(id), email(value), name, text(value.path("externalId")), yes(value.get("active")));
                    }
                    case "active" -> take(get(id), null, null, null, yes(value));
                    case "username" -> take(get(id), text(value) == null ? null : Accounts.clean(value.asString()), null, null, null);
                    case "displayname", "name.formatted" -> take(get(id), null, text(value), null, null);
                    case "externalid" -> take(get(id), null, null, text(value), null);
                    default -> { }
                }
            }
            return shown(get(id));
        });
    }

    @DeleteMapping("/Users/{id}")
    ResponseEntity<Void> remove(@PathVariable UUID id, HttpServletRequest request) {
        return in(request, () -> {
            var p = get(id);
            db.fetch("SELECT id FROM platform.role WHERE owner FOR UPDATE");
            db.execute("DELETE FROM platform.membership WHERE id = ?::uuid", id);
            members.checkOwnerRemains();
            db.execute("DELETE FROM platform.sso_person WHERE user_id = ?::uuid", p.userId());
            history.add("member", id, "removed", Map.of("name", new History.Change(p.name(), null), "by", new History.Change(null, "the directory")));
            events.publishEvent(new MemberChanged(p.userId()));
            return ResponseEntity.<Void>status(204).build();
        });
    }

    // ---- groups are roles

    private String role(UUID id) {
        var row = db.fetchOne("SELECT name FROM platform.role WHERE id = ?::uuid AND NOT owner AND NOT guest", id);
        if (row == null) throw Problem.notFound();
        return row.get(0, String.class);
    }

    private Map<String, Object> group(UUID id, boolean withMembers) {
        var v = new LinkedHashMap<String, Object>();
        v.put("schemas", List.of(CORE + "Group"));
        v.put("id", id);
        v.put("displayName", role(id));
        if (withMembers) v.put("members", db.fetch("SELECT mr.membership_id, u.name FROM platform.membership_role mr JOIN platform.membership m ON m.id = mr.membership_id JOIN platform.app_user u ON u.id = m.user_id WHERE mr.role_id = ?::uuid ORDER BY 1", id)
                .map(r -> Map.of("value", r.get(0, UUID.class), "display", r.get(1, String.class))));
        v.put("meta", Map.of("resourceType", "Group", "location", webUrl + "/api/scim/v2/Groups/" + id));
        return v;
    }

    private static boolean leavesMembersOut(String excluded) { return excluded != null && Arrays.asList(excluded.split("\\s*,\\s*")).contains("members"); }

    @GetMapping("/Groups")
    Map<String, Object> groups(@RequestParam(required = false) String filter, @RequestParam(required = false) Integer startIndex, @RequestParam(required = false) Integer count, @RequestParam(required = false) String excludedAttributes, HttpServletRequest request) {
        return in(request, () -> {
            var by = filter(filter);
            if (by != null && !by[0].equals("displayname")) return list(1, 0, List.of());
            var all = by == null ? db.fetch("SELECT id FROM platform.role WHERE NOT owner AND NOT guest ORDER BY id") : db.fetch("SELECT id FROM platform.role WHERE NOT owner AND NOT guest AND lower(name) = lower(?)", by[1]);
            return page(all.getValues(0, UUID.class), startIndex, count, id -> group(id, !leavesMembersOut(excludedAttributes)));
        });
    }

    @GetMapping("/Groups/{id}")
    Map<String, Object> oneGroup(@PathVariable UUID id, @RequestParam(required = false) String excludedAttributes, HttpServletRequest request) { return in(request, () -> group(id, !leavesMembersOut(excludedAttributes))); }

    private String freeName(String name, UUID except) {
        if (name == null || name.length() > 80) throw Problem.invalid("A group needs a displayName of at most 80 characters.");
        if (db.fetchOne("SELECT 1 FROM platform.role WHERE lower(name) = lower(?) AND id IS DISTINCT FROM ?::uuid LIMIT 1", name, except) != null) throw Problem.conflict("There is already a role with this name.");
        return name;
    }

    /** A new group is a role that may do nothing yet. */
    @PostMapping("/Groups")
    ResponseEntity<Map<String, Object>> addGroup(@RequestBody JsonNode group, HttpServletRequest request) {
        return in(request, () -> {
            var id = companies.addRole(Actor.current().requireCompany(), freeName(text(group.path("displayName")), null), false, Map.of());
            history.add("role", id, "created", Map.of("by", new History.Change(null, "the directory")));
            put(id, ids(group.path("members")), List.of());
            return ResponseEntity.status(201).body(group(id, true));
        });
    }

    private static List<UUID> ids(JsonNode members) {
        var ids = new ArrayList<UUID>();
        for (var m : members.isObject() ? List.of(members) : members) ids.add(UUID.fromString(m.path("value").asString("")));
        return ids;
    }

    private void put(UUID role, List<UUID> in, List<UUID> out) {
        var name = role(role);
        for (var id : new HashSet<>(in)) {
            var p = get(id);
            if (db.execute("INSERT INTO platform.membership_role VALUES (platform.current_company(), ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", id, role) == 1) said(p, new History.Change(null, name));
        }
        for (var id : new HashSet<>(out)) if (db.execute("DELETE FROM platform.membership_role WHERE membership_id = ?::uuid AND role_id = ?::uuid", id, role) == 1) said(get(id), new History.Change(name, null));
    }
    private void said(Person p, History.Change role) {
        history.add("member", p.id(), "changed", Map.of("roles", role, "by", new History.Change(null, "the directory")));
        events.publishEvent(new MemberChanged(p.userId()));
    }
    private List<UUID> within(UUID role) { return db.fetch("SELECT membership_id FROM platform.membership_role WHERE role_id = ?::uuid", role).getValues(0, UUID.class); }
    private void only(UUID role, List<UUID> wanted) { put(role, wanted, within(role).stream().filter(m -> !wanted.contains(m)).toList()); }
    private void rename(UUID role, String name) {
        var before = role(role);
        if (name == null || name.equals(before)) return;
        db.execute("UPDATE platform.role SET name = ? WHERE id = ?::uuid", freeName(name, role), role);
        history.add("role", role, "changed", Map.of("name", new History.Change(before, name)));
    }

    @PutMapping("/Groups/{id}")
    Map<String, Object> replaceGroup(@PathVariable UUID id, @RequestBody JsonNode group, HttpServletRequest request) {
        return in(request, () -> {
            rename(id, text(group.path("displayName")));
            only(id, ids(group.path("members")));
            return group(id, true);
        });
    }

    @PatchMapping("/Groups/{id}")
    ResponseEntity<Void> changeGroup(@PathVariable UUID id, @RequestBody JsonNode patch, HttpServletRequest request) {
        return in(request, () -> {
            role(id);
            for (var op : patch.path("Operations")) {
                var what = op.path("op").asString("").toLowerCase(java.util.Locale.ROOT);
                var path = op.path("path").asString("");
                var value = op.path("value");
                var one = ONE_MEMBER.matcher(path);
                if (what.equals("remove") && one.matches()) put(id, List.of(), List.of(UUID.fromString(one.group(1))));
                else if (path.equalsIgnoreCase("members") || path.isEmpty() && value.has("members")) {
                    var ids = ids(path.isEmpty() ? value.path("members") : value);
                    if (what.equals("remove")) put(id, List.of(), op.has("value") ? ids : within(id));
                    else if (what.equals("replace")) only(id, ids);
                    else put(id, ids, List.of());
                }
                if (!what.equals("remove") && (path.equalsIgnoreCase("displayName") || path.isEmpty())) rename(id, text(path.isEmpty() ? value.path("displayName") : value));
            }
            return ResponseEntity.<Void>status(204).build();
        });
    }

    /** Nobody is in it any more. The role itself stays, because rules and history may name it. */
    @DeleteMapping("/Groups/{id}")
    ResponseEntity<Void> removeGroup(@PathVariable UUID id, HttpServletRequest request) {
        return in(request, () -> {
            put(id, List.of(), within(id));
            return ResponseEntity.<Void>status(204).build();
        });
    }
}
