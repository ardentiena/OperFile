package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javafx.stage.DirectoryChooser;
import javafx.util.Duration;
import javax.net.ssl.SSLSocket;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.Region;

public class OperFileApplication extends Application implements FileReceiver.Listener {
    private final Label statusLabel = new Label("Menyiapkan...");
    private final TextField phoneIpField = new TextField();
    private final Pairing pairing = new Pairing();
    private final SaveLocation saveLocation = new SaveLocation();
    private final ListView<DeviceStore.Device> deviceList = new ListView<>();
    private final ProgressBar progressBar = new ProgressBar(0);
    private final FileSender sender = new FileSender(pairing, this::onStatus, this::onProgress);
    private Alert qrDialog;
    private Timeline progressAnimation;
    private FileReceiver fileReceiver;
    private volatile SSLSocket activeSocket;
    private volatile boolean isCancelled;

    @Override
    public void start(Stage stage) {
        phoneIpField.setPromptText("IP HP");

        Button sendButton = new Button("Kirim File");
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
                setText(empty || device == null ? null : device.name());
            }
        });
        deviceList.setOnMouseClicked(event -> {
            DeviceStore.Device device = deviceList.getSelectionModel().getSelectedItem();
            if (device != null) phoneIpField.setText(device.lastAddress());
        });

        Button renameButton = new Button("Ubah Nama");
        renameButton.setOnAction(event -> renameSelectedDevice());

        Button removeButton = new Button("Hapus Perangkat");
        removeButton.setOnAction(event -> removeSelectedDevice());
        refreshDevices();

        phoneIpField.setPromptText("IP manual (opsional)");
        TitledPane advanced = new TitledPane("Lanjutan", phoneIpField);
        advanced.setExpanded(false);

        progressBar.setVisible(false);
        progressBar.setMaxWidth(Double.MAX_VALUE);

        Button cancelButton = new Button("Batal");
        cancelButton.visibleProperty().bind(progressBar.visibleProperty());
        cancelButton.setOnAction(event -> startBackground(() -> {
            sender.cancel();
            if (fileReceiver != null) fileReceiver.cancel();
        }));

        statusLabel.setWrapText(true);

        VBox layout = new VBox(10, statusLabel, progressBar, cancelButton, deviceList, sendButton, renameButton, removeButton,
                qrButton, folderLabel, folderButton, advanced);
        enableDragAndDrop(layout);
        layout.setPadding(new Insets(20));
        stage.setScene(new Scene(layout, 420, 590));
        stage.setTitle("OperFile");
        stage.show();

        fileReceiver = new FileReceiver(pairing, saveLocation, this);
        startBackground(fileReceiver);
    }

    private void renameSelectedDevice() {
        DeviceStore.Device device = deviceList.getSelectionModel().getSelectedItem();
        if (device == null) {
            statusLabel.setText("Pilih perangkat dulu");
            return;
        }
        TextInputDialog dialog = new TextInputDialog(device.name());
        dialog.setHeaderText("Nama baru");
        dialog.showAndWait().ifPresent(input -> {
            String newName = input.trim();
            if (newName.isEmpty()) {
                statusLabel.setText("Nama tidak boleh kosong");
                return;
            }
            try {
                pairing.rename(device.fingerprint(), newName);
                refreshDevices();
            } catch (IOException e) {
                statusLabel.setText(ErrorMessages.from(e));
            }
        });
    }

    private void refreshDevices() {
        try {
            deviceList.getItems().setAll(pairing.devices());
        } catch (IOException e) {
            statusLabel.setText(ErrorMessages.from(e));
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
            statusLabel.setText(ErrorMessages.from(e));
        }
    }

    @Override
    public void onProgress(int percent) {
        Platform.runLater(() -> {
            if (progressAnimation != null) progressAnimation.stop();
            progressBar.setVisible(percent != -1);

            double target = percent == -2 ? ProgressBar.INDETERMINATE_PROGRESS
                    : Math.pow(Math.max(percent, 0) / 100.0, 1.5);
            if (percent < 0 || target < progressBar.getProgress()) {
                progressBar.setProgress(target);
                return;
            }
            progressAnimation = new Timeline(new KeyFrame(Duration.millis(200),
                    new KeyValue(progressBar.progressProperty(), target)));
            progressAnimation.play();
        });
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
        chooseDevice().ifPresent(device -> {
            List<File> chosenFiles = new FileChooser().showOpenMultipleDialog(stage);
            if (chosenFiles != null) send(device, chosenFiles);
        });
    }

    private Optional<DeviceStore.Device> chooseDevice() {
        Map<String, DeviceStore.Device> choices = new LinkedHashMap<>();
        try {
            for (DeviceStore.Device device : pairing.devices()) {
                String label = device.name();
                if (choices.containsKey(label)) {
                    label += " [" + device.fingerprint().substring(0, 6) + "]";
                }
                choices.put(label, device);
            }
        } catch (IOException e) {
            statusLabel.setText(ErrorMessages.from(e));
            return Optional.empty();
        }
        if (choices.isEmpty()) {
            statusLabel.setText("Belum ada perangkat. Pairing dulu.");
            return Optional.empty();
        }
        ChoiceDialog<String> dialog = new ChoiceDialog<>(
                choices.keySet().iterator().next(), choices.keySet());
        dialog.setHeaderText("Kirim ke");
        return dialog.showAndWait().map(choices::get);
    }

    private void send(DeviceStore.Device device, List<File> files) {
        String manualIp = phoneIpField.getText().trim();
        List<java.nio.file.Path> paths = files.stream().map(File::toPath).toList();
        startBackground(() -> sender.send(device, manualIp, paths));
    }

    private void enableDragAndDrop(Region area) {
        area.setOnDragOver(event -> {
            if (event.getDragboard().hasFiles()) event.acceptTransferModes(TransferMode.COPY);
            event.consume();
        });
        area.setOnDragEntered(event -> {
            if (event.getDragboard().hasFiles()) {
                area.setStyle("-fx-border-color: #0096c9; -fx-border-width: 3; -fx-border-style: dashed;");
            }
        });
        area.setOnDragExited(event -> area.setStyle(""));
        area.setOnDragDropped(event -> {
            boolean hasFiles = event.getDragboard().hasFiles();
            if (hasFiles) {
                List<File> files = List.copyOf(event.getDragboard().getFiles());
                Platform.runLater(() -> sendDropped(files));
            }
            event.setDropCompleted(hasFiles);
            event.consume();
        });
    }

    private void sendDropped(List<File> files) {
        if (files.isEmpty() || !files.stream().allMatch(File::isFile)) {
            statusLabel.setText("Tarik file saja, bukan folder");
            return;
        }
        chooseDevice().ifPresent(device -> send(device, files));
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
            Label hint = new Label("Menunggu HP... biarkan jendela ini terbuka");
            ProgressIndicator spinner = new ProgressIndicator();
            VBox content = new VBox(10, new ImageView(image), spinner, hint);
            content.setAlignment(Pos.CENTER);
            qrDialog.getDialogPane().setContent(content);
            qrDialog.showAndWait();
        } catch (Exception e) {
            statusLabel.setText(ErrorMessages.from(e));
        } finally {
            qrDialog = null;
            pairing.cancelToken();
        }
    }
}