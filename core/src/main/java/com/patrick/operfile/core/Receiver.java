package com.patrick.operfile.core;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.Scanner;

public class Receiver {
    public static void main(String[] args) throws IOException {
        Path downloadFolder = Files.createDirectories(Paths.get("received"));
        Scanner keyboard = new Scanner(System.in);

        try (ServerSocket serverSocket = new ServerSocket(5050)) {
            System.out.println("Waiting on port 5050");
            Thread announcerThread = new Thread(new Announcer());
            announcerThread.setDaemon(true);
            announcerThread.start();

            while (true) {
                try (Socket senderSocket = serverSocket.accept()) {
                    senderSocket.setSoTimeout(30_000);
                    DataInputStream networkInput = new DataInputStream(senderSocket.getInputStream());
                    DataOutputStream networkOutput = new DataOutputStream(senderSocket.getOutputStream());

                    Protocol.FileInfo fileInfo = Protocol.readFileInfo(networkInput);

                    System.out.println("Terima " + fileInfo.fileName()
                            + " (" + fileInfo.sizeInBytes() + " byte)? (y/n)");
                    boolean isAccepted = keyboard.nextLine().trim().equalsIgnoreCase("y");
                    networkOutput.writeBoolean(isAccepted);

                    if (isAccepted) {
                        Path savedFile = Protocol.receiveFileContent(networkInput, downloadFolder, fileInfo);
                        networkOutput.writeBoolean(true);
                        System.out.println("Saved " + savedFile);
                    } else {
                        System.out.println("Ditolak");
                    }
                } catch (Exception e) {
                    System.out.println("Transfer failed: " + e);
                }
            }
        }
    }
}