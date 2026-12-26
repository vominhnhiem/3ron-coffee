package coffeeshift.be.model;

import java.util.ArrayList;
import java.util.List;

// Gói dữ liệu tổng hợp cho Dashboard (gửi 1 lần giúp các Client đồng bộ bảng & thống kê tức thì)
public class DashboardData {
    public List<Shift> shifts = new ArrayList<>();
    public List<Registration> registrations = new ArrayList<>();
    public List<HistoryLog> history = new ArrayList<>();
    public List<OptionItem> branches = new ArrayList<>();
    public List<OptionItem> positions = new ArrayList<>();
    public List<StaffWorkload> workloads = new ArrayList<>();

    // Chỉ số KPI tổng quan trên Dashboard Lãnh đạo & Quản lý
    public int totalShifts;
    public int openShifts;
    public int totalRegistrations;
    public int pendingRegistrations;
    public double fillRatePercent;
    public int onlineClients;

    // Mục chọn gọn (dùng cho ComboBox Chi nhánh / Vị trí)
    public static class OptionItem {
        public int id;
        public String name;

        public OptionItem() {}
        public OptionItem(int id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    // Thống kê khối lượng ca làm của từng nhân viên (phục vụ tối ưu phân phối, tránh quá tải)
    public static class StaffWorkload {
        public int userId;
        public String fullName;
        public String branchName;
        public String positionName;
        public int approvedShifts;
        public int pendingShifts;
        public double totalHours;
        public String balanceStatus; // Thiếu ca / Cân bằng / Cao tải
    }
}
