package coffeeshift;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.db.DemoMemoryShiftStore;
import coffeeshift.be.model.User;
import coffeeshift.be.net.ShiftWebSocketClient;
import coffeeshift.be.net.ShiftWebSocketServer;
import coffeeshift.be.net.StaffWebPortalServer;
import coffeeshift.be.net.WsMessage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

// Bộ kiểm thử tự động toàn hệ thống: chống trùng ca, phân quyền RBAC, 3 Client WebSocket qua IP LAN và Cổng Web HTTP 8080
public class RealtimeSystemSelfTest {

    public static void main(String[] args) throws Exception {
        System.out.println("=== BAT DAU KIEM THU TU DONG HE THONG CA TRUC REALTIME ===");

        // 1. Kiểm thử hàm chống trùng giờ
        assertTrue(DbConfig.isTimeOverlap("07:00", "12:00", "10:00", "15:00"), "07-12 phai trung voi 10-15");
        assertTrue(!DbConfig.isTimeOverlap("07:00", "12:00", "12:00", "17:00"), "07-12 lien ke 12-17 khong duoc tinh la trung");
        assertTrue(Math.abs(DbConfig.calcHours("07:00", "12:00") - 5.0) < 0.01, "07-12 phai bang 5 gio");
        System.out.println("[PASS] Test 1: Logic chong trung khung gio & tinh gio lam");

        // 2. Khởi động WebSocket Server trên 0.0.0.0:18887 và kiểm thử 3 Client kết nối qua IP LAN thật
        int testPort = 18887;
        String lanIp = ShiftWebSocketServer.getLanIpAddresses().get(0);
        DemoMemoryShiftStore store = new DemoMemoryShiftStore();
        List<String> serverLogs = new ArrayList<>();
        ShiftWebSocketServer server = new ShiftWebSocketServer(testPort, store, new ShiftWebSocketServer.ServerEventListener() {
            @Override public void onLog(String message) { serverLogs.add(message); }
            @Override public void onClientsChanged(List<String> clientSummaries) {}
        });
        server.start();
        Thread.sleep(400);

        TestClient staff = connectAndLogin(lanIp, testPort, "nv_an", "123456");
        TestClient manager = connectAndLogin(lanIp, testPort, "quanly1", "123456");
        TestClient leader = connectAndLogin(lanIp, testPort, "lanhdao", "123456");
        assertTrue(staff.user != null && "NHAN_VIEN".equals(staff.user.roleCode), "Dang nhap Nhan vien");
        assertTrue(manager.user != null && "QUAN_LY".equals(manager.user.roleCode), "Dang nhap Quan ly");
        assertTrue(leader.user != null && "LANH_DAO".equals(leader.user.roleCode), "Dang nhap Lanh dao");
        System.out.println("[PASS] Test 2: 3 Client (Nhan vien / Quan ly / Lanh dao) ket noi qua IP LAN " + lanIp + ":" + testPort);
        Thread.sleep(100);

        // 3. Test phân quyền RBAC: Nhân viên cố tạo ca -> phải bị từ chối
        staff.expectAction("ERROR");
        WsMessage illegalCreate = new WsMessage("CREATE_SHIFT");
        illegalCreate.branchId = 1; illegalCreate.positionId = 1;
        illegalCreate.shiftDate = "2026-12-28"; illegalCreate.shiftName = "Ca test";
        illegalCreate.startTime = "07:00"; illegalCreate.endTime = "12:00"; illegalCreate.maxSlots = 1;
        staff.client.sendMessage(illegalCreate);
        WsMessage errRes = staff.awaitResponse(3);
        assertTrue(errRes != null && "ERROR".equals(errRes.status), "Nhan vien khong duoc phep tao ca");
        System.out.println("[PASS] Test 3: Phan quyen RBAC chan Nhan vien tao ca");

        // 4. Test chống trùng giờ cùng ngày
        staff.expectAction("ERROR");
        WsMessage overlapReq = new WsMessage("REGISTER_SHIFT");
        overlapReq.shiftId = 5;
        overlapReq.note = "Thu dang ky trung gio";
        staff.client.sendMessage(overlapReq);
        WsMessage overlapRes = staff.awaitResponse(3);
        assertTrue(overlapRes != null && overlapRes.message.contains("Trùng giờ"), "He thong phai chan trung gio lam");
        System.out.println("[PASS] Test 4: Chong trung gio lam hoat dong chinh xac");

        // 5. Quản lý tạo ca mới -> đo độ trễ đồng bộ 3 máy
        long t0 = System.currentTimeMillis();
        staff.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.totalShifts == 11);
        leader.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.totalShifts == 11);
        WsMessage createReq = new WsMessage("CREATE_SHIFT");
        createReq.branchId = 1; createReq.positionId = 1;
        createReq.shiftDate = "2026-12-28"; createReq.shiftName = "Ca Sáng - Pha chế Q1 (Mới)";
        createReq.startTime = "07:00"; createReq.endTime = "12:00"; createReq.maxSlots = 2;
        manager.client.sendMessage(createReq);
        WsMessage staffSync = staff.awaitResponse(3);
        WsMessage leaderSync = leader.awaitResponse(3);
        long latencyCreate = System.currentTimeMillis() - t0;
        assertTrue(staffSync != null && leaderSync != null && staffSync.dashboard.totalShifts == 11, "Ca moi phai broadcast realtime");
        System.out.println("[PASS] Test 5: Quan ly tao ca moi -> 3 Client dong bo realtime trong " + latencyCreate + " ms");

        // 6. Nhân viên đăng ký ca mới (#11) -> Quản lý nhận thông báo realtime
        long t1 = System.currentTimeMillis();
        manager.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.pendingRegistrations >= 3);
        WsMessage regReq = new WsMessage("REGISTER_SHIFT");
        regReq.shiftId = 11; regReq.note = "Nhan ca sang thu 2";
        staff.client.sendMessage(regReq);
        WsMessage mgrSync = manager.awaitResponse(3);
        long latencyReg = System.currentTimeMillis() - t1;
        assertTrue(mgrSync != null && mgrSync.dashboard.pendingRegistrations >= 3, "Quan ly phai nhan don dang ky moi realtime");
        int newRegId = mgrSync.dashboard.registrations.get(0).registrationId;
        System.out.println("[PASS] Test 6: Nhan vien dang ky ca #11 -> Quan ly nhan realtime trong " + latencyReg + " ms");

        // 7. Quản lý duyệt ca -> Nhân viên & Lãnh đạo nhận xác nhận realtime
        long t2 = System.currentTimeMillis();
        staff.expectAction("SYNC_DATA", m -> m.message != null && m.message.contains("ĐÃ DUYỆT"));
        leader.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.history.size() >= 8);
        WsMessage appReq = new WsMessage("REVIEW_REGISTRATION");
        appReq.registrationId = newRegId; appReq.approve = true; appReq.note = "Da duyet ca sang";
        manager.client.sendMessage(appReq);
        WsMessage staffAppSync = staff.awaitResponse(3);
        WsMessage leaderAppSync = leader.awaitResponse(3);
        long latencyApprove = System.currentTimeMillis() - t2;
        assertTrue(staffAppSync != null && staffAppSync.message.contains("ĐÃ DUYỆT"), "Nhan vien phai nhan push xac nhan duyet ca");
        assertTrue(leaderAppSync != null && leaderAppSync.dashboard.history.size() >= 8, "Lich su ShiftHistory phai duoc cap nhat");
        System.out.println("[PASS] Test 7: Quan ly duyet ca -> Nhan vien & Lanh dao nhan push realtime trong " + latencyApprove + " ms");

        // 8. Thuật toán gợi ý ca tối ưu & cân bằng tải
        staff.expectAction("TEXT_RESULT");
        staff.client.sendMessage(new WsMessage("SUGGEST_OPTIMAL_SHIFTS"));
        WsMessage optRes = staff.awaitResponse(3);
        assertTrue(optRes != null && optRes.textResult.contains("GỢI Ý CA TRỰC TỐI ƯU"), "Goi y ca toi uu");

        leader.expectAction("TEXT_RESULT");
        leader.client.sendMessage(new WsMessage("AUTO_BALANCE_PREVIEW"));
        WsMessage balRes = leader.awaitResponse(3);
        assertTrue(balRes != null && balRes.textResult.contains("ĐỀ XUẤT TỐI ƯU"), "Can bang phan phoi ca");
        System.out.println("[PASS] Test 8: Thuat toan goi y ca toi uu & can bang tai thanh cong");

        // 9. Kiểm thử Cổng Web Nhân viên (StaffWebPortalServer) phục vụ HTTP 200 UTF-8
        StaffWebPortalServer web = new StaffWebPortalServer(18080, testPort);
        web.start();
        try {
            HttpClient http = HttpClient.newHttpClient();
            HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:18080/")).GET().build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            assertTrue(resp.statusCode() == 200 && resp.body().contains("Sài Gòn Brew") && resp.body().contains(String.valueOf(testPort)),
                    "Cong Web Nhan vien phai tra HTTP 200 va nhung dung cong WS");
            System.out.println("[PASS] Test 9: Cong Web Nhan vien HTTP 200 OK (" + resp.body().length() + " chars)");
        } finally {
            web.stop();
        }

        staff.client.close();
        manager.client.close();
        leader.client.close();
        server.stop(500);
        System.out.println("=== TAT CA 9/9 KIEM THU DEU PASS! ===");
        System.exit(0);
    }

    private static TestClient connectAndLogin(String host, int port, String user, String pass) throws Exception {
        TestClient tc = new TestClient();
        CountDownLatch loginLatch = new CountDownLatch(1);
        tc.client = new ShiftWebSocketClient(host, port, new ShiftWebSocketClient.ClientListener() {
            @Override
            public void onConnected() {
                WsMessage req = new WsMessage("LOGIN");
                req.username = user;
                req.password = pass;
                tc.client.sendMessage(req);
            }

            @Override
            public void onMessageReceived(WsMessage msg) {
                if ("LOGIN".equals(msg.action) && "OK".equals(msg.status)) {
                    tc.user = msg.user;
                    loginLatch.countDown();
                }
                if (tc.expectedAction != null && tc.expectedAction.equals(msg.action)
                        && (tc.predicate == null || tc.predicate.test(msg))) {
                    tc.lastResponse.set(msg);
                    if (tc.latch != null) tc.latch.countDown();
                }
            }

            @Override public void onDisconnected(String reason) {}
            @Override public void onErrorOccurred(String error) {}
        });
        tc.client.connectBlocking(3, TimeUnit.SECONDS);
        assertTrue(loginLatch.await(3, TimeUnit.SECONDS), "Login timeout cho " + user);
        return tc;
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("THAT BAI: " + msg);
    }

    private static class TestClient {
        ShiftWebSocketClient client;
        User user;
        volatile String expectedAction;
        volatile java.util.function.Predicate<WsMessage> predicate;
        volatile CountDownLatch latch;
        final AtomicReference<WsMessage> lastResponse = new AtomicReference<>();

        void expectAction(String action) {
            expectAction(action, null);
        }

        void expectAction(String action, java.util.function.Predicate<WsMessage> predicate) {
            this.lastResponse.set(null);
            this.latch = new CountDownLatch(1);
            this.predicate = predicate;
            this.expectedAction = action;
        }

        WsMessage awaitResponse(int sec) throws InterruptedException {
            return latch.await(sec, TimeUnit.SECONDS) ? lastResponse.get() : null;
        }
    }
}
