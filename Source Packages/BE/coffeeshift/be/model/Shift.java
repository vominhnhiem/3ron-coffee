package coffeeshift.be.model;

// Lớp dữ liệu Ca trực của chuỗi quán cà phê (map từ bảng Shifts kết hợp Branches & Positions)
public class Shift {
    public int shiftId;
    public int branchId;
    public String branchName;
    public int positionId;
    public String positionName;
    public long hourlyRate;
    public String shiftDate;    // Định dạng yyyy-MM-dd
    public String shiftName;    // Ví dụ: Ca Sáng - Pha chế Q1
    public String startTime;    // Định dạng HH:mm
    public String endTime;      // Định dạng HH:mm
    public int maxSlots;
    public int approvedCount;   // Số nhân viên đã được duyệt vào ca
    public int pendingCount;    // Số lượt đang chờ quản lý duyệt
    public String status;       // OPEN, FULL, CLOSED
    public String createdByName;

    public Shift() {}

    // Tính số slot còn trống (tính cả lượt đã duyệt và đang chờ duyệt để tránh vượt định mức)
    public int getRemainingSlots() {
        return Math.max(0, maxSlots - (approvedCount + pendingCount));
    }
}
