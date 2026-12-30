package com.patrick.operfile.core;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

public final class RelativePath {
    public static final int MAX_DEPTH = 20;
    private static final Pattern FORBIDDEN = Pattern.compile("[\\\\:*?\"<>|\\x00-\\x1F]");
    private static final Pattern WINDOWS_RESERVED =
            Pattern.compile("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?");

    private RelativePath() {
    }

    public static List<String> parse(String path) throws IOException {
        String[] parts = path.split("/", -1);
        if (parts.length > MAX_DEPTH) throw new IOException("Path terlalu dalam: " + path);
        for (String part : parts) {
            if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ")
                    || FORBIDDEN.matcher(part).find()
                    || WINDOWS_RESERVED.matcher(part).matches()) {
                throw new IOException("Path tidak aman: " + path);
            }
        }
        return List.of(parts);
    }
}
