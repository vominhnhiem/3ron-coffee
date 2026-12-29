package coffeeshift.be.model;

// Yêu cầu đổi ca / nhượng ca giữa nhân viên và phê duyệt bởi Quản lý
public class ShiftSwap {
    public int swapId;
    public int registrationId;
    public int shiftId;
    public String shiftName;
    public String branchName;
    public String positionName;
    public String shiftDate;
    public String startTime;
    public String endTime;
    public int requesterUserId;
    public String requesterName;
    public Integer targetUserId;
    public String targetName;
    public String reason;
    public String status; // OPEN, ACCEPTED, APPROVED, REJECTED, CANCELLED
    public String reviewedByName;
    public String createdAt;

    public ShiftSwap() {}
}
