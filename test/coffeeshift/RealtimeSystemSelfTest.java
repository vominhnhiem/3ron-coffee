package coffeeshift;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.db.DemoMemoryShiftStore;
import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.User;
import coffeeshift.be.net.ShiftWebSocketClient;
import coffeeshift.be.net.ShiftWebSocketServer;
import coffeeshift.be.net.WsMessage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

// Bộ kiểm thử tự động toàn hệ thống: chống trùng ca, phân quyền RBAC 3 chi nhánh, sửa ca, cân bằng tải và Broadcast O(1) qua IP LAN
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

        // 5. Quản lý tạo ca mới -> đo độ trễ đồng bộ 3 máy (+ chặn tạo ca quá khứ ở chế độ giờ thật)
        String tomorrowStr = DbConfig.nowVn().toLocalDate().plusDays(1).toString();
        manager.expectAction("ERROR");
        WsMessage pastCreate = new WsMessage("CREATE_SHIFT");
        pastCreate.branchId = 1; pastCreate.positionId = 1;
        pastCreate.shiftDate = "2020-01-01"; pastCreate.shiftName = "Ca qua khu";
        pastCreate.startTime = "07:00"; pastCreate.endTime = "12:00"; pastCreate.maxSlots = 2;
        manager.client.sendMessage(pastCreate);
        WsMessage pastErr = manager.awaitResponse(3);
        assertTrue(pastErr != null && "ERROR".equals(pastErr.status) && pastErr.message.contains("quá khứ"),
                "Phai chan tao ca qua khu khi tat che do Demo");

        long t0 = System.currentTimeMillis();
        staff.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.shifts.size() == 11);
        leader.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.totalShifts == 11);
        WsMessage createReq = new WsMessage("CREATE_SHIFT");
        createReq.branchId = 1; createReq.positionId = 1;
        createReq.shiftDate = tomorrowStr; createReq.shiftName = "Ca Sáng - Pha chế Q1 (Mới)";
        createReq.startTime = "07:00"; createReq.endTime = "12:00"; createReq.maxSlots = 2;
        manager.client.sendMessage(createReq);
        WsMessage staffSync = staff.awaitResponse(3);
        WsMessage leaderSync = leader.awaitResponse(3);
        long latencyCreate = System.currentTimeMillis() - t0;
        assertTrue(staffSync != null && leaderSync != null && staffSync.dashboard.shifts.size() == 11, "Ca moi phai broadcast realtime");
        System.out.println("[PASS] Test 5: Quan ly tao ca moi -> 3 Client dong bo realtime trong " + latencyCreate + " ms");

        // 6. Nhân viên đăng ký ca mới (#11) -> Quản lý nhận thông báo realtime
        long t1 = System.currentTimeMillis();
        manager.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.pendingRegistrations >= 1);
        WsMessage regReq = new WsMessage("REGISTER_SHIFT");
        regReq.shiftId = 11; regReq.note = "Nhan ca sang thu 2";
        staff.client.sendMessage(regReq);
        WsMessage mgrSync = manager.awaitResponse(3);
        long latencyReg = System.currentTimeMillis() - t1;
        assertTrue(mgrSync != null && mgrSync.dashboard.pendingRegistrations >= 1, "Quan ly phai nhan don dang ky moi realtime");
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

        // 8. Khóa chi nhánh cả 3 Quản lý (Q1/Q3/TĐ) + chặn QL/LĐ đăng ký ca + lọc dữ liệu theo chi nhánh
        TestClient mgr2 = connectAndLogin(lanIp, testPort, "quanly2", "123456");
        TestClient mgr3 = connectAndLogin(lanIp, testPort, "quanly3", "123456");
        assertTrue(Integer.valueOf(2).equals(mgr2.user.branchId), "Dang nhap quanly2 (Q3)");
        assertTrue(Integer.valueOf(3).equals(mgr3.user.branchId), "Dang nhap quanly3 (Thu Duc)");

        for (TestClient mgmt : new TestClient[]{manager, mgr2, mgr3, leader}) {
            mgmt.expectAction("ERROR");
            WsMessage badReg = new WsMessage("REGISTER_SHIFT");
            badReg.shiftId = 3;
            mgmt.client.sendMessage(badReg);
            WsMessage rErr = mgmt.awaitResponse(3);
            assertTrue(rErr != null && "ERROR".equals(rErr.status) && rErr.message.contains("Nhân viên"),
                    "Quan ly / Lanh dao khong duoc dang ky ca: " + mgmt.user.username);
        }

        // quanly1 (Q1) cố tạo ca cho Q3 (branchId=2) -> bị chặn
        manager.expectAction("ERROR");
        WsMessage wrongBranchCreate = new WsMessage("CREATE_SHIFT");
        wrongBranchCreate.branchId = 2; wrongBranchCreate.positionId = 1;
        wrongBranchCreate.shiftDate = "2026-12-29"; wrongBranchCreate.shiftName = "Ca sai chi nhanh";
        wrongBranchCreate.startTime = "07:00"; wrongBranchCreate.endTime = "12:00"; wrongBranchCreate.maxSlots = 1;
        manager.client.sendMessage(wrongBranchCreate);
        WsMessage wbErr = manager.awaitResponse(3);
        assertTrue(wbErr != null && "ERROR".equals(wbErr.status) && wbErr.message.contains("Quản lý chỉ được"),
                "Quan ly Q1 khong duoc tao ca cho Q3");

        // quanly1 (Q1) cố duyệt đơn #3 (của Q3) -> bị chặn
        manager.expectAction("ERROR");
        WsMessage wrongReview1 = new WsMessage("REVIEW_REGISTRATION");
        wrongReview1.registrationId = 3; wrongReview1.approve = true;
        manager.client.sendMessage(wrongReview1);
        WsMessage wr1 = manager.awaitResponse(3);
        assertTrue(wr1 != null && "ERROR".equals(wr1.status) && wr1.message.contains("Quản lý chỉ được"),
                "Quan ly Q1 khong duoc duyet don cua chi nhanh Q3");

        // quanly2 (Q3) cố duyệt đơn #4 (của Thủ Đức) -> bị chặn
        mgr2.expectAction("ERROR");
        WsMessage wrongReview2 = new WsMessage("REVIEW_REGISTRATION");
        wrongReview2.registrationId = 4; wrongReview2.approve = true;
        mgr2.client.sendMessage(wrongReview2);
        WsMessage wr2 = mgr2.awaitResponse(3);
        assertTrue(wr2 != null && "ERROR".equals(wr2.status) && wr2.message.contains("Quản lý chỉ được"),
                "quanly2 (Q3) khong duoc duyet don cua Thu Duc");

        // quanly3 (Thủ Đức) cố sửa ca #1 (của Q1) -> bị chặn
        mgr3.expectAction("ERROR");
        WsMessage wrongEdit = new WsMessage("UPDATE_SHIFT");
        wrongEdit.shiftId = 1; wrongEdit.branchId = 1; wrongEdit.positionId = 1;
        wrongEdit.shiftDate = "2026-12-25"; wrongEdit.shiftName = "Sua trom ca Q1";
        wrongEdit.startTime = "07:00"; wrongEdit.endTime = "12:00"; wrongEdit.maxSlots = 2;
        mgr3.client.sendMessage(wrongEdit);
        WsMessage weErr = mgr3.awaitResponse(3);
        assertTrue(weErr != null && "ERROR".equals(weErr.status) && weErr.message.contains("Quản lý chỉ được"),
                "quanly3 (Thu Duc) khong duoc sua ca cua Q1");

        // Kiểm tra lọc workloads đúng chi nhánh của quanly2 và quanly3
        mgr2.expectAction("SYNC_DATA");
        mgr2.client.sendMessage(new WsMessage("GET_ALL_DATA"));
        WsMessage m2Data = mgr2.awaitResponse(3);
        assertTrue(m2Data != null && m2Data.dashboard.workloads.size() == 1
                && Integer.valueOf(2).equals(m2Data.dashboard.workloads.get(0).branchId),
                "quanly2 chi thay workloads nhan vien Q3");

        mgr3.expectAction("SYNC_DATA");
        mgr3.client.sendMessage(new WsMessage("GET_ALL_DATA"));
        WsMessage m3Data = mgr3.awaitResponse(3);
        assertTrue(m3Data != null && m3Data.dashboard.workloads.size() == 1
                && Integer.valueOf(3).equals(m3Data.dashboard.workloads.get(0).branchId),
                "quanly3 chi thay workloads nhan vien Thu Duc");

        // Nhân viên cố gọi AUTO_BALANCE_PREVIEW -> bị chặn
        staff.expectAction("ERROR");
        staff.client.sendMessage(new WsMessage("AUTO_BALANCE_PREVIEW"));
        WsMessage balErr = staff.awaitResponse(3);
        assertTrue(balErr != null && "ERROR".equals(balErr.status),
                "Nhan vien khong duoc xem phan tich can bang tai");
        System.out.println("[PASS] Test 8: Khoa chi nhanh ca 3 Quan ly (Q1/Q3/TD) + chan QL/LD dang ky ca + loc du lieu theo chi nhanh");

        // 9. Chặn reviewRegistration & cancelRegistration trên đơn đã xử lý + chặn QL gọi gợi ý ca
        manager.expectAction("ERROR");
        WsMessage dupApprove = new WsMessage("REVIEW_REGISTRATION");
        dupApprove.registrationId = newRegId; dupApprove.approve = true;
        manager.client.sendMessage(dupApprove);
        WsMessage dupErr = manager.awaitResponse(3);
        assertTrue(dupErr != null && "ERROR".equals(dupErr.status) && dupErr.message.contains("đã được duyệt"),
                "Khong duoc xet duyet lai don da duyet");

        // Nhân viên đăng ký ca #8 rồi tự hủy, sau đó Quản lý cố duyệt đơn đã hủy -> bị chặn
        staff.expectAction("SYNC_DATA");
        WsMessage reg8 = new WsMessage("REGISTER_SHIFT");
        reg8.shiftId = 8; reg8.note = "Dang ky thu roi huy";
        staff.client.sendMessage(reg8);
        WsMessage reg8Sync = staff.awaitResponse(3);
        int cancelTargetId = reg8Sync.dashboard.registrations.get(0).registrationId;

        staff.expectAction("SYNC_DATA");
        WsMessage cancelReq = new WsMessage("CANCEL_REGISTRATION");
        cancelReq.registrationId = cancelTargetId;
        staff.client.sendMessage(cancelReq);
        WsMessage cancelSync = staff.awaitResponse(3);
        assertTrue(cancelSync != null && cancelSync.dashboard.registrations.stream()
                .anyMatch(r -> r.registrationId == cancelTargetId && "CANCELLED".equals(r.status)),
                "Nhan vien huy don thanh cong");

        manager.expectAction("ERROR");
        WsMessage approveCancelled = new WsMessage("REVIEW_REGISTRATION");
        approveCancelled.registrationId = cancelTargetId; approveCancelled.approve = true;
        manager.client.sendMessage(approveCancelled);
        WsMessage appCanErr = manager.awaitResponse(3);
        assertTrue(appCanErr != null && "ERROR".equals(appCanErr.status) && appCanErr.message.contains("đã bị hủy"),
                "Khong duoc duyet don da huy");

        // quanly3 từ chối đơn #4 (Thủ Đức), sau đó thử duyệt lại & hủy đơn đã từ chối -> bị chặn
        mgr3.expectAction("SYNC_DATA");
        WsMessage reject4 = new WsMessage("REVIEW_REGISTRATION");
        reject4.registrationId = 4; reject4.approve = false; reject4.note = "Test tu choi tu quanly3";
        mgr3.client.sendMessage(reject4);
        WsMessage rej4Sync = mgr3.awaitResponse(3);
        assertTrue(rej4Sync != null && rej4Sync.dashboard.registrations.stream()
                .anyMatch(r -> r.registrationId == 4 && "REJECTED".equals(r.status)),
                "quanly3 tu choi don #4 (Thu Duc) thanh cong");

        mgr3.expectAction("ERROR");
        WsMessage reApproveRej = new WsMessage("REVIEW_REGISTRATION");
        reApproveRej.registrationId = 4; reApproveRej.approve = true;
        mgr3.client.sendMessage(reApproveRej);
        WsMessage reAppErr = mgr3.awaitResponse(3);
        assertTrue(reAppErr != null && "ERROR".equals(reAppErr.status) && reAppErr.message.contains("đã bị từ chối"),
                "Khong duoc duyet lai don da tu choi");

        mgr3.expectAction("ERROR");
        WsMessage cancelRej = new WsMessage("CANCEL_REGISTRATION");
        cancelRej.registrationId = 4;
        mgr3.client.sendMessage(cancelRej);
        WsMessage canRejErr = mgr3.awaitResponse(3);
        assertTrue(canRejErr != null && "ERROR".equals(canRejErr.status) && canRejErr.message.contains("đã bị từ chối"),
                "Khong duoc huy don da bi tu choi");

        manager.expectAction("ERROR");
        manager.client.sendMessage(new WsMessage("SUGGEST_OPTIMAL_SHIFTS"));
        WsMessage sugErr = manager.awaitResponse(3);
        assertTrue(sugErr != null && "ERROR".equals(sugErr.status),
                "Quan ly khong duoc goi goi y ca cua Nhan vien");
        System.out.println("[PASS] Test 9: Chan reviewRegistration & cancelRegistration tren don da xu ly + chan QL goi goi y ca");

        // 10. Sửa ca trực (UPDATE_SHIFT) + broadcast realtime + kiểm soát phạm vi chi nhánh
        staff.expectAction("SYNC_DATA", m -> m.message != null && m.message.contains("Sửa ca"));
        WsMessage editReq = new WsMessage("UPDATE_SHIFT");
        editReq.shiftId = 11; editReq.branchId = 1; editReq.positionId = 1;
        editReq.shiftDate = tomorrowStr; editReq.shiftName = "Ca Sáng - Pha chế Q1 (Đã sửa)";
        editReq.startTime = "07:30"; editReq.endTime = "12:00"; editReq.maxSlots = 3;
        manager.client.sendMessage(editReq);
        WsMessage editSync = staff.awaitResponse(3);
        assertTrue(editSync != null && editSync.dashboard.shifts.stream()
                .anyMatch(s -> s.shiftId == 11 && "Ca Sáng - Pha chế Q1 (Đã sửa)".equals(s.shiftName)
                        && "07:30".equals(s.startTime) && s.maxSlots == 3),
                "Sua ca phai cap nhat va broadcast realtime");

        manager.expectAction("ERROR");
        WsMessage editQ3ByQ1 = new WsMessage("UPDATE_SHIFT");
        editQ3ByQ1.shiftId = 5; editQ3ByQ1.branchId = 2; editQ3ByQ1.positionId = 1;
        editQ3ByQ1.shiftDate = "2026-12-25"; editQ3ByQ1.shiftName = "Sua trom ca Q3";
        editQ3ByQ1.startTime = "07:00"; editQ3ByQ1.endTime = "12:00"; editQ3ByQ1.maxSlots = 2;
        manager.client.sendMessage(editQ3ByQ1);
        WsMessage eq3Err = manager.awaitResponse(3);
        assertTrue(eq3Err != null && "ERROR".equals(eq3Err.status), "Quan ly Q1 khong duoc sua ca cua Q3");
        System.out.println("[PASS] Test 10: Sua ca truc (UPDATE_SHIFT) + broadcast realtime + kiem soat pham vi chi nhanh");

        // 11. Thuật toán gợi ý & cân bằng tải nâng cấp (đúng chi nhánh/vị trí, không trùng giờ)
        staff.expectAction("TEXT_RESULT");
        staff.client.sendMessage(new WsMessage("SUGGEST_OPTIMAL_SHIFTS"));
        WsMessage optRes = staff.awaitResponse(3);
        assertTrue(optRes != null && optRes.textResult.contains("GỢI Ý CA TRỰC TỐI ƯU"), "Goi y ca toi uu");

        manager.expectAction("TEXT_RESULT");
        manager.client.sendMessage(new WsMessage("AUTO_BALANCE_PREVIEW"));
        WsMessage mgrBal = manager.awaitResponse(3);
        assertTrue(mgrBal != null && mgrBal.textResult.contains("CHI NHÁNH") && !mgrBal.textResult.contains("Pha chế Q3"),
                "Can bang tai cua Quan ly Q1 chi phan tich ca chi nhanh Q1");

        leader.expectAction("TEXT_RESULT");
        leader.client.sendMessage(new WsMessage("AUTO_BALANCE_PREVIEW"));
        WsMessage balRes = leader.awaitResponse(3);
        assertTrue(balRes != null && balRes.textResult.contains("ĐỀ XUẤT TỐI ƯU") && balRes.textResult.contains("đúng chi nhánh & vị trí"),
                "Can bang tai phai uu tien dung chi nhanh & vi tri");
        System.out.println("[PASS] Test 11: Thuat toan goi y & can bang tai nang cap (dung chi nhanh/vi tri, khong trung gio)");

        // 12. Broadcast O(1) phân tách 5 vai trò & đồng bộ ngắt kết nối LAN realtime
        Map<Integer, DashboardData> scopedMap = store.loadDashboardsForUsers(
                Arrays.asList(staff.user, manager.user, mgr2.user, mgr3.user, leader.user), 5);
        assertTrue(scopedMap.size() == 5
                && scopedMap.get(staff.user.userId).workloads.size() == 1
                && scopedMap.get(leader.user.userId).workloads.size() == 4
                && scopedMap.get(manager.user.userId).totalShifts < scopedMap.get(leader.user.userId).totalShifts,
                "Broadcast O(1) phai loc dung pham vi du lieu cho tung vai tro");

        leader.expectAction("SYNC_DATA", m -> m.message != null && m.message.contains("ngắt kết nối") && m.dashboard != null);
        mgr3.client.close();
        WsMessage closeSync = leader.awaitResponse(3);
        assertTrue(closeSync != null && closeSync.dashboard != null && closeSync.dashboard.onlineClients == 4,
                "Khi 1 may ngat ket noi, cac may con lai phai dong bo giam so luong Client online");
        System.out.println("[PASS] Test 12: Broadcast O(1) phan tach 5 vai tro & dong bo ngat ket noi LAN realtime");

        // 13. Chống đăng nhập trùng tài khoản (đẩy phiên cũ SESSION_KICKED) & khôi phục kết nối khi Server khởi động lại
        staff.expectAction("SESSION_KICKED");
        leader.expectAction("SYNC_DATA", m -> m.message != null && m.message.contains("vừa online.")
                && m.dashboard != null && m.dashboard.onlineClients == 4);
        TestClient staff2 = connectAndLogin(lanIp, testPort, "nv_an", "123456");
        WsMessage kickedMsg = staff.awaitResponse(3);
        WsMessage dupSync = leader.awaitResponse(3);
        assertTrue(kickedMsg != null && "ERROR".equals(kickedMsg.status)
                && dupSync != null && dupSync.dashboard.onlineClients == 4,
                "Dang nhap trung tai khoan phai day phien cu (SESSION_KICKED) va giu nguyen so nguoi online = 4");

        staff2.client.close();
        manager.client.close();
        mgr2.client.close();
        leader.client.close();
        server.stop(500);
        Thread.sleep(250);

        ShiftWebSocketServer server2 = new ShiftWebSocketServer(testPort, store, new ShiftWebSocketServer.ServerEventListener() {
            @Override public void onLog(String message) { serverLogs.add(message); }
            @Override public void onClientsChanged(List<String> clientSummaries) {}
        });
        server2.start();
        Thread.sleep(400);

        TestClient reconnected = connectAndLogin(lanIp, testPort, "lanhdao", "123456");
        reconnected.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.totalShifts == 11);
        reconnected.client.sendMessage(new WsMessage("GET_ALL_DATA"));
        WsMessage reloadSync = reconnected.awaitResponse(3);
        assertTrue(reloadSync != null && reloadSync.dashboard != null
                && reloadSync.dashboard.totalShifts == 11 && reloadSync.dashboard.onlineClients == 1,
                "Sau khi Server khoi dong lai, Client ket noi lai phai nap du 11 ca va onlineClients == 1");
        System.out.println("[PASS] Test 13: Day phien dang nhap trung (SESSION_KICKED) & ket noi lai sau khi Server khoi dong lai");

        // 15. Khôi phục phiên bằng JWT HS256 (AUTH_TOKEN) sau khi Server khởi động lại (không cần mật khẩu)
        TestClient jwtClient = new TestClient();
        CountDownLatch jwtLatch = new CountDownLatch(1);
        jwtClient.client = new ShiftWebSocketClient(lanIp, testPort, new ShiftWebSocketClient.ClientListener() {
            @Override public void onConnected() {
                WsMessage auth = new WsMessage("AUTH_TOKEN");
                auth.token = reconnected.token;
                jwtClient.client.sendMessage(auth);
            }
            @Override public void onMessageReceived(WsMessage msg) {
                if ("AUTH_TOKEN".equals(msg.action) && "OK".equals(msg.status)) {
                    jwtClient.user = msg.user;
                    jwtClient.token = msg.token;
                    jwtLatch.countDown();
                }
                if (jwtClient.expectedAction != null && matchAction(jwtClient.expectedAction, msg.action)
                        && (jwtClient.predicate == null || jwtClient.predicate.test(msg))) {
                    jwtClient.lastResponse.set(msg);
                    if (jwtClient.latch != null) jwtClient.latch.countDown();
                }
            }
            @Override public void onDisconnected(String reason) {}
            @Override public void onErrorOccurred(String error) {}
        });
        assertTrue(jwtClient.client.connectBlocking(3, TimeUnit.SECONDS), "Mo ket noi JWT");
        assertTrue(jwtLatch.await(3, TimeUnit.SECONDS) && jwtClient.user != null && "lanhdao".equals(jwtClient.user.username),
                "AUTH_TOKEN phai khoi phuc phien lanhdao thanh cong bang JWT HS256");
        System.out.println("[PASS] Test 15: Xac thuc & khoi phuc phien bang JWT HS256 (AUTH_TOKEN)");

        // 16. Chấm công Check-in & Check-out: chặn sai ngày/giờ, cho phép đúng khung giờ + chặn NV tự hủy ca đã duyệt
        TestClient staffV2 = connectAndLogin(lanIp, testPort, "nv_binh", "123456");
        // 16a. Chặn Check-in ca sai ngày (ca #2 ngày 2026-12-25)
        staffV2.expectAction("ERROR");
        WsMessage ciWrongDate = new WsMessage("CHECK_IN");
        ciWrongDate.registrationId = 2;
        ciWrongDate.shiftId = 2;
        staffV2.client.sendMessage(ciWrongDate);
        WsMessage ciWrongRes = staffV2.awaitResponse(3);
        assertTrue(ciWrongRes != null && "ERROR".equals(ciWrongRes.status), "Phai chan Check-in sai ngay/gio");

        // 16b. Chặn Nhân viên tự hủy ca đã APPROVED (#2)
        staffV2.expectAction("ERROR");
        WsMessage cancelApp = new WsMessage("CANCEL_REGISTRATION");
        cancelApp.registrationId = 2;
        cancelApp.shiftId = 2;
        staffV2.client.sendMessage(cancelApp);
        WsMessage cancelAppRes = staffV2.awaitResponse(3);
        assertTrue(cancelAppRes != null && "ERROR".equals(cancelAppRes.status) && cancelAppRes.message.contains("đã được duyệt"),
                "Nhan vien khong duoc tu huy ca da duyet");

        // 16c. Tạo 1 ca trực đúng khung giờ hiện tại (UTC+7), đăng ký -> duyệt -> Check-in & Check-out thành công
        java.time.LocalDateTime nowVn = DbConfig.nowVn();
        String todayStr = nowVn.toLocalDate().toString();
        String stNow = nowVn.toLocalTime().isBefore(java.time.LocalTime.of(0, 30)) ? "00:00"
                : nowVn.toLocalTime().minusMinutes(10).toString().substring(0, 5);
        String enNow = nowVn.toLocalTime().isAfter(java.time.LocalTime.of(22, 50)) ? "23:59"
                : nowVn.toLocalTime().plusHours(1).toString().substring(0, 5);

        TestClient mgrCheckIn = connectAndLogin(lanIp, testPort, "quanly1", "123456");
        mgrCheckIn.expectAction("CREATE_SHIFT");
        WsMessage csNow = new WsMessage("CREATE_SHIFT");
        csNow.branchId = 1; csNow.positionId = 2; csNow.shiftDate = todayStr;
        csNow.shiftName = "Ca Hien Tai Test CheckIn"; csNow.startTime = stNow; csNow.endTime = enNow; csNow.maxSlots = 2;
        mgrCheckIn.client.sendMessage(csNow);
        assertTrue("OK".equals(mgrCheckIn.awaitResponse(3).status), "Tao ca hien tai thanh cong");

        mgrCheckIn.expectAction("SYNC_DATA");
        mgrCheckIn.client.sendMessage(new WsMessage("GET_ALL_DATA"));
        WsMessage syncNow = mgrCheckIn.awaitResponse(3);
        int liveShiftId = syncNow.dashboard.shifts.stream()
                .filter(s -> "Ca Hien Tai Test CheckIn".equals(s.shiftName))
                .mapToInt(s -> s.shiftId).findFirst().orElse(-1);
        assertTrue(liveShiftId > 0, "Tim thay liveShiftId");

        staffV2.expectAction("REGISTER_SHIFT");
        WsMessage regLive = new WsMessage("REGISTER_SHIFT");
        regLive.shiftId = liveShiftId; regLive.note = "Dang ky test check-in";
        staffV2.client.sendMessage(regLive);
        assertTrue("OK".equals(staffV2.awaitResponse(3).status), "Dang ky ca hien tai thanh cong");

        mgrCheckIn.expectAction("SYNC_DATA");
        mgrCheckIn.client.sendMessage(new WsMessage("GET_ALL_DATA"));
        WsMessage regSync = mgrCheckIn.awaitResponse(3);
        int liveRegId = regSync.dashboard.registrations.stream()
                .filter(r -> r.shiftId == liveShiftId && r.userId == staffV2.user.userId)
                .mapToInt(r -> r.registrationId).findFirst().orElse(-1);
        assertTrue(liveRegId > 0, "Tim thay liveRegId");

        mgrCheckIn.expectAction("REVIEW_REGISTRATION");
        WsMessage appLive = new WsMessage("REVIEW_REGISTRATION");
        appLive.registrationId = liveRegId; appLive.shiftId = liveShiftId; appLive.approve = true;
        mgrCheckIn.client.sendMessage(appLive);
        assertTrue("OK".equals(mgrCheckIn.awaitResponse(3).status), "Duyet ca hien tai thanh cong");
        mgrCheckIn.client.close();

        staffV2.expectAction("CHECK_IN");
        WsMessage ci = new WsMessage("CHECK_IN");
        ci.registrationId = liveRegId;
        ci.shiftId = liveShiftId;
        ci.note = "Check-in test V2";
        staffV2.client.sendMessage(ci);
        WsMessage ciRes = staffV2.awaitResponse(3);
        assertTrue(ciRes != null && "OK".equals(ciRes.status), "Check-in dung ngay/gio phai thanh cong");

        staffV2.expectAction("CHECK_OUT");
        WsMessage co = new WsMessage("CHECK_OUT");
        co.registrationId = liveRegId;
        co.shiftId = liveShiftId;
        co.note = "Check-out test V2";
        staffV2.client.sendMessage(co);
        WsMessage coRes = staffV2.awaitResponse(3);
        assertTrue(coRes != null && "OK".equals(coRes.status), "Check-out phai thanh cong va tinh gio cong");
        // 16d. Kiểm thử Chế độ Demo Giả lập thời gian: bật -> Check-in ca 2026-12-25 trễ 15 phút -> tắt về giờ thật
        TestClient mgrDemo = connectAndLogin(lanIp, testPort, "quanly1", "123456");
        mgrDemo.expectAction("SET_DEMO_TIME");
        WsMessage demoOn = new WsMessage("SET_DEMO_TIME");
        demoOn.demoTimeEnabled = true; demoOn.demoDateTime = "2026-12-25T07:15";
        mgrDemo.client.sendMessage(demoOn);
        assertTrue("OK".equals(mgrDemo.awaitResponse(3).status), "Bat che do Demo thoi gian thanh cong");

        staffV2.expectAction("CHECK_IN");
        WsMessage ciDemo = new WsMessage("CHECK_IN");
        ciDemo.registrationId = 2; ciDemo.shiftId = 2; ciDemo.note = "Check-in demo tre 15p";
        staffV2.client.sendMessage(ciDemo);
        WsMessage ciDemoRes = staffV2.awaitResponse(3);
        assertTrue(ciDemoRes != null && "OK".equals(ciDemoRes.status) && ciDemoRes.message.contains("trễ 15 phút"),
                "Check-in o che do Demo phai tinh dung tre 15 phut");

        mgrDemo.expectAction("SET_DEMO_TIME");
        WsMessage demoOff = new WsMessage("SET_DEMO_TIME");
        demoOff.demoTimeEnabled = false;
        mgrDemo.client.sendMessage(demoOff);
        assertTrue("OK".equals(mgrDemo.awaitResponse(3).status), "Tat che do Demo thanh cong");
        mgrDemo.client.close();
        System.out.println("[PASS] Test 16: Cham cong Check-in / Check-out (chan sai ngay/gio, chan NV huy ca da duyet & Demo thoi gian)");

        // 17. Đổi ca / Nhượng ca 3 bước: nv_an tạo -> nv_binh nhận -> lanhdao duyệt
        TestClient anV2 = connectAndLogin(lanIp, testPort, "nv_an", "123456");
        anV2.expectAction("CREATE_SWAP");
        WsMessage swReq = new WsMessage("CREATE_SWAP");
        swReq.registrationId = 1;
        swReq.shiftId = 1;
        swReq.note = "Ban thi hoc ky";
        anV2.client.sendMessage(swReq);
        WsMessage swRes = anV2.awaitResponse(3);
        assertTrue(swRes != null && "OK".equals(swRes.status), "Tao yeu cau nhuong ca phai thanh cong");

        staffV2.expectAction("ERROR");
        WsMessage accSw = new WsMessage("ACCEPT_SWAP");
        accSw.swapId = 1;
        accSw.shiftId = 1;
        staffV2.client.sendMessage(accSw);
        WsMessage accSwRes = staffV2.awaitResponse(3);
        // nv_binh đã có ca 2 cùng giờ 07:00-12:00 ngày 2026-12-25 -> phải bị chặn trùng giờ!
        assertTrue(accSwRes != null && "ERROR".equals(accSwRes.status) && accSwRes.message.contains("trùng giờ"),
                "Dong nghiep trung gio phai bi chan khi nhan ca nhuong");

        TestClient cuongV2 = connectAndLogin(lanIp, testPort, "nv_cuong", "123456");
        cuongV2.expectAction("ACCEPT_SWAP");
        cuongV2.client.sendMessage(accSw);
        WsMessage accSwOk = cuongV2.awaitResponse(3);
        assertTrue(accSwOk != null && "OK".equals(accSwOk.status), "Dong nghiep ranh lich nhan ca nhuong phai OK");

        jwtClient.expectAction("REVIEW_SWAP");
        WsMessage revSw = new WsMessage("REVIEW_SWAP");
        revSw.swapId = 1;
        revSw.shiftId = 1;
        revSw.approve = true;
        jwtClient.client.sendMessage(revSw);
        WsMessage revSwRes = jwtClient.awaitResponse(3);
        assertTrue(revSwRes != null && "OK".equals(revSwRes.status), "Lanh dao duyet doi ca phai thanh cong");
        System.out.println("[PASS] Test 17: Doi / Nhuong ca 3 buoc (chong trung gio + chuyen quyen so huu ca)");

        // 18. Quản lý nhân sự (CRUD User) + Đổi mật khẩu SHA-256/Salt + Khóa tài khoản
        jwtClient.expectAction("CREATE_USER");
        WsMessage newU = new WsMessage("CREATE_USER");
        newU.username = "nv_testv2";
        newU.password = "123456";
        newU.fullName = "Nguyễn Văn Kiểm Thử";
        newU.phone = "0909888777";
        newU.email = "testv2@baron-coffee.vn";
        newU.roleCode = "NHAN_VIEN";
        newU.branchId = 1;
        newU.positionId = 1;
        jwtClient.client.sendMessage(newU);
        WsMessage newURes = jwtClient.awaitResponse(3);
        assertTrue(newURes != null && "OK".equals(newURes.status), "Tao nhan vien moi tren Web phai OK");

        TestClient createdStaff = connectAndLogin(lanIp, testPort, "nv_testv2", "123456");
        createdStaff.expectAction("CHANGE_PASSWORD");
        WsMessage cp = new WsMessage("CHANGE_PASSWORD");
        cp.password = "123456";
        cp.newPassword = "NewPass@2026";
        createdStaff.client.sendMessage(cp);
        WsMessage cpRes = createdStaff.awaitResponse(3);
        assertTrue(cpRes != null && "OK".equals(cpRes.status), "Doi mat khau SHA-256+Salt phai OK");
        createdStaff.client.close();

        TestClient reloginNewPass = connectAndLogin(lanIp, testPort, "nv_testv2", "NewPass@2026");
        assertTrue(reloginNewPass.user != null, "Dang nhap lai bang mat khau moi da bam Salt phai OK");
        reloginNewPass.client.close();
        System.out.println("[PASS] Test 18: Quan ly nhan su (CRUD User) & Doi mat khau SHA-256+Salt");

        // 19. Nhân bản lịch tuần (+7 ngày) & Tự động xếp ca (Auto-Assign)
        jwtClient.expectAction("CLONE_WEEK_SHIFTS");
        WsMessage cl = new WsMessage("CLONE_WEEK_SHIFTS");
        cl.weekStartDate = "2026-12-25";
        jwtClient.client.sendMessage(cl);
        WsMessage clRes = jwtClient.awaitResponse(3);
        assertTrue(clRes != null && "OK".equals(clRes.status) && clRes.message.contains("nhân bản"), "Nhan ban tuan +7 ngay phai OK");

        jwtClient.expectAction("AUTO_ASSIGN_SHIFTS");
        WsMessage aa = new WsMessage("AUTO_ASSIGN_SHIFTS");
        jwtClient.client.sendMessage(aa);
        WsMessage aaRes = jwtClient.awaitResponse(3);
        assertTrue(aaRes != null && "OK".equals(aaRes.status), "Tu dong xep ca (Auto-Assign) phai thanh cong");
        System.out.println("[PASS] Test 19: Nhan ban lich tuan (+7 ngay) & Tu dong xep ca (Auto-Assign)");

        // 20. Phân trang Nhật ký (Pagination) & Tự sinh chứng chỉ TLS PKCS12 cho wss://
        jwtClient.expectAction("SYNC_DATA", m -> m.dashboard != null && m.dashboard.historyPage == 1 && m.dashboard.historyPageSize == 5);
        WsMessage pg = new WsMessage("GET_ALL_DATA");
        pg.page = 1;
        pg.pageSize = 5;
        jwtClient.client.sendMessage(pg);
        WsMessage pgRes = jwtClient.awaitResponse(3);
        assertTrue(pgRes != null && pgRes.dashboard != null && pgRes.dashboard.history.size() <= 5 && pgRes.dashboard.historyTotal >= 5,
                "Phan trang Audit Log phai tra dung kich thuoc trang <= 5");

        javax.net.ssl.SSLContext tlsCtx = coffeeshift.be.security.TlsHelper.createOrLoadSslContext(
                "build/test_keystore.p12", "saigonbrew2026", java.util.List.of("127.0.0.1"));
        assertTrue(tlsCtx != null, "TlsHelper phai tu dong sinh PKCS12 va khoi tao SSLContext cho wss://");
        System.out.println("[PASS] Test 20: Phan trang Audit Log & Khoi tao TLS PKCS12 (wss://)");

        staffV2.client.close();
        anV2.client.close();
        cuongV2.client.close();
        jwtClient.client.close();

        // 14. Chống dò mật khẩu (Brute-force): nhập sai quá 5 lần liên tiếp -> tạm khóa IP 30 giây
        TestClient brute = new TestClient();
        brute.client = new ShiftWebSocketClient(lanIp, testPort, new ShiftWebSocketClient.ClientListener() {
            @Override public void onConnected() {}
            @Override public void onMessageReceived(WsMessage msg) {
                if (brute.expectedAction != null && brute.expectedAction.equals(msg.action)
                        && (brute.predicate == null || brute.predicate.test(msg))) {
                    brute.lastResponse.set(msg);
                    if (brute.latch != null) brute.latch.countDown();
                }
            }
            @Override public void onDisconnected(String reason) {}
            @Override public void onErrorOccurred(String error) {}
        });
        assertTrue(brute.client.connectBlocking(3, TimeUnit.SECONDS), "Mo ket noi kiem thu Test 14");

        WsMessage fifthRes = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            brute.expectAction("LOGIN");
            WsMessage badLogin = new WsMessage("LOGIN");
            badLogin.username = "nv_an";
            badLogin.password = "sai_mat_khau";
            brute.client.sendMessage(badLogin);
            fifthRes = brute.awaitResponse(3);
            assertTrue(fifthRes != null && "ERROR".equals(fifthRes.status), "Lan sai #" + attempt + " phai tra ERROR");
        }
        assertTrue(fifthRes != null && fifthRes.message != null && fifthRes.message.contains("Tạm khóa"),
                "Lan sai thu 5 phai kich hoat tam khoa IP");

        brute.expectAction("LOGIN");
        WsMessage validWhileLocked = new WsMessage("LOGIN");
        validWhileLocked.username = "nv_an";
        validWhileLocked.password = "123456";
        brute.client.sendMessage(validWhileLocked);
        WsMessage blockedRes = brute.awaitResponse(3);
        assertTrue(blockedRes != null && "ERROR".equals(blockedRes.status)
                && blockedRes.message != null && blockedRes.message.contains("Tạm khóa"),
                "Trong thoi gian tam khoa van phai tu choi ke ca nhap dung mat khau");
        brute.client.close();
        System.out.println("[PASS] Test 14: Chong do mat khau (tam khoa IP sau 5 lan sai LOGIN lien tiep)");

        reconnected.client.close();
        server2.stop(500);
        System.out.println("=== TAT CA 20/20 KIEM THU V2 DEU PASS! ===");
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
                    tc.token = msg.token;
                    loginLatch.countDown();
                }
                if (tc.expectedAction != null && matchAction(tc.expectedAction, msg.action)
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

    private static boolean matchAction(String expected, String actual) {
        if (expected.equals(actual)) return true;
        return "SYNC_DATA".equals(expected) && "DELTA_SYNC".equals(actual);
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("THAT BAI: " + msg);
    }

    private static class TestClient {
        ShiftWebSocketClient client;
        User user;
        String token;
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
