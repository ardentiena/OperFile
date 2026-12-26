package com.astravydra.operfile;

import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.*;
import java.nio.file.*;
import javax.net.ssl.*;

public class FileReceiver implements Runnable {
    public interface Listener {
        void onStatus(String message);
        boolean confirmFile(Protocol.FileInfo fileInfo) throws Exception;
        void onProgress(int percent);
    }

    private final Context context;
    private final Pairing pairing;
    private final Listener listener;
    private volatile SSLServerSocket server;
    private volatile boolean isStopped;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;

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
            listener.onStatus("Menunggu di port 5050"
                    + (pairing.isPaired() ? " (sudah pairing)" : " (belum pairing)"));
            new Thread(new PhoneAnnouncer(openedServer)).start();

            while (!openedServer.isClosed()) {
                try (SSLSocket sender = (SSLSocket) openedServer.accept()) {
                    isCancelled = false;
                    activeSocket = sender;
                    handle(sender);
                } catch (Exception e) {
                    if (!openedServer.isClosed()) {
                        listener.onStatus(isCancelled ? "Dibatalkan" : "Transfer gagal: " + e);
                    }
                } finally {
                    activeSocket = null;
                }
            }
        } catch (Exception e) {
            listener.onStatus("Tidak bisa membuka port: " + e);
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

        Protocol.FileInfo fileInfo = Protocol.readFileInfo(input);
        boolean isAccepted = listener.confirmFile(fileInfo);
        output.writeBoolean(isAccepted);
        if (!isAccepted) {
            listener.onStatus("Ditolak");
            return;
        }
        Path temporaryFile;
        try {
            temporaryFile = Protocol.receiveFileContent(
                    input, context.getCacheDir().toPath(), fileInfo, listener::onProgress);
        } finally {
            listener.onProgress(-1);
        }
        activeSocket = null;
        listener.onProgress(-2);
        try {
            saveToDownloads(temporaryFile);
        } finally {
            listener.onProgress(-1);
            Files.deleteIfExists(temporaryFile);
        }
        output.writeBoolean(true);
        listener.onStatus("Tersimpan di Download/OperFile: " + fileInfo.fileName());
    }

    private void saveToDownloads(Path receivedFile) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        ContentValues details = new ContentValues();
        details.put(MediaStore.Downloads.DISPLAY_NAME, receivedFile.getFileName().toString());
        details.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/OperFile");
        details.put(MediaStore.Downloads.IS_PENDING, 1);

        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, details);
        if (uri == null) throw new IOException("Gagal membuat file di Download");

        try (OutputStream output = resolver.openOutputStream(uri)) {
            if (output == null) throw new IOException("Gagal membuka file di Download");
            Files.copy(receivedFile, output);
        } catch (IOException e) {
            resolver.delete(uri, null, null);
            throw e;
        }
        ContentValues finished = new ContentValues();
        finished.put(MediaStore.Downloads.IS_PENDING, 0);
        resolver.update(uri, finished, null, null);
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
