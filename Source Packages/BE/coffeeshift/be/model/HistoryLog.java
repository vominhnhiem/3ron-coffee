package coffeeshift.be.model;

// Lớp dữ liệu Lịch sử thao tác ca trực (map từ bảng ShiftHistory - Audit Log)
public class HistoryLog {
    public int historyId;
    public int shiftId;
    public String shiftName;
    public String actorName;
    public String actionType;   // CREATE_SHIFT, REGISTER_SHIFT, APPROVE_REG, REJECT_REG, CANCEL_REG, UPDATE_SHIFT
    public String oldStatus;
    public String newStatus;
    public String detail;
    public String createdAt;

    public HistoryLog() {}
}
