package coffeeshift.fe.fx.controller;

import coffeeshift.fe.fx.FxApp;
import coffeeshift.fe.fx.component.CoffeeCup3D;
import coffeeshift.fe.fx.component.FxAnimations;
import coffeeshift.be.net.ShiftWebSocketServer;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

// Controller màn hình khởi động JavaFX: hiển thị IP LAN, tách cà phê 3D, hiệu ứng hover và mở Máy chủ / Máy khách
public class FxLauncherController {
    @FXML private BorderPane rootPane;
    @FXML private StackPane cup3dMini;
    @FXML private VBox cardServer;
    @FXML private VBox cardClient;
    @FXML private Label lblLanInfo;
    @FXML private Button btnCopyIp;

    private String primaryLanIp = "127.0.0.1";

    @FXML
    public void initialize() {
        List<String> ips = ShiftWebSocketServer.getLanIpAddresses();
        if (!ips.isEmpty()) {
            primaryLanIp = ips.get(0);
        }
        lblLanInfo.setText("IP máy này: " + String.join(", ", ips) + "  |  Cổng: 8887");
        cup3dMini.getChildren().setAll(CoffeeCup3D.create(104, 84, 0.56, false));
        FxAnimations.installHoverLift(cardServer);
        FxAnimations.installHoverLift(cardClient);
        FxAnimations.playWindowFadeIn(rootPane);
    }

    @FXML
    private void handleCopyIp() {
        ClipboardContent content = new ClipboardContent();
        content.putString(primaryLanIp);
        Clipboard.getSystemClipboard().setContent(content);
        btnCopyIp.setText("Đã chép");
        PauseTransition pause = new PauseTransition(Duration.seconds(1.8));
        pause.setOnFinished(e -> btnCopyIp.setText("Sao chép IP"));
        pause.play();
    }

    @FXML
    private void handleOpenServer() {
        try {
            FxApp.LoadedView loaded = FxApp.loadView("/coffeeshift/fe/fx/view/ServerView.fxml");
            FxServerController ctrl = (FxServerController) loaded.controller;
            Stage stage = new Stage();
            stage.setTitle("Máy Chủ WebSocket — Sài Gòn Brew Coffee (JavaFX)");
            stage.setScene(loaded.scene);
            stage.setMinWidth(860);
            stage.setMinHeight(560);
            stage.setOnCloseRequest(e -> ctrl.stopServer());
            stage.centerOnScreen();
            stage.show();
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    @FXML
    private void handleOpenClient() {
        try {
            FxApp.LoadedView loaded = FxApp.loadView("/coffeeshift/fe/fx/view/LoginView.fxml");
            Stage stage = new Stage();
            stage.setTitle("Đăng Nhập Client — Sài Gòn Brew Coffee (JavaFX)");
            stage.setScene(loaded.scene);
            stage.setResizable(false);
            stage.centerOnScreen();
            stage.show();
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    @FXML
    private void handleExit() {
        Platform.exit();
        System.exit(0);
    }
}
