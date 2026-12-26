package com.modulyard.platform;

import java.util.List;

/** A bean from a module whose customers can start on a page of their own, so the company's website can show what there is. */
public interface SiteOffers {

    /** @param price as text, such as "BDT 500 a month", or null; @param address of the page where somebody goes on */
    record Offer(String name, String about, String price, String address) {}

    /** PLANS, BOOKINGS or RENTALS. */
    String kind();

    /** The module it belongs to. Nothing is shown while a company has that module switched off. */
    String module();

    /** Empty while the public page is off. */
    List<Offer> offers();
}
