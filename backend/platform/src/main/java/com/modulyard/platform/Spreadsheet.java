package com.modulyard.platform;

import com.modulyard.platform.internal.transfer.Tables;
import java.util.List;

/** Reads files people upload. */
public final class Spreadsheet {

    private Spreadsheet() {}

    /** @param name decides the format: .xlsx is Excel, anything else is CSV; @return rows of text, without empty rows */
    public static List<List<String>> read(String name, byte[] content) {
        return Tables.read(name == null ? "" : name, content);
    }
}
