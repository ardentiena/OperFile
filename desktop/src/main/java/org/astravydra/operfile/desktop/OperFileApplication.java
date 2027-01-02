package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import javafx.animation.Timeline;
import javafx.animation.KeyFrame;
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
import javafx.scene.input.KeyCombination;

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
    private Dialog<ButtonType> qrDialog;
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
        String hint = text.contains("menjangkau") || text.contains("terputus")
                ? "Pastikan HP dan laptop ada di Wi-Fi yang sama"
                : isError || isWarning ? "Periksa lalu coba lagi" : "";
        statusHint.setText(hint);
        statusHint.setVisible(!hint.isEmpty());
        statusHint.setManaged(!hint.isEmpty());
    }

    @Override
    public void start(Stage stage) {
        phoneIpField.setPromptText("IP HP");

        Button fileSendButton = new Button("Kirim File");
        fileSendButton.setOnAction(event -> chooseAndSend(stage));

        Button qrButton = new Button("Hubungkan HP");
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
        emptyState.getChildren().forEach(node -> {
            if (node instanceof Label label) label.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        });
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
                detail.setAccessibleText("Detail " + device.name());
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
        Runnable rankQrButton = () -> {
            qrButton.getStyleClass().removeAll("primary", "outlined");
            qrButton.getStyleClass().add(deviceList.getItems().isEmpty() ? "primary" : "outlined");
        };
        rankQrButton.run();
        deviceList.getItems().addListener((javafx.beans.Observable observed) -> rankQrButton.run());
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
        statusText.setAlignment(Pos.CENTER_LEFT);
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

        VBox content = new VBox(12, statusCard, transfers, sendButtons, dropZone, saveRow, advanced);
        content.setPadding(new Insets(20));
        BorderPane root = new BorderPane(scrollable(content));
        root.setLeft(sidebar);
        enableDragAndDrop(root, dropZone);

        Scene scene = new Scene(root, 980, 700);
        scene.getStylesheets().add(getClass().getResource("/operfile.css").toExternalForm());
        stage.setScene(scene);
        scene.getAccelerators().put(KeyCombination.keyCombination("Shortcut+O"), fileSendButton::fire);
        scene.getAccelerators().put(KeyCombination.keyCombination("Shortcut+Shift+O"), folderSendButton::fire);
        fileSendButton.setTooltip(new Tooltip("Kirim file (Ctrl+O)"));
        folderSendButton.setTooltip(new Tooltip("Kirim folder (Ctrl+Shift+O)"));
        stage.setMinWidth(820);
        stage.setMinHeight(560);
        stage.setTitle("OperFile");
        stage.show();
        scene.getRoot().requestFocus();

        fileReceiver = new FileReceiver(pairing, saveLocation, this);
        startBackground(fileReceiver);
    }

    private void showDeviceDetail(DeviceStore.Device device) {
        ButtonType close = new ButtonType("Tutup", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType remove = new ButtonType("Hapus", ButtonBar.ButtonData.OTHER);
        ButtonType rename = new ButtonType("Ubah Nama", ButtonBar.ButtonData.OK_DONE);
        VBox body = new VBox(4, styled(new Label("IP terakhir"), "muted"),
                styled(new Label(device.lastAddress()), "mono"), styled(new Label("ID perangkat"), "muted"),
                styled(new Label(device.fingerprint().substring(0, 6)), "mono"));
        body.getStyleClass().add("panel");
        Dialog<ButtonType> dialog = styledDialog(device.name(), PHONE, body, close, remove, rename);
        paint(dialog, remove, "danger");
        paint(dialog, rename, "primary");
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
        TextField nameField = new TextField(device.name());
        ButtonType cancel = new ButtonType("Batal", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType save = new ButtonType("Simpan", ButtonBar.ButtonData.OK_DONE);
        Dialog<String> dialog = styledDialog("Ubah Nama Perangkat", null,
                new VBox(6, styled(new Label("Nama panggilan perangkat"), "muted"), nameField), cancel, save);
        paint(dialog, save, "primary");
        dialog.setResultConverter(type -> type == save ? nameField.getText() : null);
        Platform.runLater(nameField::requestFocus);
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
        ButtonType cancel = new ButtonType("Batal", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType remove = new ButtonType("Hapus Perangkat", ButtonBar.ButtonData.OK_DONE);
        Dialog<ButtonType> dialog = styledDialog("Hapus Perangkat?", TRASH, new VBox(styled(new Label(
                        device.name() + " akan dihapus. Anda perlu scan QR lagi untuk menyambungkan ulang."),
                "muted")), cancel, remove);
        paint(dialog, remove, "danger");
        makeSafeDefault(dialog, cancel, remove);
        if (dialog.showAndWait().orElse(cancel) != remove) return;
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
            VBox count = new VBox(2, styled(new Label("Jumlah item"), "muted"),
                    styled(new Label(files.size() + " file"), "heading"));
            VBox total = new VBox(2, styled(new Label("Total ukuran"), "muted"),
                    styled(new Label(Protocol.formatSize(summary.sizeInBytes())), "heading"));
            HBox stats = new HBox(count, spacer(), total);
            stats.getStyleClass().add("panel");
            VBox body = new VBox(12, styled(new Label(summary.fileName()), "heading"), stats);
            ButtonType reject = new ButtonType("Tolak", ButtonBar.ButtonData.CANCEL_CLOSE);
            ButtonType accept = new ButtonType("Terima", ButtonBar.ButtonData.OK_DONE);
            Dialog<ButtonType> dialog = styledDialog("Terima File Masuk?", DOWNLOAD, body, reject, accept);
            paint(dialog, accept, "primary");
            makeSafeDefault(dialog, reject, accept);
            if (files.size() > 1) {
                ListView<String> list = new ListView<>();
                for (Protocol.FileInfo file : files) {
                    list.getItems().add(file.fileName() + "   " + Protocol.formatSize(file.sizeInBytes()));
                }
                list.setPrefHeight(220);
                TitledPane details = new TitledPane("Lihat daftar file (" + files.size() + " item)", list);
                details.setExpanded(false);
                details.setAnimated(false);
                details.expandedProperty().addListener((observed, old, open) -> Platform.runLater(
                        () -> dialog.getDialogPane().getScene().getWindow().sizeToScene()));
                body.getChildren().add(details);
            }
            answer.complete(dialog.showAndWait().orElse(reject) == accept);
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
        List<DeviceStore.Device> devices;
        try {
            devices = List.copyOf(pairing.devices());
        } catch (IOException e) {
            statusLabel.setText(ErrorMessages.from(e));
            return Optional.empty();
        }
        if (devices.isEmpty()) {
            statusLabel.setText("Belum ada perangkat. Pairing dulu.");
            return Optional.empty();
        }
        VBox body = new VBox(8, styled(new Label("Pilih HP tujuan:"), "muted"));
        ButtonType cancel = new ButtonType("Batal", ButtonBar.ButtonData.CANCEL_CLOSE);
        Dialog<DeviceStore.Device> dialog = styledDialog("Pilih Perangkat Tujuan", null, body, cancel);
        dialog.setResultConverter(type -> null);
        for (DeviceStore.Device device : devices) {
            Label name = styled(new Label(device.name()), "heading");
            HBox row = new HBox(12, icon(PHONE), name, spacer(), styled(new Label("Kirim →"), "accent"));
            row.setAlignment(Pos.CENTER_LEFT);
            Button choice = new Button();
            choice.setGraphic(row);
            choice.getStyleClass().add("outlined");
            choice.setMaxWidth(Double.MAX_VALUE);
            row.setPrefWidth(380);
            choice.setOnAction(event -> {
                dialog.setResult(device);
                dialog.close();
            });
            body.getChildren().add(choice);
        }
        return dialog.showAndWait();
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

    private static final String DOWNLOAD = "M9,3h6v7h4l-7,7l-7,-7h4zM5,18h14v3H5z";
    private static final String TRASH = "M9,3h6l1,2h4v2H4V5h4zM6,9h12l-1,12H7z";
    private static final String CLOCK = "M12,2a10,10 0,1 0,0 20a10,10 0,1 0,0 -20zM11,6h2v5.6l4,2.4l-1,1.7l-5,-3z";

    private <T> Dialog<T> styledDialog(String title, String iconPath, VBox body, ButtonType... buttons) {
        Dialog<T> dialog = new Dialog<>();
        dialog.initOwner(deviceList.getScene().getWindow());
        dialog.setTitle("OperFile");
        DialogPane pane = dialog.getDialogPane();
        pane.getStylesheets().add(getClass().getResource("/operfile.css").toExternalForm());
        pane.getStyleClass().add("sheet");
        Label heading = styled(new Label(title), "title");
        HBox header = new HBox(12, heading);
        if (iconPath != null) header.getChildren().add(0, icon(iconPath));
        header.setAlignment(Pos.CENTER_LEFT);
        VBox content = new VBox(16, header, body);
        content.setPrefWidth(420);
        pane.setContent(content);
        pane.getButtonTypes().setAll(buttons);
        return dialog;
    }

    private static void makeSafeDefault(Dialog<?> dialog, ButtonType safe, ButtonType risky) {
        ((Button) dialog.getDialogPane().lookupButton(risky)).setDefaultButton(false);
        ((Button) dialog.getDialogPane().lookupButton(safe)).setDefaultButton(true);
    }

    private static void paint(Dialog<?> dialog, ButtonType type, String style) {
        dialog.getDialogPane().lookupButton(type).getStyleClass().add(style);
    }

    private void showPairingQr() {
        boolean[] renewRequested = {false};
        Timeline countdown = new Timeline();
        try {
            BitMatrix matrix = new QRCodeWriter().encode(
                    pairing.newQrContent(), BarcodeFormat.QR_CODE, 320, 320);
            WritableImage image = new WritableImage(320, 320);
            for (int x = 0; x < 320; x++) {
                for (int y = 0; y < 320; y++) {
                    image.getPixelWriter().setColor(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            ImageView code = new ImageView(image);
            code.setFitWidth(240);
            code.setFitHeight(240);
            VBox steps = new VBox(4, styled(new Label("Petunjuk cepat"), "heading"),
                    new Label("1. Buka OperFile di HP."),
                    new Label("2. Ketuk Scan QR Laptop, lalu arahkan ke kode ini."));
            steps.getStyleClass().add("panel");
            Label waiting = styled(new Label(), "accent");
            VBox body = new VBox(14, code, steps, waiting);
            body.setAlignment(Pos.CENTER);
            ButtonType close = new ButtonType("Tutup", ButtonBar.ButtonData.CANCEL_CLOSE);
            qrDialog = styledDialog("Hubungkan HP Android", null, body, close);

            int[] left = {(int) Pairing.TOKEN_LIFETIME.toSeconds()};
            Runnable tick = () -> waiting.setText(String.format(Locale.ROOT,
                    "Menunggu pemindaian (%02d:%02d)", left[0] / 60, left[0] % 60));
            tick.run();
            countdown.getKeyFrames().add(new KeyFrame(Duration.seconds(1), event -> {
                left[0]--;
                tick.run();
                if (left[0] > 0) return;
                countdown.stop();
                pairing.cancelToken();
                ButtonType cancel = new ButtonType("Batal", ButtonBar.ButtonData.CANCEL_CLOSE);
                ButtonType renew = new ButtonType("Buat QR baru", ButtonBar.ButtonData.OK_DONE);
                qrDialog.getDialogPane().getButtonTypes().setAll(cancel, renew);
                paint(qrDialog, renew, "primary");
                qrDialog.setResultConverter(type -> {
                    renewRequested[0] = type == renew;
                    return type;
                });
                body.getChildren().setAll(icon(CLOCK), styled(new Label("Waktu habis"), "heading"),
                        styled(new Label("Demi keamanan, kode QR hanya berlaku "
                                + Pairing.TOKEN_LIFETIME.toMinutes() + " menit."), "muted"));
            }));
            countdown.setCycleCount(Timeline.INDEFINITE);
            countdown.play();
            qrDialog.showAndWait();
        } catch (Exception e) {
            statusLabel.setText(ErrorMessages.from(e));
        } finally {
            countdown.stop();
            qrDialog = null;
            pairing.cancelToken();
        }
        if (renewRequested[0]) showPairingQr();
    }
}