package coffeeshift.be.fx;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.db.DemoMemoryShiftStore;
import coffeeshift.be.db.ShiftStore;
import coffeeshift.be.db.SqlServerShiftStore;
import coffeeshift.be.net.ShiftWebSocketServer;
import coffeeshift.be.net.WebPortalHttpServer;
import coffeeshift.be.security.TlsHelper;
import java.awt.Desktop;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.StackPane;
import javax.net.ssl.SSLContext;

// Bộ điều khiển JavaFX 25 cho Backend Server V2 tích hợp tách cà phê 3D xoay tương tác
public class ServerFxController {
    @FXML private StackPane cup3dHost;
    @FXML private Label lblStatus;
    @FXML private Label lblWsUrl;
    @FXML private Label lblClientsCount;
    @FXML private TextField txtDbHost;
    @FXML private TextField txtDbPort;
    @FXML private TextField txtDbName;
    @FXML private CheckBox chkWindowsAuth;
    @FXML private TextField txtDbUser;
    @FXML private PasswordField txtDbPass;
    @FXML private ComboBox<String> cmbDisplayHost;
    @FXML private TextField txtWsPort;
    @FXML private TextField txtHttpPort;
    @FXML private CheckBox chkTls;
    @FXML private TextField txtWebUrl;
    @FXML private Button btnStartSql;
    @FXML private Button btnStartDemo;
    @FXML private Button btnStop;
    @FXML private ListView<String> lstClients;
    @FXML private TextArea txtLog;

    private ShiftWebSocketServer wsServer;
    private WebPortalHttpServer webServer;

    // Khởi tạo màn hình JavaFX: nhúng tách cà phê 3D và nạp cấu hình
    @FXML
    public void initialize() {
        // Nhúng mô hình tách cà phê 3D thuần JavaFX 25 (có hơi nóng bay lên và xoay kéo chuột)
        cup3dHost.getChildren().setAll(CoffeeCup3D.create(156, 126, 0.72, true));
        loadConfigToForm();
        handleRefreshLinks();
        cmbDisplayHost.getEditor().textProperty().addListener((o, a, b) -> handleRefreshLinks());
        txtWsPort.textProperty().addListener((o, a, b) -> handleRefreshLinks());
        txtHttpPort.textProperty().addListener((o, a, b) -> handleRefreshLinks());
    }

    // Đọc file db.properties và nạp danh sách IP Wi-Fi vào form
    private void loadConfigToForm() {
        DbConfig cfg = DbConfig.loadDefault();
        txtDbHost.setText(cfg.host);
        txtDbPort.setText(String.valueOf(cfg.port));
        txtDbName.setText(cfg.database);
        chkWindowsAuth.setSelected(cfg.integratedSecurity);
        txtDbUser.setText(cfg.user);
        txtDbPass.setText(cfg.password);
        txtWsPort.setText(String.valueOf(cfg.wsPort));
        txtHttpPort.setText(String.valueOf(cfg.httpPort));
        chkTls.setSelected(cfg.tlsEnabled);

        cmbDisplayHost.getItems().clear();
        cmbDisplayHost.getItems().add("localhost");
        for (String ip : ShiftWebSocketServer.getLanIpAddresses()) {
            if (!"localhost".equalsIgnoreCase(ip) && !"127.0.0.1".equals(ip)) {
                cmbDisplayHost.getItems().add(ip);
            }
        }
        String host = (cfg.displayHost == null || cfg.displayHost.isBlank()) ? "localhost" : cfg.displayHost;
        cmbDisplayHost.setValue(host);
        cmbDisplayHost.getEditor().setText(host);
        handleToggleAuth();
    }

    // Đọc thông số người dùng nhập trên form thành đối tượng DbConfig
    private DbConfig readConfigFromForm() {
        DbConfig cfg = DbConfig.loadDefault();
        cfg.host = txtDbHost.getText().trim();
        cfg.port = parseInt(txtDbPort.getText(), 1433);
        cfg.database = txtDbName.getText().trim();
        cfg.integratedSecurity = chkWindowsAuth.isSelected();
        cfg.user = txtDbUser.getText().trim();
        cfg.password = txtDbPass.getText();
        cfg.wsPort = parseInt(txtWsPort.getText(), 8887);
        cfg.httpPort = parseInt(txtHttpPort.getText(), 8080);
        cfg.tlsEnabled = chkTls.isSelected();
        String host = cmbDisplayHost.getEditor().getText();
        cfg.displayHost = (host == null || host.isBlank()) ? "localhost" : host.trim();
        return cfg;
    }

    // Bật/tắt ô SQL User/Pass khi chuyển chế độ Windows Auth
    @FXML
    private void handleToggleAuth() {
        boolean sqlLogin = !chkWindowsAuth.isSelected();
        txtDbUser.setDisable(!sqlLogin);
        txtDbPass.setDisable(!sqlLogin);
    }

    // Tự cập nhật link Web FE và WebSocket khi đổi IP/Host hoặc bật TLS
    @FXML
    private void handleRefreshLinks() {
        String host = cmbDisplayHost.getEditor().getText();
        if (host == null || host.isBlank()) host = "localhost";
        int httpPort = parseInt(txtHttpPort.getText(), 8080);
        int wsPort = parseInt(txtWsPort.getText(), 8887);
        boolean tls = chkTls.isSelected();
        txtWebUrl.setText((tls ? "https://" : "http://") + host.trim() + ":" + httpPort);
        lblWsUrl.setText((tls ? "wss://" : "ws://") + host.trim() + ":" + wsPort);
    }

    // Lưu cấu hình hiện tại xuống file db.properties
    @FXML
    private void handleSaveConfig() {
        readConfigFromForm().saveDefault();
        handleRefreshLinks();
        appendLog("Đã lưu cấu hình vào db.properties.");
    }

    // Bấm nút khởi động Server kết nối SQL Server thật
    @FXML
    private void handleStartSql() {
        startBackend(true);
    }

    // Bấm nút khởi động Server ở chế độ Demo RAM
    @FXML
    private void handleStartDemo() {
        startBackend(false);
    }

    // Bấm nút dừng toàn bộ Server
    @FXML
    private void handleStop() {
        stopBackend();
    }

    // Mở trình duyệt mặc định truy cập vào link Web FE
    @FXML
    private void handleOpenWeb() {
        handleRefreshLinks();
        try {
            Desktop.getDesktop().browse(new URI(txtWebUrl.getText().trim()));
        } catch (Exception ex) {
            appendLog("Không mở được trình duyệt: " + ex.getMessage());
        }
    }

    // Sao chép link Web FE vào Clipboard
    @FXML
    private void handleCopyUrl() {
        handleRefreshLinks();
        String url = txtWebUrl.getText().trim();
        ClipboardContent cc = new ClipboardContent();
        cc.putString(url);
        Clipboard.getSystemClipboard().setContent(cc);
        appendLog("Đã copy link Web FE: " + url);
    }

    // Khởi chạy WebSocket Server + WebPortalHttpServer trên luồng nền
    private void startBackend(boolean useSqlServer) {
        if (wsServer != null) return;
        DbConfig cfg = readConfigFromForm();
        cfg.saveDefault();
        handleRefreshLinks();
        setRunningState(true);
        appendLog("Đang khởi động Backend MalzahaCoffe...");

        new Thread(() -> {
            try {
                ShiftStore store;
                if (useSqlServer) {
                    SqlServerShiftStore sqlStore = new SqlServerShiftStore(cfg);
                    sqlStore.testConnection();
                    store = sqlStore;
                } else {
                    store = new DemoMemoryShiftStore();
                }

                SSLContext sslContext = null;
                if (cfg.tlsEnabled) {
                    appendLog("Đang khởi tạo chứng chỉ TLS PKCS12 cho wss:// và https://...");
                    List<String> sans = new ArrayList<>(ShiftWebSocketServer.getLanIpAddresses());
                    sans.add(cfg.displayHost);
                    sslContext = TlsHelper.createOrLoadSslContext(cfg.keystorePath, cfg.keystorePassword, sans);
                }

                ShiftWebSocketServer ws = new ShiftWebSocketServer(cfg.wsPort, store, cfg, new ShiftWebSocketServer.ServerEventListener() {
                    // Ghi nhận log sự kiện từ WebSocket Server
                    @Override
                    public void onLog(String message) {
                        appendLog(message);
                    }

                    // Cập nhật danh sách thiết bị đang online khi có Client vào/ra
                    @Override
                    public void onClientsChanged(List<String> clientSummaries) {
                        Platform.runLater(() -> {
                            lstClients.getItems().setAll(clientSummaries);
                            lblClientsCount.setText("Thiết bị đang kết nối (" + clientSummaries.size() + ")");
                        });
                    }
                });
                if (cfg.tlsEnabled && sslContext != null) {
                    ws.enableTls(sslContext);
                }
                ws.start();

                WebPortalHttpServer web = new WebPortalHttpServer(cfg.httpPort, cfg.wsPort, cfg.tlsEnabled, sslContext);
                web.start();

                wsServer = ws;
                webServer = web;
                Platform.runLater(() -> {
                    setStatusBadge("● ĐANG CHẠY", "status-running");
                    appendLog("Cổng Web FE sẵn sàng tại: " + txtWebUrl.getText());
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    setRunningState(false);
                    setStatusBadge("● LỖI KHỞI ĐỘNG", "status-error");
                    appendLog("[LỖI] " + ex.getMessage());
                    Alert a = new Alert(Alert.AlertType.ERROR,
                            "Không thể khởi động Server:\n" + ex.getMessage()
                                    + "\n\nMẹo: Bạn có thể bấm 'Chạy Demo RAM' nếu chưa bật SQL Server.");
                    a.setHeaderText("Lỗi khởi động Backend");
                    a.show();
                });
            }
        }, "fx-server-boot").start();
    }

    // Dừng WebSocket Server và WebPortalHttpServer an toàn
    public void stopBackend() {
        try {
            if (webServer != null) { webServer.stop(); webServer = null; }
            if (wsServer != null) { wsServer.stop(1000); wsServer = null; }
        } catch (Exception ex) {
            appendLog("Lỗi khi dừng Server: " + ex.getMessage());
        }
        Platform.runLater(() -> {
            lstClients.getItems().clear();
            lblClientsCount.setText("Thiết bị đang kết nối (0)");
            setStatusBadge("● ĐÃ DỪNG", "status-idle");
            setRunningState(false);
            appendLog("Đã dừng toàn bộ WebSocket Server & Web FE Server.");
        });
    }

    // Bật/tắt các nút bấm tùy theo trạng thái Server đang chạy hay dừng
    private void setRunningState(boolean running) {
        btnStartSql.setDisable(running);
        btnStartDemo.setDisable(running);
        btnStop.setDisable(!running);
        txtWsPort.setDisable(running);
        txtHttpPort.setDisable(running);
        chkTls.setDisable(running);
    }

    // Đổi chữ và màu nhãn trạng thái Server (Đang chạy / Đã dừng / Lỗi)
    private void setStatusBadge(String text, String styleClass) {
        lblStatus.setText(text);
        lblStatus.getStyleClass().removeAll("status-idle", "status-running", "status-error");
        lblStatus.getStyleClass().add(styleClass);
    }

    // Nối dòng log mới vào khung console trên giao diện
    private void appendLog(String line) {
        Platform.runLater(() -> {
            txtLog.appendText(line + "\n");
            txtLog.setScrollTop(Double.MAX_VALUE);
        });
    }

    // Chuyển chuỗi sang số nguyên, lỗi thì trả về giá trị mặc định
    private static int parseInt(String val, int fallback) {
        try { return Integer.parseInt(val.trim()); } catch (Exception e) { return fallback; }
    }
}
