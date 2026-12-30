package org.astravydra.operfile.desktop;

import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

class TransferProgress extends VBox {
    private final ProgressBar bar = new ProgressBar(0);
    private Timeline animation;

    TransferProgress(String title, Runnable onCancel) {
        super(5);
        bar.setMaxWidth(Double.MAX_VALUE);

        Button cancelButton = new Button("Batal");
        cancelButton.setOnAction(event -> {
            Thread thread = new Thread(onCancel);
            thread.setDaemon(true);
            thread.start();
        });

        getChildren().addAll(new Label(title), bar, cancelButton);
        managedProperty().bind(visibleProperty());
        setVisible(false);
    }

    void show(int percent) {
        Platform.runLater(() -> {
            if (animation != null) animation.stop();
            setVisible(percent != -1);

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
}
