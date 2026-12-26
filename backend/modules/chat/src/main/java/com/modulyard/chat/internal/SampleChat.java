package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Invented talk between the sample owner and two invented colleagues. Nobody is alerted. */
@Component
class SampleChat implements SampleData.Part {

    private final DSLContext db;
    private final Channels channels;
    private final Writing writing;
    private final Records records;
    private final ObjectProvider<RecordType> types;
    private final SampleData.People people;

    SampleChat(DSLContext db, Channels channels, Writing writing, Records records, ObjectProvider<RecordType> types, SampleData.People people) {
        this.db = db;
        this.channels = channels;
        this.writing = writing;
        this.records = records;
        this.types = types;
        this.people = people;
    }

    /** After all others, as it shares a record of theirs. */
    @Override public int order() { return 200; }

    @Override
    public void load(String companyName) {
        var me = Actor.current().userId();
        boolean harbour = companyName.startsWith("Harbour");
        var one = people.colleague(harbour ? "Nadia Rahman" : "Olivia Hart");
        var two = people.colleague(harbour ? "Karim Hossain" : "Tom Reed");
        var both = List.of(one, two);

        var general = channels.start(new Channels.New("PUBLIC", "general", "Everyday things for everyone", both, null, null));
        say(general, me, 2900, "Good morning! This is where we talk about *everyday things*. Start a thread when a question gets longer.", null);
        var question = say(general, one, 1500, harbour ? "The van is at the garage until noon. Can the *Gulshan* delivery wait?" : "The printer needs new ink. Shall I order the *large* pack?", null);
        say(general, me, 1490, harbour ? "Yes, I called them. After 14:00 is fine." : "Yes please, the large one.", question);
        say(general, two, 1480, harbour ? "I can load it at 13:30." : "And A3 paper, we are nearly out.", question);
        react(general, question, me, "👍");
        react(general, question, two, "👍");
        say(general, two, 95, "What we need before Thursday:\n- the new price list\n- photos of the shelves\n- the opening hours for the holidays", null);
        say(general, one, 40, "The holiday hours are ready. I will send them today.", null);

        var news = channels.start(new Channels.New("ANNOUNCEMENT", "announcements", "News from the office", List.of(), null, null));
        pin(say(news, me, 4300, "The office closes at 15:00 this Thursday. Please finish urgent orders before that.", null), news, me);

        var team = channels.start(new Channels.New("PRIVATE", harbour ? "warehouse move" : "studio move", "Plans that are not for everyone yet", both, null, null));
        say(team, me, 700, "This channel is private: only the three of us can read it.", null);
        var offer = say(team, two, 650, harbour ? "The second offer for the new warehouse came in. It is lower, but the lease is longer." : "The second offer for the new studio came in. It is lower, but the lease is longer.", null);
        react(team, offer, one, "👀");
        if (types.stream().anyMatch(t -> t.key().equals("contacts.contact"))) {
            var contact = records.find("contacts.contact", new Records.Query(null, List.of(), "name", false, 0, 1)).rows();
            if (!contact.isEmpty()) writing.link(team, say(team, me, 600, "Here are the details to call them.", null), new Writing.Link("contacts.contact", contact.getFirst().id()), null);
        }

        var direct = channels.direct(List.of(one));
        say(direct, one, 130, "Do you have five minutes this afternoon?", null);
        say(direct, me, 125, "Sure, at 16:00?", null);
        say(direct, one, 20, "Perfect. I will bring the numbers.", null);

        db.execute("UPDATE chat.member m SET read_seq = c.last_seq FROM chat.channel c WHERE c.company_id = m.company_id AND c.id = m.channel_id AND (m.user_id <> ?::uuid OR c.id = ANY(?::uuid[]))", me, new UUID[] {news, team});
        db.execute("UPDATE chat.member SET read_seq = 2 WHERE channel_id = ANY(?::uuid[]) AND user_id = ?::uuid", new UUID[] {general, direct}, me);
    }

    /** Like sending, for a person and a time of choice. */
    private UUID say(UUID channel, UUID person, int minutesAgo, String text, UUID replyTo) {
        var next = db.fetchSingle("UPDATE chat.channel SET last_seq = last_seq + 1, last_change = last_change + 1, last_at = now() - make_interval(mins => ?) WHERE id = ?::uuid RETURNING last_seq, last_change", minutesAgo, channel);
        var id = db.fetchSingle("INSERT INTO chat.message (company_id, channel_id, seq, change, user_id, client_id, text, reply_to, created_at) VALUES (platform.current_company(), ?::uuid, ?, ?, ?::uuid, gen_random_uuid(), ?, ?::uuid, now() - make_interval(mins => ?)) RETURNING id",
                channel, next.get(0), next.get(1), person, text, replyTo, minutesAgo).get(0, UUID.class);
        if (replyTo != null) {
            db.execute("UPDATE chat.message SET reply_count = reply_count + 1, last_reply_seq = ?, last_reply_at = now() - make_interval(mins => ?) WHERE id = ?::uuid", next.get(0), minutesAgo, replyTo);
            db.execute("INSERT INTO chat.thread_reader (company_id, channel_id, root_id, user_id, read_seq) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT DO NOTHING", channel, replyTo, person, next.get(0));
        }
        return id;
    }

    private void react(UUID channel, UUID message, UUID person, String emoji) {
        db.execute("INSERT INTO chat.reaction (company_id, channel_id, message_id, user_id, emoji) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?)", channel, message, person, emoji);
    }

    private void pin(UUID message, UUID channel, UUID person) {
        db.execute("UPDATE chat.message SET pinned_at = now(), pinned_by = ?::uuid WHERE id = ?::uuid AND channel_id = ?::uuid", person, message, channel);
    }
}
