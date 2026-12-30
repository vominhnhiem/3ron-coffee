package coffeeshift.be.net;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.db.ShiftStore;
import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.User;
import coffeeshift.be.security.JwtUtil;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import javax.net.ssl.SSLContext;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.DefaultSSLWebSocketServerFactory;
import org.java_websocket.server.WebSocketServer;

// Máy chủ WebSocket V2 lắng nghe 0.0.0.0:<port>: hỗ trợ wss:// TLS, JWT HS256, khóa theo từng ca (per-shift lock), Delta Sync & phân trang
public class ShiftWebSocketServer extends WebSocketServer {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_FAILED_LOGINS = 5;
    private static final long LOGIN_LOCK_MILLIS = 30_000L;
    private static final int MAX_CONNECTIONS_PER_IP = 20;
    private static final int MAX_MESSAGE_CHARS = 32_768;
    private static final int RATE_LIMIT_MAX_MSGS = 30;
    private static final long RATE_LIMIT_WINDOW_MS = 5_000L;
    private static final int SHIFT_LOCK_STRIPES = 64;

    private final ShiftStore store;
    private final ServerEventListener uiListener;
    private final DbConfig config;
    private final EmailNotifier emailNotifier;
    private final GeminiAiAssistant aiAssistant;
    private boolean tlsActive;
    private volatile boolean fallbackMemoryMode;

    // Lưu danh sách Client đã đăng nhập kèm thông tin User & vai trò
    private final Map<WebSocket, User> sessions = new ConcurrentHashMap<>();
    // Lưu IP thật của từng kết nối (ưu tiên X-Forwarded-For khi chạy sau Reverse Proxy như Render)
    private final Map<WebSocket, String> clientIps = new ConcurrentHashMap<>();
    // Bộ đếm tần suất gói tin theo từng kết nối để chống spam/DoS
    private final Map<WebSocket, RateWindow> rateWindows = new ConcurrentHashMap<>();
    // Lưu mốc thời gian đổi mật khẩu (epoch giây) để thu hồi ngay các JWT cũ phát hành trước đó
    private final Map<Integer, Long> passwordChangedAtSec = new ConcurrentHashMap<>();
    // Theo dõi số lần đăng nhập sai theo IP để chống dò mật khẩu (Brute-force)
    private final Map<String, LoginAttempt> loginAttempts = new ConcurrentHashMap<>();
    // Khóa đồng bộ phiên đăng nhập để đảm bảo mỗi tài khoản chỉ giữ 1 kết nối active tại một thời điểm
    private final Object sessionLock = new Object();
    // Mảng 64 khóa cố định (striped lock) thay cho Map vô hạn, tránh rò rỉ RAM khi có nhiều shiftId
    private final Object[] shiftLockStripes = createLockStripes(SHIFT_LOCK_STRIPES);
    private final Object adminLock = new Object();
    // Khóa tuần tự hóa Broadcast để gói đồng bộ sau luôn mang trạng thái mới nhất
    private final Object broadcastLock = new Object();

    // Thread Pool tách việc truy xuất SQL Server khỏi luồng mạng (Flow Control)
    private final ExecutorService workerPool = Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "ws-worker");
        t.setDaemon(true);
        return t;
    });

    private static class LoginAttempt {
        int failedCount;
        long lockedUntilMs;
    }

    private static class RateWindow {
        long windowStartMs;
        int count;
    }

    // Khởi tạo mảng khóa cố định cho striped lock
    private static Object[] createLockStripes(int size) {
        Object[] arr = new Object[size];
        for (int i = 0; i < size; i++) {
            arr[i] = new Object();
        }
        return arr;
    }

    public interface ServerEventListener {
        void onLog(String message);
        void onClientsChanged(List<String> clientSummaries);
    }

    public ShiftWebSocketServer(int port, ShiftStore store, ServerEventListener uiListener) {
        this(port, store, DbConfig.loadDefault(), uiListener);
    }

    public ShiftWebSocketServer(int port, ShiftStore store, DbConfig config, ServerEventListener uiListener) {
        super(new InetSocketAddress("0.0.0.0", port));
        setReuseAddr(true);
        setConnectionLostTimeout(15);
        this.store = store;
        this.config = config == null ? new DbConfig() : config;
        this.uiListener = uiListener;
        this.emailNotifier = new EmailNotifier(this.config, this::log);
        this.aiAssistant = new GeminiAiAssistant(this.config, this::log);
    }

    // Bật lớp mã hóa TLS (wss://) trước khi gọi start()
    public void enableTls(SSLContext sslContext) {
        if (sslContext != null) {
            setWebSocketFactory(new DefaultSSLWebSocketServerFactory(sslContext));
            this.tlsActive = true;
        }
    }

    // Cho biết WebSocket Server hiện đang bật mã hóa wss:// TLS hay chưa
    public boolean isTlsActive() {
        return tlsActive;
    }

    // Đánh dấu server đang chạy chế độ RAM tạm (fallback khi SQL Cloud gián đoạn) để cảnh báo người dùng
    public void setFallbackMemoryMode(boolean fallbackMemoryMode) {
        this.fallbackMemoryMode = fallbackMemoryMode;
    }

    // Lấy khóa đồng bộ theo striped lock (64 ngăn cố định, tránh leak RAM)
    private Object lockForShift(int shiftId) {
        int idx = Math.floorMod(shiftId, SHIFT_LOCK_STRIPES);
        return shiftLockStripes[idx];
    }

    // Dừng Thread Pool, bộ gửi Email và đóng kết nối CSDL an toàn
    @Override
    public void stop(int timeout) throws InterruptedException {
        workerPool.shutdownNow();
        emailNotifier.shutdown();
        try {
            super.stop(timeout);
        } finally {
            store.close();
        }
    }

    // Ghi log khi WebSocket Server bắt đầu lắng nghe kèm danh sách IP LAN
    @Override
    public void onStart() {
        String proto = tlsActive ? "wss://" : "ws://";
        log("WebSocket Server (" + proto + ") đã khởi động trên cổng " + getPort() + " | CSDL: " + store.getStorageLabel());
        log("IP LAN/Wi-Fi để máy khác kết nối: " + String.join(", ", getLanIpAddresses()));
    }

    // Xử lý khi thiết bị mới mở kết nối WebSocket (lấy IP thật qua X-Forwarded-For & chống DoS theo IP)
    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        String remoteIp = resolveHandshakeIp(conn, handshake);
        clientIps.put(conn, remoteIp);
        int sameIpCount = 0;
        for (WebSocket c : getConnections()) {
            if (c != null && c.isOpen() && remoteIp.equals(safeRemoteIp(c))) {
                sameIpCount++;
            }
        }
        if (sameIpCount > MAX_CONNECTIONS_PER_IP) {
            log("[Bảo mật] Từ chối kết nối từ IP " + remoteIp + " (vượt giới hạn " + MAX_CONNECTIONS_PER_IP + " kết nối đồng thời).");
            try {
                conn.send(WsMessage.response("ERROR", "ERROR",
                        "IP của bạn đang mở quá nhiều kết nối đồng thời tới máy chủ.").toJson());
            } catch (Exception ignored) {
            }
            conn.close(4008, "TOO_MANY_CONNECTIONS");
            return;
        }
        log("Kết nối mới từ máy " + remoteIp);
        notifyClientsChanged();
    }

    // Dọn phiên khi Client ngắt kết nối và báo đồng bộ số người online
    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        User u = sessions.remove(conn);
        String ip = safeRemoteIp(conn);
        clientIps.remove(conn);
        rateWindows.remove(conn);
        String who = u == null ? ip : (u.fullName + " (" + u.roleName + ")");
        log("Ngắt kết nối: " + who + (code == 4001 ? " [Bị thay thế bởi phiên mới]" : ""));
        notifyClientsChanged();
        if (u != null && !workerPool.isShutdown()) {
            try {
                workerPool.submit(() -> broadcastDeltaSync("FULL", "[" + who + "] vừa ngắt kết nối.", conn));
            } catch (RejectedExecutionException ignored) {
            }
        }
    }

    // Ghi nhận lỗi kết nối WebSocket
    @Override
    public void onError(WebSocket conn, Exception ex) {
        log("Lỗi WebSocket: " + ex.getMessage());
    }

    // Nhận gói tin JSON từ mạng, kiểm tra kích thước & rate-limit rồi đẩy sang Thread Pool
    @Override
    public void onMessage(WebSocket conn, String rawJson) {
        if (rawJson != null && rawJson.length() > MAX_MESSAGE_CHARS) {
            log("[Bảo mật] Từ chối gói tin vượt quá " + MAX_MESSAGE_CHARS + " ký tự từ " + safeRemoteIp(conn));
            if (conn != null && conn.isOpen()) {
                conn.send(WsMessage.response("ERROR", "ERROR", "Gói tin vượt quá kích thước cho phép.").toJson());
            }
            return;
        }
        if (!allowRateLimit(conn)) {
            if (conn != null && conn.isOpen()) {
                conn.send(WsMessage.response("ERROR", "ERROR", "Bạn thao tác quá nhanh, vui lòng thử lại sau vài giây.").toJson());
            }
            return;
        }
        try {
            workerPool.submit(() -> handleMessage(conn, rawJson));
        } catch (RejectedExecutionException ignored) {
        }
    }

    // Kiểm tra giới hạn tần suất gói tin trên mỗi kết nối (chống spam Thread Pool)
    private boolean allowRateLimit(WebSocket conn) {
        if (conn == null) return false;
        long now = System.currentTimeMillis();
        RateWindow rw = rateWindows.computeIfAbsent(conn, k -> new RateWindow());
        synchronized (rw) {
            if (now - rw.windowStartMs >= RATE_LIMIT_WINDOW_MS) {
                rw.windowStartMs = now;
                rw.count = 1;
                return true;
            }
            rw.count++;
            return rw.count <= RATE_LIMIT_MAX_MSGS;
        }
    }

    // Gắn phiên đăng nhập, đẩy phiên trùng cũ (4001) và cấp phát JWT HS256
    private void attachSessionAndReply(WebSocket conn, User user, String actionName, String welcomeMsg) throws Exception {
        List<WebSocket> kickedConns = new ArrayList<>();
        synchronized (sessionLock) {
            for (Map.Entry<WebSocket, User> entry : sessions.entrySet()) {
                if (entry.getKey() != conn && entry.getValue().userId == user.userId) {
                    kickedConns.add(entry.getKey());
                }
            }
            for (WebSocket oldConn : kickedConns) {
                sessions.remove(oldConn);
            }
            sessions.put(conn, user);
        }
        for (WebSocket oldConn : kickedConns) {
            try {
                if (oldConn.isOpen()) {
                    oldConn.send(WsMessage.response("SESSION_KICKED", "ERROR",
                            "Tài khoản [" + user.username + "] đã đăng nhập trên thiết bị khác (" + safeRemoteIp(conn) + ").").toJson());
                    oldConn.close(4001, "SESSION_KICKED");
                }
            } catch (Exception ignored) {
            }
            log("Đẩy phiên cũ của " + user.fullName + " [" + user.username + "] tại " + safeRemoteIp(oldConn));
        }
        String finalWelcome = fallbackMemoryMode
                ? (welcomeMsg + " [CẢNH BÁO: Máy chủ đang chạy RAM tạm do SQL Cloud gián đoạn]")
                : welcomeMsg;
        WsMessage ok = WsMessage.response(actionName, "OK", finalWelcome);
        ok.user = user;
        ok.token = JwtUtil.sign(user, config.jwtSecret);
        ok.dashboard = attachClockState(store.loadDashboardData(user, sessions.size(), 1, 30));
        conn.send(ok.toJson());
        log(actionName + ": " + user.fullName + " [" + user.roleCode + "] từ " + safeRemoteIp(conn));
        notifyClientsChanged();
        broadcastDeltaSync("FULL", user.fullName + " (" + user.roleName + ") vừa online.", conn);
    }

    // Định tuyến gói tin JSON theo action
    private void handleMessage(WebSocket conn, String rawJson) {
        try {
            WsMessage req = WsMessage.fromJson(rawJson);
            if (req == null || req.action == null) {
                conn.send(WsMessage.response("ERROR", "ERROR", "Gói tin JSON không hợp lệ.").toJson());
                return;
            }

            // 1A. Đăng nhập bằng Username + Password (chống Brute-force theo IP)
            if ("LOGIN".equals(req.action)) {
                String remoteIp = safeRemoteIp(conn);
                LoginAttempt attempt = loginAttempts.get(remoteIp);
                if (attempt != null) {
                    long now = System.currentTimeMillis();
                    synchronized (attempt) {
                        if (now < attempt.lockedUntilMs) {
                            long waitSec = Math.max(1, (attempt.lockedUntilMs - now + 999) / 1000);
                            conn.send(WsMessage.response("LOGIN", "ERROR",
                                    "Tạm khóa đăng nhập do nhập sai quá " + MAX_FAILED_LOGINS
                                            + " lần. Vui lòng thử lại sau " + waitSec + " giây.").toJson());
                            return;
                        } else if (attempt.lockedUntilMs > 0) {
                            attempt.failedCount = 0;
                            attempt.lockedUntilMs = 0;
                        }
                    }
                }
                User user = store.authenticate(req.username, req.password);
                if (user == null) {
                    LoginAttempt rec = loginAttempts.computeIfAbsent(remoteIp, k -> new LoginAttempt());
                    String errMsg;
                    synchronized (rec) {
                        rec.failedCount++;
                        if (rec.failedCount >= MAX_FAILED_LOGINS) {
                            rec.lockedUntilMs = System.currentTimeMillis() + LOGIN_LOCK_MILLIS;
                            log("[Bảo mật] Tạm khóa đăng nhập IP " + remoteIp + " trong "
                                    + (LOGIN_LOCK_MILLIS / 1000) + " giây (sai mật khẩu " + rec.failedCount + " lần liên tiếp).");
                            errMsg = "Bạn đã nhập sai quá " + MAX_FAILED_LOGINS
                                    + " lần. Tạm khóa đăng nhập trong " + (LOGIN_LOCK_MILLIS / 1000) + " giây.";
                        } else {
                            errMsg = "Sai tên đăng nhập hoặc mật khẩu (còn "
                                    + (MAX_FAILED_LOGINS - rec.failedCount) + " lần thử).";
                        }
                    }
                    conn.send(WsMessage.response("LOGIN", "ERROR", errMsg).toJson());
                    return;
                }
                loginAttempts.remove(remoteIp);
                attachSessionAndReply(conn, user, "LOGIN", "Đăng nhập thành công: " + user.fullName);
                return;
            }

            // 1B. Khôi phục phiên bằng JWT HS256 (không mất phiên khi khởi động lại Server hoặc rớt Wi-Fi)
            if ("AUTH_TOKEN".equals(req.action)) {
                JwtUtil.Claims claims = JwtUtil.verify(req.token, config.jwtSecret);
                if (claims == null) {
                    conn.send(WsMessage.response("AUTH_TOKEN", "ERROR", "Phiên JWT không hợp lệ hoặc đã hết hạn. Vui lòng đăng nhập lại.").toJson());
                    return;
                }
                Long changedAt = passwordChangedAtSec.get(claims.userId);
                if (changedAt != null && claims.iat < changedAt) {
                    conn.send(WsMessage.response("AUTH_TOKEN", "ERROR", "Mật khẩu đã thay đổi, phiên JWT cũ đã bị thu hồi. Vui lòng đăng nhập lại.").toJson());
                    return;
                }
                User user = store.findActiveUserById(claims.userId);
                if (user == null) {
                    conn.send(WsMessage.response("AUTH_TOKEN", "ERROR", "Tài khoản đã bị khóa hoặc không tồn tại.").toJson());
                    return;
                }
                attachSessionAndReply(conn, user, "AUTH_TOKEN", "Khôi phục phiên JWT thành công: " + user.fullName);
                return;
            }

            // Kiểm tra phiên đăng nhập
            User actor = sessions.get(conn);
            if (actor == null) {
                conn.send(WsMessage.response(req.action, "ERROR", "Bạn chưa đăng nhập.").toJson());
                return;
            }

            // 2. Xử lý các thao tác nghiệp vụ V1 + V2
            switch (req.action) {
                case "GET_ALL_DATA": {
                    int page = req.page <= 0 ? 1 : req.page;
                    int pageSize = req.pageSize <= 0 ? 30 : req.pageSize;
                    WsMessage res = WsMessage.response("SYNC_DATA", "OK", "Đã làm mới dữ liệu.");
                    res.dashboard = attachClockState(store.loadDashboardData(actor, sessions.size(), page, pageSize));
                    conn.send(res.toJson());
                    break;
                }
                case "CREATE_SHIFT": {
                    String msg;
                    synchronized (adminLock) {
                        msg = store.createShift(actor, req.branchId, req.positionId, req.shiftDate,
                                req.shiftName, req.startTime, req.endTime, req.maxSlots);
                    }
                    conn.send(WsMessage.response("CREATE_SHIFT", "OK", msg).toJson());
                    log("[CREATE_SHIFT] " + msg);
                    broadcastDeltaSync("SHIFTS", "[Ca mới] " + msg, null);
                    break;
                }
                case "UPDATE_SHIFT": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.updateShift(actor, req.shiftId, req.branchId, req.positionId, req.shiftDate,
                                req.shiftName, req.startTime, req.endTime, req.maxSlots);
                    }
                    conn.send(WsMessage.response("UPDATE_SHIFT", "OK", msg).toJson());
                    log("[EDIT_SHIFT] " + msg);
                    broadcastDeltaSync("SHIFTS", "[Sửa ca] " + msg, null);
                    break;
                }
                case "UPDATE_SHIFT_STATUS": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.updateShiftStatus(actor, req.shiftId, req.newStatus);
                    }
                    conn.send(WsMessage.response("UPDATE_SHIFT_STATUS", "OK", msg).toJson());
                    log("[UPDATE_SHIFT] " + msg);
                    broadcastDeltaSync("SHIFTS", "[Cập nhật ca] " + msg, null);
                    break;
                }
                case "REGISTER_SHIFT": {
                    // Khóa riêng theo từng shiftId (per-shift lock) chống tranh chấp slot cuối mà không chặn các ca khác
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.registerShift(actor, req.shiftId, req.note);
                    }
                    conn.send(WsMessage.response("REGISTER_SHIFT", "OK", "Đăng ký thành công! Đang chờ Quản lý duyệt.").toJson());
                    log("[REGISTER] " + msg);
                    broadcastDeltaSync("REGISTRATIONS", "[Đăng ký mới] " + msg, null);
                    break;
                }
                case "CANCEL_REGISTRATION": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.cancelRegistration(actor, req.registrationId);
                    }
                    conn.send(WsMessage.response("CANCEL_REGISTRATION", "OK", msg).toJson());
                    log("[CANCEL] " + msg);
                    broadcastDeltaSync("REGISTRATIONS", "[Hủy đăng ký] " + msg, null);
                    break;
                }
                case "REVIEW_REGISTRATION": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.reviewRegistration(actor, req.registrationId, req.approve, req.note);
                    }
                    conn.send(WsMessage.response("REVIEW_REGISTRATION", "OK", msg).toJson());
                    log("[REVIEW] " + msg);
                    broadcastDeltaSync("REGISTRATIONS", "[Xác nhận ca] " + msg, null);
                    // Luôn tra Email thật của nhân viên từ CSDL (bỏ qua mọi email do client tự gửi để chống SMTP relay)
                    String targetEmail = store.findEmailByRegistrationId(req.registrationId);
                    notifyEmailIfAvailable(targetEmail, "baron-coffee - Kết quả duyệt ca", msg);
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
                // === 4 NHÓM LỆNH NGHIỆP VỤ V2 ===
                case "CHECK_IN": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.checkIn(actor, req.registrationId, req.note);
                    }
                    conn.send(WsMessage.response("CHECK_IN", "OK", msg).toJson());
                    log("[CHECK_IN] " + msg);
                    broadcastDeltaSync("ATTENDANCE", "[Chấm công] " + msg, null);
                    break;
                }
                case "CHECK_OUT": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.checkOut(actor, req.registrationId, req.note);
                    }
                    conn.send(WsMessage.response("CHECK_OUT", "OK", msg).toJson());
                    log("[CHECK_OUT] " + msg);
                    broadcastDeltaSync("ATTENDANCE", "[Tan ca] " + msg, null);
                    break;
                }
                case "CREATE_SWAP": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.createSwapRequest(actor, req.registrationId, req.targetUserId, req.note);
                    }
                    conn.send(WsMessage.response("CREATE_SWAP", "OK", msg).toJson());
                    log("[CREATE_SWAP] " + msg);
                    broadcastDeltaSync("SWAPS", "[Nhượng ca] " + msg, null);
                    break;
                }
                case "ACCEPT_SWAP": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.acceptSwapRequest(actor, req.swapId);
                    }
                    conn.send(WsMessage.response("ACCEPT_SWAP", "OK", msg).toJson());
                    log("[ACCEPT_SWAP] " + msg);
                    broadcastDeltaSync("SWAPS", "[Nhận ca] " + msg, null);
                    break;
                }
                case "REVIEW_SWAP": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.reviewSwapRequest(actor, req.swapId, req.approve);
                    }
                    conn.send(WsMessage.response("REVIEW_SWAP", "OK", msg).toJson());
                    log("[REVIEW_SWAP] " + msg);
                    broadcastDeltaSync("SWAPS", "[Duyệt đổi ca] " + msg, null);
                    break;
                }
                case "CANCEL_SWAP": {
                    String msg;
                    synchronized (lockForShift(req.shiftId)) {
                        msg = store.cancelSwapRequest(actor, req.swapId);
                    }
                    conn.send(WsMessage.response("CANCEL_SWAP", "OK", msg).toJson());
                    log("[CANCEL_SWAP] " + msg);
                    broadcastDeltaSync("SWAPS", "[Hủy đổi ca] " + msg, null);
                    break;
                }
                case "CREATE_USER": {
                    String msg;
                    synchronized (adminLock) {
                        msg = store.createUser(actor, req.username, req.password, req.fullName, req.phone, req.email,
                                req.roleCode, req.branchId > 0 ? req.branchId : null, req.positionId > 0 ? req.positionId : null);
                    }
                    conn.send(WsMessage.response("CREATE_USER", "OK", msg).toJson());
                    log("[CREATE_USER] " + msg);
                    broadcastDeltaSync("USERS", "[Nhân sự] " + msg, null);
                    break;
                }
                case "UPDATE_USER": {
                    String msg;
                    synchronized (adminLock) {
                        int targetId = req.targetUserId != null ? req.targetUserId : 0;
                        msg = store.updateUser(actor, targetId, req.fullName, req.phone, req.email,
                                req.roleCode, req.branchId > 0 ? req.branchId : null, req.positionId > 0 ? req.positionId : null);
                    }
                    conn.send(WsMessage.response("UPDATE_USER", "OK", msg).toJson());
                    log("[UPDATE_USER] " + msg);
                    broadcastDeltaSync("USERS", "[Nhân sự] " + msg, null);
                    break;
                }
                case "TOGGLE_USER_ACTIVE": {
                    String msg;
                    synchronized (adminLock) {
                        int targetId = req.targetUserId != null ? req.targetUserId : 0;
                        msg = store.toggleUserActive(actor, targetId, req.active);
                    }
                    conn.send(WsMessage.response("TOGGLE_USER_ACTIVE", "OK", msg).toJson());
                    log("[TOGGLE_USER] " + msg);
                    broadcastDeltaSync("USERS", "[Nhân sự] " + msg, null);
                    break;
                }
                case "CHANGE_PASSWORD": {
                    String msg = store.changePassword(actor, req.password, req.newPassword);
                    // Thu hồi toàn bộ JWT phát hành trước thời điểm đổi mật khẩu và cấp token mới tại mốc cutoff
                    long cutoffSec = (System.currentTimeMillis() / 1000L) + 1L;
                    passwordChangedAtSec.put(actor.userId, cutoffSec);
                    WsMessage res = WsMessage.response("CHANGE_PASSWORD", "OK", msg);
                    res.token = JwtUtil.signAt(actor, config.jwtSecret, cutoffSec, 24L * 3600L);
                    conn.send(res.toJson());
                    log("[CHANGE_PASSWORD] " + actor.username);
                    break;
                }
                case "CLONE_WEEK_SHIFTS": {
                    String msg;
                    synchronized (adminLock) {
                        msg = store.cloneWeekShifts(actor, req.weekStartDate, req.branchId > 0 ? req.branchId : null);
                    }
                    conn.send(WsMessage.response("CLONE_WEEK_SHIFTS", "OK", msg).toJson());
                    log("[CLONE_WEEK] " + msg);
                    broadcastDeltaSync("SHIFTS", "[Nhân bản tuần] " + msg, null);
                    break;
                }
                case "AUTO_ASSIGN_SHIFTS": {
                    String msg;
                    synchronized (adminLock) {
                        msg = store.autoAssignShifts(actor, req.branchId > 0 ? req.branchId : null);
                    }
                    conn.send(WsMessage.response("AUTO_ASSIGN_SHIFTS", "OK", msg).toJson());
                    log("[AUTO_ASSIGN] " + msg);
                    broadcastDeltaSync("FULL", "[Tự động xếp ca] " + msg, null);
                    break;
                }
                case "CREATE_BRANCH": {
                    String msg;
                    synchronized (adminLock) {
                        msg = store.createBranch(actor, req.branchCode, req.branchName, req.address);
                    }
                    conn.send(WsMessage.response("CREATE_BRANCH", "OK", msg).toJson());
                    log("[CREATE_BRANCH] " + msg);
                    broadcastDeltaSync("FULL", "[Chi nhánh mới] " + msg, null);
                    break;
                }
                case "SET_DEMO_TIME": {
                    String msg;
                    synchronized (adminLock) {
                        if (req.demoTimeEnabled) {
                            if (req.demoDateTime == null || req.demoDateTime.isBlank()) {
                                throw new IllegalArgumentException("Vui lòng chọn ngày và giờ giả lập.");
                            }
                            String normalized = req.demoDateTime.trim().replace(' ', 'T');
                            if (normalized.length() == 16) normalized += ":00";
                            java.time.LocalDateTime dt = java.time.LocalDateTime.parse(normalized);
                            DbConfig.setDemoClock(dt);
                            msg = actor.fullName + " đã BẬT Chế độ Demo thời gian: " + dt.toString().replace('T', ' ').substring(0, 16);
                        } else {
                            DbConfig.setDemoClock(null);
                            msg = actor.fullName + " đã TẮT Chế độ Demo — quay về thời gian thực (UTC+7).";
                        }
                    }
                    conn.send(WsMessage.response("SET_DEMO_TIME", "OK", msg).toJson());
                    log("[DEMO_TIME] " + msg);
                    broadcastDeltaSync("FULL", msg, null);
                    break;
                }
                case "MARK_NOTIFICATIONS_READ": {
                    String msg = store.markNotificationsRead(actor);
                    WsMessage res = WsMessage.response("MARK_NOTIFICATIONS_READ", "OK", msg);
                    res.dashboard = attachClockState(store.loadDashboardData(actor, sessions.size(), 1, 30));
                    conn.send(res.toJson());
                    break;
                }
                case "AI_CHAT": {
                    DashboardData snap = attachClockState(store.loadDashboardData(actor, sessions.size(), 1, 15));
                    GeminiAiAssistant.AiReply reply = aiAssistant.ask(actor, snap, req.aiPrompt, req.aiHistory);
                    WsMessage res = WsMessage.response("AI_CHAT_REPLY", "OK", "Baron AI đã phản hồi.");
                    res.textResult = reply.text;
                    res.suggestedShiftIds = reply.suggestedShiftIds;
                    res.aiPoweredByGemini = reply.poweredByGemini;
                    conn.send(res.toJson());
                    break;
                }
                default:
                    conn.send(WsMessage.response(req.action, "ERROR", "Không hỗ trợ lệnh: " + req.action).toJson());
            }
        } catch (Exception ex) {
            log("Lỗi xử lý gói tin: " + ex.getMessage());
            if (conn != null && conn.isOpen()) {
                conn.send(WsMessage.response("ERROR", "ERROR", ex.getMessage()).toJson());
            }
        }
    }

    // Gửi email thông báo nền nếu có cấu hình SMTP trong db.properties
    private void notifyEmailIfAvailable(String email, String subject, String body) {
        if (email != null && !email.isBlank()) {
            emailNotifier.sendAsync(email, subject, body);
        }
    }

    // Đồng bộ Delta: cắt bỏ các mảng không liên quan khỏi gói đẩy khi chỉ có 1 nhóm dữ liệu thay đổi, giảm băng thông
    private void broadcastDeltaSync(String scope, String notificationText, WebSocket excludeConn) {
        synchronized (broadcastLock) {
            int online = sessions.size();
            List<Map.Entry<WebSocket, User>> targets = new ArrayList<>();
            Set<User> uniqueUsers = new LinkedHashSet<>();

            for (Map.Entry<WebSocket, User> entry : sessions.entrySet()) {
                WebSocket client = entry.getKey();
                User u = entry.getValue();
                if (client != null && client != excludeConn && client.isOpen() && u != null) {
                    targets.add(new SimpleEntry<>(client, u));
                    uniqueUsers.add(u);
                }
            }
            if (targets.isEmpty()) {
                return;
            }

            Map<Integer, DashboardData> byUser;
            try {
                byUser = store.loadDashboardsForUsers(uniqueUsers, online);
            } catch (Exception ex) {
                log("Lỗi tải dữ liệu Broadcast: " + ex.getMessage());
                return;
            }

            for (Map.Entry<WebSocket, User> target : targets) {
                WebSocket client = target.getKey();
                User u = target.getValue();
                try {
                    DashboardData full = byUser.get(u.userId);
                    DashboardData payload = sliceForDelta(full, scope);
                    String action = "FULL".equals(scope) ? "SYNC_DATA" : "DELTA_SYNC";
                    WsMessage push = WsMessage.response(action, "EVENT", notificationText);
                    push.dashboard = payload;
                    client.send(push.toJson());
                } catch (Exception ex) {
                    log("Lỗi đẩy đồng bộ tới " + safeRemoteIp(client) + ": " + ex.getMessage());
                }
            }
        }
    }

    // Gắn trạng thái Chế độ Giả lập thời gian vào gói DashboardData để mọi thiết bị hiển thị đồng bộ
    private static DashboardData attachClockState(DashboardData d) {
        if (d != null) {
            d.demoTimeEnabled = DbConfig.isDemoClockEnabled();
            d.demoDateTime = DbConfig.getDemoClockIso();
        }
        return d;
    }

    // Tạo gói Delta gọn nhẹ (chỉ gửi các mảng bị tác động + KPI + Thông báo mới) để tiết kiệm băng thông
    private DashboardData sliceForDelta(DashboardData full, String scope) {
        if (full == null || "FULL".equals(scope)) {
            if (full != null) {
                full.deltaScope = "FULL";
                attachClockState(full);
            }
            return full;
        }
        DashboardData d = new DashboardData();
        d.deltaScope = scope;
        attachClockState(d);
        d.totalShifts = full.totalShifts;
        d.openShifts = full.openShifts;
        d.totalRegistrations = full.totalRegistrations;
        d.pendingRegistrations = full.pendingRegistrations;
        d.openSwaps = full.openSwaps;
        d.activeCheckIns = full.activeCheckIns;
        d.unreadNotifications = full.unreadNotifications;
        d.fillRatePercent = full.fillRatePercent;
        d.onlineClients = full.onlineClients;
        d.historyPage = full.historyPage;
        d.historyPageSize = full.historyPageSize;
        d.historyTotal = full.historyTotal;
        d.notifications = full.notifications;
        d.history = full.history;

        if ("SHIFTS".equals(scope)) {
            d.shifts = full.shifts;
            d.registrations = null;
            d.attendances = null;
            d.swaps = null;
            d.users = null;
            d.branches = null;
            d.positions = null;
            d.workloads = null;
        } else if ("REGISTRATIONS".equals(scope)) {
            d.shifts = full.shifts;
            d.registrations = full.registrations;
            d.workloads = full.workloads;
            d.attendances = null;
            d.swaps = null;
            d.users = null;
            d.branches = null;
            d.positions = null;
        } else if ("ATTENDANCE".equals(scope)) {
            d.attendances = full.attendances;
            d.shifts = null;
            d.registrations = null;
            d.swaps = null;
            d.users = null;
            d.branches = null;
            d.positions = null;
            d.workloads = null;
        } else if ("SWAPS".equals(scope)) {
            d.swaps = full.swaps;
            d.registrations = full.registrations;
            d.shifts = null;
            d.attendances = null;
            d.users = null;
            d.branches = null;
            d.positions = null;
            d.workloads = null;
        } else if ("USERS".equals(scope)) {
            d.users = full.users;
            d.workloads = full.workloads;
            d.shifts = null;
            d.registrations = null;
            d.attendances = null;
            d.swaps = null;
            d.branches = null;
            d.positions = null;
        }
        return d;
    }

    // Dò tất cả địa chỉ IPv4 Wi-Fi/LAN thực của máy chủ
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

    // Gắn mốc thời gian HH:mm:ss rồi đẩy dòng log lên giao diện Server
    private void log(String text) {
        String line = "[" + LocalTime.now().format(TIME_FMT) + "] " + text;
        if (uiListener != null) {
            uiListener.onLog(line);
        }
    }

    // Tổng hợp danh sách Client đã đăng nhập để cập nhật bảng thiết bị online
    private void notifyClientsChanged() {
        if (uiListener == null) return;
        List<String> items = new ArrayList<>();
        for (Map.Entry<WebSocket, User> e : sessions.entrySet()) {
            String ip = safeRemoteIp(e.getKey());
            User u = e.getValue();
            items.add(u.fullName + " [" + u.roleName + "] - IP: " + ip);
        }
        uiListener.onClientsChanged(items);
    }

    // Đọc IP thật từ header X-Forwarded-For (khi đứng sau Reverse Proxy như Render) hoặc địa chỉ socket trực tiếp
    private static String resolveHandshakeIp(WebSocket conn, ClientHandshake handshake) {
        if (handshake != null) {
            String xff = handshake.getFieldValue("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                String first = xff.split(",")[0].trim();
                if (!first.isEmpty() && first.length() <= 64) {
                    return first;
                }
            }
        }
        if (conn == null || conn.getRemoteSocketAddress() == null || conn.getRemoteSocketAddress().getAddress() == null) {
            return "unknown";
        }
        return conn.getRemoteSocketAddress().getAddress().getHostAddress();
    }

    // Lấy IP Client an toàn, tránh NullPointerException khi rớt mạng đột ngột
    private String safeRemoteIp(WebSocket conn) {
        if (conn != null) {
            String cached = clientIps.get(conn);
            if (cached != null) return cached;
            if (conn.getRemoteSocketAddress() != null && conn.getRemoteSocketAddress().getAddress() != null) {
                return conn.getRemoteSocketAddress().getAddress().getHostAddress();
            }
        }
        return "unknown";
    }
}
