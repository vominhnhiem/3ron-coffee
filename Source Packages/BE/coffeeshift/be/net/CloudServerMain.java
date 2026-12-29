package coffeeshift.be.net;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.db.DemoMemoryShiftStore;
import coffeeshift.be.db.ShiftStore;
import coffeeshift.be.db.SqlServerShiftStore;
import java.util.List;
import java.util.TimeZone;

// Điểm khởi chạy không giao diện (Headless) cho Render Free / Docker:
// Chạy duy nhất 1 cổng WebSocket ($PORT) — giao diện Web FE được phục vụ riêng trên Vercel (Kiến trúc 3 tầng)
public class CloudServerMain {
    // Điểm khởi chạy chương trình
    public static void main(String[] args) throws Exception {
        // Ép múi giờ chuẩn Việt Nam (UTC+7) trên container Docker/Render để Check-in/Check-out không lệch 7 tiếng
        TimeZone.setDefault(TimeZone.getTimeZone(DbConfig.VN_ZONE));
        DbConfig cfg = DbConfig.loadDefault();
        if (cfg.jwtSecretEphemeral) {
            System.out.println("[CANH BAO BAO MAT] Chua cau hinh bien moi truong JWT_SECRET! Dang dung khoa ngau nhien tam thoi (restart se het phien JWT).");
        }

        // Render luôn cấp biến môi trường PORT (mặc định 10000); dùng chính cổng này cho WebSocket
        int bindPort = cfg.wsPort;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isBlank()) {
            try {
                bindPort = Integer.parseInt(envPort.trim());
            } catch (NumberFormatException ignored) {
            }
        }

        ShiftStore store;
        boolean fallbackMemory = false;
        try {
            SqlServerShiftStore sqlStore = new SqlServerShiftStore(cfg);
            sqlStore.testConnection();
            store = sqlStore;
            System.out.println("[CloudServerMain] Ket noi thanh cong SQL Server: " + store.getStorageLabel());
        } catch (Exception ex) {
            System.out.println("[CANH BAO VAN HANH] Khong noi duoc SQL Server (" + ex.getMessage() + ") -> TAM CHAY RAM (DemoMemoryShiftStore), du lieu se khong luu vao SQL!");
            store = new DemoMemoryShiftStore();
            fallbackMemory = true;
        }

        ShiftWebSocketServer ws = new ShiftWebSocketServer(bindPort, store, cfg, new ShiftWebSocketServer.ServerEventListener() {
            // Ghi nhận log sự kiện từ WebSocket Server
            @Override
            public void onLog(String message) {
                System.out.println(message);
            }

            // Cập nhật danh sách thiết bị đang online khi có Client vào/ra
            @Override
            public void onClientsChanged(List<String> clientSummaries) {
                System.out.println("[Online] " + clientSummaries.size() + " thiet bi");
            }
        });
        ws.setFallbackMemoryMode(fallbackMemory);
        ws.start();
        System.out.println("[CloudServerMain] WebSocket Server (Render 1-port) dang lang nghe tai 0.0.0.0:" + bindPort);
    }
}
