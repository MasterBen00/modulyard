package com.modulyard.garage.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.connections.Texting;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** What the owners of cars read. */
@Component
class Letters {

    private final DSLContext db;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Settings settings;
    private final ObjectProvider<Notifications> notifications;
    private final Texting texting;
    private final String webUrl;

    Letters(DSLContext db, Company.Current companies, Jobs jobs, Settings settings, ObjectProvider<Notifications> notifications, Texting texting, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.companies = companies;
        this.jobs = jobs;
        this.settings = settings;
        this.notifications = notifications;
        this.texting = texting;
        this.webUrl = webUrl;
    }

    String book() { return webUrl + "/book-a-visit/" + Actor.current().requireCompany(); }
    /** The page of a car. Its file has to be there. */
    String car(UUID device) { return webUrl + "/car/" + Actor.current().requireCompany() + "/" + db.fetchSingle("SELECT key FROM garage.vehicle WHERE device_id = ?::uuid", device).get(0); }
    String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }
    private boolean mail(UUID device, String subject, String text) {
        var to = db.fetchSingle("SELECT c.email, c.name FROM repairs.device d JOIN contacts.contact c ON c.id = d.contact_id WHERE d.id = ?::uuid", device);
        if (to.get(0) == null) return false;
        jobs.add(Email.KIND, new Email(to.get(0, String.class), subject.replaceAll("[\\s\\p{Cntrl}]+", " "), "Hello " + to.get(1) + ",\n\n" + text + "\n\n" + companies.get().name()));
        return true;
    }
    private String thing(UUID device) { return db.fetchSingle("SELECT name FROM repairs.device WHERE id = ?::uuid", device).get(0, String.class); }

    void booked(UUID device, OffsetDateTime at, boolean waits, String car, String repair) {
        mail(device, "Your visit on " + companies.get().moment(at), "we expect your " + thing(device) + " on " + companies.get().moment(at) + "." + (waits ? " You can wait here while we work." : "") + (car == null ? "" : "\n\n" + car) + "\n\nThe page of this visit:\n" + repair + "\n\nEverything about your car:\n" + car(device));
    }
    /** @return whether anybody was told */
    boolean checked(UUID device, UUID job, int red, int amber, BigDecimal offered) {
        var words = red + amber == 0 ? "we looked at your " + thing(device) + ", and everything is in order." : "we looked at your " + thing(device) + ". " + (red > 0 ? red + (red == 1 ? " thing needs" : " things need") + " work now. " : "") + (amber > 0 ? amber + (amber == 1 ? " thing wears" : " things wear") + " and will need work soon. " : "")
                + (offered.signum() > 0 ? "\n\nPlease tell us what we may do. You see photos and prices here:" : "\n\nYou see everything here:");
        var phone = red + amber > 0 && offered.signum() > 0 ? db.fetchSingle("SELECT c.phone FROM repairs.device d JOIN contacts.contact c ON c.id = d.contact_id WHERE d.id = ?::uuid", device).get(0, String.class) : null;
        boolean texts = phone != null && db.fetchOne("SELECT 1 FROM repairs.settings WHERE texts LIMIT 1") != null;
        if (texts) texting.send(phone, "We checked your " + thing(device) + ". Please tell us what we may do: " + car(device) + " " + companies.get().name(), "car check " + job + " " + OffsetDateTime.now().toEpochSecond());
        return mail(device, "The check of your " + thing(device), words + (red + amber == 0 ? "\n\nYou see the list here:" : "") + "\n" + car(device)) || texts;
    }
    boolean due(UUID device, List<String> what) {
        return mail(device, "Your " + thing(device) + ": something is due", "please think of this on your " + thing(device) + ":\n\n- " + String.join("\n- ", what) + "\n\n" + (settings.get().pageOpen() ? "Choose a time that suits you:\n" + book() : "Call us or write to us, and we find a time that suits you.") + "\n\nEverything about your car:\n" + car(device));
    }
    boolean tyres(UUID device, String season, String number) {
        return mail(device, "Time for your " + season + " tyres", "your " + season + " tyres are here with us, number " + number + ". It is time to change them on your " + thing(device) + ".\n\n" + (settings.get().pageOpen() ? "Choose a time that suits you:\n" + book() : "Call us or write to us, and we find a time that suits you."));
    }
    /** Tells the person who looks after this repair. */
    void staff(UUID job, String text, String type, UUID id) {
        var who = db.fetchSingle("SELECT coalesce(technician_id, owner_id) FROM repairs.job WHERE id = ?::uuid", job).get(0, UUID.class);
        if (who != null) notifications.getObject().send(Notifications.Kind.ALERT, List.of(who), text, type, id);
    }
}
