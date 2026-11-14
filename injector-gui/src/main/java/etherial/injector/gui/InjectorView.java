package etherial.injector.gui;

import etherial.injector.bootstrap.AttachManager;
import etherial.injector.bootstrap.ProcessDiscovery;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

final class InjectorView extends StackPane {
    private final ComboBox<ProcessDiscovery.ProcessInfo> processes = new ComboBox<>();
    private final Label processLabel = new Label("Searching for Minecraft…");
    private final Label moduleLabel = new Label("Built-in test mixin · direct ASM V11");
    private final Label status = new Label("Looking for Fabric client…");
    private final Button inject = new Button("INJECT");
    private Path module;

    InjectorView() {
        getStyleClass().add("app-background");
        VBox frame = new VBox(24);
        frame.getStyleClass().add("frame");
        frame.setMaxWidth(430);
        frame.setMaxHeight(520);
        frame.setPadding(new Insets(30));

        HBox wordmark = new HBox(10, new Label("✳"), new Label("ETHERIAL"));
        wordmark.getStyleClass().add("wordmark");
        Label heading = new Label("Runtime injector"); heading.getStyleClass().add("heading");
        Label subheading = new Label("Runtime @Inject for a running Fabric game."); subheading.getStyleClass().add("subheading");

        Label targetTitle = new Label("TARGET PROCESS"); targetTitle.getStyleClass().add("eyebrow");
        processes.setPromptText("Select a Java process");
        processes.setMaxWidth(Double.MAX_VALUE);
        processes.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(ProcessDiscovery.ProcessInfo item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.pid() + "  ·  " + item.displayName());
            }
        });
        processes.setButtonCell(new ListCell<>() {
            @Override protected void updateItem(ProcessDiscovery.ProcessInfo item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.pid() + "  ·  " + item.displayName());
            }
        });
        Button refresh = new Button("↻"); refresh.getStyleClass().add("icon-button");
        refresh.setOnAction(e -> refreshProcesses());
        HBox target = new HBox(8, processes, refresh); HBox.setHgrow(processes, Priority.ALWAYS);

        Label limits = new Label("Supported: static @Inject at HEAD or TAIL.");
        limits.setWrapText(true);
        limits.getStyleClass().add("subheading");
        VBox moduleBox = new VBox(10, targetTitle, target, moduleLabel, limits);
        moduleBox.getStyleClass().add("section");

        inject.getStyleClass().add("inject-button");
        inject.setMaxWidth(Double.MAX_VALUE);
        inject.setOnAction(e -> doInject());
        status.getStyleClass().add("status");
        VBox footer = new VBox(12, inject, status, processLabel); footer.setAlignment(Pos.CENTER);

        frame.getChildren().addAll(wordmark, heading, subheading, moduleBox, new Region(), footer);
        VBox.setVgrow(frame.getChildren().get(4), Priority.ALWAYS);
        getChildren().add(frame);
        refreshProcesses();
    }

    private void refreshProcesses() {
        status.setText("Scanning Java processes…");
        CompletableFuture.supplyAsync(() -> new ProcessDiscovery().discover())
            .whenComplete((found, error) -> Platform.runLater(() -> {
                if (error != null) status.setText("Could not list processes: " + root(error));
                else {
                    processes.setItems(FXCollections.observableArrayList(found));
                    var preferred = found.stream().filter(p -> p.displayName().toLowerCase().contains("fabric") || p.displayName().toLowerCase().contains("knotclient")).findFirst().orElse(found.isEmpty() ? null : found.getFirst());
                    processes.getSelectionModel().select(preferred);
                    status.setText(found.isEmpty() ? "Open Minecraft with the Fabric profile" : "Minecraft found · ready to inject");
                    inject.setDisable(found.isEmpty());
                }
            }));
    }

    private void doInject() {
        var target = processes.getValue();
        if (target == null) { status.setText("Select a target process first"); return; }
        Path agent = Path.of("lib", "injector-agent-0.1.0-agent.jar").toAbsolutePath();
        if (!java.nio.file.Files.isRegularFile(agent)) { status.setText("Agent JAR missing. Run the project build first."); return; }
        module = findBundledTestMod();
        if (module == null) { status.setText("Bundled test mixin JAR missing. Build etherial-live-mixin first."); return; }
        inject.setDisable(true); inject.setText("INJECTING…"); status.setText("Connecting to " + target.displayName());
        CompletableFuture.supplyAsync(() -> new AttachManager().attach(target.pid(), agent, module, Duration.ofSeconds(25)))
            .whenComplete((result, error) -> Platform.runLater(() -> {
                inject.setDisable(false); inject.setText("INJECT");
                if (error != null) status.setText("Failed: " + root(error));
                else status.setText(result.message());
            }));
    }
    private static Path findBundledTestMod() {
        for (Path candidate : java.util.List.of(Path.of("lib", "etherial-live-mixin-v4.jar"), Path.of("..", "etherial-live-mixin", "build", "libs", "etherial-live-mixin-v4.jar"), Path.of("etherial-live-mixin", "build", "libs", "etherial-live-mixin-v4.jar"))) {
            Path absolute = candidate.toAbsolutePath().normalize(); if (java.nio.file.Files.isRegularFile(absolute)) return absolute;
        }
        return null;
    }
    private static String root(Throwable error) { while (error.getCause() != null) error = error.getCause(); return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage(); }
}
