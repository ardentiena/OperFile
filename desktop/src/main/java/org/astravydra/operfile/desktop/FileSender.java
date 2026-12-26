package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;

import javax.net.ssl.SSLSocket;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

public class FileSender {
    private final Pairing pairing;
    private final Consumer<String> status;
    private final IntConsumer progress;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;

    public FileSender(Pairing pairing, Consumer<String> status, IntConsumer progress) {
        this.pairing = pairing;
        this.status = status;
        this.progress = progress;
    }

    public void send(DeviceStore.Device device, String manualIp, Path file) {
        status.accept("Menghubungi " + device.name() + "...");
        progress.accept(-2);
        try (SSLSocket socket = connect(device, manualIp)) {
            isCancelled = false;
            activeSocket = socket;
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            DataInputStream input = new DataInputStream(socket.getInputStream());

            status.accept("Menunggu persetujuan " + device.name() + "...");
            Protocol.sendFileInfo(file, output);
            if (!input.readBoolean()) {
                status.accept("Ditolak " + device.name());
                return;
            }
            try {
                Protocol.sendFileContent(file, output, progress);
                progress.accept(-2);
                if (input.readBoolean()) status.accept("Terkirim");
            } finally {
                progress.accept(-1);
            }
        } catch (Exception e) {
            status.accept(isCancelled ? "Dibatalkan" : "Gagal mengirim: " + e.getMessage());
        }finally {
            activeSocket = null;
        }
    }

    private SSLSocket connect(DeviceStore.Device device, String manualIp) throws IOException {
        SSLSocket socket = tryConnect(device, manualIp.isEmpty() ? device.lastAddress() : manualIp);
        if (socket != null) return socket;

        status.accept("Mencari " + device.name() + "...");
        for (String ip : PhoneFinder.find().values()) {
            socket = tryConnect(device, ip);
            if (socket != null) return socket;
        }
        throw new IOException("Tidak bisa menjangkau " + device.name()
                + ". Buka aplikasi di HP, atau pairing ulang.");
    }

    private SSLSocket tryConnect(DeviceStore.Device device, String ip) {
        SSLSocket socket = null;
        try {
            socket = pairing.createSocket(device.fingerprint());
            socket.connect(new InetSocketAddress(ip, 5050), 5_000);
            socket.setSoTimeout(10_000);
            socket.startHandshake();
            socket.setSoTimeout(0);
            pairing.updateAddress(device.fingerprint(), ip);
            return socket;
        } catch (Exception e) {
            System.out.println("Gagal menyambung ke " + ip + ": " + e.getMessage());
            try {
                if (socket != null) socket.close();
            } catch (IOException ignored) {
            }
            return null;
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
