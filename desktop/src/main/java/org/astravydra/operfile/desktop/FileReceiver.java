package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Announcer;
import com.patrick.operfile.core.Protocol;

import javax.net.ssl.*;
import java.io.*;
import java.net.InetAddress;
import java.nio.file.*;

public class FileReceiver implements Runnable {

    public void cancle() {
        SSLSocket socket = activeSocket;
        if (socket == null) return;
        isCancelled = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    public interface Listener {
        void onStatus(String message);
        boolean confirmFile(Protocol.FileInfo fileInfo) throws Exception;
        void onPaired(String phoneIp);
        void onProgress(int percent);
    }

    private final Pairing pairing;
    private final Listener listener;
    private final SaveLocation saveLocation;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;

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
                try (SSLSocket sender = (SSLSocket) server.accept()) {
                    isCancelled = false;
                    activeSocket = sender;
                    handle(sender);
                } catch (Exception e) {
                    listener.onStatus(isCancelled ? "Dibatalkan" : ErrorMessages.from(e));
                } finally {
                    activeSocket = null;
                }
            }
        } catch (Exception e) {
            listener.onStatus(ErrorMessages.from(e));
        }
    }

    private void handle(SSLSocket sender) throws Exception {
        sender.setSoTimeout(120_000);
        String fingerprint = Pairing.fingerprintOf(sender.getSession().getPeerCertificates()[0]);
        DataInputStream input = new DataInputStream(new BufferedInputStream(sender.getInputStream()));
        DataOutputStream output = new DataOutputStream(sender.getOutputStream());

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
                output.writeUTF(InetAddress.getLocalHost().getHostAddress());
                listener.onPaired(phoneIp);
            }
            return;
        }
        input.reset();

        if (!pairing.isPaired(fingerprint)) {
            throw new ErrorMessages.UserError("Perangkat tak dikenal mencoba mengirim, sudah ditolak.");
        }
        pairing.updateAddress(fingerprint, sender.getInetAddress().getHostAddress());

        Protocol.FileInfo fileInfo = Protocol.readFileInfo(input);
        boolean isAccepted = listener.confirmFile(fileInfo);
        Path downloadFolder = isAccepted ? saveLocation.folderFor(fileInfo.fileName()) : null;
        output.writeBoolean(isAccepted);
        if (!isAccepted) {
            listener.onStatus("Ditolak");
            return;
        }
        Path savedFile;
        try {
            savedFile = Protocol.receiveFileContent(input, downloadFolder, fileInfo, listener::onProgress);
        } finally {
            listener.onProgress(-1);
        }
        output.writeBoolean(true);
        listener.onStatus("Tersimpan: " + savedFile);
    }
}