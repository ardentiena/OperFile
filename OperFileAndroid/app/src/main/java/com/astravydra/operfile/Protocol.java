package com.astravydra.operfile;

import android.telephony.mbms.FileInfo;

import java.io.*;
import java.nio.file.*;
import java.util.function.IntConsumer;

public class Protocol {
    static final long MAX_FILE_SIZE_IN_BYTES = 4L * 1024 * 1024 * 1024; // 4 GiB

    record FileInfo(String fileName, long sizeInBytes) {}

    static void sendFileInfo(Path fileToSend, DataOutputStream networkOutput) throws IOException {
        networkOutput.writeUTF(fileToSend.getFileName().toString());
        networkOutput.writeLong(Files.size(fileToSend));
        networkOutput.flush();
    }

    static void sendFileContent(Path fileToSend, DataOutputStream networkOutput,
                                IntConsumer onProgress) throws IOException {
        try (InputStream fileInput = Files.newInputStream(fileToSend)) {
            copyExactly(fileInput, networkOutput, Files.size(fileToSend), onProgress);
        }
        networkOutput.flush();
    }

    static FileInfo readFileInfo(DataInputStream networkInput) throws IOException {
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

    static Path receiveFileContent(DataInputStream networkInput, Path downloadFolder,
                                   FileInfo fileInfo, IntConsumer onProgress) throws IOException {
        Path partialFile = Files.createTempFile(downloadFolder, "incoming-", ".part");
        try {
            try (OutputStream output = Files.newOutputStream(partialFile)) {
                copyExactly(networkInput, output, fileInfo.sizeInBytes(), onProgress);
            }
            return Files.move(partialFile, downloadFolder.resolve(fileInfo.fileName()));
        } finally {
            Files.deleteIfExists(partialFile);
        }
    }

    private static void copyExactly(InputStream input, OutputStream output, long size,
                                    IntConsumer onProgress) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long remaining = size;
        int lastPercent = -1;
        while (remaining > 0) {
            int count = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (count == -1) throw new EOFException("Data berakhir sebelum lengkap");
            output.write(buffer, 0, count);
            remaining -= count;

            int percent = (int) ((size - remaining) * 100 / size);
            if (percent != lastPercent) {
                lastPercent = percent;
                onProgress.accept(percent);
            }
        }
    }
}