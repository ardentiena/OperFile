package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javafx.stage.DirectoryChooser;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.Region;
import javafx.util.Duration;

public class OperFileApplication extends Application implements FileReceiver.Listener {
    private final Label statusLabel = new Label("Menyiapkan...");
    private final TextField phoneIpField = new TextField();
    private final Pairing pairing = new Pairing();
    private final SaveLocation saveLocation = new SaveLocation();
    private final ListView<DeviceStore.Device> deviceList = new ListView<>();
    private final TransferProgress sendProgress = new TransferProgress("↑ Mengirim", "Terkirim", this::cancelSend);
    private final TransferProgress receiveProgress = new TransferProgress("↓ Menerima", "Diterima", this::cancelReceive);
    private final FileSender sender = new FileSender(pairing, this::onStatus, sendProgress::show, sendProgress::startFile,
            summary -> sendProgress.showDone(summary, null, null));
    private Alert qrDialog;
    private FileReceiver fileReceiver;

    @Override
    public void start(Stage stage) {
        phoneIpField.setPromptText("IP HP");

        Button fileSendButton = new Button("Kirim File");
        fileSendButton.setOnAction(event -> chooseAndSend(stage));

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

        Button folderSendButton = new Button("Kirim Folder");
        folderSendButton.setOnAction(event -> chooseDevice().ifPresent(device -> {
            File folder = new DirectoryChooser().showDialog(stage);
            if (folder != null) send(device, List.of(folder));
        }));

        deviceList.setPrefHeight(110);
        deviceList.setPlaceholder(new Label("Belum ada perangkat"));
        deviceList.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(DeviceStore.Device device, boolean empty) {
                super.updateItem(device, empty);
                if (empty || device == null) {
                    setGraphic(null);
                    return;
                }
                Region space = new Region();
                HBox.setHgrow(space, Priority.ALWAYS);
                Button detail = new Button("Detail");
                detail.setOnAction(event -> showDeviceDetail(device));
                setGraphic(new HBox(8, new Label(device.name()), space, detail));
            }
        });
        deviceList.setOnMouseClicked(event -> {
            DeviceStore.Device device = deviceList.getSelectionModel().getSelectedItem();
            if (device != null) phoneIpField.setText(device.lastAddress());
        });

        refreshDevices();

        phoneIpField.setPromptText("IP manual (opsional)");
        TitledPane advanced = new TitledPane("Lanjutan", phoneIpField);
        advanced.setExpanded(false);
        statusLabel.setWrapText(true);

        VBox layout = new VBox(10, statusLabel, sendProgress, receiveProgress, deviceList, fileSendButton, folderSendButton,
                qrButton, folderLabel, folderButton, advanced);
        enableDragAndDrop(layout);
        layout.setPadding(new Insets(20));
        stage.setScene(new Scene(scrollable(layout), 420, 590));
        stage.setTitle("OperFile");
        stage.show();

        fileReceiver = new FileReceiver(pairing, saveLocation, this);
        startBackground(fileReceiver);
    }

    private void showDeviceDetail(DeviceStore.Device device) {
        ButtonType rename = new ButtonType("Ubah Nama");
        ButtonType remove = new ButtonType("Hapus");
        Alert dialog = new Alert(Alert.AlertType.NONE, "IP terakhir: " + device.lastAddress()
                + "\nID: " + device.fingerprint().substring(0, 6), rename, remove, ButtonType.CLOSE);
        dialog.setHeaderText(device.name());
        deviceList.getSelectionModel().select(device);
        dialog.showAndWait().ifPresent(choice -> {
            if (choice == rename) renameSelectedDevice();
            else if (choice == remove) removeSelectedDevice();
        });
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
        receiveProgress.show(percent);
    }

    private void cancelSend() {
        sender.cancel();
    }

    private void cancelReceive() {
        if (fileReceiver != null) fileReceiver.cancel();
    }

    @Override
    public void onStatus(String message) {
        Platform.runLater(() -> statusLabel.setText(message));
    }

    @Override
    public void onFileStarted(String name, long size) {
        receiveProgress.startFile(name, size);
    }

    @Override
    public void onReceived(java.nio.file.Path single, java.nio.file.Path location, String summary) {
        Runnable open = single == null || isProgram(single) ? null : () -> explorer(single.toString());
        Runnable show = Files.isDirectory(location)
                ? () -> explorer(location.toString())
                : () -> explorer("/select,", location.toString());
        receiveProgress.showDone(summary, open, show);
    }

    private static boolean isProgram(java.nio.file.Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.matches(".*\\.(exe|msi|bat|cmd|com|scr|pif|ps1|vbs|vbe|js|jse|wsf|hta|jar|lnk|reg|msc|cpl)");
    }

    private void explorer(String... arguments) {
        List<String> command = new ArrayList<>(List.of("explorer.exe"));
        command.addAll(List.of(arguments));
        try {
            new ProcessBuilder(command).start();
        } catch (IOException e) {
            onStatus("Tidak bisa membuka");
        }
    }

    private static ScrollPane scrollable(VBox content) {
        ScrollPane pane = new ScrollPane(content);
        pane.setFitToWidth(true);
        pane.setFitToHeight(true);
        return pane;
    }

    @Override
    public boolean confirmFile(Protocol.FileInfo summary, List<Protocol.FileInfo> files)
            throws Exception {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        Platform.runLater(() -> {
            Alert dialog = new Alert(Alert.AlertType.CONFIRMATION,
                    "Terima " + summary.fileName() + " ("
                            + Protocol.formatSize(summary.sizeInBytes()) + ")?",
                    ButtonType.YES, ButtonType.NO);
            if (files.size() > 1) {
                ListView<String> list = new ListView<>();
                for (Protocol.FileInfo file : files) {
                    list.getItems().add(file.fileName() + " (" + Protocol.formatSize(file.sizeInBytes()) + ")");
                }
                list.setPrefSize(450, 250);
                dialog.getDialogPane().setExpandableContent(list);
            }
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
        if (files.isEmpty()) return;
        chooseDevice().ifPresent(device -> send(device, files));
    }

    private void showPairingQr() {
        boolean[] renewRequested = {false};
        PauseTransition expiry = new PauseTransition(
                Duration.millis(Pairing.TOKEN_LIFETIME.toMillis()));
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
            expiry.setOnFinished(event -> {
                pairing.cancelToken();
                Button renew = new Button("Buat QR baru");
                renew.setOnAction(click -> {
                    renewRequested[0] = true;
                    qrDialog.close();
                });
                content.getChildren().setAll(new Label("QR sudah kedaluwarsa"), renew);
            });
            expiry.play();
            qrDialog.showAndWait();
        } catch (Exception e) {
            statusLabel.setText(ErrorMessages.from(e));
        } finally {
            expiry.stop();
            qrDialog = null;
            pairing.cancelToken();
        }
        if (renewRequested[0]) showPairingQr();
    }
}