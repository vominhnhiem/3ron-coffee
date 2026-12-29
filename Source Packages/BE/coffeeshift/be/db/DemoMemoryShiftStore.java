package coffeeshift.be.db;

import coffeeshift.be.model.AttendanceRecord;
import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.DashboardData.OptionItem;
import coffeeshift.be.model.DashboardData.StaffWorkload;
import coffeeshift.be.model.HistoryLog;
import coffeeshift.be.model.NotificationItem;
import coffeeshift.be.model.Registration;
import coffeeshift.be.model.Shift;
import coffeeshift.be.model.ShiftSwap;
import coffeeshift.be.model.User;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// shortcut: Bộ lưu trữ bộ nhớ tạm dùng cho tự kiểm thử hoặc chạy demo nhanh khi SQL Server chưa bật TCP/IP 1433; sản phẩm thật dùng SqlServerShiftStore
public class DemoMemoryShiftStore implements ShiftStore {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final Map<String, String> passwords = new HashMap<>();
    private final List<User> users = new ArrayList<>();
    private final List<OptionItem> branches = new ArrayList<>();
    private final List<OptionItem> positions = new ArrayList<>();
    private final Map<Integer, Long> positionRates = new HashMap<>();
    private final List<Shift> shifts = new ArrayList<>();
    private final List<Registration> registrations = new ArrayList<>();
    private final List<HistoryEntry> history = new ArrayList<>();
    private final List<AttendanceRecord> attendances = new ArrayList<>();
    private final List<ShiftSwap> swaps = new ArrayList<>();
    private final List<NotificationItem> notifications = new ArrayList<>();
    private int nextUserId = 9;
    private int nextShiftId = 1;
    private int nextRegId = 1;
    private int nextHistId = 1;
    private int nextAttId = 1;
    private int nextSwapId = 1;
    private int nextNotifId = 1;

    private static class HistoryEntry {
        final HistoryLog log;
        final int shiftBranchId;
        final Integer actorUserId;
        final Integer regUserId;

        HistoryEntry(HistoryLog log, int shiftBranchId, Integer actorUserId, Integer regUserId) {
            this.log = log;
            this.shiftBranchId = shiftBranchId;
            this.actorUserId = actorUserId;
            this.regUserId = regUserId;
        }
    }

    public DemoMemoryShiftStore() {
        seedCoffeeShopData();
    }

    // Khởi tạo dữ liệu mẫu đồng nhất 100% với script CoffeeShiftDB_3NF.sql
    private void seedCoffeeShopData() {
        branches.add(new OptionItem(1, "baron-coffee - Quận 1"));
        branches.add(new OptionItem(2, "baron-coffee - Quận 3"));
        branches.add(new OptionItem(3, "baron-coffee - Thủ Đức"));

        positions.add(new OptionItem(1, "Pha chế"));
        positions.add(new OptionItem(2, "Thu ngân"));
        positions.add(new OptionItem(3, "Phục vụ"));
        positionRates.put(1, 32000L);
        positionRates.put(2, 28000L);
        positionRates.put(3, 25000L);

        String h = DbConfig.sha256("123456");
        addUser(new User(1, "lanhdao", "Nguyễn Minh Tuấn", "0901000001", "LANH_DAO", "Lãnh đạo chuỗi", null, "Toàn chuỗi", null, "-"), h);
        addUser(new User(2, "quanly1", "Trần Thị Mai Anh", "0901000002", "QUAN_LY", "Quản lý chi nhánh", 1, "baron-coffee - Quận 1", null, "-"), h);
        addUser(new User(3, "quanly2", "Lê Hoàng Nam", "0901000003", "QUAN_LY", "Quản lý chi nhánh", 2, "baron-coffee - Quận 3", null, "-"), h);
        addUser(new User(4, "nv_an", "Phạm Văn An", "0902000001", "NHAN_VIEN", "Nhân viên", 1, "baron-coffee - Quận 1", 1, "Pha chế"), h);
        addUser(new User(5, "nv_binh", "Võ Thị Thanh Bình", "0902000002", "NHAN_VIEN", "Nhân viên", 1, "baron-coffee - Quận 1", 2, "Thu ngân"), h);
        addUser(new User(6, "nv_cuong", "Đỗ Quốc Cường", "0902000003", "NHAN_VIEN", "Nhân viên", 2, "baron-coffee - Quận 3", 3, "Phục vụ"), h);
        addUser(new User(7, "nv_dung", "Huỳnh Mỹ Dung", "0902000004", "NHAN_VIEN", "Nhân viên", 3, "baron-coffee - Thủ Đức", 1, "Pha chế"), h);
        addUser(new User(8, "quanly3", "Ngô Thị Thanh Thảo", "0901000004", "QUAN_LY", "Quản lý chi nhánh", 3, "baron-coffee - Thủ Đức", null, "-"), h);

        addShift(1, 1, "2026-12-25", "Ca Sáng - Pha chế Q1", "07:00", "12:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(1, 2, "2026-12-25", "Ca Sáng - Thu ngân Q1", "07:00", "12:00", 1, "FULL", "Trần Thị Mai Anh");
        addShift(1, 1, "2026-12-25", "Ca Chiều - Pha chế Q1", "12:00", "17:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(1, 3, "2026-12-25", "Ca Tối - Phục vụ Q1", "17:00", "22:00", 3, "OPEN", "Trần Thị Mai Anh");
        addShift(2, 1, "2026-12-25", "Ca Sáng - Pha chế Q3", "07:00", "12:00", 2, "OPEN", "Lê Hoàng Nam");
        addShift(2, 3, "2026-12-25", "Ca Chiều - Phục vụ Q3", "12:00", "17:00", 2, "OPEN", "Lê Hoàng Nam");
        addShift(3, 1, "2026-12-26", "Ca Sáng - Pha chế TĐ", "07:00", "12:00", 2, "OPEN", "Ngô Thị Thanh Thảo");
        addShift(1, 1, "2026-12-26", "Ca Sáng - Pha chế Q1", "07:00", "12:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(1, 2, "2026-12-26", "Ca Chiều - Thu ngân Q1", "12:00", "17:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(2, 3, "2026-12-27", "Ca Tối - Phục vụ Q3", "17:00", "22:00", 2, "OPEN", "Lê Hoàng Nam");

        addSeedReg(1, 4, "APPROVED", "Có thể đến sớm 15 phút chuẩn bị máy pha", "Trần Thị Mai Anh");
        addSeedReg(2, 5, "APPROVED", "Trực quầy thu ngân chính", "Trần Thị Mai Anh");
        addSeedReg(6, 6, "PENDING", "Xin nhận ca chiều Q3", null);
        addSeedReg(7, 7, "PENDING", "Đăng ký ca sáng chi nhánh Thủ Đức", null);

        addHistory(1, "Ca Sáng - Pha chế Q1", "Trần Thị Mai Anh", "CREATE_SHIFT", null, "OPEN", "Quản lý Trần Thị Mai Anh tạo Ca Sáng - Pha chế Q1 (2 slot)");
        addHistory(1, "Ca Sáng - Pha chế Q1", "Phạm Văn An", "REGISTER_SHIFT", null, "PENDING", "Nhân viên Phạm Văn An đăng ký Ca Sáng - Pha chế Q1", 4, 4);
        addHistory(1, "Ca Sáng - Pha chế Q1", "Trần Thị Mai Anh", "APPROVE_REG", "PENDING", "APPROVED", "Quản lý Trần Thị Mai Anh đã duyệt ca cho Phạm Văn An", 2, 4);
        addHistory(2, "Ca Sáng - Thu ngân Q1", "Trần Thị Mai Anh", "APPROVE_REG", "PENDING", "APPROVED", "Quản lý Trần Thị Mai Anh đã duyệt ca cho Võ Thị Thanh Bình (Đã đủ người)", 2, 5);
        addHistory(6, "Ca Chiều - Phục vụ Q3", "Đỗ Quốc Cường", "REGISTER_SHIFT", null, "PENDING", "Nhân viên Đỗ Quốc Cường đăng ký Ca Chiều - Phục vụ Q3", 6, 6);
        addHistory(7, "Ca Sáng - Pha chế TĐ", "Huỳnh Mỹ Dung", "REGISTER_SHIFT", null, "PENDING", "Nhân viên Huỳnh Mỹ Dung đăng ký Ca Sáng - Pha chế TĐ", 7, 7);

        // Chấm công & thông báo mẫu V2
        AttendanceRecord att = new AttendanceRecord();
        att.attendanceId = nextAttId++;
        att.registrationId = 1;
        att.shiftId = 1;
        att.shiftName = "Ca Sáng - Pha chế Q1";
        att.branchName = "baron-coffee - Quận 1";
        att.positionName = "Pha chế";
        att.shiftDate = "2026-12-25";
        att.startTime = "07:00";
        att.endTime = "12:00";
        att.userId = 4;
        att.fullName = "Phạm Văn An";
        att.checkInAt = "2026-12-25 07:00";
        att.checkOutAt = "2026-12-25 12:00";
        att.lateMinutes = 0;
        att.workedHours = 5.0;
        att.hourlyRate = 32000;
        att.estimatedPay = 160000;
        att.status = "COMPLETED";
        att.note = "Đúng giờ, bàn giao quầy gọn gàng";
        attendances.add(att);

        pushNotification(4, "Ca trực đã được duyệt", "Ca Sáng - Pha chế Q1 của bạn đã được Quản lý phê duyệt.");
        pushNotification(2, "Hệ thống V2 sẵn sàng", "Đã bật chấm công, đổi ca, JWT và hỗ trợ TLS.");
    }

    // Đẩy thông báo vào danh sách thông báo nội bộ trên RAM (bản Demo)
    private void pushNotification(int userId, String title, String body) {
        NotificationItem n = new NotificationItem();
        n.notificationId = nextNotifId++;
        n.userId = userId;
        n.title = title;
        n.body = body;
        n.read = false;
        n.createdAt = LocalDateTime.now().format(FMT);
        notifications.add(n);
    }

    // Thêm 1 tài khoản mẫu kèm mật khẩu đã băm
    private void addUser(User u, String hash) {
        users.add(u);
        passwords.put(u.username, hash);
    }

    // Tạo 1 ca trực mới và gắn tên chi nhánh/vị trí
    private Shift addShift(int branchId, int posId, String date, String name, String start, String end, int maxSlots, String status, String creator) {
        Shift s = new Shift();
        s.shiftId = nextShiftId++;
        s.branchId = branchId;
        s.branchName = findOption(branches, branchId);
        s.positionId = posId;
        s.positionName = findOption(positions, posId);
        s.hourlyRate = positionRates.getOrDefault(posId, 25000L);
        s.shiftDate = date;
        s.shiftName = name;
        s.startTime = start;
        s.endTime = end;
        s.maxSlots = maxSlots;
        s.status = status;
        s.createdByName = creator;
        shifts.add(s);
        return s;
    }

    // Tạo 1 bản ghi đăng ký ca trực (dùng cho dữ liệu mẫu và Auto-Assign)
    private void addSeedReg(int shiftId, int userId, String status, String note, String reviewer) {
        Shift s = findShift(shiftId);
        User u = findUser(userId);
        Registration r = new Registration();
        r.registrationId = nextRegId++;
        r.shiftId = s.shiftId;
        r.shiftName = s.shiftName;
        r.branchName = s.branchName;
        r.positionName = s.positionName;
        r.shiftDate = s.shiftDate;
        r.startTime = s.startTime;
        r.endTime = s.endTime;
        r.userId = u.userId;
        r.fullName = u.fullName;
        r.status = status;
        r.note = note;
        r.registeredAt = LocalDateTime.now().format(FMT);
        r.reviewedByName = reviewer;
        registrations.add(r);
    }

    // Ghi 1 dòng lịch sử thao tác ca trực kèm phạm vi chi nhánh
    private void addHistory(int shiftId, String shiftName, String actorName, String type, String oldS, String newS, String detail) {
        addHistory(shiftId, shiftName, actorName, type, oldS, newS, detail, null, null);
    }

    private void addHistory(int shiftId, String shiftName, String actorName, String type, String oldS, String newS, String detail,
                            Integer actorUserId, Integer regUserId) {
        HistoryLog h = new HistoryLog();
        h.historyId = nextHistId++;
        h.shiftId = shiftId;
        h.shiftName = shiftName;
        h.actorName = actorName;
        h.actionType = type;
        h.oldStatus = oldS;
        h.newStatus = newS;
        h.detail = detail;
        h.createdAt = LocalDateTime.now().format(FMT);
        Shift s = findShift(shiftId);
        int branchId = s == null ? 0 : s.branchId;
        Integer resolvedActor = actorUserId;
        if (resolvedActor == null) {
            for (User u : users) {
                if (u.fullName.equals(actorName)) {
                    resolvedActor = u.userId;
                    break;
                }
            }
        }
        history.add(new HistoryEntry(h, branchId, resolvedActor, regUserId));
    }

    // Trả nhãn mô tả nguồn dữ liệu đang dùng (SQL Server hoặc Demo RAM)
    @Override
    public String getStorageLabel() {
        return "Chế độ Demo RAM (tương thích dữ liệu CoffeeShiftDB 3NF)";
    }

    // Kiểm tra tên đăng nhập và mật khẩu (hỗ trợ cả SHA-256 cũ và SHA-256 + Salt mới)
    @Override
    public synchronized User authenticate(String username, String plainPassword) {
        for (User u : users) {
            if (u.active && u.username.equalsIgnoreCase(username.trim())
                    && DbConfig.verifyPassword(plainPassword, passwords.get(u.username))) {
                return u;
            }
        }
        return null;
    }

    // Tìm tài khoản còn hoạt động theo userId (dùng khi khôi phục phiên JWT)
    @Override
    public synchronized User findActiveUserById(int userId) {
        for (User u : users) {
            if (u.userId == userId && u.active) {
                return u;
            }
        }
        return null;
    }

    // Tải gói dữ liệu tổng hợp Dashboard theo quyền người dùng và phân trang
    @Override
    public synchronized DashboardData loadDashboardData(User requester, int onlineClients) {
        return loadDashboardDataInternal(requester, onlineClients, false, 1, 30);
    }

    // Tải gói dữ liệu tổng hợp Dashboard theo quyền người dùng và phân trang
    @Override
    public synchronized DashboardData loadDashboardData(User requester, int onlineClients, int page, int pageSize) {
        return loadDashboardDataInternal(requester, onlineClients, false, page, pageSize);
    }

    // Tải snapshot CSDL 1 lần rồi lọc quyền trên RAM cho nhiều Client (tối ưu Broadcast)
    @Override
    public synchronized Map<Integer, DashboardData> loadDashboardsForUsers(Collection<User> targetUsers, int onlineClients) {
        Map<Integer, DashboardData> result = new HashMap<>();
        if (targetUsers == null) return result;
        for (User u : targetUsers) {
            if (u != null && !result.containsKey(u.userId)) {
                result.put(u.userId, loadDashboardDataInternal(u, onlineClients, false, 1, 30));
            }
        }
        return result;
    }

    // Truy vấn dữ liệu ca trực, đăng ký, lịch sử và khối lượng giờ làm theo phạm vi quyền
    private DashboardData loadDashboardDataInternal(User requester, int onlineClients, boolean includeAllRegs) {
        return loadDashboardDataInternal(requester, onlineClients, includeAllRegs, 1, 30);
    }

    // Truy vấn dữ liệu ca trực, đăng ký, lịch sử và khối lượng giờ làm theo phạm vi quyền
    private DashboardData loadDashboardDataInternal(User requester, int onlineClients, boolean includeAllRegs, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(5, Math.min(100, pageSize));
        DashboardData data = new DashboardData();
        data.onlineClients = onlineClients;
        data.historyPage = safePage;
        data.historyPageSize = safeSize;
        data.deltaScope = "FULL";
        data.branches.addAll(branches);
        data.positions.addAll(positions);

        boolean staffOnly = !includeAllRegs && "NHAN_VIEN".equals(requester.roleCode);
        boolean managerBranchOnly = !includeAllRegs && "QUAN_LY".equals(requester.roleCode) && requester.branchId != null;

        int totalSlots = 0, totalFilled = 0, scopedShifts = 0;
        for (Shift s : shifts) {
            s.approvedCount = 0;
            s.pendingCount = 0;
            for (Registration r : registrations) {
                if (r.shiftId == s.shiftId) {
                    if ("APPROVED".equals(r.status)) s.approvedCount++;
                    else if ("PENDING".equals(r.status)) s.pendingCount++;
                }
            }
            data.shifts.add(s);
            if (!managerBranchOnly || s.branchId == requester.branchId) {
                scopedShifts++;
                totalSlots += s.maxSlots;
                totalFilled += s.approvedCount;
                if ("OPEN".equals(s.status)) data.openShifts++;
            }
        }
        data.totalShifts = scopedShifts;
        data.fillRatePercent = totalSlots == 0 ? 0.0 : Math.round((totalFilled * 1000.0) / totalSlots) / 10.0;

        for (int i = registrations.size() - 1; i >= 0; i--) {
            Registration r = registrations.get(i);
            Shift s = findShift(r.shiftId);
            if (staffOnly && r.userId != requester.userId) continue;
            if (managerBranchOnly && (s == null || s.branchId != requester.branchId)) continue;
            data.registrations.add(r);
            if ("PENDING".equals(r.status)) data.pendingRegistrations++;
        }
        data.totalRegistrations = data.registrations.size();

        List<HistoryLog> scopedHistory = new ArrayList<>();
        for (int i = history.size() - 1; i >= 0; i--) {
            HistoryEntry he = history.get(i);
            if (managerBranchOnly && he.shiftBranchId != requester.branchId) continue;
            if (staffOnly && !Objects.equals(he.actorUserId, requester.userId)
                    && (he.regUserId == null || !Objects.equals(he.regUserId, requester.userId))) {
                continue;
            }
            scopedHistory.add(he.log);
        }
        data.historyTotal = scopedHistory.size();
        int fromIdx = (safePage - 1) * safeSize;
        for (int i = fromIdx; i < scopedHistory.size() && i < fromIdx + safeSize; i++) {
            data.history.add(scopedHistory.get(i));
        }

        // Chấm công theo phạm vi quyền
        for (int i = attendances.size() - 1; i >= 0; i--) {
            AttendanceRecord a = attendances.get(i);
            Shift s = findShift(a.shiftId);
            if (staffOnly && a.userId != requester.userId) continue;
            if (managerBranchOnly && (s == null || s.branchId != requester.branchId)) continue;
            data.attendances.add(a);
            if ("CHECKED_IN".equals(a.status)) data.activeCheckIns++;
        }

        // Đổi ca / Nhượng ca theo phạm vi quyền
        for (int i = swaps.size() - 1; i >= 0; i--) {
            ShiftSwap sw = swaps.get(i);
            Shift s = findShift(sw.shiftId);
            if (managerBranchOnly && (s == null || s.branchId != requester.branchId)) continue;
            if (staffOnly && s != null && !Objects.equals(s.branchId, requester.branchId)
                    && sw.requesterUserId != requester.userId && !Objects.equals(sw.targetUserId, requester.userId)) {
                continue;
            }
            data.swaps.add(sw);
            if ("OPEN".equals(sw.status) || "ACCEPTED".equals(sw.status)) data.openSwaps++;
        }

        // Danh sách nhân sự cho Quản lý / Lãnh đạo (và đồng nghiệp cùng chi nhánh cho Nhân viên chọn đổi ca)
        for (User u : users) {
            if (managerBranchOnly && u.branchId != null && !Objects.equals(u.branchId, requester.branchId)) continue;
            if (staffOnly && (!"NHAN_VIEN".equals(u.roleCode) || !Objects.equals(u.branchId, requester.branchId))) continue;
            if (staffOnly && u.userId != requester.userId) {
                User safe = new User(u.userId, u.username, u.fullName, "", u.roleCode, u.roleName,
                        u.branchId, u.branchName, u.positionId, u.positionName);
                safe.email = "";
                safe.active = u.active;
                data.users.add(safe);
            } else {
                data.users.add(u);
            }
        }

        // Thông báo riêng của người dùng hiện tại
        for (int i = notifications.size() - 1; i >= 0 && data.notifications.size() < 30; i--) {
            NotificationItem n = notifications.get(i);
            if (n.userId == requester.userId) {
                data.notifications.add(n);
                if (!n.read) data.unreadNotifications++;
            }
        }

        for (User u : users) {
            if (!"NHAN_VIEN".equals(u.roleCode)) continue;
            if (managerBranchOnly && !Objects.equals(u.branchId, requester.branchId)) continue;
            if (staffOnly && u.userId != requester.userId) continue;
            StaffWorkload w = new StaffWorkload();
            w.userId = u.userId;
            w.fullName = u.fullName;
            w.branchId = u.branchId;
            w.branchName = u.branchName == null ? "Toàn chuỗi" : u.branchName;
            w.positionId = u.positionId;
            w.positionName = u.positionName == null ? "-" : u.positionName;
            for (Registration r : registrations) {
                if (r.userId == u.userId) {
                    if ("APPROVED".equals(r.status)) {
                        w.approvedShifts++;
                        w.totalHours += DbConfig.calcHours(r.startTime, r.endTime);
                    } else if ("PENDING".equals(r.status)) {
                        w.pendingShifts++;
                    }
                }
            }
            w.totalHours = Math.round(w.totalHours * 10.0) / 10.0;
            w.balanceStatus = w.approvedShifts == 0 ? "Thiếu ca" : (w.approvedShifts >= 4 ? "Cao tải" : "Cân bằng");
            data.workloads.add(w);
        }
        return data;
    }

    @Override
    public synchronized String createShift(User actor, int branchId, int positionId, String shiftDate,
                                           String shiftName, String startTime, String endTime, int maxSlots) {
        SqlServerShiftStore.requireManageBranchPermission(actor, branchId, "tạo ca trực");
        if (shiftName == null || shiftName.trim().isEmpty()) throw new IllegalArgumentException("Tên ca trực không được để trống.");
        if (maxSlots <= 0) throw new IllegalArgumentException("Số slot tối đa phải > 0.");
        if (!DbConfig.parseTime(endTime).isAfter(DbConfig.parseTime(startTime))) {
            throw new IllegalArgumentException("Giờ kết thúc phải lớn hơn giờ bắt đầu.");
        }
        DbConfig.validateNotPastShift(LocalDate.parse(shiftDate.trim()), DbConfig.parseTime(endTime));
        Shift s = addShift(branchId, positionId, shiftDate.trim(), shiftName.trim(), startTime.trim(), endTime.trim(), maxSlots, "OPEN", actor.fullName);
        String detail = actor.fullName + " tạo ca mới: " + s.shiftName + " (" + s.shiftDate + " " + s.startTime + "-" + s.endTime + ")";
        addHistory(s.shiftId, s.shiftName, actor.fullName, "CREATE_SHIFT", null, "OPEN", detail, actor.userId, null);
        return detail;
    }

    @Override
    public synchronized String updateShift(User actor, int shiftId, int branchId, int positionId, String shiftDate,
                                           String shiftName, String startTime, String endTime, int maxSlots) {
        SqlServerShiftStore.requireManageBranchPermission(actor, branchId, "sửa ca trực");
        if (shiftName == null || shiftName.trim().isEmpty()) throw new IllegalArgumentException("Tên ca trực không được để trống.");
        if (maxSlots <= 0) throw new IllegalArgumentException("Số lượng nhân sự tối đa phải > 0.");
        if (!DbConfig.parseTime(endTime).isAfter(DbConfig.parseTime(startTime))) {
            throw new IllegalArgumentException("Giờ kết thúc phải lớn hơn giờ bắt đầu.");
        }
        DbConfig.validateNotPastShift(LocalDate.parse(shiftDate.trim()), DbConfig.parseTime(endTime));
        Shift s = findShift(shiftId);
        if (s == null) throw new IllegalArgumentException("Không tìm thấy ca trực #" + shiftId);
        SqlServerShiftStore.requireManageBranchPermission(actor, s.branchId, "sửa ca trực");

        int approvedNow = 0;
        for (Registration r : registrations) {
            if (r.shiftId == shiftId && "APPROVED".equals(r.status)) approvedNow++;
        }
        if (maxSlots < approvedNow) {
            throw new IllegalArgumentException("Số nhân sự tối đa (" + maxSlots + ") không được nhỏ hơn số người đã duyệt (" + approvedNow + ").");
        }

        String newDate = shiftDate.trim();
        String newStart = startTime.trim();
        String newEnd = endTime.trim();
        for (Registration r1 : registrations) {
            if (r1.shiftId != shiftId || (!"PENDING".equals(r1.status) && !"APPROVED".equals(r1.status))) continue;
            for (Registration r2 : registrations) {
                if (r2.userId == r1.userId && r2.shiftId != shiftId
                        && ("PENDING".equals(r2.status) || "APPROVED".equals(r2.status))
                        && r2.shiftDate.equals(newDate)
                        && DbConfig.isTimeOverlap(r2.startTime, r2.endTime, newStart, newEnd)) {
                    throw new IllegalArgumentException("Không thể đổi giờ vì nhân viên " + r1.fullName
                            + " bị trùng với ca [" + r2.shiftName + "] (" + r2.startTime + "-" + r2.endTime + ").");
                }
            }
        }

        String oldStatus = s.status;
        s.branchId = branchId;
        s.branchName = findOption(branches, branchId);
        s.positionId = positionId;
        s.positionName = findOption(positions, positionId);
        s.hourlyRate = positionRates.getOrDefault(positionId, 25000L);
        s.shiftDate = newDate;
        s.shiftName = shiftName.trim();
        s.startTime = newStart;
        s.endTime = newEnd;
        s.maxSlots = maxSlots;

        for (Registration r : registrations) {
            if (r.shiftId == shiftId) {
                r.shiftName = s.shiftName;
                r.branchName = s.branchName;
                r.positionName = s.positionName;
                r.shiftDate = s.shiftDate;
                r.startTime = s.startTime;
                r.endTime = s.endTime;
            }
        }
        refreshShiftStatus(shiftId);
        String detail = actor.fullName + " cập nhật ca #" + shiftId + ": " + s.shiftName
                + " (" + s.shiftDate + " " + s.startTime + "-" + s.endTime + ", " + maxSlots + " slot)";
        addHistory(s.shiftId, s.shiftName, actor.fullName, "EDIT_SHIFT", oldStatus, s.status, detail, actor.userId, null);
        return detail;
    }

    // Đóng hoặc mở lại ca trực (chỉ Quản lý CN hoặc Lãnh đạo)
    @Override
    public synchronized String updateShiftStatus(User actor, int shiftId, String newStatus) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Bạn không có quyền đổi trạng thái ca.");
        if (!"OPEN".equals(newStatus) && !"CLOSED".equals(newStatus)) {
            throw new IllegalArgumentException("Trạng thái ca chỉ chấp nhận Đang mở hoặc Đã đóng.");
        }
        Shift s = findShift(shiftId);
        if (s == null) throw new IllegalArgumentException("Không tìm thấy ca #" + shiftId);
        SqlServerShiftStore.requireManageBranchPermission(actor, s.branchId, "đổi trạng thái ca");
        String oldS = s.status;
        s.status = newStatus;
        if ("OPEN".equals(newStatus)) {
            refreshShiftStatus(shiftId);
        }
        String detail = actor.fullName + " đổi trạng thái ca [" + s.shiftName + "]: " + SqlServerShiftStore.formatStatusVi(oldS) + " -> " + SqlServerShiftStore.formatStatusVi(s.status);
        addHistory(s.shiftId, s.shiftName, actor.fullName, "UPDATE_SHIFT", oldS, s.status, detail, actor.userId, null);
        return detail;
    }

    // Nhân viên đăng ký ca (chặn trùng khung giờ, đủ slot và đăng ký lặp)
    @Override
    public synchronized String registerShift(User actor, int shiftId, String note) {
        if (!"NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Chỉ tài khoản Nhân viên mới được đăng ký ca trực (Quản lý/Lãnh đạo chỉ điều phối & giám sát).");
        }
        Shift s = findShift(shiftId);
        if (s == null) throw new IllegalArgumentException("Ca trực không tồn tại.");
        if (!"OPEN".equals(s.status)) throw new IllegalArgumentException("Ca [" + s.shiftName + "] đang ở trạng thái " + SqlServerShiftStore.formatStatusVi(s.status) + ", không thể đăng ký.");

        Registration existing = null;
        int activeSlots = 0;
        for (Registration r : registrations) {
            if (r.shiftId == shiftId && ("PENDING".equals(r.status) || "APPROVED".equals(r.status))) {
                activeSlots++;
            }
            if (r.shiftId == shiftId && r.userId == actor.userId) {
                existing = r;
                if ("PENDING".equals(r.status) || "APPROVED".equals(r.status)) {
                    throw new IllegalArgumentException("Bạn đã đăng ký ca [" + s.shiftName + "] rồi.");
                }
            }
            // Chống trùng khung giờ cùng ngày
            if (r.userId == actor.userId && ("PENDING".equals(r.status) || "APPROVED".equals(r.status))
                    && r.shiftDate.equals(s.shiftDate)
                    && DbConfig.isTimeOverlap(r.startTime, r.endTime, s.startTime, s.endTime)) {
                throw new IllegalArgumentException("Trùng giờ làm với ca [" + r.shiftName + "] (" + r.startTime + "-" + r.endTime + ") ngày " + s.shiftDate + "!");
            }
        }
        if (activeSlots >= s.maxSlots) {
            throw new IllegalArgumentException("Ca [" + s.shiftName + "] đã đủ " + s.maxSlots + " người đăng ký.");
        }

        String oldS = existing == null ? null : existing.status;
        if (existing == null) {
            addSeedReg(shiftId, actor.userId, "PENDING", note == null ? "" : note.trim(), null);
        } else {
            existing.status = "PENDING";
            existing.note = note == null ? "" : note.trim();
            existing.registeredAt = LocalDateTime.now().format(FMT);
            existing.reviewedByName = null;
        }
        String detail = actor.fullName + " đăng ký ca [" + s.shiftName + "] (" + s.shiftDate + " " + s.startTime + "-" + s.endTime + ")";
        addHistory(s.shiftId, s.shiftName, actor.fullName, "REGISTER_SHIFT", oldS, "PENDING", detail, actor.userId, actor.userId);
        return detail;
    }

    // Hủy đơn đăng ký ca (nhân viên chỉ hủy đơn của mình) và mở lại slot
    @Override
    public synchronized String cancelRegistration(User actor, int registrationId) {
        Registration r = findReg(registrationId);
        if (r == null) throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
        Shift s = findShift(r.shiftId);
        if ("NHAN_VIEN".equals(actor.roleCode) && r.userId != actor.userId) {
            throw new IllegalArgumentException("Bạn chỉ được hủy đăng ký của chính mình.");
        }
        if ("NHAN_VIEN".equals(actor.roleCode) && "APPROVED".equals(r.status)) {
            throw new IllegalArgumentException("Ca đã được duyệt, nhân viên không thể tự hủy. Vui lòng tạo yêu cầu Đổi / Nhượng ca hoặc liên hệ Quản lý.");
        }
        if ("QUAN_LY".equals(actor.roleCode) && r.userId != actor.userId) {
            SqlServerShiftStore.requireManageBranchPermission(actor, s == null ? null : s.branchId, "hủy đơn đăng ký");
        }
        if ("CANCELLED".equals(r.status)) {
            throw new IllegalArgumentException("Đơn đăng ký này đã hủy trước đó.");
        }
        if ("REJECTED".equals(r.status)) {
            throw new IllegalArgumentException("Đơn đăng ký này đã bị từ chối, không thể hủy.");
        }
        String oldS = r.status;
        r.status = "CANCELLED";
        refreshShiftStatus(r.shiftId);
        String detail = actor.fullName + " hủy đăng ký ca [" + r.shiftName + "]";
        addHistory(r.shiftId, r.shiftName, actor.fullName, "CANCEL_REG", oldS, "CANCELLED", detail, actor.userId, r.userId);
        return detail;
    }

    // Quản lý/Lãnh đạo duyệt hoặc từ chối đơn đăng ký và tạo thông báo cho nhân viên
    @Override
    public synchronized String reviewRegistration(User actor, int registrationId, boolean approve, String note) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền duyệt ca.");
        Registration r = findReg(registrationId);
        if (r == null) throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
        Shift s = findShift(r.shiftId);
        if (s == null) throw new IllegalArgumentException("Không tìm thấy ca trực của đơn #" + registrationId);

        SqlServerShiftStore.requireManageBranchPermission(actor, s.branchId, "xét duyệt đơn đăng ký");

        if ("CANCELLED".equals(r.status)) {
            throw new IllegalArgumentException("Đơn đăng ký #" + registrationId + " đã bị hủy, không thể xét duyệt.");
        }
        if ("REJECTED".equals(r.status)) {
            throw new IllegalArgumentException("Đơn đăng ký #" + registrationId + " đã bị từ chối trước đó, không thể duyệt lại.");
        }
        if ("APPROVED".equals(r.status)) {
            throw new IllegalArgumentException("Đơn đăng ký #" + registrationId + " đã được duyệt trước đó.");
        }
        if (!"PENDING".equals(r.status)) {
            throw new IllegalArgumentException("Chỉ có thể xét duyệt đơn đang ở trạng thái Chờ duyệt.");
        }

        if (approve) {
            if ("CLOSED".equals(s.status)) {
                throw new IllegalArgumentException("Ca [" + s.shiftName + "] đã đóng, không thể duyệt thêm nhân sự.");
            }
            int approvedNow = 0;
            for (Registration item : registrations) {
                if (item.shiftId == r.shiftId && "APPROVED".equals(item.status)) approvedNow++;
            }
            if (approvedNow >= s.maxSlots) throw new IllegalArgumentException("Ca [" + s.shiftName + "] đã duyệt đủ " + s.maxSlots + " người.");
        }
        String oldS = r.status;
        r.status = approve ? "APPROVED" : "REJECTED";
        r.reviewedByName = actor.fullName;
        if (note != null && !note.trim().isEmpty()) r.note = note.trim();
        refreshShiftStatus(r.shiftId);
        String detail = actor.fullName + (approve ? " ĐÃ DUYỆT " : " TỪ CHỐI ") + "ca [" + r.shiftName + "] cho " + r.fullName;
        addHistory(r.shiftId, r.shiftName, actor.fullName, approve ? "APPROVE_REG" : "REJECT_REG", oldS, r.status, detail, actor.userId, r.userId);
        pushNotification(r.userId, approve ? "Ca trực đã được duyệt" : "Đơn đăng ký bị từ chối", detail);
        return detail;
    }

    // === 4 NGHIỆP VỤ MỞ RỘNG V2 (DemoMemoryShiftStore) ===

    @Override
    public synchronized String checkIn(User actor, int registrationId, String note) {
        Registration r = findReg(registrationId);
        if (r == null) throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
        if (!"APPROVED".equals(r.status)) throw new IllegalArgumentException("Chỉ được chấm công cho ca đã được DUYỆT.");
        if ("NHAN_VIEN".equals(actor.roleCode) && r.userId != actor.userId) {
            throw new IllegalArgumentException("Bạn chỉ được chấm công cho ca của chính mình.");
        }
        for (AttendanceRecord a : attendances) {
            if (a.registrationId == registrationId) {
                throw new IllegalArgumentException("Ca này đã được Check-in trước đó.");
            }
        }
        Shift s = findShift(r.shiftId);
        if (s == null) {
            throw new IllegalArgumentException("Không tìm thấy ca trực tương ứng.");
        }
        LocalDateTime now = DbConfig.nowVn();
        int late = SqlServerShiftStore.validateCheckInWindowAndCalcLate(
                LocalDate.parse(s.shiftDate), s.startTime, s.endTime, now);
        AttendanceRecord att = new AttendanceRecord();
        att.attendanceId = nextAttId++;
        att.registrationId = registrationId;
        att.shiftId = r.shiftId;
        att.shiftName = r.shiftName;
        att.branchName = r.branchName;
        att.positionName = r.positionName;
        att.shiftDate = r.shiftDate;
        att.startTime = r.startTime;
        att.endTime = r.endTime;
        att.userId = r.userId;
        att.fullName = r.fullName;
        att.checkInAt = now.format(FMT);
        att.lateMinutes = late;
        att.hourlyRate = s == null ? 25000 : s.hourlyRate;
        att.status = "CHECKED_IN";
        att.note = note == null ? "" : note.trim();
        attendances.add(att);
        String detail = r.fullName + " Check-in ca [" + r.shiftName + "]" + (late > 0 ? " (trễ " + late + " phút)" : " (đúng giờ)");
        addHistory(r.shiftId, r.shiftName, actor.fullName, "CHECK_IN", null, "CHECKED_IN", detail, actor.userId, r.userId);
        return detail;
    }

    // Chấm công tan ca, tự tính số giờ làm thực tế và ước tính lương
    @Override
    public synchronized String checkOut(User actor, int registrationId, String note) {
        AttendanceRecord target = null;
        for (AttendanceRecord a : attendances) {
            if (a.registrationId == registrationId) {
                target = a;
                break;
            }
        }
        if (target == null) throw new IllegalArgumentException("Bạn chưa Check-in cho ca này.");
        if ("COMPLETED".equals(target.status)) throw new IllegalArgumentException("Ca này đã Check-out hoàn tất.");
        if ("NHAN_VIEN".equals(actor.roleCode) && target.userId != actor.userId) {
            throw new IllegalArgumentException("Bạn chỉ được Check-out cho ca của chính mình.");
        }
        LocalDateTime now = DbConfig.nowVn();
        LocalDateTime inTime = LocalDateTime.parse(target.checkInAt, FMT);
        double actualHours = Math.max(0.25, Math.round(Duration.between(inTime, now).toMinutes() * 100.0 / 60.0) / 100.0);
        target.checkOutAt = now.format(FMT);
        target.workedHours = actualHours;
        target.estimatedPay = Math.round(actualHours * target.hourlyRate);
        target.status = "COMPLETED";
        if (note != null && !note.trim().isEmpty()) target.note = note.trim();
        String detail = target.fullName + " Check-out ca [" + target.shiftName + "] (" + actualHours + "h)";
        addHistory(target.shiftId, target.shiftName, actor.fullName, "CHECK_OUT", "CHECKED_IN", "COMPLETED", detail, actor.userId, target.userId);
        return detail;
    }

    // Nhân viên tạo yêu cầu nhượng/đổi ca (đích danh hoặc mở cả chi nhánh)
    @Override
    public synchronized String createSwapRequest(User actor, int registrationId, Integer targetUserId, String reason) {
        Registration r = findReg(registrationId);
        if (r == null) throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
        if (r.userId != actor.userId) throw new IllegalArgumentException("Bạn chỉ được tạo yêu cầu nhượng ca của chính mình.");
        if (!"APPROVED".equals(r.status)) throw new IllegalArgumentException("Chỉ ca đã được DUYỆT mới có thể nhượng/đổi.");
        for (ShiftSwap sw : swaps) {
            if (sw.registrationId == registrationId && ("OPEN".equals(sw.status) || "ACCEPTED".equals(sw.status))) {
                throw new IllegalArgumentException("Ca này đang có yêu cầu nhượng/đổi chờ xử lý.");
            }
        }
        ShiftSwap sw = new ShiftSwap();
        sw.swapId = nextSwapId++;
        sw.registrationId = registrationId;
        sw.shiftId = r.shiftId;
        sw.shiftName = r.shiftName;
        sw.branchName = r.branchName;
        sw.positionName = r.positionName;
        sw.shiftDate = r.shiftDate;
        sw.startTime = r.startTime;
        sw.endTime = r.endTime;
        sw.requesterUserId = actor.userId;
        sw.requesterName = actor.fullName;
        if (targetUserId != null && targetUserId > 0) {
            User target = findUser(targetUserId);
            if (target == null || !target.active) throw new IllegalArgumentException("Không tìm thấy đồng nghiệp nhận ca.");
            if (target.userId == actor.userId) throw new IllegalArgumentException("Không thể tự nhượng ca cho chính mình.");
            sw.targetUserId = target.userId;
            sw.targetName = target.fullName;
            pushNotification(target.userId, "Lời mời nhận ca từ " + actor.fullName,
                    actor.fullName + " muốn nhượng ca [" + r.shiftName + "] ngày " + r.shiftDate + ".");
        }
        sw.reason = (reason == null || reason.trim().isEmpty()) ? "Bận việc đột xuất" : reason.trim();
        sw.status = "OPEN";
        sw.createdAt = LocalDateTime.now().format(FMT);
        swaps.add(sw);
        String detail = actor.fullName + " tạo yêu cầu nhượng ca [" + r.shiftName + "]";
        addHistory(r.shiftId, r.shiftName, actor.fullName, "CREATE_SWAP", null, "OPEN", detail, actor.userId, r.userId);
        return detail;
    }

    // Đồng nghiệp nhận ca nhượng (kiểm tra không bị trùng giờ với lịch hiện tại)
    @Override
    public synchronized String acceptSwapRequest(User actor, int swapId) {
        ShiftSwap sw = findSwap(swapId);
        if (sw == null) throw new IllegalArgumentException("Không tìm thấy yêu cầu đổi ca #" + swapId);
        if (!"OPEN".equals(sw.status)) throw new IllegalArgumentException("Yêu cầu đổi ca này không còn mở.");
        if (sw.requesterUserId == actor.userId) throw new IllegalArgumentException("Bạn không thể tự nhận ca do mình nhượng.");
        if (sw.targetUserId != null && sw.targetUserId != actor.userId) {
            throw new IllegalArgumentException("Yêu cầu này chỉ định riêng cho " + sw.targetName + ".");
        }
        // Kiểm tra trùng giờ cho người nhận ca
        for (Registration other : registrations) {
            if (other.userId == actor.userId && ("APPROVED".equals(other.status) || "PENDING".equals(other.status))
                    && other.shiftDate.equals(sw.shiftDate)
                    && DbConfig.isTimeOverlap(other.startTime, other.endTime, sw.startTime, sw.endTime)) {
                throw new IllegalArgumentException("Bạn bị trùng giờ với ca [" + other.shiftName + "].");
            }
        }
        sw.targetUserId = actor.userId;
        sw.targetName = actor.fullName;
        sw.status = "ACCEPTED";
        String detail = actor.fullName + " nhận ca nhượng [" + sw.shiftName + "] từ " + sw.requesterName + " (chờ Quản lý duyệt)";
        addHistory(sw.shiftId, sw.shiftName, actor.fullName, "ACCEPT_SWAP", "OPEN", "ACCEPTED", detail, actor.userId, sw.requesterUserId);
        pushNotification(sw.requesterUserId, "Đồng nghiệp đã nhận ca", detail);
        return detail;
    }

    // Quản lý/Lãnh đạo duyệt chuyển chủ sở hữu đơn đăng ký hoặc từ chối đổi ca
    @Override
    public synchronized String reviewSwapRequest(User actor, int swapId, boolean approve) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền duyệt đổi ca.");
        ShiftSwap sw = findSwap(swapId);
        if (sw == null) throw new IllegalArgumentException("Không tìm thấy yêu cầu đổi ca #" + swapId);
        Shift s = findShift(sw.shiftId);
        SqlServerShiftStore.requireManageBranchPermission(actor, s == null ? null : s.branchId, "duyệt đổi ca");
        if (!"ACCEPTED".equals(sw.status) && !"OPEN".equals(sw.status)) {
            throw new IllegalArgumentException("Yêu cầu đổi ca #" + swapId + " đã xử lý trước đó.");
        }
        if (approve) {
            if (sw.targetUserId == null) throw new IllegalArgumentException("Chưa có đồng nghiệp nào nhận ca này.");
            Registration r = findReg(sw.registrationId);
            if (r == null || !"APPROVED".equals(r.status)) throw new IllegalArgumentException("Đơn đăng ký gốc không còn hợp lệ.");
            r.userId = sw.targetUserId;
            r.fullName = sw.targetName;
            r.note = "Nhận ca nhượng từ " + sw.requesterName;
            r.reviewedByName = actor.fullName;
        }
        String oldS = sw.status;
        sw.status = approve ? "APPROVED" : "REJECTED";
        sw.reviewedByName = actor.fullName;
        String detail = actor.fullName + (approve ? " ĐÃ DUYỆT " : " TỪ CHỐI ") + "đổi ca [" + sw.shiftName + "] (" + sw.requesterName + " -> " + sw.targetName + ")";
        addHistory(sw.shiftId, sw.shiftName, actor.fullName, approve ? "APPROVE_SWAP" : "REJECT_SWAP", oldS, sw.status, detail, actor.userId, sw.targetUserId);
        pushNotification(sw.requesterUserId, approve ? "Đổi ca thành công" : "Từ chối đổi ca", detail);
        if (sw.targetUserId != null) {
            pushNotification(sw.targetUserId, approve ? "Bạn đã được giao ca nhượng" : "Từ chối đổi ca", detail);
        }
        return detail;
    }

    // Hủy yêu cầu đổi/nhượng ca khi chưa hoàn tất
    @Override
    public synchronized String cancelSwapRequest(User actor, int swapId) {
        ShiftSwap sw = findSwap(swapId);
        if (sw == null) throw new IllegalArgumentException("Không tìm thấy yêu cầu đổi ca #" + swapId);
        if ("NHAN_VIEN".equals(actor.roleCode) && sw.requesterUserId != actor.userId) {
            throw new IllegalArgumentException("Bạn chỉ được hủy yêu cầu của chính mình.");
        }
        if ("APPROVED".equals(sw.status) || "CANCELLED".equals(sw.status)) {
            throw new IllegalArgumentException("Không thể hủy yêu cầu đã hoàn tất.");
        }
        String oldS = sw.status;
        sw.status = "CANCELLED";
        String detail = actor.fullName + " hủy yêu cầu đổi ca [" + sw.shiftName + "]";
        addHistory(sw.shiftId, sw.shiftName, actor.fullName, "CANCEL_SWAP", oldS, "CANCELLED", detail, actor.userId, sw.requesterUserId);
        return detail;
    }

    @Override
    public synchronized String createUser(User actor, String username, String plainPassword, String fullName,
                                          String phone, String email, String roleCode, Integer branchId, Integer positionId) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền tạo tài khoản.");
        if (username == null || username.trim().length() < 3) throw new IllegalArgumentException("Tên đăng nhập tối thiểu 3 ký tự.");
        if (plainPassword == null || plainPassword.length() < 6) throw new IllegalArgumentException("Mật khẩu tối thiểu 6 ký tự.");
        if (fullName == null || fullName.trim().isEmpty()) throw new IllegalArgumentException("Họ tên không được để trống.");
        String uClean = username.trim();
        for (User existing : users) {
            if (existing.username.equalsIgnoreCase(uClean)) throw new IllegalArgumentException("Tên đăng nhập [" + uClean + "] đã tồn tại.");
        }
        String rCode = (roleCode == null || roleCode.isBlank()) ? "NHAN_VIEN" : roleCode.trim().toUpperCase();
        if ("QUAN_LY".equals(actor.roleCode)) {
            if (!"NHAN_VIEN".equals(rCode)) throw new IllegalArgumentException("Quản lý chi nhánh chỉ được tạo tài khoản Nhân viên.");
            branchId = actor.branchId;
        }
        String rName = "LANH_DAO".equals(rCode) ? "Lãnh đạo chuỗi" : ("QUAN_LY".equals(rCode) ? "Quản lý chi nhánh" : "Nhân viên");
        User u = new User(nextUserId++, uClean, fullName.trim(), phone == null ? "" : phone.trim(),
                rCode, rName, branchId, branchId == null ? "Toàn chuỗi" : findOption(branches, branchId),
                positionId, positionId == null ? "-" : findOption(positions, positionId));
        u.email = email == null ? "" : email.trim();
        addUser(u, DbConfig.hashPasswordWithSalt(plainPassword));
        return actor.fullName + " tạo tài khoản [" + u.username + "] (" + u.fullName + " - " + rName + ")";
    }

    @Override
    public synchronized String updateUser(User actor, int targetUserId, String fullName, String phone,
                                          String email, String roleCode, Integer branchId, Integer positionId) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền sửa tài khoản.");
        User target = findUser(targetUserId);
        if (target == null) throw new IllegalArgumentException("Không tìm thấy tài khoản #" + targetUserId);
        if ("QUAN_LY".equals(actor.roleCode) && !Objects.equals(target.branchId, actor.branchId)) {
            throw new IllegalArgumentException("Bạn chỉ được sửa nhân viên thuộc chi nhánh của mình.");
        }
        if (fullName != null && !fullName.trim().isEmpty()) target.fullName = fullName.trim();
        if (phone != null) target.phone = phone.trim();
        if (email != null) target.email = email.trim();
        if ("LANH_DAO".equals(actor.roleCode) && roleCode != null && !roleCode.isBlank()) {
            target.roleCode = roleCode.trim().toUpperCase();
            target.roleName = "LANH_DAO".equals(target.roleCode) ? "Lãnh đạo chuỗi"
                    : ("QUAN_LY".equals(target.roleCode) ? "Quản lý chi nhánh" : "Nhân viên");
            target.branchId = branchId;
            target.branchName = branchId == null ? "Toàn chuỗi" : findOption(branches, branchId);
        }
        target.positionId = positionId;
        target.positionName = positionId == null ? "-" : findOption(positions, positionId);
        return actor.fullName + " cập nhật thông tin tài khoản [" + target.username + "]";
    }

    // Khóa hoặc mở khóa tài khoản nhân sự (không cho tự khóa chính mình)
    @Override
    public synchronized String toggleUserActive(User actor, int targetUserId, boolean active) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền khóa tài khoản.");
        User target = findUser(targetUserId);
        if (target == null) throw new IllegalArgumentException("Không tìm thấy tài khoản #" + targetUserId);
        if (target.userId == actor.userId) throw new IllegalArgumentException("Không thể tự khóa tài khoản đang đăng nhập.");
        if ("QUAN_LY".equals(actor.roleCode) && !Objects.equals(target.branchId, actor.branchId)) {
            throw new IllegalArgumentException("Bạn chỉ được khóa/mở khóa nhân viên chi nhánh mình.");
        }
        target.active = active;
        return actor.fullName + (active ? " đã MỞ KHÓA " : " đã KHÓA ") + "tài khoản [" + target.username + "]";
    }

    // Đổi mật khẩu tài khoản hiện tại (xác thực mật khẩu cũ rồi băm Salt mới)
    @Override
    public synchronized String changePassword(User actor, String oldPassword, String newPassword) {
        if (newPassword == null || newPassword.length() < 6) {
            throw new IllegalArgumentException("Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        if (!DbConfig.verifyPassword(oldPassword, passwords.get(actor.username))) {
            throw new IllegalArgumentException("Mật khẩu hiện tại không đúng.");
        }
        passwords.put(actor.username, DbConfig.hashPasswordWithSalt(newPassword));
        return "Đổi mật khẩu thành công (đã băm SHA-256 + Salt) cho tài khoản [" + actor.username + "].";
    }

    // Nhân bản toàn bộ ca trực trong tuần nguồn sang tuần kế tiếp (+7 ngày)
    @Override
    public synchronized String cloneWeekShifts(User actor, String weekStartDate, Integer branchId) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Chỉ Quản lý hoặc Lãnh đạo mới được nhân bản lịch tuần.");
        Integer scopedBranch = "QUAN_LY".equals(actor.roleCode) ? actor.branchId : branchId;
        LocalDate start = (weekStartDate == null || weekStartDate.isBlank())
                ? LocalDate.parse(shifts.isEmpty() ? LocalDate.now().toString() : shifts.get(0).shiftDate)
                : LocalDate.parse(weekStartDate.trim());
        LocalDate end = start.plusDays(6);
        List<Shift> sources = new ArrayList<>();
        for (Shift s : shifts) {
            LocalDate d = LocalDate.parse(s.shiftDate);
            if (!d.isBefore(start) && !d.isAfter(end) && (scopedBranch == null || s.branchId == scopedBranch)) {
                sources.add(s);
            }
        }
        if (sources.isEmpty()) throw new IllegalArgumentException("Không có ca nào trong tuần bắt đầu từ " + start + " để nhân bản.");
        int created = 0;
        for (Shift src : sources) {
            String nextDate = LocalDate.parse(src.shiftDate).plusDays(7).toString();
            boolean dup = false;
            for (Shift ex : shifts) {
                if (ex.branchId == src.branchId && ex.positionId == src.positionId
                        && ex.shiftDate.equals(nextDate) && ex.startTime.equals(src.startTime)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                Shift ns = addShift(src.branchId, src.positionId, nextDate, src.shiftName, src.startTime, src.endTime, src.maxSlots, "OPEN", actor.fullName);
                addHistory(ns.shiftId, ns.shiftName, actor.fullName, "CLONE_WEEK", null, "OPEN",
                        actor.fullName + " nhân bản ca [" + ns.shiftName + "] sang ngày " + nextDate, actor.userId, null);
                created++;
            }
        }
        return actor.fullName + " đã nhân bản " + created + " ca từ tuần " + start + " sang tuần tiếp theo (+7 ngày).";
    }

    // Tự động xếp nhân sự rảnh phù hợp nhất vào các slot ca còn trống
    @Override
    public synchronized String autoAssignShifts(User actor, Integer branchId) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Chỉ Quản lý hoặc Lãnh đạo mới được chạy Tự động xếp ca.");
        Integer scopedBranch = "QUAN_LY".equals(actor.roleCode) ? actor.branchId : branchId;
        DashboardData full = loadDashboardDataInternal(actor, 0, true);
        int assigned = 0;
        for (Shift s : shifts) {
            if (!"OPEN".equals(s.status) || (scopedBranch != null && s.branchId != scopedBranch)) continue;
            int need = s.maxSlots - s.approvedCount;
            for (int k = 0; k < need; k++) {
                User best = null;
                int bestTier = 99;
                int bestCount = Integer.MAX_VALUE;
                for (User u : users) {
                    if (!u.active || !"NHAN_VIEN".equals(u.roleCode)) continue;
                    boolean sameBranch = Objects.equals(u.branchId, s.branchId);
                    boolean samePos = Objects.equals(u.positionId, s.positionId);
                    if (!sameBranch && !samePos) continue;
                    boolean alreadyOrBusy = false;
                    int count = 0;
                    for (Registration r : registrations) {
                        if (r.userId == u.userId && ("APPROVED".equals(r.status) || "PENDING".equals(r.status))) {
                            count++;
                            if (r.shiftId == s.shiftId || (r.shiftDate.equals(s.shiftDate)
                                    && DbConfig.isTimeOverlap(r.startTime, r.endTime, s.startTime, s.endTime))) {
                                alreadyOrBusy = true;
                                break;
                            }
                        }
                    }
                    if (alreadyOrBusy) continue;
                    int tier = (sameBranch && samePos) ? 1 : (sameBranch ? 2 : 3);
                    if (best == null || tier < bestTier || (tier == bestTier && count < bestCount)) {
                        best = u;
                        bestTier = tier;
                        bestCount = count;
                    }
                }
                if (best == null) break;
                // Tái sử dụng dòng CANCELLED/REJECTED cũ (khớp ràng buộc UNIQUE ShiftId + UserId của SQL Server)
                Registration reuse = null;
                for (Registration r : registrations) {
                    if (r.shiftId == s.shiftId && r.userId == best.userId) {
                        reuse = r;
                        break;
                    }
                }
                if (reuse != null) {
                    reuse.status = "APPROVED";
                    reuse.note = "Tự động xếp ca tối ưu bởi " + actor.fullName;
                    reuse.reviewedByName = actor.fullName;
                } else {
                    addSeedReg(s.shiftId, best.userId, "APPROVED", "Tự động xếp ca tối ưu bởi " + actor.fullName, actor.fullName);
                }
                s.approvedCount++;
                refreshShiftStatus(s.shiftId);
                pushNotification(best.userId, "Bạn được tự động xếp ca", "Hệ thống đã xếp bạn vào ca [" + s.shiftName + "] ngày " + s.shiftDate + ".");
                addHistory(s.shiftId, s.shiftName, actor.fullName, "AUTO_ASSIGN", null, "APPROVED",
                        "Tự động xếp " + best.fullName + " vào ca [" + s.shiftName + "]", actor.userId, best.userId);
                assigned++;
            }
        }
        return assigned == 0
                ? "Không còn slot trống nào có nhân sự rảnh phù hợp để tự động xếp."
                : actor.fullName + " đã tự động xếp thành công " + assigned + " lượt nhân sự vào các ca thiếu người (đảm bảo không trùng giờ).";
    }

    // Mở chi nhánh mới (chỉ Lãnh đạo chuỗi) và xóa cache danh mục chi nhánh
    @Override
    public synchronized String createBranch(User actor, String branchCode, String branchName, String address) {
        if (!"LANH_DAO".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Chỉ Lãnh đạo chuỗi mới có quyền thêm chi nhánh mới.");
        }
        if (branchCode == null || branchCode.trim().isEmpty()) {
            throw new IllegalArgumentException("Mã chi nhánh không được để trống.");
        }
        if (branchName == null || branchName.trim().isEmpty()) {
            throw new IllegalArgumentException("Tên chi nhánh không được để trống.");
        }
        String nameClean = branchName.trim();
        for (OptionItem b : branches) {
            if (b.name.equalsIgnoreCase(nameClean)) {
                throw new IllegalArgumentException("Chi nhánh [" + nameClean + "] đã tồn tại.");
            }
        }
        int nextId = branches.stream().mapToInt(b -> b.id).max().orElse(0) + 1;
        branches.add(new OptionItem(nextId, nameClean));
        return actor.fullName + " đã mở chi nhánh mới: " + nameClean + " (" + branchCode.trim().toUpperCase() + ")";
    }

    // Đánh dấu toàn bộ thông báo của người dùng hiện tại là đã đọc
    @Override
    public synchronized String findEmailByRegistrationId(int registrationId) {
        Registration r = findReg(registrationId);
        if (r == null) return null;
        User u = findUser(r.userId);
        return u == null ? null : u.email;
    }

    @Override
    public synchronized String markNotificationsRead(User actor) {
        int count = 0;
        for (NotificationItem n : notifications) {
            if (n.userId == actor.userId && !n.read) {
                n.read = true;
                count++;
            }
        }
        return "Đã đánh dấu đã đọc " + count + " thông báo.";
    }

    // Tìm yêu cầu đổi ca theo swapId trên RAM
    private ShiftSwap findSwap(int id) {
        for (ShiftSwap sw : swaps) if (sw.swapId == id) return sw;
        return null;
    }

    // Gợi ý các ca trống phù hợp nhất cho nhân viên (chống trùng giờ)
    @Override
    public synchronized String suggestOptimalShifts(User actor) {
        if (!"NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Chức năng gợi ý ca trực chỉ dành cho tài khoản Nhân viên.");
        }
        return SqlServerShiftStore.buildOptimalSuggestionText(actor, loadDashboardData(actor, 0));
    }

    // Sinh báo cáo đề xuất cân bằng phân phối ca theo 3 tầng ưu tiên
    @Override
    public synchronized String buildAutoBalanceReport(User actor) {
        if ("NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Chỉ Quản lý hoặc Lãnh đạo mới được xem phân tích cân bằng phân phối ca.");
        }
        return SqlServerShiftStore.buildBalanceReportText(actor, loadDashboardDataInternal(actor, 0, true));
    }

    // Tự động chuyển trạng thái ca giữa OPEN và FULL theo số người đã duyệt
    private void refreshShiftStatus(int shiftId) {
        Shift s = findShift(shiftId);
        if (s == null || "CLOSED".equals(s.status)) return;
        int approved = 0;
        for (Registration r : registrations) {
            if (r.shiftId == shiftId && "APPROVED".equals(r.status)) approved++;
        }
        s.status = approved >= s.maxSlots ? "FULL" : "OPEN";
    }

    // Tìm ca trực theo shiftId trên RAM
    private Shift findShift(int id) {
        for (Shift s : shifts) if (s.shiftId == id) return s;
        return null;
    }

    // Tìm người dùng theo userId trên RAM
    private User findUser(int id) {
        for (User u : users) if (u.userId == id) return u;
        return null;
    }

    // Tìm đơn đăng ký theo registrationId trên RAM
    private Registration findReg(int id) {
        for (Registration r : registrations) if (r.registrationId == id) return r;
        return null;
    }

    // Lấy tên hiển thị của chi nhánh/vị trí theo ID
    private String findOption(List<OptionItem> list, int id) {
        for (OptionItem o : list) if (o.id == id) return o.name;
        return "";
    }
}
