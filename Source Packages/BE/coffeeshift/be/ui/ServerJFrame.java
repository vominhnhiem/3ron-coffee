package coffeeshift.be.ui;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.db.DemoMemoryShiftStore;
import coffeeshift.be.db.ShiftStore;
import coffeeshift.be.db.SqlServerShiftStore;
import coffeeshift.be.net.ShiftWebSocketServer;
import coffeeshift.be.net.WebPortalHttpServer;
import coffeeshift.be.security.TlsHelper;
import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.themes.FlatMacLightLaf;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.net.URI;
import java.util.List;
import javax.net.ssl.SSLContext;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

// Cửa sổ điều khiển Backend Server bằng NetBeans Swing JFrame Form (mở được tab Design kéo thả .form)
// Hỗ trợ chuyển nhanh giữa localhost <-> IP Wi-Fi LAN <-> IP/Domain Cloud, bật/tắt TLS (wss/https) và nhúng Web FE
public class ServerJFrame extends javax.swing.JFrame {

    private ShiftWebSocketServer wsServer;
    private WebPortalHttpServer webServer;
    private final DefaultListModel<String> clientsModel = new DefaultListModel<>();

    public ServerJFrame() {
        initComponents();
        applyModernTheme();
        setLocationRelativeTo(null);
        lstClients.setModel(clientsModel);
        loadConfigToForm();
        refreshShareLinks();
    }

    // Áp dụng giao diện hiện đại FlatLaf (bo góc, nút màu tương phản cao, card sạch sẽ — vẫn giữ nguyên tab Design .form)
    private void applyModernTheme() {
        Color canvas = new Color(250, 246, 240);
        Color cardBg = Color.WHITE;
        Color borderCol = new Color(229, 217, 202);
        getContentPane().setBackground(canvas);

        pnlConfig.setBackground(cardBg);
        pnlActions.setBackground(cardBg);
        pnlClients.setBackground(cardBg);
        pnlLog.setBackground(cardBg);
        splitMain.setBackground(canvas);
        splitMain.setBorder(null);

        pnlConfig.putClientProperty(FlatClientProperties.STYLE, "arc: 16; background: #FFFFFF");
        pnlActions.putClientProperty(FlatClientProperties.STYLE, "arc: 16; background: #FFFFFF");
        pnlClients.setBorder(BorderFactory.createLineBorder(borderCol, 1, true));
        pnlLog.setBorder(BorderFactory.createLineBorder(borderCol, 1, true));

        // Nút hành động nổi bật, rõ chữ (không bị Windows Classic ghi đè màu)
        btnStartSql.putClientProperty(FlatClientProperties.STYLE,
                "arc: 10; background: #15803D; foreground: #FFFFFF; hoverBackground: #166534; focusedBackground: #166534; borderWidth: 0; margin: 6,14,6,14");
        btnStartDemo.putClientProperty(FlatClientProperties.STYLE,
                "arc: 10; background: #F4EDE3; foreground: #241610; hoverBackground: #E7D9C6; borderColor: #D8C7B4; margin: 6,12,6,12");
        btnStop.putClientProperty(FlatClientProperties.STYLE,
                "arc: 10; background: #DC2626; foreground: #FFFFFF; hoverBackground: #B91C1C; disabledBackground: #FCA5A5; disabledText: #FFFFFF; borderWidth: 0; margin: 6,14,6,14");
        btnOpenWeb.putClientProperty(FlatClientProperties.STYLE,
                "arc: 10; background: #B45309; foreground: #FFFFFF; hoverBackground: #92400E; borderWidth: 0; margin: 6,12,6,12");
        btnCopyUrl.putClientProperty(FlatClientProperties.STYLE,
                "arc: 10; background: #FFFFFF; foreground: #241610; hoverBackground: #F4EDE3; borderColor: #D8C7B4; margin: 6,12,6,12");
        btnSaveConfig.putClientProperty(FlatClientProperties.STYLE,
                "arc: 10; background: #241610; foreground: #FAF6F0; hoverBackground: #3D251B; borderWidth: 0; margin: 5,12,5,12");

        Cursor hand = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);
        btnStartSql.setCursor(hand);
        btnStartDemo.setCursor(hand);
        btnStop.setCursor(hand);
        btnOpenWeb.setCursor(hand);
        btnCopyUrl.setCursor(hand);
        btnSaveConfig.setCursor(hand);

        // Bo góc các ô nhập liệu & terminal log
        String inputStyle = "arc: 10; padding: 3,8,3,8";
        txtDbHost.putClientProperty(FlatClientProperties.STYLE, inputStyle);
        txtDbPort.putClientProperty(FlatClientProperties.STYLE, inputStyle);
        txtDbName.putClientProperty(FlatClientProperties.STYLE, inputStyle);
        txtDbUser.putClientProperty(FlatClientProperties.STYLE, inputStyle);
        txtDbPass.putClientProperty(FlatClientProperties.STYLE, inputStyle);
        txtWsPort.putClientProperty(FlatClientProperties.STYLE, inputStyle);
        txtHttpPort.putClientProperty(FlatClientProperties.STYLE, inputStyle);
        txtWebUrl.putClientProperty(FlatClientProperties.STYLE, "arc: 10; background: #FAF6F0; foreground: #15803D; padding: 4,10,4,10");
        cmbDisplayHost.putClientProperty(FlatClientProperties.STYLE, "arc: 10");

        lblStatus.setOpaque(true);
        lblStatus.setBackground(new Color(56, 34, 24));
        lblStatus.setBorder(BorderFactory.createEmptyBorder(6, 14, 6, 14));
        lblStatus.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        lblStatus.putClientProperty(FlatClientProperties.STYLE, "arc: 999");

        txtLog.setMargin(new Insets(10, 12, 10, 12));
        lstClients.setFixedCellHeight(30);
        lstClients.setBackground(Color.WHITE);
        scrollClients.setBorder(null);
        scrollLog.setBorder(null);
    }

    // Nạp cấu hình từ db.properties và tự dò danh sách IP Wi-Fi LAN vào ô chọn Host/IP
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

        cmbDisplayHost.removeAllItems();
        cmbDisplayHost.addItem("localhost");
        for (String ip : ShiftWebSocketServer.getLanIpAddresses()) {
            if (!"localhost".equalsIgnoreCase(ip) && !"127.0.0.1".equals(ip)) {
                cmbDisplayHost.addItem(ip);
            }
        }
        if (cfg.displayHost != null && !cfg.displayHost.isBlank()) {
            cmbDisplayHost.setSelectedItem(cfg.displayHost);
        }
        toggleDbAuthFields();
    }

    // Đọc thông số người dùng nhập trên form thành đối tượng DbConfig
    private DbConfig readConfigFromForm() {
        DbConfig cfg = DbConfig.loadDefault();
        cfg.host = txtDbHost.getText().trim();
        cfg.port = parseInt(txtDbPort.getText(), 1433);
        cfg.database = txtDbName.getText().trim();
        cfg.integratedSecurity = chkWindowsAuth.isSelected();
        cfg.user = txtDbUser.getText().trim();
        cfg.password = new String(txtDbPass.getPassword());
        cfg.wsPort = parseInt(txtWsPort.getText(), 8887);
        cfg.httpPort = parseInt(txtHttpPort.getText(), 8080);
        cfg.tlsEnabled = chkTls.isSelected();
        Object hostObj = cmbDisplayHost.getEditor().getItem();
        cfg.displayHost = (hostObj == null || hostObj.toString().isBlank()) ? "localhost" : hostObj.toString().trim();
        return cfg;
    }

    // Bật/tắt ô User/Password SQL khi tick Windows Auth
    private void toggleDbAuthFields() {
        boolean sqlLogin = !chkWindowsAuth.isSelected();
        txtDbUser.setEnabled(sqlLogin);
        txtDbPass.setEnabled(sqlLogin);
    }

    // Cập nhật tức thì đường dẫn Web FE & WebSocket theo Host/IP người dùng đang chọn hoặc nhập
    private void refreshShareLinks() {
        Object hostObj = cmbDisplayHost.getEditor().getItem();
        String host = (hostObj == null || hostObj.toString().isBlank()) ? "localhost" : hostObj.toString().trim();
        int httpPort = parseInt(txtHttpPort.getText(), 8080);
        int wsPort = parseInt(txtWsPort.getText(), 8887);
        boolean tls = chkTls.isSelected();
        String webUrl = (tls ? "https://" : "http://") + host + ":" + httpPort;
        String wsUrl = (tls ? "wss://" : "ws://") + host + ":" + wsPort;
        txtWebUrl.setText(webUrl);
        lblWsUrl.setText("WebSocket Endpoint: " + wsUrl);
    }

    // Khởi động đồng thời WebSocket Server (BE) + WebPortal HTTP/HTTPS Server (FE)
    private void startBackend(boolean useSqlServer) {
        if (wsServer != null) {
            appendLog("Server đang chạy rồi. Bấm 'Dừng Server' trước nếu muốn đổi cấu hình.");
            return;
        }
        DbConfig cfg = readConfigFromForm();
        cfg.saveDefault();
        refreshShareLinks();
        setControlsRunning(true);
        appendLog("Đang khởi động Backend baron-coffee...");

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
                    List<String> sans = new java.util.ArrayList<>(ShiftWebSocketServer.getLanIpAddresses());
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
                        SwingUtilities.invokeLater(() -> {
                            clientsModel.clear();
                            for (String item : clientSummaries) {
                                clientsModel.addElement(item);
                            }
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
                SwingUtilities.invokeLater(() -> {
                    lblStatus.setText("● ĐANG CHẠY (" + (cfg.tlsEnabled ? "HTTPS/WSS TLS" : "HTTP/WS LAN") + ")");
                    lblStatus.setForeground(new java.awt.Color(134, 239, 172));
                    lblStatus.setBackground(new java.awt.Color(20, 83, 45));
                    appendLog("Cổng Web FE sẵn sàng tại: " + txtWebUrl.getText());
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    setControlsRunning(false);
                    lblStatus.setText("LỖI KHỞI ĐỘNG");
                    lblStatus.setForeground(new java.awt.Color(220, 38, 38));
                    appendLog("[LỖI] " + ex.getMessage());
                    JOptionPane.showMessageDialog(ServerJFrame.this,
                            "Không thể khởi động Server:\n" + ex.getMessage()
                                    + "\n\nMẹo: Nếu chưa bật SQL Server TCP/IP, bạn có thể bấm 'Chạy Demo RAM'.",
                            "Lỗi khởi động Backend", JOptionPane.ERROR_MESSAGE);
                });
            }
        }, "server-boot").start();
    }

    // Dừng WebSocket Server và WebPortalHttpServer an toàn
    private void stopBackend() {
        try {
            if (webServer != null) {
                webServer.stop();
                webServer = null;
            }
            if (wsServer != null) {
                wsServer.stop(1000);
                wsServer = null;
            }
        } catch (Exception ex) {
            appendLog("Lỗi khi dừng Server: " + ex.getMessage());
        }
        clientsModel.clear();
        lblClientsCount.setText("Thiết bị đang kết nối (0)");
        lblStatus.setText("● ĐÃ DỪNG");
        lblStatus.setForeground(new java.awt.Color(253, 224, 71));
        lblStatus.setBackground(new java.awt.Color(56, 34, 24));
        setControlsRunning(false);
        appendLog("Đã dừng toàn bộ WebSocket Server & Web FE Server.");
    }

    // Khóa các ô cấu hình cổng và nút Start khi Server đang chạy
    private void setControlsRunning(boolean running) {
        btnStartSql.setEnabled(!running);
        btnStartDemo.setEnabled(!running);
        btnStop.setEnabled(running);
        txtWsPort.setEnabled(!running);
        txtHttpPort.setEnabled(!running);
        chkTls.setEnabled(!running);
    }

    // Nối dòng log mới vào khung console trên giao diện
    private void appendLog(String line) {
        SwingUtilities.invokeLater(() -> {
            txtLog.append(line + "\n");
            txtLog.setCaretPosition(txtLog.getDocument().getLength());
        });
    }

    // Chuyển chuỗi sang số nguyên, lỗi thì trả về giá trị mặc định
    private static int parseInt(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    /**
     * This method is called from within the constructor to initialize the form.
     * WARNING: Do NOT modify this code. The content of this method is always
     * regenerated by the Form Editor.
     */
    @SuppressWarnings("unchecked")
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        pnlHeader = new javax.swing.JPanel();
        lblTitle = new javax.swing.JLabel();
        lblSubtitle = new javax.swing.JLabel();
        lblStatus = new javax.swing.JLabel();
        pnlConfig = new javax.swing.JPanel();
        lblDbHost = new javax.swing.JLabel();
        txtDbHost = new javax.swing.JTextField();
        lblDbPort = new javax.swing.JLabel();
        txtDbPort = new javax.swing.JTextField();
        lblDbName = new javax.swing.JLabel();
        txtDbName = new javax.swing.JTextField();
        chkWindowsAuth = new javax.swing.JCheckBox();
        lblDbUser = new javax.swing.JLabel();
        txtDbUser = new javax.swing.JTextField();
        lblDbPass = new javax.swing.JLabel();
        txtDbPass = new javax.swing.JPasswordField();
        lblHostSwitch = new javax.swing.JLabel();
        cmbDisplayHost = new javax.swing.JComboBox<>();
        lblWsPort = new javax.swing.JLabel();
        txtWsPort = new javax.swing.JTextField();
        lblHttpPort = new javax.swing.JLabel();
        txtHttpPort = new javax.swing.JTextField();
        chkTls = new javax.swing.JCheckBox();
        btnSaveConfig = new javax.swing.JButton();
        pnlActions = new javax.swing.JPanel();
        btnStartSql = new javax.swing.JButton();
        btnStartDemo = new javax.swing.JButton();
        btnStop = new javax.swing.JButton();
        lblWebUrlLabel = new javax.swing.JLabel();
        txtWebUrl = new javax.swing.JTextField();
        btnOpenWeb = new javax.swing.JButton();
        btnCopyUrl = new javax.swing.JButton();
        lblWsUrl = new javax.swing.JLabel();
        splitMain = new javax.swing.JSplitPane();
        pnlClients = new javax.swing.JPanel();
        lblClientsCount = new javax.swing.JLabel();
        scrollClients = new javax.swing.JScrollPane();
        lstClients = new javax.swing.JList<>();
        pnlLog = new javax.swing.JPanel();
        lblLogTitle = new javax.swing.JLabel();
        scrollLog = new javax.swing.JScrollPane();
        txtLog = new javax.swing.JTextArea();

        setDefaultCloseOperation(javax.swing.WindowConstants.EXIT_ON_CLOSE);
        setTitle("baron-coffee — Máy Chủ Quản Lý Ca Trực");
        setMinimumSize(new java.awt.Dimension(980, 680));
        addWindowListener(new java.awt.event.WindowAdapter() {
            public void windowClosing(java.awt.event.WindowEvent evt) {
                formWindowClosing(evt);
            }
        });

        pnlHeader.setBackground(new java.awt.Color(44, 26, 18));
        pnlHeader.setBorder(javax.swing.BorderFactory.createEmptyBorder(14, 18, 14, 18));

        lblTitle.setFont(new java.awt.Font("Segoe UI", 1, 20)); // NOI18N
        lblTitle.setForeground(new java.awt.Color(250, 247, 242));
        lblTitle.setText("BARON-COFFEE — MÁY CHỦ QUẢN LÝ CA TRỰC");

        lblSubtitle.setFont(new java.awt.Font("Segoe UI", 0, 12)); // NOI18N
        lblSubtitle.setForeground(new java.awt.Color(214, 195, 178));
        lblSubtitle.setText("WebSocket RFC 6455 (JWT + TLS + Delta Sync)  |  SQL Server 3NF (10 bảng)  |  Embedded Web FE");

        lblStatus.setFont(new java.awt.Font("Segoe UI", 1, 13)); // NOI18N
        lblStatus.setForeground(new java.awt.Color(251, 191, 36));
        lblStatus.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
        lblStatus.setText("CHƯA KHỞI ĐỘNG");

        javax.swing.GroupLayout pnlHeaderLayout = new javax.swing.GroupLayout(pnlHeader);
        pnlHeader.setLayout(pnlHeaderLayout);
        pnlHeaderLayout.setHorizontalGroup(
            pnlHeaderLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(pnlHeaderLayout.createSequentialGroup()
                .addGroup(pnlHeaderLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                    .addComponent(lblTitle)
                    .addComponent(lblSubtitle))
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED, 180, Short.MAX_VALUE)
                .addComponent(lblStatus, javax.swing.GroupLayout.PREFERRED_SIZE, 240, javax.swing.GroupLayout.PREFERRED_SIZE))
        );
        pnlHeaderLayout.setVerticalGroup(
            pnlHeaderLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(pnlHeaderLayout.createSequentialGroup()
                .addGroup(pnlHeaderLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
                    .addComponent(lblTitle)
                    .addComponent(lblStatus))
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(lblSubtitle))
        );

        pnlConfig.setBorder(javax.swing.BorderFactory.createTitledBorder("Cấu hình SQL Server & Chuyển đổi Mạng (Localhost <-> IP LAN / Cloud)"));

        lblDbHost.setText("SQL Host:");

        txtDbHost.setText("localhost");

        lblDbPort.setText("Port:");

        txtDbPort.setText("1433");

        lblDbName.setText("Database:");

        txtDbName.setText("CoffeeShiftDB");

        chkWindowsAuth.setSelected(true);
        chkWindowsAuth.setText("Windows Auth");
        chkWindowsAuth.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                chkWindowsAuthActionPerformed(evt);
            }
        });

        lblDbUser.setText("SQL User:");

        txtDbUser.setText("sa");

        lblDbPass.setText("SQL Pass:");

        lblHostSwitch.setFont(new java.awt.Font("Segoe UI", 1, 12)); // NOI18N
        lblHostSwitch.setText("IP/Host triển khai:");

        cmbDisplayHost.setEditable(true);
        cmbDisplayHost.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cmbDisplayHostActionPerformed(evt);
            }
        });

        lblWsPort.setText("WS Port:");

        txtWsPort.setText("8887");

        lblHttpPort.setText("Web Port:");

        txtHttpPort.setText("8080");

        chkTls.setText("Bật mã hóa TLS (wss:// & https://)");
        chkTls.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                chkTlsActionPerformed(evt);
            }
        });

        btnSaveConfig.setText("Lưu cấu hình");
        btnSaveConfig.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnSaveConfigActionPerformed(evt);
            }
        });

        javax.swing.GroupLayout pnlConfigLayout = new javax.swing.GroupLayout(pnlConfig);
        pnlConfig.setLayout(pnlConfigLayout);
        pnlConfigLayout.setHorizontalGroup(
            pnlConfigLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(pnlConfigLayout.createSequentialGroup()
                .addContainerGap()
                .addGroup(pnlConfigLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                    .addGroup(pnlConfigLayout.createSequentialGroup()
                        .addComponent(lblDbHost)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(txtDbHost, javax.swing.GroupLayout.PREFERRED_SIZE, 140, javax.swing.GroupLayout.PREFERRED_SIZE)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                        .addComponent(lblDbPort)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(txtDbPort, javax.swing.GroupLayout.PREFERRED_SIZE, 60, javax.swing.GroupLayout.PREFERRED_SIZE)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                        .addComponent(lblDbName)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(txtDbName, javax.swing.GroupLayout.PREFERRED_SIZE, 120, javax.swing.GroupLayout.PREFERRED_SIZE)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                        .addComponent(chkWindowsAuth)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                        .addComponent(lblDbUser)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(txtDbUser, javax.swing.GroupLayout.PREFERRED_SIZE, 85, javax.swing.GroupLayout.PREFERRED_SIZE)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                        .addComponent(lblDbPass)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(txtDbPass))
                    .addGroup(pnlConfigLayout.createSequentialGroup()
                        .addComponent(lblHostSwitch)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(cmbDisplayHost, javax.swing.GroupLayout.PREFERRED_SIZE, 195, javax.swing.GroupLayout.PREFERRED_SIZE)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                        .addComponent(lblWsPort)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(txtWsPort, javax.swing.GroupLayout.PREFERRED_SIZE, 64, javax.swing.GroupLayout.PREFERRED_SIZE)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                        .addComponent(lblHttpPort)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(txtHttpPort, javax.swing.GroupLayout.PREFERRED_SIZE, 64, javax.swing.GroupLayout.PREFERRED_SIZE)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                        .addComponent(chkTls)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                        .addComponent(btnSaveConfig)))
                .addContainerGap())
        );
        pnlConfigLayout.setVerticalGroup(
            pnlConfigLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(pnlConfigLayout.createSequentialGroup()
                .addContainerGap()
                .addGroup(pnlConfigLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
                    .addComponent(lblDbHost)
                    .addComponent(txtDbHost, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(lblDbPort)
                    .addComponent(txtDbPort, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(lblDbName)
                    .addComponent(txtDbName, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(chkWindowsAuth)
                    .addComponent(lblDbUser)
                    .addComponent(txtDbUser, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(lblDbPass)
                    .addComponent(txtDbPass, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                .addGroup(pnlConfigLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
                    .addComponent(lblHostSwitch)
                    .addComponent(cmbDisplayHost, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(lblWsPort)
                    .addComponent(txtWsPort, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(lblHttpPort)
                    .addComponent(txtHttpPort, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(chkTls)
                    .addComponent(btnSaveConfig))
                .addContainerGap(javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE))
        );

        pnlActions.setBorder(javax.swing.BorderFactory.createTitledBorder("Điều khiển Máy chủ & Link Truy cập Web FE"));

        btnStartSql.setBackground(new java.awt.Color(21, 128, 61));
        btnStartSql.setFont(new java.awt.Font("Segoe UI", 1, 12)); // NOI18N
        btnStartSql.setForeground(new java.awt.Color(255, 255, 255));
        btnStartSql.setText("Khởi động Server (SQL Server)");
        btnStartSql.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnStartSqlActionPerformed(evt);
            }
        });

        btnStartDemo.setFont(new java.awt.Font("Segoe UI", 1, 12)); // NOI18N
        btnStartDemo.setText("Chạy Demo RAM");
        btnStartDemo.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnStartDemoActionPerformed(evt);
            }
        });

        btnStop.setBackground(new java.awt.Color(220, 38, 38));
        btnStop.setFont(new java.awt.Font("Segoe UI", 1, 12)); // NOI18N
        btnStop.setForeground(new java.awt.Color(255, 255, 255));
        btnStop.setText("Dừng Server");
        btnStop.setEnabled(false);
        btnStop.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnStopActionPerformed(evt);
            }
        });

        lblWebUrlLabel.setFont(new java.awt.Font("Segoe UI", 1, 12)); // NOI18N
        lblWebUrlLabel.setText("Link Web FE:");

        txtWebUrl.setEditable(false);
        txtWebUrl.setFont(new java.awt.Font("Consolas", 1, 13)); // NOI18N

        btnOpenWeb.setText("Mở Web FE");
        btnOpenWeb.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnOpenWebActionPerformed(evt);
            }
        });

        btnCopyUrl.setText("Copy Link");
        btnCopyUrl.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnCopyUrlActionPerformed(evt);
            }
        });

        lblWsUrl.setFont(new java.awt.Font("Consolas", 0, 12)); // NOI18N
        lblWsUrl.setForeground(new java.awt.Color(71, 85, 105));
        lblWsUrl.setText("WebSocket Endpoint: ws://localhost:8887");

        javax.swing.GroupLayout pnlActionsLayout = new javax.swing.GroupLayout(pnlActions);
        pnlActions.setLayout(pnlActionsLayout);
        pnlActionsLayout.setHorizontalGroup(
            pnlActionsLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(pnlActionsLayout.createSequentialGroup()
                .addContainerGap()
                .addGroup(pnlActionsLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                    .addGroup(pnlActionsLayout.createSequentialGroup()
                        .addComponent(btnStartSql)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(btnStartDemo)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(btnStop)
                        .addGap(18, 18, 18)
                        .addComponent(lblWebUrlLabel)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(txtWebUrl)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(btnOpenWeb)
                        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                        .addComponent(btnCopyUrl))
                    .addGroup(pnlActionsLayout.createSequentialGroup()
                        .addComponent(lblWsUrl)
                        .addGap(0, 0, Short.MAX_VALUE)))
                .addContainerGap())
        );
        pnlActionsLayout.setVerticalGroup(
            pnlActionsLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(pnlActionsLayout.createSequentialGroup()
                .addContainerGap()
                .addGroup(pnlActionsLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
                    .addComponent(btnStartSql)
                    .addComponent(btnStartDemo)
                    .addComponent(btnStop)
                    .addComponent(lblWebUrlLabel)
                    .addComponent(txtWebUrl, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(btnOpenWeb)
                    .addComponent(btnCopyUrl))
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(lblWsUrl)
                .addContainerGap(javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE))
        );

        splitMain.setDividerLocation(280);

        pnlClients.setLayout(new java.awt.BorderLayout(4, 4));

        lblClientsCount.setFont(new java.awt.Font("Segoe UI", 1, 12)); // NOI18N
        lblClientsCount.setText("Thiết bị đang kết nối (0)");
        lblClientsCount.setBorder(javax.swing.BorderFactory.createEmptyBorder(4, 6, 4, 6));
        pnlClients.add(lblClientsCount, java.awt.BorderLayout.NORTH);

        lstClients.setFont(new java.awt.Font("Segoe UI", 0, 12)); // NOI18N
        scrollClients.setViewportView(lstClients);

        pnlClients.add(scrollClients, java.awt.BorderLayout.CENTER);

        splitMain.setLeftComponent(pnlClients);

        pnlLog.setLayout(new java.awt.BorderLayout(4, 4));

        lblLogTitle.setFont(new java.awt.Font("Segoe UI", 1, 12)); // NOI18N
        lblLogTitle.setText("Nhật ký WebSocket / SQL Server / Bảo mật thời gian thực");
        lblLogTitle.setBorder(javax.swing.BorderFactory.createEmptyBorder(4, 6, 4, 6));
        pnlLog.add(lblLogTitle, java.awt.BorderLayout.NORTH);

        txtLog.setEditable(false);
        txtLog.setBackground(new java.awt.Color(24, 24, 27));
        txtLog.setColumns(20);
        txtLog.setFont(new java.awt.Font("Consolas", 0, 12)); // NOI18N
        txtLog.setForeground(new java.awt.Color(226, 232, 240));
        txtLog.setLineWrap(true);
        txtLog.setRows(10);
        txtLog.setWrapStyleWord(true);
        scrollLog.setViewportView(txtLog);

        pnlLog.add(scrollLog, java.awt.BorderLayout.CENTER);

        splitMain.setRightComponent(pnlLog);

        javax.swing.GroupLayout layout = new javax.swing.GroupLayout(getContentPane());
        getContentPane().setLayout(layout);
        layout.setHorizontalGroup(
            layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addComponent(pnlHeader, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
            .addGroup(layout.createSequentialGroup()
                .addContainerGap()
                .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                    .addComponent(pnlConfig, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                    .addComponent(pnlActions, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                    .addComponent(splitMain))
                .addContainerGap())
        );
        layout.setVerticalGroup(
            layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(layout.createSequentialGroup()
                .addComponent(pnlHeader, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(pnlConfig, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(pnlActions, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(splitMain, javax.swing.GroupLayout.DEFAULT_SIZE, 360, Short.MAX_VALUE)
                .addContainerGap())
        );

        pack();
    }// </editor-fold>//GEN-END:initComponents

    private void chkWindowsAuthActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_chkWindowsAuthActionPerformed
        toggleDbAuthFields();
    }//GEN-LAST:event_chkWindowsAuthActionPerformed

    private void cmbDisplayHostActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmbDisplayHostActionPerformed
        refreshShareLinks();
    }//GEN-LAST:event_cmbDisplayHostActionPerformed

    private void chkTlsActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_chkTlsActionPerformed
        refreshShareLinks();
    }//GEN-LAST:event_chkTlsActionPerformed

    private void btnSaveConfigActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnSaveConfigActionPerformed
        readConfigFromForm().saveDefault();
        refreshShareLinks();
        appendLog("Đã lưu cấu hình vào db.properties.");
    }//GEN-LAST:event_btnSaveConfigActionPerformed

    private void btnStartSqlActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnStartSqlActionPerformed
        startBackend(true);
    }//GEN-LAST:event_btnStartSqlActionPerformed

    private void btnStartDemoActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnStartDemoActionPerformed
        startBackend(false);
    }//GEN-LAST:event_btnStartDemoActionPerformed

    private void btnStopActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnStopActionPerformed
        stopBackend();
    }//GEN-LAST:event_btnStopActionPerformed

    private void btnOpenWebActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnOpenWebActionPerformed
        refreshShareLinks();
        try {
            Desktop.getDesktop().browse(new URI(txtWebUrl.getText().trim()));
        } catch (Exception ex) {
            appendLog("Không thể mở trình duyệt tự động: " + ex.getMessage());
        }
    }//GEN-LAST:event_btnOpenWebActionPerformed

    private void btnCopyUrlActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnCopyUrlActionPerformed
        refreshShareLinks();
        String url = txtWebUrl.getText().trim();
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(url), null);
        appendLog("Đã copy link Web FE: " + url);
    }//GEN-LAST:event_btnCopyUrlActionPerformed

    private void formWindowClosing(java.awt.event.WindowEvent evt) {//GEN-FIRST:event_formWindowClosing
        stopBackend();
    }//GEN-LAST:event_formWindowClosing

    // Điểm khởi chạy chương trình
    public static void main(String args[]) {
        try {
            UIManager.put("Component.arc", 10);
            UIManager.put("Button.arc", 10);
            UIManager.put("TextComponent.arc", 10);
            UIManager.put("ScrollBar.thumbArc", 999);
            UIManager.put("ScrollBar.width", 10);
            UIManager.put("Component.focusWidth", 1);
            UIManager.put("Component.focusColor", new Color(21, 128, 61));
            FlatMacLightLaf.setup();
        } catch (Exception ignored) {
        }
        java.awt.EventQueue.invokeLater(() -> new ServerJFrame().setVisible(true));
    }

    // Variables declaration - do not modify//GEN-BEGIN:variables
    private javax.swing.JButton btnCopyUrl;
    private javax.swing.JButton btnOpenWeb;
    private javax.swing.JButton btnSaveConfig;
    private javax.swing.JButton btnStartDemo;
    private javax.swing.JButton btnStartSql;
    private javax.swing.JButton btnStop;
    private javax.swing.JCheckBox chkTls;
    private javax.swing.JCheckBox chkWindowsAuth;
    private javax.swing.JComboBox<String> cmbDisplayHost;
    private javax.swing.JLabel lblClientsCount;
    private javax.swing.JLabel lblDbHost;
    private javax.swing.JLabel lblDbName;
    private javax.swing.JLabel lblDbPass;
    private javax.swing.JLabel lblDbPort;
    private javax.swing.JLabel lblDbUser;
    private javax.swing.JLabel lblHostSwitch;
    private javax.swing.JLabel lblHttpPort;
    private javax.swing.JLabel lblLogTitle;
    private javax.swing.JLabel lblStatus;
    private javax.swing.JLabel lblSubtitle;
    private javax.swing.JLabel lblTitle;
    private javax.swing.JLabel lblWebUrlLabel;
    private javax.swing.JLabel lblWsPort;
    private javax.swing.JLabel lblWsUrl;
    private javax.swing.JList<String> lstClients;
    private javax.swing.JPanel pnlActions;
    private javax.swing.JPanel pnlClients;
    private javax.swing.JPanel pnlConfig;
    private javax.swing.JPanel pnlHeader;
    private javax.swing.JPanel pnlLog;
    private javax.swing.JScrollPane scrollClients;
    private javax.swing.JScrollPane scrollLog;
    private javax.swing.JSplitPane splitMain;
    private javax.swing.JTextField txtDbHost;
    private javax.swing.JTextField txtDbName;
    private javax.swing.JPasswordField txtDbPass;
    private javax.swing.JTextField txtDbPort;
    private javax.swing.JTextField txtDbUser;
    private javax.swing.JTextField txtHttpPort;
    private javax.swing.JTextArea txtLog;
    private javax.swing.JTextField txtWebUrl;
    private javax.swing.JTextField txtWsPort;
    // End of variables declaration//GEN-END:variables
}
