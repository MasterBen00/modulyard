package com.modulyard.platform.internal.records;

import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Record details for other parts of the core. */
@Component
public class RecordFields {

    private final Types types;

    RecordFields(Types types) {
        this.types = types;
    }

    public RecordType type(String key) {
        return types.get(key);
    }

    @Transactional(readOnly = true)
    public List<Field> visible(String key) {
        return types.fields(types.get(key)).stream().filter(f -> f.viewPermission() == null || Actor.current().can(f.viewPermission())).toList();
    }
}
