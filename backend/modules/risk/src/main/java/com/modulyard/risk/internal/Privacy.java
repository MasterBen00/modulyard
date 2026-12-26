package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The papers a company keeps about data of people. The days follow the General Data Protection Regulation of the European Union, EU 2016/679:
 * an answer within one month (article 12, 3), a breach told to the authority within 72 hours (article 33, 1), a list of what is done with data (article 30).
 * Other countries have other days, so the day of an answer can be changed.
 */
@Configuration
class Privacy {

    static final int HOURS = 72;

    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Privacy(ObjectProvider<Records> records, Company.Current companies) {
        this.records = records;
        this.companies = companies;
    }

    /** That the company answered stays, without the name. */
    @Bean
    static PersonalData riskPersonalData() { return new PersonalData(PersonalData.Place.of("Privacy requests", "risk.data_request").orEmail("email").erase("name = 'Erased'", "email", "answer")); }

    private static Field longText(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }

    @Bean
    RecordType riskProcessing() {
        return new RecordType(PROCESSING, "Use of personal data", "Register of personal data", "risk.processing", "name", Field.text("name", "What is done, such as sending the newsletter").asRequired().searchable(), longText("purpose", "Why").asRequired(),
                Field.text("people", "Whose data, such as customers").asRequired(), longText("data", "Which data, such as name and email").asRequired(),
                Field.choice("basis", "Allowed because", "CONSENT", "The person said yes", "CONTRACT", "A contract needs it", "LAW", "A law asks for it", "LIFE", "It protects a life", "PUBLIC", "A task for the public", "INTEREST", "The company has a good reason that weighs more").asRequired(),
                longText("receivers", "Who else gets it"), Field.text("abroad", "Countries it goes to").hiddenInList(), Field.text("keepFor", "Kept for how long"), longText("safeguards", "How it is protected"), Field.of("reviewOn", "Look at it again on", Kind.DATE));
    }

    @Bean
    RecordType riskDataRequest() {
        return new RecordType(DATA_REQUEST, "Privacy request", "Privacy requests", "risk.data_request", "name", Field.text("name", "Who asks").asRequired().searchable(), Field.of("email", "Email", Kind.EMAIL).searchable().hiddenInList(), Field.link("contactId", "Contact", Contacts.CONTACT).hiddenInList(),
                Field.choice("kind", "What they ask", "SEE", "See their data", "CORRECT", "Correct it", "ERASE", "Erase it", "LIMIT", "Use it less", "MOVE", "Get it as a file", "STOP", "Stop a use").asRequired(),
                Field.choice("state", "State", "OPEN", "Open", "DONE", "Done", "REFUSED", "Refused").asReadOnly().startingWith("OPEN"), Field.of("receivedOn", "Received on", Kind.DATE).asRequired().startingWith("TODAY"), Field.of("answerBy", "Answer by. Empty for one month", Kind.DATE),
                Field.of("sure", "We are sure who it is", Kind.YES_NO).hiddenInList(), Field.link("assigneeId", "Who answers", Field.MEMBER), longText("answer", "What we did, or why we refuse"), Field.of("answeredOn", "Answered on", Kind.DATE).asReadOnly().hiddenInList())
                .sortedBy("answerBy").beforeSave(this::checkRequest).lockedWhen(r -> r.is("state", "OPEN") ? Optional.empty() : Optional.of("This request is answered."))
                .action(new Action("done", "It is done", DATA_REQUEST + ".edit", true, r -> r.is("state", "OPEN") && !r.archived(), r -> answer(r, "DONE")))
                .action(new Action("refuse", "Refuse it", DATA_REQUEST + ".edit", true, r -> r.is("state", "OPEN") && !r.archived(), r -> answer(r, "REFUSED")));
    }

    private void checkRequest(Draft d) {
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("sure", false);
        var received = d.date("receivedOn");
        if (received == null) return;
        if (received.isAfter(companies.get().today())) d.problem("receivedOn", "This day has not come yet.");
        d.setIfEmpty("answerBy", received.plusMonths(1));
        if (d.date("answerBy") != null && d.date("answerBy").isBefore(received)) d.problem("answerBy", "This is before the request came.");
    }

    private void answer(Rec r, String state) {
        // Nobody gets the data of somebody else because they knew the name.
        if (state.equals("DONE") && !r.yes("sure")) throw Problem.conflict("Make sure who is asking first, and tick it.");
        if (r.text("answer") == null) throw Problem.conflict("Write down what you did, or why you refuse. You may have to show it.");
        records.getObject().set(DATA_REQUEST, r.id(), Map.of("state", state, "answeredOn", companies.get().today()), state.equals("DONE") ? "done" : "refused");
    }

    @Bean
    RecordType riskBreach() {
        return new RecordType(BREACH, "Data breach", "Data breaches", "risk.breach", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("state", "State", "OPEN", "Open", "CLOSED", "Closed").asReadOnly().startingWith("OPEN"),
                Field.of("noticedAt", "Noticed", Kind.MOMENT).asRequired(), Field.of("tellBy", "Tell the authority before", Kind.MOMENT).asReadOnly(), longText("what", "What happened").asRequired(), longText("data", "Which data"), Field.of("peopleCount", "About how many people", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.choice("harm", "Can it harm these people", "NOT_KNOWN", "Not known yet", "UNLIKELY", "Unlikely", "POSSIBLE", "Possible", "HIGH", "Very likely or badly").startingWith("NOT_KNOWN"), longText("why", "Why you think so"),
                Field.of("officeToldAt", "Authority told", Kind.MOMENT).hiddenInList(), longText("lateWhy", "Why it was told late"), Field.of("peopleToldOn", "People told on", Kind.DATE).hiddenInList(), longText("measures", "What was done about it"))
                .sortedBy("-noticedAt").beforeSave(this::checkBreach).lockedWhen(r -> r.is("state", "OPEN") ? Optional.empty() : Optional.of("This breach is closed. Open it again to change it."))
                .action(new Action("close", "Close this breach", BREACH + ".edit", true, r -> r.is("state", "OPEN") && !r.archived(), this::close))
                .action(new Action("open", "Open again", BREACH + ".edit", true, r -> r.is("state", "CLOSED") && !r.archived(), r -> records.getObject().set(BREACH, r.id(), Map.of("state", "OPEN"), "opened again")));
    }

    private void checkBreach(Draft d) {
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("harm", "NOT_KNOWN");
        if (!(d.get("noticedAt") instanceof OffsetDateTime noticed)) return;
        if (noticed.isAfter(OffsetDateTime.now().plusMinutes(5))) d.problem("noticedAt", "This moment has not come yet.");
        d.set("tellBy", noticed.plusHours(HOURS));
        if (d.get("officeToldAt") instanceof OffsetDateTime told && told.isBefore(noticed)) d.problem("officeToldAt", "This is before it was noticed.");
        if (d.get("peopleCount") instanceof Integer n && n < 0) d.problem("peopleCount", "This cannot be below zero.");
    }

    private void close(Rec r) {
        var harm = r.text("harm");
        if (harm.equals("NOT_KNOWN")) throw Problem.conflict("Decide first whether it can harm the people.");
        if (r.text("measures") == null) throw Problem.conflict("Write down what was done about it.");
        if (harm.equals("UNLIKELY")) {
            if (r.text("why") == null) throw Problem.conflict("Write down why harm is unlikely. The authority may ask.");
        } else {
            if (!(r.get("officeToldAt") instanceof OffsetDateTime told)) throw Problem.conflict("Tell the authority first, and fill in when.");
            if (told.isAfter((OffsetDateTime) r.get("tellBy")) && r.text("lateWhy") == null) throw Problem.conflict("It was told after 72 hours. Write down why.");
            if (harm.equals("HIGH") && r.get("peopleToldOn") == null) throw Problem.conflict("Tell the people too, and fill in when.");
        }
        records.getObject().set(BREACH, r.id(), Map.of("state", "CLOSED"), "closed");
    }
}
