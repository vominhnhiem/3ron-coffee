package coffeeshift.fe.fx.controller;

import coffeeshift.fe.fx.FxApp;
import coffeeshift.fe.fx.component.CoffeeCup3D;
import coffeeshift.fe.fx.component.FxAnimations;
import coffeeshift.be.net.ShiftWebSocketClient;
import coffeeshift.be.net.WsMessage;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

// Controller Đăng nhập JavaFX: hiển thị mô hình tách cà phê 3D xoay tương tác và kết nối WebSocket
public class FxLoginController {
    @FXML private HBox rootPane;
    @FXML private StackPane cup3dHolder;
    @FXML private TextField txtServerIp;
    @FXML private TextField txtPort;
    @FXML private TextField txtUsername;
    @FXML private PasswordField txtPassword;
    @FXML private Button btnLogin;
    @FXML private Button btnClose;
    @FXML private Label lblStatus;

    private ShiftWebSocketClient client;

    @FXML
    public void initialize() {
        cup3dHolder.getChildren().setAll(CoffeeCup3D.create(230, 210, 1.18, true));
        FxAnimations.playWindowFadeIn(rootPane);
    }

    public void presetConnection(String ip, int port, String username) {
        txtServerIp.setText(ip);
        txtPort.setText(String.valueOf(port));
        txtUsername.setText(username);
    }

    @FXML
    private void handleFillStaff() {
        txtUsername.setText("nv_an");
        txtPassword.setText("123456");
        setStatus("#1B5E8A", "Đã điền tài khoản Nhân viên (Phạm Văn An).");
    }

    @FXML
    private void handleFillManager() {
        txtUsername.setText("quanly1");
        txtPassword.setText("123456");
        setStatus("#B45309", "Đã điền tài khoản Quản lý chi nhánh (Trần Thị Mai Anh).");
    }

    @FXML
    private void handleFillLeader() {
        txtUsername.setText("lanhdao");
        txtPassword.setText("123456");
        setStatus("#147A4D", "Đã điền tài khoản Lãnh đạo chuỗi (Nguyễn Minh Tuấn).");
    }

    @FXML
    private void handleLogin() {
        String ip = txtServerIp.getText().trim();
        String user = txtUsername.getText().trim();
        String pass = txtPassword.getText();
        if (ip.isEmpty() || user.isEmpty() || pass.isEmpty()) {
            setStatus("#C0392B", "Vui lòng nhập đầy đủ IP máy chủ, tên đăng nhập và mật khẩu.");
            return;
        }
        int port;
        try {
            port = Integer.parseInt(txtPort.getText().trim());
        } catch (NumberFormatException ex) {
            setStatus("#C0392B", "Cổng WebSocket không hợp lệ.");
            return;
        }

        btnLogin.setDisable(true);
        setStatus("#1B5E8A", "Đang kết nối tới ws://" + ip + ":" + port + " ...");

        try {
            client = new ShiftWebSocketClient(ip, port, new ShiftWebSocketClient.ClientListener() {
                @Override
                public void onConnected() {
                    // ShiftWebSocketClient gọi trên Swing EDT -> bắt buộc chuyển về JavaFX Application Thread
                    Platform.runLater(() -> {
                        setStatus("#147A4D", "Đã kết nối WebSocket! Đang xác thực tài khoản...");
                        WsMessage req = new WsMessage("LOGIN");
                        req.username = user;
                        req.password = pass;
                        client.sendMessage(req);
                    });
                }

                @Override
                public void onMessageReceived(WsMessage msg) {
                    Platform.runLater(() -> {
                        if ("LOGIN".equals(msg.action)) {
                            if ("OK".equals(msg.status) && msg.user != null) {
                                openDashboard(msg, ip + ":" + port);
                            } else {
                                setStatus("#C0392B", msg.message == null ? "Đăng nhập thất bại." : msg.message);
                                btnLogin.setDisable(false);
                                if (client != null) client.close();
                            }
                        }
                    });
                }

                @Override
                public void onDisconnected(String reason) {
                    Platform.runLater(() -> btnLogin.setDisable(false));
                }

                @Override
                public void onErrorOccurred(String error) {
                    Platform.runLater(() -> {
                        setStatus("#C0392B", "Không kết nối được Server: " + error);
                        btnLogin.setDisable(false);
                    });
                }
            });
            client.connect();
        } catch (Exception ex) {
            setStatus("#C0392B", "Lỗi kết nối: " + ex.getMessage());
            btnLogin.setDisable(false);
        }
    }

    private void openDashboard(WsMessage loginOk, String serverAddr) {
        try {
            FxApp.LoadedView loaded = FxApp.loadView("/coffeeshift/fe/fx/view/DashboardView.fxml");
            FxDashboardController dash = (FxDashboardController) loaded.controller;
            Stage stage = new Stage();
            dash.initSession(stage, client, loginOk.user, loginOk.dashboard, serverAddr);
            stage.setTitle("Sài Gòn Brew Dashboard [" + loginOk.user.roleName + "] — " + loginOk.user.fullName);
            stage.setScene(loaded.scene);
            stage.setMinWidth(1080);
            stage.setMinHeight(680);
            stage.centerOnScreen();
            stage.show();

            Stage loginStage = (Stage) btnLogin.getScene().getWindow();
            loginStage.close();
        } catch (Exception ex) {
            setStatus("#C0392B", "Lỗi mở Dashboard: " + ex.getMessage());
            btnLogin.setDisable(false);
        }
    }

    @FXML
    private void handleClose() {
        if (client != null && client.isOpen()) {
            client.close();
        }
        ((Stage) btnClose.getScene().getWindow()).close();
    }

    private void setStatus(String hexColor, String text) {
        lblStatus.setStyle("-fx-text-fill: " + hexColor + "; -fx-font-weight: bold; -fx-font-size: 11.5px;");
        lblStatus.setText(text);
    }
}
