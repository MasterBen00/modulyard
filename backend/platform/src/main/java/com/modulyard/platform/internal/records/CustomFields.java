package com.modulyard.platform.internal.records;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Formula;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Fields a company adds for itself. Removing one hides it and keeps its values. */
@RestController
class CustomFields {

    static final String MANAGE = "platform.custom_fields.manage";
    private static final Set<Kind> ALLOWED = Set.of(Kind.TEXT, Kind.LONG_TEXT, Kind.WHOLE_NUMBER, Kind.DECIMAL, Kind.MONEY, Kind.DATE, Kind.YES_NO, Kind.CHOICE, Kind.LINK, Kind.FILE);

    record NewField(String recordType, String title, Kind kind, boolean required, List<String> choices, String linkTo, Field.Only only, String formula) {}

    private final DSLContext db;
    private final Types types;
    private final History history;

    CustomFields(DSLContext db, Types types, History history) {
        this.db = db;
        this.types = types;
        this.history = history;
    }

    @PostMapping("/api/custom-fields")
    @Transactional
    public Map<String, String> add(@RequestBody NewField field) {
        var actor = Actor.current();
        actor.require(MANAGE);
        var known = types.fields(types.get(field.recordType()));
        if (field.title() == null || field.title().isBlank() || field.title().length() > 80) throw Problem.invalidField("title", "Enter a name of up to 80 characters.");
        if (field.kind() == null || !ALLOWED.contains(field.kind())) throw Problem.invalidField("kind", "Choose a type from the list.");
        if (field.kind() == Kind.FILE && field.required()) throw Problem.invalidField("required", "A file is added after the first save, so it cannot be required.");
        var choices = field.choices() == null ? List.<String>of() : field.choices().stream().map(String::strip).filter(c -> !c.isEmpty()).distinct().toList();
        if (field.kind() == Kind.CHOICE && choices.size() < 2) throw Problem.invalidField("choices", "Enter at least two choices.");
        if (field.kind() == Kind.LINK && !Field.MEMBER.equals(field.linkTo()) && (field.linkTo() == null || !types.exists(field.linkTo()))) {
            throw Problem.invalidField("linkTo", "Choose what this links to.");
        }
        var only = field.only() == null || field.only().field() == null || field.only().field().isBlank() ? null : only(field.only(), known);
        var formula = field.formula() == null || field.formula().isBlank() ? null : formula(field, known);
        var base = field.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^[^a-z]+|_+$", "");
        if (base.isEmpty()) base = "field";
        var start = base.length() > 34 ? base.substring(0, 34) : base;
        var used = db.fetch("SELECT key FROM platform.custom_field WHERE record_type = ?", field.recordType()).getValues(0, String.class);
        var key = start;
        for (int i = 2; used.contains(key); i++) key = start + "_" + i;
        var id = db.fetchSingle("""
                INSERT INTO platform.custom_field (company_id, record_type, key, title, kind, required, choices, link_to, position, only_field, only_values, formula)
                VALUES (?::uuid, ?, ?, ?, ?, ?, ?::text[], ?, ?, ?, ?::text[], ?) RETURNING id
                """, actor.companyId(), field.recordType(), key, field.title().strip(), field.kind().name(), field.required(),
                choices.toArray(String[]::new), field.kind() == Kind.LINK ? field.linkTo() : null, used.size(), only == null ? null : only.field(), only == null ? new String[0] : only.values().toArray(String[]::new), formula).get(0, UUID.class);
        history.add("custom_field", id, "created", Map.of("title", new History.Change(null, field.title())));
        return Map.of("name", "custom." + key);
    }

    private static Field.Only only(Field.Only wish, List<Field> known) {
        var other = known.stream().filter(f -> f.name().equals(wish.field()) && f.viewPermission() == null && Set.of(Kind.CHOICE, Kind.LINK, Kind.YES_NO).contains(f.kind())).findFirst().orElseThrow(() -> Problem.invalidField("only", "Choose a field from the list."));
        var values = new ArrayList<String>();
        for (var value : wish.values() == null ? List.<String>of() : wish.values()) {
            try {
                var read = Values.read(other, value);
                if (read != null && !values.contains(read.toString())) values.add(read.toString());
            } catch (Values.Wrong e) {
                throw Problem.invalidField("only", e.getMessage());
            }
        }
        if (values.isEmpty() || values.size() > 100) throw Problem.invalidField("only", "Choose at least one value, and at most 100.");
        return new Field.Only(other.name(), values);
    }

    // ---- fields that are worked out

    /** What a number is called in a formula, such as list_price. */
    private static String word(Field field) { return field.custom() ? field.name().substring("custom.".length()) : field.column(); }

    /** Not a field that some people must not see, as the result would tell them. Not another worked-out one, as the order would matter. */
    private static boolean usable(Field f) { return Set.of(Kind.WHOLE_NUMBER, Kind.DECIMAL, Kind.MONEY).contains(f.kind()) && f.viewPermission() == null && f.formula() == null; }

    private static String formula(NewField field, List<Field> known) {
        if (!Set.of(Kind.WHOLE_NUMBER, Kind.DECIMAL, Kind.MONEY).contains(field.kind())) throw Problem.invalidField("formula", "Only a number or money can be worked out.");
        if (field.required()) throw Problem.invalidField("required", "This is worked out, so nobody can fill it in.");
        try {
            var formula = new Formula(field.formula());
            var words = known.stream().filter(CustomFields::usable).map(CustomFields::word).distinct().toList();
            for (var name : formula.names()) if (!words.contains(name)) throw Problem.invalidField("formula", "There is no number called " + name + ". " + (words.isEmpty() ? "These records have no numbers yet." : "You can use " + String.join(", ", words) + "."));
            if (formula.names().isEmpty()) throw Problem.invalidField("formula", "Use at least one number of the record.");
            return formula.text();
        } catch (Formula.Wrong e) {
            throw Problem.invalidField("formula", e.getMessage());
        }
    }

    /** Empty when a number it needs is empty, or when it cannot be worked out. */
    static void workOut(List<Field> fields, Draft draft) {
        for (var field : fields) {
            if (field.formula() == null) continue;
            Object result = null;
            if (field.only() == null || field.only().fits(draft.get(field.only().field()))) try {
                var value = new Formula(field.formula()).value(name -> fields.stream().filter(f -> usable(f) && word(f).equals(name)).findFirst().map(f -> draft.get(f.name())).map(v -> new BigDecimal(v.toString())).orElse(null));
                result = Values.read(field, value.setScale(field.kind() == Kind.WHOLE_NUMBER ? 0 : field.kind() == Kind.MONEY ? 2 : 6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString());
            } catch (Formula.Wrong | Values.Wrong e) { /* Then there is nothing to show. */ }
            draft.set(field.name(), result);
        }
    }

    @DeleteMapping("/api/custom-fields/{recordType}/{key}")
    @Transactional
    public void remove(@PathVariable String recordType, @PathVariable String key) {
        Actor.current().require(MANAGE);
        var row = db.fetchOne("UPDATE platform.custom_field SET archived_at = now() WHERE record_type = ? AND key = ? AND archived_at IS NULL RETURNING id", recordType, key);
        if (row == null) throw Problem.notFound();
        history.add("custom_field", row.get(0, UUID.class), "removed");
    }
}
