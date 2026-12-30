package com.modulyard.contacts.internal;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import java.util.List;
import java.util.Locale;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ContactTypes {

    @Bean
    static ModuleTables contactTables() {
        return new ModuleTables("contacts", List.of("platform"));
    }

    @Bean
    RecordType contact(DSLContext db) {
        return new RecordType(Contacts.CONTACT, "Contact", "Contacts", "contacts.contact", "name",
                Field.text("name", "Name").asRequired().searchable(),
                Field.choice("kind", "Kind", "ORGANISATION", "Organisation", "PERSON", "Person").asRequired(),
                Field.link("organisationId", "Works at", Contacts.CONTACT).hiddenInList(),
                Field.link("parentId", "Part of", Contacts.CONTACT).choosingFrom("kind=ORGANISATION").hiddenInList(),
                Field.text("jobTitle", "Job title").hiddenInList(),
                Field.of("customer", "Customer", Kind.YES_NO),
                Field.of("supplier", "Supplier", Kind.YES_NO),
                Field.of("employee", "Employee", Kind.YES_NO).hiddenInList(),
                Field.of("email", "Email", Kind.EMAIL).searchable(),
                Field.of("phone", "Phone", Kind.PHONE).searchable(),
                Field.of("tags", "Tags", Kind.TAGS),
                Field.text("taxNumber", "Tax number").hiddenInList(),
                Field.text("currencyCode", "Currency").hiddenInList(),
                Field.of("paymentDays", "Days to pay", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.of("creditLimit", "Credit limit", Kind.MONEY).hiddenInList(),
                Field.of("sharedCredit", "Share this credit limit with child sites", Kind.YES_NO).hiddenInList(),
                Field.of("blocked", "Block new orders", Kind.YES_NO).hiddenInList(),
                Field.text("blockReason", "Reason for blocking").hiddenInList(),
                Field.link("mergedIntoId", "Merged into", Contacts.CONTACT).asReadOnly().hiddenInList(),
                Field.of("notes", "Notes", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("channels", "Other phones and emails", "contacts.channel",
                        Field.choice("kind", "Kind", "PHONE", "Phone", "EMAIL", "Email", "WEBSITE", "Website", "OTHER", "Other").asRequired(),
                        Field.text("value", "Number or address").asRequired(),
                        Field.text("purpose", "Used for")),
                Field.lines("addresses", "Addresses", "contacts.address",
                        Field.choice("purpose", "Used for", "BILLING", "Billing", "DELIVERY", "Delivery", "OFFICE", "Office", "HOME", "Home", "OTHER", "Other").asRequired(),
                        Field.text("line1", "Address").asRequired(),
                        Field.text("line2", "More address"),
                        Field.text("city", "Town or city"),
                        Field.text("upazila", "Upazila"),
                        Field.text("district", "District or county"),
                        Field.text("division", "Division or state"),
                        Field.text("postcode", "Postcode"),
                        Field.text("countryCode", "Country code"),
                        Field.of("lat", "On the map: latitude", Kind.DECIMAL), Field.of("lng", "On the map: longitude", Kind.DECIMAL)))
                .beforeSave(d -> check(db, d));
    }

    @Bean
    RecordType contactsRelation(DSLContext db) {
        return new RecordType(Contacts.RELATION, "Connection", "Connections of contacts", "contacts.relation", "kind", Field.link("contactId", "This contact", Contacts.CONTACT).asRequired(), Field.text("kind", "Is what, such as owner, agent or guarantor").asRequired().searchable(),
                Field.link("otherId", "Of this contact", Contacts.CONTACT).asRequired(), Field.of("since", "Since", Kind.DATE), Field.of("until", "Until", Kind.DATE).hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> {
                    if (d.link("contactId") != null && d.link("contactId").equals(d.link("otherId"))) d.problem("otherId", "Choose another contact.");
                    if (d.date("since") != null && d.date("until") != null && d.date("until").isBefore(d.date("since"))) d.problem("until", "This is before the start.");
                });
    }

    private static void check(DSLContext db, Draft draft) {
        group(db, draft);
        var person = "PERSON".equals(draft.text("kind"));
        if (!person && draft.get("organisationId") != null) draft.problem("organisationId", "Only a person can work at an organisation.");
        if (draft.before() != null && draft.before().id().equals(draft.get("organisationId"))) draft.problem("organisationId", "Choose another contact.");
        if (draft.yes("blocked") && draft.get("blockReason") == null) draft.problem("blockReason", "Say why, so others know what to do.");
        if (!draft.yes("blocked")) draft.set("blockReason", null);
        code(draft, "currencyCode", draft.text("currencyCode"), 3, "Use a three-letter code, such as USD.", v -> draft.set("currencyCode", v));
        var days = (Integer) draft.get("paymentDays");
        if (days != null && (days < 0 || days > 3650)) draft.problem("paymentDays", "Enter between 0 and 3650 days.");
        if (draft.number("creditLimit") != null && draft.number("creditLimit").signum() < 0) draft.problem("creditLimit", "This cannot be below zero.");
        if (draft.yes("sharedCredit") && (person || !draft.yes("customer") || draft.number("creditLimit") == null))
            draft.problem("sharedCredit", "Use a customer organisation with a credit limit.");
        var addresses = draft.lines("addresses");
        for (int i = 0; i < addresses.size(); i++) {
            var line = addresses.get(i);
            code(draft, "addresses." + i + ".countryCode", (String) line.get("countryCode"), 2, "Use a two-letter code, such as BD.", v -> line.put("countryCode", v));
            var lat = (java.math.BigDecimal) line.get("lat");
            var lng = (java.math.BigDecimal) line.get("lng");
            if ((lat == null) != (lng == null)) draft.problem("addresses." + i + (lat == null ? ".lat" : ".lng"), "Fill in both, or neither.");
            place(draft, line, "addresses." + i, "lat", lat, 90);
            place(draft, line, "addresses." + i, "lng", lng, 180);
        }
    }

    private static void place(Draft draft, java.util.Map<String, Object> line, String at, String field, java.math.BigDecimal value, int most) {
        if (value == null) return;
        if (value.abs().compareTo(java.math.BigDecimal.valueOf(most)) > 0) draft.problem(at + "." + field, "Enter between -" + most + " and " + most + ".");
        else line.put(field, value.setScale(6, java.math.RoundingMode.HALF_UP));
    }

    /** A company cannot be part of itself, not even around a few corners. */
    private static void group(DSLContext db, Draft draft) {
        var parent = draft.link("parentId");
        if (parent == null) return;
        if ("PERSON".equals(draft.text("kind"))) draft.problem("parentId", "A person works at an organisation. Use the field Works at.");
        else if (draft.before() != null && db.fetchSingle("""
                WITH RECURSIVE up AS (SELECT id, parent_id FROM contacts.contact WHERE id = ?::uuid UNION SELECT c.id, c.parent_id FROM contacts.contact c JOIN up ON up.parent_id = c.id)
                SELECT EXISTS (SELECT 1 FROM up WHERE id = ?::uuid)""", parent, draft.before().id()).get(0, Boolean.class)) draft.problem("parentId", "This one is already part of it, so it cannot be the other way around too.");
    }

    private static void code(Draft draft, String place, String value, int length, String help, java.util.function.Consumer<String> set) {
        if (value == null) return;
        var code = value.toUpperCase(Locale.ROOT);
        if (code.matches("[A-Z]{" + length + "}")) set.accept(code);
        else draft.problem(place, help);
    }

    @Bean
    ModuleManifest contactsManifest(RecordType contact, RecordType contactsBankAccount, RecordType contactsRelation, RecordType contactsPortalPerson) {
        var all = new java.util.ArrayList<>(contact.permissions());
        all.addAll(contactsRelation.permissions());
        all.add(new ModuleManifest.Permission(Personal.MANAGE, "Hand out or erase everything known about a person", false, ModuleManifest.Staff.SECRET));
        contactsBankAccount.permissions().forEach(p -> all.add(p.forStaff(ModuleManifest.Staff.NOTHING)));
        all.add(new ModuleManifest.Permission(BankAccountType.APPROVE, "Approve bank accounts of contacts", false, ModuleManifest.Staff.NOTHING));
        contactsPortalPerson.permissions().forEach(p -> all.add(p.forStaff(ModuleManifest.Staff.NOTHING)));
        return new ModuleManifest("contacts", "Contacts", List.of(), all);
    }
}
