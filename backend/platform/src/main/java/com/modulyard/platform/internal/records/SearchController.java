package com.modulyard.platform.internal.records;

import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Looks through every list the person may see. */
@RestController
public class SearchController {

    public record Hit(String type, String typeTitle, UUID id, String name) {}

    private final Types types;
    private final RecordStore records;

    SearchController(Types types, RecordStore records) {
        this.types = types;
        this.records = records;
    }

    @PostMapping("/api/search")
    @Transactional(readOnly = true)
    public List<Hit> search(@RequestBody Map<String, String> body) {
        var text = body.getOrDefault("text", "").strip();
        var hits = new ArrayList<Hit>();
        if (text.length() < 2) return hits;
        for (var type : types.all()) {
            if (!Actor.current().can(type.key() + ".view") || type.fields().stream().noneMatch(Field::search)) continue;
            for (var row : records.named(type, text, 5)) {
                hits.add(new Hit(type.key(), type.title(), row.id(), String.valueOf(row.get(type.nameField()))));
            }
        }
        return hits;
    }
}
