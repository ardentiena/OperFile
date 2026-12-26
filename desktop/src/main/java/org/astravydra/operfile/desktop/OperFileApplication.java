package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javafx.stage.DirectoryChooser;

public class OperFileApplication extends Application implements FileReceiver.Listener {
    private final Label statusLabel = new Label("Menyiapkan...");
    private final TextField phoneIpField = new TextField();
    private final Pairing pairing = new Pairing();
    private final FileSender sender = new FileSender(pairing, this::onStatus);
    private final SaveLocation saveLocation = new SaveLocation();
    private final ListView<DeviceStore.Device> deviceList = new ListView<>();
    private Alert qrDialog;

    @Override
    public void start(Stage stage) {
        phoneIpField.setPromptText("IP HP");

        Button findButton = new Button("Cari HP");
        findButton.setOnAction(event -> findPhones(findButton));

        Button sendButton = new Button("Pilih & Kirim File");
        sendButton.setOnAction(event -> chooseAndSend(stage));

        Button qrButton = new Button("Tampilkan QR Pairing");
        qrButton.setOnAction(event -> showPairingQr());

        Label folderLabel = new Label("Simpan ke: " + saveLocation.root());
        folderLabel.setWrapText(true);

        Button folderButton = new Button("Ganti Folder");
        folderButton.setOnAction(event -> {
            File chosenFolder = new DirectoryChooser().showDialog(stage);
            if (chosenFolder != null) {
                saveLocation.change(chosenFolder.toPath());
                folderLabel.setText("Simpan ke: " + chosenFolder);
            }
        });

        deviceList.setPrefHeight(110);
        deviceList.setPlaceholder(new Label("Belum ada perangkat"));
        deviceList.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(DeviceStore.Device device, boolean empty) {
                super.updateItem(device, empty);
                setText(empty || device == null ? null
                        : device.name() + "  (" + device.fingerprint().substring(0, 6) + ")");
            }
        });
        deviceList.setOnMouseClicked(event -> {
            DeviceStore.Device device = deviceList.getSelectionModel().getSelectedItem();
            if (device != null) phoneIpField.setText(device.lastAddress());
        });

        Button removeButton = new Button("Hapus Perangkat");
        removeButton.setOnAction(event -> removeSelectedDevice());
        refreshDevices();

        VBox layout = new VBox(
                10,
                statusLabel,
                deviceList,
                removeButton,
                findButton,
                phoneIpField,
                sendButton,
                qrButton,
                folderLabel,
                folderButton
        );
        layout.setPadding(new Insets(20));
        stage.setScene(new Scene(layout, 420, 340));
        stage.setTitle("OperFile");
        stage.show();

        startBackground(new FileReceiver(pairing, saveLocation, this));
    }

    private void refreshDevices() {
        try {
            deviceList.getItems().setAll(pairing.devices());
        } catch (IOException e) {
            statusLabel.setText("Gagal membaca daftar: " + e);
        }
    }

    private void removeSelectedDevice() {
        DeviceStore.Device device = deviceList.getSelectionModel().getSelectedItem();
        if (device == null) {
            statusLabel.setText("Pilih perangkat dulu");
            return;
        }
        Alert dialog = new Alert(Alert.AlertType.CONFIRMATION,
                "Hapus " + device.name() + "?", ButtonType.YES, ButtonType.NO);
        if (dialog.showAndWait().orElse(ButtonType.NO) != ButtonType.YES) return;
        try {
            pairing.remove(device.fingerprint());
            phoneIpField.clear();
            refreshDevices();
        } catch (IOException e) {
            statusLabel.setText("Gagal menghapus: " + e);
        }
    }

    @Override
    public void onStatus(String message) {
        Platform.runLater(() -> statusLabel.setText(message));
    }

    @Override
    public boolean confirmFile(Protocol.FileInfo fileInfo) throws Exception {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        Platform.runLater(() -> {
            Alert dialog = new Alert(Alert.AlertType.CONFIRMATION,
                    "Terima " + fileInfo.fileName() + " (" + fileInfo.sizeInBytes() + " byte)?",
                    ButtonType.YES, ButtonType.NO);
            answer.complete(dialog.showAndWait().orElse(ButtonType.NO) == ButtonType.YES);
            refreshDevices();
        });
        return answer.get();
    }

    @Override
    public void onPaired(String phoneIp) {
        Platform.runLater(() -> {
            if (qrDialog != null) qrDialog.close();
            phoneIpField.setText(phoneIp);
            statusLabel.setText("Pairing berhasil, siap kirim ke HP");
            refreshDevices();
        });
    }

    private void startBackground(Runnable task) {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        thread.start();
    }

    private void chooseAndSend(Stage stage) {
        String phoneIp = phoneIpField.getText().trim();
        if (phoneIp.isEmpty()) {
            statusLabel.setText("Isi IP HP dulu");
            return;
        }
        File chosenFile = new FileChooser().showOpenDialog(stage);
        if (chosenFile != null) {
            startBackground(() -> sender.send(phoneIp, chosenFile.toPath()));
        }
    }

    private void findPhones(Button findButton) {
        findButton.setDisable(true);
        statusLabel.setText("Mencari HP...");
        startBackground(() -> {
            try {
                Map<String, String> phones = PhoneFinder.find();
                Platform.runLater(() -> choosePhone(phones));
            } catch (IOException e) {
                onStatus("Pencarian gagal: " + e);
            } finally {
                Platform.runLater(() -> findButton.setDisable(false));
            }
        });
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

    private void showPairingQr() {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(
                    pairing.newQrContent(), BarcodeFormat.QR_CODE, 320, 320);
            WritableImage image = new WritableImage(320, 320);
            for (int x = 0; x < 320; x++) {
                for (int y = 0; y < 320; y++) {
                    image.getPixelWriter().setColor(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            qrDialog = new Alert(Alert.AlertType.INFORMATION);
            qrDialog.setHeaderText("Scan dari aplikasi HP");
            qrDialog.setGraphic(null);
            qrDialog.getDialogPane().setContent(new ImageView(image));
            qrDialog.showAndWait();
        } catch (Exception e) {
            statusLabel.setText("Gagal membuat QR: " + e);
        } finally {
            qrDialog = null;
            pairing.cancelToken();
        }
    }
}