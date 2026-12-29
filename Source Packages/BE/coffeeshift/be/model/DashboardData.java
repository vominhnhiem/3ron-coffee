package coffeeshift.be.model;

import java.util.ArrayList;
import java.util.List;

// Gói dữ liệu tổng hợp cho Dashboard (hỗ trợ cả đồng bộ toàn phần SYNC_DATA và đồng bộ gọn DELTA_SYNC + phân trang)
public class DashboardData {
    public List<Shift> shifts = new ArrayList<>();
    public List<Registration> registrations = new ArrayList<>();
    public List<HistoryLog> history = new ArrayList<>();
    public List<OptionItem> branches = new ArrayList<>();
    public List<OptionItem> positions = new ArrayList<>();
    public List<StaffWorkload> workloads = new ArrayList<>();

    // Dữ liệu mở rộng V2: chấm công, đổi ca, danh sách nhân viên và thông báo offline
    public List<AttendanceRecord> attendances = new ArrayList<>();
    public List<ShiftSwap> swaps = new ArrayList<>();
    public List<User> users = new ArrayList<>();
    public List<NotificationItem> notifications = new ArrayList<>();

    // Phân trang lịch sử (Audit Log)
    public int historyPage = 1;
    public int historyPageSize = 30;
    public int historyTotal = 0;

    // Thông tin Delta Sync (cho biết phần nào vừa thay đổi để UI chỉ cập nhật nhẹ)
    public String deltaScope; // FULL, SHIFTS, REGISTRATIONS, ATTENDANCE, SWAPS, USERS, NOTIFICATIONS

    // Chỉ số KPI tổng quan trên Dashboard Lãnh đạo & Quản lý
    public int totalShifts;
    public int openShifts;
    public int totalRegistrations;
    public int pendingRegistrations;
    public int openSwaps;
    public int activeCheckIns;
    public int unreadNotifications;
    public double fillRatePercent;
    public int onlineClients;
    public boolean demoTimeEnabled;
    public String demoDateTime;

    // Mục chọn gọn (dùng cho ComboBox Chi nhánh / Vị trí)
    public static class OptionItem {
        public int id;
        public String name;

        public OptionItem() {}
        public OptionItem(int id, String name) {
            this.id = id;
            this.name = name;
        }

        // Trả tên hiển thị để gắn trực tiếp vào ComboBox / Dropdown
        @Override
        public String toString() {
            return name;
        }
    }

    // Thống kê khối lượng ca làm của từng nhân viên (phục vụ tối ưu phân phối, tránh quá tải)
    public static class StaffWorkload {
        public int userId;
        public String fullName;
        public Integer branchId;
        public String branchName;
        public Integer positionId;
        public String positionName;
        public int approvedShifts;
        public int pendingShifts;
        public double totalHours;
        public String balanceStatus; // Thiếu ca / Cân bằng / Cao tải
    }
}
