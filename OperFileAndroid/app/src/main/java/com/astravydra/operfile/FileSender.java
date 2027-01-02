package com.astravydra.operfile;

import static kotlinx.coroutines.flow.FlowKt.collect;

import com.patrick.operfile.core.OutgoingFile;
import com.patrick.operfile.core.Protocol;
import com.patrick.operfile.core.RelativePath;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import javax.net.ssl.SSLSocket;

public class FileSender {
    private final Context context;
    private final Pairing pairing;
    private final Consumer<String> status;
    private final IntConsumer progress;
    private final BiConsumer<String, Long> fileStarted;
    private final Consumer<String> sentSummary;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;
    private volatile boolean isSending;
    private volatile boolean isStalled;
    private volatile long lastActivity;
    private volatile int sentPercent;

    public FileSender(Context context, Pairing pairing, Consumer<String> status, IntConsumer progress, BiConsumer<String, Long> fileStarted,
                      Consumer<String> sentSummary) {
        this.context = context.getApplicationContext();
        this.pairing = pairing;
        this.status = status;
        this.progress = progress;
        this.fileStarted = fileStarted;
        this.sentSummary = sentSummary;
    }

    private interface Source {
        void addTo(List<OutgoingFile> files, List<Path> copies) throws Exception;
    }

    // 1. Salin file yang dipilih, kirim, lalu hapus salinannya
    public void send(List<Uri> uris, LaptopStore.Laptop laptop, String manualIp) {
        deliver((files, copies) -> {
            for (Uri uri : uris) {
                if (isCancelled) throw new ErrorMessages.UserError("Dibatalkan");
                files.add(describe(uri, copies));
            }
        }, laptop, manualIp);
    }

    public void sendFolder(Uri tree, LaptopStore.Laptop laptop, String manualIp) {
        deliver((files, copies) -> {
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId);
            collect(tree, rootId, describe(root, new ArrayList<>(), true), files, copies);
            if (files.isEmpty()) throw new ErrorMessages.UserError("Folder kosong");
        }, laptop, manualIp);
    }

    private void deliver(Source source, LaptopStore.Laptop laptop, String manualIp) {
        isCancelled = false;
        isStalled = false;
        List<OutgoingFile> files = new ArrayList<>();
        List<Path> copies = new ArrayList<>();
        try {
            progress.accept(-2);
            source.addTo(files, copies);
            transfer(files, laptop, manualIp);
        } catch (Exception e) {
            status.accept(isCancelled ? "Dibatalkan" : ErrorMessages.from(e));
        } finally {
            for (Path copy : copies) copy.toFile().delete();
            progress.accept(-1);
        }
    }

    private void collect(Uri tree, String folderId, String prefix,
                         List<OutgoingFile> files, List<Path> copies) throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE};
        try (Cursor cursor = context.getContentResolver().query(children, columns, null, null, null)) {
            if (cursor == null) throw new IOException("Folder tidak terbaca");
            while (cursor.moveToNext()) {
                if (isCancelled) throw new ErrorMessages.UserError("Dibatalkan");
                String id = cursor.getString(0);
                String path = prefix + "/" + cursor.getString(1);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                    collect(tree, id, path, files, copies);
                    continue;
                }
                if (files.size() == 500) {
                    throw new ErrorMessages.UserError("Maksimal 500 file per folder");
                }
                try {
                    RelativePath.parse(path);
                } catch (IOException e) {
                    throw new ErrorMessages.UserError("Nama tidak didukung: " + path);
                }
                OutgoingFile file = describe(
                        DocumentsContract.buildDocumentUriUsingTree(tree, id), copies);
                files.add(new OutgoingFile(path, file.size(), file.content()));
            }
        }
    }

    private String describe(Uri folder, List<Path> unused, boolean isFolder) throws IOException {
        try (Cursor cursor = context.getContentResolver().query(folder,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("Folder tidak terbaca");
            return cursor.getString(0);
        }
    }

    private OutgoingFile describe(Uri uri, List<Path> copies) throws IOException {
        String name;
        long size;
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("Nama file tidak terbaca");
            name = Paths.get(cursor.getString(0)).getFileName().toString();
            size = cursor.isNull(1) ? -1 : cursor.getLong(1);
        }
        if (size >= 0) return new OutgoingFile(name, size, () -> open(uri));

        Path copy = Files.createTempFile(context.getCacheDir().toPath(), "outgoing-", ".tmp");
        copies.add(copy);
        try (InputStream picked = open(uri)) {
            Files.copy(picked, copy, StandardCopyOption.REPLACE_EXISTING);
        }
        return new OutgoingFile(name, Files.size(copy), () -> Files.newInputStream(copy));
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream stream = context.getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("File tidak bisa dibuka");
        return stream;
    }

    // 2. Kirim lewat jaringan
    private void transfer(List<OutgoingFile> files, LaptopStore.Laptop laptop, String manualIp) {
        int sent = 0;
        status.accept("Menghubungi " + laptop.name() + "...");
        try (SSLSocket socket = connect(laptop, manualIp)) {
            activeSocket = socket;
            if (isCancelled) throw new ErrorMessages.UserError("Dibatalkan");
            DataOutputStream output = new DataOutputStream(
                    new FilterOutputStream(socket.getOutputStream()) {
                        @Override
                        public void write(byte[] bytes, int offset, int length) throws IOException {
                            out.write(bytes, offset, length);
                            lastActivity = System.currentTimeMillis();
                        }
                    });
            DataInputStream input = new DataInputStream(socket.getInputStream());
            Protocol.sendVersion(output, input);

            status.accept("Menunggu persetujuan " + laptop.name() + "...");
            Protocol.sendBatchInfo(files, output);
            Protocol.Answer answer;
            try {
                answer = Protocol.readAnswer(input);
            } catch (EOFException closed) {
                throw new ErrorMessages.UserError(
                        "Laptop menutup koneksi. Kalau HP ini sudah dihapus di laptop, scan QR lagi.");
            }
            if (answer != Protocol.Answer.ACCEPTED) {
                status.accept(answer == Protocol.Answer.NO_SPACE
                        ? "Ruang penyimpanan " + laptop.name() + " tidak cukup"
                        : "Ditolak atau tidak dijawab oleh " + laptop.name());
                return;
            }
            sentPercent = 0;
            lastActivity = System.currentTimeMillis();
            isSending = true;
            socket.setSoLinger(true, 3);
            watch(socket);
            for (OutgoingFile file : files) {
                sentPercent = 0;
                lastActivity = System.currentTimeMillis();
                status.accept("Mengirim " + file.name()
                        + " (" + (sent + 1) + "/" + files.size() + ")...");
                fileStarted.accept(file.name(), file.size());
                Protocol.sendFileContent(file, output, input, percent -> {
                    sentPercent = percent;
                    progress.accept(percent);
                }, () -> isCancelled);
                sent++;
            }
            status.accept(sent + " file terkirim");
            Protocol.FileInfo summary = Protocol.summarize(files.stream()
                    .map(file -> new Protocol.FileInfo(file.name(), file.size()))
                    .collect(Collectors.toList()));
            sentSummary.accept(summary.fileName() + " • " + Protocol.formatSize(summary.sizeInBytes()));
        } catch (Exception e) {
            String reason = isCancelled ? "Dibatalkan."
                    : isStalled ? "Koneksi terputus." : ErrorMessages.from(e);
            status.accept(isSending
                    ? reason + " " + sent + " dari " + files.size() + " file terkirim."
                    : reason);
        } finally {
            activeSocket = null;
            isSending = false;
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

    private SSLSocket connect(LaptopStore.Laptop laptop, String manualIp) throws IOException {
        SSLSocket socket = tryConnect(laptop, manualIp.isEmpty() ? laptop.lastAddress() : manualIp);
        if (socket != null) return socket;

        if (isCancelled) throw new ErrorMessages.UserError("Dibatalkan");
        status.accept("Mencari " + laptop.name() + "...");
        for (String ip : new LaptopFinder(context).find().keySet()) {
            if (isCancelled) throw new ErrorMessages.UserError("Dibatalkan");
            socket = tryConnect(laptop, ip);
            if (socket != null) return socket;
        }
        throw new ErrorMessages.UserError("Tidak bisa menjangkau " + laptop.name()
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
}