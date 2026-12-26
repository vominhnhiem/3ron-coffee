package coffeeshift.be.db;

import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.User;

// Giao diện lưu trữ dữ liệu ca trực (mặc định dùng SqlServerShiftStore kết nối SQL Server chuẩn 3NF)
public interface ShiftStore {
    String getStorageLabel();

    User authenticate(String username, String plainPassword) throws Exception;

    DashboardData loadDashboardData(User requester, int onlineClients) throws Exception;

    String createShift(User actor, int branchId, int positionId, String shiftDate,
                       String shiftName, String startTime, String endTime, int maxSlots) throws Exception;

    String updateShiftStatus(User actor, int shiftId, String newStatus) throws Exception;

    String registerShift(User actor, int shiftId, String note) throws Exception;

    String cancelRegistration(User actor, int registrationId) throws Exception;

    String reviewRegistration(User actor, int registrationId, boolean approve, String note) throws Exception;

    String suggestOptimalShifts(User actor) throws Exception;

    String buildAutoBalanceReport(User actor) throws Exception;
}
