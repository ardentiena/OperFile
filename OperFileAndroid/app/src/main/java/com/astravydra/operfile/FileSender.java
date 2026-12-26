package com.astravydra.operfile;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.*;
import java.nio.file.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import javax.net.ssl.SSLSocket;

public class FileSender {
    private final Context context;
    private final Pairing pairing;
    private final Consumer<String> status;
    private final IntConsumer progress;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;

    public FileSender(Context context, Pairing pairing, Consumer<String> status, IntConsumer progress) {
        this.context = context.getApplicationContext();
        this.pairing = pairing;
        this.status = status;
        this.progress = progress;
    }

    public void send(Uri fileUri, LaptopStore.Laptop laptop, String manualIp) {
        try {
            Path folder = Files.createDirectories(context.getCacheDir().toPath().resolve("outgoing"));
            Path file = folder.resolve(readDisplayName(fileUri));
            try {
                try (InputStream picked = context.getContentResolver().openInputStream(fileUri)) {
                    Files.copy(picked, file, StandardCopyOption.REPLACE_EXISTING);
                }
                status.accept("Menghubungi " + laptop.name() + "...");
                try (SSLSocket socket = connect(laptop, manualIp)) {
                    isCancelled = false;
                    activeSocket = socket;
                    DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                    DataInputStream input = new DataInputStream(socket.getInputStream());

                    status.accept("Menunggu persetujuan " + laptop.name() + "...");
                    Protocol.sendFileInfo(file, output);
                    if (!input.readBoolean()) {
                        status.accept("Ditolak " + laptop.name());
                        return;
                    }
                    try {
                        Protocol.sendFileContent(file, output, progress);
                        if (input.readBoolean()) status.accept("Terkirim");
                    } finally {
                        progress.accept(-1);
                    }
                }
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (Exception e) {
            status.accept(isCancelled ? "Dibatalkan" : "Gagal mengirim: " + e.getMessage());
        } finally {
            activeSocket = null;
            progress.accept(-1);
        }
    }

    private SSLSocket connect(LaptopStore.Laptop laptop, String manualIp) throws IOException {
        SSLSocket socket = tryConnect(laptop, manualIp.isEmpty() ? laptop.lastAddress() : manualIp);
        if (socket != null) return socket;

        status.accept("Mencari " + laptop.name() + "...");
        for (String ip : new LaptopFinder(context).find().keySet()) {
            socket = tryConnect(laptop, ip);
            if (socket != null) return socket;
        }
        throw new IOException("Tidak bisa menjangkau " + laptop.name()
                + ". Buka aplikasi di laptop, atau pairing ulang.");
    }

    private SSLSocket tryConnect(LaptopStore.Laptop laptop, String ip) {
        try {
            SSLSocket socket = pairing.connect(ip, laptop.fingerprint());
            pairing.updateAddress(laptop.fingerprint(), ip);
            return socket;
        } catch (Exception e) {
            android.util.Log.w("OperFile", "Gagal menyambung ke " + ip, e);
            return null;
        }
    }

    private String readDisplayName(Uri fileUri) throws IOException {
        try (Cursor cursor = context.getContentResolver().query(
                fileUri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("Nama file tidak terbaca");
            return Paths.get(cursor.getString(0)).getFileName().toString();
        }
    }

    public void cancel() {
        SSLSocket socket = activeSocket;
        if (socket == null) return;
        isCancelled = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}