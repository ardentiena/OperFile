package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.SVGPath;
import javafx.scene.layout.BorderPane;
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

    private static final String PHONE = "M7,2h10v20H7zM9,5v12h6V5z";
    private static final String FILE = "M6,2h8l6,6v14H6zM13,3.5V9h5.5z";
    private static final String FOLDER = "M3,5h6l2,2h10v12H3z";
    private static final String UPLOAD = "M12,3l6,6h-4v7h-4V9H6zM5,18h14v3H5z";
    private static final String QR = "M3,3h8v8H3zM5,5v4h4V5zM13,3h8v8h-8zM15,5v4h4V5zM3,13h8v8H3zM5,15v4h4v-4zM13,13h3v3h-3zM18,18h3v3h-3zM18,13h3v3h-3zM13,18h3v3h-3z";
    private static final String CHECK = "M9,16.2L4.8,12L3.4,13.4L9,19L21,7L19.6,5.6z";
    private static final String ALERT = "M12,2L1,21h22zM11,9h2v6h-2zM11,17h2v2h-2z";

    private final Label statusHint = styled(new Label(), "muted");
    private final HBox statusCard = new HBox(14);
    private final StackPane statusIcon = icon(CHECK);

    private static SVGPath glyph(String path) {
        SVGPath shape = new SVGPath();
        shape.setContent(path);
        shape.setFillRule(FillRule.EVEN_ODD);
        shape.getStyleClass().add("glyph");
        return shape;
    }

    private static StackPane icon(String path) {
        StackPane box = new StackPane(glyph(path));
        box.getStyleClass().add("icon-box");
        box.setMaxSize(StackPane.USE_PREF_SIZE, StackPane.USE_PREF_SIZE);
        return box;
    }

    private static Label styled(Label label, String style) {
        label.getStyleClass().add(style);
        label.setWrapText(true);
        return label;
    }

    private static Region spacer() {
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        return space;
    }

    private void styleStatus(String message) {
        String text = message.toLowerCase(Locale.ROOT);
        boolean isWarning = List.of("tidak cukup", "belum", "dibatalkan", "sedang pairing", "maksimal",
                "folder kosong").stream().anyMatch(text::contains);
        boolean isError = !isWarning && List.of("tidak bisa", "tidak merespons", "gagal", "ditolak",
                "terputus", "terhenti", "kesalahan", "versi aplikasi", "saling mengenal",
                "tidak didukung").stream().anyMatch(text::contains);
        String state = isError ? "error" : isWarning ? "warning" : "ok";
        statusCard.getStyleClass().removeAll("ok", "warning", "error");
        statusCard.getStyleClass().add(state);
        ((SVGPath) statusIcon.getChildren().get(0)).setContent(state.equals("ok") ? CHECK : ALERT);
        statusHint.setText(isError ? "Pastikan HP dan laptop ada di Wi-Fi yang sama"
                : isWarning ? "Periksa lalu coba lagi" : "Laptop siap mengirim dan menerima file");
    }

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
                folderLabel.setText(chosenFolder.toString());
            }
        });

        Button folderSendButton = new Button("Kirim Folder");
        folderSendButton.setOnAction(event -> chooseDevice().ifPresent(device -> {
            File folder = new DirectoryChooser().showDialog(stage);
            if (folder != null) send(device, List.of(folder));
        }));

        VBox.setVgrow(deviceList, Priority.ALWAYS);
        VBox emptyState = new VBox(10, icon(PHONE), styled(new Label("Belum ada perangkat"), "heading"),
                styled(new Label("Pindai kode QR sekali saja dari HP untuk menghubungkan."), "muted"));
        emptyState.setAlignment(Pos.CENTER);
        emptyState.setPadding(new Insets(16));
        deviceList.setPlaceholder(emptyState);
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
                HBox row = new HBox(12, icon(PHONE), styled(new Label(device.name()), "heading"), space, detail);
                row.setAlignment(Pos.CENTER_LEFT);
                row.getStyleClass().add("device");
                setGraphic(row);
            }
        });

        refreshDevices();

        phoneIpField.setPromptText("IP manual (opsional)");
        TitledPane advanced = new TitledPane("Lanjutan", phoneIpField);
        advanced.setExpanded(false);
        statusLabel.setWrapText(true);

        Label devicesTitle = styled(new Label("PERANGKAT TERHUBUNG"), "section");
        Label badge = styled(new Label(), "badge");
        badge.textProperty().bind(Bindings.createStringBinding(
                () -> deviceList.getItems().size() + " HP", deviceList.getItems()));
        HBox devicesHeader = new HBox(devicesTitle, spacer(), badge);
        devicesHeader.setAlignment(Pos.CENTER_LEFT);
        qrButton.setMaxWidth(Double.MAX_VALUE);
        qrButton.getStyleClass().add("primary");
        qrButton.setGraphic(glyph(QR));
        Label wifiHint = styled(new Label("HP dan laptop harus di Wi-Fi yang sama"), "muted");
        VBox sidebar = new VBox(12, devicesHeader, deviceList, qrButton, wifiHint);
        sidebar.setAlignment(Pos.TOP_CENTER);
        sidebar.getStyleClass().add("sidebar");
        sidebar.setPrefWidth(300);
        sidebar.setMinWidth(260);

        statusLabel.getStyleClass().add("heading");
        VBox statusText = new VBox(2, statusLabel, statusHint);
        HBox.setHgrow(statusText, Priority.ALWAYS);
        statusCard.getChildren().setAll(statusIcon, statusText);
        statusCard.setAlignment(Pos.CENTER_LEFT);
        statusCard.getStyleClass().add("card");
        styleStatus(statusLabel.getText());
        statusLabel.textProperty().addListener((observed, old, message) -> styleStatus(message));

        fileSendButton.getStyleClass().addAll("primary", "big");
        fileSendButton.setGraphic(glyph(FILE));
        folderSendButton.getStyleClass().addAll("outlined", "big");
        folderSendButton.setGraphic(glyph(FOLDER));
        for (Button button : List.of(fileSendButton, folderSendButton)) {
            button.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(button, Priority.ALWAYS);
        }
        HBox sendButtons = new HBox(12, fileSendButton, folderSendButton);

        VBox dropZone = new VBox(8, icon(UPLOAD),
                styled(new Label("Tarik dan lepas file atau folder ke sini"), "heading"),
                styled(new Label("Foto, video besar, dokumen, atau satu folder utuh"), "muted"));
        dropZone.setAlignment(Pos.CENTER);
        dropZone.getStyleClass().add("dropzone");

        folderLabel.setText(saveLocation.root().toString());
        folderLabel.getStyleClass().add("mono");
        VBox saveText = new VBox(2, styled(new Label("Lokasi simpan file masuk"), "muted"), folderLabel);
        HBox saveRow = new HBox(12, icon(FOLDER), saveText, spacer(), folderButton);
        saveRow.setAlignment(Pos.CENTER_LEFT);
        saveRow.getStyleClass().add("card");

        for (TransferProgress card : List.of(sendProgress, receiveProgress)) {
            card.setPrefWidth(0);
            card.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(card, Priority.ALWAYS);
        }
        HBox transfers = new HBox(12, sendProgress, receiveProgress);

        VBox content = new VBox(12, statusCard, sendButtons, dropZone, saveRow, advanced, transfers);
        content.setPadding(new Insets(20));
        BorderPane root = new BorderPane(scrollable(content));
        root.setLeft(sidebar);
        enableDragAndDrop(root, dropZone);

        Scene scene = new Scene(root, 980, 700);
        scene.getStylesheets().add(getClass().getResource("/operfile.css").toExternalForm());
        stage.setScene(scene);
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

    private void enableDragAndDrop(Region area, Region highlight) {
        area.setOnDragOver(event -> {
            if (event.getDragboard().hasFiles()) event.acceptTransferModes(TransferMode.COPY);
            event.consume();
        });
        area.setOnDragEntered(event -> {
            if (event.getDragboard().hasFiles()) {
                highlight.getStyleClass().add("dropzone-active");
            }
        });
        area.setOnDragExited(event -> highlight.getStyleClass().remove("dropzone-active"));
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