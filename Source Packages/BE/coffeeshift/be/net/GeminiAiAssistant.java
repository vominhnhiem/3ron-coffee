package coffeeshift.be.net;

import coffeeshift.be.db.DbConfig;
import coffeeshift.be.model.AttendanceRecord;
import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.Registration;
import coffeeshift.be.model.Shift;
import coffeeshift.be.model.User;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Trợ lý Chatbot Baron AI chạy ở Backend Java:
// Gọi Gemini REST API qua HTTPS (java.net.http.HttpClient) kèm ngữ cảnh CSDL thật theo quyền RBAC,
// không lộ API Key ra trình duyệt và có chế độ dự phòng nội bộ khi chạy Offline/chưa cấu hình key.
public class GeminiAiAssistant {
    private static final Gson GSON = new Gson();
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Pattern SHIFT_ID_MARKER = Pattern.compile("\\[SHIFT_IDS:([0-9,\\s]*)\\]");
    private static final String FALLBACK_MODEL = "gemini-3.8-flash";

    private final DbConfig config;
    private final Consumer<String> logger;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public static class AiReply {
        public String text;
        public List<Integer> suggestedShiftIds = new ArrayList<>();
        public boolean poweredByGemini;
    }

    public GeminiAiAssistant(DbConfig config, Consumer<String> logger) {
        this.config = config;
        this.logger = logger;
    }

    // Kiểm tra đã nạp GEMINI_API_KEY qua biến môi trường hoặc db.properties hay chưa
    public boolean isConfigured() {
        return config != null && config.geminiApiKey != null && !config.geminiApiKey.isBlank();
    }

    // Xử lý câu hỏi từ Chatbot Baron AI kèm dữ liệu ca trực/chấm công thực tế của người đang đăng nhập
    public AiReply ask(User actor, DashboardData snap, String rawPrompt, String historyJson) {
        String prompt = rawPrompt == null ? "" : rawPrompt.trim();
        if (prompt.isEmpty()) {
            AiReply r = new AiReply();
            r.text = "Xin chào " + actor.fullName + "! Mình là Baron AI. Bạn muốn tìm ca trống, gợi ý đăng ký ca hay xem lịch làm việc?";
            return r;
        }
        if (prompt.length() > 600) {
            prompt = prompt.substring(0, 600);
        }

        List<Shift> registerableShifts = findRegisterableOpenShifts(actor, snap);

        if (isConfigured()) {
            String systemPrompt = buildSystemContext(actor, snap, registerableShifts);
            String primaryModel = (config.geminiModel == null || config.geminiModel.isBlank())
                    ? "gemini-3.5-flash-lite" : config.geminiModel.trim();
            try {
                String rawText = callGeminiWithRetry(primaryModel, systemPrompt, historyJson, prompt);
                AiReply reply = parseGeminiOutput(rawText, registerableShifts);
                reply.poweredByGemini = true;
                if (logger != null) {
                    logger.accept("[AI] Gemini (" + primaryModel + ") đã phản hồi cho " + actor.fullName);
                }
                return reply;
            } catch (Exception ex) {
                if (logger != null) {
                    logger.accept("[AI] Gọi Gemini thất bại (" + ex.getMessage() + ") -> chuyển sang trả lời nội bộ.");
                }
            }
        }
        return buildLocalFallbackReply(actor, snap, prompt, registerableShifts);
    }

    // Gửi request HTTPS POST chuẩn JSON tới Gemini REST API (thử model dự phòng nếu 404/503)
    private String callGeminiWithRetry(String primaryModel, String systemContext, String historyJson, String prompt) throws Exception {
        try {
            return invokeGeminiModel(primaryModel, systemContext, historyJson, prompt);
        } catch (Exception firstErr) {
            if (!FALLBACK_MODEL.equalsIgnoreCase(primaryModel)) {
                return invokeGeminiModel(FALLBACK_MODEL, systemContext, historyJson, prompt);
            }
            throw firstErr;
        }
    }

    // Thực thi 1 cuộc gọi HTTPS tới generativelanguage.googleapis.com bằng x-goog-api-key header
    private String invokeGeminiModel(String model, String systemContext, String historyJson, String prompt) throws Exception {
        JsonObject payload = new JsonObject();

        JsonObject sysInst = new JsonObject();
        JsonArray sysParts = new JsonArray();
        JsonObject sysPart = new JsonObject();
        sysPart.addProperty("text", systemContext);
        sysParts.add(sysPart);
        sysInst.add("parts", sysParts);
        payload.add("system_instruction", sysInst);

        JsonArray contents = new JsonArray();
        appendCompactHistory(contents, historyJson);

        JsonObject userTurn = new JsonObject();
        userTurn.addProperty("role", "user");
        JsonArray userParts = new JsonArray();
        JsonObject userPart = new JsonObject();
        userPart.addProperty("text", prompt);
        userParts.add(userPart);
        userTurn.add("parts", userParts);
        contents.add(userTurn);
        payload.add("contents", contents);

        JsonObject genCfg = new JsonObject();
        genCfg.addProperty("temperature", 0.35);
        genCfg.addProperty("maxOutputTokens", 520);
        payload.add("generationConfig", genCfg);

        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(18))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("x-goog-api-key", config.geminiApiKey.trim())
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(payload), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + resp.statusCode());
        }

        JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
        JsonArray candidates = root.getAsJsonArray("candidates");
        if (candidates == null || candidates.isEmpty()) {
            throw new IllegalStateException("Gemini không trả về nội dung.");
        }
        JsonObject content = candidates.get(0).getAsJsonObject().getAsJsonObject("content");
        JsonArray parts = content != null ? content.getAsJsonArray("parts") : null;
        if (parts == null || parts.isEmpty()) {
            throw new IllegalStateException("Gemini trả về rỗng.");
        }
        StringBuilder sb = new StringBuilder();
        for (JsonElement p : parts) {
            JsonObject po = p.getAsJsonObject();
            if (po.has("text")) {
                sb.append(po.get("text").getAsString());
            }
        }
        String out = sb.toString().trim();
        if (out.isEmpty()) {
            throw new IllegalStateException("Gemini trả về chuỗi trắng.");
        }
        return out;
    }

    // Ghép tối đa 6 lượt hội thoại gần nhất để Baron AI nhớ ngữ cảnh trò chuyện
    private void appendCompactHistory(JsonArray contents, String historyJson) {
        if (historyJson == null || historyJson.isBlank()) return;
        try {
            JsonElement el = JsonParser.parseString(historyJson);
            if (!el.isJsonArray()) return;
            JsonArray arr = el.getAsJsonArray();
            int start = Math.max(0, arr.size() - 6);
            for (int i = start; i < arr.size(); i++) {
                JsonObject item = arr.get(i).getAsJsonObject();
                String role = item.has("role") ? item.get("role").getAsString() : "user";
                String text = item.has("text") ? item.get("text").getAsString().trim() : "";
                if (text.isEmpty()) continue;
                if (text.length() > 300) text = text.substring(0, 300);
                JsonObject turn = new JsonObject();
                turn.addProperty("role", "model".equals(role) ? "model" : "user");
                JsonArray parts = new JsonArray();
                JsonObject part = new JsonObject();
                part.addProperty("text", text);
                parts.add(part);
                turn.add("parts", parts);
                contents.add(turn);
            }
        } catch (Exception ignored) {
        }
    }

    // Lọc danh sách các ca đang mở, chưa quá hạn và người dùng hiện tại chưa đăng ký
    private List<Shift> findRegisterableOpenShifts(User actor, DashboardData snap) {
        List<Shift> out = new ArrayList<>();
        if (snap == null || snap.shifts == null) return out;

        Set<Integer> myActiveShiftIds = new HashSet<>();
        if (snap.registrations != null) {
            for (Registration r : snap.registrations) {
                if (r.userId == actor.userId && ("PENDING".equals(r.status) || "APPROVED".equals(r.status))) {
                    myActiveShiftIds.add(r.shiftId);
                }
            }
        }
        String today = DbConfig.nowVn().toLocalDate().toString();
        for (Shift s : snap.shifts) {
            if (!"OPEN".equalsIgnoreCase(s.status)) continue;
            if (s.getRemainingSlots() <= 0) continue;
            if (s.shiftDate != null && s.shiftDate.compareTo(today) < 0) continue;
            if (myActiveShiftIds.contains(s.shiftId)) continue;
            out.add(s);
        }
        return out;
    }

    // Tạo System Prompt chứa dữ liệu thật từ SQL Server theo đúng quyền RBAC của người hỏi
    private String buildSystemContext(User actor, DashboardData snap, List<Shift> openShifts) {
        LocalDateTime now = DbConfig.nowVn();
        StringBuilder sb = new StringBuilder();
        sb.append("Bạn là Baron AI — trợ lý ảo thông minh gắn với linh vật Baron 3D của chuỗi quán cà phê baron-coffee.\n");
        sb.append("Phong cách: Trả lời bằng tiếng Việt ngắn gọn, rõ ràng, thân thiện, dùng gạch đầu dòng (-) khi liệt kê.\n");
        sb.append("Quy tắc quan trọng:\n");
        sb.append("1. Chỉ trả lời dựa trên dữ liệu thực tế bên dưới; không bịa ra ca trực hoặc tên nhân viên không có.\n");
        sb.append("2. Khi tìm ca trống, gợi ý ca hoặc người dùng muốn đăng ký ca, hãy liệt kê tên ca, ngày, giờ, chi nhánh, vị trí và CUỐI CÙNG thêm đúng 1 dòng thẻ máy đọc: [SHIFT_IDS:id1,id2] (tối đa 4 ID từ danh sách CA ĐANG MỞ CÒN SLOT bên dưới) để giao diện hiện nút bấm Đăng ký ngay.\n");
        sb.append("3. Nếu người dùng chỉ hỏi thông tin chung/lịch đã đăng ký/hướng dẫn sử dụng và không cần nút đăng ký ca thì KHÔNG cần ghi [SHIFT_IDS:...].\n\n");

        sb.append("=== THÔNG TIN PHIÊN HIỆN TẠI ===\n");
        sb.append("Thời gian hệ thống (VN UTC+7): ").append(now.format(DT_FMT))
                .append(DbConfig.isDemoClockEnabled() ? " (Chế độ Demo giờ)" : " (Giờ thực)").append('\n');
        sb.append("Người dùng: ").append(actor.fullName)
                .append(" | Vai trò: ").append(actor.roleName).append(" (").append(actor.roleCode).append(")")
                .append(" | Chi nhánh: ").append(actor.branchName == null ? "Toàn chuỗi" : actor.branchName)
                .append(" | Vị trí chính: ").append(actor.positionName == null ? "Quản trị" : actor.positionName).append('\n');

        if (snap != null) {
            sb.append(String.format("Tổng quan: %d ca trực (%d đang mở), %d đơn chờ duyệt, %d người đang check-in, tỷ lệ lấp đầy %.1f%%.\n\n",
                    snap.totalShifts, snap.openShifts, snap.pendingRegistrations, snap.activeCheckIns, snap.fillRatePercent));
        }

        sb.append("=== CA ĐANG MỞ CÒN SLOT (CÓ THỂ ĐĂNG KÝ) ===\n");
        if (openShifts.isEmpty()) {
            sb.append("(Hiện chưa có ca mở nào còn trống slot cho bạn.)\n");
        } else {
            int limit = Math.min(openShifts.size(), 25);
            for (int i = 0; i < limit; i++) {
                Shift s = openShifts.get(i);
                sb.append(String.format("- #%d | %s | %s | %s | %s %s-%s | Còn %d/%d slot | %,dđ/h\n",
                        s.shiftId, s.shiftName, s.branchName, s.positionName,
                        s.shiftDate, s.startTime, s.endTime, s.getRemainingSlots(), s.maxSlots, s.hourlyRate));
            }
        }

        sb.append("\n=== ĐƠN ĐĂNG KÝ & LỊCH CỦA ").append("NHAN_VIEN".equals(actor.roleCode) ? "BẠN" : "HỆ THỐNG").append(" ===\n");
        if (snap != null && snap.registrations != null && !snap.registrations.isEmpty()) {
            int count = 0;
            for (Registration r : snap.registrations) {
                if ("NHAN_VIEN".equals(actor.roleCode) && r.userId != actor.userId) continue;
                if (count >= 18) break;
                sb.append(String.format("- Đơn #%d | %s | %s (%s %s-%s) | %s | Trạng thái: %s\n",
                        r.registrationId, r.fullName, r.shiftName, r.shiftDate, r.startTime, r.endTime, r.branchName, r.status));
                count++;
            }
            if (count == 0) sb.append("(Chưa có đơn đăng ký nào.)\n");
        } else {
            sb.append("(Chưa có đơn đăng ký nào.)\n");
        }

        if (snap != null && snap.attendances != null && !snap.attendances.isEmpty()) {
            sb.append("\n=== CHẤM CÔNG GẦN ĐÂY ===\n");
            int count = 0;
            for (AttendanceRecord a : snap.attendances) {
                if ("NHAN_VIEN".equals(actor.roleCode) && a.userId != actor.userId) continue;
                if (count >= 10) break;
                sb.append(String.format("- %s | %s (%s) | Trễ %d phút | %.2fh | Lương tạm: %,.0fđ | %s\n",
                        a.fullName, a.shiftName, a.shiftDate, a.lateMinutes, a.workedHours, a.estimatedPay, a.status));
                count++;
            }
        }
        return sb.toString();
    }

    // Tách thẻ [SHIFT_IDS:...] ra khỏi câu trả lời Gemini và lọc chỉ giữ ID hợp lệ còn mở
    private AiReply parseGeminiOutput(String rawText, List<Shift> openShifts) {
        AiReply reply = new AiReply();
        Set<Integer> validIds = new HashSet<>();
        for (Shift s : openShifts) {
            validIds.add(s.shiftId);
        }

        Set<Integer> picked = new LinkedHashSet<>();
        Matcher m = SHIFT_ID_MARKER.matcher(rawText);
        while (m.find()) {
            String rawList = m.group(1);
            if (rawList != null && !rawList.isBlank()) {
                for (String tok : rawList.split(",")) {
                    try {
                        int id = Integer.parseInt(tok.trim());
                        if (validIds.contains(id) && picked.size() < 4) {
                            picked.add(id);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        reply.text = SHIFT_ID_MARKER.matcher(rawText).replaceAll("").trim();
        reply.suggestedShiftIds.addAll(picked);
        return reply;
    }

    // Chế độ trợ lý nội bộ khi chưa cấu hình GEMINI_API_KEY hoặc mất kết nối ra Internet
    private AiReply buildLocalFallbackReply(User actor, DashboardData snap, String prompt, List<Shift> openShifts) {
        AiReply reply = new AiReply();
        reply.poweredByGemini = false;
        String lower = prompt.toLowerCase();

        boolean askShifts = lower.contains("ca") || lower.contains("đăng ký") || lower.contains("dang ky")
                || lower.contains("tìm") || lower.contains("tim") || lower.contains("gợi ý") || lower.contains("goi y")
                || lower.contains("trống") || lower.contains("trong") || lower.contains("lịch") || lower.contains("lich");

        if (askShifts) {
            List<Shift> matched = new ArrayList<>();
            for (Shift s : openShifts) {
                boolean branchOk = actor.branchId == null || actor.branchId == s.branchId;
                boolean posOk = actor.positionId == null || actor.positionId == s.positionId;
                if (lower.contains("sáng") && !s.shiftName.toLowerCase().contains("sáng")) continue;
                if (lower.contains("chiều") && !s.shiftName.toLowerCase().contains("chiều")) continue;
                if (lower.contains("tối") && !s.shiftName.toLowerCase().contains("tối")) continue;
                if (lower.contains("pha chế") && !s.positionName.toLowerCase().contains("pha chế")) continue;
                if (lower.contains("thu ngân") && !s.positionName.toLowerCase().contains("thu ngân")) continue;
                if (lower.contains("phục vụ") && !s.positionName.toLowerCase().contains("phục vụ")) continue;
                if (branchOk && posOk) matched.add(s);
            }
            if (matched.isEmpty()) {
                matched.addAll(openShifts);
            }
            if (matched.isEmpty()) {
                reply.text = "Hiện tại không có ca trực mở nào còn trống slot cho bạn. Bạn có thể kiểm tra lại ở tab Lịch tuần hoặc liên hệ Quản lý chi nhánh.";
            } else {
                StringBuilder sb = new StringBuilder("Mình tìm thấy các ca đang mở phù hợp cho bạn:\n");
                int limit = Math.min(4, matched.size());
                for (int i = 0; i < limit; i++) {
                    Shift s = matched.get(i);
                    sb.append(String.format("- #%d %s (%s • %s) — %s %s–%s (còn %d/%d slot)\n",
                            s.shiftId, s.shiftName, s.positionName, s.branchName,
                            s.shiftDate, s.startTime, s.endTime, s.getRemainingSlots(), s.maxSlots));
                    reply.suggestedShiftIds.add(s.shiftId);
                }
                sb.append("Bạn có thể bấm nút Đăng ký ngay ở các thẻ ca bên dưới!");
                reply.text = sb.toString();
            }
            return reply;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Chào ").append(actor.fullName).append("! Hiện hệ thống đang có ");
        if (snap != null) {
            sb.append(snap.openShifts).append(" ca đang mở, ")
                    .append(snap.pendingRegistrations).append(" đơn chờ duyệt và ")
                    .append(snap.activeCheckIns).append(" nhân sự đang trong ca.\n");
        }
        sb.append("- Bạn có thể hỏi mình: \"Tìm ca trống phù hợp cho tôi\", \"Đăng ký ca sáng\", hoặc \"Xem lịch làm của tôi\".");
        reply.text = sb.toString();
        return reply;
    }
}
