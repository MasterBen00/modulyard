package com.modulyard.inventory.internal;

import com.modulyard.inventory.Inventory;
import com.modulyard.platform.MoveIn;

import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Headings are those that other business suites export, in two common styles. */
@Configuration
class MovingStock {

    @Bean
    MoveIn stockMoveIn() {
        var opening = Map.of("kind", "OPENING");
        return MoveIn.of("inventory.receipt", 30, "Goods in stock", "One file for each warehouse makes one goods receipt. Look through it, then press Receive. The value goes to opening balances.",
                new MoveIn.From("SUITE.stock", "Stock", "In Inventory, Reporting, Stock or Locations, show one warehouse only, mark all, then Actions, Export. Choose Product/Internal Reference, Quantity, Product/Cost and Lot/Serial Number.",
                        MoveIn.columns("Product/Internal Reference", "lines.itemId", "Internal Reference", "lines.itemId", "Product", "lines.itemId", "product_id", "lines.itemId", "Quantity", "lines.quantity", "Inventoried Quantity",
                                "lines.quantity", "On Hand Quantity", "lines.quantity", "Quantity On Hand", "lines.quantity", "Product/Cost", "lines.cost", "Unit Cost", "lines.cost", "Cost", "lines.cost", "Lot/Serial Number", "lines.lots", "lot_id", "lines.lots"))
                        .fixed(opening).asOne(),
                new MoveIn.From("SUITE.balance", "Stock balance", "Open the report Stock Balance for one warehouse, then Menu, Export.",
                        MoveIn.columns("Item", "lines.itemId", "Item Code", "lines.itemId", "Balance Qty", "lines.quantity", "Valuation Rate", "lines.cost")).fixed(opening).asOne(),
                new MoveIn.From("SHEET.stock", "Stock", "Make a file with the columns Item, Quantity and Cost for one. Batch or serial number is possible too.",
                        MoveIn.columns("Item", "lines.itemId", "Code", "lines.itemId", "Quantity", "lines.quantity", "Cost for one", "lines.cost", "Cost", "lines.cost", "Batch or serial number", "lines.lots")).fixed(opening).asOne());
    }
}
