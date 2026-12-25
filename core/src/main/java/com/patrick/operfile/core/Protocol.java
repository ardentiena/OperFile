package com.patrick.operfile.core;

import java.io.*;
import java.nio.file.*;

public class Protocol {
    public static final long MAX_FILE_SIZE_IN_BYTES = 4L * 1024 * 1024 * 1024; // 4 GiB

    public record FileInfo(String fileName, long sizeInBytes) {}

    public static void sendFileInfo(Path fileToSend, DataOutputStream networkOutput) throws IOException {
        networkOutput.writeUTF(fileToSend.getFileName().toString());
        networkOutput.writeLong(Files.size(fileToSend));
        networkOutput.flush();
    }

    public static void sendFileContent(Path fileToSend, DataOutputStream networkOutput) throws IOException {
        Files.copy(fileToSend, networkOutput);
        networkOutput.flush();
    }

    public static FileInfo readFileInfo(DataInputStream networkInput) throws IOException {
        String incomingFileName = networkInput.readUTF();
        long incomingFileSize = networkInput.readLong();

        Path fileNameForPathCheck = Paths.get(incomingFileName).getFileName();

        boolean isUnsafeFileName = fileNameForPathCheck == null
                || !fileNameForPathCheck.toString().equals(incomingFileName)
                || incomingFileName.isEmpty()
                || incomingFileName.equals(".")
                || incomingFileName.equals("..");

        if (isUnsafeFileName) {
            throw new IOException("Unsafe file name: " + incomingFileName);
        }
        if (incomingFileSize < 0 || incomingFileSize > MAX_FILE_SIZE_IN_BYTES) {
            throw new IOException("Invalid file size: " + incomingFileSize);
        }

        return new FileInfo(incomingFileName, incomingFileSize);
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

    public static Path receiveFileContent(DataInputStream networkInput, Path downloadFolder,
                                   FileInfo fileInfo) throws IOException {
        Path partialFile = Files.createTempFile(downloadFolder, "incoming-", ".part");
        try {
            try (OutputStream partialFileOutput = Files.newOutputStream(partialFile)) {
                byte[] chunkBuffer = new byte[64 * 1024];
                long bytesRemaining = fileInfo.sizeInBytes();

                while (bytesRemaining > 0) {
                    int maxBytesToRead = (int) Math.min(chunkBuffer.length, bytesRemaining);
                    int bytesRead = networkInput.read(chunkBuffer, 0, maxBytesToRead);
                    if (bytesRead == -1) throw new EOFException("Connection closed early");

                    partialFileOutput.write(chunkBuffer, 0, bytesRead);
                    bytesRemaining -= bytesRead;
                }
            }
            return moveWithoutOverwriting(partialFile, downloadFolder, fileInfo.fileName);
        } finally {
            Files.deleteIfExists(partialFile);
        }
    }
}