package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Chats stay quick with 100,000 messages. The limits are generous, as other work runs on the same computer. */
class ChatSizeTest extends IntegrationTest {

    @Test
    void aBigCompanyIsStillQuick() {
        var owner = new ChatDesk(signUp("Big"));
        var ann = new ChatDesk(addMember(owner.who(), "Staff"));
        var ids = new String[40];
        for (int i = 0; i < ids.length; i++) ids[i] = owner.channel(i % 4 == 0 ? "PRIVATE" : "PUBLIC", "Channel " + i, ann.id());
        var hidden = owner.channel("PRIVATE", "Hidden");
        var company = owner.who().companyId().toString();
        everything().sql("""
                INSERT INTO chat.message (company_id, channel_id, seq, change, user_id, client_id, text, created_at)
                SELECT c.company_id, c.id, n, n, ?::uuid, gen_random_uuid(), CASE WHEN n % 500 = 7 THEN 'A rare pineapple order ' ELSE 'An ordinary message about the day ' END || n, now() - make_interval(secs => (2500 - n) * 60)
                  FROM (SELECT * FROM chat.channel WHERE company_id = ?::uuid) c CROSS JOIN generate_series(1, 2500) n""").params(owner.id(), company).update();
        everything().sql("UPDATE chat.channel SET last_seq = 2500, last_change = 2500 WHERE company_id = ?::uuid").param(company).update();
        everything().sql("INSERT INTO chat.mention SELECT company_id, channel_id, id, ?::uuid, seq, false FROM chat.message WHERE company_id = ?::uuid AND seq % 50 = 0").params(ann.id(), company).update();
        everything().sql("ANALYZE chat.message, chat.channel, chat.member, chat.mention").update();
        assertThat(everything().sql("SELECT count(*) FROM chat.message WHERE company_id = ?::uuid").param(company).query(Long.class).single()).isEqualTo(102_500);

        quick("the list with unread counts", 800, () -> {
            var row = ann.row(ids[3]);
            assertThat(row.get("unread").asInt()).isEqualTo(100);
            assertThat(row.get("mentions").asInt()).isEqualTo(50);
        });
        quick("the newest messages", 500, () -> assertThat(ann.texts(ids[3])).hasSize(50));
        quick("messages in the middle", 500, () -> assertThat(ann.who().get("/api/chat/channels/" + ids[3] + "/messages?around=1200").ok().body().get("messages")).hasSize(50));
        quick("a rare word", 800, () -> assertThat(ann.search("pineapple").toString()).contains("pineapple").doesNotContain(hidden));
        quick("a common word", 800, () -> assertThat(ann.search("ordinary")).hasSize(60));
        quick("a word that is nowhere", 800, () -> assertThat(ann.search("submarine")).isEmpty());
        quick("sending", 800, () -> ann.say(ids[3], "One more"));
        quick("catching up", 500, () -> assertThat(ann.who().get("/api/chat/channels/" + ids[5] + "/changes?after=2490").ok().body().get("messages")).hasSize(10));
    }

    /** The best of five tries, so a busy moment of the computer does not count. */
    private static void quick(String what, long most, Runnable work) {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000);
        }
        LoggerFactory.getLogger(ChatSizeTest.class).info("100,000 messages, {}: {} ms", what, best);
        assertThat(best).as(what + " in ms").isLessThan(most);
    }
}
