package com.patrick.operfile.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;

import static org.junit.jupiter.api.Assertions.*;

class ProtocolTest {
    @TempDir
    Path folder;

    private final ByteArrayOutputStream replies = new ByteArrayOutputStream();

    interface Script {
        void write(DataOutputStream output) throws IOException;
    }

    private static DataInputStream incoming(Script script) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        script.write(new DataOutputStream(bytes));
        return new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private Path receive(DataInputStream input, long size, boolean isCancelled) throws IOException {
        return Protocol.receiveFileContent(input, new DataOutputStream(replies), folder,
                new Protocol.FileInfo("a.txt", size), percent -> { }, () -> isCancelled);
    }

    private void assertFolderIsEmpty() throws IOException {
        try (var files = Files.list(folder)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void rejectsUnsafeNames() throws IOException {
        for (String name : new String[]{"../a.txt", "folder/../a.txt", "/a.txt", "..", ".", ""}) {
            DataInputStream input = incoming(out -> {
                out.writeUTF(name);
                out.writeLong(1);
            });
            assertThrows(IOException.class, () -> Protocol.readFileInfo(input), name);
        }
    }

    @Test
    void rejectsInvalidSizes() throws IOException {
        for (long size : new long[]{-1, Protocol.MAX_FILE_SIZE_IN_BYTES + 1}) {
            DataInputStream input = incoming(out -> {
                out.writeUTF("a.txt");
                out.writeLong(size);
            });
            assertThrows(IOException.class, () -> Protocol.readFileInfo(input));
        }
    }

    @Test
    void rejectsInvalidBatchHeaders() throws IOException {
        for (String header : new String[]{"FILES|0", "FILES|501", "FILES|abc", "hello"}) {
            DataInputStream input = incoming(out -> out.writeUTF(header));
            assertThrows(IOException.class, () -> Protocol.readBatchInfo(input), header);
        }
    }

    @Test
    void savesCompleteFileWithoutOverwriting() throws IOException {
        Files.writeString(folder.resolve("a.txt"), "old");
        DataInputStream input = incoming(out -> {
            out.writeInt(3);
            out.writeBytes("new");
        });

        Path saved = receive(input, 3, false);

        assertEquals("a (1).txt", saved.getFileName().toString());
        assertEquals("new", Files.readString(saved));
        assertEquals("old", Files.readString(folder.resolve("a.txt")));
    }

    @Test
    void senderCancelLeavesNoFile() throws IOException {
        DataInputStream input = incoming(out -> out.writeInt(-1));

        assertThrows(Protocol.CancelledException.class, () -> receive(input, 3, false));
        assertArrayEquals(new byte[]{Protocol.CANCELLED}, replies.toByteArray());
        assertFolderIsEmpty();
    }

    @Test
    void receiverCancelRepliesOnceAndLeavesNoFile() throws IOException {
        DataInputStream input = incoming(out -> {
            out.writeInt(1);
            out.writeByte('n');
            out.writeInt(-1);
        });

        assertThrows(Protocol.CancelledException.class, () -> receive(input, 3, true));
        assertArrayEquals(new byte[]{Protocol.CANCELLED}, replies.toByteArray());
        assertFolderIsEmpty();
    }

    @Test
    void earlyDisconnectLeavesNoFile() throws IOException {
        DataInputStream input = incoming(out -> {
            out.writeInt(3);
            out.writeByte('n');
        });

        assertThrows(EOFException.class, () -> receive(input, 3, false));
        assertFolderIsEmpty();
    }

    @Test
    void rejectsOversizedChunk() throws IOException {
        DataInputStream input = incoming(out -> out.writeInt(100));

        assertThrows(IOException.class, () -> receive(input, 3, false));
        assertFolderIsEmpty();
    }

    @Test
    void rejectsDifferentVersion() throws IOException {
        DataInputStream input = incoming(out -> out.writeUTF("VERSION|999"));

        assertThrows(Protocol.VersionMismatchException.class,
                () -> Protocol.checkVersion(input, new DataOutputStream(replies)));
    }
}