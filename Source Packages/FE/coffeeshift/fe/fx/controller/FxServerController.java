package coffeeshift.fe.fx.controller;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.db.DemoMemoryShiftStore;
import coffeeshift.be.db.ShiftStore;
import coffeeshift.be.db.SqlServerShiftStore;
import coffeeshift.fe.fx.FxApp;
import coffeeshift.fe.fx.component.FxAnimations;
import coffeeshift.be.net.ShiftWebSocketServer;
import coffeeshift.be.net.StaffWebPortalServer;
import java.util.List;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;

// Controller Máy chủ JavaFX: cấu hình SQL Server 3NF, bật/tắt WebSocket Server và xem Client LAN + log realtime
public class FxServerController {
    @FXML private TextField txtSqlHost;
    @FXML private TextField txtSqlPort;
    @FXML private TextField txtDbName;
    @FXML private TextField txtWsPort;
    @FXML private CheckBox chkWinAuth;
    @FXML private TextField txtSqlUser;
    @FXML private PasswordField txtSqlPass;
    @FXML private CheckBox chkDemoMode;
    @FXML private Button btnStart;
    @FXML private Button btnStop;
    @FXML private Label lblServerStatus;
    @FXML private Label lblEndpoint;
    @FXML private Label lblClientCount;
    @FXML private ListView<String> lstClients;
    @FXML private TextArea txtLog;

    private ShiftWebSocketServer wsServer;
    private StaffWebPortalServer webPortal;
    private static final int WEB_PORT = 8080;
    private final ObservableList<String> clients = FXCollections.observableArrayList();
    private final FxAnimations.PulseDot statusPulse = new FxAnimations.PulseDot(Color.web("#B42318"), false);

    @FXML
    public void initialize() {
        lblServerStatus.setGraphic(statusPulse);
        lblServerStatus.setGraphicTextGap(7);
        lstClients.setItems(clients);
        // Renderer hiển thị chấm xanh online trước mỗi máy Client LAN
        lstClients.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    Circle dot = new Circle(4.5, Color.web("#1B7F5C"));
                    setGraphic(dot);
                    setGraphicTextGap(9);
                    setText(item);
                    setStyle("-fx-font-size: 12px; -fx-text-fill: #2C1810;");
                }
            }
        });
        loadConfigToUi();
    }

    private void loadConfigToUi() {
        DbConfig cfg = DbConfig.loadDefault();
        txtSqlHost.setText(cfg.host);
        txtSqlPort.setText(String.valueOf(cfg.port));
        txtDbName.setText(cfg.database);
        txtWsPort.setText(String.valueOf(cfg.wsPort));
        chkWinAuth.setSelected(cfg.integratedSecurity);
        txtSqlUser.setText(cfg.user);
        txtSqlPass.setText(cfg.password);
    }

    @FXML
    private void handleStart() {
        startServer(false);
    }

    public void startServer(boolean forceDemoMode) {
        if (forceDemoMode) {
            chkDemoMode.setSelected(true);
        }
        try {
            DbConfig cfg = new DbConfig();
            cfg.host = txtSqlHost.getText().trim();
            cfg.port = Integer.parseInt(txtSqlPort.getText().trim());
            cfg.database = txtDbName.getText().trim();
            cfg.wsPort = Integer.parseInt(txtWsPort.getText().trim());
            cfg.integratedSecurity = chkWinAuth.isSelected();
            cfg.user = txtSqlUser.getText().trim();
            cfg.password = txtSqlPass.getText();
            cfg.saveDefault();

            ShiftStore store;
            if (chkDemoMode.isSelected()) {
                store = new DemoMemoryShiftStore();
            } else {
                SqlServerShiftStore sqlStore = new SqlServerShiftStore(cfg);
                sqlStore.testConnection();
                store = sqlStore;
            }

            wsServer = new ShiftWebSocketServer(cfg.wsPort, store, new ShiftWebSocketServer.ServerEventListener() {
                @Override
                public void onLog(String message) {
                    Platform.runLater(() -> {
                        txtLog.appendText(message + "\n");
                        txtLog.positionCaret(txtLog.getLength());
                    });
                }

                @Override
                public void onClientsChanged(List<String> clientSummaries) {
                    Platform.runLater(() -> {
                        clients.setAll(clientSummaries);
                        lblClientCount.setText(String.valueOf(clientSummaries.size()));
                    });
                }
            });
            wsServer.start();

            // Khởi động song song Cổng Web Nhân viên (HTTP 8080) để nhân viên vào bằng trình duyệt/điện thoại
            webPortal = new StaffWebPortalServer(WEB_PORT, cfg.wsPort);
            webPortal.start();

            String lanIp = ShiftWebSocketServer.getLanIpAddresses().get(0);
            lblServerStatus.setText("Đang chạy");
            lblServerStatus.getStyleClass().setAll("status-online");
            statusPulse.setActive(true, Color.web("#147A4D"));
            lblEndpoint.setText("ws://" + lanIp + ":" + cfg.wsPort + "  |  Web: http://" + lanIp + ":" + WEB_PORT);
            txtLog.appendText("[Web Portal] Mở cổng Web Nhân viên tại http://" + lanIp + ":" + WEB_PORT + " (và http://localhost:" + WEB_PORT + ")\n");
            btnStart.setDisable(true);
            btnStop.setDisable(false);
        } catch (Exception ex) {
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.setTitle("Lỗi khởi động Server");
            alert.setHeaderText("Không thể khởi động WebSocket Server");
            alert.setContentText(ex.getMessage()
                    + "\n\nGợi ý: Nếu SQL Server chưa bật TCP/IP cổng 1433, hãy chạy Database\\enable_sqlserver_tcp.ps1 (Administrator) hoặc tích 'Demo RAM'.");
            alert.showAndWait();
        }
    }

    @FXML
    private void handleStop() {
        stopServer();
    }

    // Dừng server an toàn khi bấm nút Dừng hoặc đóng cửa sổ ServerView
    public void stopServer() {
        try {
            if (webPortal != null) {
                webPortal.stop();
                webPortal = null;
            }
            if (wsServer != null) {
                wsServer.stop(1000);
                wsServer = null;
            }
        } catch (Exception ignored) {
        }
        clients.clear();
        lblClientCount.setText("0");
        lblServerStatus.setText("Đã dừng");
        lblServerStatus.getStyleClass().setAll("status-offline");
        statusPulse.setActive(false, Color.web("#B42318"));
        lblEndpoint.setText("Chưa chạy");
        btnStart.setDisable(false);
        btnStop.setDisable(true);
    }

    @FXML
    private void handleOpenClient() {
        try {
            FxApp.LoadedView loaded = FxApp.loadView("/coffeeshift/fe/fx/view/LoginView.fxml");
            FxLoginController ctrl = (FxLoginController) loaded.controller;
            String lanIp = ShiftWebSocketServer.getLanIpAddresses().get(0);
            int port = 8887;
            try {
                port = Integer.parseInt(txtWsPort.getText().trim());
            } catch (NumberFormatException ignored) {
            }
            ctrl.presetConnection(lanIp, port, "nv_an");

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
    private void handleClearLog() {
        txtLog.clear();
    }

    // Helper hiển thị trạng thái đẹp cho kiểm chứng chụp ảnh màn hình
    public void populatePreviewState(String endpoint, List<String> clientSummaries, String logText) {
        lblServerStatus.setText("Đang chạy");
        lblServerStatus.getStyleClass().setAll("status-online");
        statusPulse.setActive(true, Color.web("#147A4D"));
        lblEndpoint.setText(endpoint);
        clients.setAll(clientSummaries);
        lblClientCount.setText(String.valueOf(clientSummaries.size()));
        txtLog.setText(logText);
        btnStart.setDisable(true);
        btnStop.setDisable(false);
    }
}
