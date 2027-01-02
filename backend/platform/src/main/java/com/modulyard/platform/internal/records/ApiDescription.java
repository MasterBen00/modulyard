package com.modulyard.platform.internal.records;

import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Describes the record API in the OpenAPI format, with this company's own custom fields. */
@RestController
class ApiDescription {

    private final String appName;
    private final Types types;

    ApiDescription(Types types, @org.springframework.beans.factory.annotation.Value("${spring.application.name}") String appName) {
        this.appName = appName;
        this.types = types;
    }

    @GetMapping("/api/records/openapi.json")
    @Transactional(readOnly = true)
    public Map<String, Object> describe() {
        var actor = Actor.current();
        actor.requireCompany();
        var paths = new LinkedHashMap<String, Object>();
        var schemas = new LinkedHashMap<String, Object>();
        var every = types.fieldsOfAll();
        for (var type : types.all()) {
            if (!actor.can(type.key() + ".view")) continue;
            var fields = every.apply(type).stream().filter(f -> f.viewPermission() == null || actor.can(f.viewPermission())).toList();
            var name = type.key().replace('.', '_');
            var schema = Map.of("$ref", "#/components/schemas/" + name);
            schemas.put(name, object(fields));
            var base = "/api/records/" + type.key();
            var plural = type.pluralTitle().toLowerCase(java.util.Locale.ROOT);
            paths.put(base + "/find", Map.of("post", operation(type.pluralTitle(), "Find " + plural, body(QUERY), false)));
            if (type.creatable() && actor.can(type.key() + ".create")) paths.put(base, Map.of("post", operation(type.pluralTitle(), "Add one", body(schema), false)));
            var one = new LinkedHashMap<String, Object>(Map.of("get", operation(type.pluralTitle(), "Get one", null, true)));
            if (actor.can(type.key() + ".edit")) one.put("put", operation(type.pluralTitle(), "Change some fields. Send the version you read.",
                    body(Map.of("type", "object", "required", List.of("version", "values"), "properties", Map.of("version", Map.of("type", "integer"), "values", schema))), true));
            paths.put(base + "/{id}", one);
        }
        return Map.of("openapi", "3.1.0", "info", Map.of("title", appName, "version", "1", "description",
                        "Send your key as \"Authorization: Bearer <key>\". Amounts are text, so they stay exact. Each key may make 600 requests a minute."),
                "security", List.of(Map.of("key", List.of())), "paths", paths,
                "components", Map.of("schemas", schemas, "securitySchemes", Map.of("key", Map.of("type", "http", "scheme", "bearer"))));
    }

    private static final Map<String, Object> QUERY = Map.of("type", "object", "properties", Map.of(
            "search", Map.of("type", "string"), "sort", Map.of("type", "string", "description", "A field name. Put a minus sign in front to reverse it."),
            "page", Map.of("type", "integer", "minimum", 0), "size", Map.of("type", "integer", "minimum", 1, "maximum", 200), "archived", Map.of("type", "boolean"),
            "filters", Map.of("type", "array", "items", Map.of("type", "object", "properties", Map.of("field", Map.of("type", "string"),
                    "operator", Map.of("enum", List.of("is", "not", "contains", "more", "less", "at_least", "at_most", "empty", "filled", "one_of")), "value", Map.of())))));

    private static Map<String, Object> body(Object schema) {
        return Map.of("required", true, "content", Map.of("application/json", Map.of("schema", schema)));
    }

    private static Map<String, Object> operation(String tag, String summary, Map<String, Object> body, boolean id) {
        var operation = new LinkedHashMap<String, Object>(Map.of("tags", List.of(tag), "summary", summary, "responses", Map.of(
                "200", Map.of("description", "Done"), "403", Map.of("description", "The key's role does not allow this"),
                "422", Map.of("description", "Some fields need correcting; see \"fields\""), "429", Map.of("description", "Too many requests"))));
        if (body != null) operation.put("requestBody", body);
        if (id) operation.put("parameters", List.of(Map.of("name", "id", "in", "path", "required", true, "schema", Map.of("type", "string", "format", "uuid"))));
        return operation;
    }

    private static Map<String, Object> object(List<Field> fields) {
        var properties = new LinkedHashMap<String, Object>();
        var required = new ArrayList<String>();
        for (var field : fields) {
            var schema = new LinkedHashMap<String, Object>(switch (field.kind()) {
                case WHOLE_NUMBER -> Map.of("type", "integer");
                case YES_NO -> Map.of("type", "boolean");
                case MONEY, DECIMAL -> Map.of("type", "string", "format", "decimal");
                case DATE -> Map.of("type", "string", "format", "date");
                case TAGS -> Map.of("type", "array", "items", Map.of("type", "string"));
                case MOMENT -> Map.of("type", "string", "format", "date-time");
                case LINK -> Map.of("type", "string", "format", "uuid", "description", "Id of " + field.linkTo());
                case CHOICE -> Map.of("enum", field.choices().stream().map(Field.Choice::value).toList());
                case LINES -> Map.of("type", "array", "items", object(field.lines()));
                default -> Map.of("type", "string");
            });
            schema.put("title", field.title());
            if (field.readOnly()) schema.put("readOnly", true);
            properties.put(field.name(), schema);
            if (field.required() && !field.readOnly()) required.add(field.name());
        }
        return required.isEmpty() ? Map.of("type", "object", "properties", properties) : Map.of("type", "object", "properties", properties, "required", required);
    }
}
