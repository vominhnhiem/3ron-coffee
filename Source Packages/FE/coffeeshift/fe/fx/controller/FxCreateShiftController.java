package coffeeshift.fe.fx.controller;

import coffeeshift.fe.fx.component.FxAnimations;
import coffeeshift.be.model.DashboardData.OptionItem;
import coffeeshift.be.net.ShiftWebSocketClient;
import coffeeshift.be.net.WsMessage;
import java.util.List;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

// Controller modal Tạo ca trực mới (JavaFX): hỗ trợ chọn nhanh Sáng/Chiều/Tối và đẩy CREATE_SHIFT realtime
public class FxCreateShiftController {
    @FXML private BorderPane rootPane;
    @FXML private ComboBox<OptionItem> cboBranch;
    @FXML private ComboBox<OptionItem> cboPosition;
    @FXML private Button chipMorning;
    @FXML private Button chipAfternoon;
    @FXML private Button chipEvening;
    @FXML private TextField txtShiftName;
    @FXML private TextField txtDate;
    @FXML private TextField txtStartTime;
    @FXML private TextField txtEndTime;
    @FXML private Spinner<Integer> spnSlots;

    private ShiftWebSocketClient client;
    private int currentPreset = 0;

    @FXML
    public void initialize() {
        spnSlots.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(1, 20, 2));
        FxAnimations.playWindowFadeIn(rootPane);
    }

    public void initForm(ShiftWebSocketClient client, List<OptionItem> branches, List<OptionItem> positions) {
        this.client = client;
        cboBranch.setItems(FXCollections.observableArrayList(branches));
        cboPosition.setItems(FXCollections.observableArrayList(positions));
        if (!branches.isEmpty()) cboBranch.getSelectionModel().selectFirst();
        if (!positions.isEmpty()) cboPosition.getSelectionModel().selectFirst();
        applyPreset(0);
    }

    private void applyPreset(int idx) {
        currentPreset = idx;
        chipMorning.getStyleClass().setAll(idx == 0 ? "chip-btn-active" : "chip-btn");
        chipAfternoon.getStyleClass().setAll(idx == 1 ? "chip-btn-active" : "chip-btn");
        chipEvening.getStyleClass().setAll(idx == 2 ? "chip-btn-active" : "chip-btn");

        String label = idx == 1 ? "Ca Chiều" : (idx == 2 ? "Ca Tối" : "Ca Sáng");
        txtStartTime.setText(idx == 1 ? "12:00" : (idx == 2 ? "17:00" : "07:00"));
        txtEndTime.setText(idx == 1 ? "17:00" : (idx == 2 ? "22:00" : "12:00"));
        OptionItem pos = cboPosition.getValue();
        txtShiftName.setText(label + " - " + (pos != null ? pos.name : "Pha chế"));
    }

    @FXML private void handleMorningPreset() { applyPreset(0); }
    @FXML private void handleAfternoonPreset() { applyPreset(1); }
    @FXML private void handleEveningPreset() { applyPreset(2); }
    @FXML private void handlePositionChanged() { applyPreset(currentPreset); }

    @FXML
    private void handleSave() {
        if (client == null || !client.isOpen()) {
            Alert alert = new Alert(Alert.AlertType.ERROR, "Mất kết nối tới WebSocket Server.");
            alert.showAndWait();
            return;
        }
        OptionItem branch = cboBranch.getValue();
        OptionItem pos = cboPosition.getValue();
        if (branch == null || pos == null) {
            Alert alert = new Alert(Alert.AlertType.WARNING, "Vui lòng chọn Chi nhánh và Vị trí.");
            alert.showAndWait();
            return;
        }

        WsMessage req = new WsMessage("CREATE_SHIFT");
        req.branchId = branch.id;
        req.positionId = pos.id;
        req.shiftDate = txtDate.getText().trim();
        req.shiftName = txtShiftName.getText().trim();
        req.startTime = txtStartTime.getText().trim();
        req.endTime = txtEndTime.getText().trim();
        req.maxSlots = spnSlots.getValue();
        client.sendMessage(req);
        closeWindow();
    }

    @FXML
    private void handleCancel() {
        closeWindow();
    }

    private void closeWindow() {
        ((Stage) txtShiftName.getScene().getWindow()).close();
    }
}
