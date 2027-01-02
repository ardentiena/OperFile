package com.astravydra.operfile;

import com.patrick.operfile.core.Protocol;
import com.patrick.operfile.core.RelativePath;

import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.Semaphore;

import javax.net.ssl.*;

public class FileReceiver implements Runnable {
    public interface Listener {
        void onStatus(String message);
        boolean confirmFile(Protocol.FileInfo summary, List<Protocol.FileInfo> files) throws Exception;
        void onProgress(int percent);
        void onFileStarted(String name, long size);
        void onReceived(Uri single, String location, String summary);
    }

    private final Context context;
    private final Pairing pairing;
    private final Listener listener;
    private volatile SSLServerSocket server;
    private volatile boolean isStopped;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;
    private volatile boolean isReceiving;
    private final Semaphore slots = new Semaphore(8);
    private final Object turn = new Object();

    public FileReceiver(Context context, Pairing pairing, Listener listener) {
        this.context = context.getApplicationContext();
        this.pairing = pairing;
        this.listener = listener;
    }

    @Override
    public void run() {
        try (SSLServerSocket openedServer = pairing.createServerSocket()) {
            server = openedServer;
            if (isStopped) return;
            listener.onStatus(pairing.isPaired() ? "Siap menerima file"
                    : "Belum terhubung. Scan QR di laptop");
            new Thread(new PhoneAnnouncer(openedServer)).start();

            while (!openedServer.isClosed()) {
                SSLSocket sender = (SSLSocket) openedServer.accept();
                if (!slots.tryAcquire()) {
                    sender.close();
                    continue;
                }
                new Thread(() -> serve(sender)).start();
            }
        } catch (Exception e) {
            if (!isStopped) listener.onStatus(ErrorMessages.from(e));
        }
    }

    private void serve(SSLSocket sender) {
        try (sender) {
            sender.setSoTimeout(10_000);
            sender.startHandshake();
            synchronized (turn) {
                if (isStopped) return;
                isCancelled = false;
                activeSocket = sender;
                try {
                    handle(sender);
                } catch (Exception e) {
                    if (!isStopped) {
                        listener.onStatus(isCancelled ? "Dibatalkan" : ErrorMessages.from(e));
                    }
                } finally {
                    activeSocket = null;
                }
            }
        } catch (Exception e) {
            if (!isStopped) listener.onStatus(ErrorMessages.from(e));
        } finally {
            slots.release();
        }
    }

    public void stop() {
        isStopped = true;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
    }

    private void handle(SSLSocket sender) throws Exception {
        sender.setSoTimeout(30_000);
        pairing.checkSender((java.security.cert.X509Certificate)
                        sender.getSession().getPeerCertificates()[0],
                sender.getInetAddress().getHostAddress());
        DataInputStream input = new DataInputStream(sender.getInputStream());
        DataOutputStream output = new DataOutputStream(sender.getOutputStream());
        Protocol.checkVersion(input, output);

        java.util.List<Protocol.FileInfo> files = Protocol.readBatchInfo(input);

        Protocol.FileInfo summary = Protocol.summarize(files);
        long largest = files.stream().mapToLong(Protocol.FileInfo::sizeInBytes).max().orElse(0);
        if (summary.sizeInBytes() + largest > context.getCacheDir().getUsableSpace()) {
            Protocol.sendAnswer(Protocol.Answer.NO_SPACE, output);
            listener.onStatus("Ditolak. Ruang penyimpanan tidak cukup");
            return;
        }
        boolean isAccepted = listener.confirmFile(summary, files);
        Protocol.sendAnswer(isAccepted ? Protocol.Answer.ACCEPTED : Protocol.Answer.REJECTED, output);
        if (!isAccepted) {
            listener.onStatus("Ditolak");
            return;
        }

        java.util.Map<String, String> folders = new java.util.HashMap<>();
        Uri lastSaved = null;
        int saved = 0;
        isReceiving = true;
        try {
            for (Protocol.FileInfo fileInfo : files) {
                listener.onStatus("Menerima " + fileInfo.fileName()
                        + " (" + (saved + 1) + "/" + files.size() + ")...");
                String name = fileInfo.fileName();
                StringBuilder subfolder = new StringBuilder();
                if (name.contains("/")) {
                    java.util.List<String> parts = RelativePath.parse(name);
                    String top = folders.get(parts.get(0));
                    if (top == null) {
                        top = newFolderName(parts.get(0));
                        folders.put(parts.get(0), top);
                    }
                    subfolder.append("/folders/").append(top);
                    for (String part : parts.subList(1, parts.size() - 1)) subfolder.append('/').append(part);
                    name = parts.get(parts.size() - 1);
                }
                listener.onFileStarted(fileInfo.fileName(), fileInfo.sizeInBytes());
                Path temporaryFile = Protocol.receiveFileContent(input, output,
                        context.getCacheDir().toPath(),
                        new Protocol.FileInfo(name, fileInfo.sizeInBytes()),
                        listener::onProgress, () -> isCancelled);
                listener.onProgress(-2);
                try {
                    lastSaved = saveToDownloads(temporaryFile, subfolder.toString());
                } finally {
                    Files.deleteIfExists(temporaryFile);
                }
                output.writeByte(Protocol.SAVED);
                saved++;
            }
            listener.onStatus(saved + " file tersimpan di Download/OperFile");
            String location = "Download/OperFile";
            if (folders.size() == 1 && files.stream().allMatch(file -> file.fileName().contains("/"))) {
                location += "/folders/" + folders.values().iterator().next();
            }
            listener.onReceived(files.size() == 1 ? lastSaved : null, location,
                    summary.fileName() + " • " + Protocol.formatSize(summary.sizeInBytes()));
        } catch (Exception e) {
            String reason = isCancelled ? "Dibatalkan." : ErrorMessages.from(e);
            listener.onStatus(reason + " " + saved + " dari " + files.size() + " file tersimpan.");
        } finally {
            isReceiving = false;
            listener.onProgress(-1);
        }
    }

    private String newFolderName(String name) throws IOException {
        File parent = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "OperFile/folders");
        String candidate = name;
        for (int number = 1; number <= 1000; number++) {
            if (!new File(parent, candidate).exists()) return candidate;
            candidate = name + " (" + number + ")";
        }
        throw new IOException("Terlalu banyak folder bernama " + name);
    }

    private Uri saveToDownloads(Path receivedFile, String subfolder) throws IOException {
        String originalName = receivedFile.getFileName().toString();
        try {
            return writeToDownloads(receivedFile, originalName, subfolder);
        } catch (IllegalStateException nameExhausted) {
            int extensionStart = originalName.lastIndexOf('.');
            String baseName = extensionStart > 0 ? originalName.substring(0, extensionStart) : originalName;
            String extension = extensionStart > 0 ? originalName.substring(extensionStart) : "";
            String timestampedName = baseName + "_" + System.currentTimeMillis() + extension;
            return writeToDownloads(receivedFile, timestampedName, subfolder);
        }
    }

    private Uri writeToDownloads(Path receivedFile, String displayName, String subfolder) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        ContentValues details = new ContentValues();
        details.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
        details.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/OperFile" + subfolder);
        details.put(MediaStore.Downloads.IS_PENDING, 1);

        Uri savedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, details);
        if (savedUri == null) throw new IOException("Gagal membuat file di Download");

        try (OutputStream fileOutput = resolver.openOutputStream(savedUri)) {
            if (fileOutput == null) throw new IOException("Gagal membuka file di Download");
            Files.copy(receivedFile, fileOutput);
        } catch (IOException | RuntimeException failure) {
            resolver.delete(savedUri, null, null);
            throw failure;
        }

        ContentValues finished = new ContentValues();
        finished.put(MediaStore.Downloads.IS_PENDING, 0);
        try {
            resolver.update(savedUri, finished, null, null);
        } catch (RuntimeException failure) {
            resolver.delete(savedUri, null, null);
            throw failure;
        }
        return savedUri;
    }

    public void cancel() {
        isCancelled = true;
        SSLSocket socket = activeSocket;
        if (socket == null) return;
        boolean isTransferring = isReceiving;
        new Thread(() -> {
            try {
                if (isTransferring) Thread.sleep(10_000);
                socket.close();
            } catch (IOException | InterruptedException ignored) {
            }
        }).start();
    }
}