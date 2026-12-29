package coffeeshift.be.fx;

// Lớp khởi chạy chính không kế thừa Application để bấm Run (F6) trên NetBeans chạy thẳng JavaFX 25 không cần module-path
public class ServerFxLauncher {
    // Điểm khởi chạy chương trình
    public static void main(String[] args) {
        ServerFxApp.launchApp(args);
    }
}
