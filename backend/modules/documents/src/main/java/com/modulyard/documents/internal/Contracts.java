package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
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

/** What was signed with whom, when notice has to be given, and what both sides promised. */
@Configuration
class Contracts {

    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Contracts(ObjectProvider<Records> records, Company.Current companies) {
        this.records = records;
        this.companies = companies;
    }

    @Bean
    RecordType documentsContract() {
        return new RecordType(CONTRACT, "Contract", "Contracts", "documents.contract", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("party", "With whom").asRequired().searchable(),
                Field.choice("kind", "Kind", "CUSTOMER", "Customer", "SUPPLIER", "Supplier", "RENT", "Rent or lease", "WORK", "Work", "INSURANCE", "Insurance", "BANK", "Bank or loan", "SILENCE", "Keeping secrets", "OTHER", "Other"),
                Field.choice("state", "State", "ACTIVE", "Active", "CANCELLED", "Notice given", "ENDED", "Ended").asReadOnly(), Field.link("personId", "Who looks after it", Field.MEMBER), Field.of("startsOn", "From", Kind.DATE).asRequired(), Field.of("endsOn", "Until, empty for no end", Kind.DATE),
                Field.of("renewMonths", "Goes on by itself for how many months", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("noticeDays", "Days of notice", Kind.WHOLE_NUMBER).startingWith("0").hiddenInList(), Field.of("value", "Value", Kind.MONEY),
                Field.link("documentId", "Signed document", DOCUMENT).hiddenInList(), Field.lines("duties", "What was promised", "documents.contract_duty", Field.text("what", "What").asRequired(), Field.choice("whose", "Whose", "US", "Ours", "THEM", "Theirs").asRequired().startingWith("US"), Field.of("untilOn", "Until", Kind.DATE), Field.of("done", "Done", Kind.YES_NO)),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("endsOn").beforeSave(d -> {
                    d.setIfEmpty("state", "ACTIVE");
                    d.setIfEmpty("noticeDays", 0);
                    if (d.get("startsOn") != null && d.get("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
                    if (d.get("renewMonths") != null && d.get("endsOn") == null) d.problem("endsOn", "Say until when it counts before it goes on by itself.");
                    if (d.get("renewMonths") instanceof Integer n && (n < 1 || n > 120)) d.problem("renewMonths", "Use 1 to 120 months.");
                    if (d.get("noticeDays") instanceof Integer n && (n < 0 || n > 730)) d.problem("noticeDays", "Use 0 to 730 days.");
                    if (d.get("value") != null && d.number("value").signum() < 0) d.problem("value", "This cannot be below zero.");
                    if ("ENDED".equals(d.get("state")) && d.get("endsOn") != null && !d.date("endsOn").isBefore(companies.get().today())) d.set("state", "ACTIVE");
                })
                .action(new Action("cancel", "Notice was given", CONTRACT + ".edit", true, r -> r.is("state", "ACTIVE"), r -> records.getObject().set(CONTRACT, r.id(), Map.of("state", "CANCELLED"), "notice given")))
                .action(new Action("keep", "It goes on after all", CONTRACT + ".edit", true, r -> r.is("state", "CANCELLED"), r -> records.getObject().set(CONTRACT, r.id(), Map.of("state", "ACTIVE"), "goes on")));
    }

    /** The last day on which notice still counts. */
    static final String NOTICE = "(c.ends_on - c.notice_days)";

    @Bean
    Daily contractsMorning(DSLContext db, Notifications notifications) {
        return today -> {
            for (var c : db.fetch("SELECT id, ends_on, renew_months, state FROM documents.contract c WHERE state <> 'ENDED' AND archived_at IS NULL AND ends_on < ?::date ORDER BY id", today)) {
                var until = c.get(1, LocalDate.class);
                var months = c.get(2, Integer.class);
                if (months == null || c.get(3).equals("CANCELLED")) {
                    records.getObject().set(CONTRACT, c.get(0, UUID.class), Map.of("state", "ENDED"), "ended");
                    continue;
                }
                int times = 1;
                while (until.plusMonths((long) months * times).isBefore(today)) times++;
                records.getObject().set(CONTRACT, c.get(0, UUID.class), Map.of("endsOn", until.plusMonths((long) months * times)), "went on by itself");
            }
            for (var c : db.fetch("SELECT c.id, c.name, " + NOTICE + ", c.person_id FROM documents.contract c WHERE c.state = 'ACTIVE' AND c.archived_at IS NULL AND c.person_id IS NOT NULL AND ?::date IN (" + NOTICE + " - 30, " + NOTICE + " - 7)", today))
                notifications.remind(Notifications.Kind.REMINDER, List.of(c.get(3, UUID.class)), "Decide until " + companies.get().date(c.get(2, LocalDate.class)) + " if " + c.get(1) + " goes on", CONTRACT, c.get(0, UUID.class));
        };
    }
}
