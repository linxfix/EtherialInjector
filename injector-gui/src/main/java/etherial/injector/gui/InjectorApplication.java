package etherial.injector.gui;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

public final class InjectorApplication extends Application {
    @Override public void start(Stage stage) {
        stage.setTitle("Etherial Injector");
        stage.setMinWidth(520);
        stage.setMinHeight(560);
        stage.setScene(new Scene(new InjectorView(), 620, 650));
        stage.show();
    }
    public static void main(String[] args) { launch(args); }
}
