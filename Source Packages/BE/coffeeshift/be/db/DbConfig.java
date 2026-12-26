package coffeeshift.be.db;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Properties;

// Quản lý cấu hình kết nối SQL Server (đọc từ db.properties để dễ đổi sang server public) và các hàm tiện ích dùng chung
public class DbConfig {
    public String host = "localhost";
    public int port = 1433;
    public String database = "CoffeeShiftDB";
    public boolean integratedSecurity = true; // true = Windows Auth, false = tài khoản SQL (sa/password)
    public String user = "sa";
    public String password = "";
    public int wsPort = 8887;

    // Đọc cấu hình từ file db.properties ở thư mục gốc project (nếu không thấy thì dùng giá trị mặc định)
    public static DbConfig loadDefault() {
        DbConfig cfg = new DbConfig();
        File f = new File("db.properties");
        if (!f.exists()) {
            return cfg;
        }
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(f)) {
            p.load(in);
            cfg.host = p.getProperty("db.host", cfg.host).trim();
            cfg.port = Integer.parseInt(p.getProperty("db.port", String.valueOf(cfg.port)).trim());
            cfg.database = p.getProperty("db.name", cfg.database).trim();
            cfg.integratedSecurity = Boolean.parseBoolean(p.getProperty("db.integratedSecurity", "true").trim());
            cfg.user = p.getProperty("db.user", cfg.user).trim();
            cfg.password = p.getProperty("db.password", cfg.password);
            cfg.wsPort = Integer.parseInt(p.getProperty("ws.port", String.valueOf(cfg.wsPort)).trim());
        } catch (Exception ignored) {
        }
        return cfg;
    }

    // Lưu cấu hình hiện tại xuống file db.properties để lần sau mở lại giữ nguyên
    public void saveDefault() {
        Properties p = new Properties();
        p.setProperty("db.host", host);
        p.setProperty("db.port", String.valueOf(port));
        p.setProperty("db.name", database);
        p.setProperty("db.integratedSecurity", String.valueOf(integratedSecurity));
        p.setProperty("db.user", user);
        p.setProperty("db.password", password);
        p.setProperty("ws.port", String.valueOf(wsPort));
        try (FileOutputStream out = new FileOutputStream("db.properties")) {
            p.store(out, "Cau hinh SQL Server va WebSocket Port");
        } catch (Exception ignored) {
        }
    }

    // Tạo chuỗi kết nối JDBC chuẩn Microsoft SQL Server (hỗ trợ cả Windows Auth và SQL Login)
    public String buildJdbcUrl() {
        String base = "jdbc:sqlserver://" + host + ":" + port
                + ";databaseName=" + database
                + ";encrypt=true;trustServerCertificate=true;loginTimeout=5;";
        return integratedSecurity ? base + "integratedSecurity=true;" : base;
    }

    // Băm mật khẩu bằng SHA-256 để so khớp với cột PasswordHash trong bảng Users
    public static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("Loi bam SHA-256", e);
        }
    }

    // Kiểm tra trùng khung giờ trong cùng ngày: [s1, e1) giao [s2, e2) khi s1 < e2 và s2 < e1
    public static boolean isTimeOverlap(String start1, String end1, String start2, String end2) {
        LocalTime s1 = parseTime(start1);
        LocalTime e1 = parseTime(end1);
        LocalTime s2 = parseTime(start2);
        LocalTime e2 = parseTime(end2);
        return s1.isBefore(e2) && s2.isBefore(e1);
    }

    // Tính số giờ làm của một ca trực (ví dụ 07:00 -> 12:00 = 5.0 giờ)
    public static double calcHours(String start, String end) {
        long mins = Duration.between(parseTime(start), parseTime(end)).toMinutes();
        return Math.max(0, mins / 60.0);
    }

    // Chuẩn hóa chuỗi giờ "HH:mm" hoặc "HH:mm:ss" sang LocalTime
    public static LocalTime parseTime(String t) {
        String clean = t.trim();
        if (clean.length() > 5) {
            clean = clean.substring(0, 5);
        }
        return LocalTime.parse(clean);
    }
}
