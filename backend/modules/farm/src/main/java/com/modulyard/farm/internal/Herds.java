package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;
import static com.modulyard.farm.internal.Settings.blank;
import static com.modulyard.farm.internal.Settings.with;

import com.modulyard.farm.internal.Costs.Subject;
import com.modulyard.inventory.Workshop.Doc;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Animals: groups, single ones with their parents, treatments with their waiting days, and what they give every day. */
@Component
class Herds {

    /** Days from mating to birth, or for eggs to hatch. */
    static final Map<String, Integer> CARRY = Map.ofEntries(Map.entry("CATTLE", 283), Map.entry("BUFFALO", 310), Map.entry("SHEEP", 147), Map.entry("GOATS", 150), Map.entry("PIGS", 114), Map.entry("POULTRY", 21), Map.entry("DUCKS", 28), Map.entry("HORSES", 340), Map.entry("RABBITS", 31));
    static final Map<String, String> GONE = Map.of("SOLD", "sold", "SLAUGHTERED", "slaughtered", "DEAD", "died", "LOST", "lost");

    record Young(String tag, String name, String sex) {}
    record Birth(LocalDate day, List<Young> young, int dead, String text) {}
    /** @param animals single ones to move, or null; @param heads how many of a counted group */
    record Leave(String state, LocalDate day, UUID contact, BigDecimal price, String why, Integer heads, UUID item, BigDecimal quantity) {}
    record Gather(LocalDate day, BigDecimal quantity, BigDecimal thrown, UUID item, String note, boolean apart) {}
    record Event(String kind, LocalDate day, BigDecimal number, String text) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Settings settings;
    private final Costs costs;
    private final Fields fields;

    Herds(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Settings settings, Costs costs, Fields fields) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.settings = settings;
        this.costs = costs;
        this.fields = fields;
    }

    private void event(UUID herd, UUID animal, String kind, LocalDate day, BigDecimal number, String text) {
        db.execute("INSERT INTO farm.event (company_id, herd_id, animal_id, kind, day, number, text, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::date, ?, ?, ?::uuid)", Actor.current().requireCompany(), herd, animal, kind, day, number, text, Actor.current().userId());
    }
    private void day(LocalDate day) { if (day == null || day.isAfter(companies.get().today())) throw Problem.invalidField("day", "Choose a day until today."); }
    /** Groups of single animals are counted by the system. */
    private void count(UUID herd) {
        var r = db.fetchOne("SELECT h.heads, (SELECT count(*)::int FROM farm.animal a WHERE a.herd_id = h.id AND a.state = 'HERE' AND a.archived_at IS NULL) FROM farm.herd h WHERE h.id = ?::uuid AND h.each_animal", herd);
        if (r != null && !r.get(0).equals(r.get(1))) db.execute("UPDATE farm.herd SET heads = ? WHERE id = ?::uuid", r.get(1), herd);
    }

    // ---- groups

    void checkHerd(Draft d) {
        fields.goods(d, "itemId");
        fields.goods(d, "feedId");
        for (var f : List.of("most", "carryDays")) if (d.get(f) instanceof Integer n && n < 1) d.problem(f, "Use 1 or more.");
        if (d.number("feedDay") != null && d.number("feedDay").signum() <= 0) d.problem("feedDay", "Enter more than zero.");
        if (!d.isNew() && d.yes("eachAnimal") != d.before().yes("eachAnimal") && d.before().get("heads") instanceof Integer n && n > 0) d.problem("eachAnimal", "Animals are in this group already.");
        if (d.isNew() && d.yes("eachAnimal")) d.set("heads", 0);
        if (d.get("heads") instanceof Integer n && n < 0) d.problem("heads", "Use 0 or more.");
        d.setIfEmpty("heads", 0);
        if (!d.isNew() && !java.util.Objects.equals(d.get("heads"), d.before().get("heads"))) d.problem("heads", "Use the buttons of the group, so that everybody sees why the number changed.");
    }
    void herdSaved(Rec r) { if (!r.yes("eachAnimal") && r.get("heads") instanceof Integer n && n > 0 && db.fetchOne("SELECT 1 FROM farm.event WHERE herd_id = ?::uuid LIMIT 1", r.id()) == null) event(r.id(), null, "CAME", companies.get().today(), BigDecimal.valueOf(n), null); }
    void archiveHerd(Rec r) {
        if (r.get("heads") instanceof Integer n && n > 0) throw Problem.conflict("Animals are in this group. Move them first.");
        if (costs.inWork(Subject.herd(r.id())).signum() != 0) costs.close(new Doc(HERD, r.id(), r.text("name"), companies.get().today()), Subject.herd(r.id()), "Feed and care of " + r.text("name"));
    }

    /** Animals came to a counted group, or were counted again. */
    void change(UUID herd, String kind, LocalDate day, int number, String text) {
        day(day);
        db.execute("SELECT 1 FROM farm.herd WHERE id = ?::uuid FOR UPDATE", herd);
        var h = records.getObject().get(HERD, herd);
        if (h.yes("eachAnimal")) throw Problem.conflict("Every animal of this group has a card of its own. Add the animal there.");
        int now = (Integer) h.get("heads");
        if (kind.equals("COUNT") ? number < 0 : number < 1) throw Problem.invalidField("number", "Enter a number.");
        int then = kind.equals("COUNT") ? number : now + number;
        records.getObject().set(HERD, herd, with("heads", then), kind.equals("COUNT") ? "counted" : "animals came");
        event(herd, null, kind, day, BigDecimal.valueOf(kind.equals("COUNT") ? then - now : number), blank(text));
    }

    // ---- single animals

    void checkAnimal(Draft d) {
        var today = companies.get().today();
        d.setIfEmpty("state", "HERE");
        var id = d.isNew() ? null : d.before().id();
        d.set("tag", blank(d.text("tag")));
        if (d.text("tag") != null && db.fetchOne("SELECT 1 FROM farm.animal WHERE lower(tag) = lower(?) AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("tag"), id) != null) d.problem("tag", "Another animal has this tag.");
        if (d.link("herdId") != null) {
            var h = db.fetchSingle("SELECT each_animal, species, most, heads, name FROM farm.herd WHERE id = ?::uuid", d.link("herdId"));
            if (!h.get(0, Boolean.class)) d.problem("herdId", "In this group animals are only counted.");
            if (!d.isNew() && !d.link("herdId").equals(d.before().link("herdId"))) {
                d.problem("herdId", "Use the button to move it.");
            }
            for (var parent : List.of("motherId", "fatherId")) if (d.link(parent) != null && (d.isNew() || !d.link(parent).equals(d.before().link(parent)))) {
                var p = db.fetchSingle("SELECT a.sex, h.species, a.born_on FROM farm.animal a JOIN farm.herd h ON h.id = a.herd_id WHERE a.id = ?::uuid", d.link(parent));
                if (d.link(parent).equals(id)) d.problem(parent, "An animal is not its own parent.");
                else if (!p.get(1).equals(h.get(1))) d.problem(parent, "This is another kind of animal.");
                else if (p.get(0).equals("FEMALE") != parent.equals("motherId")) d.problem(parent, parent.equals("motherId") ? "A mother is female." : "A father is male.");
                else if (p.get(2) != null && d.date("bornOn") != null && !p.get(2, LocalDate.class).isBefore(d.date("bornOn"))) d.problem(parent, "The parent is younger.");
            }
        }
        for (var f : List.of("bornOn", "cameOn")) if (d.date(f) != null && d.date(f).isAfter(today)) d.problem(f, "Choose a day until today.");
        if (d.date("bornOn") != null && d.date("cameOn") != null && d.date("cameOn").isBefore(d.date("bornOn"))) d.problem("cameOn", "It was not born yet.");
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "Use 0 or more.");
    }
    void animalSaved(Rec r) {
        count(r.link("herdId"));
        if (db.fetchOne("SELECT 1 FROM farm.event WHERE animal_id = ?::uuid LIMIT 1", r.id()) == null) event(r.link("herdId"), r.id(), r.is("origin", "BORN") ? "BIRTH" : "CAME", r.date("cameOn") != null ? r.date("cameOn") : r.date("bornOn") != null ? r.date("bornOn") : companies.get().today(), null, null);
    }

    private Rec here(UUID id) {
        db.execute("SELECT 1 FROM farm.animal WHERE id = ?::uuid FOR UPDATE", id);
        var a = records.getObject().get(ANIMAL, id);
        if (!a.is("state", "HERE")) throw Problem.conflict("This animal is not here any more.");
        return a;
    }

    void event(UUID id, Event e) {
        var a = here(id);
        day(e.day());
        var kind = e.kind() == null ? "" : e.kind();
        var text = blank(e.text());
        if (text != null && text.length() > 500) throw Problem.invalidField("text", "Use at most 500 characters.");
        var values = with();
        switch (kind) {
            case "WEIGHT" -> {
                if (e.number() == null || e.number().signum() <= 0) throw Problem.invalidField("number", "Enter the weight.");
                if (a.date("weighedOn") == null || !e.day().isBefore(a.date("weighedOn"))) values.putAll(with("weight", e.number(), "weighedOn", e.day()));
            }
            case "BRED" -> {
                female(a);
                values.putAll(with("bredOn", e.day(), "bredWith", text, "pregnant", false, "dueOn", null));
            }
            case "PREGNANT" -> {
                female(a);
                var from = a.date("bredOn") == null ? null : a.date("bredOn");
                if (from == null) throw Problem.conflict("Write down first when it was mated.");
                values.putAll(with("pregnant", true, "dueOn", from.plusDays(carry(a.link("herdId")))));
            }
            case "EMPTY" -> { female(a); values.putAll(with("pregnant", false, "dueOn", null, "bredOn", null, "bredWith", null)); }
            case "NOTE" -> { if (text == null) throw Problem.invalidField("text", "Write a few words."); }
            default -> throw Problem.invalidField("kind", "Choose one of the list.");
        }
        event(a.link("herdId"), id, kind, e.day(), kind.equals("WEIGHT") ? e.number() : null, text);
        if (!values.isEmpty()) records.getObject().set(ANIMAL, id, values, switch (kind) { case "WEIGHT" -> "weighed"; case "BRED" -> "mated"; case "PREGNANT" -> "carries young"; default -> "carries no young"; });
    }
    private static void female(Rec a) { if (!a.is("sex", "FEMALE")) throw Problem.conflict("This is not a female animal."); }
    int carry(UUID herd) {
        var h = db.fetchSingle("SELECT carry_days, species FROM farm.herd WHERE id = ?::uuid", herd);
        var days = h.get(0) != null ? h.get(0, Integer.class) : CARRY.get(h.get(1, String.class));
        if (days == null) throw Problem.conflict("Set in the group how many days these animals carry their young.");
        return days;
    }

    List<UUID> birth(UUID mother, Birth b) {
        var a = here(mother);
        female(a);
        day(b.day());
        var young = b.young() == null ? List.<Young>of() : b.young();
        if (young.isEmpty() && b.dead() < 1) throw Problem.invalidField("young", "Add the young ones.");
        if (young.size() > 30 || b.dead() < 0 || b.dead() > 30) throw Problem.invalidField("dead", "Use 0 to 30.");
        if (a.date("bornOn") != null && !b.day().isAfter(a.date("bornOn"))) throw Problem.invalidField("day", "The mother was not born yet.");
        // The father is known when the mating named the tag of one of our animals.
        var father = a.text("bredWith") == null ? null : db.fetchOne("SELECT f.id FROM farm.animal f JOIN farm.herd h ON h.id = f.herd_id WHERE lower(f.tag) = lower(?) AND f.sex = 'MALE' AND f.archived_at IS NULL AND h.species = (SELECT species FROM farm.herd WHERE id = ?::uuid)", a.text("bredWith"), a.link("herdId"));
        var made = young.stream().map(y -> records.getObject().create(ANIMAL, with("tag", y.tag(), "name", blank(y.name()), "sex", y.sex() == null ? "FEMALE" : y.sex(), "herdId", a.link("herdId"), "breed", a.text("breed"), "bornOn", b.day(), "origin", "BORN", "motherId", mother, "fatherId", father == null ? null : father.get(0, UUID.class), "fatherText", father == null ? a.text("bredWith") : null))).toList();
        records.getObject().set(ANIMAL, mother, with("pregnant", false, "dueOn", null, "bredOn", null, "bredWith", null, "lastBirth", b.day()), "gave birth");
        var said = new java.util.ArrayList<String>();
        if (!young.isEmpty()) said.add(String.join(", ", young.stream().map(Young::tag).toList()));
        if (b.dead() > 0) said.add(b.dead() + " born dead");
        if (blank(b.text()) != null) said.add(b.text().strip());
        event(a.link("herdId"), mother, "BIRTH", b.day(), BigDecimal.valueOf(young.size()), String.join(". ", said));
        return made;
    }

    void move(List<UUID> animals, UUID to, LocalDate day) {
        day(day);
        if (animals == null || animals.isEmpty() || animals.size() > 500) throw Problem.invalidField("animals", "Choose 1 to 500 animals.");
        var h = records.getObject().get(HERD, to);
        if (!h.yes("eachAnimal")) throw Problem.invalidField("herd", "In this group animals are only counted.");
        for (var id : animals.stream().distinct().sorted().toList()) {
            var a = here(id);
            var from = a.link("herdId");
            if (from.equals(to)) continue;
            var old = db.fetchSingle("SELECT name, species FROM farm.herd WHERE id = ?::uuid", from);
            if (!old.get(1).equals(h.text("species"))) throw Problem.invalidField("herd", "This group has another kind of animal.");
            records.getObject().set(ANIMAL, id, with("herdId", to), "moved to " + h.text("name"));
            event(to, id, "MOVED", day, null, old.get(0) + " to " + h.text("name"));
            count(from);
        }
        count(to);
        if (h.get("most") instanceof Integer most && db.fetchSingle("SELECT heads FROM farm.herd WHERE id = ?::uuid", to).get(0, Integer.class) > most) throw Problem.conflict("There is room for " + most + " animals only.");
    }

    /** One animal goes, or some of a counted group. Meat goes into the stock when an item is given. */
    void leave(UUID herd, UUID animal, Leave l) {
        day(l.day());
        if (l.state() == null || !GONE.containsKey(l.state())) throw Problem.invalidField("state", "Choose one of the list.");
        if (l.price() != null && l.price().signum() < 0) throw Problem.invalidField("price", "Use 0 or more.");
        var a = animal == null ? null : here(animal);
        var of = a == null ? herd : a.link("herdId");
        db.execute("SELECT 1 FROM farm.herd WHERE id = ?::uuid FOR UPDATE", of);
        var h = records.getObject().get(HERD, of);
        if (l.state().equals("SLAUGHTERED") || l.state().equals("SOLD")) {
            var one = a == null ? null : a.date("meatFrom");
            var all = h.date("meatFrom");
            var until = one == null || all != null && all.isAfter(one) ? all : one;
            if (until != null && l.day().isBefore(until) && l.state().equals("SLAUGHTERED")) throw Problem.conflict("Its meat may be used only from " + companies.get().date(until) + ". " + (a != null && until.equals(one) ? a.text("waitReason") : h.text("waitReason")));
        }
        if (a == null) {
            if (h.yes("eachAnimal")) throw Problem.conflict("Every animal of this group has a card of its own. Choose the animal.");
            int now = (Integer) h.get("heads");
            if (l.heads() == null || l.heads() < 1 || l.heads() > now) throw Problem.invalidField("heads", "Use 1 to " + now + ".");
            records.getObject().set(HERD, of, with("heads", now - l.heads()), GONE.get(l.state()));
        } else {
            records.getObject().set(ANIMAL, animal, with("state", l.state(), "leftOn", l.day(), "leftTo", l.contact(), "leftPrice", l.price(), "leftWhy", blank(l.why()), "pregnant", false, "dueOn", null), GONE.get(l.state()));
            count(of);
        }
        var word = GONE.get(l.state());
        event(of, animal, "LEFT", l.day(), a == null ? BigDecimal.valueOf(l.heads()) : null, Character.toUpperCase(word.charAt(0)) + word.substring(1) + (blank(l.why()) == null ? "" : ". " + l.why().strip()));
        if (l.item() != null) {
            if (!l.state().equals("SLAUGHTERED")) throw Problem.invalidField("item", "Only for slaughtered animals.");
            if (l.quantity() == null || l.quantity().signum() <= 0) throw Problem.invalidField("quantity", "Enter more than zero.");
            store(h, l.item(), l.day(), l.quantity(), BigDecimal.ZERO, a == null ? l.heads() : 1, "Meat of " + (a == null ? h.text("name") : a.text("tag")));
        }
    }

    // ---- treatments

    void checkTreatment(Draft d) {
        var today = companies.get().today();
        if (d.isNew()) d.set("number", numbers.next("TRT", today));
        if ((d.link("animalId") == null) == (d.link("herdId") == null)) { d.problem("animalId", "Choose one animal, or a whole group."); return; }
        if (!d.isNew()) for (var f : List.of("animalId", "herdId")) if (!java.util.Objects.equals(d.link(f), d.before().link(f))) d.problem(f, "Write a new treatment for another animal.");
        if (d.link("productId") == null || d.date("givenOn") == null) return;
        if (d.date("givenOn").isAfter(today)) d.problem("givenOn", "Choose a day until today.");
        d.setIfEmpty("days", 1);
        if (d.get("days") instanceof Integer n && (n < 1 || n > 60)) { d.problem("days", "Use 1 to 60."); return; }
        var p = db.fetchSingle("SELECT kind, milk_days, meat_days, approved_until, dose FROM farm.product WHERE id = ?::uuid", d.link("productId"));
        if (!p.get(0).equals("MEDICINE")) d.problem("productId", "Choose a medicine.");
        if (p.get(3) != null && p.get(3, LocalDate.class).isBefore(d.date("givenOn"))) d.problem("productId", "It was allowed only until " + companies.get().date(p.get(3, LocalDate.class)) + ".");
        d.setIfEmpty("dose", p.get(4, String.class));
        var last = d.date("givenOn").plusDays((Integer) d.get("days") - 1);
        d.set("milkFrom", p.get(1, Integer.class) == 0 ? null : last.plusDays(p.get(1, Integer.class)));
        d.set("meatFrom", p.get(2, Integer.class) == 0 ? null : last.plusDays(p.get(2, Integer.class)));
    }
    /** The longest wait counts. It is worked out anew, so that a corrected or archived treatment counts no more. */
    void waits(UUID animal, UUID herd) {
        var of = animal != null ? "animal" : "herd";
        var r = db.fetchSingle("SELECT max(t.milk_from), max(t.meat_from), (array_agg(p.name ORDER BY greatest(t.milk_from, t.meat_from) DESC NULLS LAST, t.id))[1], (array_agg(t.given_on ORDER BY greatest(t.milk_from, t.meat_from) DESC NULLS LAST, t.id))[1] FROM farm.treatment t JOIN farm.product p ON p.id = t.product_id WHERE t." + of + "_id = ?::uuid AND t.archived_at IS NULL", animal != null ? animal : herd);
        records.getObject().set(animal != null ? ANIMAL : HERD, animal != null ? animal : herd, with("milkFrom", r.get(0, LocalDate.class), "meatFrom", r.get(1, LocalDate.class), "waitReason", r.get(0) == null && r.get(1) == null ? null : r.get(2, String.class) + " was given on " + companies.get().date(r.get(3, LocalDate.class)) + "."), "treated");
    }
    void treated(Rec t) { waits(t.link("animalId"), t.link("herdId")); }

    // ---- what they give

    UUID gather(UUID herd, Gather g) {
        day(g.day());
        db.execute("SELECT 1 FROM farm.herd WHERE id = ?::uuid FOR UPDATE", herd);
        var h = records.getObject().get(HERD, herd);
        var item = g.item() != null ? g.item() : h.link("itemId");
        if (item == null) throw Problem.invalidField("item", "Choose what they give.");
        var got = g.quantity() == null ? BigDecimal.ZERO : g.quantity();
        var thrown = g.thrown() == null ? BigDecimal.ZERO : g.thrown();
        if (got.signum() < 0) throw Problem.invalidField("quantity", "Use 0 or more.");
        if (thrown.signum() < 0) throw Problem.invalidField("thrown", "Use 0 or more.");
        if (got.signum() + thrown.signum() == 0) throw Problem.invalidField("quantity", "Enter how much it was.");
        if (got.signum() > 0) {
            if (h.date("milkFrom") != null && g.day().isBefore(h.date("milkFrom"))) throw Problem.invalidField("quantity", "Throw it away until " + companies.get().date(h.date("milkFrom")) + ". " + h.text("waitReason"));
            var ill = waiting(herd, g.day());
            if (!ill.isEmpty() && !g.apart()) throw Problem.invalidField("apart", "Say that you kept these apart: " + String.join(", ", ill) + ".");
        }
        return store(h, item, g.day(), got, thrown, (Integer) h.get("heads"), blank(g.note()));
    }
    /** Animals whose milk or eggs must not be used on this day. */
    List<String> waiting(UUID herd, LocalDate day) { return db.fetch("SELECT tag FROM farm.animal WHERE herd_id = ?::uuid AND state = 'HERE' AND archived_at IS NULL AND milk_from > ?::date ORDER BY tag", herd, day).getValues(0, String.class); }

    private UUID store(Rec h, UUID item, LocalDate day, BigDecimal got, BigDecimal thrown, int heads, String note) {
        if (costs.tracking(item).equals("SERIAL")) throw Problem.conflict("This item has serial numbers. Give it batches, or nothing.");
        var number = numbers.next("GTH", day);
        var id = Actor.withModuleRights(() -> records.getObject().make(GATHERED, with("number", number, "herdId", h.id(), "itemId", item, "day", day, "quantity", got, "thrown", thrown, "heads", heads, "personId", Actor.current().userId(), "note", note)));
        if (got.signum() > 0) {
            var value = costs.make(new Doc(GATHERED, id, number, day), settings.warehouse(), Subject.herd(h.id()), item, got, number, null, costs.unitCost(item).multiply(got), "Gathered " + number);
            if (value.signum() > 0) records.getObject().set(GATHERED, id, with("value", value), "value set");
        }
        return id;
    }

    /** Feed and care that no milk or eggs carried become a cost at the start of each month. */
    void month(LocalDate today) {
        if (today.getDayOfMonth() != 1) return;
        for (var r : db.fetch("SELECT h.id, h.name FROM farm.herd h WHERE (SELECT coalesce(sum(c.in_work), 0) FROM farm.cost c WHERE c.herd_id = h.id) <> 0 ORDER BY h.id")) costs.close(new Doc(HERD, r.get(0, UUID.class), r.get(1, String.class), today), Subject.herd(r.get(0, UUID.class)), "Feed and care of " + r.get(1));
    }
}
