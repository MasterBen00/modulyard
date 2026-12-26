package com.modulyard.platform;

import java.io.InputStream;
import java.util.UUID;

/** Keeps the contents of files for modules that have files of their own. It checks no access: do that first. */
public interface FileContents {

    void save(UUID company, UUID file, byte[] content, String type);

    InputStream open(UUID company, UUID file);

    void delete(UUID company, UUID file);
}
