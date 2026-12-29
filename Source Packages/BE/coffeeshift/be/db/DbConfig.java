package coffeeshift.be.db;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Properties;

// Quản lý cấu hình kết nối SQL Server, WebSocket/HTTP, TLS, JWT và SMTP (đọc từ db.properties hoặc biến môi trường)
public class DbConfig {
    public String host = "localhost";
    public int port = 1433;
    public String database = "CoffeeShiftDB";
    public boolean integratedSecurity = true; // true = Windows Auth, false = tài khoản SQL (sa/password)
    public String user = "sa";
    public String password = "";

    // Cấu hình mạng & bảo mật V2
    public int wsPort = 8887;
    public int httpPort = 8080;
    public boolean tlsEnabled = false;
    public String displayHost = "localhost"; // Đổi nhanh giữa localhost, IP LAN hoặc IP/Domain Cloud
    public String jwtSecret = "saigon-brew-v2-default-jwt-secret-key-2026-32bytes";
    public String keystorePath = "server_keystore.p12";
    public String keystorePassword = "saigonbrew2026";

    // Cấu hình SMTP tùy chọn (để trống nếu chưa gửi email thật; không hardcode mật khẩu Gmail)
    public String smtpHost = "";
    public int smtpPort = 587;
    public String smtpUser = "";
    public String smtpPassword = "";
    public String smtpFrom = "";

    // Đọc cấu hình từ file db.properties (và cho phép biến môi trường ghi đè khi chạy Docker/Cloud)
    public static DbConfig loadDefault() {
        DbConfig cfg = new DbConfig();
        File f = new File("db.properties");
        if (f.exists()) {
            Properties p = new Properties();
            try (FileInputStream in = new FileInputStream(f)) {
                p.load(in);
                cfg.host = p.getProperty("db.host", cfg.host).trim();
                cfg.port = parseInt(p.getProperty("db.port"), cfg.port);
                cfg.database = p.getProperty("db.name", cfg.database).trim();
                cfg.integratedSecurity = Boolean.parseBoolean(p.getProperty("db.integratedSecurity", "true").trim());
                cfg.user = p.getProperty("db.user", cfg.user).trim();
                cfg.password = p.getProperty("db.password", cfg.password);
                cfg.wsPort = parseInt(p.getProperty("ws.port"), cfg.wsPort);
                cfg.httpPort = parseInt(p.getProperty("http.port"), cfg.httpPort);
                cfg.tlsEnabled = Boolean.parseBoolean(p.getProperty("tls.enabled", "false").trim());
                cfg.displayHost = p.getProperty("net.displayHost", cfg.displayHost).trim();
                String secret = p.getProperty("jwt.secret", "").trim();
                if (!secret.isEmpty()) {
                    cfg.jwtSecret = secret;
                }
                cfg.keystorePath = p.getProperty("tls.keystore", cfg.keystorePath).trim();
                cfg.keystorePassword = p.getProperty("tls.password", cfg.keystorePassword);
                cfg.smtpHost = p.getProperty("smtp.host", "").trim();
                cfg.smtpPort = parseInt(p.getProperty("smtp.port"), cfg.smtpPort);
                cfg.smtpUser = p.getProperty("smtp.user", "").trim();
                cfg.smtpPassword = p.getProperty("smtp.password", "");
                cfg.smtpFrom = p.getProperty("smtp.from", "").trim();
            } catch (Exception ignored) {
            }
        }
        // Hỗ trợ ghi đè bằng biến môi trường khi deploy Cloud (Render / VPS / Docker)
        cfg.host = envOr("DB_HOST", cfg.host);
        cfg.port = parseInt(System.getenv("DB_PORT"), cfg.port);
        cfg.database = envOr("DB_NAME", cfg.database);
        if (System.getenv("DB_INTEGRATED_SECURITY") != null) {
            cfg.integratedSecurity = Boolean.parseBoolean(System.getenv("DB_INTEGRATED_SECURITY"));
        }
        cfg.user = envOr("DB_USER", cfg.user);
        cfg.password = envOr("DB_PASSWORD", cfg.password);
        cfg.wsPort = parseInt(System.getenv("WS_PORT"), cfg.wsPort);
        cfg.httpPort = parseInt(System.getenv("PORT"), cfg.httpPort);
        cfg.jwtSecret = envOr("JWT_SECRET", cfg.jwtSecret);
        cfg.smtpHost = envOr("SMTP_HOST", cfg.smtpHost);
        cfg.smtpUser = envOr("SMTP_USER", cfg.smtpUser);
        cfg.smtpPassword = envOr("SMTP_PASSWORD", cfg.smtpPassword);
        return cfg;
    }

    // Lưu cấu hình hiện tại xuống file db.properties
    public void saveDefault() {
        Properties p = new Properties();
        p.setProperty("db.host", host);
        p.setProperty("db.port", String.valueOf(port));
        p.setProperty("db.name", database);
        p.setProperty("db.integratedSecurity", String.valueOf(integratedSecurity));
        p.setProperty("db.user", user);
        p.setProperty("db.password", password);
        p.setProperty("ws.port", String.valueOf(wsPort));
        p.setProperty("http.port", String.valueOf(httpPort));
        p.setProperty("tls.enabled", String.valueOf(tlsEnabled));
        p.setProperty("net.displayHost", displayHost);
        p.setProperty("jwt.secret", jwtSecret);
        p.setProperty("tls.keystore", keystorePath);
        p.setProperty("tls.password", keystorePassword);
        p.setProperty("smtp.host", smtpHost);
        p.setProperty("smtp.port", String.valueOf(smtpPort));
        p.setProperty("smtp.user", smtpUser);
        p.setProperty("smtp.password", smtpPassword);
        p.setProperty("smtp.from", smtpFrom);
        try (FileOutputStream out = new FileOutputStream("db.properties")) {
            p.store(out, "Cau hinh SQL Server, WebSocket/HTTP, TLS, JWT va SMTP (baron-coffee V2)");
        } catch (Exception ignored) {
        }
    }

    // Tạo chuỗi kết nối JDBC chuẩn Microsoft SQL Server (hỗ trợ cả Windows Auth và SQL Login)
    public String buildJdbcUrl() {
        String base = "jdbc:sqlserver://" + host + ":" + port
                + ";databaseName=" + database
                + ";encrypt=true;trustServerCertificate=true;loginTimeout=10;socketTimeout=15000;";
        return integratedSecurity ? base + "integratedSecurity=true;" : base;
    }

    // Băm mật khẩu SHA-256 thuần (tương thích ngược dữ liệu mẫu V1)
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

    // Băm mật khẩu có Salt ngẫu nhiên 16 byte: định dạng "<saltHex>$<sha256(saltHex + plain)>"
    public static String hashPasswordWithSalt(String plain) {
        byte[] bytes = new byte[12];
        new SecureRandom().nextBytes(bytes);
        StringBuilder salt = new StringBuilder();
        for (byte b : bytes) {
            salt.append(String.format("%02x", b));
        }
        return salt + "$" + sha256(salt + plain);
    }

    // Xác thực mật khẩu hỗ trợ cả định dạng mới (salt$sha256) và dữ liệu cũ (sha256 64 ký tự)
    public static boolean verifyPassword(String plain, String storedHash) {
        if (plain == null || storedHash == null) {
            return false;
        }
        int sep = storedHash.indexOf('$');
        if (sep > 0) {
            String salt = storedHash.substring(0, sep);
            String expected = storedHash.substring(sep + 1);
            return sha256(salt + plain).equalsIgnoreCase(expected);
        }
        return sha256(plain).equalsIgnoreCase(storedHash);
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

    // Chuyển chuỗi sang số nguyên, lỗi thì trả về giá trị mặc định
    private static int parseInt(String val, int fallback) {
        if (val == null || val.isBlank()) return fallback;
        try {
            return Integer.parseInt(val.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    // Đọc biến môi trường Cloud/Docker, nếu trống thì dùng giá trị mặc định
    private static String envOr(String key, String fallback) {
        String v = System.getenv(key);
        return (v != null && !v.isBlank()) ? v.trim() : fallback;
    }
}
