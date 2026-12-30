package com.modulyard.accounting;

import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Says that records of a type have a running bill. Provide it as a bean, and show {@code RunningBill.vue} beside the record.
 *
 * @param type such as "hotel.stay"; @param title what customers read, such as "Stay"
 * @param pay permission to record payments and refunds; @param charge to add charges and take them back; @param bill to start invoices
 * @param worth the whole price when it is known before everything is charged, so people can pay ahead, or null
 * @param closed why nothing more can be charged, or null while it can
 * @param paid hears about each payment and refund, in the same transaction
 */
public record RunningBillType(String type, String title, String pay, String charge, String bill, Function<Rec, BigDecimal> worth, Function<Rec, String> closed, Consumer<Rec> paid) {}
