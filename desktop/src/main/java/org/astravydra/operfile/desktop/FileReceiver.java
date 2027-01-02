package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Announcer;
import com.patrick.operfile.core.Protocol;
import com.patrick.operfile.core.RelativePath;

import javax.net.ssl.*;
import java.io.*;
import java.net.InetAddress;
import java.nio.file.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

public class FileReceiver implements Runnable {
    public interface Listener {
        void onStatus(String message);
        boolean confirmFile(String senderName, Protocol.FileInfo summary, List<Protocol.FileInfo> files) throws Exception;
        void onPaired(String phoneIp);
        void onProgress(int percent);
        void onFileStarted(String name, long size);
        void onReceived(Path single, Path location, String summary);

    }

    private final Pairing pairing;
    private final Listener listener;
    private final SaveLocation saveLocation;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;
    private volatile boolean isReceiving;
    private final Semaphore slots = new Semaphore(8);
    private final Object turn = new Object();

    public FileReceiver(Pairing pairing, SaveLocation saveLocation, Listener listener) {
        this.pairing = pairing;
        this.saveLocation = saveLocation;
        this.listener = listener;
    }

    @Override
    public void run() {
        try (SSLServerSocket server = pairing.createServerSocket(5050)) {
            Thread announcer = new Thread(new Announcer());
            announcer.setDaemon(true);
            announcer.start();
            listener.onStatus("Siap menerima file");

            while (true) {
                SSLSocket sender = (SSLSocket) server.accept();
                if (!slots.tryAcquire()) {
                    sender.close();
                    continue;
                }
                Thread worker = new Thread(() -> serve(sender));
                worker.setDaemon(true);
                worker.start();
            }
        } catch (Exception e) {
            listener.onStatus(ErrorMessages.from(e));
        }
    }

    private void serve(SSLSocket sender) {
        try (sender) {
            sender.setSoTimeout(10_000);
            sender.startHandshake();
            synchronized (turn) {
                isCancelled = false;
                activeSocket = sender;
                try {
                    handle(sender);
                } catch (Exception e) {
                    listener.onStatus(isCancelled ? "Dibatalkan" : ErrorMessages.from(e));
                } finally {
                    activeSocket = null;
                }
            }
        } catch (Exception e) {
            listener.onStatus(ErrorMessages.from(e));
        } finally {
            slots.release();
        }
    }

    private void handle(SSLSocket sender) throws Exception {
        sender.setSoTimeout(120_000);
        String fingerprint = Pairing.fingerprintOf(sender.getSession().getPeerCertificates()[0]);
        DataInputStream input = new DataInputStream(new BufferedInputStream(sender.getInputStream()));
        DataOutputStream output = new DataOutputStream(sender.getOutputStream());
        Protocol.checkVersion(input, output);

        input.mark(70_000);
        String firstMessage = input.readUTF();
        System.out.println("Pesan masuk dari " + sender.getInetAddress().getHostAddress()
                + ": " + (firstMessage.startsWith("PAIR|") ? "PAIR" : "bukan PAIR"));
        if (firstMessage.startsWith("PAIR|")) {
            String[] parts = firstMessage.split("\\|", 3);
            String phoneIp = sender.getInetAddress().getHostAddress();
            String phoneName = parts.length == 3 ? parts[2] : "HP";
            boolean isValid = pairing.confirm(parts[1],
                    new DeviceStore.Device(fingerprint, phoneName, phoneIp));
            output.writeBoolean(isValid);
            if(isValid){
                output.writeUTF("Laptop");
                listener.onPaired(phoneIp);
            }
            return;
        }
        input.reset();

        if (!pairing.isPaired(fingerprint)) {
            throw new ErrorMessages.UserError("Perangkat tak dikenal mencoba mengirim, sudah ditolak.");
        }
        pairing.updateAddress(fingerprint, sender.getInetAddress().getHostAddress());

        List<Protocol.FileInfo> files = Protocol.readBatchInfo(input);
        Protocol.FileInfo summary = Protocol.summarize(files);
        Path root = Files.createDirectories(saveLocation.root());
        if (summary.sizeInBytes() > Files.getFileStore(root).getUsableSpace()) {
            Protocol.sendAnswer(Protocol.Answer.NO_SPACE, output);
            listener.onStatus("Ditolak. Ruang penyimpanan tidak cukup");
            return;
        }
        String senderName = pairing.devices().stream()
                .filter(device -> device.fingerprint().equals(fingerprint))
                .map(DeviceStore.Device::name)
                .findFirst()
                .orElse("HP");
        boolean isAccepted = listener.confirmFile(senderName, summary, files);
        Protocol.sendAnswer(isAccepted ? Protocol.Answer.ACCEPTED : Protocol.Answer.REJECTED, output);
        if (!isAccepted) {
            listener.onStatus("Anda menolak file dari " + senderName);
            return;
        }
        Map<String, Path> folders = new HashMap<>();
        int saved = 0;
        Path lastSaved = null;
        isReceiving = true;
        try {
            for (Protocol.FileInfo fileInfo : files) {
                listener.onStatus("Menerima " + fileInfo.fileName()
                        + " (" + (saved + 1) + "/" + files.size() + ")...");
                String name = fileInfo.fileName();
                Path folder;
                if (name.contains("/")) {
                    List<String> parts = RelativePath.parse(name);
                    Path top = folders.get(parts.get(0));
                    if (top == null) {
                        top = saveLocation.newReceivedFolder(parts.get(0));
                        folders.put(parts.get(0), top);
                    }
                    folder = top;
                    for (String part : parts.subList(1, parts.size() - 1)) folder = folder.resolve(part);
                    Files.createDirectories(folder);
                    name = parts.get(parts.size() - 1);
                } else {
                    folder = saveLocation.folderFor(name);
                }
                listener.onFileStarted(fileInfo.fileName(), fileInfo.sizeInBytes());
                lastSaved = Protocol.receiveFileContent(input, output, folder,
                        new Protocol.FileInfo(name, fileInfo.sizeInBytes()),
                        listener::onProgress, () -> isCancelled);
                output.writeByte(Protocol.SAVED);
                saved++;
            }
            listener.onStatus(saved + " file tersimpan");
            Path single = files.size() == 1 ? lastSaved : null;
            boolean isOneFolder = folders.size() == 1
                    && files.stream().allMatch(file -> file.fileName().contains("/"));
            Path location = single != null ? single
                    : isOneFolder ? folders.values().iterator().next() : saveLocation.root();
            listener.onReceived(single, location,
                    summary.fileName() + " • " + Protocol.formatSize(summary.sizeInBytes()));
        } catch (Exception e) {
            String reason = isCancelled ? "Dibatalkan." : ErrorMessages.from(e);
            listener.onStatus(reason + " " + saved + " dari " + files.size() + " file tersimpan.");
        } finally {
            isReceiving = false;
            listener.onProgress(-1);
        }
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