package com.astravydra.operfile;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class LaptopFinder {
    private final Context context;

    public LaptopFinder(Context context) {
        this.context = context.getApplicationContext();
    }

    public Map<String, String> find() throws IOException {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wifi.createMulticastLock("operfile");
        lock.acquire();

        Map<String, String> laptops = new LinkedHashMap<>();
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
                if (parts.length == 3 && parts[0].equals("OPERFILE")) {
                    laptops.put(packet.getAddress().getHostAddress(), parts[1]);
                }
            }
        } finally {
            lock.release();
        }
        return laptops;
    }
}