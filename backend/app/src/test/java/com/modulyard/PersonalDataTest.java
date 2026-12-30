package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What is known about a person can be handed out and erased, in whichever modules this app has. */
class PersonalDataTest extends IntegrationTest {

    @Autowired List<Fill> fills;
    @Autowired List<PersonalData> modules;
    @Autowired com.modulyard.platform.ActAs actAs;
    @Autowired org.springframework.context.ApplicationContext app;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;

    private static final String CONTACT = "contacts.contact";

    @Test
    void aPersonGetsTheirDataAndIsThenForgotten() throws Exception {
        var owner = signUp("Private");
        var id = Fill.add(owner, CONTACT, Map.of("name", "Zoe Uniquename", "kind", "PERSON", "email", "zoe@unique.example", "phone", "+880 1711 000000", "notes", "=cmd()", "addresses", List.of(Map.of("purpose", "HOME", "line1", "Uniquename Road 1"))));
        owner.post("/api/records/" + CONTACT + "/" + id + "/comments", Map.of("text", "Zoe Uniquename called")).ok();
        var path = "/api/contacts/" + id + "/personal-data";
        addMember(owner, "Staff").get(path).is(403);
        signUp("Stranger").get(path).is(404);
        assertThat(owner.get(path).ok().body().get("open")).isEmpty();

        var files = new java.util.HashMap<String, String>();
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(owner.download("GET", path + "/export", null).body()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) files.put(entry.getName().substring(3), new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        assertThat(files.get("Contact.csv")).contains("Zoe Uniquename", "zoe@unique.example", "\"'=cmd()\"");
        assertThat(files.get("Addresses.csv")).contains("Uniquename Road 1");
        assertThat(files.get("Comments on the contact.csv")).contains("called");

        owner.post(path + "/erase", Map.of("name", "Zoe")).is(422);
        owner.post(path + "/erase", Map.of("name", "zoe uniquename")).ok();
        var left = new TreeSet<String>();
        for (var table : tables()) if (hits(table, owner.companyId(), "uniquename") + hits(table, owner.companyId(), "zoe@unique") > 0) left.add(table);
        assertThat(left).isEmpty();
        var history = owner.get("/api/records/" + CONTACT + "/" + id + "/history").ok().body().toString();
        assertThat(history).contains("personal data erased");
    }

    /** Every module's own list is tried with data in all of its tables. */
    @Test
    void noEmailAddressOfAnErasedContactIsLeftAnywhere() throws Exception {
        var owner = signUp("Everything");
        for (var fill : fills) fill.fill(owner);
        // What is still open is refused in real use. Here everything has to go.
        var all = modules.stream().map(m -> new PersonalData(m.places().stream().map(p -> new Place(p.title(), p.table(), p.match(), p.erases(), p.deletes(), null, null, p.files())).toList())).toList();
        var type = Class.forName("com.modulyard.contacts.internal.Personal");
        var maker = type.getDeclaredConstructors()[0];
        maker.setAccessible(true);
        var values = java.util.Arrays.stream(maker.getParameterTypes()).map(t -> t.equals(List.class) ? all : app.getBean(t)).toArray();
        var personal = maker.newInstance(values);
        var body = Class.forName("com.modulyard.contacts.internal.Personal$Erase").getDeclaredConstructor(String.class);
        body.setAccessible(true);
        var erase = type.getDeclaredMethod("erase", UUID.class, body.getDeclaringClass());
        erase.setAccessible(true);
        everything().sql("UPDATE contacts.contact SET employee = false WHERE company_id = ?").param(owner.companyId()).update();

        record Person(UUID id, String name, String email) {}
        var people = everything().sql("SELECT id, name, lower(email) AS email FROM contacts.contact WHERE company_id = ? AND merged_into_id IS NULL ORDER BY id").param(owner.companyId()).query(Person.class).list();
        var me = UUID.fromString(owner.me().get("userId").asString());
        for (var person : people) {
            owner.get("/api/contacts/" + person.id() + "/personal-data").ok();
            assertThat(owner.download("GET", "/api/contacts/" + person.id() + "/personal-data/export", null).statusCode()).isEqualTo(200);
            try (var ignored = com.modulyard.platform.Actor.enter(com.modulyard.platform.Actor.system(owner.companyId()))) { actAs.member(me, () -> transaction.execute(s -> {
                try {
                    var name = everything().sql("SELECT name FROM contacts.contact WHERE id = ?").param(person.id()).query(String.class).single();
                    return erase.invoke(personal, person.id(), body.newInstance(name));
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(person.name(), e.getCause());
                }
            })); }
        }
        var left = new TreeSet<String>();
        var emails = people.stream().map(Person::email).filter(e -> e != null && people.stream().filter(p -> e.equals(p.email())).count() == 1).toList();
        assertThat(emails).isNotEmpty();
        // All emails in one question for each table: one question for each email and table takes many minutes.
        for (var table : tables()) for (var email : everything().sql("SELECT e FROM unnest(string_to_array(?, ' ')) e WHERE EXISTS (SELECT 1 FROM " + table + " t WHERE company_id = ? AND t::text ILIKE '%' || e || '%')")
                .params(String.join(" ", emails), owner.companyId()).query(String.class).list()) left.add(table + ": " + email);
        // Kept on purpose: what was signed, and the list of who never wants an email again.
        left.removeIf(l -> l.startsWith("rental.signed") || l.startsWith("crm.email_choice"));
        assertThat(left).isEmpty();
        assertThat(everything().sql("SELECT count(*)::int FROM contacts.contact WHERE company_id = ? AND name <> 'Erased person'").param(owner.companyId()).query(Integer.class).single()).isZero();
    }

    private static List<String> tables() {
        return everything().sql("SELECT table_schema || '.' || table_name FROM information_schema.columns JOIN information_schema.tables USING (table_schema, table_name) WHERE column_name = 'company_id' AND table_type = 'BASE TABLE' ORDER BY 1").query(String.class).list();
    }

    private static int hits(String table, UUID company, String word) {
        return everything().sql("SELECT count(*)::int FROM " + table + " t WHERE company_id = ? AND t::text ILIKE ?").params(company, "%" + word + "%").query(Integer.class).single();
    }
}
