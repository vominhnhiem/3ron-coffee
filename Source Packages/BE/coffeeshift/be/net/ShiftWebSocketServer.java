package coffeeshift.be.net;

import coffeeshift.be.db.ShiftStore;
import coffeeshift.be.model.User;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;

// Máy chủ WebSocket lắng nghe trên 0.0.0.0:<port> để 3+ máy cùng Wi-Fi (LAN) kết nối và đồng bộ ca trực thời gian thực
public class ShiftWebSocketServer extends WebSocketServer {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private final ShiftStore store;
    private final ServerEventListener uiListener;
    // Lưu danh sách Client đã đăng nhập kèm thông tin User & vai trò
    private final Map<WebSocket, User> sessions = new ConcurrentHashMap<>();
    // Khóa đồng bộ dùng khi ghi/đăng ký ca trực nhằm chống tranh chấp slot giữa nhiều máy cùng lúc
    private final Object writeLock = new Object();

    // Callback đẩy log và danh sách máy kết nối lên ServerForm
    public interface ServerEventListener {
        void onLog(String message);
        void onClientsChanged(List<String> clientSummaries);
    }

    // Bind 0.0.0.0 để mọi máy cùng mạng LAN/Wi-Fi truy cập được qua IP của máy chủ
    public ShiftWebSocketServer(int port, ShiftStore store, ServerEventListener uiListener) {
        super(new InetSocketAddress("0.0.0.0", port));
        setReuseAddr(true);
        this.store = store;
        this.uiListener = uiListener;
    }

    @Override
    public void onStart() {
        log("WebSocket Server đã khởi động trên cổng " + getPort() + " | CSDL: " + store.getStorageLabel());
        log("IP LAN/Wi-Fi để máy khác kết nối: " + String.join(", ", getLanIpAddresses()));
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        String ip = conn.getRemoteSocketAddress().getAddress().getHostAddress();
        log("Kết nối mới từ máy " + ip);
        notifyClientsChanged();
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        User u = sessions.remove(conn);
        String who = u == null ? conn.getRemoteSocketAddress().getAddress().getHostAddress() : (u.fullName + " (" + u.roleName + ")");
        log("Ngắt kết nối: " + who);
        notifyClientsChanged();
        broadcastDataSync("[" + who + "] vừa ngắt kết nối.");
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        log("Lỗi WebSocket: " + ex.getMessage());
    }

    // Nhận gói tin JSON từ Client, định tuyến theo action và đẩy cập nhật realtime cho toàn bộ máy đang kết nối
    @Override
    public void onMessage(WebSocket conn, String rawJson) {
        try {
            WsMessage req = WsMessage.fromJson(rawJson);
            if (req == null || req.action == null) {
                conn.send(WsMessage.response("ERROR", "ERROR", "Gói tin JSON không hợp lệ.").toJson());
                return;
            }

            // 1. Xử lý đăng nhập
            if ("LOGIN".equals(req.action)) {
                User user = store.authenticate(req.username, req.password);
                if (user == null) {
                    conn.send(WsMessage.response("LOGIN", "ERROR", "Sai tên đăng nhập hoặc mật khẩu.").toJson());
                    return;
                }
                sessions.put(conn, user);
                WsMessage ok = WsMessage.response("LOGIN", "OK", "Đăng nhập thành công: " + user.fullName);
                ok.user = user;
                ok.dashboard = store.loadDashboardData(user, sessions.size());
                conn.send(ok.toJson());
                log("Đăng nhập: " + user.fullName + " [" + user.roleCode + "] từ " + conn.getRemoteSocketAddress().getAddress().getHostAddress());
                notifyClientsChanged();
                broadcastDataSync(user.fullName + " (" + user.roleName + ") vừa online.");
                return;
            }

            // Kiểm tra phiên đăng nhập trước khi xử lý các thao tác nghiệp vụ
            User actor = sessions.get(conn);
            if (actor == null) {
                conn.send(WsMessage.response(req.action, "ERROR", "Bạn chưa đăng nhập.").toJson());
                return;
            }

            // 2. Xử lý các yêu cầu nghiệp vụ ca trực
            switch (req.action) {
                case "GET_ALL_DATA": {
                    WsMessage res = WsMessage.response("SYNC_DATA", "OK", "Đã làm mới dữ liệu.");
                    res.dashboard = store.loadDashboardData(actor, sessions.size());
                    conn.send(res.toJson());
                    break;
                }
                case "CREATE_SHIFT": {
                    String msg;
                    synchronized (writeLock) {
                        msg = store.createShift(actor, req.branchId, req.positionId, req.shiftDate,
                                req.shiftName, req.startTime, req.endTime, req.maxSlots);
                    }
                    conn.send(WsMessage.response("CREATE_SHIFT", "OK", msg).toJson());
                    log("[CREATE_SHIFT] " + msg);
                    broadcastDataSync("[Ca mới] " + msg);
                    break;
                }
                case "UPDATE_SHIFT_STATUS": {
                    String msg;
                    synchronized (writeLock) {
                        msg = store.updateShiftStatus(actor, req.shiftId, req.newStatus);
                    }
                    conn.send(WsMessage.response("UPDATE_SHIFT_STATUS", "OK", msg).toJson());
                    log("[UPDATE_SHIFT] " + msg);
                    broadcastDataSync("[Cập nhật ca] " + msg);
                    break;
                }
                case "REGISTER_SHIFT": {
                    // Đồng bộ hóa bằng writeLock để 2 máy đăng ký slot cuối cùng lúc không bị ghi đè
                    String msg;
                    synchronized (writeLock) {
                        msg = store.registerShift(actor, req.shiftId, req.note);
                    }
                    conn.send(WsMessage.response("REGISTER_SHIFT", "OK", "Đăng ký thành công! Đang chờ Quản lý duyệt.").toJson());
                    log("[REGISTER] " + msg);
                    broadcastDataSync("[Đăng ký mới] " + msg);
                    break;
                }
                case "CANCEL_REGISTRATION": {
                    String msg;
                    synchronized (writeLock) {
                        msg = store.cancelRegistration(actor, req.registrationId);
                    }
                    conn.send(WsMessage.response("CANCEL_REGISTRATION", "OK", msg).toJson());
                    log("[CANCEL] " + msg);
                    broadcastDataSync("[Hủy đăng ký] " + msg);
                    break;
                }
                case "REVIEW_REGISTRATION": {
                    String msg;
                    synchronized (writeLock) {
                        msg = store.reviewRegistration(actor, req.registrationId, req.approve, req.note);
                    }
                    conn.send(WsMessage.response("REVIEW_REGISTRATION", "OK", msg).toJson());
                    log("[REVIEW] " + msg);
                    broadcastDataSync("[Xác nhận ca] " + msg);
                    break;
                }
                case "SUGGEST_OPTIMAL_SHIFTS": {
                    WsMessage res = WsMessage.response("TEXT_RESULT", "OK", "Đã phân tích gợi ý ca trực tối ưu.");
                    res.textResult = store.suggestOptimalShifts(actor);
                    conn.send(res.toJson());
                    break;
                }
                case "AUTO_BALANCE_PREVIEW": {
                    WsMessage res = WsMessage.response("TEXT_RESULT", "OK", "Đã phân tích cân bằng phân phối ca.");
                    res.textResult = store.buildAutoBalanceReport(actor);
                    conn.send(res.toJson());
                    break;
                }
                default:
                    conn.send(WsMessage.response(req.action, "ERROR", "Không hỗ trợ lệnh: " + req.action).toJson());
            }
        } catch (Exception ex) {
            log("Lỗi xử lý gói tin: " + ex.getMessage());
            conn.send(WsMessage.response("ERROR", "ERROR", ex.getMessage()).toJson());
        }
    }

    // Đẩy đồng bộ bảng ca trực, trạng thái và thông báo thời gian thực tới TẤT CẢ máy Client đang online
    private void broadcastDataSync(String notificationText) {
        int online = sessions.size();
        for (Map.Entry<WebSocket, User> entry : sessions.entrySet()) {
            WebSocket client = entry.getKey();
            User u = entry.getValue();
            if (!client.isOpen()) {
                continue;
            }
            try {
                WsMessage push = WsMessage.response("SYNC_DATA", "EVENT", notificationText);
                push.dashboard = store.loadDashboardData(u, online);
                client.send(push.toJson());
            } catch (Exception ignored) {
            }
        }
    }

    // Liệt kê địa chỉ IPv4 LAN/Wi-Fi thực của máy chủ (bỏ loopback 127.x và link-local 169.254.x)
    public static List<String> getLanIpAddresses() {
        List<String> ips = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address) {
                        String ip = addr.getHostAddress();
                        if (!ip.startsWith("127.") && !ip.startsWith("169.254.")) {
                            ips.add(ip);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        if (ips.isEmpty()) {
            ips.add("127.0.0.1");
        }
        return ips;
    }

    private void log(String text) {
        String line = "[" + LocalTime.now().format(TIME_FMT) + "] " + text;
        if (uiListener != null) {
            uiListener.onLog(line);
        }
    }

    private void notifyClientsChanged() {
        if (uiListener == null) return;
        List<String> items = new ArrayList<>();
        for (Map.Entry<WebSocket, User> e : sessions.entrySet()) {
            String ip = e.getKey().getRemoteSocketAddress().getAddress().getHostAddress();
            User u = e.getValue();
            items.add(u.fullName + " [" + u.roleName + "] - IP: " + ip);
        }
        uiListener.onClientsChanged(items);
    }
}
