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
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// Tầng truy xuất CSDL SQL Server chuẩn 3NF: giữ kết nối JDBC có tự phục hồi, cache danh mục và đọc 1 lần khi Broadcast
public class SqlServerShiftStore implements ShiftStore {
    private static final String SHIFT_SELECT_SQL =
            "SELECT s.ShiftId, s.BranchId, b.BranchName, s.PositionId, p.PositionName, p.HourlyRate, "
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

    private final DbConfig config;
    private final Object dbLock = new Object();
    private Connection sharedConn;
    private volatile List<OptionItem> cachedBranches;
    private volatile List<OptionItem> cachedPositions;

    @FunctionalInterface
    private interface SqlAction<T> {
        T run(Connection conn) throws Exception;
    }

    public SqlServerShiftStore(DbConfig config) {
        this.config = config;
    }

    // Trả nhãn mô tả nguồn dữ liệu đang dùng (SQL Server hoặc Demo RAM)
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

    // Giữ kết nối JDBC sống để tái sử dụng, tránh tốn thời gian bắt tay TCP/TLS mỗi lần thao tác
    private Connection getHealthyConnection() throws Exception {
        if (sharedConn != null) {
            try {
                if (!sharedConn.isClosed() && sharedConn.isValid(2)) {
                    return sharedConn;
                }
            } catch (Exception ignored) {
            }
            invalidateSharedConnection();
        }
        sharedConn = openConnection();
        return sharedConn;
    }

    // Đóng và hủy kết nối JDBC dùng chung khi gặp lỗi đứt mạng SQL
    private void invalidateSharedConnection() {
        if (sharedConn != null) {
            try {
                sharedConn.close();
            } catch (Exception ignored) {
            }
            sharedConn = null;
        }
    }

    // Đóng kết nối CSDL khi dừng Server để giải phóng tài nguyên
    @Override
    public void close() {
        synchronized (dbLock) {
            invalidateSharedConnection();
        }
    }

    // Rollback an toàn tránh lỗi Done status 0 đè mất thông báo lỗi gốc khi kết nối rớt giữa Transaction
    private static void safeRollback(Connection conn) {
        if (conn == null) return;
        try {
            if (!conn.isClosed()) {
                conn.rollback();
            }
        } catch (Exception ignored) {
        }
        try {
            if (!conn.isClosed()) {
                conn.setAutoCommit(true);
            }
        } catch (Exception ignored) {
        }
    }

    // Nhận diện lỗi đứt kết nối tạm thời từ SQL Server (đặc biệt trên SQL Cloud) để tự nối lại 1 lần
    private static boolean isTransientConnectionError(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof SQLException sqlEx) {
                String state = sqlEx.getSQLState();
                if (state != null && state.startsWith("08")) {
                    return true;
                }
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("done status 0")
                        || lower.contains("connection is closed")
                        || lower.contains("connection reset")
                        || lower.contains("broken pipe")
                        || lower.contains("timed out")
                        || lower.contains("socket")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    // Thực thi truy vấn đọc trên kết nối dùng chung, tự phục hồi 1 lần nếu rớt mạng tạm thời
    private <T> T runRead(SqlAction<T> action) throws Exception {
        synchronized (dbLock) {
            for (int attempt = 1; attempt <= 2; attempt++) {
                Connection conn = getHealthyConnection();
                try {
                    return action.run(conn);
                } catch (Exception ex) {
                    if (ex instanceof IllegalArgumentException) {
                        throw ex;
                    }
                    if (attempt == 1 && isTransientConnectionError(ex)) {
                        invalidateSharedConnection();
                        continue;
                    }
                    invalidateSharedConnection();
                    throw ex;
                }
            }
            throw new IllegalStateException("Không thể kết nối SQL Server.");
        }
    }

    // Thực thi giao dịch ghi an toàn (Transaction + safeRollback + tự thử lại 1 lần nếu đứt kết nối trước commit)
    private <T> T runTransaction(SqlAction<T> action) throws Exception {
        synchronized (dbLock) {
            for (int attempt = 1; attempt <= 2; attempt++) {
                Connection conn = getHealthyConnection();
                try {
                    conn.setAutoCommit(false);
                    T result = action.run(conn);
                    conn.commit();
                    try {
                        conn.setAutoCommit(true);
                    } catch (Exception ignored) {
                    }
                    return result;
                } catch (IllegalArgumentException ex) {
                    safeRollback(conn);
                    throw ex;
                } catch (Exception ex) {
                    safeRollback(conn);
                    if (attempt == 1 && isTransientConnectionError(ex)) {
                        invalidateSharedConnection();
                        continue;
                    }
                    if (isTransientConnectionError(ex)) {
                        invalidateSharedConnection();
                        throw new IllegalStateException("Kết nối SQL Server tạm gián đoạn, vui lòng thử lại thao tác.");
                    }
                    throw ex;
                }
            }
            throw new IllegalStateException("Không thể hoàn tất giao dịch SQL Server.");
        }
    }

    // Kiểm tra kết nối SQL Server và tự động đảm bảo các bảng/cột V2 tồn tại (tương thích mượt với CSDL V1)
    public void testConnection() throws Exception {
        runTransaction(conn -> {
            ensureV2Schema(conn);
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM dbo.Users");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
            }
            return null;
        });
    }

    // Tự động bổ sung cột Email, mở rộng PasswordHash và 3 bảng V2 nếu CSDL cũ chưa có
    private void ensureV2Schema(Connection conn) throws Exception {
        String[] ddls = new String[]{
            "IF COL_LENGTH('dbo.Users', 'Email') IS NULL ALTER TABLE dbo.Users ADD Email VARCHAR(120) NULL",
            "IF EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME='Users' AND COLUMN_NAME='PasswordHash' AND CHARACTER_MAXIMUM_LENGTH < 120) "
                + "ALTER TABLE dbo.Users ALTER COLUMN PasswordHash VARCHAR(120) NOT NULL",
            "IF OBJECT_ID(N'dbo.AttendanceLogs', N'U') IS NULL CREATE TABLE dbo.AttendanceLogs ("
                + "AttendanceId INT IDENTITY(1,1) PRIMARY KEY, "
                + "RegistrationId INT NOT NULL UNIQUE REFERENCES dbo.ShiftRegistrations(RegistrationId), "
                + "CheckInAt DATETIME2(0) NOT NULL DEFAULT SYSDATETIME(), "
                + "CheckOutAt DATETIME2(0) NULL, "
                + "LateMinutes INT NOT NULL DEFAULT 0 CHECK (LateMinutes >= 0), "
                + "WorkedHours DECIMAL(5,2) NOT NULL DEFAULT 0 CHECK (WorkedHours >= 0), "
                + "Status VARCHAR(20) NOT NULL DEFAULT 'CHECKED_IN' CHECK (Status IN ('CHECKED_IN', 'COMPLETED')), "
                + "Note NVARCHAR(200) NULL)",
            "IF OBJECT_ID(N'dbo.ShiftSwapRequests', N'U') IS NULL CREATE TABLE dbo.ShiftSwapRequests ("
                + "SwapId INT IDENTITY(1,1) PRIMARY KEY, "
                + "RegistrationId INT NOT NULL REFERENCES dbo.ShiftRegistrations(RegistrationId), "
                + "RequesterUserId INT NOT NULL REFERENCES dbo.Users(UserId), "
                + "TargetUserId INT NULL REFERENCES dbo.Users(UserId), "
                + "Reason NVARCHAR(200) NOT NULL, "
                + "Status VARCHAR(20) NOT NULL DEFAULT 'OPEN' CHECK (Status IN ('OPEN', 'ACCEPTED', 'APPROVED', 'REJECTED', 'CANCELLED')), "
                + "ReviewedBy INT NULL REFERENCES dbo.Users(UserId), "
                + "CreatedAt DATETIME2(0) NOT NULL DEFAULT SYSDATETIME(), "
                + "ReviewedAt DATETIME2(0) NULL)",
            "IF OBJECT_ID(N'dbo.Notifications', N'U') IS NULL CREATE TABLE dbo.Notifications ("
                + "NotificationId INT IDENTITY(1,1) PRIMARY KEY, "
                + "UserId INT NOT NULL REFERENCES dbo.Users(UserId), "
                + "Title NVARCHAR(120) NOT NULL, "
                + "Body NVARCHAR(300) NOT NULL, "
                + "IsRead BIT NOT NULL DEFAULT 0, "
                + "CreatedAt DATETIME2(0) NOT NULL DEFAULT SYSDATETIME())",
            "UPDATE dbo.Branches SET BranchName = REPLACE(BranchName, N'Sài Gòn Brew', N'baron-coffee') WHERE BranchName LIKE N'%Sài Gòn Brew%'",
            "UPDATE dbo.Branches SET BranchName = REPLACE(BranchName, N'MalzahaCoffe', N'baron-coffee') WHERE BranchName LIKE N'%MalzahaCoffe%'",
            "UPDATE dbo.Branches SET BranchName = REPLACE(BranchName, N'BaronCoffe', N'baron-coffee') WHERE BranchName LIKE N'%BaronCoffe%'"
        };
        cachedBranches = null;
        try (Statement st = conn.createStatement()) {
            for (String ddl : ddls) {
                st.execute(ddl);
            }
        }
    }

    // Xác thực đăng nhập: hỗ trợ cả SHA-256+Salt mới và SHA-256 cũ, JOIN 3NF với Roles/Branches/Positions
    @Override
    public User authenticate(String username, String plainPassword) throws Exception {
        String sql = "SELECT u.UserId, u.Username, u.PasswordHash, u.FullName, u.Phone, u.Email, u.IsActive, "
                + "r.RoleCode, r.RoleName, u.BranchId, b.BranchName, u.PositionId, p.PositionName "
                + "FROM dbo.Users u "
                + "JOIN dbo.Roles r ON u.RoleId = r.RoleId "
                + "LEFT JOIN dbo.Branches b ON u.BranchId = b.BranchId "
                + "LEFT JOIN dbo.Positions p ON u.PositionId = p.PositionId "
                + "WHERE u.Username = ? AND u.IsActive = 1";
        return runRead(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, username.trim());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return null;
                    }
                    String storedHash = rs.getString("PasswordHash");
                    if (!DbConfig.verifyPassword(plainPassword, storedHash)) {
                        return null;
                    }
                    return mapUser(rs);
                }
            }
        });
    }

    // Tra cứu lại tài khoản đang hoạt động từ userId trong JWT (phục hồi phiên sau khi restart Server)
    @Override
    public User findActiveUserById(int userId) throws Exception {
        String sql = "SELECT u.UserId, u.Username, u.FullName, u.Phone, u.Email, u.IsActive, "
                + "r.RoleCode, r.RoleName, u.BranchId, b.BranchName, u.PositionId, p.PositionName "
                + "FROM dbo.Users u "
                + "JOIN dbo.Roles r ON u.RoleId = r.RoleId "
                + "LEFT JOIN dbo.Branches b ON u.BranchId = b.BranchId "
                + "LEFT JOIN dbo.Positions p ON u.PositionId = p.PositionId "
                + "WHERE u.UserId = ? AND u.IsActive = 1";
        return runRead(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? mapUser(rs) : null;
                }
            }
        });
    }

    // Chuyển 1 dòng ResultSet SQL thành đối tượng User
    private static User mapUser(ResultSet rs) throws SQLException {
        Integer branchId = rs.getObject("BranchId") == null ? null : rs.getInt("BranchId");
        Integer posId = rs.getObject("PositionId") == null ? null : rs.getInt("PositionId");
        User u = new User(
                rs.getInt("UserId"), rs.getString("Username"), rs.getString("FullName"),
                rs.getString("Phone"), rs.getString("RoleCode"), rs.getString("RoleName"),
                branchId, rs.getString("BranchName"), posId, rs.getString("PositionName")
        );
        u.email = rs.getString("Email");
        u.active = rs.getBoolean("IsActive");
        return u;
    }

    // Tải 1 lần rồi giữ cache danh mục tĩnh Branches & Positions để giảm query thừa mỗi lần đồng bộ
    private List<OptionItem> loadBranchesCached(Connection conn) throws Exception {
        List<OptionItem> existing = cachedBranches;
        if (existing != null) {
            return new ArrayList<>(existing);
        }
        List<OptionItem> loaded = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT BranchId, BranchName FROM dbo.Branches ORDER BY BranchId");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                loaded.add(new OptionItem(rs.getInt(1), rs.getString(2)));
            }
        }
        cachedBranches = List.copyOf(loaded);
        return loaded;
    }

    // Tải danh mục vị trí làm việc 1 lần rồi giữ cache trên RAM
    private List<OptionItem> loadPositionsCached(Connection conn) throws Exception {
        List<OptionItem> existing = cachedPositions;
        if (existing != null) {
            return new ArrayList<>(existing);
        }
        List<OptionItem> loaded = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT PositionId, PositionName FROM dbo.Positions ORDER BY PositionId");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                loaded.add(new OptionItem(rs.getInt(1), rs.getString(2)));
            }
        }
        cachedPositions = List.copyOf(loaded);
        return loaded;
    }

    // Tải toàn bộ dữ liệu Dashboard cho 1 người dùng (hỗ trợ phân trang lịch sử)
    @Override
    public DashboardData loadDashboardData(User requester, int onlineClients) throws Exception {
        return loadDashboardData(requester, onlineClients, 1, 30);
    }

    // Tải gói dữ liệu tổng hợp Dashboard theo quyền người dùng và phân trang
    @Override
    public DashboardData loadDashboardData(User requester, int onlineClients, int page, int pageSize) throws Exception {
        DashboardData d = loadDashboardDataInternal(requester, onlineClients, false);
        applyV2ListsAndPagination(requester, d, page, pageSize);
        return d;
    }

    // Nạp thêm dữ liệu V2 (chấm công, đổi ca, nhân sự, thông báo) và phân trang Audit Log
    private void applyV2ListsAndPagination(User requester, DashboardData d, int page, int pageSize) throws Exception {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(5, Math.min(100, pageSize));
        d.historyPage = safePage;
        d.historyPageSize = safeSize;
        d.deltaScope = "FULL";
        boolean isStaffOnly = "NHAN_VIEN".equals(requester.roleCode);
        boolean isManagerBranchOnly = "QUAN_LY".equals(requester.roleCode) && requester.branchId != null;

        runRead(conn -> {
            // 1. Phân trang lịch sử từ SQL Server (OFFSET / FETCH NEXT)
            String histWhere = isManagerBranchOnly ? "WHERE s.BranchId = ? "
                    : (isStaffOnly ? "WHERE (h.ActorUserId = ? OR r.UserId = ?) " : "");
            String countSql = "SELECT COUNT(*) FROM dbo.ShiftHistory h "
                    + "JOIN dbo.Shifts s ON h.ShiftId = s.ShiftId "
                    + "LEFT JOIN dbo.ShiftRegistrations r ON h.RegistrationId = r.RegistrationId " + histWhere;
            try (PreparedStatement ps = conn.prepareStatement(countSql)) {
                if (isManagerBranchOnly) ps.setInt(1, requester.branchId);
                else if (isStaffOnly) { ps.setInt(1, requester.userId); ps.setInt(2, requester.userId); }
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) d.historyTotal = rs.getInt(1);
                }
            }
            d.history.clear();
            String pageSql = "SELECT h.HistoryId, h.ShiftId, s.ShiftName, u.FullName AS ActorName, "
                    + "h.ActionType, h.OldStatus, h.NewStatus, h.Detail, h.CreatedAt "
                    + "FROM dbo.ShiftHistory h "
                    + "JOIN dbo.Shifts s ON h.ShiftId = s.ShiftId "
                    + "JOIN dbo.Users u ON h.ActorUserId = u.UserId "
                    + "LEFT JOIN dbo.ShiftRegistrations r ON h.RegistrationId = r.RegistrationId "
                    + histWhere + "ORDER BY h.HistoryId DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY";
            try (PreparedStatement ps = conn.prepareStatement(pageSql)) {
                int idx = 1;
                if (isManagerBranchOnly) ps.setInt(idx++, requester.branchId);
                else if (isStaffOnly) { ps.setInt(idx++, requester.userId); ps.setInt(idx++, requester.userId); }
                ps.setInt(idx++, (safePage - 1) * safeSize);
                ps.setInt(idx, safeSize);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) d.history.add(mapHistory(rs));
                }
            }

            // 2. Bảng chấm công
            String attSql = "SELECT a.AttendanceId, a.RegistrationId, r.ShiftId, s.BranchId AS ShiftBranchId, "
                    + "s.ShiftName, b.BranchName, p.PositionName, p.HourlyRate, s.ShiftDate, s.StartTime, s.EndTime, "
                    + "r.UserId, u.FullName, a.CheckInAt, a.CheckOutAt, a.LateMinutes, a.WorkedHours, a.Status, a.Note "
                    + "FROM dbo.AttendanceLogs a "
                    + "JOIN dbo.ShiftRegistrations r ON a.RegistrationId = r.RegistrationId "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                    + "JOIN dbo.Branches b ON s.BranchId = b.BranchId "
                    + "JOIN dbo.Positions p ON s.PositionId = p.PositionId "
                    + "JOIN dbo.Users u ON r.UserId = u.UserId "
                    + "ORDER BY a.AttendanceId DESC";
            try (PreparedStatement ps = conn.prepareStatement(attSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int uid = rs.getInt("UserId");
                    int bid = rs.getInt("ShiftBranchId");
                    if (isStaffOnly && uid != requester.userId) continue;
                    if (isManagerBranchOnly && bid != requester.branchId) continue;
                    AttendanceRecord a = new AttendanceRecord();
                    a.attendanceId = rs.getInt("AttendanceId");
                    a.registrationId = rs.getInt("RegistrationId");
                    a.shiftId = rs.getInt("ShiftId");
                    a.shiftName = rs.getString("ShiftName");
                    a.branchName = rs.getString("BranchName");
                    a.positionName = rs.getString("PositionName");
                    a.shiftDate = rs.getDate("ShiftDate").toString();
                    a.startTime = rs.getTime("StartTime").toString().substring(0, 5);
                    a.endTime = rs.getTime("EndTime").toString().substring(0, 5);
                    a.userId = uid;
                    a.fullName = rs.getString("FullName");
                    a.checkInAt = rs.getString("CheckInAt");
                    a.checkOutAt = rs.getString("CheckOutAt");
                    a.lateMinutes = rs.getInt("LateMinutes");
                    a.workedHours = rs.getDouble("WorkedHours");
                    a.hourlyRate = rs.getDouble("HourlyRate");
                    a.estimatedPay = Math.round(a.workedHours * a.hourlyRate);
                    a.status = rs.getString("Status");
                    a.note = rs.getString("Note");
                    d.attendances.add(a);
                    if ("CHECKED_IN".equals(a.status)) d.activeCheckIns++;
                }
            }

            // 3. Yêu cầu đổi ca / nhượng ca
            String swapSql = "SELECT sw.SwapId, sw.RegistrationId, r.ShiftId, s.BranchId AS ShiftBranchId, "
                    + "s.ShiftName, b.BranchName, p.PositionName, s.ShiftDate, s.StartTime, s.EndTime, "
                    + "sw.RequesterUserId, reqU.FullName AS RequesterName, sw.TargetUserId, tgtU.FullName AS TargetName, "
                    + "sw.Reason, sw.Status, revU.FullName AS ReviewedByName, sw.CreatedAt "
                    + "FROM dbo.ShiftSwapRequests sw "
                    + "JOIN dbo.ShiftRegistrations r ON sw.RegistrationId = r.RegistrationId "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                    + "JOIN dbo.Branches b ON s.BranchId = b.BranchId "
                    + "JOIN dbo.Positions p ON s.PositionId = p.PositionId "
                    + "JOIN dbo.Users reqU ON sw.RequesterUserId = reqU.UserId "
                    + "LEFT JOIN dbo.Users tgtU ON sw.TargetUserId = tgtU.UserId "
                    + "LEFT JOIN dbo.Users revU ON sw.ReviewedBy = revU.UserId "
                    + "ORDER BY sw.SwapId DESC";
            try (PreparedStatement ps = conn.prepareStatement(swapSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int bid = rs.getInt("ShiftBranchId");
                    int reqUid = rs.getInt("RequesterUserId");
                    Integer tgtUid = rs.getObject("TargetUserId") == null ? null : rs.getInt("TargetUserId");
                    if (isManagerBranchOnly && bid != requester.branchId) continue;
                    if (isStaffOnly && !Objects.equals(bid, requester.branchId)
                            && reqUid != requester.userId && !Objects.equals(tgtUid, requester.userId)) continue;
                    ShiftSwap sw = new ShiftSwap();
                    sw.swapId = rs.getInt("SwapId");
                    sw.registrationId = rs.getInt("RegistrationId");
                    sw.shiftId = rs.getInt("ShiftId");
                    sw.shiftName = rs.getString("ShiftName");
                    sw.branchName = rs.getString("BranchName");
                    sw.positionName = rs.getString("PositionName");
                    sw.shiftDate = rs.getDate("ShiftDate").toString();
                    sw.startTime = rs.getTime("StartTime").toString().substring(0, 5);
                    sw.endTime = rs.getTime("EndTime").toString().substring(0, 5);
                    sw.requesterUserId = reqUid;
                    sw.requesterName = rs.getString("RequesterName");
                    sw.targetUserId = tgtUid;
                    sw.targetName = rs.getString("TargetName");
                    sw.reason = rs.getString("Reason");
                    sw.status = rs.getString("Status");
                    sw.reviewedByName = rs.getString("ReviewedByName");
                    sw.createdAt = rs.getString("CreatedAt");
                    d.swaps.add(sw);
                    if ("OPEN".equals(sw.status) || "ACCEPTED".equals(sw.status)) d.openSwaps++;
                }
            }

            // 4. Danh sách nhân sự theo quyền
            String userSql = "SELECT u.UserId, u.Username, u.FullName, u.Phone, u.Email, u.IsActive, "
                    + "r.RoleCode, r.RoleName, u.BranchId, b.BranchName, u.PositionId, p.PositionName "
                    + "FROM dbo.Users u "
                    + "JOIN dbo.Roles r ON u.RoleId = r.RoleId "
                    + "LEFT JOIN dbo.Branches b ON u.BranchId = b.BranchId "
                    + "LEFT JOIN dbo.Positions p ON u.PositionId = p.PositionId "
                    + "ORDER BY u.UserId";
            try (PreparedStatement ps = conn.prepareStatement(userSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    User u = mapUser(rs);
                    if (isManagerBranchOnly && u.branchId != null && !Objects.equals(u.branchId, requester.branchId)) continue;
                    if (isStaffOnly && (!"NHAN_VIEN".equals(u.roleCode) || !Objects.equals(u.branchId, requester.branchId))) continue;
                    if (isStaffOnly && u.userId != requester.userId) {
                        // Ẩn SĐT & Email của đồng nghiệp đối với tài khoản Nhân viên (giảm lộ thông tin cá nhân)
                        u.phone = "";
                        u.email = "";
                    }
                    d.users.add(u);
                }
            }

            // 5. Thông báo chưa đọc & gần nhất của người dùng hiện tại
            String notifSql = "SELECT TOP 30 NotificationId, UserId, Title, Body, IsRead, CreatedAt "
                    + "FROM dbo.Notifications WHERE UserId = ? ORDER BY NotificationId DESC";
            try (PreparedStatement ps = conn.prepareStatement(notifSql)) {
                ps.setInt(1, requester.userId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        NotificationItem n = new NotificationItem();
                        n.notificationId = rs.getInt("NotificationId");
                        n.userId = rs.getInt("UserId");
                        n.title = rs.getString("Title");
                        n.body = rs.getString("Body");
                        n.read = rs.getBoolean("IsRead");
                        n.createdAt = rs.getString("CreatedAt");
                        d.notifications.add(n);
                        if (!n.read) d.unreadNotifications++;
                    }
                }
            }
            return null;
        });
    }

    // Tải snapshot tổng hợp 1 lần từ SQL Server rồi lọc trên RAM theo từng User khi Broadcast (giảm N lần gọi DB)
    @Override
    public Map<Integer, DashboardData> loadDashboardsForUsers(Collection<User> users, int onlineClients) throws Exception {
        Map<Integer, DashboardData> result = new HashMap<>();
        if (users == null || users.isEmpty()) {
            return result;
        }
        List<User> distinctUsers = new ArrayList<>();
        Set<Integer> seenIds = new HashSet<>();
        for (User u : users) {
            if (u != null && seenIds.add(u.userId)) {
                distinctUsers.add(u);
            }
        }
        if (distinctUsers.isEmpty()) {
            return result;
        }

        SnapshotData snapshot = runRead(conn -> {
            SnapshotData snap = new SnapshotData();
            snap.branches = loadBranchesCached(conn);
            snap.positions = loadPositionsCached(conn);
            snap.shifts = queryAllShifts(conn);

            String regSql = "SELECT r.RegistrationId, r.ShiftId, s.BranchId AS ShiftBranchId, s.ShiftName, b.BranchName, p.PositionName, "
                    + "s.ShiftDate, s.StartTime, s.EndTime, r.UserId, u.FullName, r.Status, r.Note, r.RegisteredAt, "
                    + "rev.FullName AS ReviewedByName "
                    + "FROM dbo.ShiftRegistrations r "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                    + "JOIN dbo.Branches b ON s.BranchId = b.BranchId "
                    + "JOIN dbo.Positions p ON s.PositionId = p.PositionId "
                    + "JOIN dbo.Users u ON r.UserId = u.UserId "
                    + "LEFT JOIN dbo.Users rev ON r.ReviewedBy = rev.UserId "
                    + "ORDER BY r.RegisteredAt DESC, r.RegistrationId DESC";
            try (PreparedStatement ps = conn.prepareStatement(regSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Registration reg = mapRegistration(rs);
                    snap.registrations.add(new RegRow(reg, rs.getInt("ShiftBranchId")));
                }
            }

            String histSql = "SELECT TOP 300 h.HistoryId, h.ShiftId, s.BranchId AS ShiftBranchId, s.ShiftName, "
                    + "h.ActorUserId, u.FullName AS ActorName, r.UserId AS RegUserId, "
                    + "h.ActionType, h.OldStatus, h.NewStatus, h.Detail, h.CreatedAt "
                    + "FROM dbo.ShiftHistory h "
                    + "JOIN dbo.Shifts s ON h.ShiftId = s.ShiftId "
                    + "JOIN dbo.Users u ON h.ActorUserId = u.UserId "
                    + "LEFT JOIN dbo.ShiftRegistrations r ON h.RegistrationId = r.RegistrationId "
                    + "ORDER BY h.HistoryId DESC";
            try (PreparedStatement ps = conn.prepareStatement(histSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    HistoryLog log = mapHistory(rs);
                    Integer regUserId = rs.getObject("RegUserId") == null ? null : rs.getInt("RegUserId");
                    snap.history.add(new HistRow(log, rs.getInt("ShiftBranchId"), rs.getInt("ActorUserId"), regUserId));
                }
            }

            snap.workloads = loadWorkloads(conn, null, null);
            return snap;
        });

        for (User u : distinctUsers) {
            DashboardData d = buildScopedDashboard(u, onlineClients, snapshot);
            applyV2ListsAndPagination(u, d, 1, 30);
            result.put(u.userId, d);
        }
        return result;
    }

    // Lọc dữ liệu snapshot trên RAM đúng theo vai trò (Nhân viên / Quản lý CN / Lãnh đạo)
    private DashboardData buildScopedDashboard(User requester, int onlineClients, SnapshotData snap) {
        DashboardData data = new DashboardData();
        data.onlineClients = onlineClients;
        data.branches.addAll(snap.branches);
        data.positions.addAll(snap.positions);
        data.shifts.addAll(snap.shifts);

        boolean isStaffOnly = "NHAN_VIEN".equals(requester.roleCode);
        boolean isManagerBranchOnly = "QUAN_LY".equals(requester.roleCode) && requester.branchId != null;

        int totalSlots = 0;
        int totalFilled = 0;
        int scopedShifts = 0;
        for (Shift s : snap.shifts) {
            if (!isManagerBranchOnly || s.branchId == requester.branchId) {
                scopedShifts++;
                totalSlots += s.maxSlots;
                totalFilled += s.approvedCount;
                if ("OPEN".equals(s.status)) {
                    data.openShifts++;
                }
            }
        }
        data.totalShifts = scopedShifts;
        data.fillRatePercent = totalSlots == 0 ? 0.0 : Math.round((totalFilled * 1000.0) / totalSlots) / 10.0;

        for (RegRow rr : snap.registrations) {
            if (isStaffOnly && rr.reg.userId != requester.userId) continue;
            if (isManagerBranchOnly && rr.shiftBranchId != requester.branchId) continue;
            data.registrations.add(rr.reg);
            if ("PENDING".equals(rr.reg.status)) {
                data.pendingRegistrations++;
            }
        }
        data.totalRegistrations = data.registrations.size();

        for (HistRow hr : snap.history) {
            if (data.history.size() >= 50) break;
            if (isManagerBranchOnly && hr.shiftBranchId != requester.branchId) continue;
            if (isStaffOnly && hr.actorUserId != requester.userId
                    && (hr.regUserId == null || hr.regUserId != requester.userId)) {
                continue;
            }
            data.history.add(hr.log);
        }

        for (StaffWorkload w : snap.workloads) {
            if (isManagerBranchOnly && !Objects.equals(w.branchId, requester.branchId)) continue;
            if (isStaffOnly && w.userId != requester.userId) continue;
            data.workloads.add(w);
        }
        return data;
    }

    // Truy vấn dữ liệu ca trực, đăng ký, lịch sử và khối lượng giờ làm theo phạm vi quyền
    private DashboardData loadDashboardDataInternal(User requester, int onlineClients, boolean includeAllRegs) throws Exception {
        return runRead(conn -> {
            DashboardData data = new DashboardData();
            data.onlineClients = onlineClients;
            data.branches = loadBranchesCached(conn);
            data.positions = loadPositionsCached(conn);
            data.shifts = queryAllShifts(conn);

            boolean isStaffOnly = !includeAllRegs && "NHAN_VIEN".equals(requester.roleCode);
            boolean isManagerBranchOnly = !includeAllRegs && "QUAN_LY".equals(requester.roleCode) && requester.branchId != null;

            int totalSlots = 0;
            int totalFilled = 0;
            int scopedShifts = 0;
            for (Shift s : data.shifts) {
                if (!isManagerBranchOnly || s.branchId == requester.branchId) {
                    scopedShifts++;
                    totalSlots += s.maxSlots;
                    totalFilled += s.approvedCount;
                    if ("OPEN".equals(s.status)) {
                        data.openShifts++;
                    }
                }
            }
            data.totalShifts = scopedShifts;
            data.fillRatePercent = totalSlots == 0 ? 0.0 : Math.round((totalFilled * 1000.0) / totalSlots) / 10.0;

            String regWhere = isStaffOnly ? "WHERE r.UserId = ? "
                    : (isManagerBranchOnly ? "WHERE s.BranchId = ? " : "");
            String regSql = "SELECT r.RegistrationId, r.ShiftId, s.ShiftName, b.BranchName, p.PositionName, "
                    + "s.ShiftDate, s.StartTime, s.EndTime, r.UserId, u.FullName, r.Status, r.Note, r.RegisteredAt, "
                    + "rev.FullName AS ReviewedByName "
                    + "FROM dbo.ShiftRegistrations r "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                    + "JOIN dbo.Branches b ON s.BranchId = b.BranchId "
                    + "JOIN dbo.Positions p ON s.PositionId = p.PositionId "
                    + "JOIN dbo.Users u ON r.UserId = u.UserId "
                    + "LEFT JOIN dbo.Users rev ON r.ReviewedBy = rev.UserId "
                    + regWhere
                    + "ORDER BY r.RegisteredAt DESC, r.RegistrationId DESC";
            try (PreparedStatement ps = conn.prepareStatement(regSql)) {
                if (isStaffOnly) {
                    ps.setInt(1, requester.userId);
                } else if (isManagerBranchOnly) {
                    ps.setInt(1, requester.branchId);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Registration reg = mapRegistration(rs);
                        data.registrations.add(reg);
                        if ("PENDING".equals(reg.status)) {
                            data.pendingRegistrations++;
                        }
                    }
                }
            }
            data.totalRegistrations = data.registrations.size();

            String histWhere = isManagerBranchOnly ? "WHERE s.BranchId = ? "
                    : (isStaffOnly ? "WHERE (h.ActorUserId = ? OR r.UserId = ?) " : "");
            String histSql = "SELECT TOP 50 h.HistoryId, h.ShiftId, s.ShiftName, u.FullName AS ActorName, "
                    + "h.ActionType, h.OldStatus, h.NewStatus, h.Detail, h.CreatedAt "
                    + "FROM dbo.ShiftHistory h "
                    + "JOIN dbo.Shifts s ON h.ShiftId = s.ShiftId "
                    + "JOIN dbo.Users u ON h.ActorUserId = u.UserId "
                    + "LEFT JOIN dbo.ShiftRegistrations r ON h.RegistrationId = r.RegistrationId "
                    + histWhere
                    + "ORDER BY h.HistoryId DESC";
            try (PreparedStatement ps = conn.prepareStatement(histSql)) {
                if (isManagerBranchOnly) {
                    ps.setInt(1, requester.branchId);
                } else if (isStaffOnly) {
                    ps.setInt(1, requester.userId);
                    ps.setInt(2, requester.userId);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        data.history.add(mapHistory(rs));
                    }
                }
            }

            Integer wlBranchFilter = isManagerBranchOnly ? requester.branchId : null;
            Integer wlUserFilter = isStaffOnly ? requester.userId : null;
            data.workloads = loadWorkloads(conn, wlBranchFilter, wlUserFilter);
            return data;
        });
    }

    // Lấy toàn bộ ca trực kèm số người đã duyệt và đang chờ duyệt
    private List<Shift> queryAllShifts(Connection conn) throws Exception {
        List<Shift> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(SHIFT_SELECT_SQL); ResultSet rs = ps.executeQuery()) {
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
                list.add(s);
            }
        }
        return list;
    }

    // Chuyển 1 dòng ResultSet SQL thành đối tượng Registration
    private static Registration mapRegistration(ResultSet rs) throws SQLException {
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
        return reg;
    }

    // Chuyển 1 dòng ResultSet SQL thành đối tượng HistoryLog
    private static HistoryLog mapHistory(ResultSet rs) throws SQLException {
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
        return log;
    }

    // Tổng hợp số ca và tổng giờ làm của từng nhân viên để phát hiện quá tải hoặc thiếu ca
    private List<StaffWorkload> loadWorkloads(Connection conn, Integer branchFilter, Integer userFilter) throws Exception {
        StringBuilder where = new StringBuilder("WHERE rl.RoleCode = 'NHAN_VIEN' AND u.IsActive = 1 ");
        if (branchFilter != null) {
            where.append("AND u.BranchId = ? ");
        }
        if (userFilter != null) {
            where.append("AND u.UserId = ? ");
        }
        String sql = "SELECT u.UserId, u.FullName, u.BranchId, ISNULL(b.BranchName, N'Toàn chuỗi') AS BranchName, "
                + "u.PositionId, ISNULL(p.PositionName, N'-') AS PositionName, "
                + "SUM(CASE WHEN r.Status = 'APPROVED' THEN 1 ELSE 0 END) AS ApprovedShifts, "
                + "SUM(CASE WHEN r.Status = 'PENDING'  THEN 1 ELSE 0 END) AS PendingShifts, "
                + "ISNULL(SUM(CASE WHEN r.Status = 'APPROVED' THEN DATEDIFF(MINUTE, s.StartTime, s.EndTime) / 60.0 ELSE 0 END), 0) AS TotalHours "
                + "FROM dbo.Users u "
                + "JOIN dbo.Roles rl ON u.RoleId = rl.RoleId "
                + "LEFT JOIN dbo.Branches b ON u.BranchId = b.BranchId "
                + "LEFT JOIN dbo.Positions p ON u.PositionId = p.PositionId "
                + "LEFT JOIN dbo.ShiftRegistrations r ON u.UserId = r.UserId "
                + "LEFT JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                + where
                + "GROUP BY u.UserId, u.FullName, u.BranchId, b.BranchName, u.PositionId, p.PositionName "
                + "ORDER BY ApprovedShifts ASC, u.UserId ASC";
        List<StaffWorkload> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            int idx = 1;
            if (branchFilter != null) ps.setInt(idx++, branchFilter);
            if (userFilter != null) ps.setInt(idx, userFilter);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    StaffWorkload w = new StaffWorkload();
                    w.userId = rs.getInt("UserId");
                    w.fullName = rs.getString("FullName");
                    w.branchId = rs.getObject("BranchId") == null ? null : rs.getInt("BranchId");
                    w.branchName = rs.getString("BranchName");
                    w.positionId = rs.getObject("PositionId") == null ? null : rs.getInt("PositionId");
                    w.positionName = rs.getString("PositionName");
                    w.approvedShifts = rs.getInt("ApprovedShifts");
                    w.pendingShifts = rs.getInt("PendingShifts");
                    w.totalHours = Math.round(rs.getDouble("TotalHours") * 10.0) / 10.0;
                    w.balanceStatus = w.approvedShifts == 0 ? "Thiếu ca" : (w.approvedShifts >= 4 ? "Cao tải" : "Cân bằng");
                    list.add(w);
                }
            }
        }
        return list;
    }

    // Kiểm tra định dạng ngày yyyy-MM-dd và khung giờ HH:mm với thông báo tiếng Việt thân thiện
    public static Date parseShiftDateStrict(String shiftDate) {
        if (shiftDate == null || shiftDate.trim().isEmpty()) {
            throw new IllegalArgumentException("Ngày trực không được để trống (định dạng yyyy-MM-dd).");
        }
        try {
            return Date.valueOf(shiftDate.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Định dạng ngày trực không hợp lệ (cần yyyy-MM-dd, ví dụ: 2026-12-28).");
        }
    }

    public static Time parseShiftTimeStrict(String timeText, String fieldLabel) {
        if (timeText == null || timeText.trim().isEmpty()) {
            throw new IllegalArgumentException(fieldLabel + " không được để trống (định dạng HH:mm).");
        }
        try {
            return Time.valueOf(DbConfig.parseTime(timeText));
        } catch (Exception ex) {
            throw new IllegalArgumentException(fieldLabel + " không hợp lệ (cần HH:mm, ví dụ: 07:00).");
        }
    }

    // Kiểm tra phân quyền RBAC: chặn Nhân viên và khóa phạm vi Quản lý chỉ thao tác trong chi nhánh phụ trách
    public static void requireManageBranchPermission(User actor, Integer targetBranchId, String actionLabel) {
        if ("NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Nhân viên không có quyền " + actionLabel + ".");
        }
        if ("QUAN_LY".equals(actor.roleCode)) {
            if (actor.branchId == null || targetBranchId == null || !actor.branchId.equals(targetBranchId)) {
                String myBranch = actor.branchName == null ? "chi nhánh phụ trách" : actor.branchName;
                throw new IllegalArgumentException("Quản lý chỉ được " + actionLabel + " thuộc " + myBranch + ".");
            }
        }
    }

    // Quản lý / Lãnh đạo tạo ca trực mới và tự động ghi vết lịch sử vào bảng ShiftHistory
    @Override
    public String createShift(User actor, int branchId, int positionId, String shiftDate,
                              String shiftName, String startTime, String endTime, int maxSlots) throws Exception {
        requireManageBranchPermission(actor, branchId, "tạo ca trực");
        if (shiftName == null || shiftName.trim().isEmpty()) {
            throw new IllegalArgumentException("Tên ca trực không được để trống.");
        }
        if (maxSlots <= 0) {
            throw new IllegalArgumentException("Số lượng nhân sự tối đa phải > 0.");
        }
        Date parsedDate = parseShiftDateStrict(shiftDate);
        Time parsedStart = parseShiftTimeStrict(startTime, "Giờ bắt đầu");
        Time parsedEnd = parseShiftTimeStrict(endTime, "Giờ kết thúc");
        if (!parsedEnd.toLocalTime().isAfter(parsedStart.toLocalTime())) {
            throw new IllegalArgumentException("Giờ kết thúc phải lớn hơn giờ bắt đầu.");
        }
        DbConfig.validateNotPastShift(parsedDate.toLocalDate(), parsedEnd.toLocalTime());

        return runTransaction(conn -> {
            String sql = "INSERT INTO dbo.Shifts (BranchId, PositionId, ShiftDate, ShiftName, StartTime, EndTime, MaxSlots, Status, CreatedBy) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN', ?)";
            int newShiftId;
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, branchId);
                ps.setInt(2, positionId);
                ps.setDate(3, parsedDate);
                ps.setString(4, shiftName.trim());
                ps.setTime(5, parsedStart);
                ps.setTime(6, parsedEnd);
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
            return detail;
        });
    }

    // Chỉnh sửa thông tin ca trực (khóa phạm vi chi nhánh cho Quản lý, kiểm tra định mức slot & không gây trùng giờ nhân viên)
    @Override
    public String updateShift(User actor, int shiftId, int branchId, int positionId, String shiftDate,
                              String shiftName, String startTime, String endTime, int maxSlots) throws Exception {
        if (shiftName == null || shiftName.trim().isEmpty()) {
            throw new IllegalArgumentException("Tên ca trực không được để trống.");
        }
        if (maxSlots <= 0) {
            throw new IllegalArgumentException("Số lượng nhân sự tối đa phải > 0.");
        }
        requireManageBranchPermission(actor, branchId, "sửa ca trực");

        Date newDate = parseShiftDateStrict(shiftDate);
        Time newStart = parseShiftTimeStrict(startTime, "Giờ bắt đầu");
        Time newEnd = parseShiftTimeStrict(endTime, "Giờ kết thúc");
        if (!newEnd.toLocalTime().isAfter(newStart.toLocalTime())) {
            throw new IllegalArgumentException("Giờ kết thúc phải lớn hơn giờ bắt đầu.");
        }
        DbConfig.validateNotPastShift(newDate.toLocalDate(), newEnd.toLocalTime());

        return runTransaction(conn -> {
            int currentBranchId;
            String oldStatus;
            try (PreparedStatement ps = conn.prepareStatement("SELECT BranchId, Status FROM dbo.Shifts WITH (UPDLOCK) WHERE ShiftId = ?")) {
                ps.setInt(1, shiftId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalArgumentException("Không tìm thấy ca trực #" + shiftId);
                    }
                    currentBranchId = rs.getInt("BranchId");
                    oldStatus = rs.getString("Status");
                }
            }
            requireManageBranchPermission(actor, currentBranchId, "sửa ca trực");

            int approvedNow;
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM dbo.ShiftRegistrations WHERE ShiftId = ? AND Status = 'APPROVED'")) {
                ps.setInt(1, shiftId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    approvedNow = rs.getInt(1);
                }
            }
            if (maxSlots < approvedNow) {
                throw new IllegalArgumentException("Số nhân sự tối đa (" + maxSlots + ") không được nhỏ hơn số người đã duyệt (" + approvedNow + ").");
            }

            String qConflict = "SELECT TOP 1 u.FullName, s2.ShiftName, s2.StartTime, s2.EndTime "
                    + "FROM dbo.ShiftRegistrations r1 "
                    + "JOIN dbo.Users u ON r1.UserId = u.UserId "
                    + "JOIN dbo.ShiftRegistrations r2 ON r2.UserId = r1.UserId AND r2.ShiftId <> r1.ShiftId "
                    + "JOIN dbo.Shifts s2 ON r2.ShiftId = s2.ShiftId "
                    + "WHERE r1.ShiftId = ? AND r1.Status IN ('PENDING', 'APPROVED') "
                    + "AND r2.Status IN ('PENDING', 'APPROVED') "
                    + "AND s2.ShiftDate = ? AND s2.StartTime < CAST(? AS TIME(0)) AND CAST(? AS TIME(0)) < s2.EndTime";
            try (PreparedStatement ps = conn.prepareStatement(qConflict)) {
                ps.setInt(1, shiftId);
                ps.setDate(2, newDate);
                ps.setTime(3, newEnd);
                ps.setTime(4, newStart);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        throw new IllegalArgumentException("Không thể đổi giờ vì nhân viên " + rs.getString("FullName")
                                + " bị trùng với ca [" + rs.getString("ShiftName") + "] ("
                                + rs.getTime("StartTime").toString().substring(0, 5) + "-"
                                + rs.getTime("EndTime").toString().substring(0, 5) + ").");
                    }
                }
            }

            String upd = "UPDATE dbo.Shifts SET BranchId = ?, PositionId = ?, ShiftDate = ?, ShiftName = ?, "
                    + "StartTime = ?, EndTime = ?, MaxSlots = ? WHERE ShiftId = ?";
            try (PreparedStatement ps = conn.prepareStatement(upd)) {
                ps.setInt(1, branchId);
                ps.setInt(2, positionId);
                ps.setDate(3, newDate);
                ps.setString(4, shiftName.trim());
                ps.setTime(5, newStart);
                ps.setTime(6, newEnd);
                ps.setInt(7, maxSlots);
                ps.setInt(8, shiftId);
                ps.executeUpdate();
            }

            refreshShiftOpenOrFull(conn, shiftId);
            String newStatus = oldStatus;
            try (PreparedStatement ps = conn.prepareStatement("SELECT Status FROM dbo.Shifts WHERE ShiftId = ?")) {
                ps.setInt(1, shiftId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) newStatus = rs.getString("Status");
                }
            }
            String detail = actor.fullName + " cập nhật ca #" + shiftId + ": " + shiftName.trim()
                    + " (" + shiftDate.trim() + " " + startTime.trim() + "-" + endTime.trim() + ", " + maxSlots + " slot)";
            insertHistory(conn, shiftId, null, actor.userId, "EDIT_SHIFT", oldStatus, newStatus, detail);
            return detail;
        });
    }

    // Chuyển mã trạng thái CSDL sang tiếng Việt dễ đọc cho thông báo người dùng
    public static String formatStatusVi(String status) {
        if (status == null) return "";
        return switch (status) {
            case "OPEN" -> "Đang mở";
            case "FULL" -> "Đã đủ người";
            case "CLOSED" -> "Đã đóng";
            case "PENDING" -> "Chờ duyệt";
            case "APPROVED" -> "Đã duyệt";
            case "REJECTED" -> "Từ chối";
            case "CANCELLED" -> "Đã hủy";
            default -> status;
        };
    }

    // Đóng hoặc mở lại ca trực (dành cho Quản lý đúng chi nhánh / Lãnh đạo toàn chuỗi)
    @Override
    public String updateShiftStatus(User actor, int shiftId, String newStatus) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Bạn không có quyền đổi trạng thái ca.");
        }
        if (!"OPEN".equals(newStatus) && !"CLOSED".equals(newStatus)) {
            throw new IllegalArgumentException("Trạng thái ca chỉ chấp nhận Đang mở hoặc Đã đóng.");
        }
        return runTransaction(conn -> {
            int branchId;
            String oldStatus;
            String shiftName;
            try (PreparedStatement ps = conn.prepareStatement("SELECT BranchId, Status, ShiftName FROM dbo.Shifts WITH (UPDLOCK) WHERE ShiftId = ?")) {
                ps.setInt(1, shiftId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalArgumentException("Không tìm thấy ca trực #" + shiftId);
                    }
                    branchId = rs.getInt("BranchId");
                    oldStatus = rs.getString("Status");
                    shiftName = rs.getString("ShiftName");
                }
            }
            requireManageBranchPermission(actor, branchId, "đổi trạng thái ca");
            try (PreparedStatement ps = conn.prepareStatement("UPDATE dbo.Shifts SET Status = ? WHERE ShiftId = ?")) {
                ps.setString(1, newStatus);
                ps.setInt(2, shiftId);
                ps.executeUpdate();
            }
            if ("OPEN".equals(newStatus)) {
                refreshShiftOpenOrFull(conn, shiftId);
            }
            String finalStatus = newStatus;
            try (PreparedStatement ps = conn.prepareStatement("SELECT Status FROM dbo.Shifts WHERE ShiftId = ?")) {
                ps.setInt(1, shiftId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) finalStatus = rs.getString("Status");
                }
            }
            String detail = actor.fullName + " đổi trạng thái ca [" + shiftName + "]: " + formatStatusVi(oldStatus) + " -> " + formatStatusVi(finalStatus);
            insertHistory(conn, shiftId, null, actor.userId, "UPDATE_SHIFT", oldStatus, finalStatus, detail);
            return detail;
        });
    }

    // Đăng ký ca trực realtime (chỉ dành cho NHAN_VIEN để tránh Quản lý vừa tự đăng ký vừa tự duyệt)
    @Override
    public String registerShift(User actor, int shiftId, String note) throws Exception {
        if (!"NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Chỉ tài khoản Nhân viên mới được đăng ký ca trực (Quản lý/Lãnh đạo chỉ điều phối & giám sát).");
        }
        return runTransaction(conn -> {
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
                throw new IllegalArgumentException("Ca [" + shiftName + "] đang ở trạng thái " + formatStatusVi(status) + ", không thể đăng ký.");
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
                    + "AND s.StartTime < CAST(? AS TIME(0)) AND CAST(? AS TIME(0)) < s.EndTime";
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
            return detail;
        });
    }

    // Hủy đăng ký ca trực (nhân viên tự hủy, quản lý hủy trong chi nhánh mình hoặc lãnh đạo hủy toàn chuỗi) và mở lại ca nếu trước đó FULL
    @Override
    public String cancelRegistration(User actor, int registrationId) throws Exception {
        return runTransaction(conn -> {
            int shiftId, ownerId, shiftBranchId;
            String oldStatus, shiftName;
            String q = "SELECT r.ShiftId, r.UserId, r.Status, s.ShiftName, s.BranchId "
                    + "FROM dbo.ShiftRegistrations r JOIN dbo.Shifts s WITH (UPDLOCK) ON r.ShiftId = s.ShiftId WHERE r.RegistrationId = ?";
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
                    shiftBranchId = rs.getInt("BranchId");
                }
            }
            if ("NHAN_VIEN".equals(actor.roleCode) && ownerId != actor.userId) {
                throw new IllegalArgumentException("Bạn chỉ được hủy đăng ký của chính mình.");
            }
            if ("NHAN_VIEN".equals(actor.roleCode) && "APPROVED".equals(oldStatus)) {
                throw new IllegalArgumentException("Ca đã được duyệt, nhân viên không thể tự hủy. Vui lòng tạo yêu cầu Đổi / Nhượng ca hoặc liên hệ Quản lý.");
            }
            if ("QUAN_LY".equals(actor.roleCode) && ownerId != actor.userId) {
                requireManageBranchPermission(actor, shiftBranchId, "hủy đơn đăng ký");
            }
            if ("CANCELLED".equals(oldStatus)) {
                throw new IllegalArgumentException("Đơn đăng ký này đã hủy trước đó.");
            }
            if ("REJECTED".equals(oldStatus)) {
                throw new IllegalArgumentException("Đơn đăng ký này đã bị từ chối, không thể hủy.");
            }

            try (PreparedStatement ps = conn.prepareStatement("UPDATE dbo.ShiftRegistrations SET Status = 'CANCELLED' WHERE RegistrationId = ?")) {
                ps.setInt(1, registrationId);
                ps.executeUpdate();
            }
            refreshShiftOpenOrFull(conn, shiftId);

            String detail = actor.fullName + " hủy đăng ký ca [" + shiftName + "]";
            insertHistory(conn, shiftId, registrationId, actor.userId, "CANCEL_REG", oldStatus, "CANCELLED", detail);
            return detail;
        });
    }

    // Quản lý đúng chi nhánh / Lãnh đạo duyệt hoặc từ chối đơn PENDING và tự động cập nhật trạng thái FULL cho ca
    @Override
    public String reviewRegistration(User actor, int registrationId, boolean approve, String note) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Nhân viên không có quyền duyệt ca.");
        }
        return runTransaction(conn -> {
            int shiftId, maxSlots, shiftBranchId;
            String oldStatus, shiftName, shiftStatus, staffName;
            String q = "SELECT r.ShiftId, r.Status, s.BranchId, s.ShiftName, s.MaxSlots, s.Status AS ShiftStatus, u.FullName "
                    + "FROM dbo.ShiftRegistrations r JOIN dbo.Shifts s WITH (UPDLOCK) ON r.ShiftId = s.ShiftId "
                    + "JOIN dbo.Users u ON r.UserId = u.UserId WHERE r.RegistrationId = ?";
            try (PreparedStatement ps = conn.prepareStatement(q)) {
                ps.setInt(1, registrationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
                    }
                    shiftId = rs.getInt("ShiftId");
                    oldStatus = rs.getString("Status");
                    shiftBranchId = rs.getInt("BranchId");
                    shiftName = rs.getString("ShiftName");
                    maxSlots = rs.getInt("MaxSlots");
                    shiftStatus = rs.getString("ShiftStatus");
                    staffName = rs.getString("FullName");
                }
            }

            requireManageBranchPermission(actor, shiftBranchId, "xét duyệt đơn đăng ký");

            if ("CANCELLED".equals(oldStatus)) {
                throw new IllegalArgumentException("Đơn đăng ký #" + registrationId + " đã bị hủy, không thể xét duyệt.");
            }
            if ("REJECTED".equals(oldStatus)) {
                throw new IllegalArgumentException("Đơn đăng ký #" + registrationId + " đã bị từ chối trước đó, không thể duyệt lại.");
            }
            if ("APPROVED".equals(oldStatus)) {
                throw new IllegalArgumentException("Đơn đăng ký #" + registrationId + " đã được duyệt trước đó.");
            }
            if (!"PENDING".equals(oldStatus)) {
                throw new IllegalArgumentException("Chỉ có thể xét duyệt đơn đang ở trạng thái Chờ duyệt.");
            }

            if (approve) {
                if ("CLOSED".equals(shiftStatus)) {
                    throw new IllegalArgumentException("Ca [" + shiftName + "] đã đóng, không thể duyệt thêm nhân sự.");
                }
                int approvedNow;
                try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM dbo.ShiftRegistrations WHERE ShiftId = ? AND Status = 'APPROVED'")) {
                    ps.setInt(1, shiftId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        approvedNow = rs.getInt(1);
                    }
                }
                if (approvedNow >= maxSlots) {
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
            return detail;
        });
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
        if (!"NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Chức năng gợi ý ca trực chỉ dành cho tài khoản Nhân viên.");
        }
        DashboardData data = loadDashboardData(actor, 0);
        return buildOptimalSuggestionText(actor, data);
    }

    // Thuật toán đề xuất cân bằng phân phối ca cho Quản lý/Lãnh đạo: lọc đúng chi nhánh/vị trí và không gán trùng giờ
    @Override
    public String buildAutoBalanceReport(User actor) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Chỉ Quản lý hoặc Lãnh đạo mới được xem phân tích cân bằng phân phối ca.");
        }
        DashboardData data = loadDashboardDataInternal(actor, 0, true);
        return buildBalanceReportText(actor, data);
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
            double score = 0;
            StringBuilder reason = new StringBuilder();
            if (actor.branchId != null && actor.branchId == s.branchId) {
                score += 35;
                reason.append("đúng chi nhánh (+35đ), ");
            } else {
                reason.append("khác chi nhánh (-35đ), ");
            }
            if (actor.positionId != null && actor.positionId == s.positionId) {
                score += 35;
                reason.append("đúng vị trí (+35đ), ");
            } else {
                reason.append("khác vị trí (-35đ), ");
            }
            double emptyRatio = (double) s.getRemainingSlots() / s.maxSlots;
            long slotPts = Math.round(emptyRatio * 30);
            score += slotPts;
            reason.append("còn trống ").append(s.getRemainingSlots()).append("/").append(s.maxSlots).append(" slot");
            if (slotPts < 30) {
                reason.append(" (đã có người nhận -").append(30 - slotPts).append("đ)");
            } else {
                reason.append(" (+30đ)");
            }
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

    // Hàm phân tích cân bằng tải nhân sự: ưu tiên đúng chi nhánh & vị trí, mô phỏng cộng dồn lịch bận để không gán đè trùng giờ
    public static String buildBalanceReportText(User actor, DashboardData data) {
        boolean isBranchManager = actor != null && "QUAN_LY".equals(actor.roleCode) && actor.branchId != null;
        String scopeTitle = isBranchManager
                ? ("CHI NHÁNH " + (actor.branchName == null ? ("#" + actor.branchId) : actor.branchName.toUpperCase()))
                : "TOÀN CHUỖI";

        List<Shift> needStaff = new ArrayList<>();
        for (Shift s : data.shifts) {
            if (!"OPEN".equals(s.status) || s.getRemainingSlots() <= 0) {
                continue;
            }
            if (isBranchManager && s.branchId != actor.branchId) {
                continue;
            }
            needStaff.add(s);
        }
        if (needStaff.isEmpty()) {
            return "Tất cả ca trực mở trong phạm vi " + scopeTitle + " đều đã được lấp đầy nhân sự.";
        }

        Map<Integer, List<TimeWindow>> simulatedBusy = new HashMap<>();
        Map<Integer, Set<Integer>> existingShiftIds = new HashMap<>();
        Map<Integer, Integer> simShiftCount = new HashMap<>();
        Map<Integer, Double> simHours = new HashMap<>();

        for (StaffWorkload w : data.workloads) {
            simulatedBusy.put(w.userId, new ArrayList<>());
            existingShiftIds.put(w.userId, new HashSet<>());
            simShiftCount.put(w.userId, w.approvedShifts + w.pendingShifts);
            simHours.put(w.userId, w.totalHours);
        }
        for (Registration r : data.registrations) {
            if ("APPROVED".equals(r.status) || "PENDING".equals(r.status)) {
                simulatedBusy.computeIfAbsent(r.userId, k -> new ArrayList<>())
                        .add(new TimeWindow(r.shiftDate, r.startTime, r.endTime));
                existingShiftIds.computeIfAbsent(r.userId, k -> new HashSet<>()).add(r.shiftId);
            }
        }

        StringBuilder sb = new StringBuilder("ĐỀ XUẤT TỐI ƯU PHÂN PHỐI CA TRỰC (" + scopeTitle + "):\n");
        sb.append("- Các ca đang thiếu nhân sự: ").append(needStaff.size()).append(" ca.\n");
        sb.append("- Quy tắc ghép: ưu tiên đúng chi nhánh & vị trí -> cùng chi nhánh -> cùng vị trí, tuyệt đối không gán trùng giờ.\n\n");

        int maxShiftsToShow = Math.min(8, needStaff.size());
        for (int i = 0; i < maxShiftsToShow; i++) {
            Shift s = needStaff.get(i);
            int missing = s.getRemainingSlots();
            double shiftHours = DbConfig.calcHours(s.startTime, s.endTime);
            List<String> picks = new ArrayList<>();

            for (int slot = 0; slot < missing; slot++) {
                CandidatePick best = pickBestStaffForShift(s, data.workloads, simulatedBusy, existingShiftIds, simShiftCount, simHours);
                if (best == null) {
                    break;
                }
                simulatedBusy.get(best.staff.userId).add(new TimeWindow(s.shiftDate, s.startTime, s.endTime));
                existingShiftIds.get(best.staff.userId).add(s.shiftId);
                int nextCount = simShiftCount.get(best.staff.userId) + 1;
                double nextHours = Math.round((simHours.get(best.staff.userId) + shiftHours) * 10.0) / 10.0;
                simShiftCount.put(best.staff.userId, nextCount);
                simHours.put(best.staff.userId, nextHours);

                picks.add(best.staff.fullName + " [" + best.matchReason + ", sau gán: " + nextCount + " ca / " + nextHours + "h]");
            }

            sb.append(String.format("• [Ca #%d] %s — %s (%s %s-%s, thiếu %d):\n",
                    s.shiftId, s.shiftName, s.branchName, s.shiftDate, s.startTime, s.endTime, missing));
            if (picks.isEmpty()) {
                sb.append("    -> Chưa có nhân sự phù hợp (đúng chi nhánh/vị trí) trống lịch.\n");
            } else {
                for (String p : picks) {
                    sb.append("    -> Điều phối: ").append(p).append("\n");
                }
                if (picks.size() < missing) {
                    sb.append("    -> Còn thiếu ").append(missing - picks.size()).append(" vị trí chưa có nhân sự phù hợp rảnh.\n");
                }
            }
        }
        return sb.toString();
    }

    // Chọn nhân sự tốt nhất cho 1 slot theo 3 tầng ưu tiên: (1) Đúng chi nhánh + đúng vị trí, (2) Cùng chi nhánh, (3) Cùng vị trí
    private static CandidatePick pickBestStaffForShift(
            Shift shift,
            List<StaffWorkload> workloads,
            Map<Integer, List<TimeWindow>> simulatedBusy,
            Map<Integer, Set<Integer>> existingShiftIds,
            Map<Integer, Integer> simShiftCount,
            Map<Integer, Double> simHours) {
        CandidatePick best = null;
        for (StaffWorkload w : workloads) {
            if (existingShiftIds.getOrDefault(w.userId, Set.of()).contains(shift.shiftId)) {
                continue;
            }
            boolean sameBranch = Objects.equals(w.branchId, shift.branchId);
            boolean samePosition = Objects.equals(w.positionId, shift.positionId);
            if (!sameBranch && !samePosition) {
                continue;
            }
            boolean busy = false;
            for (TimeWindow tw : simulatedBusy.getOrDefault(w.userId, List.of())) {
                if (tw.date.equals(shift.shiftDate) && DbConfig.isTimeOverlap(tw.start, tw.end, shift.startTime, shift.endTime)) {
                    busy = true;
                    break;
                }
            }
            if (busy) {
                continue;
            }
            int tier = (sameBranch && samePosition) ? 1 : (sameBranch ? 2 : 3);
            String reason = tier == 1 ? "đúng chi nhánh & vị trí"
                    : (tier == 2 ? "cùng chi nhánh, hỗ trợ vị trí"
                    : "điều động cùng vị trí từ " + w.branchName);
            int loadShifts = simShiftCount.getOrDefault(w.userId, 0);
            double loadHours = simHours.getOrDefault(w.userId, 0.0);

            if (best == null || tier < best.tier
                    || (tier == best.tier && loadShifts < best.loadShifts)
                    || (tier == best.tier && loadShifts == best.loadShifts && loadHours < best.loadHours)
                    || (tier == best.tier && loadShifts == best.loadShifts && loadHours == best.loadHours && w.userId < best.staff.userId)) {
                best = new CandidatePick(w, tier, loadShifts, loadHours, reason);
            }
        }
        return best;
    }

    // === 4 NGHIỆP VỤ MỞ RỘNG V2 (SQL SERVER 3NF) ===

    private void insertNotification(Connection conn, int userId, String title, String body) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO dbo.Notifications (UserId, Title, Body, IsRead) VALUES (?, ?, ?, 0)")) {
            ps.setInt(1, userId);
            ps.setString(2, title);
            ps.setString(3, body);
            ps.executeUpdate();
        }
    }

    // Kiểm tra điều kiện thời gian Check-in hợp lệ: đúng ngày trực và trong khung [StartTime - 30 phút, EndTime)
    public static int validateCheckInWindowAndCalcLate(LocalDate shiftDate, String startTime, String endTime, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        if (today.isBefore(shiftDate)) {
            throw new IllegalArgumentException("Chưa đến ngày trực (" + shiftDate + "), không thể Check-in.");
        }
        if (today.isAfter(shiftDate)) {
            throw new IllegalArgumentException("Ca trực ngày " + shiftDate + " đã qua, không thể Check-in.");
        }
        LocalDateTime startDt = LocalDateTime.of(shiftDate, DbConfig.parseTime(startTime));
        LocalDateTime earliestDt = startDt.minusMinutes(30);
        LocalDateTime endDt = LocalDateTime.of(shiftDate, DbConfig.parseTime(endTime));
        if (now.isBefore(earliestDt)) {
            throw new IllegalArgumentException("Chưa đến giờ Check-in (chỉ mở từ "
                    + earliestDt.toLocalTime().toString().substring(0, 5) + " đến " + endTime + ").");
        }
        if (!now.isBefore(endDt)) {
            throw new IllegalArgumentException("Ca trực đã kết thúc lúc " + endTime + ", không thể Check-in.");
        }
        long diff = Duration.between(startDt, now).toMinutes();
        return diff > 0 ? (int) diff : 0;
    }

    // Chấm công vào ca đã duyệt và tự động tính số phút đi trễ (bắt buộc đúng ngày & trong khung giờ ca)
    @Override
    public String checkIn(User actor, int registrationId, String note) throws Exception {
        return runTransaction(conn -> {
            String sql = "SELECT r.RegistrationId, r.ShiftId, r.UserId, r.Status, u.FullName, s.ShiftName, s.ShiftDate, s.StartTime, s.EndTime "
                    + "FROM dbo.ShiftRegistrations r JOIN dbo.Users u ON r.UserId = u.UserId JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                    + "WHERE r.RegistrationId = ?";
            int shiftId, userId;
            String fullName, shiftName, regStatus;
            LocalDate shiftDate;
            String startTime, endTime;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, registrationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
                    shiftId = rs.getInt("ShiftId");
                    userId = rs.getInt("UserId");
                    regStatus = rs.getString("Status");
                    fullName = rs.getString("FullName");
                    shiftName = rs.getString("ShiftName");
                    shiftDate = rs.getDate("ShiftDate").toLocalDate();
                    startTime = rs.getTime("StartTime").toString().substring(0, 5);
                    endTime = rs.getTime("EndTime").toString().substring(0, 5);
                }
            }
            if (!"APPROVED".equals(regStatus)) throw new IllegalArgumentException("Chỉ được chấm công cho ca đã DUYỆT.");
            if ("NHAN_VIEN".equals(actor.roleCode) && userId != actor.userId) {
                throw new IllegalArgumentException("Bạn chỉ được chấm công cho ca của chính mình.");
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM dbo.AttendanceLogs WHERE RegistrationId = ?")) {
                ps.setInt(1, registrationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) throw new IllegalArgumentException("Ca này đã Check-in trước đó.");
                }
            }
            LocalDateTime now = DbConfig.nowVn();
            int late = validateCheckInWindowAndCalcLate(shiftDate, startTime, endTime, now);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO dbo.AttendanceLogs (RegistrationId, CheckInAt, LateMinutes, WorkedHours, Status, Note) VALUES (?, ?, ?, 0, 'CHECKED_IN', ?)")) {
                ps.setInt(1, registrationId);
                ps.setTimestamp(2, Timestamp.valueOf(now));
                ps.setInt(3, late);
                ps.setString(4, note == null ? "" : note.trim());
                ps.executeUpdate();
            }
            String detail = fullName + " Check-in ca [" + shiftName + "]" + (late > 0 ? " (trễ " + late + " phút)" : " (đúng giờ)");
            insertHistory(conn, shiftId, registrationId, actor.userId, "CHECK_IN", null, "CHECKED_IN", detail);
            return detail;
        });
    }

    // Chấm công tan ca, tự tính số giờ làm thực tế và ước tính lương
    @Override
    public String checkOut(User actor, int registrationId, String note) throws Exception {
        return runTransaction(conn -> {
            String sql = "SELECT a.AttendanceId, a.CheckInAt, a.Status, r.ShiftId, r.UserId, u.FullName, s.ShiftName "
                    + "FROM dbo.AttendanceLogs a JOIN dbo.ShiftRegistrations r ON a.RegistrationId = r.RegistrationId "
                    + "JOIN dbo.Users u ON r.UserId = u.UserId JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                    + "WHERE a.RegistrationId = ?";
            int attId, shiftId, userId;
            LocalDateTime checkInAt;
            String st, fullName, shiftName;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, registrationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Bạn chưa Check-in cho ca này.");
                    attId = rs.getInt("AttendanceId");
                    checkInAt = rs.getTimestamp("CheckInAt").toLocalDateTime();
                    st = rs.getString("Status");
                    shiftId = rs.getInt("ShiftId");
                    userId = rs.getInt("UserId");
                    fullName = rs.getString("FullName");
                    shiftName = rs.getString("ShiftName");
                }
            }
            if ("COMPLETED".equals(st)) throw new IllegalArgumentException("Ca này đã Check-out hoàn tất.");
            if ("NHAN_VIEN".equals(actor.roleCode) && userId != actor.userId) {
                throw new IllegalArgumentException("Bạn chỉ được Check-out cho ca của chính mình.");
            }
            LocalDateTime now = DbConfig.nowVn();
            double hours = Math.max(0.25, Math.round(Duration.between(checkInAt, now).toMinutes() * 100.0 / 60.0) / 100.0);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE dbo.AttendanceLogs SET CheckOutAt = ?, WorkedHours = ?, Status = 'COMPLETED', Note = CASE WHEN ? <> '' THEN ? ELSE Note END WHERE AttendanceId = ?")) {
                String n = note == null ? "" : note.trim();
                ps.setTimestamp(1, Timestamp.valueOf(now));
                ps.setDouble(2, hours);
                ps.setString(3, n);
                ps.setString(4, n);
                ps.setInt(5, attId);
                ps.executeUpdate();
            }
            String detail = fullName + " Check-out ca [" + shiftName + "] (" + hours + "h)";
            insertHistory(conn, shiftId, registrationId, actor.userId, "CHECK_OUT", "CHECKED_IN", "COMPLETED", detail);
            return detail;
        });
    }

    // Nhân viên tạo yêu cầu nhượng/đổi ca (đích danh hoặc mở cả chi nhánh)
    @Override
    public String createSwapRequest(User actor, int registrationId, Integer targetUserId, String reason) throws Exception {
        return runTransaction(conn -> {
            String sql = "SELECT r.ShiftId, r.UserId, r.Status, s.ShiftName, s.ShiftDate FROM dbo.ShiftRegistrations r "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId WHERE r.RegistrationId = ?";
            int shiftId, userId;
            String st, shiftName, shiftDate;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, registrationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn đăng ký #" + registrationId);
                    shiftId = rs.getInt("ShiftId");
                    userId = rs.getInt("UserId");
                    st = rs.getString("Status");
                    shiftName = rs.getString("ShiftName");
                    shiftDate = rs.getDate("ShiftDate").toString();
                }
            }
            if (userId != actor.userId) throw new IllegalArgumentException("Bạn chỉ được nhượng ca của chính mình.");
            if (!"APPROVED".equals(st)) throw new IllegalArgumentException("Chỉ ca đã DUYỆT mới có thể đổi/nhượng.");
            if (targetUserId != null && targetUserId == actor.userId) {
                throw new IllegalArgumentException("Không thể tự nhượng ca cho chính mình.");
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT 1 FROM dbo.ShiftSwapRequests WHERE RegistrationId = ? AND Status IN ('OPEN','ACCEPTED')")) {
                ps.setInt(1, registrationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) throw new IllegalArgumentException("Ca này đang có yêu cầu đổi/nhượng chờ xử lý.");
                }
            }
            String cleanReason = (reason == null || reason.trim().isEmpty()) ? "Bận việc đột xuất" : reason.trim();
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO dbo.ShiftSwapRequests (RegistrationId, RequesterUserId, TargetUserId, Reason, Status) VALUES (?, ?, ?, ?, 'OPEN')")) {
                ps.setInt(1, registrationId);
                ps.setInt(2, actor.userId);
                if (targetUserId != null && targetUserId > 0) ps.setInt(3, targetUserId);
                else ps.setNull(3, java.sql.Types.INTEGER);
                ps.setString(4, cleanReason);
                ps.executeUpdate();
            }
            if (targetUserId != null && targetUserId > 0) {
                insertNotification(conn, targetUserId, "Lời mời nhận ca từ " + actor.fullName,
                        actor.fullName + " muốn nhượng ca [" + shiftName + "] ngày " + shiftDate + ".");
            }
            String detail = actor.fullName + " tạo yêu cầu nhượng ca [" + shiftName + "]";
            insertHistory(conn, shiftId, registrationId, actor.userId, "CREATE_SWAP", null, "OPEN", detail);
            return detail;
        });
    }

    // Đồng nghiệp nhận ca nhượng (kiểm tra không bị trùng giờ với lịch hiện tại)
    @Override
    public String acceptSwapRequest(User actor, int swapId) throws Exception {
        return runTransaction(conn -> {
            String sql = "SELECT sw.RegistrationId, sw.RequesterUserId, sw.TargetUserId, sw.Status, "
                    + "r.ShiftId, s.ShiftName, s.ShiftDate, s.StartTime, s.EndTime, u.FullName AS RequesterName "
                    + "FROM dbo.ShiftSwapRequests sw JOIN dbo.ShiftRegistrations r ON sw.RegistrationId = r.RegistrationId "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId JOIN dbo.Users u ON sw.RequesterUserId = u.UserId "
                    + "WHERE sw.SwapId = ?";
            int regId, reqUid, shiftId;
            Integer tgtUid;
            String st, shiftName, shiftDate, startT, endT, reqName;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, swapId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy yêu cầu đổi ca #" + swapId);
                    regId = rs.getInt("RegistrationId");
                    reqUid = rs.getInt("RequesterUserId");
                    tgtUid = rs.getObject("TargetUserId") == null ? null : rs.getInt("TargetUserId");
                    st = rs.getString("Status");
                    shiftId = rs.getInt("ShiftId");
                    shiftName = rs.getString("ShiftName");
                    shiftDate = rs.getDate("ShiftDate").toString();
                    startT = rs.getTime("StartTime").toString().substring(0, 5);
                    endT = rs.getTime("EndTime").toString().substring(0, 5);
                    reqName = rs.getString("RequesterName");
                }
            }
            if (!"OPEN".equals(st)) throw new IllegalArgumentException("Yêu cầu đổi ca này không còn mở.");
            if (reqUid == actor.userId) throw new IllegalArgumentException("Bạn không thể tự nhận ca do chính mình nhượng.");
            if (tgtUid != null && tgtUid != actor.userId) throw new IllegalArgumentException("Yêu cầu này đã chỉ định cho đồng nghiệp khác.");
            // Chống trùng giờ cho người nhận ca
            String overlapSql = "SELECT s.ShiftName, s.StartTime, s.EndTime FROM dbo.ShiftRegistrations r "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                    + "WHERE r.UserId = ? AND r.Status IN ('APPROVED','PENDING') AND s.ShiftDate = ?";
            try (PreparedStatement ps = conn.prepareStatement(overlapSql)) {
                ps.setInt(1, actor.userId);
                ps.setDate(2, Date.valueOf(shiftDate));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String os = rs.getTime("StartTime").toString().substring(0, 5);
                        String oe = rs.getTime("EndTime").toString().substring(0, 5);
                        if (DbConfig.isTimeOverlap(os, oe, startT, endT)) {
                            throw new IllegalArgumentException("Bạn bị trùng giờ với ca [" + rs.getString("ShiftName") + "].");
                        }
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE dbo.ShiftSwapRequests SET TargetUserId = ?, Status = 'ACCEPTED' WHERE SwapId = ?")) {
                ps.setInt(1, actor.userId);
                ps.setInt(2, swapId);
                ps.executeUpdate();
            }
            String detail = actor.fullName + " nhận ca nhượng [" + shiftName + "] từ " + reqName + " (chờ Quản lý duyệt)";
            insertHistory(conn, shiftId, regId, actor.userId, "ACCEPT_SWAP", "OPEN", "ACCEPTED", detail);
            insertNotification(conn, reqUid, "Đồng nghiệp đã nhận ca", detail);
            return detail;
        });
    }

    // Quản lý/Lãnh đạo duyệt chuyển chủ sở hữu đơn đăng ký hoặc từ chối đổi ca
    @Override
    public String reviewSwapRequest(User actor, int swapId, boolean approve) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền duyệt đổi ca.");
        return runTransaction(conn -> {
            String sql = "SELECT sw.RegistrationId, sw.RequesterUserId, sw.TargetUserId, sw.Status, "
                    + "r.ShiftId, s.BranchId, s.ShiftName, u1.FullName AS ReqName, u2.FullName AS TgtName "
                    + "FROM dbo.ShiftSwapRequests sw JOIN dbo.ShiftRegistrations r ON sw.RegistrationId = r.RegistrationId "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId JOIN dbo.Users u1 ON sw.RequesterUserId = u1.UserId "
                    + "LEFT JOIN dbo.Users u2 ON sw.TargetUserId = u2.UserId WHERE sw.SwapId = ?";
            int regId, reqUid, shiftId, branchId;
            Integer tgtUid;
            String st, shiftName, reqName, tgtName;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, swapId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy yêu cầu đổi ca #" + swapId);
                    regId = rs.getInt("RegistrationId");
                    reqUid = rs.getInt("RequesterUserId");
                    tgtUid = rs.getObject("TargetUserId") == null ? null : rs.getInt("TargetUserId");
                    st = rs.getString("Status");
                    shiftId = rs.getInt("ShiftId");
                    branchId = rs.getInt("BranchId");
                    shiftName = rs.getString("ShiftName");
                    reqName = rs.getString("ReqName");
                    tgtName = rs.getString("TgtName");
                }
            }
            requireManageBranchPermission(actor, branchId, "duyệt đổi ca");
            if (!"ACCEPTED".equals(st) && !"OPEN".equals(st)) throw new IllegalArgumentException("Yêu cầu đổi ca này đã xử lý trước đó.");
            if (approve) {
                if (tgtUid == null) throw new IllegalArgumentException("Chưa có đồng nghiệp nhận ca này.");
                // Kiểm tra lại trùng giờ phòng trường hợp đồng nghiệp vừa nhận ca khác sau khi bấm nhận nhượng
                String shDate, shStart, shEnd;
                try (PreparedStatement ps = conn.prepareStatement("SELECT ShiftDate, StartTime, EndTime FROM dbo.Shifts WHERE ShiftId = ?")) {
                    ps.setInt(1, shiftId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        shDate = rs.getDate("ShiftDate").toString();
                        shStart = rs.getTime("StartTime").toString().substring(0, 5);
                        shEnd = rs.getTime("EndTime").toString().substring(0, 5);
                    }
                }
                String ovSql = "SELECT s.ShiftName, s.StartTime, s.EndTime FROM dbo.ShiftRegistrations r "
                        + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId "
                        + "WHERE r.UserId = ? AND r.Status IN ('APPROVED','PENDING') AND s.ShiftDate = ? AND r.ShiftId <> ?";
                try (PreparedStatement ps = conn.prepareStatement(ovSql)) {
                    ps.setInt(1, tgtUid);
                    ps.setDate(2, Date.valueOf(shDate));
                    ps.setInt(3, shiftId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String os = rs.getTime("StartTime").toString().substring(0, 5);
                            String oe = rs.getTime("EndTime").toString().substring(0, 5);
                            if (DbConfig.isTimeOverlap(os, oe, shStart, shEnd)) {
                                throw new IllegalArgumentException(tgtName + " hiện bị trùng giờ với ca [" + rs.getString("ShiftName") + "].");
                            }
                        }
                    }
                }
                // Tránh lỗi UNIQUE (ShiftId, UserId) & FK ShiftHistory nếu người nhận từng hủy/bị từ chối ca này trước đó
                Integer existingTargetRegId = null;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT RegistrationId FROM dbo.ShiftRegistrations WHERE ShiftId = ? AND UserId = ?")) {
                    ps.setInt(1, shiftId);
                    ps.setInt(2, tgtUid);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) existingTargetRegId = rs.getInt(1);
                    }
                }
                if (existingTargetRegId != null) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE dbo.ShiftRegistrations SET Status = 'CANCELLED', Note = ?, ReviewedBy = ?, ReviewedAt = SYSDATETIME() WHERE RegistrationId = ?")) {
                        ps.setString(1, "Đã nhượng ca cho " + tgtName);
                        ps.setInt(2, actor.userId);
                        ps.setInt(3, regId);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE dbo.ShiftRegistrations SET Status = 'APPROVED', Note = ?, ReviewedBy = ?, ReviewedAt = SYSDATETIME() WHERE RegistrationId = ?")) {
                        ps.setString(1, "Nhận ca nhượng từ " + reqName);
                        ps.setInt(2, actor.userId);
                        ps.setInt(3, existingTargetRegId);
                        ps.executeUpdate();
                    }
                } else {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE dbo.ShiftRegistrations SET UserId = ?, Note = ?, ReviewedBy = ?, ReviewedAt = SYSDATETIME() WHERE RegistrationId = ?")) {
                        ps.setInt(1, tgtUid);
                        ps.setString(2, "Nhận ca nhượng từ " + reqName);
                        ps.setInt(3, actor.userId);
                        ps.setInt(4, regId);
                        ps.executeUpdate();
                    }
                }
            }
            String newSt = approve ? "APPROVED" : "REJECTED";
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE dbo.ShiftSwapRequests SET Status = ?, ReviewedBy = ?, ReviewedAt = SYSDATETIME() WHERE SwapId = ?")) {
                ps.setString(1, newSt);
                ps.setInt(2, actor.userId);
                ps.setInt(3, swapId);
                ps.executeUpdate();
            }
            String detail = actor.fullName + (approve ? " ĐÃ DUYỆT " : " TỪ CHỐI ") + "đổi ca [" + shiftName + "] (" + reqName + " -> " + tgtName + ")";
            insertHistory(conn, shiftId, regId, actor.userId, approve ? "APPROVE_SWAP" : "REJECT_SWAP", st, newSt, detail);
            insertNotification(conn, reqUid, approve ? "Đổi ca thành công" : "Từ chối đổi ca", detail);
            if (tgtUid != null) insertNotification(conn, tgtUid, approve ? "Bạn đã nhận ca mới" : "Từ chối đổi ca", detail);
            return detail;
        });
    }

    // Hủy yêu cầu đổi/nhượng ca khi chưa hoàn tất
    @Override
    public String cancelSwapRequest(User actor, int swapId) throws Exception {
        return runTransaction(conn -> {
            String sql = "SELECT sw.RegistrationId, sw.RequesterUserId, sw.Status, r.ShiftId, s.ShiftName "
                    + "FROM dbo.ShiftSwapRequests sw JOIN dbo.ShiftRegistrations r ON sw.RegistrationId = r.RegistrationId "
                    + "JOIN dbo.Shifts s ON r.ShiftId = s.ShiftId WHERE sw.SwapId = ?";
            int regId, reqUid, shiftId;
            String st, shiftName;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, swapId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy yêu cầu đổi ca #" + swapId);
                    regId = rs.getInt("RegistrationId");
                    reqUid = rs.getInt("RequesterUserId");
                    st = rs.getString("Status");
                    shiftId = rs.getInt("ShiftId");
                    shiftName = rs.getString("ShiftName");
                }
            }
            if ("NHAN_VIEN".equals(actor.roleCode) && reqUid != actor.userId) {
                throw new IllegalArgumentException("Bạn chỉ được hủy yêu cầu của chính mình.");
            }
            if ("APPROVED".equals(st) || "CANCELLED".equals(st)) throw new IllegalArgumentException("Không thể hủy yêu cầu đã hoàn tất.");
            try (PreparedStatement ps = conn.prepareStatement("UPDATE dbo.ShiftSwapRequests SET Status = 'CANCELLED' WHERE SwapId = ?")) {
                ps.setInt(1, swapId);
                ps.executeUpdate();
            }
            String detail = actor.fullName + " hủy yêu cầu đổi ca [" + shiftName + "]";
            insertHistory(conn, shiftId, regId, actor.userId, "CANCEL_SWAP", st, "CANCELLED", detail);
            return detail;
        });
    }

    @Override
    public String createUser(User actor, String username, String plainPassword, String fullName,
                             String phone, String email, String roleCode, Integer branchId, Integer positionId) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền tạo tài khoản.");
        if (username == null || username.trim().length() < 3) throw new IllegalArgumentException("Tên đăng nhập tối thiểu 3 ký tự.");
        if (plainPassword == null || plainPassword.length() < 6) throw new IllegalArgumentException("Mật khẩu tối thiểu 6 ký tự.");
        if (fullName == null || fullName.trim().isEmpty()) throw new IllegalArgumentException("Họ tên không được để trống.");
        String rCode = (roleCode == null || roleCode.isBlank()) ? "NHAN_VIEN" : roleCode.trim().toUpperCase();
        Integer finalBranch = branchId;
        if ("QUAN_LY".equals(actor.roleCode)) {
            if (!"NHAN_VIEN".equals(rCode)) throw new IllegalArgumentException("Quản lý chi nhánh chỉ được tạo tài khoản Nhân viên.");
            finalBranch = actor.branchId;
        }
        Integer effBranch = finalBranch;
        return runTransaction(conn -> {
            int roleId = 1;
            try (PreparedStatement ps = conn.prepareStatement("SELECT RoleId FROM dbo.Roles WHERE RoleCode = ?")) {
                ps.setString(1, rCode);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) roleId = rs.getInt(1);
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM dbo.Users WHERE Username = ?")) {
                ps.setString(1, username.trim());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) throw new IllegalArgumentException("Tên đăng nhập [" + username.trim() + "] đã tồn tại.");
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO dbo.Users (Username, PasswordHash, FullName, Phone, Email, RoleId, BranchId, PositionId, IsActive) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1)")) {
                ps.setString(1, username.trim());
                ps.setString(2, DbConfig.hashPasswordWithSalt(plainPassword));
                ps.setString(3, fullName.trim());
                ps.setString(4, phone == null ? "" : phone.trim());
                ps.setString(5, email == null ? "" : email.trim());
                ps.setInt(6, roleId);
                if (effBranch != null && effBranch > 0) ps.setInt(7, effBranch); else ps.setNull(7, java.sql.Types.INTEGER);
                if (positionId != null && positionId > 0) ps.setInt(8, positionId); else ps.setNull(8, java.sql.Types.INTEGER);
                ps.executeUpdate();
            }
            return actor.fullName + " đã tạo tài khoản [" + username.trim() + "] (" + fullName.trim() + ")";
        });
    }

    @Override
    public String updateUser(User actor, int targetUserId, String fullName, String phone,
                             String email, String roleCode, Integer branchId, Integer positionId) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền sửa tài khoản.");
        return runTransaction(conn -> {
            Integer curBranch = null;
            String curUsername;
            try (PreparedStatement ps = conn.prepareStatement("SELECT Username, BranchId FROM dbo.Users WHERE UserId = ?")) {
                ps.setInt(1, targetUserId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy tài khoản #" + targetUserId);
                    curUsername = rs.getString("Username");
                    curBranch = rs.getObject("BranchId") == null ? null : rs.getInt("BranchId");
                }
            }
            if ("QUAN_LY".equals(actor.roleCode) && !Objects.equals(curBranch, actor.branchId)) {
                throw new IllegalArgumentException("Bạn chỉ được sửa nhân viên thuộc chi nhánh của mình.");
            }
            if ("LANH_DAO".equals(actor.roleCode) && roleCode != null && !roleCode.isBlank()) {
                int roleId = 1;
                try (PreparedStatement ps = conn.prepareStatement("SELECT RoleId FROM dbo.Roles WHERE RoleCode = ?")) {
                    ps.setString(1, roleCode.trim().toUpperCase());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) roleId = rs.getInt(1);
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE dbo.Users SET FullName = ?, Phone = ?, Email = ?, RoleId = ?, BranchId = ?, PositionId = ? WHERE UserId = ?")) {
                    ps.setString(1, fullName.trim());
                    ps.setString(2, phone == null ? "" : phone.trim());
                    ps.setString(3, email == null ? "" : email.trim());
                    ps.setInt(4, roleId);
                    if (branchId != null && branchId > 0) ps.setInt(5, branchId); else ps.setNull(5, java.sql.Types.INTEGER);
                    if (positionId != null && positionId > 0) ps.setInt(6, positionId); else ps.setNull(6, java.sql.Types.INTEGER);
                    ps.setInt(7, targetUserId);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE dbo.Users SET FullName = ?, Phone = ?, Email = ?, PositionId = ? WHERE UserId = ?")) {
                    ps.setString(1, fullName.trim());
                    ps.setString(2, phone == null ? "" : phone.trim());
                    ps.setString(3, email == null ? "" : email.trim());
                    if (positionId != null && positionId > 0) ps.setInt(4, positionId); else ps.setNull(4, java.sql.Types.INTEGER);
                    ps.setInt(5, targetUserId);
                    ps.executeUpdate();
                }
            }
            return actor.fullName + " cập nhật thông tin tài khoản [" + curUsername + "]";
        });
    }

    // Khóa hoặc mở khóa tài khoản nhân sự (không cho tự khóa chính mình)
    @Override
    public String toggleUserActive(User actor, int targetUserId, boolean active) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Nhân viên không có quyền khóa tài khoản.");
        if (targetUserId == actor.userId) throw new IllegalArgumentException("Không thể tự khóa tài khoản đang đăng nhập.");
        return runTransaction(conn -> {
            String curUsername;
            Integer curBranch;
            try (PreparedStatement ps = conn.prepareStatement("SELECT Username, BranchId FROM dbo.Users WHERE UserId = ?")) {
                ps.setInt(1, targetUserId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy tài khoản #" + targetUserId);
                    curUsername = rs.getString("Username");
                    curBranch = rs.getObject("BranchId") == null ? null : rs.getInt("BranchId");
                }
            }
            if ("QUAN_LY".equals(actor.roleCode) && !Objects.equals(curBranch, actor.branchId)) {
                throw new IllegalArgumentException("Bạn chỉ được khóa/mở khóa nhân viên chi nhánh mình.");
            }
            try (PreparedStatement ps = conn.prepareStatement("UPDATE dbo.Users SET IsActive = ? WHERE UserId = ?")) {
                ps.setBoolean(1, active);
                ps.setInt(2, targetUserId);
                ps.executeUpdate();
            }
            return actor.fullName + (active ? " đã MỞ KHÓA " : " đã KHÓA ") + "tài khoản [" + curUsername + "]";
        });
    }

    // Đổi mật khẩu tài khoản hiện tại (xác thực mật khẩu cũ rồi băm Salt mới)
    @Override
    public String changePassword(User actor, String oldPassword, String newPassword) throws Exception {
        if (newPassword == null || newPassword.length() < 6) {
            throw new IllegalArgumentException("Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        return runTransaction(conn -> {
            String stored;
            try (PreparedStatement ps = conn.prepareStatement("SELECT PasswordHash FROM dbo.Users WHERE UserId = ?")) {
                ps.setInt(1, actor.userId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy tài khoản.");
                    stored = rs.getString(1);
                }
            }
            if (!DbConfig.verifyPassword(oldPassword, stored)) {
                throw new IllegalArgumentException("Mật khẩu hiện tại không đúng.");
            }
            try (PreparedStatement ps = conn.prepareStatement("UPDATE dbo.Users SET PasswordHash = ? WHERE UserId = ?")) {
                ps.setString(1, DbConfig.hashPasswordWithSalt(newPassword));
                ps.setInt(2, actor.userId);
                ps.executeUpdate();
            }
            return "Đổi mật khẩu thành công (đã băm SHA-256 + Salt) cho tài khoản [" + actor.username + "].";
        });
    }

    // Nhân bản toàn bộ ca trực trong tuần nguồn sang tuần kế tiếp (+7 ngày)
    @Override
    public String cloneWeekShifts(User actor, String weekStartDate, Integer branchId) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Chỉ Quản lý hoặc Lãnh đạo mới được nhân bản lịch tuần.");
        Integer scopedBranch = "QUAN_LY".equals(actor.roleCode) ? actor.branchId : branchId;
        return runTransaction(conn -> {
            LocalDate start = (weekStartDate == null || weekStartDate.isBlank()) ? LocalDate.now() : LocalDate.parse(weekStartDate.trim());
            LocalDate end = start.plusDays(6);
            String sql = "SELECT BranchId, PositionId, ShiftDate, ShiftName, StartTime, EndTime, MaxSlots FROM dbo.Shifts "
                    + "WHERE ShiftDate BETWEEN ? AND ?" + (scopedBranch != null ? " AND BranchId = ?" : "");
            List<Object[]> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setDate(1, Date.valueOf(start));
                ps.setDate(2, Date.valueOf(end));
                if (scopedBranch != null) ps.setInt(3, scopedBranch);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(new Object[]{rs.getInt(1), rs.getInt(2), rs.getDate(3).toLocalDate(),
                            rs.getString(4), rs.getTime(5), rs.getTime(6), rs.getInt(7)});
                    }
                }
            }
            if (rows.isEmpty()) throw new IllegalArgumentException("Không có ca nào trong tuần bắt đầu từ " + start + " để nhân bản.");
            int created = 0;
            for (Object[] r : rows) {
                LocalDate nextDate = ((LocalDate) r[2]).plusDays(7);
                try (PreparedStatement chk = conn.prepareStatement(
                        "SELECT 1 FROM dbo.Shifts WHERE BranchId=? AND PositionId=? AND ShiftDate=? AND StartTime=CAST(? AS TIME(0))")) {
                    chk.setInt(1, (Integer) r[0]);
                    chk.setInt(2, (Integer) r[1]);
                    chk.setDate(3, Date.valueOf(nextDate));
                    chk.setTime(4, (Time) r[4]);
                    try (ResultSet rs = chk.executeQuery()) {
                        if (rs.next()) continue;
                    }
                }
                int newId;
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO dbo.Shifts (BranchId, PositionId, ShiftDate, ShiftName, StartTime, EndTime, MaxSlots, Status, CreatedBy) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN', ?)", Statement.RETURN_GENERATED_KEYS)) {
                    ins.setInt(1, (Integer) r[0]);
                    ins.setInt(2, (Integer) r[1]);
                    ins.setDate(3, Date.valueOf(nextDate));
                    ins.setString(4, (String) r[3]);
                    ins.setTime(5, (Time) r[4]);
                    ins.setTime(6, (Time) r[5]);
                    ins.setInt(7, (Integer) r[6]);
                    ins.setInt(8, actor.userId);
                    ins.executeUpdate();
                    try (ResultSet gk = ins.getGeneratedKeys()) {
                        gk.next();
                        newId = gk.getInt(1);
                    }
                }
                insertHistory(conn, newId, null, actor.userId, "CLONE_WEEK", null, "OPEN",
                        actor.fullName + " nhân bản ca [" + r[3] + "] sang ngày " + nextDate);
                created++;
            }
            return actor.fullName + " đã nhân bản " + created + " ca từ tuần " + start + " sang tuần tiếp theo (+7 ngày).";
        });
    }

    // Tự động xếp nhân sự rảnh phù hợp nhất vào các slot ca còn trống
    @Override
    public String autoAssignShifts(User actor, Integer branchId) throws Exception {
        if ("NHAN_VIEN".equals(actor.roleCode)) throw new IllegalArgumentException("Chỉ Quản lý hoặc Lãnh đạo mới được chạy Tự động xếp ca.");
        Integer scopedBranch = "QUAN_LY".equals(actor.roleCode) ? actor.branchId : branchId;
        DashboardData full = loadDashboardDataInternal(actor, 0, true);
        Map<Integer, List<TimeWindow>> simulatedBusy = new HashMap<>();
        Map<Integer, Set<Integer>> existingShiftIds = new HashMap<>();
        Map<Integer, Integer> simShiftCount = new HashMap<>();
        Map<Integer, Double> simHours = new HashMap<>();
        for (StaffWorkload w : full.workloads) {
            simulatedBusy.put(w.userId, new ArrayList<>());
            existingShiftIds.put(w.userId, new HashSet<>());
            simShiftCount.put(w.userId, w.approvedShifts + w.pendingShifts);
            simHours.put(w.userId, w.totalHours);
        }
        for (Registration r : full.registrations) {
            if ("APPROVED".equals(r.status) || "PENDING".equals(r.status)) {
                simulatedBusy.computeIfAbsent(r.userId, k -> new ArrayList<>())
                        .add(new TimeWindow(r.shiftDate, r.startTime, r.endTime));
                existingShiftIds.computeIfAbsent(r.userId, k -> new HashSet<>()).add(r.shiftId);
            }
        }
        return runTransaction(conn -> {
            int assigned = 0;
            for (Shift s : full.shifts) {
                if (!"OPEN".equals(s.status) || s.getRemainingSlots() <= 0) continue;
                if (scopedBranch != null && s.branchId != scopedBranch) continue;
                int missing = s.getRemainingSlots();
                double shiftHrs = DbConfig.calcHours(s.startTime, s.endTime);
                for (int k = 0; k < missing; k++) {
                    CandidatePick best = pickBestStaffForShift(s, full.workloads, simulatedBusy, existingShiftIds, simShiftCount, simHours);
                    if (best == null) break;
                    int regId;
                    String autoNote = "Tự động xếp ca tối ưu (" + best.matchReason + ")";
                    Integer oldRegId = null;
                    // Tránh lỗi UNIQUE (ShiftId, UserId) nếu nhân viên từng hủy hoặc bị từ chối ca này trước đó
                    try (PreparedStatement chk = conn.prepareStatement(
                            "SELECT RegistrationId FROM dbo.ShiftRegistrations WHERE ShiftId = ? AND UserId = ?")) {
                        chk.setInt(1, s.shiftId);
                        chk.setInt(2, best.staff.userId);
                        try (ResultSet rs = chk.executeQuery()) {
                            if (rs.next()) oldRegId = rs.getInt(1);
                        }
                    }
                    if (oldRegId != null) {
                        regId = oldRegId;
                        try (PreparedStatement upd = conn.prepareStatement(
                                "UPDATE dbo.ShiftRegistrations SET Status = 'APPROVED', Note = ?, ReviewedBy = ?, ReviewedAt = SYSDATETIME() WHERE RegistrationId = ?")) {
                            upd.setString(1, autoNote);
                            upd.setInt(2, actor.userId);
                            upd.setInt(3, regId);
                            upd.executeUpdate();
                        }
                    } else {
                        try (PreparedStatement ins = conn.prepareStatement(
                                "INSERT INTO dbo.ShiftRegistrations (ShiftId, UserId, Status, Note, ReviewedBy, ReviewedAt) "
                                + "VALUES (?, ?, 'APPROVED', ?, ?, SYSDATETIME())", Statement.RETURN_GENERATED_KEYS)) {
                            ins.setInt(1, s.shiftId);
                            ins.setInt(2, best.staff.userId);
                            ins.setString(3, autoNote);
                            ins.setInt(4, actor.userId);
                            ins.executeUpdate();
                            try (ResultSet gk = ins.getGeneratedKeys()) {
                                gk.next();
                                regId = gk.getInt(1);
                            }
                        }
                    }
                    simulatedBusy.get(best.staff.userId).add(new TimeWindow(s.shiftDate, s.startTime, s.endTime));
                    existingShiftIds.get(best.staff.userId).add(s.shiftId);
                    simShiftCount.put(best.staff.userId, simShiftCount.get(best.staff.userId) + 1);
                    simHours.put(best.staff.userId, simHours.get(best.staff.userId) + shiftHrs);
                    insertHistory(conn, s.shiftId, regId, actor.userId, "AUTO_ASSIGN", null, "APPROVED",
                            "Tự động xếp " + best.staff.fullName + " vào ca [" + s.shiftName + "]");
                    insertNotification(conn, best.staff.userId, "Bạn được tự động xếp ca",
                            "Hệ thống đã xếp bạn vào ca [" + s.shiftName + "] ngày " + s.shiftDate + ".");
                    assigned++;
                }
                refreshShiftOpenOrFull(conn, s.shiftId);
            }
            return assigned == 0
                    ? "Không còn slot trống nào có nhân sự rảnh phù hợp để tự động xếp."
                    : actor.fullName + " đã tự động xếp thành công " + assigned + " lượt nhân sự vào các ca thiếu người.";
        });
    }

    // Mở chi nhánh mới (chỉ Lãnh đạo chuỗi) và xóa cache danh mục chi nhánh
    @Override
    public String createBranch(User actor, String branchCode, String branchName, String address) throws Exception {
        if (!"LANH_DAO".equals(actor.roleCode)) {
            throw new IllegalArgumentException("Chỉ Lãnh đạo chuỗi mới có quyền thêm chi nhánh mới.");
        }
        if (branchCode == null || branchCode.trim().isEmpty()) {
            throw new IllegalArgumentException("Mã chi nhánh không được để trống.");
        }
        if (branchName == null || branchName.trim().isEmpty()) {
            throw new IllegalArgumentException("Tên chi nhánh không được để trống.");
        }
        String codeClean = branchCode.trim().toUpperCase();
        String nameClean = branchName.trim();
        String addrClean = (address == null || address.trim().isEmpty()) ? "TP.HCM" : address.trim();
        String msg = runTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM dbo.Branches WHERE BranchCode = ? OR BranchName = ?")) {
                ps.setString(1, codeClean);
                ps.setString(2, nameClean);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        throw new IllegalArgumentException("Mã hoặc tên chi nhánh đã tồn tại.");
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO dbo.Branches (BranchCode, BranchName, Address) VALUES (?, ?, ?)")) {
                ps.setString(1, codeClean);
                ps.setString(2, nameClean);
                ps.setString(3, addrClean);
                ps.executeUpdate();
            }
            return actor.fullName + " đã mở chi nhánh mới: " + nameClean + " (" + codeClean + ")";
        });
        cachedBranches = null;
        return msg;
    }

    // Đánh dấu toàn bộ thông báo của người dùng hiện tại là đã đọc
    @Override
    public String findEmailByRegistrationId(int registrationId) throws Exception {
        String sql = "SELECT u.Email FROM dbo.ShiftRegistrations r JOIN dbo.Users u ON r.UserId = u.UserId WHERE r.RegistrationId = ?";
        return runRead(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, registrationId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            }
        });
    }

    @Override
    public String markNotificationsRead(User actor) throws Exception {
        return runTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE dbo.Notifications SET IsRead = 1 WHERE UserId = ? AND IsRead = 0")) {
                ps.setInt(1, actor.userId);
                int n = ps.executeUpdate();
                return "Đã đánh dấu đã đọc " + n + " thông báo.";
            }
        });
    }

    private static class SnapshotData {
        List<OptionItem> branches = new ArrayList<>();
        List<OptionItem> positions = new ArrayList<>();
        List<Shift> shifts = new ArrayList<>();
        List<RegRow> registrations = new ArrayList<>();
        List<HistRow> history = new ArrayList<>();
        List<StaffWorkload> workloads = new ArrayList<>();
    }

    private static class RegRow {
        final Registration reg;
        final int shiftBranchId;
        RegRow(Registration reg, int shiftBranchId) {
            this.reg = reg;
            this.shiftBranchId = shiftBranchId;
        }
    }

    private static class HistRow {
        final HistoryLog log;
        final int shiftBranchId;
        final int actorUserId;
        final Integer regUserId;
        HistRow(HistoryLog log, int shiftBranchId, int actorUserId, Integer regUserId) {
            this.log = log;
            this.shiftBranchId = shiftBranchId;
            this.actorUserId = actorUserId;
            this.regUserId = regUserId;
        }
    }

    private static class TimeWindow {
        final String date;
        final String start;
        final String end;
        TimeWindow(String date, String start, String end) {
            this.date = date;
            this.start = start;
            this.end = end;
        }
    }

    private static class CandidatePick {
        final StaffWorkload staff;
        final int tier;
        final int loadShifts;
        final double loadHours;
        final String matchReason;
        CandidatePick(StaffWorkload staff, int tier, int loadShifts, double loadHours, String matchReason) {
            this.staff = staff;
            this.tier = tier;
            this.loadShifts = loadShifts;
            this.loadHours = loadHours;
            this.matchReason = matchReason;
        }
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
