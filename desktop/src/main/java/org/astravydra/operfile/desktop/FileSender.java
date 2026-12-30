package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.OutgoingFile;
import com.patrick.operfile.core.Protocol;

import javax.net.ssl.SSLSocket;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

public class FileSender {
    private final Pairing pairing;
    private final Consumer<String> status;
    private final IntConsumer progress;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;
    private volatile boolean isSending;
    private volatile long lastActivity;
    private volatile int sentPercent;
    private volatile boolean isStalled;

    public FileSender(Pairing pairing, Consumer<String> status, IntConsumer progress) {
        this.pairing = pairing;
        this.status = status;
        this.progress = progress;
    }

    public void send(DeviceStore.Device device, String manualIp, List<Path> files) {
        isCancelled = false;
        isStalled = false;
        int sent = 0;
        progress.accept(-2);
        status.accept("Menghubungi " + device.name() + "...");
        try (SSLSocket socket = connect(device, manualIp)) {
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

            status.accept("Menunggu persetujuan " + device.name() + "...");
            List<OutgoingFile> outgoingFiles = new ArrayList<>();
            for(Path file : files) outgoingFiles.add(OutgoingFile.of(file));
            Protocol.sendBatchInfo(outgoingFiles, output);
            if (!input.readBoolean()) {
                status.accept("Ditolak " + device.name());
                return;
            }
            sentPercent = 0;
            lastActivity = System.currentTimeMillis();
            isSending = true;
            socket.setSoLinger(true, 3);
            watch(socket);
            for (OutgoingFile file : outgoingFiles) {
                sentPercent = 0;
                lastActivity = System.currentTimeMillis();
                status.accept("Mengirim " + file.name()
                        + " (" + (sent + 1) + "/" + files.size() + ")...");
                Protocol.sendFileContent(file, output, input, percent -> {
                    sentPercent = percent;
                    progress.accept(percent);
                }, () -> isCancelled);
                sent++;
            }
            status.accept(sent + " file terkirim");
        } catch (Exception e) {
            String reason = isCancelled ? "Dibatalkan."
                    : isStalled ? "Koneksi terputus." : ErrorMessages.from(e);
            status.accept(reason + " " + sent + " dari " + files.size() + " file terkirim.");
        } finally {
            activeSocket = null;
            isSending = false;
            progress.accept(-1);
        }
    }

    private SSLSocket connect(DeviceStore.Device device, String manualIp) throws IOException {
        SSLSocket socket = tryConnect(device, manualIp.isEmpty() ? device.lastAddress() : manualIp);
        if (socket != null) return socket;
        if (isCancelled) throw new ErrorMessages.UserError("Dibatalkan");
        status.accept("Mencari " + device.name() + "...");
        for (String ip : PhoneFinder.find().values()) {
            if (isCancelled) throw new ErrorMessages.UserError("Dibatalkan");
            socket = tryConnect(device, ip);
            if (socket != null) return socket;
        }
        throw new ErrorMessages.UserError("Tidak bisa menjangkau " + device.name()
                + ". Buka aplikasi di HP, pairing ulang, atau nyalakan penerimaan.");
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
