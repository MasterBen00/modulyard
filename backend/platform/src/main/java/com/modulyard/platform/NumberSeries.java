package com.modulyard.platform;

/** A kind of document number. Provide one as a bean for each kind, so people can choose how it looks. */
public record NumberSeries(String kind, String title) {}
