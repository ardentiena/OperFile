package com.astravydra.operfile;

import android.os.Build;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

public class PhoneAnnouncer implements Runnable {
    private final ServerSocket receiverSocket;

    public PhoneAnnouncer(ServerSocket receiverSocket) {
        this.receiverSocket = receiverSocket;
    }

    @Override
    public void run() {
        byte[] bytes = ("OPERFILE_PHONE|" + Build.MODEL + "|5050").getBytes(StandardCharsets.UTF_8);

        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            while (!receiverSocket.isClosed()) {
                for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!network.isUp() || network.isLoopback()) continue;
                    for (InterfaceAddress address : network.getInterfaceAddresses()) {
                        if (address.getBroadcast() == null) continue;
                        try {
                            socket.send(new DatagramPacket(bytes, bytes.length, address.getBroadcast(), 5051));
                        } catch (Exception ignored) {
                            // lanjut ke jaringan lain
                        }
                    }
                }
                Thread.sleep(2000);
            }
        } catch (Exception e) {
            android.util.Log.w("OperFile", "Pengumuman berhenti", e);
        }
    }
}