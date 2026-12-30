package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class FarmTypes {

    static final String WORK = "farm.diary.write", REAP = "farm.harvest.bring_in", CARE = "farm.animals.care", MONEY = "farm.money.see", REPORTS = "farm.reports.see", SETTINGS = "farm.settings.manage";
    static final String[] KINDS = {"SOIL", "Work the soil", "SOW", "Sow or plant", "FERTILISE", "Fertilise", "SPRAY", "Spray", "WATER", "Water", "WEED", "Weed", "PRUNE", "Prune or tie", "LOOK", "Look for pests and illness", "HARVEST", "Harvest", "FEED", "Feed", "CLEAN", "Clean", "CARE", "Care for animals", "REPAIR", "Repair", "OTHER", "Other"};
    private static final String[] SPECIES = {"CATTLE", "Cattle", "BUFFALO", "Buffalo", "SHEEP", "Sheep", "GOATS", "Goats", "PIGS", "Pigs", "POULTRY", "Chickens and turkeys", "DUCKS", "Ducks and geese", "HORSES", "Horses", "BEES", "Bees", "FISH", "Fish", "RABBITS", "Rabbits", "OTHER", "Other"};

    private static Field name(String title) { return Field.text("name", title).asRequired().searchable(); }
    private static Field note() { return lng("note", "Note"); }
    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field number(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY).sensitive(MONEY); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field photo() { return Field.of("photo", "Photo", Kind.FILE).hiddenInList(); }
    private static Field item(String name, String title) { return Field.link(name, title, Catalogue.ITEM); }
    private static Field series() { return Field.text("number", "Number").asReadOnly().searchable(); }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) { return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); }); }

    @Bean static ModuleTables farmTables() { return new ModuleTables("farm", List.of("contacts", "catalogue", "accounting", "inventory")); }
    @Bean
    static PersonalData farmPersonalData() {
        return new PersonalData(
                Place.of("Fields we rent", "farm.field").where("t.landlord_id = who.contact").erase("note").busyWhen("t.archived_at IS NULL", "We still rent a field from this person."),
                Place.of("Animals bought or sold", "farm.animal").where("t.came_from = who.contact OR t.left_to = who.contact").erase("left_why", "note"),
                Place.of("Treatments by a vet", "farm.treatment").where("t.vet_id = who.contact").erase("given_by", "note"));
    }
    @Bean NumberSeries farmPlantingNumbers() { return new NumberSeries("PLT", "Plantings"); }
    @Bean NumberSeries farmTaskNumbers() { return new NumberSeries("FWK", "Work on the farm"); }
    @Bean NumberSeries farmHarvestNumbers() { return new NumberSeries("HRV", "Harvests"); }
    @Bean NumberSeries farmTreatmentNumbers() { return new NumberSeries("TRT", "Treatments of animals"); }
    @Bean NumberSeries farmGatheredNumbers() { return new NumberSeries("GTH", "Milk, eggs and more"); }
    @Bean
    ModuleManifest farmManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(WORK, "Write down work that was done, with the goods it used", false), new Permission(REAP, "Sow and harvest", false), new Permission(CARE, "Weigh, move and care for animals, and write down what they give", false),
                new Permission(MONEY, "See what plantings and animals cost", false, Staff.NOTHING), new Permission(REPORTS, "See the reports of the farm", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of the farm", false, Staff.NOTHING)));
        for (var key : List.of(PLANTING, TASK, HARVEST, HERD, ANIMAL, TREATMENT, GATHERED, FIELD, CROP, PRODUCT)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("farm", "Farm", List.of("contacts", "catalogue", "accounting", "inventory"), all);
    }

    // ---- set up

    @Bean
    RecordType farmField(Fields rules) {
        return RecordType.forSetUp(FIELD, "Field", "Fields", "farm.field", "name", name("Name"), Field.choice("kind", "Kind", "FIELD", "Field", "GREENHOUSE", "Greenhouse", "ORCHARD", "Orchard or vineyard", "PASTURE", "Pasture", "BARN", "Barn or stable", "POND", "Pond", "OTHER", "Other").asRequired().startingWith("FIELD"), number("area", "Area, in the unit of your settings").asRequired(),
                        Field.choice("soil", "Soil", "SAND", "Sand", "LOAM", "Loam", "CLAY", "Clay", "SILT", "Silt", "PEAT", "Peat", "CHALK", "Chalk"), number("ph", "pH of the soil").hiddenInList(), date("testedOn", "Soil tested on").hiddenInList(), yes("watered", "Can be watered"), date("organicSince", "Organic since").hiddenInList(),
                        Field.choice("owned", "Whose it is", "OWN", "Ours", "RENTED", "Rented").asRequired().startingWith("OWN"), Field.link("landlordId", "Rented from", Contacts.CONTACT).hiddenInList(), money("rent", "Rent for a year").hiddenInList(), date("rentUntil", "Rented until").hiddenInList(),
                        number("latitude", "Latitude").hiddenInList(), number("longitude", "Longitude").hiddenInList(), Field.of("enterFrom", "Nobody goes in before", Kind.MOMENT).asReadOnly().hiddenInList(), whole("place", "Place in the list").startingWith("0").hiddenInList(), photo(), note())
                .sortedBy("place").beforeSave(rules::checkField).beforeArchive(rules::archiveField);
    }
    @Bean
    RecordType farmCrop(Fields rules) {
        return RecordType.forSetUp(CROP, "Crop", "Crops", "farm.crop", "name", name("Name"), Field.text("variety", "Variety").searchable(), item("itemId", "What the harvest is in the stock").asRequired(), Field.text("family", "Plant family, such as nightshade"), whole("restYears", "Years before this family grows on the same field again").startingWith("0").hiddenInList(),
                        whole("days", "Days from sowing to harvest"), number("expected", "Usual harvest for one unit of area"), whole("keepsDays", "Keeps so many days").hiddenInList(), Field.text("spacing", "Distance and depth").hiddenInList(), Field.of("about", "About it, for the page of a harvest", Kind.LONG_TEXT).hiddenInList(),
                        Field.lines("steps", "Usual work", "farm.crop_step", whole("day", "Day after sowing. Use a minus for before").asRequired(), Field.choice("kind", "Kind", KINDS).asRequired(), Field.text("text", "What to do").asRequired(), item("itemId", "Goods"), number("perArea", "How much for one unit of area")), photo(), note())
                .sortedBy("name").beforeSave(rules::checkCrop);
    }
    @Bean
    RecordType farmProduct(Fields rules) {
        return RecordType.forSetUp(PRODUCT, "Spray, fertiliser or medicine", "Sprays and medicines", "farm.product", "name", name("Name on the label"), Field.choice("kind", "Kind", "SPRAY", "Spray", "FERTILISER", "Fertiliser", "MEDICINE", "Medicine for animals").asRequired().startingWith("SPRAY"), item("itemId", "The same in the stock"), Field.text("substance", "Active substance").searchable(),
                        Field.text("approval", "Number of the approval").searchable(), date("approvedUntil", "Allowed until"), yes("organic", "Allowed in organic farming").hiddenInList(), number("mostPerArea", "At most for one unit of area").hiddenInList(), whole("mostTimes", "At most so many times on one planting").hiddenInList(),
                        whole("harvestDays", "Days to wait before the harvest").startingWith("0"), whole("enterHours", "Hours nobody goes in").startingWith("0").hiddenInList(), whole("milkDays", "Days to wait for milk and eggs").startingWith("0").hiddenInList(), whole("meatDays", "Days to wait for meat").startingWith("0").hiddenInList(), Field.text("dose", "Usual dose").hiddenInList(), note())
                .sortedBy("name").beforeSave(rules::checkProduct);
    }

    // ---- fields

    @Bean
    RecordType farmPlanting(Fields rules, Access access) {
        return new RecordType(PLANTING, "Planting", "Plantings", "farm.planting", "title", Field.text("title", "Planting").asReadOnly().searchable(), series(), Field.link("fieldId", "Field", FIELD).asRequired(), Field.link("cropId", "Crop", CROP).asRequired(), number("area", "Area. Left empty, all that is free"),
                Field.choice("state", "State", "PLANNED", "Planned", "GROWING", "Growing", "HARVEST", "Being harvested", "DONE", "Finished", "FAILED", "Lost", "CANCELLED", "Cancelled").asReadOnly(), date("sowOn", "Sow on").asRequired().startingWith("TODAY"), date("sownOn", "Sown on").asReadOnly(), date("readyOn", "Ready on"), number("expected", "Expected harvest"), number("harvested", "Harvested").asReadOnly(),
                date("harvestFrom", "Harvest not before").asReadOnly().hiddenInList(), Field.text("waitReason", "Because").asReadOnly().hiddenInList(), date("finishedOn", "Finished on").asReadOnly().hiddenInList(), Field.text("why", "What happened").asReadOnly().hiddenInList(), note())
                .sortedBy("-sowOn").beforeSave(rules::checkPlanting).afterSave(rules::saved)
                .lockedWhen(r -> r.is("state", "DONE") || r.is("state", "FAILED") ? Optional.of("This planting is finished.") : r.is("state", "CANCELLED") ? Optional.of("This was cancelled.") : Optional.empty())
                .beforeArchive(r -> { if (!r.is("state", "CANCELLED")) throw Problem.conflict("Cancel it first. A planting with work or a harvest stays."); })
                .action(step(PLANTING, "cancel", "Cancel", true, access, r -> r.is("state", "PLANNED"), rules::cancel));
    }
    @Bean
    RecordType farmTask(Work rules, Access access) {
        return new RecordType(TASK, "Work", "Work diary", "farm.task", "title", Field.text("title", "What to do").asRequired().searchable(), series(), Field.choice("kind", "Kind", KINDS).asRequired().startingWith("OTHER"), Field.choice("state", "State", "PLANNED", "To do", "DONE", "Done", "CANCELLED", "Cancelled").asReadOnly(),
                Field.link("plantingId", "Planting", PLANTING), Field.link("fieldId", "Field", FIELD), Field.link("herdId", "Animals", HERD), Field.link("personId", "Who", Field.MEMBER), date("dueOn", "On").asRequired().startingWith("TODAY"), whole("againDays", "Again after so many days").hiddenInList(),
                Field.lines("lines", "Goods", "farm.task_line", item("itemId", "Goods").asRequired(), number("quantity", "How much").asRequired(), Field.text("lot", "Batch").asReadOnly()),
                Field.of("doneAt", "Done at", Kind.MOMENT).asReadOnly(), number("hours", "Hours").asReadOnly().hiddenInList(), money("otherCost", "Other cost").asReadOnly().hiddenInList(), Field.text("weather", "Weather").asReadOnly().hiddenInList(), Field.text("result", "Result").asReadOnly().hiddenInList(), note())
                .sortedBy("-dueOn").beforeSave(rules::check).lockedWhen(r -> r.is("state", "DONE") ? Optional.of("This work is done.") : r.is("state", "CANCELLED") ? Optional.of("This was cancelled.") : Optional.empty())
                .beforeArchive(r -> { if (r.is("state", "DONE")) throw Problem.conflict("Work that is done stays in the diary."); })
                .action(step(TASK, "cancel", "Cancel", true, access, r -> r.is("state", "PLANNED"), rules::cancel));
    }
    @Bean
    RecordType farmHarvest() {
        return new RecordType(HARVEST, "Harvest", "Harvests", "farm.harvest", "number", series(), Field.link("plantingId", "Planting", PLANTING).asReadOnly(), item("itemId", "What").asReadOnly(), date("day", "On").asReadOnly(), number("quantity", "How much").asReadOnly(), number("lost", "Thrown away").asReadOnly(), Field.text("grade", "Quality"), Field.text("lot", "Batch").asReadOnly().searchable(), date("bestBefore", "Best before").asReadOnly().hiddenInList(),
                Field.link("personId", "Brought in by", Field.MEMBER).asReadOnly().hiddenInList(), money("value", "Value").asReadOnly(), note())
                .createdBySystem().sortedBy("-number").beforeArchive(r -> { throw Problem.conflict("A harvest is in the stock. Correct the stock with a count or an adjustment."); });
    }

    // ---- animals

    @Bean
    RecordType farmHerd(Herds rules) {
        return new RecordType(HERD, "Group of animals", "Groups of animals", "farm.herd", "name", name("Name"), Field.choice("species", "Animals", SPECIES).asRequired().startingWith("CATTLE"), Field.choice("purpose", "Kept for", "MILK", "Milk", "MEAT", "Meat", "EGGS", "Eggs", "WOOL", "Wool", "HONEY", "Honey", "BREEDING", "Breeding", "MIXED", "Several things").asRequired().startingWith("MIXED"), yes("eachAnimal", "Every animal has a card of its own").startingWith("true"),
                whole("heads", "How many. Counted by itself when each has a card"), whole("most", "Room for").hiddenInList(), Field.link("fieldId", "Where they are", FIELD), item("itemId", "What they give, such as milk or eggs"), item("feedId", "Usual feed").hiddenInList(), number("feedDay", "Feed for one animal a day").hiddenInList(), whole("carryDays", "Days from mating to birth, if not the usual ones").hiddenInList(),
                date("milkFrom", "Milk and eggs may be used from").asReadOnly().hiddenInList(), date("meatFrom", "Meat may be used from").asReadOnly().hiddenInList(), Field.text("waitReason", "Because").asReadOnly().hiddenInList(), note())
                .sortedBy("name").beforeSave(rules::checkHerd).afterSave(rules::herdSaved).beforeArchive(rules::archiveHerd);
    }
    @Bean
    RecordType farmAnimal(Herds rules) {
        return new RecordType(ANIMAL, "Animal", "Animals", "farm.animal", "tag", Field.text("tag", "Ear tag or number").asRequired().searchable(), Field.text("name", "Name").searchable(), Field.link("herdId", "Group", HERD).asRequired(), Field.choice("state", "State", "HERE", "Here", "SOLD", "Sold", "SLAUGHTERED", "Slaughtered", "DEAD", "Died", "LOST", "Lost").asReadOnly(), Field.choice("sex", "Sex", "FEMALE", "Female", "MALE", "Male", "CASTRATED", "Castrated").asRequired().startingWith("FEMALE"),
                Field.text("breed", "Breed").searchable(), date("bornOn", "Born on"), Field.link("motherId", "Mother", ANIMAL).hiddenInList(), Field.link("fatherId", "Father", ANIMAL).hiddenInList(), Field.text("fatherText", "Father, if he is not ours").hiddenInList(), Field.choice("origin", "Where from", "BORN", "Born here", "BOUGHT", "Bought").asRequired().startingWith("BORN").hiddenInList(), date("cameOn", "Came on").hiddenInList(), Field.link("cameFrom", "Bought from", Contacts.CONTACT).hiddenInList(), money("price", "Price paid").hiddenInList(),
                number("weight", "Weight").asReadOnly(), date("weighedOn", "Weighed on").asReadOnly().hiddenInList(), date("bredOn", "Mated on").asReadOnly().hiddenInList(), Field.text("bredWith", "Mated with").asReadOnly().hiddenInList(), yes("pregnant", "Carries young").asReadOnly().hiddenInList(), date("dueOn", "Birth expected on").asReadOnly(), date("lastBirth", "Last gave birth on").asReadOnly().hiddenInList(),
                date("milkFrom", "Milk and eggs may be used from").asReadOnly().hiddenInList(), date("meatFrom", "Meat may be used from").asReadOnly().hiddenInList(), Field.text("waitReason", "Because").asReadOnly().hiddenInList(),
                date("leftOn", "Left on").asReadOnly().hiddenInList(), Field.link("leftTo", "Went to", Contacts.CONTACT).asReadOnly().hiddenInList(), money("leftPrice", "Price we got").asReadOnly().hiddenInList(), Field.text("leftWhy", "Why").asReadOnly().hiddenInList(), photo(), note())
                .sortedBy("tag").beforeSave(rules::checkAnimal).afterSave(rules::animalSaved).beforeArchive(r -> { if (r.is("state", "HERE")) throw Problem.conflict("Say first what became of this animal."); });
    }
    @Bean
    RecordType farmTreatment(Herds rules) {
        return new RecordType(TREATMENT, "Treatment", "Treatments", "farm.treatment", "number", series(), Field.link("animalId", "Animal", ANIMAL), Field.link("herdId", "Or the whole group", HERD), Field.link("productId", "Medicine", PRODUCT).asRequired(), date("givenOn", "First given on").asRequired().startingWith("TODAY"), whole("days", "Days in a row").startingWith("1"), Field.text("dose", "Dose. Left empty, the usual one"), Field.text("lot", "Batch on the package").hiddenInList(),
                Field.text("reason", "Why").asRequired(), Field.text("givenBy", "Given by").hiddenInList(), Field.link("vetId", "Vet", Contacts.CONTACT).hiddenInList(), date("milkFrom", "Milk and eggs may be used from").asReadOnly(), date("meatFrom", "Meat may be used from").asReadOnly(), note())
                .sortedBy("-number").beforeSave(rules::checkTreatment).afterSave(rules::treated).beforeArchive(r -> { throw Problem.conflict("The register of medicines keeps every line. Correct this one instead."); });
    }
    @Bean
    RecordType farmGathered() {
        return new RecordType(GATHERED, "Milk, eggs and more", "Milk, eggs and more", "farm.gathered", "number", series(), Field.link("herdId", "From", HERD).asReadOnly(), item("itemId", "What").asReadOnly(), date("day", "On").asReadOnly(), number("quantity", "Into the stock").asReadOnly(), number("thrown", "Thrown away").asReadOnly(), whole("heads", "Animals").asReadOnly().hiddenInList(), money("value", "Value").asReadOnly().hiddenInList(), Field.link("personId", "By", Field.MEMBER).asReadOnly().hiddenInList(), note())
                .createdBySystem().sortedBy("-number").beforeArchive(r -> { throw Problem.conflict("This is in the stock. Correct the stock with a count or an adjustment."); });
    }
}
