package com.modulyard.platform.internal.connections;

import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.internal.transfer.Tables;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads a list that somebody keeps at a web address, such as the price list of a supplier or a published spreadsheet. */
@Component
class WebList implements Connector {

    private static final int MOST_BYTES = 10_000_000;
    private static final int MOST_ITEMS = 20_000;
    /** Many programs write an order as one row for each item. */
    static final Setting TOGETHER = new Setting("together", "Write yes when rows with the same number are the lines of one item", false, true);
    private final OutsideWeb web;
    private final JsonMapper json;

    WebList(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "web-list"; }
    @Override public String title() { return "List at a web address"; }
    @Override public Kind kind() { return Kind.LIST; }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting("address", "Address of a CSV or JSON list", false), new Setting("number", "Column with a number or code that never changes", false),
                new Setting("token", "Key, if the address needs one", true, true), TOGETHER);
    }

    @Override public List<Feed> feeds() { return List.of(new Feed("rows", "Rows of the list", null)); }

    @Override
    public Map<String, Object> call(Call call) throws Exception {
        return Map.of("items", read(call.settings()).size());
    }

    @Override
    public Page pull(Call call, String feed, String cursor) throws Exception {
        return new Page(read(call.settings()), null, false);
    }

    private List<Item> read(Map<String, String> settings) throws Exception {
        var token = settings.get("token");
        var answer = web.get(settings.get("address"), token == null ? Map.of() : Map.of("Authorization", "Bearer " + token), MOST_BYTES);
        return items(json, answer.body(), settings);
    }

    /** Reads a CSV or JSON list, wherever it came from. */
    static List<Item> items(JsonMapper json, byte[] file, Map<String, String> settings) {
        var column = settings.get("number");
        boolean together = "yes".equalsIgnoreCase(java.util.Objects.toString(settings.get("together"), "").strip());
        var text = new String(file, java.nio.charset.StandardCharsets.UTF_8).replaceFirst("^\uFEFF", "");
        var rows = text.stripLeading().startsWith("[") || text.stripLeading().startsWith("{") ? json(json, text) : csv(text);
        if (rows.size() > MOST_ITEMS) throw new Refused("The list has more than " + MOST_ITEMS + " rows.");
        if (together) return together(rows, column);
        var items = new ArrayList<Item>();
        var seen = new HashSet<String>();
        for (var row : rows) {
            var id = row.get(column) == null ? "" : String.valueOf(row.get(column)).strip();
            if (id.isEmpty()) throw new Refused("Row " + (items.size() + 1) + " has nothing in \"" + column + "\".");
            if (!seen.add(id)) throw new Refused("\"" + id + "\" is in the list twice. Choose a column where every row is different.");
            items.add(new Item(id, row));
        }
        return items;
    }

    /** One item for each number. It has the first value of every column, and all its rows under "rows". */
    private static List<Item> together(List<Map<String, Object>> rows, String column) {
        var groups = new LinkedHashMap<String, List<Map<String, Object>>>();
        String last = null;
        for (var row : rows) {
            var id = row.get(column) == null ? "" : String.valueOf(row.get(column)).strip();
            // Some programs write the number only in the first row of each.
            if (id.isEmpty()) id = last;
            if (id == null) throw new Refused("The first row has nothing in \"" + column + "\".");
            groups.computeIfAbsent(last = id, k -> new ArrayList<>()).add(row);
        }
        return groups.entrySet().stream().map(e -> {
            var values = new LinkedHashMap<String, Object>();
            for (var row : e.getValue()) row.forEach((name, value) -> {
                if (value != null && !String.valueOf(value).isBlank()) values.putIfAbsent(name, value);
            });
            e.getValue().getFirst().forEach(values::putIfAbsent);
            values.put(column, e.getKey());
            values.put("rows", e.getValue());
            return new Item(e.getKey(), values);
        }).toList();
    }

    private static List<Map<String, Object>> csv(String text) {
        List<List<String>> rows;
        try {
            rows = Tables.read("list.csv", text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Problem e) {
            throw new Refused("The address does not give a CSV or JSON list.");
        }
        var all = new ArrayList<Map<String, Object>>();
        for (var row : rows.subList(Math.min(1, rows.size()), rows.size())) {
            var values = new LinkedHashMap<String, Object>();
            for (int i = 0; i < rows.getFirst().size(); i++) values.put(rows.getFirst().get(i).strip(), i < row.size() ? row.get(i) : "");
            all.add(values);
        }
        return all;
    }

    /** The list itself, or the first list inside, as many services put it in something like "data". */
    private static List<Map<String, Object>> json(JsonMapper json, String text) {
        try {
            var root = json.readTree(text);
            JsonNode list = root.isArray() ? root : root.valueStream().filter(JsonNode::isArray).findFirst().orElseThrow(() -> new Refused("There is no list at this address."));
            var all = new ArrayList<Map<String, Object>>();
            for (var one : list) if (one.isObject()) all.add(json.convertValue(one, new TypeReference<LinkedHashMap<String, Object>>() {}));
            return all;
        } catch (JacksonException e) {
            throw new Refused("The address does not give a CSV or JSON list.");
        }
    }
}
