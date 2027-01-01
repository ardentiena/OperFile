package com.patrick.operfile.core;

import java.io.*;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

public class Protocol {
    public static final long MAX_FILE_SIZE_IN_BYTES = 4L * 1024 * 1024 * 1024; // 4 GiB
    public static final byte SAVED = 1;
    public static final byte CANCELLED = 2;
    public static final int VERSION = 3;

    public record FileInfo(String fileName, long sizeInBytes) {}
    public enum Answer { ACCEPTED, REJECTED, NO_SPACE }

    public static void sendAnswer(Answer answer, DataOutputStream output) throws IOException {
        output.writeByte(answer.ordinal());
        output.flush();
    }

    public static Answer readAnswer(DataInputStream input) throws IOException {
        int code = input.readUnsignedByte();
        if (code >= Answer.values().length) throw new IOException("Jawaban tidak dikenal: " + code);
        return Answer.values()[code];
    }

    public static void sendFileInfo(OutgoingFile file, DataOutputStream networkOutput) throws IOException {
        networkOutput.writeUTF(file.name());
        networkOutput.writeLong(file.size());
        networkOutput.flush();
    }

    public static class CancelledException extends IOException {
        public CancelledException() {
            super("Transfer dibatalkan");
        }
    }

    public static void sendFileContent(OutgoingFile file, DataOutputStream output, DataInputStream input,
                                       IntConsumer onProgress, BooleanSupplier isCancelRequested) throws IOException {
        CompletableFuture<Byte> reply = new CompletableFuture<>();
        Thread replyListener = new Thread(() -> {
            try {
                reply.complete(input.readByte());
            } catch (IOException e) {
                reply.completeExceptionally(e);
            }
        });
        replyListener.setDaemon(true);
        replyListener.start();

        long size = file.size();
        long remaining = size;
        int lastPercent = -1;
        byte[] buffer = new byte[64 * 1024];
        try (InputStream fileInput = file.content().open()) {
            while (remaining > 0 && !isCancelRequested.getAsBoolean() && !reply.isDone()) {
                int count = fileInput.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (count == -1) throw new EOFException("File berubah saat dikirim");
                output.writeInt(count);
                output.write(buffer, 0, count);
                remaining -= count;

                int percent = (int) ((size - remaining) * 100 / size);
                if (percent != lastPercent) {
                    lastPercent = percent;
                    onProgress.accept(percent);
                }
            }
        }
        if (remaining > 0) output.writeInt(-1);
        output.flush();

        try {
            if (reply.get() != SAVED) throw new CancelledException();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException cause) throw cause;
            throw new IOException(e);
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }

    public static Path receiveFileContent(DataInputStream input, DataOutputStream output,
                                          Path downloadFolder, FileInfo fileInfo,
                                          IntConsumer onProgress, BooleanSupplier isCancelRequested) throws IOException {
        Path partialFile = Files.createTempFile(downloadFolder, "incoming-", ".part");
        try {
            try (OutputStream fileOutput = Files.newOutputStream(partialFile)) {
                long size = fileInfo.sizeInBytes();
                long remaining = size;
                int lastPercent = -1;
                boolean isCancelling = false;
                byte[] buffer = new byte[64 * 1024];

                while (remaining > 0) {
                    if (!isCancelling && isCancelRequested.getAsBoolean()) {
                        output.writeByte(CANCELLED);
                        output.flush();
                        isCancelling = true;
                    }
                    int count = input.readInt();
                    if (count == -1) {
                        if (!isCancelling) {
                            output.writeByte(CANCELLED);
                            output.flush();
                        }
                        throw new CancelledException();
                    }
                    if (count <= 0 || count > buffer.length || count > remaining) {
                        throw new IOException("Potongan data tidak valid");
                    }
                    input.readFully(buffer, 0, count);
                    remaining -= count;
                    if (isCancelling) continue;

                    fileOutput.write(buffer, 0, count);
                    int percent = (int) ((size - remaining) * 100 / size);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        onProgress.accept(percent);
                    }
                }
                if (isCancelling) throw new CancelledException();
            }
            return moveWithoutOverwriting(partialFile, downloadFolder, fileInfo.fileName());
        } finally {
            Files.deleteIfExists(partialFile);
        }
    }

    public static FileInfo readFileInfo(DataInputStream networkInput) throws IOException {
        String incomingFileName = networkInput.readUTF();
        long incomingFileSize = networkInput.readLong();

        if (incomingFileName.contains("/")) {
            RelativePath.parse(incomingFileName);
        } else {
            Path fileNameForPathCheck = Paths.get(incomingFileName).getFileName();
            boolean isUnsafeFileName = fileNameForPathCheck == null
                    || !fileNameForPathCheck.toString().equals(incomingFileName)
                    || incomingFileName.isEmpty()
                    || incomingFileName.equals(".")
                    || incomingFileName.equals("..");
            if (isUnsafeFileName) {
                throw new IOException("Unsafe file name: " + incomingFileName);
            }
        }
        if (incomingFileSize < 0 || incomingFileSize > MAX_FILE_SIZE_IN_BYTES) {
            throw new IOException("Invalid file size: " + incomingFileSize);
        }
    
        return new FileInfo(incomingFileName, incomingFileSize);
    }

    public static void sendBatchInfo(List<OutgoingFile> files, DataOutputStream output) throws IOException {
        output.writeUTF("FILES|" + files.size());
        for (OutgoingFile file : files) sendFileInfo(file, output);
        output.flush();
    }

    public static List<FileInfo> readBatchInfo(DataInputStream input) throws IOException {
        String header = input.readUTF();
        if (!header.matches("FILES\\|[0-9]{1,3}")) throw new IOException("Daftar file tidak valid");
        int count = Integer.parseInt(header.substring(6));
        if (count < 1 || count > 500) throw new IOException("Jumlah file tidak valid");

        List<FileInfo> files = new ArrayList<>();
        for (int i = 0; i < count; i++) files.add(readFileInfo(input));
        return files;
    }

    public static FileInfo summarize(List<FileInfo> files) {
        String first = files.get(0).fileName();
        String top = first.substring(0, first.indexOf('/') + 1);
        String name;
        if (!top.isEmpty() && files.stream().allMatch(file -> file.fileName().startsWith(top))) {
            name = "Folder " + top.substring(0, top.length() - 1) + " (" + files.size() + " file)";
        } else {
            name = files.size() > 1 ? first + " dan " + (files.size() - 1) + " file lain" : first;
        }
        return new FileInfo(name, files.stream().mapToLong(FileInfo::sizeInBytes).sum());
    }

    private static Path moveWithoutOverwriting(Path source, Path folder, String fileName)
            throws IOException {
        int dot = fileName.lastIndexOf('.');
        String baseName = dot > 0 ? fileName.substring(0, dot) : fileName;
        String extension = dot > 0 ? fileName.substring(dot) : "";

        Path target = folder.resolve(fileName);
        for (int number = 1; number <= 1000; number++) {
            try {
                return Files.move(source, target);
            } catch (FileAlreadyExistsException alreadyExists) {
                target = folder.resolve(baseName + " (" + number + ")" + extension);
            }
        }
        throw new IOException("Terlalu banyak file bernama " + fileName);
    }

    public static class VersionMismatchException extends IOException {
        public VersionMismatchException() {
            super("Versi protokol berbeda");
        }
    }

    public static void sendVersion(DataOutputStream output, DataInputStream input) throws IOException {
        output.writeUTF("VERSION|" + VERSION);
        output.flush();
        try {
            if (input.readInt() != VERSION) throw new VersionMismatchException();
        } catch (EOFException oldReceiver) {
            throw new VersionMismatchException();
        }
    }

    public static void checkVersion(DataInputStream input, DataOutputStream output) throws IOException {
        String message = input.readUTF();
        if (!message.startsWith("VERSION|")) throw new VersionMismatchException();
        output.writeInt(VERSION);
        output.flush();
        if (!message.equals("VERSION|" + VERSION)) throw new VersionMismatchException();
    }

    public static String formatSize(long bytes) {
        if (bytes < 1000) return bytes + " byte";
        if (bytes < 1_000_000) return String.format("%.1f KB", bytes / 1000.0);
        if (bytes < 1_000_000_000) return String.format("%.1f MB", bytes / 1_000_000.0);
        return String.format("%.2f GB", bytes / 1_000_000_000.0);
    }
}