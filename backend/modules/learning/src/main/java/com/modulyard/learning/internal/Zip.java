package com.modulyard.learning.internal;

import com.modulyard.platform.Problem;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads the list at the end of a zip file, so single files can be taken out later without unpacking all of it. */
final class Zip {

    /** @param starts where its own header is; @param packed how many bytes it takes in the zip */
    record Entry(String path, long starts, long packed, long size, boolean deflated) {}

    private static final int MOST = 10_000;
    private static final long MOST_BYTES = 1024L * 1024 * 1024;

    private Zip() {}

    private static Problem broken() { return Problem.invalidField("file", "This zip file cannot be read. Export the course again."); }

    static Map<String, Entry> list(RandomAccessFile file) throws IOException {
        long length = file.length();
        var tail = new byte[(int) Math.min(length, 65_557)];
        file.seek(length - tail.length);
        file.readFully(tail);
        var b = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN);
        int at = tail.length - 22;
        while (at >= 0 && b.getInt(at) != 0x06054b50) at--;
        if (at < 0) throw broken();
        int count = b.getShort(at + 10) & 0xffff;
        long size = b.getInt(at + 12) & 0xffffffffL, from = b.getInt(at + 16) & 0xffffffffL;
        if (count > MOST) throw Problem.invalidField("file", "This package has more than 10,000 files.");
        if (from + size > length) throw broken();
        var list = new byte[(int) size];
        file.seek(from);
        file.readFully(list);
        var l = ByteBuffer.wrap(list).order(ByteOrder.LITTLE_ENDIAN);
        var found = new LinkedHashMap<String, Entry>();
        long total = 0;
        for (int i = 0, p = 0; i < count; i++) {
            if (p + 46 > list.length || l.getInt(p) != 0x02014b50) throw broken();
            int flags = l.getShort(p + 8), method = l.getShort(p + 10), name = l.getShort(p + 28) & 0xffff, more = (l.getShort(p + 30) & 0xffff) + (l.getShort(p + 32) & 0xffff);
            long packed = l.getInt(p + 20) & 0xffffffffL, whole = l.getInt(p + 24) & 0xffffffffL, starts = l.getInt(p + 42) & 0xffffffffL;
            if (p + 46 + name > list.length) throw broken();
            var path = path(new String(list, p + 46, name, StandardCharsets.UTF_8));
            p += 46 + name + more;
            if (path == null) continue;
            if ((flags & 1) != 0) throw Problem.invalidField("file", "This zip file has a password.");
            if (method != 0 && method != 8 || starts + packed > length) throw broken();
            total += whole;
            if (total > MOST_BYTES) throw Problem.invalidField("file", "This package is larger than 1 GB when it is unpacked.");
            found.putIfAbsent(path, new Entry(path, starts, packed, whole, method == 8));
        }
        return found;
    }

    /** Null for folders and for names that point outside. */
    static String path(String name) {
        var clean = name.replace('\\', '/').replaceAll("^(\\./)+", "");
        if (clean.isEmpty() || clean.endsWith("/") || clean.startsWith("/") || clean.length() > 1000 || clean.indexOf('\0') >= 0 || java.util.Arrays.asList(clean.split("/")).contains("..")) return null;
        return clean;
    }
}
