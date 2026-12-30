package org.astravydra.operfile.desktop;

import java.io.IOException;
import java.nio.file.*;
import java.util.Locale;
import java.util.Set;

public class SaveLocation {
    private static final Set<String> IMAGES = Set.of("jpg", "jpeg", "png", "gif", "webp", "heic", "bmp");
    private static final Set<String> VIDEOS = Set.of("mp4", "mkv", "mov", "avi", "webm", "3gp");
    private static final Set<String> AUDIO = Set.of("mp3", "wav", "m4a", "flac", "ogg", "aac");
    private static final Set<String> DOCUMENTS = Set.of(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv");

    private volatile Path root = Paths.get(System.getProperty("user.home"), "OperFile");

    public Path root() {
        return root;
    }

    public void change(Path newRoot) {
        root = newRoot;
    }

    public Path folderFor(String fileName) throws IOException {
        return Files.createDirectories(root.resolve(categoryOf(fileName)));
    }

    private String categoryOf(String fileName) {
        String extension = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (IMAGES.contains(extension)) return "images";
        if (VIDEOS.contains(extension)) return "videos";
        if (AUDIO.contains(extension)) return "audio";
        if (DOCUMENTS.contains(extension)) return "documents";
        return "others";
    }

    public Path newReceivedFolder(String name) throws IOException {
        Path parent = Files.createDirectories(root.resolve("folders"));
        Path target = parent.resolve(name);
        for (int number = 1; number <= 1000; number++) {
            try {
                return Files.createDirectory(target);
            } catch (FileAlreadyExistsException alreadyExists) {
                target = parent.resolve(name + " (" + number + ")");
            }
        }
        throw new IOException("Terlalu banyak folder bernama " + name);
    }
}