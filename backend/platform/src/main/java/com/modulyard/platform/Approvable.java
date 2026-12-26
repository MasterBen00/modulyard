package com.modulyard.platform;

/** A record type that approval rules can be made for. Provide it as a bean. */
public record Approvable(String type, String title) {

    /** The record type that rules can use as a category. The catalogue provides it. */
    public record Category(String type) {}
}
