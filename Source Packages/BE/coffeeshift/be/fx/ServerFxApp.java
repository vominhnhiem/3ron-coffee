package coffeeshift.be.fx;

import java.io.File;
import java.net.URL;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

// Ứng dụng JavaFX 25 cho cửa sổ Backend Server V2 (FXML + CSS + Đồ họa tách cà phê 3D)
public class ServerFxApp extends Application {
    private ServerFxController controller;

    // Nạp tài nguyên FXML/CSS từ classpath (fallback về thư mục mã nguồn nếu chạy Run File trên thư mục sạch)
    private URL resolveFxResource(String fileName) throws Exception {
        URL url = getClass().getResource(fileName);
        if (url != null) return url;
        File fallback = new File("Source Packages/BE/coffeeshift/be/fx/" + fileName);
        if (fallback.exists()) return fallback.toURI().toURL();
        throw new IllegalStateException("Không tìm thấy tài nguyên JavaFX: " + fileName);
    }

    // Khởi chạy máy chủ HTTP/HTTPS nhúng hoặc giao diện ứng dụng
    @Override
    public void start(Stage stage) throws Exception {
        FXMLLoader loader = new FXMLLoader(resolveFxResource("ServerFxView.fxml"));
        Parent root = loader.load();
        controller = loader.getController();

        Scene scene = new Scene(root, 1120, 740);
        scene.getStylesheets().add(resolveFxResource("server-fx.css").toExternalForm());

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
