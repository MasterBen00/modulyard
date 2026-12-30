package com.modulyard;

import static com.modulyard.RentalDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A restaurant, a school and a repair shop write to phones, when the company wants that and has a service for it. */
class TextsToPeopleTest extends IntegrationTest {

    @Autowired private JobWorker worker;

    private static void connect(Browser owner) { owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "a", "key", "k"))).ok(); }
    private static List<String> texts(Browser owner) {
        return everything().sql("SELECT reference FROM platform.connection_call WHERE company_id = ? AND kind = 'SMS' ORDER BY id").param(owner.companyId()).query(String.class).list();
    }

    @Test
    void theTableIsReady() {
        var r = new RestaurantDesk(signUp("Texting restaurant"));
        connect(r.owner);
        var quiet = Fill.add(r.owner, "restaurant.waiting", with("name", "Quiet", "people", 2, "phone", "+880 1712-345678"));
        r.act("restaurant.waiting", quiet, "call").ok();
        assertThat(texts(r.owner)).as("not switched on").isEmpty();
        r.settings("texts", true);
        var guest = Fill.add(r.owner, "restaurant.waiting", with("name", "Vera", "people", 2, "phone", "+880 1712-345678"));
        r.act("restaurant.waiting", guest, "call").ok();
        r.act("restaurant.waiting", Fill.add(r.owner, "restaurant.waiting", with("name", "No phone", "people", 2)), "call").ok();
        worker.runWaiting();
        assertThat(texts(r.owner)).containsExactly("waiting " + guest);
    }

    @Test
    void aChildIsMissing() {
        var s = new SchoolDesk(signUp("Texting school"));
        connect(s.owner);
        s.settings("texts", true);
        // A father with a phone only is told too.
        var father = Fill.add(s.owner, "contacts.contact", with("name", "Phone only", "kind", "PERSON", "phone", "+880 1712-345678"));
        var ada = s.enrol(s.student("Ada", "guardians", List.of(with("contactId", father, "relation", "FATHER", "news", true), with("contactId", s.parent, "relation", "OTHER", "news", true))));
        s.mark(0, ada, "ABSENT").ok();
        s.mark(0, ada, "ABSENT").ok();
        assertThat(texts(s.owner)).singleElement().asString().endsWith(father);
        assertThat(mails(s.email, "Ada is not at school")).isEqualTo(1);
    }

    @Test
    void theRepairIsReady() {
        var r = new RepairsDesk(signUp("Texting repairs"));
        connect(r.owner);
        r.settings("texts", true);
        var job = r.take("350000000000001");
        r.act(RepairsDesk.JOB, job, "quote").ok();
        assertThat(texts(r.owner)).hasSize(1);
        r.post(job, "yes", "by", "Ada").ok();
        r.post(job, "ready", "outcome", "FIXED").ok();
        assertThat(texts(r.owner)).allMatch(t -> t.startsWith("repair " + job));
    }

    private static int mails(String to, String subject) { return everything().sql("SELECT count(*)::int FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' = ?").param(to).param(subject).query(Integer.class).single(); }
}
