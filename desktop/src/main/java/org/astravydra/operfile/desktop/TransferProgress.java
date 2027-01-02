package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.TransferRate;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

class TransferProgress extends VBox {
    private final ProgressBar bar = new ProgressBar(0);
    private Timeline animation;
    private final Label rateLabel = new Label();
    private TransferRate rate =  new TransferRate();
    private long fileSize;

    private final Label titleLabel = new Label();
    private final Label fileLabel = new Label();
    private final Button cancelButton = new Button("Batal");
    private final Button openButton = new Button("Buka File");
    private final Button locationButton = new Button("Buka Lokasi");
    private final HBox openRow = new HBox(8, openButton, locationButton);
    private final String title;
    private final String doneTitle;
    private boolean isDone;

    TransferProgress(String title, String doneTitle, Runnable onCancel) {
        super(5);
        this.title = title;
        this.doneTitle = doneTitle;
        fileLabel.setWrapText(true);
        getStyleClass().add("card");
        bar.setMaxWidth(Double.MAX_VALUE);

        cancelButton.setOnAction(event -> {
            Thread thread = new Thread(onCancel);
            thread.setDaemon(true);
            thread.start();
        });
        javafx.scene.layout.Region space = new javafx.scene.layout.Region();
        HBox.setHgrow(space, javafx.scene.layout.Priority.ALWAYS);
        Button dismiss = new Button("✕");
        dismiss.setAccessibleText("Tutup kartu");
        dismiss.setTooltip(new javafx.scene.control.Tooltip("Tutup"));
        dismiss.visibleProperty().bind(cancelButton.visibleProperty().not());
        dismiss.managedProperty().bind(dismiss.visibleProperty());
        dismiss.setOnAction(event -> {
            isDone = false;
            setVisible(false);
        });
        HBox header = new HBox(8, titleLabel, space, cancelButton, dismiss);
        titleLabel.getStyleClass().add("accent");
        fileLabel.getStyleClass().add("heading");
        cancelButton.getStyleClass().add("danger");
        bar.setMaxWidth(Double.MAX_VALUE);
        getChildren().addAll(header, fileLabel, bar, rateLabel, openRow);
        for (javafx.scene.Node node : new javafx.scene.Node[]{bar, rateLabel, cancelButton, openRow, openButton}) {
            node.managedProperty().bind(node.visibleProperty());
        }
        showActive("");
        managedProperty().bind(visibleProperty());
        setVisible(false);
    }

    void show(int percent) {
        Platform.runLater(() -> {
            if (percent >= 0 && fileSize > 0) {
                rate.add(fileSize / 100 * percent, System.nanoTime() / 1_000_000);
                rateLabel.setText(rate.describe(fileSize));
            }
            if (percent != -1 && isDone) showActive("");
            if (animation != null) animation.stop();
            setVisible(percent != -1 || isDone);

            double target = percent == -2 ? ProgressBar.INDETERMINATE_PROGRESS
                    : Math.pow(Math.max(percent, 0) / 100.0, 1.5);
            if (percent < 0 || target < bar.getProgress()) {
                bar.setProgress(target);
                return;
            }
            animation = new Timeline(new KeyFrame(Duration.millis(200),
                    new KeyValue(bar.progressProperty(), target)));
            animation.play();
        });
    }

    void showDone(String summary, Runnable onOpen, Runnable onLocation) {
        Platform.runLater(() -> {
            isDone = true;
            titleLabel.setText("✓ " + doneTitle);
            fileLabel.setText(summary);
            bar.setVisible(false);
            rateLabel.setVisible(false);
            cancelButton.setVisible(false);
            openRow.setVisible(onLocation != null);
            openButton.setVisible(onOpen != null);
            openButton.setOnAction(onOpen == null ? null : event -> onOpen.run());
            locationButton.setOnAction(onLocation == null ? null : event -> onLocation.run());
            setVisible(true);
        });
    }

    private void showActive(String name) {
        isDone = false;
        titleLabel.setText(title);
        fileLabel.setText(name);
        bar.setVisible(true);
        rateLabel.setVisible(true);
        cancelButton.setVisible(true);
        openRow.setVisible(false);
    }

    void startFile(String name, long size) {
        Platform.runLater(() -> {
            showActive(name);
            fileSize = size;
            rate = new TransferRate();
            rateLabel.setText("");
        });
    }
}