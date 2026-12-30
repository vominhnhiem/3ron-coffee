package coffeeshift.be.net;

import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.User;
import com.google.gson.Gson;
import java.util.List;

// Gói tin JSON chuẩn trao đổi giữa WebSocket Client và Server (V2: hỗ trợ JWT, Chấm công, Đổi ca, Quản lý User, Phân trang, Delta Sync)
public class WsMessage {
    private static final Gson GSON = new Gson();

    public String action;       // LOGIN, AUTH_TOKEN, GET_ALL_DATA, CREATE_SHIFT, CHECK_IN, CREATE_SWAP, CREATE_USER, CLONE_WEEK_SHIFTS, AUTO_ASSIGN_SHIFTS...
    public String status;       // OK, ERROR, EVENT
    public String message;      // Thông báo ngắn gửi cho người dùng

    // Dữ liệu xác thực & phiên JWT
    public String username;
    public String password;
    public String newPassword;
    public String token;        // JWT HS256 để khôi phục phiên sau khi mất mạng / khởi động lại Server

    // Dữ liệu nghiệp vụ ca trực & đăng ký
    public int shiftId;
    public int registrationId;
    public int swapId;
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

    // Dữ liệu nghiệp vụ V2: Đổi ca, Quản lý nhân viên, Nhân bản tuần, Phân trang
    public Integer targetUserId;
    public String fullName;
    public String phone;
    public String email;
    public String roleCode;
    public boolean active = true;
    public String weekStartDate; // YYYY-MM-DD (Thứ 2 của tuần nguồn để nhân bản sang +7 ngày)
    public String branchCode;    // Mã chi nhánh mới (VD: CN_Q7)
    public String branchName;    // Tên chi nhánh mới (VD: baron-coffee - Quận 7)
    public String address;       // Địa chỉ chi nhánh mới
    public int page = 1;
    public int pageSize = 30;
    public boolean demoTimeEnabled; // Bật/tắt Chế độ Giả lập thời gian demo
    public String demoDateTime;     // Mốc thời gian giả lập (yyyy-MM-ddTHH:mm)

    // Dữ liệu Chatbot Baron AI (tích hợp Gemini API ở Backend)
    public String aiPrompt;
    public String aiHistory;
    public List<Integer> suggestedShiftIds;
    public boolean aiPoweredByGemini;

    // Dữ liệu phản hồi từ Server
    public User user;
    public DashboardData dashboard;
    public String textResult;

    public WsMessage() {}

    public WsMessage(String action) {
        this.action = action;
    }

    // Chuyển đối tượng gói tin WsMessage sang chuỗi JSON
    public String toJson() {
        return GSON.toJson(this);
    }

    // Giải mã chuỗi JSON nhận từ WebSocket thành đối tượng WsMessage
    public static WsMessage fromJson(String json) {
        return GSON.fromJson(json, WsMessage.class);
    }

    // Tạo nhanh gói tin phản hồi kèm action, status và message
    public static WsMessage response(String action, String status, String message) {
        WsMessage m = new WsMessage(action);
        m.status = status;
        m.message = message;
        return m;
    }
}
