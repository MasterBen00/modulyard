package com.modulyard.pos.internal;

import com.modulyard.catalogue.Baskets;
import org.springframework.stereotype.Component;

@Component
class ReceiptBaskets implements Baskets {
    @Override
    public String sql() { return "SELECT s.id AS basket, l.item_id AS item, s.date AS day FROM pos.sale s JOIN pos.sale_line l ON l.parent_id = s.id WHERE l.quantity > 0"; }
}
