package com.modulyard.contacts;

/** Names other modules need to link to contacts. */
public final class Contacts {

    public static final String PORTAL_PERSON = "contacts.portal_person";

    /** The record type of a contact, for link fields. */
    public static final String CONTACT = "contacts.contact";

    /** The record type of a contact's bank account. */
    public static final String BANK_ACCOUNT = "contacts.bank_account";

    /** The record type of a connection between two contacts. */
    public static final String RELATION = "contacts.relation";

    private Contacts() {}
}
