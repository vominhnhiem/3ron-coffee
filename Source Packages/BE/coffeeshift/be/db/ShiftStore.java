package coffeeshift.be.db;

import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.User;

// Giao diện lưu trữ dữ liệu ca trực V2 (mặc định SqlServerShiftStore kết nối SQL Server chuẩn 3NF 10 bảng)
public interface ShiftStore {
    String getStorageLabel();

    User authenticate(String username, String plainPassword) throws Exception;

    // Tra cứu lại người dùng đang hoạt động từ userId trong JWT (phục hồi phiên sau khi restart Server)
    User findActiveUserById(int userId) throws Exception;

    DashboardData loadDashboardData(User requester, int onlineClients) throws Exception;

    // Tải gói dữ liệu tổng hợp Dashboard theo quyền người dùng và phân trang
    default DashboardData loadDashboardData(User requester, int onlineClients, int page, int pageSize) throws Exception {
        return loadDashboardData(requester, onlineClients);
    }

    // Tải sẵn Dashboard theo quyền cho nhiều Client cùng lúc từ 1 snapshot để tối ưu Broadcast
    default java.util.Map<Integer, DashboardData> loadDashboardsForUsers(java.util.Collection<User> users, int onlineClients) throws Exception {
        java.util.Map<Integer, DashboardData> result = new java.util.HashMap<>();
        for (User u : users) {
            if (u != null && !result.containsKey(u.userId)) {
                result.put(u.userId, loadDashboardData(u, onlineClients));
            }
        }
        return result;
    }

    String createShift(User actor, int branchId, int positionId, String shiftDate,
                       String shiftName, String startTime, String endTime, int maxSlots) throws Exception;

    String updateShift(User actor, int shiftId, int branchId, int positionId, String shiftDate,
                       String shiftName, String startTime, String endTime, int maxSlots) throws Exception;

    String updateShiftStatus(User actor, int shiftId, String newStatus) throws Exception;

    String registerShift(User actor, int shiftId, String note) throws Exception;

    String cancelRegistration(User actor, int registrationId) throws Exception;

    String reviewRegistration(User actor, int registrationId, boolean approve, String note) throws Exception;

    String suggestOptimalShifts(User actor) throws Exception;

    String buildAutoBalanceReport(User actor) throws Exception;

    // === 4 NGHIỆP VỤ MỞ RỘNG V2 ===

    // 1. Chấm công Check-in / Check-out
    String checkIn(User actor, int registrationId, String note) throws Exception;

    String checkOut(User actor, int registrationId, String note) throws Exception;

    // 2. Đổi ca / Nhượng ca (Shift Swap)
    String createSwapRequest(User actor, int registrationId, Integer targetUserId, String reason) throws Exception;

    String acceptSwapRequest(User actor, int swapId) throws Exception;

    String reviewSwapRequest(User actor, int swapId, boolean approve) throws Exception;

    String cancelSwapRequest(User actor, int swapId) throws Exception;

    // 3. Quản lý nhân viên (CRUD) & Đổi mật khẩu
    String createUser(User actor, String username, String plainPassword, String fullName,
                      String phone, String email, String roleCode, Integer branchId, Integer positionId) throws Exception;

    String updateUser(User actor, int targetUserId, String fullName, String phone,
                      String email, String roleCode, Integer branchId, Integer positionId) throws Exception;

    String toggleUserActive(User actor, int targetUserId, boolean active) throws Exception;

    String changePassword(User actor, String oldPassword, String newPassword) throws Exception;

    // 4. Nhân bản lịch tuần (+7 ngày) & Tự động xếp ca (Auto-Assign)
    String cloneWeekShifts(User actor, String weekStartDate, Integer branchId) throws Exception;

    String autoAssignShifts(User actor, Integer branchId) throws Exception;

    // 5. Thêm chi nhánh mới (chỉ Lãnh đạo chuỗi) & Đánh dấu đã đọc thông báo
    String createBranch(User actor, String branchCode, String branchName, String address) throws Exception;

    String markNotificationsRead(User actor) throws Exception;

    // Tra cứu email của nhân viên theo mã đơn đăng ký (phục vụ gửi email SMTP tự động khi duyệt/từ chối ca)
    default String findEmailByRegistrationId(int registrationId) throws Exception {
        return null;
    }

    // Đóng kết nối CSDL khi dừng Server để giải phóng tài nguyên
    default void close() {
    }
}
