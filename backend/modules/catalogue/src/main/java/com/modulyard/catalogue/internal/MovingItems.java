package com.modulyard.catalogue.internal;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.MoveIn;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Headings are those that other business suites export, in two common styles. */
@Configuration
class MovingItems {

    private static final List<String> NAME = List.of("name");
    private static final Map<String, List<String>> MAKES = Map.of("categoryId", NAME, "brandId", NAME, "unitId", List.of("name", "symbol"));

    @Bean
    MoveIn itemsMoveIn() {
        return MoveIn.of(Catalogue.ITEM, 20, "Items and prices", "Categories, brands and units that are not here yet are added on the way.",
                new MoveIn.From("SUITE.products", "Products", "In Sales, Products, choose the list view, mark all, then Actions, Export. Choose Name, Internal Reference, Barcode, Product Type, Product Category, Unit of Measure, "
                        + "Sales Price, Cost, Sales Description, Tags and Active.",
                        MoveIn.columns("Name", "name", "Display Name", "name", "Internal Reference", "code", "default_code", "code", "Barcode", "barcode", "Product Type", "kind", "detailed_type", "kind", "type", "kind",
                                "Product Category", "categoryId", "categ_id", "categoryId", "Unit of Measure", "unitId", "Unit", "unitId", "uom_id", "unitId", "Sales Price", "salesPrice", "list_price", "salesPrice", "Cost", "cost",
                                "standard_price", "cost", "Sales Description", "description", "description_sale", "description", "Description", "description", "Tags", "tags", "Active", "state"))
                        .values(Map.of("kind", Map.of("goods", "GOODS", "storable product", "GOODS", "product", "GOODS", "consumable", "GOODS", "consu", "GOODS", "service", "SERVICE", "combo", "BUNDLE"),
                                "state", Map.of("true", "ACTIVE", "1", "ACTIVE", "yes", "ACTIVE", "*", "DISCONTINUED")))
                        .fixed(Map.of("kind", "GOODS", "state", "ACTIVE")).makes(MAKES).lastPart("categoryId"),
                new MoveIn.From("SUITE.items", "Items", "Open Data Import, choose Item, then Download Template with All Records. Choose Item Code, Item Name, Item Group, Default Unit of Measure, Maintain Stock, Brand, "
                        + "Standard Selling Rate, Valuation Rate, Description and Disabled.",
                        MoveIn.columns("Item Name", "name", "Item Code", "code", "ID", "code", "Item Group", "categoryId", "Default Unit of Measure", "unitId", "Maintain Stock", "kind", "Brand", "brandId", "Standard Selling Rate",
                                "salesPrice", "Valuation Rate", "cost", "Description", "description", "Disabled", "state"))
                        .values(Map.of("kind", Map.of("1", "GOODS", "yes", "GOODS", "true", "GOODS", "*", "NON_STOCK"), "state", Map.of("0", "ACTIVE", "no", "ACTIVE", "false", "ACTIVE", "*", "DISCONTINUED")))
                        .fixed(Map.of("kind", "GOODS", "state", "ACTIVE")).makes(MAKES).instead(Map.of("name", List.of("code"))));
    }
}
