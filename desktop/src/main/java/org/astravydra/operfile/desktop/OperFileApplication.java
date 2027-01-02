package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;
import com.patrick.operfile.core.StatusKind;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.scene.input.KeyCombination;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.layout.StackPane;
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
    private final TransferProgress sendProgress = new TransferProgress("Mengirim", "Terkirim", Ui.UP, this::cancelSend);
    private final TransferProgress receiveProgress = new TransferProgress("Menerima", "Diterima", Ui.DOWN, this::cancelReceive);
    private final FileSender sender = new FileSender(pairing, this::onStatus, sendProgress::show, sendProgress::startFile,
            summary -> sendProgress.showDone(summary, null, null));
    private Stage qrDialog;
    private Stage window;
    private final java.nio.file.Path themeFile =
            java.nio.file.Path.of(System.getProperty("user.home"), ".operfile", "theme");
    private final Set<String> revealedDevices = new HashSet<>();
    private FileReceiver fileReceiver;

    private final Label statusHint = Ui.label("", "muted");
    private final HBox statusCard = new HBox(14);
    private final StackPane statusIcon = Ui.iconBox(Ui.WIFI);

    private void styleStatus(String message) {
        StatusKind kind = StatusKind.of(message);
        boolean isError = kind == StatusKind.ERROR;
        boolean isWarning = kind == StatusKind.WARNING;
        statusCard.getStyleClass().removeAll("ok", "warning", "error");
        statusCard.getStyleClass().add(isError ? "error" : isWarning ? "warning" : "ok");
        statusIcon.getStyleClass().removeAll("danger", "warning");
        if (isError) statusIcon.getStyleClass().add("danger");
        if (isWarning) statusIcon.getStyleClass().add("warning");
        statusIcon.getChildren().setAll(Ui.glyph(isError || isWarning ? Ui.ALERT
                : kind == StatusKind.SUCCESS ? Ui.CHECK : Ui.WIFI, 20));
        DeviceStore.Device target = deviceList.getSelectionModel().getSelectedItem();
        String hint = StatusKind.hint(message);
        if (kind == StatusKind.IDLE) {
            hint = target == null ? "Tampilkan QR Pairing untuk menghubungkan HP"
                    : "Siap mengirim ke " + target.name() + " atau menerima file masuk";
        }
        statusHint.setText(hint);
        statusHint.setVisible(!hint.isEmpty());
        statusHint.setManaged(!hint.isEmpty());
    }

    private javafx.scene.Parent root() {
        return statusCard.getScene().getRoot();
    }

    /** Menutup tampilan dengan gambar tema lama, lalu memudarkannya selama 0,5 detik. */
    private void fadeToTheme(Button themeButton, boolean isDark) {
        javafx.scene.Scene scene = themeButton.getScene();
        javafx.scene.layout.Pane sceneRoot = (javafx.scene.layout.Pane) scene.getRoot();
        double pixelScale = scene.getWindow().getOutputScaleX();
        javafx.scene.SnapshotParameters parameters = new javafx.scene.SnapshotParameters();
        parameters.setTransform(javafx.scene.transform.Transform.scale(pixelScale, pixelScale));
        ImageView oldTheme = new ImageView(sceneRoot.snapshot(parameters, null));
        oldTheme.setFitWidth(sceneRoot.getWidth());
        oldTheme.setFitHeight(sceneRoot.getHeight());
        oldTheme.setManaged(false);

        themeButton.setDisable(true);
        sceneRoot.getChildren().add(oldTheme);
        applyTheme(themeButton, isDark);

        javafx.animation.FadeTransition fade = new javafx.animation.FadeTransition(Duration.millis(200), oldTheme);
        fade.setToValue(0);
        fade.setInterpolator(javafx.animation.Interpolator.EASE_BOTH);
        fade.setOnFinished(event -> {
            sceneRoot.getChildren().remove(oldTheme);
            themeButton.setDisable(false);
        });
        fade.play();
    }

    private void applyTheme(Button themeButton, boolean isDark) {
        javafx.scene.Parent sceneRoot = themeButton.getScene().getRoot();
        sceneRoot.getStyleClass().remove("dark");
        if (isDark) sceneRoot.getStyleClass().add("dark");
        themeButton.setGraphic(Ui.glyph(isDark ? Ui.SUN : Ui.MOON, 16));
        themeButton.setAccessibleText(isDark ? "Ganti ke mode terang" : "Ganti ke mode gelap");
        if(window.isShowing()) WindowsTitleBar.apply(window, isDark);
    }

    private String addressText(DeviceStore.Device device) {
        return revealedDevices.contains(device.fingerprint()) ? device.lastAddress() : "•••.•••.•••.•••";
    }

    private Button sendButton(String text, String path, String shortcut, String... styles) {
        Label hint = new Label(shortcut);
        hint.getStyleClass().add("kbd");
        Label name = new Label(text);
        name.getStyleClass().add("heading");
        HBox content = Ui.row(8, Ui.glyph(path, 18), name, Ui.spacer(), hint);
        Button button = new Button();
        button.getStyleClass().addAll(styles);
        button.setGraphic(content);
        button.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        button.setAccessibleText(text + ", " + shortcut);
        button.setPrefWidth(0);
        button.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(button, Priority.ALWAYS);
        content.prefWidthProperty().bind(button.widthProperty().subtract(32));
        return button;
    }

    @Override
    public void start(Stage stage) {
        window = stage;
        phoneIpField.setPromptText("IP HP");

        Button fileSendButton = sendButton("Kirim File", Ui.FILE, "Ctrl+O", "primary", "big");
        fileSendButton.setOnAction(event -> chooseAndSend(stage));

        Button qrButton = Ui.button("Tampilkan QR Pairing", "primary", "big");
        qrButton.setOnAction(event -> showPairingQr());

        Label folderLabel = Ui.label(saveLocation.root().toString(), "mono");

        Button folderButton = Ui.button("Ganti Folder", "folder");
        folderButton.setOnAction(event -> {
            File chosenFolder = new DirectoryChooser().showDialog(stage);
            if (chosenFolder != null) {
                saveLocation.change(chosenFolder.toPath());
                folderLabel.setText(chosenFolder.toString());
            }
        });

        Button folderSendButton = sendButton("Kirim Folder", Ui.FOLDER, "Ctrl+Shift+O", "outlined", "big", "amber");
        folderSendButton.setOnAction(event -> chooseDevice("Folder").ifPresent(device -> {
            File folder = new DirectoryChooser().showDialog(stage);
            if (folder != null) send(device, List.of(folder));
        }));

        VBox.setVgrow(deviceList, Priority.ALWAYS);
        VBox emptyState = new VBox(10, Ui.iconBox(Ui.PHONE, "neutral", "round"),
                Ui.label("Belum ada perangkat", "heading"),
                Ui.label("Hubungkan HP Android Anda sekali saja dengan memindai kode QR agar bisa kirim file instan.", "muted"));
        emptyState.setAlignment(Pos.CENTER);
        emptyState.getStyleClass().add("empty");
        emptyState.setMaxHeight(Region.USE_PREF_SIZE);
        for (javafx.scene.Node node : emptyState.getChildren()) {
            if (node instanceof Label label) label.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        }
        StackPane placeholder = new StackPane(emptyState);
        placeholder.setAlignment(Pos.TOP_CENTER);
        deviceList.setPlaceholder(placeholder);
        deviceList.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(DeviceStore.Device device, boolean empty) {
                super.updateItem(device, empty);
                if (empty || device == null) {
                    setGraphic(null);
                    return;
                }
                Button renameButton = Ui.button("Ubah Nama");
                renameButton.setGraphic(Ui.glyph(Ui.PENCIL, 12));
                renameButton.setMaxWidth(Double.MAX_VALUE);
                HBox.setHgrow(renameButton, Priority.ALWAYS);
                renameButton.setOnAction(event -> {
                    list.getSelectionModel().select(device);
                    renameSelectedDevice();
                });
                Button removeButton = Ui.button("Hapus Perangkat", "remove");
                removeButton.setGraphic(Ui.glyph(Ui.TRASH, 12));
                removeButton.setOnAction(event -> {
                    list.getSelectionModel().select(device);
                    removeSelectedDevice();
                });
                Button eye = Ui.eyeButton(revealedDevices.contains(device.fingerprint()));
                eye.setOnAction(event -> {
                    if (!revealedDevices.remove(device.fingerprint())) revealedDevices.add(device.fingerprint());
                    list.refresh();
                });
                Label address = Ui.label("IP " + addressText(device), "muted");
                address.setWrapText(false);
                VBox names = new VBox(2, Ui.label(device.name(), "heading"), Ui.row(4, address, eye));
                VBox card = new VBox(10, Ui.row(10, Ui.iconBox(Ui.PHONE), names), new Separator(),
                        Ui.row(6, renameButton, removeButton));
                card.getStyleClass().add("device");
                card.setPrefWidth(0);
                setPrefWidth(0);
                setGraphic(card);
                card.prefWidthProperty().bind(list.widthProperty().subtract(4));
            }
        });
        deviceList.getSelectionModel().selectedItemProperty()
                .addListener((observed, old, device) -> styleStatus(statusLabel.getText()));

        refreshDevices();

        phoneIpField.setPromptText("IP manual (opsional)");
        PasswordField maskedIpField = new PasswordField();
        maskedIpField.setPromptText(phoneIpField.getPromptText());
        maskedIpField.textProperty().bindBidirectional(phoneIpField.textProperty());
        phoneIpField.setVisible(false);
        maskedIpField.visibleProperty().bind(phoneIpField.visibleProperty().not());
        Button ipEye = Ui.eyeButton(false);
        ipEye.setOnAction(event -> {
            phoneIpField.setVisible(!phoneIpField.isVisible());
            Ui.showEyeState(ipEye, phoneIpField.isVisible());
        });
        StackPane ipInput = new StackPane(maskedIpField, phoneIpField);
        HBox.setHgrow(ipInput, Priority.ALWAYS);
        VBox advancedBody = new VBox(6, Ui.label("Isi hanya jika HP tidak ditemukan otomatis.", "muted"),
                Ui.row(8, ipInput, ipEye));
        advancedBody.setPadding(new Insets(0, 14, 14, 14));
        advancedBody.setVisible(false);
        advancedBody.managedProperty().bind(advancedBody.visibleProperty());
        Button advancedHeader = new Button();
        advancedHeader.getStyleClass().add("disclosure");
        javafx.scene.Group chevron = Ui.glyph(Ui.CHEVRON, 14);
        Label advancedTitle = Ui.label("Lanjutan (Koneksi IP HP Manual)", "file-name");
        advancedTitle.setWrapText(false);
        HBox headerContent = Ui.row(10, advancedTitle, Ui.spacer(), chevron);
        advancedHeader.setGraphic(headerContent);
        advancedHeader.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        advancedHeader.setAccessibleText("Lanjutan, koneksi IP HP manual");
        advancedHeader.setMaxWidth(Double.MAX_VALUE);
        headerContent.prefWidthProperty().bind(advancedHeader.widthProperty().subtract(32));
        advancedHeader.setOnAction(event -> {
            advancedBody.setVisible(!advancedBody.isVisible());
            chevron.setRotate(advancedBody.isVisible() ? 180 : 0);
        });
        VBox advanced = new VBox(advancedHeader, advancedBody);
        advanced.getStyleClass().add("panel");

        Label badge = Ui.label("", "badge");
        badge.setWrapText(false);
        badge.textProperty().bind(Bindings.createStringBinding(
                () -> deviceList.getItems().size() + " HP", deviceList.getItems()));
        Button themeButton = Ui.button("", "eye");
        badge.setMinWidth(Region.USE_PREF_SIZE);
        themeButton.setOnAction(event -> {
            boolean isDark = !root().getStyleClass().contains("dark");
            fadeToTheme(themeButton, isDark);
            try {
                Files.createDirectories(themeFile.getParent());
                Files.writeString(themeFile, isDark ? "dark" : "light");
            } catch (IOException e) {
                statusLabel.setText("Tema tidak bisa disimpan");
            }
        });
        Label sectionTitle = Ui.label("PERANGKAT TERHUBUNG", "section");
        sectionTitle.setWrapText(false);
        HBox devicesHeader = Ui.row(8, sectionTitle, Ui.spacer(), badge, themeButton);
        qrButton.setMaxWidth(Double.MAX_VALUE);
        qrButton.setGraphic(Ui.glyph(Ui.QR, 16));
        Label wifiHint = Ui.label("Pastikan HP & laptop terhubung ke Wi-Fi yang sama", "muted");
        wifiHint.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        VBox sidebar = new VBox(12, devicesHeader, deviceList, new Separator(), qrButton, wifiHint);
        sidebar.setAlignment(Pos.TOP_CENTER);
        sidebar.getStyleClass().add("sidebar");
        sidebar.setPrefWidth(310);
        sidebar.setMinWidth(310);

        statusLabel.getStyleClass().add("heading");
        VBox statusText = new VBox(2, statusLabel, statusHint);
        HBox.setHgrow(statusText, Priority.ALWAYS);
        statusCard.getChildren().setAll(statusIcon, statusText);
        statusCard.setAlignment(Pos.CENTER_LEFT);
        statusCard.getStyleClass().add("card");
        styleStatus(statusLabel.getText());
        statusLabel.textProperty().addListener((observed, old, message) -> styleStatus(message));

        HBox sendButtons = new HBox(12, fileSendButton, folderSendButton);

        VBox dropZone = new VBox(6, Ui.iconBox(Ui.CLOUD),
                Ui.label("Tarik dan lepas file atau folder ke sini", "heading"),
                Ui.label("Mendukung foto, video besar, dokumen, atau satu folder utuh tanpa kompresi", "muted"));
        dropZone.setAlignment(Pos.CENTER);
        dropZone.getStyleClass().add("dropzone");
        dropZone.setOnMouseClicked(event -> chooseAndSend(stage));

        VBox saveText = new VBox(2, Ui.label("Lokasi simpan file masuk", "muted"), folderLabel);
        HBox.setHgrow(saveText, Priority.ALWAYS);
        HBox saveRow = Ui.row(12, Ui.iconBox(Ui.FOLDER, "neutral"), saveText, folderButton);
        folderButton.setMinWidth(Region.USE_PREF_SIZE);
        saveRow.getStyleClass().add("card");

        receiveProgress.getStyleClass().add("receive");
        javafx.scene.layout.GridPane transfers = new javafx.scene.layout.GridPane();
        transfers.setHgap(12);
        for (int column = 0; column < 2; column++) {
            javafx.scene.layout.ColumnConstraints half = new javafx.scene.layout.ColumnConstraints();
            half.setPercentWidth(50);
            transfers.getColumnConstraints().add(half);
        }
        transfers.add(sendProgress, 0, 0);
        transfers.add(receiveProgress, 1, 0);

        VBox content = new VBox(14, statusCard, sendButtons, dropZone, saveRow, advanced, transfers);
        content.setPadding(new Insets(20));
        BorderPane root = new BorderPane(scrollable(content));
        root.setLeft(sidebar);
        enableDragAndDrop(root, dropZone);

        Scene scene = new Scene(root, 1000, 740);
        scene.getAccelerators().put(KeyCombination.keyCombination("Shortcut+O"), fileSendButton::fire);
        scene.getAccelerators().put(KeyCombination.keyCombination("Shortcut+Shift+O"), folderSendButton::fire);
        boolean isDarkSaved = false;
        try {
            isDarkSaved = Files.exists(themeFile) && Files.readString(themeFile).trim().equals("dark");
        } catch (IOException e) {
            statusLabel.setText("Tema tersimpan tidak bisa dibaca");
        }
        applyTheme(themeButton, isDarkSaved);
        scene.getStylesheets().add(getClass().getResource("/operfile.css").toExternalForm());
        stage.setScene(scene);
        stage.setTitle("OperFile");
        stage.getIcons().add(new Image(getClass().getResourceAsStream("/icon.png")));
        stage.show();
        WindowsTitleBar.apply(stage, isDarkSaved);

        fileReceiver = new FileReceiver(pairing, saveLocation, this);
        startBackground(fileReceiver);
    }

    private void renameSelectedDevice() {
        DeviceStore.Device device = deviceList.getSelectionModel().getSelectedItem();
        if (device == null) {
            statusLabel.setText("Pilih perangkat dulu");
            return;
        }
        Stage dialog = Ui.modal(window);
        TextField nameField = new TextField(device.name());
        Button cancel = Ui.button("Batal");
        cancel.setOnAction(event -> dialog.close());
        Button save = Ui.button("Simpan", "primary");
        save.setDefaultButton(true);
        save.disableProperty().bind(Bindings.createBooleanBinding(
                () -> nameField.getText().isBlank(), nameField.textProperty()));
        save.setOnAction(event -> {
            try {
                pairing.rename(device.fingerprint(), nameField.getText().trim());
                refreshDevices();
            } catch (IOException e) {
                statusLabel.setText(ErrorMessages.from(e));
            }
            dialog.close();
        });
        Label fieldLabel = Ui.label("Nama panggilan perangkat", "muted");
        fieldLabel.setLabelFor(nameField);
        Ui.prepare(dialog, new VBox(Ui.label("Ubah Nama Perangkat", "title"),
                new VBox(6, fieldLabel, nameField), Ui.actions(cancel, save)));
        dialog.setOnShown(event -> nameField.requestFocus());
        dialog.showAndWait();
    }

    private void refreshDevices() {
        try {
            DeviceStore.Device previous = deviceList.getSelectionModel().getSelectedItem();
            deviceList.getItems().setAll(pairing.devices());
            deviceList.getItems().stream()
                    .filter(device -> previous != null && device.fingerprint().equals(previous.fingerprint()))
                    .findFirst()
                    .ifPresentOrElse(deviceList.getSelectionModel()::select,
                            () -> deviceList.getSelectionModel().selectFirst());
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
        Stage dialog = Ui.modal(window);
        boolean[] isConfirmed = {false};
        Button keep = Ui.button("Batal");
        keep.setOnAction(event -> dialog.close());
        Button remove = Ui.button("Hapus Perangkat", "destructive");
        remove.setOnAction(event -> {
            isConfirmed[0] = true;
            dialog.close();
        });
        VBox message = new VBox(4, Ui.label("Hapus Perangkat?", "title"), Ui.label(device.name()
                + " akan dihapus dari daftar tersimpan. Anda perlu scan QR lagi untuk menyambungkan ulang.", "muted"));
        HBox.setHgrow(message, Priority.ALWAYS);
        HBox top = Ui.row(14, Ui.iconBox(Ui.TRASH, "danger", "round"), message);
        top.setAlignment(Pos.TOP_LEFT);
        Ui.prepare(dialog, new VBox(top, Ui.actions(keep, remove)));
        dialog.setOnShown(event -> keep.requestFocus());
        dialog.showAndWait();
        if (!isConfirmed[0]) return;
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
            onStatus("Tidak bisa membuka. Buka folder tujuan secara manual.");
        }
    }

    private static ScrollPane scrollable(VBox content) {
        ScrollPane pane = new ScrollPane(content);
        pane.setFitToWidth(true);
        pane.setFitToHeight(true);
        return pane;
    }

    @Override
    public boolean confirmFile(String senderName, Protocol.FileInfo summary, List<Protocol.FileInfo> files)
            throws Exception {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        Platform.runLater(() -> {
            Stage dialog = Ui.modal(window);
            boolean[] isAccepted = {false};
            Button reject = Ui.button("Tolak");
            reject.setOnAction(event -> dialog.close());
            Button accept = Ui.button("Terima", "success");
            accept.setOnAction(event -> {
                isAccepted[0] = true;
                dialog.close();
            });
            HBox title = Ui.row(12, Ui.iconBox(Ui.DOWN),
                    new VBox(2, Ui.label("Terima File Masuk?", "title"), Ui.label("Dari " + senderName, "muted")));
            VBox count = new VBox(2, Ui.label("Jumlah Item", "muted"), Ui.label(files.size() + " file", "heading"));
            VBox size = new VBox(2, Ui.label("Total Ukuran", "muted"),
                    Ui.label(Protocol.formatSize(summary.sizeInBytes()), "heading"));
            count.setPrefWidth(180);
            HBox totals = new HBox(12, count, size);
            totals.getStyleClass().add("soft");
            VBox rows = new VBox(10);
            for (Protocol.FileInfo file : files) {
                Label name = Ui.label(file.fileName());
                name.setWrapText(false);
                name.setMinWidth(0);
                Label bytes = Ui.label(Protocol.formatSize(file.sizeInBytes()), "muted", "mono");
                bytes.setWrapText(false);
                bytes.setMinWidth(Region.USE_PREF_SIZE);
                rows.getChildren().add(Ui.row(10, name, Ui.spacer(), bytes));
            }
            rows.setPadding(new Insets(10));
            ScrollPane fileScroll = new ScrollPane(rows);
            fileScroll.setFitToWidth(true);
            fileScroll.setPrefViewportHeight(Math.min(files.size() * 28 + 10, 170));
            TitledPane fileList = new TitledPane("Lihat daftar file (" + files.size() + " item)", fileScroll);
            fileList.setAnimated(false);
            Ui.prepare(dialog, new VBox(Ui.heading(dialog, title), totals, fileList, Ui.actions(reject, accept)));
            dialog.setOnShown(event -> reject.requestFocus());
            dialog.showAndWait();
            if (isAccepted[0]) receiveProgress.setTitle("Menerima dari " + senderName);
            answer.complete(isAccepted[0]);
            refreshDevices();
        });
        return answer.get();
    }

    @Override
    public void onPaired(String phoneIp) {
        Platform.runLater(() -> {
            if (qrDialog != null) qrDialog.close();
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
        chooseDevice("File").ifPresent(device -> {
            List<File> chosenFiles = new FileChooser().showOpenMultipleDialog(stage);
            if (chosenFiles != null) send(device, chosenFiles);
        });
    }

    private Optional<DeviceStore.Device> chooseDevice(String kind) {
        List<DeviceStore.Device> devices;
        try {
            devices = pairing.devices();
        } catch (IOException e) {
            statusLabel.setText(ErrorMessages.from(e));
            return Optional.empty();
        }
        if (devices.isEmpty()) {
            statusLabel.setText("Belum ada perangkat. Pairing dulu.");
            return Optional.empty();
        }
        Stage dialog = Ui.modal(window);
        DeviceStore.Device[] chosen = {null};
        VBox choices = new VBox(8);
        for (DeviceStore.Device device : devices) {
            Label deviceName = Ui.label(device.name(), "heading");
            Label address = Ui.label(addressText(device) + " • ID " + device.fingerprint().substring(0, 6), "muted", "mono");
            Label action = Ui.label("Kirim →", "accent");
            for (Label single : List.of(deviceName, address, action)) single.setWrapText(false);
            HBox content = Ui.row(8, new VBox(2, deviceName, address), Ui.spacer(), action);
            content.setPrefWidth(330);
            Button choice = Ui.button("", "choice");
            choice.setMaxWidth(Double.MAX_VALUE);
            choice.setGraphic(content);
            choice.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
            choice.setAccessibleText("Kirim ke " + device.name());
            choice.setOnAction(event -> {
                chosen[0] = device;
                dialog.close();
            });
            choices.getChildren().add(choice);
        }
        ScrollPane list = new ScrollPane(choices);
        int selectedIndex = Math.max(0, devices.indexOf(deviceList.getSelectionModel().getSelectedItem()));
        dialog.setOnShown(event -> choices.getChildren().get(selectedIndex).requestFocus());
        list.setFitToWidth(true);
        list.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        list.setPrefViewportHeight(Math.min(devices.size() * 70, 300));
        Button cancel = Ui.button("Batal");
        cancel.setOnAction(event -> dialog.close());
        Ui.prepare(dialog, new VBox(Ui.heading(dialog, Ui.label("Pilih Perangkat Tujuan", "title")),
                Ui.label("Pilih HP Android tujuan untuk mengirim " + kind + ":", "muted"), list, Ui.actions(cancel)));
        dialog.showAndWait();
        return Optional.ofNullable(chosen[0]);
    }

    private void send(DeviceStore.Device device, List<File> files) {
        String manualIp = phoneIpField.getText().trim();
        List<java.nio.file.Path> paths = files.stream().map(File::toPath).toList();
        sendProgress.setTitle("Mengirim ke " + device.name());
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
        chooseDevice("File").ifPresent(device -> send(device, files));
    }

    private void showPairingQr() {
        boolean[] isExpired = {false};
        PauseTransition expiry = new PauseTransition(Duration.millis(Pairing.TOKEN_LIFETIME.toMillis()));
        long deadline = System.currentTimeMillis() + Pairing.TOKEN_LIFETIME.toMillis();
        Timeline ticker = new Timeline();
        try {
            BitMatrix matrix = new QRCodeWriter().encode(pairing.newQrContent(), BarcodeFormat.QR_CODE, 220, 220);
            WritableImage image = new WritableImage(220, 220);
            for (int x = 0; x < 220; x++) {
                for (int y = 0; y < 220; y++) {
                    image.getPixelWriter().setColor(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            Stage dialog = Ui.modal(window);
            qrDialog = dialog;
            ImageView code = new ImageView(image);
            code.setAccessibleText("Kode QR untuk pairing");
            StackPane frame = new StackPane(code);
            frame.getStyleClass().add("qr-frame");
            frame.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
            VBox steps = new VBox(4, Ui.label("Petunjuk cepat:", "file-name"),
                    Ui.label("1. Buka aplikasi OperFile di HP Android Anda."),
                    Ui.label("2. Ketuk tombol Scan QR Laptop lalu arahkan ke kode ini."));
            steps.getStyleClass().add("soft");
            Label countdown = Ui.label("", "accent");
            Runnable tick = () -> {
                long left = Math.max(0, (deadline - System.currentTimeMillis() + 999) / 1000);
                countdown.setText(String.format("Menunggu pemindaian (%02d:%02d)...", left / 60, left % 60));
            };
            tick.run();
            ticker.getKeyFrames().add(new KeyFrame(Duration.millis(250), event -> tick.run()));
            ticker.setCycleCount(Timeline.INDEFINITE);
            ticker.play();
            javafx.scene.shape.Circle dot = new javafx.scene.shape.Circle(4);
            dot.getStyleClass().add("dot");
            Button close = Ui.button("Tutup");
            close.setOnAction(event -> dialog.close());
            VBox codeArea = new VBox(frame);
            codeArea.setAlignment(Pos.CENTER);
            Ui.prepare(dialog, new VBox(Ui.heading(dialog, Ui.label("Hubungkan HP Android", "title")),
                    codeArea, steps, Ui.row(8, dot, countdown, Ui.spacer(), close)));
            expiry.setOnFinished(event -> {
                isExpired[0] = true;
                dialog.close();
            });
            expiry.play();
            dialog.showAndWait();
        } catch (Exception e) {
            statusLabel.setText(ErrorMessages.from(e));
        } finally {
            expiry.stop();
            ticker.stop();
            qrDialog = null;
            pairing.cancelToken();
        }
        if (isExpired[0]) Platform.runLater(this::showExpiredQr);
    }

    private void showExpiredQr() {
        Stage dialog = Ui.modal(window);
        boolean[] isRenewed = {false};
        VBox expired = new VBox(8, Ui.iconBox(Ui.CLOCK, "warning", "round"), Ui.label("Waktu habis", "heading"));
        expired.setAlignment(Pos.CENTER);
        expired.getStyleClass().add("soft");
        expired.setMinSize(190, 190);
        expired.setMaxSize(190, 190);
        VBox expiredArea = new VBox(expired);
        expiredArea.setAlignment(Pos.CENTER);
        Button cancel = Ui.button("Batal");
        cancel.setOnAction(event -> dialog.close());
        Button renew = Ui.button("Buat QR baru", "primary");
        renew.setOnAction(event -> {
            isRenewed[0] = true;
            dialog.close();
        });
        Ui.prepare(dialog, new VBox(Ui.heading(dialog, Ui.label("Kode QR Kedaluwarsa", "title")), expiredArea,
                Ui.label("Demi keamanan jaringan Wi-Fi lokal, kode QR hanya berlaku selama "
                        + Pairing.TOKEN_LIFETIME.toMinutes() + " menit.", "muted"), Ui.actions(cancel, renew)));
        dialog.setOnShown(event -> renew.requestFocus());
        dialog.showAndWait();
        if (isRenewed[0]) showPairingQr();
    }
}