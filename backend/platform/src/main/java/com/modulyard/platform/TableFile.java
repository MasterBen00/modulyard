package com.modulyard.platform;

import com.modulyard.platform.internal.transfer.Tables;
import java.util.List;

/** Reads the rows of a .csv file or of the first sheet of an .xlsx file, as text. */
public final class TableFile {

    private TableFile() {}

    public static List<List<String>> read(String name, byte[] content) { return Tables.read(name, content); }
}
