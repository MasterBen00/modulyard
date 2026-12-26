package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** What people ask about a product. The answer goes to them by mail, once, and on the product's page if it helps others. */
@Component
class ProductQuestions {

    record Answered(String question, String answer, LocalDate date) {}
    record Fact(String name, String value) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Sites sites;
    private final Jobs jobs;
    private final Company.Current companies;

    ProductQuestions(DSLContext db, ObjectProvider<Records> records, Sites sites, Jobs jobs, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.sites = sites;
        this.jobs = jobs;
        this.companies = companies;
    }

    List<Fact> facts(UUID product) {
        return db.resultQuery("SELECT name, value FROM website.product_fact WHERE parent_id = ?::uuid ORDER BY position", product).fetch(r -> new Fact(r.get(0, String.class), r.get(1, String.class)));
    }

    /** The name of who asked is not shown. */
    List<Answered> of(UUID product) {
        return db.resultQuery("SELECT question, answer, date FROM website.question WHERE product_id = ?::uuid AND state = 'SHOWN' AND archived_at IS NULL ORDER BY id DESC LIMIT 20", product)
                .fetch(r -> new Answered(r.get(0, String.class), r.get(1, String.class), r.get(2, LocalDate.class)));
    }

    void ask(Shop.Product p, String name, String email, String question) {
        if (name == null) throw Problem.invalid("Please enter your name.");
        if (question == null) throw Problem.invalid("Please write your question.");
        records.getObject().make(QUESTION, Map.of("title", p.name() + ", " + name, "productId", p.id(), "date", companies.get().today(), "name", name, "email", email, "question", question));
    }

    private void answer(Rec r, String state) {
        if (r.text("answer") == null) throw Problem.conflict("Write the answer first.");
        records.getObject().set(QUESTION, r.id(), Map.of("state", state), state.equals("SHOWN") ? "answered and shown" : "answered by mail");
        // Showing or hiding it again later sends nothing more.
        if (db.execute("UPDATE website.question SET mailed_at = now() WHERE id = ?::uuid AND mailed_at IS NULL", r.id()) == 0) return;
        var site = sites.of("website.question", r.id());
        var product = db.fetchSingle("SELECT name, address FROM website.product WHERE id = ?::uuid", r.link("productId"));
        jobs.add(Email.KIND, new Email(r.text("email"), "Your question about " + product.get(0), "You asked:\n" + r.text("question") + "\n\nOur answer:\n" + r.text("answer") + "\n\n" + sites.url(site) + "/product/" + product.get(1) + "\n\n" + site.name()));
    }

    @Configuration
    static class Types {
        @Bean
        RecordType websiteQuestion(ObjectProvider<ProductQuestions> questions, ObjectProvider<Records> records) {
            return new RecordType(QUESTION, "Product question", "Product questions", "website.question", "title", Field.text("title", "Product and name").asReadOnly().searchable(), Field.link("productId", "Product", PRODUCT).asReadOnly().hiddenInList(),
                    Field.of("question", "Question", Kind.LONG_TEXT).asReadOnly(), Field.choice("state", "State", "NEW", "New", "SHOWN", "On the website", "MAILED", "Answered by mail", "HIDDEN", "Not shown").asReadOnly(), Field.of("date", "Date", Kind.DATE).asReadOnly(),
                    Field.text("name", "Name").asReadOnly().hiddenInList(), Field.of("email", "Email", Kind.EMAIL).asReadOnly().hiddenInList(), Field.of("answer", "Our answer", Kind.LONG_TEXT).hiddenInList())
                    .createdBySystem().sortedBy("-date")
                    .action(new Action("show", "Send the answer and show it", QUESTION + ".edit", false, r -> !r.is("state", "SHOWN") && r.text("answer") != null, r -> questions.getObject().answer(r, "SHOWN")))
                    .action(new Action("mail", "Only send the answer", QUESTION + ".edit", false, r -> r.is("state", "NEW") && r.text("answer") != null, r -> questions.getObject().answer(r, "MAILED")))
                    .action(new Action("hide", "Do not show", QUESTION + ".edit", true, r -> r.is("state", "NEW") || r.is("state", "SHOWN"), r -> records.getObject().set(QUESTION, r.id(), Map.of("state", "HIDDEN"), "not shown")));
        }
    }
}
