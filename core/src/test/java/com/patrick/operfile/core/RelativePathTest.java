package com.patrick.operfile.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RelativePathTest {
    @Test
    void acceptsNormalPaths() throws IOException {
        assertEquals(List.of("a.txt"), RelativePath.parse("a.txt"));
        assertEquals(List.of("Liburan", "hari 1", ".nomedia"),
                RelativePath.parse("Liburan/hari 1/.nomedia"));
    }

    @Test
    void rejectsUnsafePaths() {
        String[] unsafe = {"", ".", "..", "../a", "a/../b", "/a", "a/", "a//b",
                "a\\b", "C:/a", "a/.. /b", "a./b", "CON", "a/nul.txt", "a\u0000b"};
        for (String path : unsafe) {
            assertThrows(IOException.class, () -> RelativePath.parse(path), path);
        }
    }

    @Test
    void limitsDepth() throws IOException {
        String deepest = "a/".repeat(RelativePath.MAX_DEPTH - 1) + "a";
        assertEquals(RelativePath.MAX_DEPTH, RelativePath.parse(deepest).size());
        assertThrows(IOException.class, () -> RelativePath.parse(deepest + "/a"));
    }
}