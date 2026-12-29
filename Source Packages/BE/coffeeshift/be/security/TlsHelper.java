package coffeeshift.be.security;

import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.util.List;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

// Tự động tạo chứng chỉ TLS PKCS12 cục bộ bằng keytool của JDK và dựng SSLContext cho wss:// & https://
public final class TlsHelper {
    public static final String DEFAULT_KEYSTORE = "server_keystore.p12";
    public static final String DEFAULT_STOREPASS = "saigonbrew2026";

    private TlsHelper() {}

    // Đảm bảo file keystore tồn tại (tự sinh bằng keytool nếu chưa có) và trả về SSLContext sẵn sàng
    public static SSLContext createOrLoadSslContext(String keystorePath, String password, List<String> sanIps) throws Exception {
        String path = (keystorePath == null || keystorePath.isBlank()) ? DEFAULT_KEYSTORE : keystorePath.trim();
        String pass = (password == null || password.isBlank()) ? DEFAULT_STOREPASS : password;
        File ksFile = new File(path);
        if (!ksFile.exists()) {
            generateSelfSignedKeystore(ksFile, pass, sanIps);
        }
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (FileInputStream fis = new FileInputStream(ksFile)) {
            ks.load(fis, pass.toCharArray());
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pass.toCharArray());
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);

        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
        return ctx;
    }

    // Gọi công cụ keytool đi kèm JDK để tạo chứng chỉ tự ký có SAN gồm localhost + IP LAN
    private static void generateSelfSignedKeystore(File target, String pass, List<String> sanIps) throws Exception {
        String javaHome = System.getProperty("java.home");
        File keytool = new File(javaHome, "bin/keytool.exe");
        if (!keytool.exists()) {
            keytool = new File(javaHome, "bin/keytool");
        }
        StringBuilder san = new StringBuilder("DNS:localhost,IP:127.0.0.1");
        if (sanIps != null) {
            for (String ip : sanIps) {
                if (ip != null && !ip.isBlank() && !ip.equals("127.0.0.1")) {
                    if (ip.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")) {
                        san.append(",IP:").append(ip);
                    } else {
                        san.append(",DNS:").append(ip);
                    }
                }
            }
        }
        ProcessBuilder pb = new ProcessBuilder(
                keytool.getAbsolutePath(),
                "-genkeypair",
                "-alias", "saigonbrew",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-storetype", "PKCS12",
                "-keystore", target.getAbsolutePath(),
                "-storepass", pass,
                "-validity", "365",
                "-dname", "CN=SaigonBrewShift, OU=IT, O=SaigonBrewCoffee, L=HCMC, C=VN",
                "-ext", "SAN=" + san
        );
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String output = new String(p.getInputStream().readAllBytes());
        int code = p.waitFor();
        if (code != 0 || !target.exists()) {
            throw new IllegalStateException("Khong the tao chung chi TLS bang keytool (exit " + code + "): " + output);
        }
    }
}
