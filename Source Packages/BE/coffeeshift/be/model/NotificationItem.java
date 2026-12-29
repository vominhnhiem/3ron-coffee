package coffeeshift.be.model;

// Thông báo lưu trong CSDL để người dùng offline mở lại Web vẫn nhận đủ
public class NotificationItem {
    public int notificationId;
    public int userId;
    public String title;
    public String body;
    public boolean read;
    public String createdAt;

    public NotificationItem() {}
}
