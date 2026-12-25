package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;

import javax.net.ssl.SSLSocket;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.function.Consumer;

public class FileSender {
    private final Pairing pairing;
    private final Consumer<String> status;

    public FileSender(Pairing pairing, Consumer<String> status) {
        this.pairing = pairing;
        this.status = status;
    }

    public void send(String phoneIp, Path file) {
        try (SSLSocket socket = pairing.createSocket()) {
            socket.connect(new InetSocketAddress(phoneIp, 5050), 5_000);
            socket.setSoTimeout(10_000);
            socket.startHandshake();
            socket.setSoTimeout(0);
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            DataInputStream input = new DataInputStream(socket.getInputStream());

            status.accept("Menunggu persetujuan HP...");
            Protocol.sendFileInfo(file, output);
            if (!input.readBoolean()) {
                status.accept("Ditolak HP");
                return;
            }
            Protocol.sendFileContent(file, output);
            if (input.readBoolean()) status.accept("Terkirim");
        } catch (Exception e) {
            status.accept("Gagal mengirim: " + e);
        }
    }
}
