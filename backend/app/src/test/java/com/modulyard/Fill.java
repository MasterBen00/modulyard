package com.modulyard;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Puts at least one row in every table of a module, so the test of company separation proves something. Its small helpers belong to no module, so every test may use them. */
interface Fill {

    /** The smallest picture there is. */
    String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

    void fill(IntegrationTest.Browser owner);

    static String add(IntegrationTest.Browser owner, String type, Map<String, Object> values) {
        return owner.post("/api/records/" + type, values).ok().body().get("id").asString();
    }
    /** An app made from a kit has only some modules, so what two of them do together is asked for with this. */
    static boolean has(IntegrationTest.Browser owner, String module, String record) {
        return owner.post("/api/records/" + module + "." + record + "/find", Map.of()).status() == 200;
    }
    /** Names and values in turn. A value may be null. */
    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    /** Sets up the books. @return the account for cash */
    static String account(IntegrationTest.Browser owner) {
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        return owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", "1000")))).ok().body().get("rows").get(0).get("id").asString();
    }
}
