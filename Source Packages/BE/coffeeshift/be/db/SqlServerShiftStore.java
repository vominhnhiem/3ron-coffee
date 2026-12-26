package coffeeshift.be.db;

import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.DashboardData.OptionItem;
import coffeeshift.be.model.DashboardData.StaffWorkload;
import coffeeshift.be.model.HistoryLog;
import coffeeshift.be.model.Registration;
import coffeeshift.be.model.Shift;
import coffeeshift.be.model.User;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Time;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

// Tầng truy xuất CSDL SQL Server chuẩn 3NF (7 bảng: Roles, Branches, Positions, Users, Shifts, ShiftRegistrations, ShiftHistory)
public class SqlServerShiftStore implements ShiftStore {
    private final DbConfig config;

    public SqlServerShiftStore(DbConfig config) {
        this.config = config;
    }

    @Override
    public String getStorageLabel() {
        return "SQL Server (" + config.host + ":" + config.port + "/" + config.database + ")";
    }

    // Mở kết nối JDBC tới SQL Server (dùng Windows Auth hoặc SQL Login tùy cấu hình)
    private Connection openConnection() throws Exception {
        Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        if (config.integratedSecurity) {
            return DriverManager.getConnection(config.buildJdbcUrl());
        }
        return DriverManager.getConnection(config.buildJdbcUrl(), config.user, config.password);
    }

    // Kiểm tra kết nối SQL Server ngay khi bấm khởi động Server
    public void testConnection() throws Exception {
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM dbo.Users");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
        }
    }

    // Xác thực đăng nhập: băm SHA-256 mật khẩu và JOIN các bảng Roles, Branches, Positions theo chuẩn 3NF
    @Override
    public User authenticate(String username, String plainPassword) throws Exception {
        String sql = "SELECT u.UserId, u.Username, u.FullName, u.Phone, r.RoleCode, r.RoleName, "
                + "u.BranchId, b.BranchName, u.PositionId, p.PositionName "
                + "FROM dbo.Users u "
                + "JOIN dbo.Roles r ON u.RoleId = r.RoleId "
                + "LEFT JOIN dbo.Branches b ON u.BranchId = b.BranchId "
                + "LEFT JOIN dbo.Positions p ON u.PositionId = p.PositionId "
                + "WHERE u.Username = ? AND u.PasswordHash = ? AND u.IsActive = 1";
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username.trim());
            ps.setString(2, DbConfig.sha256(plainPassword));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                Integer branchId = rs.getObject("BranchId") == null ? null : rs.getInt("BranchId");
                Integer posId = rs.getObject("PositionId") == null ? null : rs.getInt("PositionId");
                return new User(
                        rs.getInt("UserId"), rs.getString("Username"), rs.getString("FullName"),
                        rs.getString("Phone"), rs.getString("RoleCode"), rs.getString("RoleName"),
                        branchId, rs.getString("BranchName"), posId, rs.getString("PositionName")
                );
            }
        }
    }

    // Tải toàn bộ dữ liệu Dashboard (ca trực, đăng ký, lịch sử, thống kê KPI & tải nhân viên)
    @Override
    public DashboardData loadDashboardData(User requester, int onlineClients) throws Exception {
        DashboardData data = new DashboardData();
        data.onlineClients = onlineClients;

        try (Connection conn = openConnection()) {
            // 1. Danh mục chi nhánh & vị trí
            try (PreparedStatement ps = conn.prepareStatement("SELECT BranchId, BranchName FROM dbo.Branches ORDER BY BranchId");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    data.branches.add(new OptionItem(rs.getInt(1), rs.getString(2)));
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT PositionId, PositionName FROM dbo.Positions ORDER BY PositionId");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    data.positions.add(new OptionItem(rs.getInt(1), rs.getString(2)));
                }
            }

            // 2. Danh sách ca trực kèm số lượng đã duyệt & đang chờ duyệt
            String shiftSql = "SELECT s.ShiftId, s.BranchId, b.BranchName, s.PositionId, p.PositionName, p.HourlyRate, "
                    + "s.ShiftDate, s.ShiftName, s.StartTime, s.EndTime, s.MaxSlots, s.Status, u.FullName AS CreatedByName, "
                    + "SUM(CASE WHEN r.Status = 'APPROVED' THEN 1 ELSE 0 END) AS ApprovedCount, "
                    + "SUM(CASE WHEN r.Status = 'PENDING'  THEN 1 ELSE 0 END) AS PendingCount "
                    + "FROM dbo.Shifts s "
                    + "JOIN dbo.Branches b ON s.BranchId = b.BranchId "
                    + "JOIN dbo.Positions p ON s.PositionId = p.PositionId "
                    + "JOIN dbo.Users u ON s.CreatedBy = u.UserId "
                    + "LEFT JOIN dbo.ShiftRegistrations r ON s.ShiftId = r.ShiftId "
                    + "GROUP BY s.ShiftId, s.BranchId, b.BranchName, s.PositionId, p.PositionName, p.HourlyRate, "
                    + "s.ShiftDate, s.ShiftName, s.StartTime, s.EndTime, s.MaxSlots, s.Status, u.FullName "
                    + "ORDER BY s.ShiftDate, s.StartTime, s.ShiftId";
            int totalSlots = 0;
            int totalFilled = 0;
            try (PreparedStatement ps = conn.prepareStatement(shiftSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Shift s = new Shift();
                    s.shiftId = rs.getInt("ShiftId");
                    s.branchId = rs.getInt("BranchId");
                    s.branchName = rs.getString("BranchName");
                    s.positionId = rs.getInt("PositionId");
                    s.positionName = rs.getString("PositionName");
                    s.hourlyRate = rs.getLong("HourlyRate");
                    s.shiftDate = rs.getDate("ShiftDate").toString();
                    s.shiftName = rs.getString("ShiftName");
                    s.startTime = rs.getTime("StartTime").toString().substring(0, 5);
                    s.endTime = rs.getTime("EndTime").toString().substring(0, 5);
                    s.maxSlots = rs.getInt("MaxSlots");
                    s.status = rs.getString("Status");
                    s.createdByName = rs.getString("CreatedByName");
                    s.approvedCount = rs.getInt("ApprovedCount");
                    s.pendingCount = rs.getInt("PendingCount");
                    data.shifts.add(s);

                    totalSlots += s.maxSlots;
                    totalFilled += s.approvedCount;
                    if ("OPEN".equals(s.status)) {
                        data.openShifts++;
                    }
                }
            }
            data.totalShifts = data.shifts.size();
            data.fillRatePercent = totalSlots == 0 ? 0.0 : Math.round((totalFilled * 1000.0) / totalSlots) / 10.0;

            // 3. Danh sách đăng ký ca trực (Nhân viên chỉ thấy của mình, Quản lý & Lãnh đạo thấy tất cả)
            boolean isStaffOnly = "NHAN_VIEN".equals(requester.roleCode);
            String regSql = "SELECT r.RegistrationId, r.ShiftId, s.ShiftName, b.BranchName, p.PositionName, "
                    + "s.ShiftDate, s.StartTime, s.EndTime, r.UserId, u.FullName, r.Status, r.Note, r.RegisteredAt, "
                    + "rev.FullName AS ReviewedByName "
                    + "FROM dbo.ShiftRegistrations r "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                    + "JOIN dbo.Branches b ON s.BranchId = b.BranchId "
                    + "JOIN dbo.Positions p ON s.PositionId = p.PositionId "
                    + "JOIN dbo.Users u ON r.UserId = u.UserId "
                    + "LEFT JOIN dbo.Users rev ON r.ReviewedBy = rev.UserId "
                    + (isStaffOnly ? "WHERE r.UserId = ? " : "")
                    + "ORDER BY r.RegisteredAt DESC, r.RegistrationId DESC";
            try (PreparedStatement ps = conn.prepareStatement(regSql)) {
                if (isStaffOnly) {
                    ps.setInt(1, requester.userId);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Registration reg = new Registration();
                        reg.registrationId = rs.getInt("RegistrationId");
                        reg.shiftId = rs.getInt("ShiftId");
                        reg.shiftName = rs.getString("ShiftName");
                        reg.branchName = rs.getString("BranchName");
                        reg.positionName = rs.getString("PositionName");
                        reg.shiftDate = rs.getDate("ShiftDate").toString();
                        reg.startTime = rs.getTime("StartTime").toString().substring(0, 5);
                        reg.endTime = rs.getTime("EndTime").toString().substring(0, 5);
                        reg.userId = rs.getInt("UserId");
                        reg.fullName = rs.getString("FullName");
                        reg.status = rs.getString("Status");
                        reg.note = rs.getString("Note");
                        reg.registeredAt = rs.getTimestamp("RegisteredAt").toString().substring(0, 16);
                        reg.reviewedByName = rs.getString("ReviewedByName");
                        data.registrations.add(reg);
                        if ("PENDING".equals(reg.status)) {
                            data.pendingRegistrations++;
                        }
                    }
                }
            }
            data.totalRegistrations = data.registrations.size();

            // 4. Lịch sử thao tác gần nhất (50 bản ghi)
            String histSql = "SELECT TOP 50 h.HistoryId, h.ShiftId, s.ShiftName, u.FullName AS ActorName, "
                    + "h.ActionType, h.OldStatus, h.NewStatus, h.Detail, h.CreatedAt "
                    + "FROM dbo.ShiftHistory h "
                    + "JOIN dbo.Shifts s ON h.ShiftId = s.ShiftId "
                    + "JOIN dbo.Users u ON h.ActorUserId = u.UserId "
                    + "ORDER BY h.HistoryId DESC";
            try (PreparedStatement ps = conn.prepareStatement(histSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    HistoryLog log = new HistoryLog();
                    log.historyId = rs.getInt("HistoryId");
                    log.shiftId = rs.getInt("ShiftId");
                    log.shiftName = rs.getString("ShiftName");
                    log.actorName = rs.getString("ActorName");
                    log.actionType = rs.getString("ActionType");
                    log.oldStatus = rs.getString("OldStatus");
                    log.newStatus = rs.getString("NewStatus");
                    log.detail = rs.getString("Detail");
                    log.createdAt = rs.getTimestamp("CreatedAt").toString().substring(0, 16);
                    data.history.add(log);
                }
            }

            // 5. Thống kê phân bổ tải làm việc của từng nhân viên (cân bằng ca trực)
            data.workloads = loadWorkloads(conn);
        }
        return data;
    }

    // Tổng hợp số ca và tổng giờ làm của từng nhân viên để phát hiện quá tải hoặc thiếu ca
    private List<StaffWorkload> loadWorkloads(Connection conn) throws Exception {
        String sql = "SELECT u.UserId, u.FullName, ISNULL(b.BranchName, N'Toàn chuỗi') AS BranchName, "
                + "ISNULL(p.PositionName, N'-') AS PositionName, "
                + "SUM(CASE WHEN r.Status = 'APPROVED' THEN 1 ELSE 0 END) AS ApprovedShifts, "
                + "SUM(CASE WHEN r.Status = 'PENDING'  THEN 1 ELSE 0 END) AS PendingShifts, "
                + "ISNULL(SUM(CASE WHEN r.Status = 'APPROVED' THEN DATEDIFF(MINUTE, s.StartTime, s.EndTime) / 60.0 ELSE 0 END), 0) AS TotalHours "
                + "FROM dbo.Users u "
                + "JOIN dbo.Roles rl ON u.RoleId = rl.RoleId "
                + "LEFT JOIN dbo.Branches b ON u.BranchId = b.BranchId "
                + "LEFT JOIN dbo.Positions p ON u.PositionId = p.PositionId "
                + "LEFT JOIN dbo.ShiftRegistrations r ON u.UserId = r.UserId "
                + "LEFT JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                + "WHERE rl.RoleCode = 'NHAN_VIEN' AND u.IsActive = 1 "
                + "GROUP BY u.UserId, u.FullName, b.BranchName, p.PositionName "
                + "ORDER BY ApprovedShifts ASC, u.UserId ASC";
        List<StaffWorkload> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                StaffWorkload w = new StaffWorkload();
                w.userId = rs.getInt("UserId");
                w.fullName = rs.getString("FullName");
                w.branchName = rs.getString("BranchName");
                w.positionName = rs.getString("PositionName");
                w.approvedShifts = rs.getInt("ApprovedShifts");
                w.pendingShifts = rs.getInt("PendingShifts");
                w.totalHours = Math.round(rs.getDouble("TotalHours") * 10.0) / 10.0;
                w.balanceStatus = w.approvedShifts == 0 ? "Thiếu ca" : (w.approvedShifts >= 4 ? "Cao tải" : "Cân bằng");
                list.add(w);
            }
        }
        return list;
    }

    // Quản lý / Lãnh đạo tạo ca trực mới và tự động ghi vết lịch sử vào bảng ShiftHistory
    @Override
    public String createShift(User actor, int branchId, int positionId, String shiftDate,
                              String shiftName, String startTime, String endTime, int maxSlots) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Nhân viên không có quyền tạo ca trực.");
        }
        if (maxSlots <= 0) {
            throw new IllegalArgumentException("Số lượng nhân sự tối đa phải > 0.");
        }
        if (!DbConfig.parseTime(endTime).isAfter(DbConfig.parseTime(startTime))) {
            throw new IllegalArgumentException("Giờ kết thúc phải lớn hơn giờ bắt đầu.");
        }

        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                String sql = "INSERT INTO dbo.Shifts (BranchId, PositionId, ShiftDate, ShiftName, StartTime, EndTime, MaxSlots, Status, CreatedBy) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN', ?)";
                int newShiftId;
                try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, branchId);
                    ps.setInt(2, positionId);
                    ps.setDate(3, Date.valueOf(shiftDate.trim()));
                    ps.setString(4, shiftName.trim());
                    ps.setTime(5, Time.valueOf(DbConfig.parseTime(startTime)));
                    ps.setTime(6, Time.valueOf(DbConfig.parseTime(endTime)));
                    ps.setInt(7, maxSlots);
                    ps.setInt(8, actor.userId);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        keys.next();
                        newShiftId = keys.getInt(1);
                    }
                }
                String detail = actor.fullName + " tạo ca mới: " + shiftName + " (" + shiftDate + " " + startTime + "-" + endTime + ", " + maxSlots + " slot)";
                insertHistory(conn, newShiftId, null, actor.userId, "CREATE_SHIFT", null, "OPEN", detail);
                conn.commit();
                return detail;
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    // Đóng hoặc mở lại ca trực (dành cho Quản lý / Lãnh đạo)
    @Override
    public String updateShiftStatus(User actor, int shiftId, String newStatus) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Bạn không có quyền đổi trạng thái ca.");
        }
        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                String oldStatus = null;
                String shiftName = "";
                try (PreparedStatement ps = conn.prepareStatement("SELECT Status, ShiftName FROM dbo.Shifts WHERE ShiftId = ?")) {
                    ps.setInt(1, shiftId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Không tìm thấy ca trực #" + shiftId);
                        }
                        oldStatus = rs.getString("Status");
                        shiftName = rs.getString("ShiftName");
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement("UPDATE dbo.Shifts SET Status = ? WHERE ShiftId = ?")) {
                    ps.setString(1, newStatus);
                    ps.setInt(2, shiftId);
                    ps.executeUpdate();
                }
                String detail = actor.fullName + " đổi trạng thái ca [" + shiftName + "]: " + oldStatus + " -> " + newStatus;
                insertHistory(conn, shiftId, null, actor.userId, "UPDATE_SHIFT", oldStatus, newStatus, detail);
                conn.commit();
                return detail;
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    // Đăng ký ca trực realtime: kiểm tra còn slot + kiểm tra CHỐNG TRÙNG GIỜ trong cùng ngày trong 1 Transaction
    @Override
    public String registerShift(User actor, int shiftId, String note) throws Exception {
        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                // Bước 1: Đọc thông tin ca mục tiêu và khóa dòng (UPDLOCK) tránh tranh chấp đồng thời
                String shiftName;
                Date shiftDate;
                Time startTime;
                Time endTime;
                int maxSlots;
                String status;
                String qShift = "SELECT ShiftName, ShiftDate, StartTime, EndTime, MaxSlots, Status "
                        + "FROM dbo.Shifts WITH (UPDLOCK) WHERE ShiftId = ?";
                try (PreparedStatement ps = conn.prepareStatement(qShift)) {
                    ps.setInt(1, shiftId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Ca trực không tồn tại.");
                        }
                        shiftName = rs.getString("ShiftName");
                        shiftDate = rs.getDate("ShiftDate");
                        startTime = rs.getTime("StartTime");
                        endTime = rs.getTime("EndTime");
                        maxSlots = rs.getInt("MaxSlots");
                        status = rs.getString("Status");
                    }
                }
                if (!"OPEN".equals(status)) {
                    throw new IllegalArgumentException("Ca [" + shiftName + "] đang ở trạng thái " + status + ", không thể đăng ký.");
                }

                // Bước 2: Kiểm tra xem nhân viên đã đăng ký chính ca này chưa
                String qDup = "SELECT RegistrationId, Status FROM dbo.ShiftRegistrations WHERE ShiftId = ? AND UserId = ?";
                Integer existingRegId = null;
                String existingStatus = null;
                try (PreparedStatement ps = conn.prepareStatement(qDup)) {
                    ps.setInt(1, shiftId);
                    ps.setInt(2, actor.userId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            existingRegId = rs.getInt("RegistrationId");
                            existingStatus = rs.getString("Status");
                            if ("PENDING".equals(existingStatus) || "APPROVED".equals(existingStatus)) {
                                throw new IllegalArgumentException("Bạn đã đăng ký ca [" + shiftName + "] rồi.");
                            }
                        }
                    }
                }

                // Bước 3: Kiểm tra CHỐNG TRÙNG KHUNG GIỜ cùng ngày với các ca đang PENDING hoặc APPROVED
                String qOverlap = "SELECT TOP 1 s.ShiftName, s.StartTime, s.EndTime "
                        + "FROM dbo.ShiftRegistrations r JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                        + "WHERE r.UserId = ? AND s.ShiftDate = ? AND r.Status IN ('PENDING', 'APPROVED') "
                        + "AND s.StartTime < ? AND ? < s.EndTime";
                try (PreparedStatement ps = conn.prepareStatement(qOverlap)) {
                    ps.setInt(1, actor.userId);
                    ps.setDate(2, shiftDate);
                    ps.setTime(3, endTime);
                    ps.setTime(4, startTime);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            throw new IllegalArgumentException("Trùng giờ làm với ca [" + rs.getString("ShiftName")
                                    + "] (" + rs.getTime("StartTime").toString().substring(0, 5)
                                    + "-" + rs.getTime("EndTime").toString().substring(0, 5) + ") ngày " + shiftDate + "!");
                        }
                    }
                }

                // Bước 4: Kiểm tra số lượng slot đã giữ (APPROVED + PENDING)
                int activeCount;
                String qCount = "SELECT COUNT(*) FROM dbo.ShiftRegistrations WHERE ShiftId = ? AND Status IN ('PENDING', 'APPROVED')";
                try (PreparedStatement ps = conn.prepareStatement(qCount)) {
                    ps.setInt(1, shiftId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        activeCount = rs.getInt(1);
                    }
                }
                if (activeCount >= maxSlots) {
                    throw new IllegalArgumentException("Ca [" + shiftName + "] đã đủ " + maxSlots + " người đăng ký.");
                }

                // Bước 5: Lưu đăng ký mới (hoặc kích hoạt lại bản ghi đã hủy/từ chối) và ghi lịch sử
                int regId;
                if (existingRegId == null) {
                    String ins = "INSERT INTO dbo.ShiftRegistrations (ShiftId, UserId, Status, Note) VALUES (?, ?, 'PENDING', ?)";
                    try (PreparedStatement ps = conn.prepareStatement(ins, Statement.RETURN_GENERATED_KEYS)) {
                        ps.setInt(1, shiftId);
                        ps.setInt(2, actor.userId);
                        ps.setString(3, note == null ? "" : note.trim());
                        ps.executeUpdate();
                        try (ResultSet keys = ps.getGeneratedKeys()) {
                            keys.next();
                            regId = keys.getInt(1);
                        }
                    }
                } else {
                    regId = existingRegId;
                    String upd = "UPDATE dbo.ShiftRegistrations SET Status = 'PENDING', Note = ?, RegisteredAt = SYSDATETIME(), ReviewedBy = NULL, ReviewedAt = NULL WHERE RegistrationId = ?";
                    try (PreparedStatement ps = conn.prepareStatement(upd)) {
                        ps.setString(1, note == null ? "" : note.trim());
                        ps.setInt(2, regId);
                        ps.executeUpdate();
                    }
                }

                String detail = actor.fullName + " đăng ký ca [" + shiftName + "] (" + shiftDate + " " + startTime.toString().substring(0, 5) + "-" + endTime.toString().substring(0, 5) + ")";
                insertHistory(conn, shiftId, regId, actor.userId, "REGISTER_SHIFT", existingStatus, "PENDING", detail);
                conn.commit();
                return detail;
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    // Hủy đăng ký ca trực (nhân viên tự hủy hoặc quản lý hủy) và mở lại ca nếu trước đó FULL
    @Override
    public String cancelRegistration(User actor, int registrationId) throws Exception {
        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                int shiftId, ownerId;
                String oldStatus, shiftName;
                String q = "SELECT r.ShiftId, r.UserId, r.Status, s.ShiftName "
                        + "FROM dbo.ShiftRegistrations r JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId WHERE r.RegistrationId = ?";
                try (PreparedStatement ps = conn.prepareStatement(q)) {
                    ps.setInt(1, registrationId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
                        }
                        shiftId = rs.getInt("ShiftId");
                        ownerId = rs.getInt("UserId");
                        oldStatus = rs.getString("Status");
                        shiftName = rs.getString("ShiftName");
                    }
                }
                if ("NHAN_VIEN".equals(actor.roleCode) && ownerId != actor.userId) {
                    throw new IllegalArgumentException("Bạn chỉ được hủy đăng ký của chính mình.");
                }
                if ("CANCELLED".equals(oldStatus)) {
                    throw new IllegalArgumentException("Đơn đăng ký này đã hủy trước đó.");
                }

                try (PreparedStatement ps = conn.prepareStatement("UPDATE dbo.ShiftRegistrations SET Status = 'CANCELLED' WHERE RegistrationId = ?")) {
                    ps.setInt(1, registrationId);
                    ps.executeUpdate();
                }
                refreshShiftOpenOrFull(conn, shiftId);

                String detail = actor.fullName + " hủy đăng ký ca [" + shiftName + "]";
                insertHistory(conn, shiftId, registrationId, actor.userId, "CANCEL_REG", oldStatus, "CANCELLED", detail);
                conn.commit();
                return detail;
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    // Quản lý / Lãnh đạo duyệt hoặc từ chối đơn đăng ký và tự động cập nhật trạng thái FULL cho ca
    @Override
    public String reviewRegistration(User actor, int registrationId, boolean approve, String note) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Nhân viên không có quyền duyệt ca.");
        }
        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                int shiftId, maxSlots;
                String oldStatus, shiftName, staffName;
                String q = "SELECT r.ShiftId, r.Status, s.ShiftName, s.MaxSlots, u.FullName "
                        + "FROM dbo.ShiftRegistrations r JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                        + "JOIN dbo.Users u ON r.UserId = u.UserId WHERE r.RegistrationId = ?";
                try (PreparedStatement ps = conn.prepareStatement(q)) {
                    ps.setInt(1, registrationId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
                        }
                        shiftId = rs.getInt("ShiftId");
                        oldStatus = rs.getString("Status");
                        shiftName = rs.getString("ShiftName");
                        maxSlots = rs.getInt("MaxSlots");
                        staffName = rs.getString("FullName");
                    }
                }

                if (approve) {
                    int approvedNow;
                    try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM dbo.ShiftRegistrations WHERE ShiftId = ? AND Status = 'APPROVED'")) {
                        ps.setInt(1, shiftId);
                        try (ResultSet rs = ps.executeQuery()) {
                            rs.next();
                            approvedNow = rs.getInt(1);
                        }
                    }
                    if (!"APPROVED".equals(oldStatus) && approvedNow >= maxSlots) {
                        throw new IllegalArgumentException("Ca [" + shiftName + "] đã duyệt đủ " + maxSlots + " người.");
                    }
                }

                String newStatus = approve ? "APPROVED" : "REJECTED";
                String upd = "UPDATE dbo.ShiftRegistrations SET Status = ?, ReviewedBy = ?, ReviewedAt = SYSDATETIME(), "
                        + "Note = CASE WHEN ? <> '' THEN ? ELSE Note END WHERE RegistrationId = ?";
                String cleanNote = note == null ? "" : note.trim();
                try (PreparedStatement ps = conn.prepareStatement(upd)) {
                    ps.setString(1, newStatus);
                    ps.setInt(2, actor.userId);
                    ps.setString(3, cleanNote);
                    ps.setString(4, cleanNote);
                    ps.setInt(5, registrationId);
                    ps.executeUpdate();
                }

                refreshShiftOpenOrFull(conn, shiftId);
                String detail = actor.fullName + (approve ? " ĐÃ DUYỆT " : " TỪ CHỐI ") + "ca [" + shiftName + "] cho " + staffName;
                insertHistory(conn, shiftId, registrationId, actor.userId, approve ? "APPROVE_REG" : "REJECT_REG", oldStatus, newStatus, detail);
                conn.commit();
                return detail;
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    // Tự động chuyển trạng thái ca giữa OPEN và FULL theo số nhân viên đã duyệt (không động tới ca CLOSED)
    private void refreshShiftOpenOrFull(Connection conn, int shiftId) throws Exception {
        String sql = "UPDATE dbo.Shifts SET Status = CASE "
                + "WHEN Status = 'CLOSED' THEN 'CLOSED' "
                + "WHEN (SELECT COUNT(*) FROM dbo.ShiftRegistrations WHERE ShiftId = ? AND Status = 'APPROVED') >= MaxSlots THEN 'FULL' "
                + "ELSE 'OPEN' END WHERE ShiftId = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, shiftId);
            ps.setInt(2, shiftId);
            ps.executeUpdate();
        }
    }

    // Ghi 1 dòng nhật ký vào bảng ShiftHistory
    private void insertHistory(Connection conn, int shiftId, Integer regId, int actorId,
                               String actionType, String oldStatus, String newStatus, String detail) throws Exception {
        String sql = "INSERT INTO dbo.ShiftHistory (ShiftId, RegistrationId, ActorUserId, ActionType, OldStatus, NewStatus, Detail) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, shiftId);
            if (regId == null) {
                ps.setNull(2, java.sql.Types.INTEGER);
            } else {
                ps.setInt(2, regId);
            }
            ps.setInt(3, actorId);
            ps.setString(4, actionType);
            ps.setString(5, oldStatus);
            ps.setString(6, newStatus);
            ps.setString(7, detail);
            ps.executeUpdate();
        }
    }

    // Thuật toán gợi ý ca trực tối ưu cho nhân viên: lọc ca OPEN, không trùng giờ, ưu tiên đúng chi nhánh/vị trí và ít người nhất
    @Override
    public String suggestOptimalShifts(User actor) throws Exception {
        DashboardData data = loadDashboardData(actor, 0);
        return buildOptimalSuggestionText(actor, data);
    }

    // Thuật toán đề xuất cân bằng phân phối ca cho Quản lý/Lãnh đạo: ghép ca còn trống với nhân viên ít ca nhất & không trùng giờ
    @Override
    public String buildAutoBalanceReport(User actor) throws Exception {
        DashboardData data = loadDashboardData(actor, 0);
        return buildBalanceReportText(data);
    }

    // Hàm tính điểm gợi ý ca tối ưu dùng chung cho cả SqlServerShiftStore và DemoMemoryShiftStore
    public static String buildOptimalSuggestionText(User actor, DashboardData data) {
        List<Registration> myActiveRegs = new ArrayList<>();
        for (Registration r : data.registrations) {
            if (r.userId == actor.userId && ("APPROVED".equals(r.status) || "PENDING".equals(r.status))) {
                myActiveRegs.add(r);
            }
        }

        List<ScoredShift> candidates = new ArrayList<>();
        for (Shift s : data.shifts) {
            if (!"OPEN".equals(s.status) || s.getRemainingSlots() <= 0) {
                continue;
            }
            boolean conflict = false;
            for (Registration r : myActiveRegs) {
                if (r.shiftId == s.shiftId || (r.shiftDate.equals(s.shiftDate)
                        && DbConfig.isTimeOverlap(r.startTime, r.endTime, s.startTime, s.endTime))) {
                    conflict = true;
                    break;
                }
            }
            if (conflict) {
                continue;
            }
            // Chấm điểm tối ưu: +35 đúng chi nhánh, +35 đúng vị trí, +30 tỷ lệ còn trống cao
            double score = 0;
            StringBuilder reason = new StringBuilder();
            if (actor.branchId != null && actor.branchId == s.branchId) {
                score += 35;
                reason.append("đúng chi nhánh, ");
            }
            if (actor.positionId != null && actor.positionId == s.positionId) {
                score += 35;
                reason.append("đúng vị trí, ");
            }
            double emptyRatio = (double) s.getRemainingSlots() / s.maxSlots;
            score += Math.round(emptyRatio * 30);
            reason.append("còn trống ").append(s.getRemainingSlots()).append("/").append(s.maxSlots).append(" slot");
            candidates.add(new ScoredShift(s, score, reason.toString()));
        }

        candidates.sort(Comparator.comparingDouble((ScoredShift c) -> c.score).reversed());
        if (candidates.isEmpty()) {
            return "Hiện không còn ca trực nào phù hợp (các ca mở đều đã đủ người hoặc trùng giờ của bạn).";
        }
        StringBuilder sb = new StringBuilder("GỢI Ý CA TRỰC TỐI ƯU CHO " + actor.fullName.toUpperCase() + ":\n");
        int limit = Math.min(5, candidates.size());
        for (int i = 0; i < limit; i++) {
            ScoredShift c = candidates.get(i);
            sb.append(String.format("%d. [Ca #%d] %s | %s (%s-%s) | Điểm: %.0f/100 (%s)\n",
                    i + 1, c.shift.shiftId, c.shift.shiftName, c.shift.shiftDate,
                    c.shift.startTime, c.shift.endTime, c.score, c.reason));
        }
        return sb.toString();
    }

    // Hàm phân tích cân bằng tải nhân sự chuỗi quán cà phê
    public static String buildBalanceReportText(DashboardData data) {
        StringBuilder sb = new StringBuilder("ĐỀ XUẤT TỐI ƯU PHÂN PHỐI CA TRỰC TOÀN CHUỖI:\n");
        List<Shift> needStaff = new ArrayList<>();
        for (Shift s : data.shifts) {
            if ("OPEN".equals(s.status) && s.getRemainingSlots() > 0) {
                needStaff.add(s);
            }
        }
        if (needStaff.isEmpty()) {
            return "Tất cả ca trực mở đều đã được lấp đầy nhân sự.";
        }
        List<StaffWorkload> sortedStaff = new ArrayList<>(data.workloads);
        sortedStaff.sort(Comparator.comparingInt(w -> w.approvedShifts + w.pendingShifts));

        sb.append("- Các ca đang thiếu nhân sự: ").append(needStaff.size()).append(" ca.\n");
        for (int i = 0; i < Math.min(5, needStaff.size()); i++) {
            Shift s = needStaff.get(i);
            String bestStaff = "Chưa có nhân sự trống lịch";
            for (StaffWorkload w : sortedStaff) {
                boolean busy = false;
                for (Registration r : data.registrations) {
                    if (r.userId == w.userId && ("APPROVED".equals(r.status) || "PENDING".equals(r.status))
                            && r.shiftDate.equals(s.shiftDate)
                            && DbConfig.isTimeOverlap(r.startTime, r.endTime, s.startTime, s.endTime)) {
                        busy = true;
                        break;
                    }
                }
                if (!busy) {
                    bestStaff = w.fullName + " (" + w.approvedShifts + " ca đã duyệt, " + w.totalHours + "h)";
                    break;
                }
            }
            sb.append(String.format("  • [Ca #%d] %s (%s %s-%s, thiếu %d): Ưu tiên điều phối -> %s\n",
                    s.shiftId, s.shiftName, s.shiftDate, s.startTime, s.endTime, s.getRemainingSlots(), bestStaff));
        }
        return sb.toString();
    }

    private static class ScoredShift {
        Shift shift;
        double score;
        String reason;
        ScoredShift(Shift s, double score, String reason) {
            this.shift = s;
            this.score = score;
            this.reason = reason;
        }
    }
}
