package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.OutgoingFile;
import com.patrick.operfile.core.Protocol;
import com.patrick.operfile.core.RelativePath;

import javax.net.ssl.SSLSocket;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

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
    private final BiConsumer<String, Long> fileStarted;
    private final Consumer<String> sentSummary;

    public FileSender(Pairing pairing, Consumer<String> status, IntConsumer progress, BiConsumer<String, Long> fileStarted,
                      Consumer<String> sentSummary) {
        this.pairing = pairing;
        this.status = status;
        this.progress = progress;
        this.fileStarted = fileStarted;
        this.sentSummary = sentSummary;
    }

    public void send(DeviceStore.Device device, String manualIp, List<Path> files) {
        isCancelled = false;
        isStalled = false;
        int sent = 0;
        progress.accept(-2);

        List<OutgoingFile> batch;
        try {
            batch = collect(files);
        } catch (Exception e) {
            status.accept(ErrorMessages.from(e));
            progress.accept(-1);
            return;
        }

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
            Protocol.sendBatchInfo(batch, output);
            Protocol.Answer answer = Protocol.readAnswer(input);
            if (answer != Protocol.Answer.ACCEPTED) {
                status.accept(answer == Protocol.Answer.NO_SPACE
                        ? "Ruang di " + device.name() + " tidak cukup"
                        : "Ditolak atau tidak dijawab oleh " + device.name());
                return;
            }
            sentPercent = 0;
            lastActivity = System.currentTimeMillis();
            isSending = true;
            socket.setSoLinger(true, 3);
            watch(socket);
            for (OutgoingFile file : batch) {
                sentPercent = 0;
                lastActivity = System.currentTimeMillis();
                status.accept("Mengirim " + file.name()
                        + " (" + (sent + 1) + "/" + batch.size() + ")...");
                fileStarted.accept(file.name(), file.size());
                Protocol.sendFileContent(file, output, input, percent -> {
                    sentPercent = percent;
                    progress.accept(percent);
                }, () -> isCancelled);
                sent++;
            }
            status.accept(sent + " file terkirim");
            Protocol.FileInfo summary = Protocol.summarize(batch.stream()
                    .map(file -> new Protocol.FileInfo(file.name(), file.size()))
                    .toList());
            sentSummary.accept(summary.fileName() + " • " + Protocol.formatSize(summary.sizeInBytes()));
        } catch (Exception e) {
            String reason = isCancelled ? "Dibatalkan."
                    : isStalled ? "Koneksi terputus." : ErrorMessages.from(e);
            status.accept(isSending
                    ? reason + " " + sent + " dari " + batch.size() + " file terkirim."
                    : reason);
        } finally {
            activeSocket = null;
            isSending = false;
            progress.accept(-1);
        }
    }

    private List<OutgoingFile> collect(List<Path> paths) throws IOException {
        List<OutgoingFile> result = new ArrayList<>();
        for (Path path : paths) {
            if (!Files.isDirectory(path)) {
                result.add(OutgoingFile.of(path));
                continue;
            }
            Path parent = path.toAbsolutePath().getParent();
            if (parent == null) throw new ErrorMessages.UserError("Pilih folder, bukan drive");
            List<Path> inside;
            try (Stream<Path> walk = Files.walk(path.toAbsolutePath())) {
                inside = walk.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)).toList();
            }
            for (Path file : inside) {
                List<String> parts = new ArrayList<>();
                parent.relativize(file).forEach(part -> parts.add(part.toString()));
                String name = String.join("/", parts);
                try {
                    RelativePath.parse(name);
                } catch (IOException e) {
                    throw new ErrorMessages.UserError("Nama tidak didukung: " + name);
                }
                result.add(new OutgoingFile(name, Files.size(file), () -> Files.newInputStream(file)));
            }
        }
        if (result.isEmpty()) throw new ErrorMessages.UserError("Folder kosong");
        if (result.size() > 500) throw new ErrorMessages.UserError("Maksimal 500 file sekali kirim");
        return result;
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