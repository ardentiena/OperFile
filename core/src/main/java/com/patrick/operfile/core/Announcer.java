package com.patrick.operfile.core;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

public class Announcer implements Runnable {
    @Override
    public void run() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            String message = "OPERFILE|" + InetAddress.getLocalHost().getHostName() + "|5050";
            byte[] bytes = message.getBytes(StandardCharsets.UTF_8);

            while (true) {
                for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!network.isUp() || network.isLoopback()) continue;

                    for (InterfaceAddress address : network.getInterfaceAddresses()) {
                        InetAddress broadcast = address.getBroadcast();
                        if (broadcast == null) continue;
                        try {
                            socket.send(new DatagramPacket(bytes, bytes.length, broadcast, 5051));
                        } catch (Exception ignored) {
                            // jaringan ini gagal, lanjut ke yang lain
                        }
                    }
                }
                Thread.sleep(2000);
            }
        } catch (Exception e) {
            System.out.println("Discovery berhenti: " + e);
        }
    }
}