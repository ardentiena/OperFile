import java.io.*;
import java.nio.file.*;

public class Protocol {
    // max ukuran dikirim dalam satu waktu
    static final long MAX_FILE_SIZE = 4L * 1024 * 1024 * 1024; // 4GB

    record FileInfo(String filename, long sizeInBytes){}

    static void sendFile(Path fileToSend, DataOutputStream networkOutput) throws IOException {
        networkOutput.writeUTF(fileToSend.getFileName().toString());
        networkOutput.writeLong(Files.size(fileToSend));
        Files.copy(fileToSend, networkOutput);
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
        if (incomingFileSize < 0 || incomingFileSize > MAX_FILE_SIZE) {
            throw new IOException("Invalid file size: " + incomingFileSize);
        }

        return new FileInfo(incomingFileName, incomingFileSize);
    }

    static Path receiveFile(DataInputStream networkInput, Path destinationFolder) throws IOException {
        FileInfo fileInfo = readFileInfo(networkInput);
        String incomingFileName = fileInfo.filename();
        long incomingFileSize = fileInfo.sizeInBytes();

        Path partialFile = Files.createTempFile(destinationFolder, "incoming-", ".part");
        try {
            try(OutputStream partialFileOutput = Files.newOutputStream(partialFile)) {
                byte[] chunkBuffer = new byte[64 * 1024];
                long bytesRemaining = incomingFileSize;

                while (bytesRemaining > 0) {
                    int maxBytesToRead = (int) Math.min(MAX_FILE_SIZE, bytesRemaining);
                    int bytesRead = networkInput.read(chunkBuffer, 0, maxBytesToRead);
                    if (bytesRead == -1) throw new EOFException("Connection closed early");

                    partialFileOutput.write(chunkBuffer, 0, bytesRead);
                    bytesRemaining -= bytesRead;
                }
            }
            return Files.move(partialFile, destinationFolder.resolve(incomingFileName));
        } finally {
            Files.deleteIfExists(partialFile);
        }
    }
}
