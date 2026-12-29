package coffeeshift.be.fx;

import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

// Ứng dụng JavaFX 25 cho cửa sổ Backend Server V2 (FXML + CSS + Đồ họa tách cà phê 3D)
public class ServerFxApp extends Application {
    private ServerFxController controller;

    // Khởi chạy máy chủ HTTP/HTTPS nhúng hoặc giao diện ứng dụng
    @Override
    public void start(Stage stage) throws Exception {
        FXMLLoader loader = new FXMLLoader(getClass().getResource("ServerFxView.fxml"));
        Parent root = loader.load();
        controller = loader.getController();

        Scene scene = new Scene(root, 1120, 740);
        scene.getStylesheets().add(getClass().getResource("server-fx.css").toExternalForm());

        stage.setTitle("baron-coffee — Máy Chủ Quản Lý Ca Trực");
        stage.setMinWidth(980);
        stage.setMinHeight(640);
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> {
            if (controller != null) controller.stopBackend();
        });
        stage.show();
    }

    // Khởi chạy vòng đời JavaFX Application
    public static void launchApp(String[] args) {
        launch(args);
    }
}
