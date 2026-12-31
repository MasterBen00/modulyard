package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Kit;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class Companies {

    record Settings(String name, String countryCode, String currencyCode, String timeZone, String numberFormat,
            String dateFormat, int financialYearMonth, String brandColor, String printDetails, String printFooter, String printLayout,
            List<String> modulesOff, boolean setupDone, boolean hasLogo, int version) {}
    record Module(String key, String title, List<String> needs, boolean alwaysOn) {}

    private static final Set<String> ALWAYS_ON = Set.of("platform", "organisation");
    /** The usual first month of the financial year. The setup guide asks people to check it. */
    private static final Map<String, Integer> YEAR_STARTS = Map.of("BD", 7, "PK", 7, "AU", 7, "NP", 7, "IN", 4, "GB", 4, "JP", 4, "CA", 1);

    /** @param signIn true when it can be opened only through the company's own sign-in service, and this session did not come from there */
    record Company(UUID id, String name, boolean signIn) {
        Company(UUID id, String name) { this(id, name, false); }
    }

    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    private final DSLContext db;
    private final History history;
    private final List<ModuleManifest> modules;
    private final Kit kit;
    private final org.springframework.context.ApplicationEventPublisher events;

    Companies(DSLContext db, History history, List<ModuleManifest> modules, Kit kit, org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.db = db;
        this.history = history;
        this.modules = modules;
        this.kit = kit;
    }

    /** The actor must already be the new owner, acting for the new company. */
    @Transactional(propagation = Propagation.MANDATORY)
    void create(String name, String country, String currency, String timeZone, boolean sample) {
        checkCountryAndCurrency(country, currency);
        var zone = timeZone == null ? "UTC" : timeZone;
        checkTimeZone(zone);
        var actor = Actor.current();
        var company = actor.requireCompany();
        db.execute("""
                INSERT INTO platform.company (id, name, country_code, currency_code, number_format, time_zone, financial_year_month, sample, setup_done)
                VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?)
                """, company, name.strip(), country, currency,
                Set.of("BD", "IN", "PK", "NP", "LK").contains(country) ? "south_asian" : "standard", zone,
                YEAR_STARTS.getOrDefault(country, 1), sample, sample);
        var owner = addRole(company, "Owner", true, Map.of());
        for (var ready : ReadyMade.values()) {
            var id = addRole(company, ready.title, false, permissions(modules, ready));
            db.execute("UPDATE platform.role SET ready_made = ? WHERE id = ?::uuid", ready.name(), id);
        }
        db.execute("UPDATE platform.company SET known_modules = ?::text[] WHERE id = ?::uuid", keys(modules), company);
        for (var role : kit.roles()) addRole(company, role.name(), false, role.choose(modules));
        addMember(actor.userId(), owner);
        history.add("company", company, "created");
    }

    void addMember(UUID userId, UUID roleId) { join(userId, roleId); }

    /** Somebody without a role yet, who may do nothing. */
    void addMember(UUID userId) { join(userId, null); }

    private void join(UUID userId, UUID roleId) {
        var company = Actor.current().requireCompany();
        var membership = db.fetchSingle("""
                INSERT INTO platform.membership (company_id, user_id) VALUES (?::uuid, ?::uuid) RETURNING id
                """, company, userId).get(0, UUID.class);
        if (roleId != null) db.execute("INSERT INTO platform.membership_role VALUES (?::uuid, ?::uuid, ?::uuid)", company, membership, roleId);
        history.add("member", membership, "joined");
        events.publishEvent(new com.modulyard.platform.MemberChanged(userId));
    }

    UUID addRole(UUID company, String name, boolean owner, Map<String, Scope> permissions) {
        var id = db.fetchSingle("INSERT INTO platform.role (company_id, name, owner) VALUES (?::uuid, ?, ?) RETURNING id",
                company, name, owner).get(0, UUID.class);
        permissions.forEach((key, scope) -> db.execute(
                "INSERT INTO platform.role_permission VALUES (?::uuid, ?::uuid, ?, ?)", company, id, key, scope.name()));
        return id;
    }

    /** The roles every company starts with, beside the owner. */
    private enum ReadyMade {
        MANAGER("Manager") {
            @Override Scope scope(ModuleManifest module, ModuleManifest.Permission p) {
                return p.staff() == ModuleManifest.Staff.SECRET ? null : !module.key().equals("platform") || p.key().equals(PlatformModule.VIEW_MEMBERS) ? Scope.ALL : null;
            }
        },
        STAFF("Staff") {
            @Override Scope scope(ModuleManifest module, ModuleManifest.Permission p) {
                boolean edit = p.key().endsWith(".edit");
                boolean create = p.key().endsWith(".create");
                boolean view = p.key().endsWith(".view");
                if (module.key().equals("platform") || module.restricted() || p.staff() == ModuleManifest.Staff.NOTHING || p.staff() == ModuleManifest.Staff.SECRET) return null;
                if (p.staff() == ModuleManifest.Staff.OWN) return view || create || edit ? Scope.OWN : null;
                // Only records. Margins, reports and the like have an unscoped permission of their own.
                return p.scoped() && view || create ? Scope.ALL : edit ? Scope.OWN : null;
            }
        },
        /** Sees the books and what they come from, with reports, and changes nothing. */
        AUDITOR("Auditor") {
            private static final java.util.Set<String> BOOKS = java.util.Set.of("contacts", "catalogue", "accounting", "inventory", "purchasing", "sales", "assets", "pos", "subscriptions");

            @Override Scope scope(ModuleManifest module, ModuleManifest.Permission p) {
                return BOOKS.contains(module.key()) && p.staff() != ModuleManifest.Staff.SECRET && (p.key().endsWith(".view") || p.key().endsWith(".see")) ? Scope.ALL : null;
            }
        };

        final String title;
        ReadyMade(String title) { this.title = title; }
        abstract Scope scope(ModuleManifest module, ModuleManifest.Permission permission);
    }

    private static Map<String, Scope> permissions(List<ModuleManifest> modules, ReadyMade role) {
        var chosen = new LinkedHashMap<String, Scope>();
        for (var module : modules) for (var permission : module.permissions()) {
            var scope = role.scope(module, permission);
            if (scope != null) chosen.put(permission.key(), permission.scoped() ? scope : Scope.ALL);
        }
        return chosen;
    }

    private static Object keys(List<ModuleManifest> modules) { return modules.stream().map(ModuleManifest::key).toArray(String[]::new); }

    /** Companies in which some module of the app was never seen. Works for all companies, so only the app itself asks for it. */
    List<UUID> withNewModules() {
        db.execute("SELECT set_config('modulyard.worker', 'on', true)");
        return db.fetch("SELECT id FROM platform.company WHERE NOT known_modules @> ?::text[]", keys(modules)).getValues(0, UUID.class);
    }

    /** Gives the ready-made roles the usual rights of modules that were added to the app after the company was made. What the company chose for other modules stays. */
    void welcomeNewModules() {
        var company = Actor.current().requireCompany();
        var known = List.of(db.fetchSingle("SELECT known_modules FROM platform.company WHERE id = ?::uuid FOR UPDATE", company).get(0, String[].class));
        var added = modules.stream().filter(m -> !known.contains(m.key())).toList();
        if (added.isEmpty()) return;
        for (var role : db.fetch("SELECT id, ready_made FROM platform.role WHERE ready_made IS NOT NULL")) {
            var id = role.get(0, UUID.class);
            int given = 0;
            for (var p : permissions(added, ReadyMade.valueOf(role.get(1, String.class))).entrySet()) {
                given += db.execute("INSERT INTO platform.role_permission VALUES (?::uuid, ?::uuid, ?, ?) ON CONFLICT DO NOTHING", company, id, p.getKey(), p.getValue().name());
            }
            if (given > 0) history.add("role", id, "got the usual rights for " + String.join(", ", added.stream().map(ModuleManifest::title).toList()));
        }
        db.execute("UPDATE platform.company SET known_modules = known_modules || ?::text[] WHERE id = ?::uuid", keys(added), company);
    }

    @Transactional(readOnly = true)
    List<Company> mine() {
        return db.resultQuery("""
                SELECT c.id, c.name, c.sso_only AND s.only_company IS NULL AND NOT EXISTS (SELECT 1 FROM platform.membership_role mr JOIN platform.role r ON r.id = mr.role_id WHERE mr.membership_id = m.id AND r.owner)
                  FROM platform.company c LEFT JOIN platform.user_session s ON s.id = ?::uuid
                  JOIN platform.membership m ON m.company_id = c.id AND m.active
                 WHERE m.user_id = ?::uuid AND (c.trial_by IS NULL OR c.trial_by = m.user_id) AND (s.only_company IS NULL OR s.only_company IN (c.id, c.trial_of)) ORDER BY c.trial_of IS NOT NULL, c.name, c.id
                """, Actor.current().sessionId(), Actor.current().userId()).fetch(r -> new Company(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class)));
    }

    @Transactional(readOnly = true)
    boolean held() {
        return db.fetchSingle("SELECT held_at IS NOT NULL FROM platform.company WHERE id = ?::uuid", Actor.current().requireCompany()).get(0, Boolean.class);
    }

    /** The real company of this copy, or null. */
    @Transactional(readOnly = true)
    Company real() {
        return db.resultQuery("SELECT r.id, r.name FROM platform.company c JOIN platform.company r ON r.id = c.trial_of WHERE c.id = ?::uuid", Actor.current().requireCompany()).fetchOne(r -> new Company(r.get(0, UUID.class), r.get(1, String.class)));
    }

    @Transactional(readOnly = true)
    Settings settings() {
        return db.resultQuery("""
                SELECT name, country_code, currency_code, time_zone, number_format, date_format,
                       financial_year_month, brand_color, print_details, print_footer, print_layout, modules_off, setup_done, logo IS NOT NULL, version
                  FROM platform.company WHERE id = ?::uuid
                """, Actor.current().requireCompany()).fetchSingle(r -> new Settings(r.get(0, String.class),
                        r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class),
                        r.get(5, String.class), r.get(6, Integer.class), r.get(7, String.class), r.get(8, String.class),
                        r.get(9, String.class), r.get(10, String.class), List.of(r.get(11, String[].class)), r.get(12, Boolean.class),
                        r.get(13, Boolean.class), r.get(14, Integer.class)));
    }

    @Transactional
    Settings change(Settings next) {
        Actor.current().require(PlatformModule.EDIT_COMPANY);
        checkCountryAndCurrency(next.countryCode(), next.currencyCode());
        checkTimeZone(next.timeZone());
        checkModules(Set.copyOf(next.modulesOff()));
        var before = settings();
        int changed = db.execute("""
                UPDATE platform.company SET name = ?, country_code = ?, currency_code = ?, time_zone = ?, number_format = ?,
                       date_format = ?, financial_year_month = ?, brand_color = ?, print_details = ?, print_footer = ?,
                       print_layout = ?, modules_off = ?::text[], setup_done = ?, version = version + 1
                 WHERE id = ?::uuid AND version = ?
                """, next.name().strip(), next.countryCode(), next.currencyCode(), next.timeZone(), next.numberFormat(),
                next.dateFormat(), next.financialYearMonth(), next.brandColor().toLowerCase(Locale.ROOT),
                next.printDetails().strip(), next.printFooter().strip(), next.printLayout(), next.modulesOff().stream().sorted().toArray(String[]::new), next.setupDone(),
                Actor.current().companyId(), next.version());
        if (changed == 0) throw Problem.conflict("Someone else changed these settings. Reload to see their version.");
        com.modulyard.platform.Company.Current.changed();
        var after = settings();
        var changes = new LinkedHashMap<String, History.Change>();
        for (var part : Settings.class.getRecordComponents()) {
            try {
                Object from = part.getAccessor().invoke(before), to = part.getAccessor().invoke(after);
                if (!part.getName().equals("version") && !part.getName().equals("hasLogo") && !from.equals(to)) changes.put(part.getName(), new History.Change(from, to));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        if (!changes.isEmpty()) history.add("company", Actor.current().companyId(), "changed", changes);
        return after;
    }

    private static void checkTimeZone(String zone) {
        if (!java.time.ZoneId.getAvailableZoneIds().contains(zone)) throw Problem.invalidField("timeZone", "Choose a time zone from the list.");
    }

    List<Module> modules() {
        return modules.stream().map(m -> new Module(m.key(), m.title(), m.needs(), ALWAYS_ON.contains(m.key()))).toList();
    }

    /** Turning a module off hides it and stops its API. Its records stay, and come back when it is turned on. */
    void checkModules(Set<String> off) {
        for (var key : off) {
            if (ALWAYS_ON.contains(key) || modules.stream().noneMatch(m -> m.key().equals(key))) throw Problem.invalidField("modulesOff", "This module cannot be turned off.");
        }
        for (var module : modules) if (!off.contains(module.key())) for (var need : module.needs()) {
            if (off.contains(need)) throw Problem.invalidField("modulesOff", module.title() + " needs "
                    + modules.stream().filter(m -> m.key().equals(need)).findFirst().orElseThrow().title() + ".");
        }
    }

    record Logo(byte[] content, String type) {}

    @Transactional(readOnly = true)
    Logo logo() {
        return db.fetchSingle("SELECT logo, logo_type FROM platform.company WHERE id = ?::uuid", Actor.current().requireCompany())
                .map(r -> r.get(0) == null ? null : new Logo(r.get(0, byte[].class), r.get(1, String.class)));
    }

    /** @param logo null to remove it */
    @Transactional
    void setLogo(byte[] logo) {
        Actor.current().require(PlatformModule.EDIT_COMPANY);
        String type = null;
        if (logo != null) {
            if (logo.length > 500_000) throw Problem.invalidField("file", "Use a picture smaller than 500 KB.");
            type = logo.length > 8 && (logo[0] & 0xff) == 0x89 && logo[1] == 'P' && logo[2] == 'N' ? "image/png"
                    : logo.length > 3 && (logo[0] & 0xff) == 0xff && (logo[1] & 0xff) == 0xd8 ? "image/jpeg" : null;
            if (type == null) throw Problem.invalidField("file", "Use a PNG or JPEG picture.");
        }
        db.execute("UPDATE platform.company SET logo = ?, logo_type = ?, version = version + 1 WHERE id = ?::uuid", logo, type, Actor.current().companyId());
        history.add("company", Actor.current().companyId(), logo == null ? "logo removed" : "logo changed");
    }

    static void checkCountryAndCurrency(String country, String currency) {
        if (!COUNTRIES.contains(country)) throw Problem.invalidField("countryCode", "Choose a country from the list.");
        try {
            Currency.getInstance(currency);
        } catch (IllegalArgumentException e) {
            throw Problem.invalidField("currencyCode", "Choose a currency from the list.");
        }
    }
}
