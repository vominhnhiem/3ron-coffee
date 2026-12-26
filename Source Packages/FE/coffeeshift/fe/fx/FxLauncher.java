package coffeeshift.fe.fx;

import javafx.application.Application;

// Lớp khởi chạy JavaFX độc lập (không kế thừa Application để chạy trực tiếp trên classpath chuẩn ở NetBeans/JDK 25)
public class FxLauncher {
    public static void main(String[] args) {
        Application.launch(FxApp.class, args);
    }
}
