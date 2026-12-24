package com.patrick.operfile.core;

import java.io.*;
import java.net.*;
import java.nio.file.*;

public class Sender {
    public static void main(String[] args) throws IOException {
        Path fileToSend = Paths.get(args[1]);

        try (Socket receiverSocket = new Socket(args[0], 5050)) {
            DataOutputStream networkOutput = new DataOutputStream(receiverSocket.getOutputStream());
            DataInputStream networkInput = new DataInputStream(receiverSocket.getInputStream());

            Protocol.sendFileInfo(fileToSend, networkOutput);

            if (!networkInput.readBoolean()) {
                System.out.println("Ditolak oleh penerima");
                return;
            }

            Protocol.sendFileContent(fileToSend, networkOutput);
            if (networkInput.readBoolean()) System.out.println("Delivered");
        }
    }
}