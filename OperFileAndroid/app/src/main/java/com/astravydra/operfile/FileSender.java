package com.astravydra.operfile;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.*;
import java.nio.file.*;
import java.util.function.Consumer;
import javax.net.ssl.SSLSocket;

public class FileSender {
    private final Context context;
    private final Pairing pairing;
    private final Consumer<String> status;

    public FileSender(Context context, Pairing pairing, Consumer<String> status) {
        this.context = context.getApplicationContext();
        this.pairing = pairing;
        this.status = status;
    }

    public void send(Uri fileUri, String laptopIp) {
        try {
            Path folder = Files.createDirectories(context.getCacheDir().toPath().resolve("outgoing"));
            Path file = folder.resolve(readDisplayName(fileUri));
            try {
                try (InputStream picked = context.getContentResolver().openInputStream(fileUri)) {
                    Files.copy(picked, file, StandardCopyOption.REPLACE_EXISTING);
                }
                try (SSLSocket socket = pairing.connect(laptopIp)) {
                    DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                    DataInputStream input = new DataInputStream(socket.getInputStream());

                    status.accept("Menunggu persetujuan laptop...");
                    Protocol.sendFileInfo(file, output);
                    if (!input.readBoolean()) {
                        status.accept("Ditolak laptop");
                        return;
                    }
                    Protocol.sendFileContent(file, output);
                    if (input.readBoolean()) status.accept("Terkirim");
                }
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (Exception e) {
            status.accept("Gagal mengirim: " + e);
        }
    }

    private String readDisplayName(Uri fileUri) throws IOException {
        try (Cursor cursor = context.getContentResolver().query(
                fileUri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("Nama file tidak terbaca");
            return Paths.get(cursor.getString(0)).getFileName().toString();
        }
    }
}