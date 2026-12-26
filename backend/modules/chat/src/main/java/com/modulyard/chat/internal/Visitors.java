package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Guests;
import com.modulyard.platform.Problem;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** People from outside who take part in a private channel until a day. The database itself hides every other chat from them. */
@RestController
@RequestMapping("/api/chat/guests")
class Visitors implements Daily {

    private static final String ROLE = "Chat guest";
    private static final int LONGEST_DAYS = 366;

    record Invite(UUID channel, String email, LocalDate until) {}
    record Until(LocalDate until) {}
    /** @param name null while the invitation waits */
    record Guest(UUID id, String email, String name, LocalDate until, boolean over, String by, String chat) {}

    private final DSLContext db;
    private final Channels channels;
    private final Guests guests;
    private final Company.Current companies;

    Visitors(DSLContext db, Channels channels, Guests guests, Company.Current companies) {
        this.db = db;
        this.channels = channels;
        this.guests = guests;
        this.companies = companies;
    }

    private static void allowed() { ChatTypes.person().require(ChatTypes.INVITE); }

    /** The end of the last day, in the time zone of the company. */
    private OffsetDateTime end(LocalDate last) {
        var today = companies.get().today();
        if (last == null || last.isBefore(today)) throw Problem.invalidField("until", "Choose the last day, today or later.");
        if (last.isAfter(today.plusDays(LONGEST_DAYS))) throw Problem.invalidField("until", "Choose a day within one year. You can move it later.");
        return last.plusDays(1).atStartOfDay(companies.get().timeZone()).toOffsetDateTime();
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Guest> all() {
        allowed();
        var zone = companies.get().timeZone();
        // The name of a private channel is shown only to somebody in it.
        return db.fetch("""
                SELECT g.id, g.email, u.name, g.until, g.until <= now(), i.name, (SELECT c.name FROM chat.channel c WHERE c.id = g.channel_id)
                  FROM chat.guest g LEFT JOIN platform.app_user u ON u.id = g.user_id JOIN platform.app_user i ON i.id = g.invited_by ORDER BY g.until <= now(), g.until, g.email LIMIT 500""")
                .map(r -> new Guest(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class).minusSeconds(1).atZoneSameInstant(zone).toLocalDate(), r.get(4, Boolean.class), r.get(5, String.class), r.get(6, String.class)));
    }

    @PostMapping
    @Transactional
    public void invite(@RequestBody Invite wish) {
        allowed();
        var place = channels.place(wish.channel(), true);
        if (!place.kind().equals("PRIVATE")) throw Problem.invalid("Guests can only join a private channel.");
        if (!place.mayManage()) throw Problem.notAllowed("Only a manager of this channel can invite a guest.");
        if (place.archived()) throw Problem.invalid("This channel is archived.");
        var until = end(wish.until());
        var email = wish.email() == null ? "" : wish.email().strip().toLowerCase(java.util.Locale.ROOT);
        guests.invite(email, ROLE, Set.of(ChatTypes.USE), "the chat \"" + place.name() + "\"");
        // Somebody whose earlier invitation ran out can be invited again.
        db.execute("DELETE FROM chat.guest WHERE email = ? AND user_id IS NULL", email);
        db.execute("INSERT INTO chat.guest (company_id, email, channel_id, until, invited_by) VALUES (platform.current_company(), ?, ?::uuid, ?::timestamptz, ?::uuid)", email, wish.channel(), until, Actor.current().userId());
    }

    @PutMapping("/{id}")
    @Transactional
    public void change(@PathVariable UUID id, @RequestBody Until next) {
        allowed();
        // Whoever was ended by the app is suspended. Letting them in again is for whoever manages the people of the company.
        if (db.execute("UPDATE chat.guest SET until = ?::timestamptz WHERE id = ?::uuid AND until > now()", end(next.until()), id) == 0) throw Problem.conflict("This guest's time is over. Let them in again under Settings, People.");
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void end(@PathVariable UUID id) {
        allowed();
        var guest = db.fetchOne("SELECT email, user_id FROM chat.guest WHERE id = ?::uuid", id);
        if (guest == null) throw Problem.notFound();
        if (guest.get(1) == null) {
            guests.withdraw(guest.get(0, String.class));
            db.execute("DELETE FROM chat.guest WHERE id = ?::uuid", id);
        } else over(id, guest.get(1, UUID.class));
    }

    private void over(UUID id, UUID person) {
        db.execute("UPDATE chat.guest SET until = least(until, now()) WHERE id = ?::uuid", id);
        guests.end(person);
    }

    /** From the last moment on the database shows them nothing. This also closes their way into the company. */
    @Override
    @Transactional
    public void run(LocalDate today) {
        for (var g : db.fetch("SELECT g.id, g.user_id FROM chat.guest g JOIN platform.membership m ON m.user_id = g.user_id AND m.company_id = platform.current_company() WHERE g.until <= now() AND m.active")) over(g.get(0, UUID.class), g.get(1, UUID.class));
    }
}
