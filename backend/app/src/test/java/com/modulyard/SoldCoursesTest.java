package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Courses that open when an invoice is paid, and close when it is not any more. */
class SoldCoursesTest extends IntegrationTest {

    private static final String INVOICE = "accounting.invoice", ENROLMENT = "learning.enrolment";

    @Autowired JobWorker worker;

    private String pay(Books books, String contact, String invoice, Object amount) {
        return books.post("accounting.receipt", Map.of("contactId", contact, "accountId", books.account("1020"), "amount", amount, "lines", List.of(Map.of("documentId", invoice, "amount", amount))));
    }

    private List<String> states(Browser owner) { return owner.post("/api/records/" + ENROLMENT + "/find", Map.of("sort", "createdAt")).ok().body().get("rows").findValuesAsString("state"); }

    @Test
    void payingOpensACourseAndTakingItBackCloses() {
        var d = new LearningDesk(signUp("Course shop"));
        var owner = d.owner;
        var books = new Books(owner);
        var course = d.course("Ladders", LearningDesk.content(false, LearningDesk.page("Read")));
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Place", "symbol", "p", "decimals", 0));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Ladder course", "kind", "SERVICE", "unitId", unit, "state", "ACTIVE"));
        Fill.add(owner, "learning.offer", Map.of("name", "Ladders for a month", "itemId", item, "days", 30, "active", true, "courses", List.of(Map.of("courseId", course))));
        var person = Fill.add(owner, "contacts.contact", Map.of("name", "Ada Example", "kind", "PERSON", "customer", true, "email", "ada-buys@example.test"));
        var line = Map.of("itemId", item, "description", "Ladder course", "quantity", 1, "price", 40, "accountId", books.account("4000"));

        var invoice = books.post(INVOICE, Map.of("contactId", person, "lines", List.of(line)));
        worker.runWaiting();
        assertThat(states(owner)).isEmpty();
        var receipt = pay(books, person, invoice, 40);
        worker.runWaiting();
        assertThat(states(owner)).containsExactly("ACTIVE");
        var row = owner.post("/api/records/" + ENROLMENT + "/find", Map.of()).ok().body().get("rows").get(0);
        assertThat(row.toString()).contains(LocalDate.now().plusDays(29).toString());

        // A second month is added to the end of the first.
        pay(books, person, books.post(INVOICE, Map.of("contactId", person, "lines", List.of(line))), 40);
        worker.runWaiting();
        assertThat(owner.post("/api/records/" + ENROLMENT + "/find", Map.of()).ok().body().get("rows").get(0).toString()).contains(LocalDate.now().plusDays(59).toString());
        books.act("accounting.receipt", receipt, "reverse").ok();
        worker.runWaiting();
        assertThat(states(owner)).containsExactly("ACTIVE");
        assertThat(owner.post("/api/records/" + ENROLMENT + "/find", Map.of()).ok().body().get("rows").get(0).toString()).contains(LocalDate.now().plusDays(29).toString());

        // A credit note that settles an unpaid invoice is no payment, and one for the paid invoice ends the course.
        for (var one : owner.post("/api/records/" + INVOICE + "/find", Map.of()).ok().body().get("rows").findValuesAsString("id")) {
            books.act(INVOICE, one, "credit").ok();
        }
        for (var note : owner.post("/api/records/" + INVOICE + "/find", Map.of("filters", List.of(Map.of("field", "state", "operator", "is", "value", "DRAFT")))).ok().body().get("rows").findValuesAsString("id")) books.act(INVOICE, note, "post").ok();
        worker.runWaiting();
        assertThat(states(owner)).containsExactly("STOPPED");
    }

    @Test
    void anOrganisationHandsOutItsPlaces() {
        var d = new LearningDesk(signUp("Places shop"));
        var owner = d.owner;
        var books = new Books(owner);
        var content = LearningDesk.content(false, LearningDesk.page("Read"));
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Place", "symbol", "p", "decimals", 0));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Both courses", "kind", "SERVICE", "unitId", unit, "state", "ACTIVE"));
        Fill.add(owner, "learning.offer", Map.of("name", "Both", "itemId", item, "active", true, "courses", List.of(Map.of("courseId", d.course("One", content)), Map.of("courseId", d.course("Two", content)))));
        var firm = Fill.add(owner, "contacts.contact", Map.of("name", "Harbour Ltd", "kind", "ORGANISATION", "customer", true, "email", "harbour-buys@example.test"));
        pay(books, firm, books.post(INVOICE, Map.of("contactId", firm, "lines", List.of(Map.of("itemId", item, "description", "Both", "quantity", 2, "price", 10, "accountId", books.account("4000"))))), 20);
        worker.runWaiting();
        assertThat(states(owner)).isEmpty();
        var text = everything().sql("SELECT payload->>'text' FROM platform.job WHERE company_id = ? AND payload->>'to' = 'harbour-buys@example.test' ORDER BY id DESC LIMIT 1").param(owner.companyId()).query(String.class).single();
        var at = "/api/open/learning/places/" + text.replaceAll("(?s).*/open/learning/places/(\\S+).*", "$1");
        var outside = new Browser();
        assertThat(outside.get(at).ok().body().get("places").asInt()).isEqualTo(2);
        assertThat(outside.post(at, Map.of("name", "", "email", "x")).status()).isEqualTo(422);
        outside.post(at, Map.of("name", "Bo", "email", "bo-learns@example.test")).ok();
        assertThat(outside.post(at, Map.of("name", "Bo", "email", "bo-learns@example.test")).status()).isEqualTo(422);
        assertThat(outside.post(at, Map.of("name", "Cy", "email", "cy-learns@example.test")).ok().body().get("taken").size()).isEqualTo(2);
        assertThat(outside.post(at, Map.of("name", "Di", "email", "di-learns@example.test")).status()).isEqualTo(409);
        assertThat(states(owner)).containsExactly("ACTIVE", "ACTIVE", "ACTIVE", "ACTIVE");
        // One email for both courses.
        assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE payload->>'to' = 'cy-learns@example.test'").query(Integer.class).single()).isEqualTo(1);
        assertThat(outside.get(at + "x").status()).isEqualTo(404);
    }
}
