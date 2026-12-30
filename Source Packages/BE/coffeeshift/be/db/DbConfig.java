package coffeeshift.be.db;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Properties;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

// Quản lý cấu hình kết nối SQL Server, WebSocket/HTTP, TLS, JWT và SMTP (đọc từ db.properties hoặc biến môi trường)
public class DbConfig {
    public String host = "localhost";
    public int port = 1433;
    public String database = "CoffeeShiftDB";
    public boolean integratedSecurity = true; // true = Windows Auth, false = tài khoản SQL (sa/password)
    public String user = "sa";
    public String password = "";

    // Múi giờ chuẩn Việt Nam (UTC+7) dùng chung cho Check-in/Check-out & nhật ký trên Docker/Render
    public static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int PBKDF2_ITERATIONS = 100_000;
    private static final int PBKDF2_KEY_BITS = 256;
    // Đồng hồ giả lập cho Chế độ Demo (null = dùng thời gian thực 100%)
    private static volatile LocalDateTime demoClock = null;

    // Cấu hình mạng & bảo mật V2
    public int wsPort = 8887;
    public int httpPort = 8080;
    public boolean tlsEnabled = false;
    public String displayHost = "localhost"; // Đổi nhanh giữa localhost, IP LAN hoặc IP/Domain Cloud
    public String jwtSecret = "";
    public boolean jwtSecretEphemeral = false; // true nếu chưa cấu hình JWT_SECRET cố định
    public String keystorePath = "server_keystore.p12";
    public String keystorePassword = "";

    // Cấu hình SMTP tùy chọn (để trống nếu chưa gửi email thật; không hardcode mật khẩu Gmail)
    public String smtpHost = "";
    public int smtpPort = 587;
    public String smtpUser = "";
    public String smtpPassword = "";
    public String smtpFrom = "";
    // Cấu hình Trợ lý Gemini AI tùy chọn (nạp qua biến môi trường GEMINI_API_KEY hoặc db.properties, không hardcode)
    public String geminiApiKey = "";
    public String geminiModel = "gemini-3.5-flash-lite";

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
                cfg.geminiApiKey = p.getProperty("gemini.apiKey", "").trim();
                cfg.geminiModel = p.getProperty("gemini.model", cfg.geminiModel).trim();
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
        // Không dùng khóa JWT hardcode công khai: nếu chưa cấu hình (hoặc đang là khóa mẫu cũ), tự sinh khóa ngẫu nhiên 32 byte
        if (cfg.jwtSecret == null || cfg.jwtSecret.isBlank()
                || "saigon-brew-v2-default-jwt-secret-key-2026-32bytes".equals(cfg.jwtSecret)) {
            cfg.jwtSecret = generateRandomHex(32);
            cfg.jwtSecretEphemeral = true;
        }
        cfg.keystorePassword = envOr("TLS_KEYSTORE_PASS", cfg.keystorePassword);
        cfg.smtpHost = envOr("SMTP_HOST", cfg.smtpHost);
        cfg.smtpUser = envOr("SMTP_USER", cfg.smtpUser);
        cfg.smtpPassword = envOr("SMTP_PASSWORD", cfg.smtpPassword);
        cfg.geminiApiKey = envOr("GEMINI_API_KEY", cfg.geminiApiKey);
        cfg.geminiModel = envOr("GEMINI_MODEL", cfg.geminiModel);
        return cfg;
    }

    // Lấy thời gian hiện tại theo múi giờ Việt Nam (UTC+7), hoặc đồng hồ giả lập nếu đang bật Chế độ Demo
    public static LocalDateTime nowVn() {
        LocalDateTime fake = demoClock;
        return fake != null ? fake : LocalDateTime.now(VN_ZONE);
    }

    // Kiểm tra hệ thống có đang bật Chế độ Giả lập thời gian hay không
    public static boolean isDemoClockEnabled() {
        return demoClock != null;
    }

    // Trả mốc thời gian giả lập dạng "yyyy-MM-ddTHH:mm" (hoặc chuỗi rỗng nếu đang chạy giờ thật)
    public static String getDemoClockIso() {
        LocalDateTime fake = demoClock;
        return fake == null ? "" : fake.toString().substring(0, 16);
    }

    // Bật (dt != null) hoặc tắt (dt == null) Chế độ Giả lập thời gian
    public static void setDemoClock(LocalDateTime dt) {
        demoClock = dt;
    }

    // Chặn tạo/sửa ca trực nằm trong quá khứ khi đang ở chế độ thời gian thật (tắt Demo)
    public static void validateNotPastShift(java.time.LocalDate shiftDate, LocalTime endTime) {
        if (isDemoClockEnabled()) {
            return;
        }
        LocalDateTime now = nowVn();
        LocalDateTime shiftEnd = LocalDateTime.of(shiftDate, endTime);
        if (shiftDate.isBefore(now.toLocalDate()) || !shiftEnd.isAfter(now)) {
            throw new IllegalArgumentException(
                    "Không thể tạo hoặc sửa ca trực trong quá khứ (hiện tại: "
                            + now.toString().replace('T', ' ').substring(0, 16) + ").");
        }
    }

    // Sinh chuỗi hex ngẫu nhiên an toàn bằng SecureRandom
    public static String generateRandomHex(int numBytes) {
        byte[] bytes = new byte[numBytes];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder(numBytes * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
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
        p.setProperty("gemini.apiKey", geminiApiKey);
        p.setProperty("gemini.model", geminiModel);
        try (FileOutputStream out = new FileOutputStream("db.properties")) {
            p.store(out, "Cau hinh SQL Server, WebSocket/HTTP, TLS, JWT va SMTP (baron-coffee V2)");
        } catch (Exception ignored) {
        }
    }

    // Tạo chuỗi kết nối JDBC chuẩn Microsoft SQL Server (hỗ trợ cả Windows Auth và SQL Login)
    public String buildJdbcUrl() {
        String base = "jdbc:sqlserver://" + host + ":" + port
                + ";databaseName=" + database
                + ";encrypt=true;trustServerCertificate=true;sendTimeAsDatetime=false;loginTimeout=10;socketTimeout=15000;";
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

    // Băm mật khẩu an toàn PBKDF2-HMAC-SHA256 (100.000 vòng + Salt 12 byte): "pbkdf2$<saltHex>$<hashHex>" (96 ký tự)
    public static String hashPasswordWithSalt(String plain) {
        String saltHex = generateRandomHex(12);
        return "pbkdf2$" + saltHex + "$" + pbkdf2Hex(plain, saltHex);
    }

    // Tính khóa dẫn xuất PBKDF2-HMAC-SHA256 bằng JDK thuần
    private static String pbkdf2Hex(String plain, String saltHex) {
        try {
            PBEKeySpec spec = new PBEKeySpec(
                    plain.toCharArray(),
                    saltHex.getBytes(StandardCharsets.UTF_8),
                    PBKDF2_ITERATIONS,
                    PBKDF2_KEY_BITS);
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] hash = skf.generateSecret(spec).getEncoded();
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("Loi bam PBKDF2WithHmacSHA256", e);
        }
    }

    // Xác thực mật khẩu hỗ trợ PBKDF2 mới, salt$sha256 V2 và sha256 V1 (so sánh hằng thời gian chống timing attack)
    public static boolean verifyPassword(String plain, String storedHash) {
        if (plain == null || storedHash == null) {
            return false;
        }
        if (storedHash.startsWith("pbkdf2$")) {
            String[] parts = storedHash.split("\\$");
            if (parts.length != 3) {
                return false;
            }
            String actual = pbkdf2Hex(plain, parts[1]);
            return MessageDigest.isEqual(
                    actual.toLowerCase().getBytes(StandardCharsets.UTF_8),
                    parts[2].toLowerCase().getBytes(StandardCharsets.UTF_8));
        }
        int sep = storedHash.indexOf('$');
        if (sep > 0) {
            String salt = storedHash.substring(0, sep);
            String expected = storedHash.substring(sep + 1);
            String actual = sha256(salt + plain);
            return MessageDigest.isEqual(
                    actual.toLowerCase().getBytes(StandardCharsets.UTF_8),
                    expected.toLowerCase().getBytes(StandardCharsets.UTF_8));
        }
        String actual = sha256(plain);
        return MessageDigest.isEqual(
                actual.toLowerCase().getBytes(StandardCharsets.UTF_8),
                storedHash.toLowerCase().getBytes(StandardCharsets.UTF_8));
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
