package org.astravydra.operfile.desktop;

import javafx.stage.Stage;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.UUID;

/** Menyamakan warna title bar Windows dengan tema aplikasi lewat DWM API. */
final class WindowsTitleBar {
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;

    private WindowsTitleBar() {
    }

    static void apply(Stage stage, boolean isDark) {
        if (!System.getProperty("os.name").startsWith("Windows")) return;
        String title = stage.getTitle();
        String marker = UUID.randomUUID().toString();
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            MethodHandle findWindow = linker.downcallHandle(
                    SymbolLookup.libraryLookup("user32", arena).find("FindWindowW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MethodHandle setAttribute = linker.downcallHandle(
                    SymbolLookup.libraryLookup("dwmapi", arena).find("DwmSetWindowAttribute").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT));

            // Judul sementara yang unik, supaya tidak mengambil jendela lain bernama "OperFile".
            stage.setTitle(marker);
            MemorySegment window = (MemorySegment) findWindow.invokeExact(MemorySegment.NULL,
                    arena.allocateFrom(marker, java.nio.charset.StandardCharsets.UTF_16LE));
            if (window.equals(MemorySegment.NULL)) return;
            MemorySegment value = arena.allocateFrom(ValueLayout.JAVA_INT, isDark ? 1 : 0);
            int ignored = (int) setAttribute.invokeExact(window, DWMWA_USE_IMMERSIVE_DARK_MODE, value, 4);
        } catch (Throwable e) {
            System.out.println("Warna title bar tidak bisa diubah: " + e.getMessage());
        } finally {
            stage.setTitle(title);
        }
    }
}
