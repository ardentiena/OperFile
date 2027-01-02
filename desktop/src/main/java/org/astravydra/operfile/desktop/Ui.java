package org.astravydra.operfile.desktop;

import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;

final class Ui {
    static final String PHONE = "M7,2H17A2,2 0 0 1 19,4V20A2,2 0 0 1 17,22H7A2,2 0 0 1 5,20V4A2,2 0 0 1 7,2ZM11.5,18H12.5";
    static final String FILE = "M14,2H6A2,2 0 0 0 4,4V20A2,2 0 0 0 6,22H18A2,2 0 0 0 20,20V8ZM14,2V8H20M8,13H16M8,17H16";
    static final String FOLDER = "M3,7A2,2 0 0 1 5,5H9L11,7H19A2,2 0 0 1 21,9V17A2,2 0 0 1 19,19H5A2,2 0 0 1 3,17Z";
    static final String CLOUD = "M7,16A4,4 0 0 1 6,8.1A6,6 0 0 1 17.7,9A3.5,3.5 0 0 1 17,16M12,11V21M8.5,14L12,10.5L15.5,14";
    static final String QR = "M3,3H10V10H3ZM14,3H21V10H14ZM3,14H10V21H3ZM14,14H17V17H14ZM21,14V21H17";
    static final String CHECK = "M5,12L10,17L19,7";
    static final String ALERT = "M12,3L22,20H2ZM12,10V14M12,17V17.5";
    static final String WIFI = "M2,9A15,15 0 0 1 22,9M5,12.5A10,10 0 0 1 19,12.5M8.5,16A5,5 0 0 1 15.5,16M12,19.5V20";
    static final String PENCIL = "M4,20L5,15L16,4L20,8L9,19ZM14,6L18,10";
    static final String TRASH = "M4,7H20M9,7V4H15V7M6,7L7,21H17L18,7M10,11V17M14,11V17";
    static final String UP = "M12,15V3M7,8L12,3L17,8M4,15V20H20V15";
    static final String DOWN = "M12,3V15M7,10L12,15L17,10M4,15V20H20V15";
    static final String CLOCK = "M12,3A9,9 0 1 1 11.9,3ZM12,7V12L15,14";
    static final String EYE = "M2,12C5,6.5 8.5,5 12,5S19,6.5 22,12C19,17.5 15.5,19 12,19S5,17.5 2,12ZM12,9A3,3 0 1 1 11.9,9Z";
    static final String EYE_OFF = EYE + "M3,3L21,21";
    static final String SUN = "M12,7A5,5 0 1 1 11.9,7ZM12,1V3M12,21V23M1,12H3M21,12H23M4,4L6,6M18,18L20,20M20,4L18,6M6,18L4,20";
    static final String MOON = "M21,13A9,9 0 1 1 11,3A7,7 0 0 0 21,13Z";
    static final String CHEVRON = "M6,9L12,15L18,9";

    private Ui() {
    }

    static Group glyph(String path, double size) {
        SVGPath shape = new SVGPath();
        shape.setContent(path);
        shape.getStyleClass().add("glyph");
        shape.setScaleX(size / 24);
        shape.setScaleY(size / 24);
        return new Group(shape);
    }

    static StackPane iconBox(String path, String... styles) {
        StackPane box = new StackPane(glyph(path, 20));
        box.getStyleClass().add("icon-box");
        box.getStyleClass().addAll(styles);
        box.setMinSize(40, 40);
        box.setMaxSize(40, 40);
        return box;
    }

    static Label label(String text, String... styles) {
        Label label = new Label(text);
        label.getStyleClass().addAll(styles);
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    static Button button(String text, String... styles) {
        Button button = new Button(text);
        button.getStyleClass().addAll(styles);
        button.setMinWidth(Region.USE_PREF_SIZE);
        return button;
    }

    static Button eyeButton(boolean isShown) {
        Button button = button("", "eye");
        showEyeState(button, isShown);
        return button;
    }

    static void showEyeState(Button button, boolean isShown) {
        button.setGraphic(glyph(isShown ? EYE_OFF : EYE, 14));
        button.setAccessibleText(isShown ? "Sembunyikan alamat IP" : "Tampilkan alamat IP");
    }

    static Region spacer() {
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        return space;
    }

    static HBox row(double spacing, Node... nodes) {
        HBox row = new HBox(spacing, nodes);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    static HBox actions(Node... nodes) {
        HBox row = row(10, nodes);
        row.setAlignment(Pos.CENTER_RIGHT);
        return row;
    }

    static HBox heading(Stage dialog, Node title) {
        Button close = button("✕", "close");
        close.setAccessibleText("Tutup");
        close.setOnAction(event -> dialog.close());
        HBox.setHgrow(title, Priority.ALWAYS);
        HBox row = row(12, title, spacer(), close);
        row.setAlignment(Pos.TOP_LEFT);
        return row;
    }

    /** Dialog modal dengan latar gelap di atas jendela utama. Esc menutup dialog. */
    static Stage modal(Window owner) {
        Stage dialog = new Stage(StageStyle.TRANSPARENT);
        dialog.initOwner(owner);
        dialog.initModality(Modality.WINDOW_MODAL);
        return dialog;
    }

    static void prepare(Stage dialog, VBox card) {
        Scene main = ((Stage) dialog.getOwner()).getScene();
        card.getStyleClass().add("modal");
        card.setMaxSize(430, Region.USE_PREF_SIZE);
        StackPane scrim = new StackPane(card);
        scrim.getStyleClass().add("scrim");
        Scene scene = new Scene(scrim, main.getWidth(), main.getHeight(), Color.TRANSPARENT);
        scene.getStylesheets().setAll(main.getStylesheets());
        if (main.getRoot().getStyleClass().contains("dark")) scrim.getStyleClass().add("dark");
        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE) dialog.close();
        });
        dialog.setScene(scene);
        dialog.setX(dialog.getOwner().getX() + main.getX());
        dialog.setY(dialog.getOwner().getY() + main.getY());
    }
}