package com.patrick.operfile.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

public record OutgoingFile(String name, long size, ContentSource content) {
    public interface ContentSource {
        InputStream open() throws IOException;
    }

    public static OutgoingFile of(Path file) throws IOException {
        return new OutgoingFile(file.getFileName().toString(), Files.size(file),
                () -> Files.newInputStream(file));
    }
}