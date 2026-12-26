package coffeeshift.fe.fx.component;

import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.util.Duration;

// Tập hợp các hiệu ứng chuyển động mượt (JavaFX 25 Animation) dùng chung cho 5 màn hình
public final class FxAnimations {
    private FxAnimations() {}

    // Mở cửa sổ mờ hiện êm trong 180ms
    public static void playWindowFadeIn(Parent root) {
        if (root == null) return;
        root.setOpacity(0.0);
        FadeTransition ft = new FadeTransition(Duration.millis(180), root);
        ft.setFromValue(0.0);
        ft.setToValue(1.0);
        ft.setInterpolator(Interpolator.EASE_OUT);
        ft.play();
    }

    // Chuyển mục trên Dashboard: trượt nhẹ lên 10px kết hợp mờ hiện trong 190ms
    public static void playViewEntrance(Node view) {
        if (view == null) return;
        view.setOpacity(0.0);
        view.setTranslateY(10.0);
        FadeTransition ft = new FadeTransition(Duration.millis(190), view);
        ft.setFromValue(0.0);
        ft.setToValue(1.0);
        ft.setInterpolator(Interpolator.EASE_OUT);

        TranslateTransition tt = new TranslateTransition(Duration.millis(190), view);
        tt.setFromY(10.0);
        tt.setToY(0.0);
        tt.setInterpolator(Interpolator.EASE_OUT);

        new ParallelTransition(ft, tt).play();
    }

    // Hiệu ứng nổi nhẹ thẻ khi rê chuột vào (scale 1.0 -> 1.02 và nhích lên 2px)
    public static void installHoverLift(Node card) {
        if (card == null) return;
        card.setOnMouseEntered(e -> animateCard(card, 1.02, -2.0));
        card.setOnMouseExited(e -> animateCard(card, 1.0, 0.0));
    }

    private static void animateCard(Node node, double scale, double ty) {
        ScaleTransition st = new ScaleTransition(Duration.millis(140), node);
        st.setToX(scale);
        st.setToY(scale);
        st.setInterpolator(Interpolator.EASE_BOTH);

        TranslateTransition tt = new TranslateTransition(Duration.millis(140), node);
        tt.setToY(ty);
        tt.setInterpolator(Interpolator.EASE_BOTH);

        new ParallelTransition(st, tt).play();
    }

    // Thanh tiến trình chạy mượt tới giá trị mới trong 420ms
    public static void animateProgress(ProgressBar bar, double targetProgress) {
        if (bar == null) return;
        double clamped = Math.max(0.0, Math.min(1.0, targetProgress));
        Timeline tl = new Timeline(
                new KeyFrame(Duration.millis(420),
                        new KeyValue(bar.progressProperty(), clamped, Interpolator.EASE_BOTH))
        );
        tl.play();
    }

    // Chấm trạng thái có vòng hào quang "nhịp thở" cho Server & Dashboard online
    public static class PulseDot extends StackPane {
        private final Circle core = new Circle(4.2);
        private final Circle halo = new Circle(4.2);
        private final ParallelTransition pulseAnim;

        public PulseDot(Color initialColor, boolean active) {
            setPrefSize(14, 14);
            setMinSize(14, 14);
            setMaxSize(14, 14);

            halo.setOpacity(0.0);
            getChildren().addAll(halo, core);

            ScaleTransition expand = new ScaleTransition(Duration.millis(1400), halo);
            expand.setFromX(1.0);
            expand.setFromY(1.0);
            expand.setToX(2.4);
            expand.setToY(2.4);
            expand.setInterpolator(Interpolator.EASE_OUT);

            FadeTransition fade = new FadeTransition(Duration.millis(1400), halo);
            fade.setFromValue(0.65);
            fade.setToValue(0.0);
            fade.setInterpolator(Interpolator.EASE_OUT);

            pulseAnim = new ParallelTransition(expand, fade);
            pulseAnim.setCycleCount(Animation.INDEFINITE);

            setActive(active, initialColor);
        }

        public void setActive(boolean active, Color color) {
            core.setFill(color);
            halo.setFill(color);
            if (active) {
                if (pulseAnim.getStatus() != Animation.Status.RUNNING) {
                    pulseAnim.playFromStart();
                }
            } else {
                pulseAnim.stop();
                halo.setScaleX(1.0);
                halo.setScaleY(1.0);
                halo.setOpacity(0.0);
            }
        }
    }
}
