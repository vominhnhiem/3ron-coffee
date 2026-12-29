package coffeeshift.be.fx;

import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.RotateTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.scene.AmbientLight;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.PerspectiveCamera;
import javafx.scene.PointLight;
import javafx.scene.SceneAntialiasing;
import javafx.scene.SubScene;
import javafx.scene.image.Image;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.Cylinder;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.Sphere;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.transform.Rotate;
import javafx.util.Duration;

// Thành phần 3D thuần JavaFX 25: tách cà phê latte kèm đĩa lót, viền vàng, làn hơi bay lên và tương tác xoay chuột
public class CoffeeCup3D extends StackPane {
    private final Group spinGroup = new Group();
    private final Rotate userTiltX = new Rotate(24, Rotate.X_AXIS);
    private final Rotate userSpinY = new Rotate(0, Rotate.Y_AXIS);
    private RotateTransition autoSpin;
    private double anchorX;
    private double anchorY;
    private double startAngleX;
    private double startAngleY;

    private CoffeeCup3D(double width, double height, double scale, boolean interactive) {
        setPrefSize(width, height);
        setMinSize(width, height);
        setMaxSize(width, height);

        if (!Platform.isSupported(ConditionalFeature.SCENE3D)) {
            return;
        }

        Group root3D = buildSceneGraph(scale);
        SubScene subScene = new SubScene(root3D, width, height, true, SceneAntialiasing.BALANCED);
        subScene.setFill(Color.TRANSPARENT);
        // Cắt viền 2px để tránh vệt 1px ở mép khung SubScene MSAA trên nền tối
        subScene.setClip(new Rectangle(2, 2, Math.max(1, width - 4), Math.max(1, height - 4)));

        PerspectiveCamera camera = new PerspectiveCamera(true);
        camera.setTranslateZ(-245);
        camera.setNearClip(0.1);
        camera.setFarClip(1000.0);
        camera.setFieldOfView(34);
        subScene.setCamera(camera);

        getChildren().add(subScene);
        startAutoSpin();

        if (interactive) {
            installMouseRotation();
        }
    }

    // Tạo nhanh tách cà phê 3D với kích thước, tỷ lệ và chế độ xoay tương tác
    public static CoffeeCup3D create(double width, double height, double scale, boolean interactive) {
        return new CoffeeCup3D(width, height, scale, interactive);
    }

    // Dựng toàn bộ cụm mô hình 3D tách cà phê, đĩa lót, quai và ánh sáng
    private Group buildSceneGraph(double scale) {
        // 1. Chất liệu sứ kem, viền vàng caramel, cà phê espresso và crema latte
        PhongMaterial ceramicMat = new PhongMaterial(Color.web("#F7EFE6"));
        ceramicMat.setSpecularColor(Color.WHITE);
        ceramicMat.setSpecularPower(42);

        PhongMaterial goldMat = new PhongMaterial(Color.web("#D4A373"));
        goldMat.setSpecularColor(Color.web("#FFF3E0"));
        goldMat.setSpecularPower(64);

        PhongMaterial coffeeMat = new PhongMaterial(Color.web("#4A2511"));
        coffeeMat.setSpecularColor(Color.web("#B07D56"));
        coffeeMat.setSpecularPower(26);

        PhongMaterial cremaMat = new PhongMaterial(Color.web("#B87B49"));
        cremaMat.setSpecularColor(Color.web("#F6DEC2"));
        cremaMat.setSpecularPower(20);

        PhongMaterial foamMat = new PhongMaterial(Color.web("#F5E6D3"));
        foamMat.setSpecularColor(Color.WHITE);
        foamMat.setSpecularPower(16);

        // 2. Thân tách sứ (TriangleMesh quay tròn 48 cạnh, có lòng tách lõm xuống)
        double[][] cupProfile = {
            {0.0, 22.0},
            {23.0, 22.0},
            {28.0, 17.0},
            {35.0, 5.0},
            {40.0, -10.0},
            {42.0, -21.0},
            {41.0, -23.5},
            {38.0, -23.5},
            {37.0, -20.5},
            {34.0, -7.0},
            {27.0, 10.0},
            {0.0, 12.0}
        };
        MeshView cupBody = new MeshView(buildLatheMesh(cupProfile, 48));
        cupBody.setMaterial(ceramicMat);
        cupBody.setCullFace(CullFace.NONE);

        // 3. Vòng chỉ vàng caramel quanh miệng tách
        double[][] rimBandProfile = {
            {41.6, -20.0},
            {42.3, -21.6},
            {41.5, -23.2},
            {40.7, -21.6}
        };
        MeshView rimBand = new MeshView(buildLatheMesh(rimBandProfile, 48));
        rimBand.setMaterial(goldMat);
        rimBand.setCullFace(CullFace.NONE);

        // 4. Đĩa lót sứ + viền chỉ vàng
        double[][] saucerProfile = {
            {0.0, 26.5},
            {30.0, 26.5},
            {46.0, 24.5},
            {61.0, 18.5},
            {62.5, 16.5},
            {60.5, 15.8},
            {45.0, 21.5},
            {27.0, 22.8},
            {0.0, 22.8}
        };
        MeshView saucer = new MeshView(buildLatheMesh(saucerProfile, 48));
        saucer.setMaterial(ceramicMat);
        saucer.setCullFace(CullFace.NONE);

        double[][] saucerGoldProfile = {
            {59.8, 16.2},
            {62.2, 16.4},
            {61.2, 17.6}
        };
        MeshView saucerRim = new MeshView(buildLatheMesh(saucerGoldProfile, 48));
        saucerRim.setMaterial(goldMat);
        saucerRim.setCullFace(CullFace.NONE);

        // 5. Quai tách cong chữ C (ống tròn quét theo cung bên phải)
        MeshView handle = new MeshView(buildHandleMesh(22, 16, 4.1));
        handle.setMaterial(ceramicMat);
        handle.setCullFace(CullFace.NONE);

        // 6. Mặt cà phê Latte Art chân dung bọt sữa trắng + crema nâu xoay 3D theo tách
        Cylinder coffeeLiquid = new Cylinder(36.2, 2.0, 40);
        coffeeLiquid.setMaterial(coffeeMat);
        coffeeLiquid.setTranslateY(-14.5);

        MeshView latteSurface = new MeshView(buildDiscMesh(35.8, 48));
        PhongMaterial latteArtMat = new PhongMaterial();
        try {
            var stream = CoffeeCup3D.class.getResourceAsStream("latte_face.png");
            if (stream != null) {
                latteArtMat.setDiffuseMap(new Image(stream));
                latteArtMat.setSpecularColor(Color.rgb(90, 65, 45));
                latteArtMat.setSpecularPower(22);
            } else {
                latteArtMat = foamMat;
            }
        } catch (Exception ex) {
            latteArtMat = foamMat;
        }
        latteSurface.setMaterial(latteArtMat);
        latteSurface.setCullFace(CullFace.NONE);
        latteSurface.setTranslateY(-15.7);

        // 7. Cụm quay đồng bộ
        spinGroup.getChildren().addAll(
                cupBody, rimBand, saucer, saucerRim, handle,
                coffeeLiquid, latteSurface
        );

        // 8. 3 làn hơi cà phê bay nhẹ lên phía trên (không xoay theo quai)
        Group steamGroup = new Group();
        steamGroup.getChildren().addAll(
                createSteamPuff(-10, -22, -4, 0.0),
                createSteamPuff(2, -24, 5, 0.9),
                createSteamPuff(10, -21, -2, 1.8)
        );

        Group modelHolder = new Group(spinGroup, steamGroup);
        modelHolder.setScaleX(scale);
        modelHolder.setScaleY(scale);
        modelHolder.setScaleZ(scale);
        modelHolder.getTransforms().addAll(userTiltX, userSpinY);

        // 9. Ánh sáng 3 điểm ấm áp tôn khối sứ & vàng
        AmbientLight ambient = new AmbientLight(Color.rgb(170, 150, 136));
        PointLight keyLight = new PointLight(Color.rgb(255, 244, 232));
        keyLight.setTranslateX(-140);
        keyLight.setTranslateY(-165);
        keyLight.setTranslateZ(-185);

        PointLight rimLight = new PointLight(Color.rgb(236, 188, 136));
        rimLight.setTranslateX(155);
        rimLight.setTranslateY(-65);
        rimLight.setTranslateZ(125);

        return new Group(modelHolder, ambient, keyLight, rimLight);
    }

    // Tạo 1 làn khói cà phê 3D bay lên và mờ dần
    private Sphere createSteamPuff(double x, double y, double z, double delaySec) {
        Sphere puff = new Sphere(4.6);
        PhongMaterial mat = new PhongMaterial(Color.rgb(255, 248, 240, 0.34));
        puff.setMaterial(mat);
        puff.setTranslateX(x);
        puff.setTranslateY(y);
        puff.setTranslateZ(z);

        TranslateTransition rise = new TranslateTransition(Duration.seconds(2.7), puff);
        rise.setFromY(y);
        rise.setToY(y - 28);
        rise.setFromX(x);
        rise.setToX(x + (x >= 0 ? 5 : -5));
        rise.setInterpolator(Interpolator.EASE_OUT);

        FadeTransition fade = new FadeTransition(Duration.seconds(2.7), puff);
        fade.setFromValue(0.45);
        fade.setToValue(0.0);

        ScaleTransition expand = new ScaleTransition(Duration.seconds(2.7), puff);
        expand.setFromX(0.65);
        expand.setFromY(0.65);
        expand.setFromZ(0.65);
        expand.setToX(1.65);
        expand.setToY(1.65);
        expand.setToZ(1.65);

        ParallelTransition loop = new ParallelTransition(rise, fade, expand);
        loop.setDelay(Duration.seconds(delaySec));
        loop.setCycleCount(Animation.INDEFINITE);
        loop.play();
        return puff;
    }

    // Bật hiệu ứng tự xoay tròn liên tục cho tách cà phê 3D
    private void startAutoSpin() {
        autoSpin = new RotateTransition(Duration.seconds(12), spinGroup);
        autoSpin.setAxis(Rotate.Y_AXIS);
        autoSpin.setFromAngle(0);
        autoSpin.setToAngle(360);
        autoSpin.setInterpolator(Interpolator.LINEAR);
        autoSpin.setCycleCount(Animation.INDEFINITE);
        autoSpin.play();
    }

    // Cho phép nhấn giữ và kéo chuột để xoay ngắm tách cà phê 3D trực tiếp
    private void installMouseRotation() {
        setCursor(Cursor.OPEN_HAND);
        setOnMousePressed(e -> {
            anchorX = e.getSceneX();
            anchorY = e.getSceneY();
            startAngleX = userTiltX.getAngle();
            startAngleY = userSpinY.getAngle();
            if (autoSpin != null) autoSpin.pause();
            setCursor(Cursor.CLOSED_HAND);
        });
        setOnMouseDragged(e -> {
            double dx = e.getSceneX() - anchorX;
            double dy = e.getSceneY() - anchorY;
            userSpinY.setAngle(startAngleY - dx * 0.65);
            double nextX = Math.max(-15.0, Math.min(55.0, startAngleX - dy * 0.45));
            userTiltX.setAngle(nextX);
        });
        setOnMouseReleased(e -> {
            setCursor(Cursor.OPEN_HAND);
            if (autoSpin != null) autoSpin.play();
        });
    }

    // Sinh lưới tam giác tròn xoay (Lathe) cho thân tách, viền vàng và đĩa lót
    private static TriangleMesh buildLatheMesh(double[][] profile, int radialSegments) {
        TriangleMesh mesh = new TriangleMesh();
        int profCount = profile.length;

        for (int p = 0; p < profCount; p++) {
            double r = profile[p][0];
            double y = profile[p][1];
            for (int s = 0; s <= radialSegments; s++) {
                double angle = 2.0 * Math.PI * s / radialSegments;
                float x = (float) (r * Math.cos(angle));
                float z = (float) (r * Math.sin(angle));
                mesh.getPoints().addAll(x, (float) y, z);
                mesh.getTexCoords().addAll((float) s / radialSegments, (float) p / (profCount - 1));
            }
        }

        int stride = radialSegments + 1;
        for (int p = 0; p < profCount - 1; p++) {
            for (int s = 0; s < radialSegments; s++) {
                int p00 = p * stride + s;
                int p10 = p00 + 1;
                int p01 = (p + 1) * stride + s;
                int p11 = p01 + 1;
                mesh.getFaces().addAll(p00, p00, p01, p01, p11, p11);
                mesh.getFaces().addAll(p00, p00, p11, p11, p10, p10);
            }
        }
        return mesh;
    }

    // Sinh lưới ống cong chữ C cho quai tách gắn bên phải thân tách
    private static TriangleMesh buildHandleMesh(int pathSegments, int tubeSegments, double tubeRadius) {
        TriangleMesh mesh = new TriangleMesh();

        // Quỹ đạo cung tròn chữ C từ miệng tách (x=38, y=-13) vòng ra ngoài (x=59, y=0) về đáy tách (x=31, y=13)
        double[] cx = new double[pathSegments + 1];
        double[] cy = new double[pathSegments + 1];
        for (int i = 0; i <= pathSegments; i++) {
            double t = (double) i / pathSegments;
            double angle = -Math.PI * 0.46 + t * Math.PI * 0.92;
            cx[i] = 35.0 + 23.0 * Math.cos(angle) - (t * 4.5);
            cy[i] = 15.0 * Math.sin(angle);
        }

        for (int i = 0; i <= pathSegments; i++) {
            double tx = (i == pathSegments) ? (cx[i] - cx[i - 1]) : (cx[i + 1] - cx[i]);
            double ty = (i == pathSegments) ? (cy[i] - cy[i - 1]) : (cy[i + 1] - cy[i]);
            double len = Math.hypot(tx, ty);
            if (len < 1e-6) len = 1.0;
            // Pháp tuyến nằm trong mặt phẳng XY; trục Z vuông góc mặt phẳng quai
            double nx = -ty / len;
            double ny = tx / len;

            for (int j = 0; j <= tubeSegments; j++) {
                double phi = 2.0 * Math.PI * j / tubeSegments;
                double cos = Math.cos(phi);
                double sin = Math.sin(phi);
                float px = (float) (cx[i] + tubeRadius * cos * nx);
                float py = (float) (cy[i] + tubeRadius * cos * ny);
                float pz = (float) (tubeRadius * sin);
                mesh.getPoints().addAll(px, py, pz);
                mesh.getTexCoords().addAll((float) i / pathSegments, (float) j / tubeSegments);
            }
        }

        int stride = tubeSegments + 1;
        for (int i = 0; i < pathSegments; i++) {
            for (int j = 0; j < tubeSegments; j++) {
                int p00 = i * stride + j;
                int p10 = p00 + 1;
                int p01 = (i + 1) * stride + j;
                int p11 = p01 + 1;
                mesh.getFaces().addAll(p00, p00, p01, p01, p11, p11);
                mesh.getFaces().addAll(p00, p00, p11, p11, p10, p10);
            }
        }
        return mesh;
    }

    // Tạo mặt đĩa tròn phẳng có tọa độ UV chuẩn để dán ảnh Latte Art chân dung bọt sữa lên mặt cà phê
    private static TriangleMesh buildDiscMesh(double radius, int slices) {
        TriangleMesh mesh = new TriangleMesh();
        mesh.getPoints().addAll(0f, 0f, 0f);
        mesh.getTexCoords().addAll(0.5f, 0.5f);
        for (int i = 0; i <= slices; i++) {
            double a = 2.0 * Math.PI * i / slices;
            float x = (float) (radius * Math.cos(a));
            float z = (float) (radius * Math.sin(a));
            mesh.getPoints().addAll(x, 0f, z);
            float u = (float) (0.5 + (x / (2.0 * radius)));
            float v = (float) (0.5 + (z / (2.0 * radius)));
            mesh.getTexCoords().addAll(u, v);
        }
        for (int i = 1; i <= slices; i++) {
            mesh.getFaces().addAll(0, 0, i + 1, i + 1, i, i);
        }
        return mesh;
    }
}
