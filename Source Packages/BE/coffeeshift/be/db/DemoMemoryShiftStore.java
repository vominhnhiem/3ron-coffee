package coffeeshift.be.db;

import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.DashboardData.OptionItem;
import coffeeshift.be.model.DashboardData.StaffWorkload;
import coffeeshift.be.model.HistoryLog;
import coffeeshift.be.model.Registration;
import coffeeshift.be.model.Shift;
import coffeeshift.be.model.User;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    private final List<HistoryLog> history = new ArrayList<>();
    private int nextShiftId = 1;
    private int nextRegId = 1;
    private int nextHistId = 1;

    public DemoMemoryShiftStore() {
        seedCoffeeShopData();
    }

    // Khởi tạo dữ liệu mẫu đồng nhất 100% với script CoffeeShiftDB_3NF.sql
    private void seedCoffeeShopData() {
        branches.add(new OptionItem(1, "Sài Gòn Brew - Quận 1"));
        branches.add(new OptionItem(2, "Sài Gòn Brew - Quận 3"));
        branches.add(new OptionItem(3, "Sài Gòn Brew - Thủ Đức"));

        positions.add(new OptionItem(1, "Pha chế"));
        positions.add(new OptionItem(2, "Thu ngân"));
        positions.add(new OptionItem(3, "Phục vụ"));
        positionRates.put(1, 32000L);
        positionRates.put(2, 28000L);
        positionRates.put(3, 25000L);

        String h = DbConfig.sha256("123456");
        addUser(new User(1, "lanhdao", "Nguyễn Minh Tuấn", "0901000001", "LANH_DAO", "Lãnh đạo chuỗi", null, "Toàn chuỗi", null, "-"), h);
        addUser(new User(2, "quanly1", "Trần Thị Mai Anh", "0901000002", "QUAN_LY", "Quản lý chi nhánh", 1, "Sài Gòn Brew - Quận 1", null, "-"), h);
        addUser(new User(3, "quanly2", "Lê Hoàng Nam", "0901000003", "QUAN_LY", "Quản lý chi nhánh", 2, "Sài Gòn Brew - Quận 3", null, "-"), h);
        addUser(new User(4, "nv_an", "Phạm Văn An", "0902000001", "NHAN_VIEN", "Nhân viên", 1, "Sài Gòn Brew - Quận 1", 1, "Pha chế"), h);
        addUser(new User(5, "nv_binh", "Võ Thị Thanh Bình", "0902000002", "NHAN_VIEN", "Nhân viên", 1, "Sài Gòn Brew - Quận 1", 2, "Thu ngân"), h);
        addUser(new User(6, "nv_cuong", "Đỗ Quốc Cường", "0902000003", "NHAN_VIEN", "Nhân viên", 2, "Sài Gòn Brew - Quận 3", 3, "Phục vụ"), h);
        addUser(new User(7, "nv_dung", "Huỳnh Mỹ Dung", "0902000004", "NHAN_VIEN", "Nhân viên", 3, "Sài Gòn Brew - Thủ Đức", 1, "Pha chế"), h);

        addShift(1, 1, "2026-12-25", "Ca Sáng - Pha chế Q1", "07:00", "12:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(1, 2, "2026-12-25", "Ca Sáng - Thu ngân Q1", "07:00", "12:00", 1, "FULL", "Trần Thị Mai Anh");
        addShift(1, 1, "2026-12-25", "Ca Chiều - Pha chế Q1", "12:00", "17:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(1, 3, "2026-12-25", "Ca Tối - Phục vụ Q1", "17:00", "22:00", 3, "OPEN", "Trần Thị Mai Anh");
        addShift(2, 1, "2026-12-25", "Ca Sáng - Pha chế Q3", "07:00", "12:00", 2, "OPEN", "Lê Hoàng Nam");
        addShift(2, 3, "2026-12-25", "Ca Chiều - Phục vụ Q3", "12:00", "17:00", 2, "OPEN", "Lê Hoàng Nam");
        addShift(3, 1, "2026-12-26", "Ca Sáng - Pha chế TĐ", "07:00", "12:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(1, 1, "2026-12-26", "Ca Sáng - Pha chế Q1", "07:00", "12:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(1, 2, "2026-12-26", "Ca Chiều - Thu ngân Q1", "12:00", "17:00", 2, "OPEN", "Trần Thị Mai Anh");
        addShift(2, 3, "2026-12-27", "Ca Tối - Phục vụ Q3", "17:00", "22:00", 2, "OPEN", "Lê Hoàng Nam");

        addSeedReg(1, 4, "APPROVED", "Có thể đến sớm 15 phút chuẩn bị máy pha", "Trần Thị Mai Anh");
        addSeedReg(2, 5, "APPROVED", "Trực quầy thu ngân chính", "Trần Thị Mai Anh");
        addSeedReg(6, 6, "PENDING", "Xin nhận ca chiều Q3", null);
        addSeedReg(7, 7, "PENDING", "Đăng ký ca sáng chi nhánh Thủ Đức", null);

        addHistory(1, "Ca Sáng - Pha chế Q1", "Trần Thị Mai Anh", "CREATE_SHIFT", null, "OPEN", "Quản lý Trần Thị Mai Anh tạo Ca Sáng - Pha chế Q1 (2 slot)");
        addHistory(1, "Ca Sáng - Pha chế Q1", "Phạm Văn An", "REGISTER_SHIFT", null, "PENDING", "Nhân viên Phạm Văn An đăng ký Ca Sáng - Pha chế Q1");
        addHistory(1, "Ca Sáng - Pha chế Q1", "Trần Thị Mai Anh", "APPROVE_REG", "PENDING", "APPROVED", "Quản lý Trần Thị Mai Anh đã duyệt ca cho Phạm Văn An");
        addHistory(2, "Ca Sáng - Thu ngân Q1", "Trần Thị Mai Anh", "APPROVE_REG", "PENDING", "APPROVED", "Quản lý Trần Thị Mai Anh đã duyệt ca cho Võ Thị Thanh Bình (FULL)");
        addHistory(6, "Ca Chiều - Phục vụ Q3", "Đỗ Quốc Cường", "REGISTER_SHIFT", null, "PENDING", "Nhân viên Đỗ Quốc Cường đăng ký Ca Chiều - Phục vụ Q3");
    }

    private void addUser(User u, String hash) {
        users.add(u);
        passwords.put(u.username, hash);
    }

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

    private void addHistory(int shiftId, String shiftName, String actorName, String type, String oldS, String newS, String detail) {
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
        history.add(h);
    }

    @Override
    public String getStorageLabel() {
        return "Chế độ Demo RAM (tương thích dữ liệu CoffeeShiftDB 3NF)";
    }

    @Override
    public synchronized User authenticate(String username, String plainPassword) {
        String hash = DbConfig.sha256(plainPassword);
        for (User u : users) {
            if (u.username.equalsIgnoreCase(username.trim()) && hash.equals(passwords.get(u.username))) {
                return u;
            }
        }
        return null;
    }

    @Override
    public synchronized DashboardData loadDashboardData(User requester, int onlineClients) {
        DashboardData data = new DashboardData();
        data.onlineClients = onlineClients;
        data.branches.addAll(branches);
        data.positions.addAll(positions);

        int totalSlots = 0, totalFilled = 0;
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
            totalSlots += s.maxSlots;
            totalFilled += s.approvedCount;
            if ("OPEN".equals(s.status)) data.openShifts++;
        }
        data.totalShifts = data.shifts.size();
        data.fillRatePercent = totalSlots == 0 ? 0.0 : Math.round((totalFilled * 1000.0) / totalSlots) / 10.0;

        boolean staffOnly = "NHAN_VIEN".equals(requester.roleCode);
        for (int i = registrations.size() - 1; i >= 0; i--) {
            Registration r = registrations.get(i);
            if (!staffOnly || r.userId == requester.userId) {
                data.registrations.add(r);
                if ("PENDING".equals(r.status)) data.pendingRegistrations++;
            }
        }
        data.totalRegistrations = data.registrations.size();

        List<HistoryLog> revHist = new ArrayList<>(history);
        Collections.reverse(revHist);
        data.history.addAll(revHist.subList(0, Math.min(50, revHist.size())));

        for (User u : users) {
            if (!"NHAN_VIEN".equals(u.roleCode)) continue;
            StaffWorkload w = new StaffWorkload();
            w.userId = u.userId;
            w.fullName = u.fullName;
            w.branchName = u.branchName == null ? "Toàn chuỗi" : u.branchName;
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
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền tạo ca trực.");
        if (maxSlots <= 0) throw new IllegalArgumentException("Số slot tối đa phải > 0.");
        if (!DbConfig.parseTime(endTime).isAfter(DbConfig.parseTime(startTime))) {
            throw new IllegalArgumentException("Giờ kết thúc phải lớn hơn giờ bắt đầu.");
        }
        Shift s = addShift(branchId, positionId, shiftDate.trim(), shiftName.trim(), startTime.trim(), endTime.trim(), maxSlots, "OPEN", actor.fullName);
        String detail = actor.fullName + " tạo ca mới: " + s.shiftName + " (" + s.shiftDate + " " + s.startTime + "-" + s.endTime + ")";
        addHistory(s.shiftId, s.shiftName, actor.fullName, "CREATE_SHIFT", null, "OPEN", detail);
        return detail;
    }

    @Override
    public synchronized String updateShiftStatus(User actor, int shiftId, String newStatus) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Bạn không có quyền đổi trạng thái ca.");
        Shift s = findShift(shiftId);
        if (s == null) throw new IllegalArgumentException("Không tìm thấy ca #" + shiftId);
        String oldS = s.status;
        s.status = newStatus;
        String detail = actor.fullName + " đổi trạng thái ca [" + s.shiftName + "]: " + oldS + " -> " + newStatus;
        addHistory(s.shiftId, s.shiftName, actor.fullName, "UPDATE_SHIFT", oldS, newStatus, detail);
        return detail;
    }

    @Override
    public synchronized String registerShift(User actor, int shiftId, String note) {
        Shift s = findShift(shiftId);
        if (s == null) throw new IllegalArgumentException("Ca trực không tồn tại.");
        if (!"OPEN".equals(s.status)) throw new IllegalArgumentException("Ca [" + s.shiftName + "] đang " + s.status + ", không thể đăng ký.");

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
        addHistory(s.shiftId, s.shiftName, actor.fullName, "REGISTER_SHIFT", oldS, "PENDING", detail);
        return detail;
    }

    @Override
    public synchronized String cancelRegistration(User actor, int registrationId) {
        Registration r = findReg(registrationId);
        if (r == null) throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
        if ("NHAN_VIEN".equals(actor.roleCode) && r.userId != actor.userId) {
            throw new IllegalArgumentException("Bạn chỉ được hủy đăng ký của chính mình.");
        }
        String oldS = r.status;
        r.status = "CANCELLED";
        refreshShiftStatus(r.shiftId);
        String detail = actor.fullName + " hủy đăng ký ca [" + r.shiftName + "]";
        addHistory(r.shiftId, r.shiftName, actor.fullName, "CANCEL_REG", oldS, "CANCELLED", detail);
        return detail;
    }

    @Override
    public synchronized String reviewRegistration(User actor, int registrationId, boolean approve, String note) {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền duyệt ca.");
        Registration r = findReg(registrationId);
        if (r == null) throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
        Shift s = findShift(r.shiftId);
        if (approve && !"APPROVED".equals(r.status)) {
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
        addHistory(r.shiftId, r.shiftName, actor.fullName, approve ? "APPROVE_REG" : "REJECT_REG", oldS, r.status, detail);
        return detail;
    }

    @Override
    public synchronized String suggestOptimalShifts(User actor) {
        return SqlServerShiftStore.buildOptimalSuggestionText(actor, loadDashboardData(actor, 0));
    }

    @Override
    public synchronized String buildAutoBalanceReport(User actor) {
        return SqlServerShiftStore.buildBalanceReportText(loadDashboardData(actor, 0));
    }

    private void refreshShiftStatus(int shiftId) {
        Shift s = findShift(shiftId);
        if (s == null || "CLOSED".equals(s.status)) return;
        int approved = 0;
        for (Registration r : registrations) {
            if (r.shiftId == shiftId && "APPROVED".equals(r.status)) approved++;
        }
        s.status = approved >= s.maxSlots ? "FULL" : "OPEN";
    }

    private Shift findShift(int id) {
        for (Shift s : shifts) if (s.shiftId == id) return s;
        return null;
    }

    private User findUser(int id) {
        for (User u : users) if (u.userId == id) return u;
        return null;
    }

    private Registration findReg(int id) {
        for (Registration r : registrations) if (r.registrationId == id) return r;
        return null;
    }

    private String findOption(List<OptionItem> list, int id) {
        for (OptionItem o : list) if (o.id == id) return o.name;
        return "";
    }
}
