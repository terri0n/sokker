package com.formulamanager.sokker.persistence;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Read-only access to source .properties documents during the one-way import. */
final class LegacyPropertiesFiles {
    private LegacyPropertiesFiles() {}

    static Map<String, File> list(File root, FileFilter filter, boolean recursive) throws IOException {
        if (root == null || !root.isDirectory())
            throw new IOException("Legacy properties directory does not exist: " + root);
        File canonicalRoot = root.getCanonicalFile();
        List<File> files = new ArrayList<File>();
        collect(canonicalRoot, filter, recursive, files);
        Collections.sort(files);
        Map<String, File> result = new LinkedHashMap<String, File>();
        for (File file : files) {
            String name = canonicalRoot.toPath().relativize(file.getCanonicalFile().toPath())
                    .toString().replace(File.separatorChar, '/');
            if ("iberica.properties".equalsIgnoreCase(name)) continue;
            result.put(name, file);
        }
        return result;
    }

    private static void collect(File directory, FileFilter filter, boolean recursive, List<File> files)
            throws IOException {
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("Cannot enumerate legacy directory: " + directory);
        for (File child : children) {
            if (child.isDirectory() && recursive) collect(child, filter, true, files);
            else if (child.isFile() && child.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".properties")
                    && (filter == null || filter.accept(child))) files.add(child);
        }
    }

    static Properties load(File source) throws IOException {
        if (source == null || !source.isFile()) throw new IOException("Missing legacy properties source: " + source);
        byte[] bytes = Files.readAllBytes(source.toPath());
        Properties properties = new Properties();
        properties.load(new ByteArrayInputStream(bytes));
        return properties;
    }
}
