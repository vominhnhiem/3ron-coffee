package coffeeshift.be.model;

// Lớp dữ liệu Đăng ký ca trực của nhân viên (map từ bảng ShiftRegistrations)
public class Registration {
    public int registrationId;
    public int shiftId;
    public String shiftName;
    public String branchName;
    public String positionName;
    public String shiftDate;
    public String startTime;
    public String endTime;
    public int userId;
    public String fullName;
    public String status;         // PENDING, APPROVED, REJECTED, CANCELLED
    public String note;
    public String registeredAt;
    public String reviewedByName;

    public Registration() {}
}
