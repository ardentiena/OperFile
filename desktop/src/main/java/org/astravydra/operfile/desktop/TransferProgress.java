package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;
import com.patrick.operfile.core.TransferRate;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

class TransferProgress extends VBox {
    private final ProgressBar bar = new ProgressBar(0);
    private Timeline animation;
    private TransferRate rate = new TransferRate();
    private long fileSize;

    private final StackPane titleIcon = new StackPane();
    private final Label titleLabel = Ui.label("", "accent");
    private final Label fileLabel = Ui.label("", "file-name");
    private final Label speedLabel = Ui.label("", "muted");
    private final Label timeLabel = Ui.label("", "muted");
    private final Button cancelButton = Ui.button("Batal", "cancel");
    private final Button openButton = Ui.button("Buka File");
    private final Button locationButton = Ui.button("Buka Lokasi");
    private final HBox openRow = Ui.row(8, openButton, locationButton);
    private final HBox rateRow = Ui.row(8, speedLabel, Ui.spacer(), timeLabel);
    private String title;
    private final String doneTitle;
    private final String iconPath;
    private boolean isDone;

    TransferProgress(String title, String doneTitle, String iconPath, Runnable onCancel) {
        super(8);
        this.title = title;
        this.doneTitle = doneTitle;
        this.iconPath = iconPath;
        getStyleClass().add("card");
        bar.setMaxWidth(Double.MAX_VALUE);
        cancelButton.setOnAction(event -> {
            Thread thread = new Thread(onCancel);
            thread.setDaemon(true);
            thread.start();
        });
        getChildren().addAll(Ui.row(6, titleIcon, titleLabel, Ui.spacer(), cancelButton),
                fileLabel, bar, rateRow, openRow);
        for (javafx.scene.Node node : new javafx.scene.Node[]{bar, rateRow, cancelButton, openRow, openButton}) {
            node.managedProperty().bind(node.visibleProperty());
        }
        showActive("");
        managedProperty().bind(visibleProperty());
        setVisible(false);
    }

    void setTitle(String newTitle) {
        Platform.runLater(() -> {
            title = newTitle;
            if (!isDone) titleLabel.setText(newTitle);
        });
    }

    void show(int percent) {
        Platform.runLater(() -> {
            if (percent >= 0 && fileSize > 0) {
                rate.add(fileSize / 100 * percent, System.nanoTime() / 1_000_000);
                String[] parts = rate.describe(fileSize).split(" · sisa ");
                speedLabel.setText(percent + "% • " + parts[0]);
                timeLabel.setText(parts.length > 1 ? parts[1] + " tersisa" : "");
            }
            if (percent != -1 && isDone) showActive("");
            if (animation != null) animation.stop();
            setVisible(percent != -1 || isDone);
            double target = percent == -2 ? ProgressBar.INDETERMINATE_PROGRESS
                    : Math.max(percent, 0) / 100.0;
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
            titleIcon.getChildren().setAll(Ui.glyph(Ui.CHECK, 14));
            titleLabel.setText(doneTitle);
            fileLabel.setText(summary);
            bar.setVisible(false);
            rateRow.setVisible(false);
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
        titleIcon.getChildren().setAll(Ui.glyph(iconPath, 14));
        titleLabel.setText(title);
        fileLabel.setText(name);
        bar.setVisible(true);
        rateRow.setVisible(true);
        cancelButton.setVisible(true);
        openRow.setVisible(false);
    }

    void startFile(String name, long size) {
        Platform.runLater(() -> {
            showActive(name + " (" + Protocol.formatSize(size) + ")");
            fileSize = size;
            rate = new TransferRate();
            speedLabel.setText("0%");
            timeLabel.setText("");
        });
    }
}