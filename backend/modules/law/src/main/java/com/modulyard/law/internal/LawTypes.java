package com.modulyard.law.internal;

import static com.modulyard.law.Law.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class LawTypes {
    static final String VIEW = MATTER + ".view", WORK = "law.matter.work", TEAM = "law.matter.team", REVIEW = "law.conflict.review",
            TIME = "law.time.write", CONFIRM = "law.deadline.confirm", BILL = "law.bill.write", TRUST = "law.trust.move",
            APPROVE = "law.trust.approve", RECONCILE = "law.trust.reconcile", REPORTS = "law.reports.see", SETTINGS = "law.settings.manage";
    private static final List<String> NEEDS = List.of("contacts", "accounting");

    @Bean ModuleTables lawTables() { return new ModuleTables("law", NEEDS); }
    @Bean NumberSeries lawMatterNumbers() { return new NumberSeries("MAT", "Matters"); }
    @Bean NumberSeries lawTrustNumbers() { return new NumberSeries("TFR", "Client money movements"); }
    @Bean NumberSeries lawLetterNumbers() { return new NumberSeries("LTR", "Letters"); }
    @Bean NumberSeries lawHearingNumbers() { return new NumberSeries("HRG", "Hearings"); }

    @Bean ModuleManifest lawManifest(List<RecordType> types) {
        var permissions = new ArrayList<>(List.of(permission(WORK, "Work on matters"), permission(TEAM, "Change matter teams"),
                permission(REVIEW, "Clear a possible conflict"), permission(TIME, "Write time and expenses"), permission(CONFIRM, "Confirm critical deadlines"),
                permission(BILL, "Make bills"), permission(TRUST, "Record client money"), permission(APPROVE, "Approve client money payments"),
                permission(RECONCILE, "Compare client money with the bank"), permission(REPORTS, "See law office reports"), permission(SETTINGS, "Manage law office settings")));
        types.stream().filter(t -> t.key().startsWith("law.")).forEach(t -> permissions.addAll(t.permissions()));
        return new ModuleManifest("law", "Law office", NEEDS, permissions, true);
    }

    private static Permission permission(String key, String name) { return new Permission(key, name, false, Staff.NOTHING); }
    private static Field name(String title) { return Field.text("name", title).asRequired().searchable(); }
    private static Field yes(String key, String name) { return Field.of(key, name, Kind.YES_NO).startingWith("false").hiddenInList(); }
    private static Field words(String key, String name) { return Field.of(key, name, Kind.LONG_TEXT).hiddenInList(); }

    @Bean RecordType lawMatter(Matters rules) {
        return new RecordType(MATTER, "Matter", "Matters", MATTER, "name",
                Field.text("number", "Number").asReadOnly().searchable(), name("Matter"),
                Field.link("clientId", "Client", Contacts.CONTACT).asRequired(), Field.link("otherId", "Other side", Contacts.CONTACT),
                Field.text("court", "Court"), Field.text("reference", "Reference").searchable(), Field.text("field", "Field of law").asRequired().searchable(),
                Field.link("lawyerId", "Responsible lawyer", Field.MEMBER), yes("confidential", "Confidential"),
                Field.choice("state", "State", "ASKED", "Asked", "OPEN", "Open", "WAITING", "Waiting", "CLOSED", "Closed", "DECLINED", "Declined").asReadOnly().startingWith("ASKED"),
                yes("scopeChecked", "Scope agreed"), yes("identityChecked", "Identity checked"), yes("termsChecked", "Terms agreed"),
                Field.choice("arrangement", "Fees", "HOURLY", "Hourly", "FIXED", "Fixed price", "CAPPED", "Capped", "TEXT", "Terms only").startingWith("HOURLY").hiddenInList(),
                Field.of("fee", "Fixed price or cap", Kind.MONEY).hiddenInList(), words("terms", "Terms"), words("note", "Internal note"),
                Field.of("openedOn", "Opened on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("keptUntil", "Keep until", Kind.DATE).asReadOnly().hiddenInList())
                .sortedBy("-number").beforeSave(rules::check).beforeArchive(r -> { throw Problem.conflict("Close or decline the matter to keep its history."); })
                .lockedWhen(r -> r.is("state", "ASKED") ? Optional.empty() : Optional.of("Only an inquiry can be edited here."))
                .printed(r -> "Matter " + r.text("number"), r -> null, "note");
    }

    @Bean RecordType lawDeadlineRule() {
        return RecordType.forSetUp(RULE, "Deadline rule", "Deadline rules", RULE, "name", name("Rule"),
                Field.of("days", "Days after the starting date", Kind.WHOLE_NUMBER).asRequired(),
                yes("working", "Count working days"), Field.of("warningDays", "Warn this many days before", Kind.WHOLE_NUMBER).startingWith("3"),
                yes("critical", "A second person must confirm"))
                .beforeSave(d -> { checkRange(d.get("days"), 730, "days", d); checkRange(d.get("warningDays"), 90, "warningDays", d); });
    }

    @Bean RecordType lawTemplate() {
        return RecordType.forSetUp(TEMPLATE, "Letter template", "Letter templates", TEMPLATE, "name", name("Template"), words("body", "Letter text").asRequired())
                .beforeSave(d -> { if (d.text("body").length() > 40000) d.problem("body", "Use at most 40,000 characters."); });
    }

    private static void checkRange(Object value, int max, String field, com.modulyard.platform.records.Draft draft) {
        if (!(value instanceof Integer number) || number < 0 || number > max) draft.problem(field, "Enter a number from 0 to " + max + ".");
    }
}
