package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Announcer;
import com.patrick.operfile.core.Protocol;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public class OperFileApplication extends Application {
    private final Label statusLabel = new Label("Menyiapkan...");
    private final TextField phoneIpField = new TextField();

    @Override
    public void start(Stage stage) {
        phoneIpField.setPromptText("IP HP");

        Button sendButton = new Button("Pilih & Kirim File");
        sendButton.setOnAction(event -> {
            String phoneIp = phoneIpField.getText().trim();
            if (phoneIp.isEmpty()) {
                statusLabel.setText("Isi IP HP dulu");
                return;
            }
            File chosenFile = new FileChooser().showOpenDialog(stage);
            if (chosenFile != null) {
                startBackground(() -> sendFile(phoneIp, chosenFile.toPath()));
            }
        });

        Button findButton = new Button("Cari HP");
        findButton.setOnAction(event -> {
            findButton.setDisable(true);
            showStatus("Mencari HP...");
            startBackground(() -> {
                Map<String, String> phones = findPhones();
                Platform.runLater(() -> {
                    findButton.setDisable(false);
                    choosePhone(phones);
                });
            });
        });

        VBox layout = new VBox(10, statusLabel, findButton, phoneIpField, sendButton);
        layout.setPadding(new Insets(20));
        stage.setScene(new Scene(layout, 420, 200));
        stage.setTitle("OperFile");
        stage.show();

        startBackground(this::runReceiver);
    }

    private Map<String, String> findPhones() {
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
        } catch (IOException e) {
            System.out.println("Pencarian gagal: " + e);
        }
        return phones;
    }

    private void choosePhone(Map<String, String> phones) {
        if (phones.isEmpty()) {
            statusLabel.setText("HP tidak ditemukan");
            return;
        }
        List<String> labels = new ArrayList<>(phones.keySet());
        ChoiceDialog<String> dialog = new ChoiceDialog<>(labels.get(0), labels);
        dialog.setHeaderText("Pilih HP");
        dialog.showAndWait().ifPresent(label -> {
            phoneIpField.setText(phones.get(label));
            statusLabel.setText("Dipilih: " + label);
        });
    }

    private void startBackground(Runnable task) {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        thread.start();
    }

    private void showStatus(String message) {
        Platform.runLater(() -> statusLabel.setText(message));
    }

    private void runReceiver() {
        try (ServerSocket serverSocket = new ServerSocket(5050)) {
            Path downloadFolder = Files.createDirectories(
                    Paths.get(System.getProperty("user.home"), "Downloads", "OperFile"));
            startBackground(new Announcer());
            showStatus("Siap menerima file");

            while (true) {
                try (Socket senderSocket = serverSocket.accept()) {
                    senderSocket.setSoTimeout(30_000);
                    DataInputStream networkInput = new DataInputStream(senderSocket.getInputStream());
                    DataOutputStream networkOutput = new DataOutputStream(senderSocket.getOutputStream());

                    Protocol.FileInfo fileInfo = Protocol.readFileInfo(networkInput);
                    boolean isAccepted = askUser(fileInfo);
                    networkOutput.writeBoolean(isAccepted);

                    if (isAccepted) {
                        Path savedFile = Protocol.receiveFileContent(networkInput, downloadFolder, fileInfo);
                        networkOutput.writeBoolean(true);
                        showStatus("Tersimpan: " + savedFile);
                    } else {
                        showStatus("Ditolak");
                    }
                } catch (Exception e) {
                    showStatus("Gagal menerima: " + e);
                }
            }
        } catch (IOException e) {
            showStatus("Tidak bisa memulai: " + e);
        }
    }

    private boolean askUser(Protocol.FileInfo fileInfo) throws Exception {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        Platform.runLater(() -> {
            Alert dialog = new Alert(Alert.AlertType.CONFIRMATION,
                    "Terima " + fileInfo.fileName() + " (" + fileInfo.sizeInBytes() + " byte)?",
                    ButtonType.YES, ButtonType.NO);
            answer.complete(dialog.showAndWait().orElse(ButtonType.NO) == ButtonType.YES);
        });
        return answer.get();
    }

    private void sendFile(String phoneIp, Path fileToSend) {
        try (Socket phoneSocket = new Socket()) {
            phoneSocket.connect(new InetSocketAddress(phoneIp, 5050), 5_000);
            DataOutputStream networkOutput = new DataOutputStream(phoneSocket.getOutputStream());
            DataInputStream networkInput = new DataInputStream(phoneSocket.getInputStream());

            showStatus("Menunggu persetujuan HP...");
            Protocol.sendFileInfo(fileToSend, networkOutput);
            if (!networkInput.readBoolean()) {
                showStatus("Ditolak HP");
                return;
            }
            Protocol.sendFileContent(fileToSend, networkOutput);
            if (networkInput.readBoolean()) showStatus("Terkirim");
        } catch (IOException e) {
            showStatus("Gagal mengirim: " + e);
        }
    }
}