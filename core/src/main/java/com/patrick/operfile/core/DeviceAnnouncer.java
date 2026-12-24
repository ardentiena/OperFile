package com.patrick.operfile.core;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;

public class DeviceAnnouncer {
    public static void main(String[] args) throws IOException,  InterruptedException {
        String deviceName = "Main Computer";
        String announcement = "FILETRANSFER|" +  deviceName + "|5050";
        byte[] announcementBytes = announcement.getBytes(StandardCharsets.UTF_8);

        try(DatagramSocket announcerSocket = new DatagramSocket()) {
            announcerSocket.setBroadcast(true);
            DatagramPacket announcementPacket = new DatagramPacket(
                    announcementBytes,
                    announcementBytes.length,
                    InetAddress.getByName("255.255.255.255"), 5051);

            while (true) {
                announcerSocket.send(announcementPacket);
                Thread.sleep(2000);
            }
        }
    }
}
