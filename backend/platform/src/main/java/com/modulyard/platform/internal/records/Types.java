package com.modulyard.platform.internal.records;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Every record type in the app and those the company made itself, with the current company's custom fields added. */
@Component
public class Types {

    private final Map<String, RecordType> types = new TreeMap<>();
    private final DSLContext db;
    private final OwnTypes own;

    Types(List<RecordType> all, DSLContext db, OwnTypes own) {
        this.db = db;
        this.own = own;
        for (var type : all) {
            if (types.put(type.key(), type) != null) throw new IllegalStateException("Two record types are called " + type.key());
        }
        for (var type : all) for (var field : type.fields()) {
            checkLink(type, field);
            field.lines().forEach(line -> checkLink(type, line));
        }
    }

    private void checkLink(RecordType type, Field field) {
        if (field.linkTo() != null && !field.linkTo().equals(Field.MEMBER) && !field.linkTo().equals(Field.ROLE) && !types.containsKey(field.linkTo())) {
            throw new IllegalStateException(type.key() + "." + field.name() + " links to unknown type " + field.linkTo());
        }
    }

    public Collection<RecordType> all() {
        var mine = own.all();
        if (mine.isEmpty()) return types.values();
        var all = new ArrayList<>(types.values());
        all.addAll(mine);
        return all;
    }

    public RecordType get(String key) {
        if (key == null) throw Problem.notFound();
        var type = types.get(key);
        return type == null ? own.find(key).orElseThrow(Problem::notFound) : type;
    }

    boolean exists(String key) {
        return types.containsKey(key) || own.exists(key);
    }

    public List<Field> fields(RecordType type) {
        var fields = new ArrayList<>(type.fields());
        fields.add(Field.link("ownerId", "Owner", Field.MEMBER).hiddenInList());
        fields.add(Field.of("createdAt", "Added", Field.Kind.MOMENT).asReadOnly().hiddenInList());
        fields.add(Field.of("updatedAt", "Last changed", Field.Kind.MOMENT).asReadOnly().hiddenInList());
        fields.addAll(db.resultQuery("""
                SELECT key, title, kind, required, choices, link_to, only_field, only_values, formula FROM platform.custom_field
                 WHERE record_type = ? AND archived_at IS NULL ORDER BY position, id
                """, type.key()).fetch(r -> {
                    var kind = Field.Kind.valueOf(r.get(2, String.class));
                    var choices = Arrays.stream(r.get(4, String[].class)).map(c -> new Field.Choice(c, c)).toList();
                    var field = new Field("custom." + r.get(0, String.class), r.get(1, String.class), kind, r.get(3, Boolean.class),
                            r.get(8) != null, false, true, choices, r.get(5, String.class), null, null, null, List.of(), true, null, r.get(6) == null ? null : new Field.Only(r.get(6, String.class), List.of(r.get(7, String[].class))), r.get(8, String.class));
                    return field;
                }));
        return fields;
    }
}
