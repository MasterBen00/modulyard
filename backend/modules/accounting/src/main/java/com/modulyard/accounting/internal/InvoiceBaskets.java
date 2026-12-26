package com.modulyard.accounting.internal;

import com.modulyard.catalogue.Baskets;
import org.springframework.stereotype.Component;

@Component
class InvoiceBaskets implements Baskets {
    @Override
    public String sql() { return "SELECT v.id AS basket, l.item_id AS item, v.date AS day FROM accounting.invoice v JOIN accounting.invoice_line l ON l.parent_id = v.id WHERE v.kind = 'NORMAL' AND v.state <> 'DRAFT' AND l.item_id IS NOT NULL"; }
}
