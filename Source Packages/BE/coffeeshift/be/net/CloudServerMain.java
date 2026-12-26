package coffeeshift.be.net;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.db.ShiftStore;
import coffeeshift.be.db.SqlServerShiftStore;
import java.util.List;

// Điểm khởi chạy không giao diện (Headless) để deploy Backend Java lên Render.com / VPS Docker
// Đọc thông số SQL Server từ biến môi trường (DB_HOST, DB_NAME, DB_USER, DB_PASS) để không lộ mật khẩu trong Git
public class CloudServerMain {

    public static void main(String[] args) throws Exception {
        DbConfig cfg = DbConfig.loadDefault();
        cfg.host = envOr("DB_HOST", cfg.host);
        cfg.port = Integer.parseInt(envOr("DB_PORT", String.valueOf(cfg.port)));
        cfg.database = envOr("DB_NAME", cfg.database);
        cfg.user = envOr("DB_USER", cfg.user);
        cfg.password = envOr("DB_PASS", cfg.password);
        cfg.integratedSecurity = Boolean.parseBoolean(envOr("DB_WIN_AUTH", "false"));
        cfg.wsPort = Integer.parseInt(envOr("WS_PORT", "8887"));
        int webPort = Integer.parseInt(envOr("WEB_PORT", "8080"));

        System.out.println("=== KHOI DONG SAIGON BREW CLOUD SERVER ===");
        System.out.println("SQL Server: " + cfg.host + ":" + cfg.port + "/" + cfg.database + " (user=" + cfg.user + ")");

        SqlServerShiftStore store = new SqlServerShiftStore(cfg);
        store.testConnection();
        System.out.println("[OK] Ket noi SQL Server thanh cong!");

        ShiftWebSocketServer wsServer = new ShiftWebSocketServer(cfg.wsPort, (ShiftStore) store,
                new ShiftWebSocketServer.ServerEventListener() {
                    @Override public void onLog(String message) { System.out.println(message); }
                    @Override public void onClientsChanged(List<String> clientSummaries) {
                        System.out.println("[Online] So client dang ket noi: " + clientSummaries.size());
                    }
                });
        wsServer.start();

        StaffWebPortalServer webPortal = new StaffWebPortalServer(webPort, cfg.wsPort);
        webPortal.start();
        System.out.println("[OK] WebSocket port " + cfg.wsPort + " | Web Portal port " + webPort);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            webPortal.stop();
            try { wsServer.stop(1000); } catch (Exception ignored) {}
        }));

        // Giữ tiến trình chạy 24/7 trong container Cloud
        Thread.currentThread().join();
    }

    private static String envOr(String key, String fallback) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? fallback : v.trim();
    }
}
