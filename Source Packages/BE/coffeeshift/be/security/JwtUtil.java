package coffeeshift.be.security;

import coffeeshift.be.model.User;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// Cấp phát và xác thực JWT chuẩn HS256 (HMAC-SHA256) bằng JDK thuần — không cần thư viện ngoài
public final class JwtUtil {
    private static final Gson GSON = new Gson();
    private static final Base64.Encoder B64_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64_DEC = Base64.getUrlDecoder();
    private static final long DEFAULT_TTL_SECONDS = 24L * 3600L; // 24 giờ

    private JwtUtil() {}

    // Kết quả giải mã JWT hợp lệ
    public static class Claims {
        public int userId;
        public String username;
        public String roleCode;
        public long iat;
        public long exp;
    }

    // Ký phát hành JWT chứa userId, username, roleCode và thời điểm hết hạn
    public static String sign(User user, String secret) {
        return sign(user, secret, DEFAULT_TTL_SECONDS);
    }

    // Ký phát hành token JWT HS256 (mặc định hết hạn sau 24 giờ)
    public static String sign(User user, String secret, long ttlSeconds) {
        return signAt(user, secret, System.currentTimeMillis() / 1000L, ttlSeconds);
    }

    // Ký phát hành token JWT HS256 với mốc iat chỉ định (dùng khi xoay token ngay sau đổi mật khẩu)
    public static String signAt(User user, String secret, long iatSeconds, long ttlSeconds) {
        JsonObject header = new JsonObject();
        header.addProperty("alg", "HS256");
        header.addProperty("typ", "JWT");

        JsonObject payload = new JsonObject();
        payload.addProperty("sub", user.userId);
        payload.addProperty("usr", user.username);
        payload.addProperty("role", user.roleCode);
        payload.addProperty("iat", iatSeconds);
        payload.addProperty("exp", iatSeconds + ttlSeconds);

        String h = B64_ENC.encodeToString(GSON.toJson(header).getBytes(StandardCharsets.UTF_8));
        String p = B64_ENC.encodeToString(GSON.toJson(payload).getBytes(StandardCharsets.UTF_8));
        String sig = hmacSha256(h + "." + p, secret);
        return h + "." + p + "." + sig;
    }

    // Kiểm tra chữ ký HMAC-SHA256 và hạn dùng exp; trả về null nếu token sai hoặc hết hạn
    public static Claims verify(String token, String secret) {
        if (token == null || secret == null || secret.isEmpty()) {
            return null;
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            String expectedSig = hmacSha256(parts[0] + "." + parts[1], secret);
            if (!MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    parts[2].getBytes(StandardCharsets.UTF_8))) {
                return null;
            }
            String json = new String(B64_DEC.decode(parts[1]), StandardCharsets.UTF_8);
            JsonObject obj = GSON.fromJson(json, JsonObject.class);
            if (obj == null || !obj.has("sub") || !obj.has("exp")) {
                return null;
            }
            long now = System.currentTimeMillis() / 1000L;
            long exp = obj.get("exp").getAsLong();
            if (now >= exp) {
                return null;
            }
            Claims c = new Claims();
            c.userId = obj.get("sub").getAsInt();
            c.username = obj.has("usr") ? obj.get("usr").getAsString() : "";
            c.roleCode = obj.has("role") ? obj.get("role").getAsString() : "";
            c.iat = obj.has("iat") ? obj.get("iat").getAsLong() : 0L;
            c.exp = exp;
            return c;
        } catch (Exception ex) {
            return null;
        }
    }

    // Tính chữ ký HMAC-SHA256 bằng JDK thuần (không cần thư viện ngoài)
    private static String hmacSha256(String data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return B64_ENC.encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new RuntimeException("Loi ky JWT HMAC-SHA256", ex);
        }
    }
}
