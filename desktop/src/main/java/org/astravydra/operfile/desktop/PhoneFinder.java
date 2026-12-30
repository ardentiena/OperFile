package org.astravydra.operfile.desktop;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class PhoneFinder {
    public static Map<String, String> find() throws IOException {
        Map<String, String> phones = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket(5051)) {
            socket.setSoTimeout(1000);
            long stopTime = System.currentTimeMillis() + 6000;

            while (System.currentTimeMillis() < stopTime) {
                DatagramPacket packet = new DatagramPacket(new byte[512], 512);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException noMessageYet) {
                    continue;
                }
                String[] parts = new String(packet.getData(), 0, packet.getLength(),
                        StandardCharsets.UTF_8).split("\\|");
                if (parts.length == 3 && parts[0].equals("OPERFILE_PHONE")) {
                    String ip = packet.getAddress().getHostAddress();
                    phones.put(parts[1] + " (" + ip + ")", ip);
                }
            }
        }
        return phones;
    }
}
