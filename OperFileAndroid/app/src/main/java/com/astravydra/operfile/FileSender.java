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
    private volatile boolean isSending;
    private volatile long lastActivity;
    private volatile int sentPercent;
    private volatile boolean isStalled;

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
                    DataOutputStream output = new DataOutputStream(new FilterOutputStream(socket.getOutputStream()) {
                        @Override
                        public void write(byte[] bytes, int offset, int length) throws IOException {
                            out.write(bytes, offset, length);
                            lastActivity = System.currentTimeMillis();
                        }
                    });
                    DataInputStream input = new DataInputStream(socket.getInputStream());

                    status.accept("Menunggu persetujuan " + laptop.name() + "...");
                    Protocol.sendFileInfo(file, output);
                    if (!input.readBoolean()) {
                        status.accept("Ditolak " + laptop.name());
                        return;
                    }
                    status.accept("Mengirim ke " + laptop.name() + "...");
                    isStalled = false;
                    sentPercent = 0;
                    lastActivity = System.currentTimeMillis();
                    isSending = true;
                    socket.setSoLinger(true, 3);
                    watch(socket);
                    Protocol.sendFileContent(file, output, input, percent -> {
                        sentPercent = percent;
                        progress.accept(percent);
                    }, () -> isCancelled);
                    status.accept("Terkirim");
                }
            } finally {
                Files.deleteIfExists(file);
                isSending = false;
            }
        } catch (Exception e) {
            status.accept(isCancelled ? "Dibatalkan"
                    : isStalled ? "Koneksi terputus. Cek Wi-Fi kedua perangkat." : ErrorMessages.from(e));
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
        throw new ErrorMessages.UserError("Tidak bisa menjangkau " + laptop.name() + ". Buka aplikasi di laptop, atau pairing ulang.");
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
        isCancelled = true;
        SSLSocket socket = activeSocket;
        if (socket == null) return;
        boolean isTransferring = isSending;
        new Thread(() -> {
            try {
                if (isTransferring) Thread.sleep(10_000);
                socket.close();
            } catch (IOException | InterruptedException ignored) {
            }
        }).start();
    }

    private void watch(SSLSocket socket) {
        Thread watchdog = new Thread(() -> {
            while (isSending && activeSocket == socket) {
                long limit = sentPercent < 100 ? 20_000 : 120_000;
                try {
                    if (System.currentTimeMillis() - lastActivity > limit) {
                        isStalled = true;
                        socket.close();
                        return;
                    }
                    Thread.sleep(1_000);
                } catch (IOException | InterruptedException e) {
                    return;
                }
            }
        });
        watchdog.setDaemon(true);
        watchdog.start();
    }
}