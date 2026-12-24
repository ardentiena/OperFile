package com.patrick.operfile.core;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class DeviceFinder {
    static void main(String[] args) throws IOException {
        final int MAX_ANNOUNCEMENT_SIZE = 512; // in bytes
        Map<String, String> foundDevices = new HashMap<>();
        long stopTime = System.currentTimeMillis() + 6000;

        try(DatagramSocket finderSocket = new DatagramSocket(5051)) {
            finderSocket.setSoTimeout(1000);

            while (System.currentTimeMillis() < stopTime) {
                DatagramPacket receivedPacket = new DatagramPacket(new byte[MAX_ANNOUNCEMENT_SIZE], MAX_ANNOUNCEMENT_SIZE);

                try{
                    finderSocket.receive(receivedPacket);
                } catch (SocketTimeoutException e) {
                    continue;
                }

                String message = new String(receivedPacket.getData(), 0, receivedPacket.getLength(), StandardCharsets.UTF_8);
                String[] messageParts = message.split("\\|");

                if (messageParts.length == 3 && messageParts[0].equals("FILETRANSFER")) {
                    String deviceAddress = receivedPacket.getAddress().getHostAddress();
                    foundDevices.put(deviceAddress, messageParts[1]);
                }
            }
        }
        System.out.println("Found: " + foundDevices);
    }
}
