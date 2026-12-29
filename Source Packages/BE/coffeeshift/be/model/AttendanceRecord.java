package coffeeshift.be.model;

// Bản ghi chấm công thực tế (Check-in / Check-out, đi trễ, giờ công & ước tính lương)
public class AttendanceRecord {
    public int attendanceId;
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
    public String checkInAt;
    public String checkOutAt;
    public int lateMinutes;
    public double workedHours;
    public double hourlyRate;
    public double estimatedPay;
    public String status; // CHECKED_IN, COMPLETED
    public String note;

    public AttendanceRecord() {}
}
