package com.modulyard.marketing.internal;

import static com.modulyard.contacts.Contacts.CONTACT;
import static com.modulyard.marketing.Marketing.REFERRAL;
import static com.modulyard.marketing.Marketing.REFERRAL_CODE;
import static com.modulyard.marketing.Marketing.REFERRAL_PROGRAMME;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Customers invite friends with an address of their own. A reward is due only after the friend bought and paid. */
@Configuration
class Referrals implements Daily {

    /** @param website people never see this field, so only programs fill it in */
    record Sent(String name, String email, String website) {}
    private record Place(UUID code, UUID customer, String customerEmail, String customerName, String forFriend, int most, UUID owner) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Consents consents;
    private final CrmLink link;
    private final Notifications notifications;
    private final Company.Current companies;

    Referrals(DSLContext db, ObjectProvider<Records> records, Consents consents, CrmLink link, Notifications notifications, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.consents = consents;
        this.link = link;
        this.notifications = notifications;
        this.companies = companies;
    }

    @Bean
    RecordType marketingReferralProgramme() {
        return RecordType.forSetUp(REFERRAL_PROGRAMME, "Referral programme", "Referral programmes", "marketing.referral_programme", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("forFriend", "What the friend gets, as they read it").asRequired(),
                Field.text("forCustomer", "What the customer gets").asRequired(), Field.of("least", "The friend buys for at least, before tax", Kind.MONEY).hiddenInList(), Field.of("withinDays", "Within so many days", Kind.WHOLE_NUMBER).startingWith("90").hiddenInList(),
                Field.of("most", "Most friends for each customer", Kind.WHOLE_NUMBER).startingWith("10").hiddenInList(), Field.of("open", "Friends can join", Kind.YES_NO).startingWith("true")).beforeSave(d -> {
                    d.setIfEmpty("withinDays", 90);
                    d.setIfEmpty("most", 10);
                    if (d.get("withinDays") instanceof Number n && (n.intValue() < 1 || n.intValue() > 730)) d.problem("withinDays", "Enter a number from 1 to 730.");
                    if (d.get("most") instanceof Number n && (n.intValue() < 1 || n.intValue() > 10_000)) d.problem("most", "Enter a number from 1 to 10,000.");
                    if (d.number("least") != null && d.number("least").signum() < 0) d.problem("least", "This cannot be below zero.");
                });
    }

    @Bean
    RecordType marketingReferralCode() {
        return new RecordType(REFERRAL_CODE, "Referral code", "Referral codes", "marketing.referral_code", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Customer", CONTACT).asRequired(), Field.link("programmeId", "Programme", REFERRAL_PROGRAMME).asRequired(),
                Field.of("open", "In use", Kind.YES_NO).startingWith("true"), Field.text("code", "Code").asReadOnly().hiddenInList()).beforeSave(this::checkCode);
    }

    private void checkCode(Draft d) {
        if (d.isNew()) d.set("code", Addresses.code());
        else for (var f : List.of("contactId", "programmeId")) if (d.link(f) != null && !d.link(f).equals(d.before().link(f))) d.problem(f, "A code stays with its customer and programme. Make a new one.");
        if (d.link("contactId") == null || d.link("programmeId") == null) return;
        d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0, String.class));
        if (d.isNew() && db.fetchOne("SELECT 1 FROM marketing.referral_code WHERE contact_id = ?::uuid AND programme_id = ?::uuid LIMIT 1", d.link("contactId"), d.link("programmeId")) != null) d.problem("contactId", "This customer has a code in this programme already.");
    }

    @Bean
    RecordType marketingReferral() {
        return new RecordType(REFERRAL, "Referral", "Referrals", "marketing.referral", "name", Field.text("name", "Friend").asReadOnly().searchable(), Field.of("email", "Email", Kind.EMAIL).asReadOnly().searchable(), Field.link("codeId", "Invited by", REFERRAL_CODE).asReadOnly(),
                Field.choice("state", "State", "JOINED", "Joined", "BOUGHT", "Bought, reward is due", "REWARDED", "Reward given", "REFUSED", "Does not count").asReadOnly(), Field.text("reason", "Look at this").asReadOnly(), Field.link("contactId", "Contact", CONTACT).asReadOnly().hiddenInList(),
                Field.of("joinedOn", "Joined on", Kind.DATE).asReadOnly(), Field.of("boughtOn", "Bought on", Kind.DATE).asReadOnly().hiddenInList()).createdBySystem().sortedBy("-joinedOn")
                .action(new Action("bought", "The friend bought", REFERRAL + ".edit", true, r -> r.is("state", "JOINED") || r.is("state", "REFUSED"), r -> bought(r, companies.get().today())))
                .action(new Action("reward", "Reward was given", REFERRAL + ".edit", true, r -> r.is("state", "BOUGHT"), r -> records.getObject().set(REFERRAL, r.id(), Map.of("state", "REWARDED"), "reward given")))
                .action(new Action("refuse", "Does not count", REFERRAL + ".edit", true, r -> r.is("state", "JOINED") || r.is("state", "BOUGHT"), r -> records.getObject().set(REFERRAL, r.id(), Map.of("state", "REFUSED"), "does not count")));
    }

    private Place open(String code) {
        var r = db.fetchOne("SELECT c.id, k.id, lower(k.email), k.name, p.for_friend, p.most, coalesce(c.owner_id, p.owner_id) FROM marketing.referral_code c JOIN marketing.referral_programme p ON p.id = c.programme_id JOIN contacts.contact k ON k.id = c.contact_id "
                + "WHERE c.code = ? AND c.open AND p.open AND c.archived_at IS NULL AND p.archived_at IS NULL AND k.archived_at IS NULL", code);
        if (r == null) throw Problem.notFound();
        return new Place(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, UUID.class));
    }

    /** ann+1@x.com and a.n.n@gmail.com reach the same person as ann@x.com. */
    static String same(String email) {
        if (email == null) return "";
        int at = email.lastIndexOf('@');
        if (at < 0) return email;
        String name = email.substring(0, at).replaceAll("\\+.*", ""), host = email.substring(at + 1);
        return (host.equals("gmail.com") || host.equals("googlemail.com") ? name.replace(".", "") + "@gmail.com" : name + "@" + host);
    }

    /** The page always says the same, so nobody learns who is a customer. What looks wrong is written down for the team. */
    private void join(Place place, Sent sent, String seenFrom) {
        String name = Texts.line(sent.name()), email = Texts.email(sent.email());
        var problems = new LinkedHashMap<String, String>();
        if (name == null) problems.put("name", "Enter your name.");
        else if (name.length() > 200) problems.put("name", "Use at most 200 characters.");
        if (email == null || !Texts.isEmail(email)) problems.put("email", "Enter a complete email address.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('marketing.referral ' || ?, 0))", Actor.current().requireCompany().toString());
        if (db.fetchOne("SELECT 1 FROM marketing.referral WHERE email = ? LIMIT 1", email) != null) return;
        var known = consents.contactOf(email);
        String refused = null, look = null;
        if (same(email).equals(same(place.customerEmail()))) refused = "This is the customer's own email address.";
        else if (known != null && customer(known)) refused = "Was a customer already.";
        else if (db.fetchSingle("SELECT count(*) FROM marketing.referral WHERE code_id = ?::uuid AND state <> 'REFUSED'", place.code()).get(0, Integer.class) >= place.most()) refused = "This customer brought the most friends already.";
        else if (db.fetchOne("SELECT 1 FROM marketing.referral WHERE code_id = ?::uuid AND seen_from = ? LIMIT 1", place.code(), seenFrom) != null) look = "Another friend joined from the same internet connection.";
        var person = new HashMap<String, Object>(Map.of("name", name, "kind", "PERSON", "email", email));
        person.put("ownerId", place.owner());
        var contact = known != null ? known : refused != null ? null : Actor.withModuleRights(() -> records.getObject().make(CONTACT, person));
        var values = new HashMap<String, Object>(Map.of("name", name, "email", email, "codeId", place.code(), "state", refused == null ? "JOINED" : "REFUSED", "joinedOn", companies.get().today()));
        values.put("reason", refused != null ? refused : look);
        values.put("contactId", contact);
        values.put("ownerId", place.owner());
        var id = Actor.withModuleRights(() -> records.getObject().make(REFERRAL, values));
        db.execute("UPDATE marketing.referral SET seen_from = ? WHERE id = ?::uuid", seenFrom, id);
    }

    private boolean customer(UUID contact) {
        if (db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid AND customer LIMIT 1", contact) != null) return true;
        return link.has("accounting.invoice") && db.fetchOne("SELECT 1 FROM accounting.invoice WHERE contact_id = ?::uuid AND state <> 'DRAFT' LIMIT 1", contact) != null;
    }

    private void bought(Rec r, LocalDate day) {
        records.getObject().set(REFERRAL, r.id(), Map.of("state", "BOUGHT", "boughtOn", day), "bought");
        var about = db.fetchSingle("SELECT c.name, p.for_customer, coalesce(c.owner_id, p.owner_id) FROM marketing.referral_code c JOIN marketing.referral_programme p ON p.id = c.programme_id WHERE c.id = ?::uuid", r.link("codeId"));
        if (about.get(2) != null) notifications.remind(Notifications.Kind.ALERT, List.of(about.get(2, UUID.class)), r.text("name") + " bought. " + about.get(0) + " invited them and gets: " + about.get(1), REFERRAL, r.id());
    }

    /** Paid counts, not only ordered. An invoice that was taken back does not. */
    @Override
    public void run(LocalDate today) {
        if (link.has("accounting.invoice")) for (var r : db.fetch("""
                SELECT f.id, min(i.date) FROM marketing.referral f JOIN marketing.referral_code c ON c.id = f.code_id JOIN marketing.referral_programme p ON p.id = c.programme_id JOIN accounting.invoice i ON i.contact_id = f.contact_id
                 WHERE f.state = 'JOINED' AND f.archived_at IS NULL AND i.kind = 'NORMAL' AND i.state = 'PAID' AND i.net > 0 AND i.net >= coalesce(p.least, 0) AND i.date BETWEEN f.joined_on AND f.joined_on + p.within_days
                   AND NOT EXISTS (SELECT 1 FROM accounting.invoice x WHERE x.against_id = i.id AND x.state <> 'DRAFT') GROUP BY f.id ORDER BY f.id""")) bought(records.getObject().get(REFERRAL, r.get(0, UUID.class)), r.get(1, LocalDate.class));
        // Two weeks more, as an invoice of the last day may be paid later.
        for (var id : db.fetch("SELECT f.id FROM marketing.referral f JOIN marketing.referral_code c ON c.id = f.code_id JOIN marketing.referral_programme p ON p.id = c.programme_id WHERE f.state = 'JOINED' AND f.joined_on + p.within_days + 14 < ?::date", today).getValues(0, UUID.class))
            records.getObject().set(REFERRAL, id, Map.of("state", "REFUSED", "reason", "Did not buy in time."), "did not buy in time");
    }

    @Bean
    Report marketingReferrals() {
        return new Report("marketing.referrals", "Friends brought by customers", "How many friends each customer invited, and how many of them bought.", MarketingTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Customer"), text("Programme"), number("Friends"), number("Bought"), number("Rewards due"), number("Rewards given"), number("Do not count"));
            for (var r : db.fetch("""
                    SELECT c.id, c.name, p.name, count(f.id), count(f.id) FILTER (WHERE f.state IN ('BOUGHT', 'REWARDED')), count(f.id) FILTER (WHERE f.state = 'BOUGHT'), count(f.id) FILTER (WHERE f.state = 'REWARDED'), count(f.id) FILTER (WHERE f.state = 'REFUSED')
                      FROM marketing.referral_code c JOIN marketing.referral_programme p ON p.id = c.programme_id LEFT JOIN marketing.referral f ON f.code_id = c.id AND f.archived_at IS NULL WHERE c.archived_at IS NULL GROUP BY c.id, c.name, p.name ORDER BY 5 DESC, 4 DESC, c.name LIMIT 1000"""))
                sheet.row(0, "/r/" + REFERRAL_CODE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7));
            return sheet.done();
        });
    }

    @RestController
    static class Web {

        record InvitePage(String company, String brand, String from, String gets) {}

        private final Referrals referrals;
        private final TransactionTemplate transaction;
        private final Company.Current companies;
        private final Settings settings;
        private final Addresses addresses;
        private final Throttle throttle;
        private final int sends;

        Web(Referrals referrals, TransactionTemplate transaction, Company.Current companies, Settings settings, Addresses addresses, Throttle throttle, @Value("${modulyard.marketing.form-sends-per-10-minutes:10}") int sends) {
            this.referrals = referrals;
            this.transaction = transaction;
            this.companies = companies;
            this.settings = settings;
            this.addresses = addresses;
            this.throttle = throttle;
            this.sends = sends;
        }

        private <T> T inside(String code, HttpServletRequest request, Supplier<T> work) {
            throttle.use("marketing form", request.getRemoteAddr(), 300);
            try (var ignored = Actor.enter(Actor.system(Addresses.companyOf(code)))) {
                return transaction.execute(s -> {
                    if (settings.off()) throw Problem.notFound();
                    return work.get();
                });
            }
        }

        @GetMapping("/api/open/marketing/invite/{code}")
        InvitePage invitation(@PathVariable String code, HttpServletRequest request) {
            return inside(code, request, () -> {
                var place = referrals.open(code);
                // The first name only: the page is open to anybody who has the address.
                return new InvitePage(companies.get().name(), companies.get().brandColor(), place.customerName().strip().split("\\s+")[0], place.forFriend());
            });
        }

        @PostMapping("/api/open/marketing/invite/{code}")
        void joinByInvitation(@PathVariable String code, @RequestBody Sent sent, HttpServletRequest request) {
            inside(code, request, () -> {
                var place = referrals.open(code);
                if (sent.website() != null && !sent.website().isBlank()) return null;
                throttle.use("marketing send " + place.code(), request.getRemoteAddr(), sends);
                referrals.join(place, sent, HexFormat.of().formatHex(addresses.secretOf("referral " + Actor.current().requireCompany() + " " + request.getRemoteAddr())));
                return null;
            });
        }
    }
}
