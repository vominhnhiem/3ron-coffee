package coffeeshift.fe.fx;

import java.io.IOException;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

// Ứng dụng JavaFX chính và các hàm tiện ích nạp FXML + stylesheet coffee-theme.css
public class FxApp extends Application {
    public static final String THEME_CSS = "/coffeeshift/fe/fx/style/coffee-theme.css";

    @Override
    public void start(Stage primaryStage) throws Exception {
        FXMLLoader loader = createLoader("/coffeeshift/fe/fx/view/LauncherView.fxml");
        Parent root = loader.load();
        Scene scene = createStyledScene(root);
        primaryStage.setTitle("Sài Gòn Brew Coffee — Quản Lý Ca Trực Realtime (JavaFX)");
        primaryStage.setScene(scene);
        primaryStage.setResizable(false);
        primaryStage.centerOnScreen();
        primaryStage.show();
    }

    // Tạo FXMLLoader từ đường dẫn tài nguyên trong package coffeeshift.fe.fx
    public static FXMLLoader createLoader(String fxmlPath) {
        return new FXMLLoader(FxApp.class.getResource(fxmlPath));
    }

    // Tạo Scene đã gắn sẵn theme Sài Gòn Brew Modern
    public static Scene createStyledScene(Parent root) {
        Scene scene = new Scene(root);
        applyTheme(scene);
        return scene;
    }

    // Áp dụng CSS chung cho Scene (cửa sổ chính và hộp thoại phụ)
    public static void applyTheme(Scene scene) {
        String cssUrl = FxApp.class.getResource(THEME_CSS).toExternalForm();
        if (!scene.getStylesheets().contains(cssUrl)) {
            scene.getStylesheets().add(cssUrl);
        }
    }

    // Helper nạp nhanh FXML, gắn CSS và trả về kết quả để gọi controller
    public static LoadedView loadView(String fxmlPath) throws IOException {
        FXMLLoader loader = createLoader(fxmlPath);
        Parent root = loader.load();
        return new LoadedView(root, createStyledScene(root), loader.getController());
    }

    public static class LoadedView {
        public final Parent root;
        public final Scene scene;
        public final Object controller;

        public LoadedView(Parent root, Scene scene, Object controller) {
            this.root = root;
            this.scene = scene;
            this.controller = controller;
        }
    }
}
