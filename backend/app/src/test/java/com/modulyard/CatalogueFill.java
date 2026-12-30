package com.modulyard;

import static com.modulyard.Fill.add;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class CatalogueFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var customer = add(owner, "contacts.contact", Map.of("name", "Shop", "kind", "ORGANISATION"));
        var piece = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var box = add(owner, "catalogue.unit", Map.of("name", "Box", "symbol", "bx"));
        var part = add(owner, "catalogue.item", with("name", "Pen", "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "papers", List.of(Map.of("name", "Safety certificate", "validUntil", "2030-01-01")), "barcode", "1", "categoryId", add(owner, "catalogue.category", Map.of("name", "Pens")),
                "brandId", add(owner, "catalogue.brand", Map.of("name", "Ink")), "packs", List.of(Map.of("unitId", box, "quantity", 10)), "options", List.of(Map.of("name", "Colour", "choices", List.of("Red")))));
        add(owner, "catalogue.item", Map.of("name", "Set", "kind", "BUNDLE", "state", "ACTIVE", "unitId", piece, "parts", List.of(Map.of("itemId", part, "quantity", 2))));
        add(owner, "catalogue.tax_group", Map.of("name", "Tax", "rates", List.of(Map.of("startsOn", "2026-01-01", "percent", 5))));
        add(owner, "catalogue.price_list", Map.of("name", "List", "customers", List.of(Map.of("contactId", customer)), "rules", List.of(Map.of("itemId", part, "price", 5))));
        // Only the website asks to hear about changes. Without it both tables would stay empty.
        IntegrationTest.everything().sql("INSERT INTO catalogue.follow VALUES (?) ON CONFLICT DO NOTHING").param(owner.companyId()).update();
        IntegrationTest.everything().sql("INSERT INTO catalogue.change (company_id, item_id) VALUES (?, ?::uuid)").params(owner.companyId(), part).update();
    }

    private static Map<String, Object> with(Object... pairs) {
        var values = new java.util.HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
}
