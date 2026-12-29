package coffeeshift.be.net;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import javax.net.ssl.SSLContext;

// Máy chủ HTTP/HTTPS nhúng ngay trong BE NetBeans để phục vụ WebClient/index.html (chạy được cả localhost lẫn IP mạng)
public class WebPortalHttpServer {
    private final HttpServer server;
    private final int port;
    private final boolean tls;
    private final int wsPort;
    private final File webRoot;

    public WebPortalHttpServer(int port, int wsPort, boolean tls, SSLContext sslContext) throws IOException {
        this.port = port;
        this.wsPort = wsPort;
        this.tls = tls;
        this.webRoot = resolveWebClientDir();
        if (tls && sslContext != null) {
            HttpsServer https = HttpsServer.create(new InetSocketAddress("0.0.0.0", port), 0);
            https.setHttpsConfigurator(new HttpsConfigurator(sslContext));
            this.server = https;
        } else {
            this.server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        }
        this.server.setExecutor(Executors.newFixedThreadPool(4));
        this.server.createContext("/api/config", this::handleConfig);
        this.server.createContext("/api/health", this::handleHealth);
        this.server.createContext("/", this::handleIndex);
    }

    // Khởi chạy máy chủ HTTP/HTTPS nhúng hoặc giao diện ứng dụng
    public void start() {
        server.start();
    }

    // Dừng Thread Pool, bộ gửi Email và đóng kết nối CSDL an toàn
    public void stop() {
        server.stop(0);
    }

    // Trả về cổng HTTP/HTTPS mà WebPortalHttpServer đang mở
    public int getPort() {
        return port;
    }

    // Cho biết cổng Web FE có đang chạy HTTPS TLS hay không
    public boolean isTls() {
        return tls;
    }

    // Trả cấu hình cổng WebSocket & TLS cho WebClient tự điền khi mở trình duyệt
    private void handleConfig(HttpExchange ex) throws IOException {
        String json = "{\"wsPort\":" + wsPort + ",\"tls\":" + tls + ",\"httpPort\":" + port + "}";
        sendBytes(ex, 200, "application/json; charset=UTF-8", json.getBytes(StandardCharsets.UTF_8));
    }

    // API /api/health kiểm tra nhanh tình trạng sống của server
    private void handleHealth(HttpExchange ex) throws IOException {
        sendBytes(ex, 200, "application/json; charset=UTF-8", "{\"status\":\"OK\"}".getBytes(StandardCharsets.UTF_8));
    }

    // Phục vụ file WebClient/index.html và tài nguyên tĩnh (.png, .glb) cùng thư mục (chống path traversal)
    private void handleIndex(HttpExchange ex) throws IOException {
        String reqPath = ex.getRequestURI().getPath();
        if (reqPath != null && !reqPath.contains("..") && (reqPath.endsWith(".png") || reqPath.endsWith(".glb"))) {
            String fileName = new File(reqPath).getName();
            File asset = new File(webRoot, fileName);
            if (asset.exists() && asset.isFile()) {
                String mime = reqPath.endsWith(".glb") ? "model/gltf-binary" : "image/png";
                sendBytes(ex, 200, mime, Files.readAllBytes(asset.toPath()));
                return;
            }
            sendBytes(ex, 404, "text/plain; charset=UTF-8", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        File indexFile = new File(webRoot, "index.html");
        if (!indexFile.exists()) {
            String msg = "Khong tim thay WebClient/index.html tai: " + indexFile.getAbsolutePath();
            sendBytes(ex, 404, "text/plain; charset=UTF-8", msg.getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] bytes = Files.readAllBytes(indexFile.toPath());
        sendBytes(ex, 200, "text/html; charset=UTF-8", bytes);
    }

    // Gửi phản hồi HTTP kèm Content-Type và tắt cache trình duyệt
    private void sendBytes(HttpExchange ex, int status, String contentType, byte[] data) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    // Tự dò thư mục WebClient tương đối so với project NetBeans (hỗ trợ cả chạy từ IDE lẫn Docker)
    private static File resolveWebClientDir() {
        File[] candidates = new File[]{
            new File("../../WebClient"),
            new File("WebClient"),
            new File("../WebClient"),
            new File("/app/WebClient")
        };
        for (File f : candidates) {
            if (new File(f, "index.html").exists()) {
                return f.getAbsoluteFile();
            }
        }
        return new File("../../WebClient").getAbsoluteFile();
    }
}
