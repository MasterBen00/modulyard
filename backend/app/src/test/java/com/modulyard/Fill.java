package com.modulyard;

import java.util.Map;

/** Puts at least one row in every table of a module, so the test of company separation proves something. */
interface Fill {

    void fill(IntegrationTest.Browser owner);

    static String add(IntegrationTest.Browser owner, String type, Map<String, Object> values) {
        return owner.post("/api/records/" + type, values).ok().body().get("id").asString();
    }
}
