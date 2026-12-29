package coffeeshift.be.net;

import coffeeshift.be.db.DbConfig;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

// Bộ gửi Email SMTP bất đồng bộ tùy chọn (chỉ gửi thật khi người dùng cấu hình smtp.host/user/pass trong db.properties)
public class EmailNotifier {
    private final DbConfig config;
    private final Consumer<String> logger;
    private final ExecutorService mailPool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "smtp-notifier");
        t.setDaemon(true);
        return t;
    });

    public EmailNotifier(DbConfig config, Consumer<String> logger) {
        this.config = config;
        this.logger = logger;
    }

    // Kiểm tra đã điền đủ thông tin SMTP trong db.properties hay chưa
    public boolean isConfigured() {
        return config != null
                && config.smtpHost != null && !config.smtpHost.isBlank()
                && config.smtpUser != null && !config.smtpUser.isBlank()
                && config.smtpPassword != null && !config.smtpPassword.isBlank();
    }

    // Đẩy yêu cầu gửi email vào luồng nền để không làm chậm luồng WebSocket
    public void sendAsync(String toEmail, String subject, String body) {
        if (toEmail == null || toEmail.isBlank() || !toEmail.contains("@")) {
            return;
        }
        if (!isConfigured()) {
            return; // Chưa cấu hình SMTP -> hệ thống vẫn lưu bảng Notifications & Web Notification bình thường
        }
        mailPool.submit(() -> {
            try {
                sendViaSmtp(toEmail.trim(), subject, body);
                if (logger != null) {
                    logger.accept("[SMTP] Đã gửi email thông báo tới " + toEmail + " (" + subject + ")");
                }
            } catch (Exception ex) {
                if (logger != null) {
                    logger.accept("[SMTP] Gửi email thất bại tới " + toEmail + ": " + ex.getMessage());
                }
            }
        });
    }

    // Giao thức SMTP cơ bản qua STARTTLS (cổng 587) bằng JDK Socket thuần
    private void sendViaSmtp(String to, String subject, String body) throws Exception {
        try (Socket plain = new Socket(config.smtpHost, config.smtpPort)) {
            plain.setSoTimeout(10000);
            BufferedReader in = new BufferedReader(new InputStreamReader(plain.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(plain.getOutputStream(), StandardCharsets.UTF_8));
            expect(in, "220");
            cmd(out, in, "EHLO saigonbrew.local", "250");
            cmd(out, in, "STARTTLS", "220");

            SSLSocketFactory sf = (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (SSLSocket tls = (SSLSocket) sf.createSocket(plain, config.smtpHost, config.smtpPort, true)) {
                tls.startHandshake();
                BufferedReader tin = new BufferedReader(new InputStreamReader(tls.getInputStream(), StandardCharsets.UTF_8));
                BufferedWriter tout = new BufferedWriter(new OutputStreamWriter(tls.getOutputStream(), StandardCharsets.UTF_8));
                cmd(tout, tin, "EHLO baron-coffee.local", "250");
                cmd(tout, tin, "AUTH LOGIN", "334");
                cmd(tout, tin, Base64.getEncoder().encodeToString(config.smtpUser.getBytes(StandardCharsets.UTF_8)), "334");
                String cleanPass = config.smtpPassword.replaceAll("\\s+", "");
                cmd(tout, tin, Base64.getEncoder().encodeToString(cleanPass.getBytes(StandardCharsets.UTF_8)), "235");
                String from = (config.smtpFrom != null && !config.smtpFrom.isBlank()) ? config.smtpFrom : config.smtpUser;
                cmd(tout, tin, "MAIL FROM:<" + from + ">", "250");
                cmd(tout, tin, "RCPT TO:<" + to + ">", "250");
                cmd(tout, tin, "DATA", "354");
                String encodedSubj = "=?UTF-8?B?" + Base64.getEncoder().encodeToString(subject.getBytes(StandardCharsets.UTF_8)) + "?=";
                tout.write("From: baron-coffee <" + from + ">\r\n");
                tout.write("To: <" + to + ">\r\n");
                tout.write("Subject: " + encodedSubj + "\r\n");
                tout.write("Content-Type: text/plain; charset=UTF-8\r\n\r\n");
                tout.write(body + "\r\n.\r\n");
                tout.flush();
                expect(tin, "250");
                cmd(tout, tin, "QUIT", "221");
            }
        }
    }

    // Gửi 1 lệnh SMTP và kiểm tra mã phản hồi mong đợi từ mail server
    private void cmd(BufferedWriter out, BufferedReader in, String line, String expectedCode) throws Exception {
        out.write(line + "\r\n");
        out.flush();
        expect(in, expectedCode);
    }

    // Đọc phản hồi SMTP đa dòng và báo lỗi nếu sai mã trạng thái
    private void expect(BufferedReader in, String code) throws Exception {
        String line;
        while ((line = in.readLine()) != null) {
            if (!line.startsWith(code)) {
                throw new IllegalStateException("SMTP response: " + line);
            }
            if (line.length() < 4 || line.charAt(3) != '-') {
                return;
            }
        }
        throw new IllegalStateException("SMTP connection closed unexpectedly");
    }

    // Dừng luồng gửi email nền khi tắt Server
    public void shutdown() {
        mailPool.shutdownNow();
    }
}
