package coffeeshift.be.net;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

// Máy chủ HTTP nhúng (dùng sẵn jdk.httpserver của JDK 25, không cần Tomcat/Node.js)
// Phục vụ Cổng Web Nhân viên tại http://<IP-LAN>:8080 để đăng ký ca realtime trên điện thoại/trình duyệt
public class StaffWebPortalServer {
    private final int httpPort;
    private final int wsPort;
    private HttpServer server;

    public StaffWebPortalServer(int httpPort, int wsPort) {
        this.httpPort = httpPort;
        this.wsPort = wsPort;
    }

    // Khởi động HTTP Server bind 0.0.0.0:<httpPort> cho toàn bộ thiết bị cùng Wi-Fi truy cập
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("0.0.0.0", httpPort), 0);

        // Trả về trang web đăng ký ca nhân viên (tự nhúng cổng WebSocket wsPort vào biến cấu hình)
        server.createContext("/", exchange -> {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            byte[] html = loadPortalHtml();
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(200, html.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(html);
            }
        });

        server.setExecutor(null);
        server.start();
    }

    // Dừng HTTP Server an toàn khi bấm Dừng Server
    public void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    // Đọc file index.html từ tài nguyên trong JAR và gắn đúng cổng WebSocket hiện tại
    private byte[] loadPortalHtml() throws IOException {
        try (InputStream in = StaffWebPortalServer.class.getResourceAsStream("/coffeeshift/fe/web/index.html")) {
            if (in == null) {
                String fallback = "<h1>Khong tim thay /coffeeshift/fe/web/index.html</h1>";
                return fallback.getBytes(StandardCharsets.UTF_8);
            }
            String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            html = html.replace("__WS_PORT__", String.valueOf(wsPort));
            return html.getBytes(StandardCharsets.UTF_8);
        }
    }
}
