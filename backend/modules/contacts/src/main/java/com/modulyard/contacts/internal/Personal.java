package com.modulyard.contacts.internal;

import static com.modulyard.contacts.Contacts.CONTACT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.jooq.DSLContext;
import org.springframework.http.ContentDisposition;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Hands out, or erases, everything that is known about one person. */
@RestController
@RequestMapping("/api/contacts/{id}/personal-data")
class Personal {

    static final String MANAGE = "contacts.personal_data.manage";
    static final String GONE = "Erased person";

    private static final List<Place> OWN = List.of(
            Place.of("Contact", "contacts.contact").where("(t.id = who.contact OR t.merged_into_id = who.contact)"),
            Place.of("Other phones and emails", "contacts.channel").where("t.parent_id IN (SELECT id FROM contacts.contact WHERE who.contact IN (id, merged_into_id))"),
            Place.of("Bank accounts", "contacts.bank_account").where("t.contact_id = who.contact").delete(),
            Place.of("Connections", "contacts.relation").where("who.contact IN (t.contact_id, t.other_id)").delete(),
            Place.of("Addresses", "contacts.address").where("t.parent_id IN (SELECT id FROM contacts.contact WHERE who.contact IN (id, merged_into_id))"),
            Place.of("Comments on the contact", "platform.record_comment").where("t.record_id IN (SELECT id FROM contacts.contact WHERE who.contact IN (id, merged_into_id))"));

    record Part(String title, int rows, boolean erased) {}
    record Overview(List<Part> parts, List<String> open) {}
    record Erase(String name) {}
    private record Cleanup(UUID companyId, UUID fileId) {}

    private final DSLContext db;
    private final Records records;
    private final History history;
    private final Jobs jobs;
    private final List<Place> places;

    Personal(DSLContext db, Records records, History history, Jobs jobs, List<PersonalData> modules) {
        this.db = db;
        this.records = records;
        this.history = history;
        this.jobs = jobs;
        this.places = modules.stream().flatMap(m -> m.places().stream()).toList();
    }

    private static final String WHO = "(SELECT ?::uuid AS contact, ?::text AS email) who";

    /** @param email in small letters, or null when somebody else has the same one, such as an office */
    private record Who(UUID contact, String email) {}

    private Who who(Rec contact) {
        var email = contact.text("email");
        boolean shared = email != null && db.fetchOne("SELECT 1 FROM contacts.contact WHERE lower(email) = lower(?) AND id <> ?::uuid AND merged_into_id IS DISTINCT FROM ?::uuid LIMIT 1", email, contact.id(), contact.id()) != null;
        return new Who(contact.id(), email == null || shared ? null : email.toLowerCase(Locale.ROOT));
    }

    private Rec allowed(UUID id, boolean lock) {
        Actor.current().require(MANAGE);
        return lock ? records.lock(CONTACT, id) : records.get(CONTACT, id);
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Overview overview(@PathVariable UUID id) {
        var contact = allowed(id, false);
        var who = who(contact);
        var parts = new ArrayList<Part>();
        for (var place : places) {
            int rows = db.fetchSingle("SELECT count(*)::int FROM " + place.table() + " t, " + WHO + " WHERE " + place.match(), who.contact(), who.email()).get(0, Integer.class);
            if (rows > 0) parts.add(new Part(place.title(), rows, place.deletes() || !place.erases().isEmpty()));
        }
        return new Overview(parts, open(contact, who));
    }

    private List<String> open(Rec contact, Who who) {
        var open = new LinkedHashSet<String>();
        if (contact.yes("employee")) open.add("This person works here. Employees are handled in HR.");
        for (var place : places) {
            if (place.busy() != null && db.fetchOne("SELECT 1 FROM " + place.table() + " t, " + WHO + " WHERE " + place.match() + " AND (" + place.busy() + ") LIMIT 1", who.contact(), who.email()) != null) open.add(place.busyText());
        }
        return List.copyOf(open);
    }

    /** One file for each kind of information, which any spreadsheet and any program can read. */
    @GetMapping("/export")
    @Transactional
    public ResponseEntity<byte[]> export(@PathVariable UUID id) throws IOException {
        var contact = allowed(id, false);
        var who = who(contact);
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            int number = 0;
            for (var place : Stream.concat(OWN.stream(), places.stream()).toList()) {
                // Numbers of other records and secrets say nothing about the person.
                var columns = db.fetch("""
                        SELECT attname::text FROM pg_attribute WHERE attrelid = ?::regclass AND attnum > 0 AND NOT attisdropped AND atttypid NOT IN ('uuid'::regtype, 'bytea'::regtype)
                           AND attname NOT IN ('version', 'position', 'code', 'door_code', 'track_code') AND attname !~ '(hash|secret|token|sealed)' ORDER BY attnum""", place.table()).getValues(0, String.class);
                var rows = db.fetch("SELECT " + columns.stream().map(c -> "t.\"" + c + "\"::text").collect(Collectors.joining(", ")) + " FROM " + place.table() + " t, " + WHO + " WHERE " + place.match(), who.contact(), who.email());
                if (rows.isEmpty()) continue;
                zip.putNextEntry(new ZipEntry("%02d %s.csv".formatted(++number, place.title())));
                var text = new StringBuilder("\uFEFF").append(columns.stream().map(c -> cell(c.replace('_', ' '))).collect(Collectors.joining(","))).append("\r\n");
                for (var row : rows) text.append(Stream.of(row.intoArray()).map(v -> cell(v == null ? "" : v.toString())).collect(Collectors.joining(","))).append("\r\n");
                zip.write(text.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        history.add(CONTACT, id, "handed out personal data");
        return ResponseEntity.ok().header("Content-Type", "application/zip").header("Content-Disposition", ContentDisposition.attachment().filename("personal data.zip").build().toString()).body(out.toByteArray());
    }

    /** A spreadsheet would run a cell that starts like a formula. */
    private static String cell(String value) {
        var safe = value.matches("(?s)[=+@\\-\\t\\r].*") && !value.matches("[+-]?[0-9 .:]+") ? "'" + value : value;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    @PostMapping("/erase")
    @Transactional
    public void erase(@PathVariable UUID id, @RequestBody Erase body) {
        var contact = allowed(id, true);
        if (body.name() == null || !body.name().strip().equalsIgnoreCase(contact.text("name").strip())) throw Problem.invalidField("name", "Write the name exactly as it is on the contact.");
        var who = who(contact);
        var open = open(contact, who);
        if (!open.isEmpty()) throw Problem.conflict("This cannot be erased yet. " + String.join(" ", open));
        for (var place : places) if (place.deletes() || !place.erases().isEmpty()) erase(place, who);

        var ids = db.fetch("SELECT id FROM contacts.contact WHERE ?::uuid IN (id, merged_into_id)", id).getValues(0, UUID.class);
        Object all = ids.toArray(UUID[]::new);
        db.execute("DELETE FROM contacts.channel WHERE parent_id = ANY(?::uuid[])", all);
        db.execute("DELETE FROM contacts.address WHERE parent_id = ANY(?::uuid[])", all);
        db.execute("""
                UPDATE contacts.contact SET name = ?, organisation_id = NULL, job_title = NULL, email = NULL, phone = NULL, tags = NULL, tax_number = NULL, notes = NULL, custom = '{}',
                       blocked = false, block_reason = NULL, archived_at = coalesce(archived_at, now()), version = version + 1, updated_at = now() WHERE id = ANY(?::uuid[])""", GONE, all);
        forget(ids);
        // Emails that were sent are kept for a while to send them again. This one has nobody to go to.
        if (who.email() != null) db.execute("DELETE FROM platform.job WHERE kind = 'email' AND lower(payload ->> 'to') = ?", who.email());
        history.add(CONTACT, id, "personal data erased");
    }

    private void erase(Place place, Who who) {
        var columns = db.fetch("SELECT attname::text FROM pg_attribute WHERE attrelid = ?::regclass AND attnum > 0 AND NOT attisdropped", place.table()).getValues(0, String.class);
        var ids = columns.contains("id") ? db.fetch("SELECT t.id FROM " + place.table() + " t, " + WHO + " WHERE " + place.match(), who.contact(), who.email()).getValues(0, UUID.class) : List.<UUID>of();
        if (place.deletes()) db.execute("DELETE FROM " + place.table() + " t USING " + WHO + " WHERE " + place.match(), who.contact(), who.email());
        else {
            var sets = new ArrayList<>(place.erases().stream().map(e -> e.contains("=") ? e : e + " = NULL").toList());
            if (columns.contains("custom")) sets.add("custom = '{}'");
            if (columns.contains("version")) sets.add("version = t.version + 1");
            db.execute("UPDATE " + place.table() + " t SET " + String.join(", ", sets) + " FROM " + WHO + " WHERE " + place.match(), who.contact(), who.email());
        }
        if (place.files()) ids.forEach(this::clean);
        forget(ids);
    }

    /** History, comments, tasks, messages and files of these records. */
    private void forget(Collection<UUID> ids) {
        if (ids.isEmpty()) return;
        db.fetch("DELETE FROM platform.stored_file WHERE record_id = ANY(?::uuid[]) RETURNING id", (Object) ids.toArray(UUID[]::new)).getValues(0, UUID.class).forEach(this::clean);
        history.forget(ids);
    }

    private void clean(UUID file) { jobs.add("file_cleanup", new Cleanup(Actor.current().requireCompany(), file)); }
}
