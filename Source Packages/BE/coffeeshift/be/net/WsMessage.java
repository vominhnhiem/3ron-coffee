package coffeeshift.be.net;

import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.User;
import com.google.gson.Gson;

// Gói tin JSON chuẩn trao đổi giữa WebSocket Client và Server (gọn, dễ đọc khi demo và vấn đáp)
public class WsMessage {
    private static final Gson GSON = new Gson();

    public String action;       // LOGIN, GET_ALL_DATA, CREATE_SHIFT, REGISTER_SHIFT, REVIEW_REGISTRATION, NOTIFICATION...
    public String status;       // OK, ERROR, EVENT
    public String message;      // Thông báo ngắn gửi cho người dùng

    // Dữ liệu đầu vào từ Client
    public String username;
    public String password;
    public int shiftId;
    public int registrationId;
    public int branchId;
    public int positionId;
    public String shiftDate;
    public String shiftName;
    public String startTime;
    public String endTime;
    public int maxSlots;
    public String newStatus;
    public String note;
    public boolean approve;

    // Dữ liệu phản hồi từ Server
    public User user;
    public DashboardData dashboard;
    public String textResult;

    public WsMessage() {}

    public WsMessage(String action) {
        this.action = action;
    }

    // Chuyển đối tượng gói tin sang chuỗi JSON để gửi qua WebSocket
    public String toJson() {
        return GSON.toJson(this);
    }

    // Giải mã chuỗi JSON nhận từ WebSocket thành đối tượng WsMessage
    public static WsMessage fromJson(String json) {
        return GSON.fromJson(json, WsMessage.class);
    }

    // Tạo nhanh gói tin phản hồi thành công hoặc lỗi
    public static WsMessage response(String action, String status, String message) {
        WsMessage m = new WsMessage(action);
        m.status = status;
        m.message = message;
        return m;
    }
}
