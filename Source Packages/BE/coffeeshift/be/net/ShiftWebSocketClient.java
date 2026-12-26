package coffeeshift.be.net;

import java.net.URI;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

// Máy khách WebSocket kết nối tới ws://<IP-Server>:<Port> (gọi trực tiếp callback, phía JavaFX tự bọc Platform.runLater)
public class ShiftWebSocketClient extends WebSocketClient {
    private volatile ClientListener listener;

    // Giao diện lắng nghe phản hồi từ Server cho Login và Dashboard
    public interface ClientListener {
        void onConnected();
        void onMessageReceived(WsMessage message);
        void onDisconnected(String reason);
        void onErrorOccurred(String error);
    }

    public ShiftWebSocketClient(String host, int port, ClientListener listener) throws Exception {
        super(buildEndpointUri(host, port));
        this.listener = listener;
        setConnectionLostTimeout(15);
    }

    // Tự động hỗ trợ cả LAN (ws://ip:port) lẫn Cloud SSL trên Render.com (wss://domain/ws)
    private static URI buildEndpointUri(String host, int port) throws Exception {
        String h = host.trim();
        if (h.startsWith("ws://") || h.startsWith("wss://")) {
            return new URI(h);
        }
        if (h.startsWith("https://")) {
            return new URI("wss://" + h.substring("https://".length()).replaceAll("/+$", "") + "/ws");
        }
        if (port == 443 || h.endsWith(".onrender.com")) {
            return new URI("wss://" + h.replaceAll("/+$", "") + "/ws");
        }
        return new URI("ws://" + h + ":" + port);
    }

    // Chuyển quyền nhận sự kiện từ màn hình Đăng nhập sang Dashboard mà không cần mở lại kết nối
    public void setListener(ClientListener listener) {
        this.listener = listener;
    }

    // Gửi đối tượng WsMessage dạng chuỗi JSON lên Server
    public void sendMessage(WsMessage msg) {
        if (isOpen()) {
            send(msg.toJson());
        }
    }

    @Override
    public void onOpen(ServerHandshake handshake) {
        ClientListener l = this.listener;
        if (l != null) {
            l.onConnected();
        }
    }

    @Override
    public void onMessage(String rawJson) {
        WsMessage msg = WsMessage.fromJson(rawJson);
        ClientListener l = this.listener;
        if (l != null && msg != null) {
            l.onMessageReceived(msg);
        }
    }

    @Override
    public void onClose(int code, String reason, boolean remote) {
        ClientListener l = this.listener;
        if (l != null) {
            String text = (reason == null || reason.isEmpty()) ? "Đã đóng kết nối máy chủ." : reason;
            l.onDisconnected(text);
        }
    }

    @Override
    public void onError(Exception ex) {
        ClientListener l = this.listener;
        if (l != null) {
            l.onErrorOccurred(ex.getMessage());
        }
    }
}
