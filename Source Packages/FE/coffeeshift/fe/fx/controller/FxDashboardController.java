package coffeeshift.fe.fx.controller;

import coffeeshift.fe.fx.FxApp;
import coffeeshift.fe.fx.component.FxAnimations;
import coffeeshift.be.model.DashboardData;
import coffeeshift.be.model.DashboardData.OptionItem;
import coffeeshift.be.model.DashboardData.StaffWorkload;
import coffeeshift.be.model.HistoryLog;
import coffeeshift.be.model.Registration;
import coffeeshift.be.model.Shift;
import coffeeshift.be.model.User;
import coffeeshift.be.net.ShiftWebSocketClient;
import coffeeshift.be.net.WsMessage;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;

// Controller Dashboard JavaFX hiện đại: Sidebar espresso, 4 view (Lịch ca / Lịch tuần / Duyệt đơn / Thống kê + BarChart), Toast realtime
public class FxDashboardController {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    // Sidebar
    @FXML private Label lblUserName;
    @FXML private Label lblRoleBadge;
    @FXML private Label lblUserBranch;
    @FXML private Button navShifts;
    @FXML private Button navCalendar;
    @FXML private Button navRegs;
    @FXML private Label lblPendingBadge;
    @FXML private Button navStats;
    @FXML private Label lblSidebarOnline;
    @FXML private Label lblServerEndpoint;

    // Top bar
    @FXML private Label lblPageTitle;
    @FXML private Label lblConnStatus;

    // 4 view containers
    @FXML private VBox viewShifts;
    @FXML private VBox viewCalendar;
    @FXML private VBox viewRegs;
    @FXML private VBox viewStats;

    // View 1: Shifts
    @FXML private ComboBox<String> cboFilterBranch;
    @FXML private ComboBox<String> cboFilterStatus;
    @FXML private TextField txtSearchShift;
    @FXML private Button btnRegisterShift;
    @FXML private Button btnSuggestOptimal;
    @FXML private Button btnCreateShift;
    @FXML private Button btnToggleShift;
    @FXML private TableView<Shift> tblShifts;
    @FXML private TableColumn<Shift, String> colShiftId;
    @FXML private TableColumn<Shift, String> colShiftBranch;
    @FXML private TableColumn<Shift, String> colShiftPos;
    @FXML private TableColumn<Shift, String> colShiftName;
    @FXML private TableColumn<Shift, String> colShiftDate;
    @FXML private TableColumn<Shift, String> colShiftTime;
    @FXML private TableColumn<Shift, String> colShiftRate;
    @FXML private TableColumn<Shift, String> colShiftSlots;
    @FXML private TableColumn<Shift, String> colShiftPending;
    @FXML private TableColumn<Shift, String> colShiftStatus;

    // View 2: Weekly Calendar
    @FXML private GridPane gridCalendar;

    // View 3: Registrations
    @FXML private Button btnApproveReg;
    @FXML private Button btnRejectReg;
    @FXML private Button btnCancelReg;
    @FXML private Button btnAutoBalance;
    @FXML private TableView<Registration> tblRegistrations;
    @FXML private TableColumn<Registration, String> colRegId;
    @FXML private TableColumn<Registration, String> colRegUser;
    @FXML private TableColumn<Registration, String> colRegShift;
    @FXML private TableColumn<Registration, String> colRegBranch;
    @FXML private TableColumn<Registration, String> colRegDate;
    @FXML private TableColumn<Registration, String> colRegTime;
    @FXML private TableColumn<Registration, String> colRegStatus;
    @FXML private TableColumn<Registration, String> colRegNote;
    @FXML private TableColumn<Registration, String> colRegReviewer;

    // View 4: Stats & Chart
    @FXML private HBox kpiCard1;
    @FXML private HBox kpiCard2;
    @FXML private HBox kpiCard3;
    @FXML private HBox kpiCard4;
    @FXML private Label lblKpiShiftsVal;
    @FXML private Label lblKpiShiftsSub;
    @FXML private Label lblKpiRegsVal;
    @FXML private Label lblKpiRegsSub;
    @FXML private Label lblKpiFillVal;
    @FXML private ProgressBar prgFillRate;
    @FXML private Label lblKpiOnlineVal;
    @FXML private BarChart<String, Number> chartWorkload;
    @FXML private CategoryAxis axisStaff;
    @FXML private TableView<StaffWorkload> tblWorkloads;
    @FXML private TableColumn<StaffWorkload, String> colWlName;
    @FXML private TableColumn<StaffWorkload, String> colWlBranch;
    @FXML private TableColumn<StaffWorkload, String> colWlPos;
    @FXML private TableColumn<StaffWorkload, String> colWlApproved;
    @FXML private TableColumn<StaffWorkload, String> colWlHours;
    @FXML private TableColumn<StaffWorkload, String> colWlStatus;
    @FXML private TableView<HistoryLog> tblHistory;
    @FXML private TableColumn<HistoryLog, String> colHistTime;
    @FXML private TableColumn<HistoryLog, String> colHistActor;
    @FXML private TableColumn<HistoryLog, String> colHistAction;
    @FXML private TableColumn<HistoryLog, String> colHistShift;
    @FXML private TableColumn<HistoryLog, String> colHistStatus;
    @FXML private TableColumn<HistoryLog, String> colHistDetail;

    // Realtime footer & Toast
    @FXML private VBox pnlRealtime;
    @FXML private TextArea txtNotifications;
    @FXML private VBox toastBox;
    @FXML private Label lblToastMessage;

    private Stage ownerStage;
    private ShiftWebSocketClient client;
    private User currentUser;
    private DashboardData latestData = new DashboardData();
    private boolean updatingFilter = false;
    private PauseTransition toastTimer;
    private PauseTransition flashTimer;
    private final FxAnimations.PulseDot connPulse = new FxAnimations.PulseDot(Color.web("#147A4D"), true);
    private XYChart.Series<String, Number> workloadSeries;

    private final ObservableList<Shift> shiftRows = FXCollections.observableArrayList();
    private final ObservableList<Registration> regRows = FXCollections.observableArrayList();
    private final ObservableList<StaffWorkload> workloadRows = FXCollections.observableArrayList();
    private final ObservableList<HistoryLog> historyRows = FXCollections.observableArrayList();

    @FXML
    public void initialize() {
        setupTableColumns();
        cboFilterStatus.setItems(FXCollections.observableArrayList("Tất cả trạng thái", "Đang mở", "Đã đủ người", "Đã đóng"));
        cboFilterStatus.getSelectionModel().selectFirst();
        txtSearchShift.textProperty().addListener((obs, oldV, newV) -> renderShiftTable());
        lblConnStatus.setGraphic(connPulse);
        lblConnStatus.setGraphicTextGap(7);
        FxAnimations.installHoverLift(kpiCard1);
        FxAnimations.installHoverLift(kpiCard2);
        FxAnimations.installHoverLift(kpiCard3);
        FxAnimations.installHoverLift(kpiCard4);
    }

    // Khởi tạo phiên làm việc sau khi đăng nhập thành công
    public void initSession(Stage stage, ShiftWebSocketClient client, User user, DashboardData initialData, String serverAddr) {
        this.ownerStage = stage;
        this.client = client;
        this.currentUser = user;

        // Đảm bảo đóng kết nối WebSocket sạch khi đóng cửa sổ
        if (stage != null) {
            stage.setOnCloseRequest(e -> {
                if (this.client != null && this.client.isOpen()) {
                    this.client.close();
                }
            });
        }

        lblUserName.setText(user.fullName);
        lblUserBranch.setText("Chi nhánh: " + (user.branchName == null ? "Toàn chuỗi" : user.branchName));
        lblServerEndpoint.setText("ws://" + serverAddr);
        lblConnStatus.setText("Trực tuyến (" + serverAddr + ")");
        applyRoleBadge(user);
        applyRolePermissions();
        attachWebSocketListener();

        if (initialData != null) {
            renderDashboard(initialData);
        }
        appendNotification("Đã kết nối tới máy chủ " + serverAddr + " với quyền [" + user.roleName + "].", false);
    }

    private void applyRoleBadge(User user) {
        lblRoleBadge.setText(user.roleName.toUpperCase());
        lblRoleBadge.getStyleClass().removeAll("role-badge-staff", "role-badge-manager", "role-badge-leader");
        if ("LANH_DAO".equals(user.roleCode)) {
            lblRoleBadge.getStyleClass().add("role-badge-leader");
        } else if ("QUAN_LY".equals(user.roleCode)) {
            lblRoleBadge.getStyleClass().add("role-badge-manager");
        } else {
            lblRoleBadge.getStyleClass().add("role-badge-staff");
        }
    }

    // Phân quyền hiển thị nút thao tác theo 3 vai trò (đồng bộ với kiểm tra ở Server)
    private void applyRolePermissions() {
        boolean isManagerOrLeader = !"NHAN_VIEN".equals(currentUser.roleCode);
        boolean isLeader = "LANH_DAO".equals(currentUser.roleCode);

        btnCreateShift.setDisable(!isManagerOrLeader);
        btnToggleShift.setDisable(!isManagerOrLeader);
        btnApproveReg.setDisable(!isManagerOrLeader);
        btnRejectReg.setDisable(!isManagerOrLeader);
        btnAutoBalance.setDisable(!isManagerOrLeader);
        btnRegisterShift.setDisable(isLeader);
        btnSuggestOptimal.setDisable(isLeader);

        if (isLeader) {
            showView("STATS");
        } else {
            showView("SHIFTS");
        }
    }

    private void setupTableColumns() {
        // Bảng 1: Shifts
        colShiftId.setCellValueFactory(d -> new SimpleStringProperty("#" + d.getValue().shiftId));
        colShiftBranch.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().branchName));
        colShiftPos.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().positionName));
        colShiftName.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().shiftName));
        colShiftDate.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().shiftDate));
        colShiftTime.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().startTime + " - " + d.getValue().endTime));
        colShiftRate.setCellValueFactory(d -> new SimpleStringProperty(String.format("%,dđ", d.getValue().hourlyRate)));
        colShiftSlots.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().approvedCount + " / " + d.getValue().maxSlots));
        colShiftPending.setCellValueFactory(d -> new SimpleStringProperty(String.valueOf(d.getValue().pendingCount)));
        colShiftStatus.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().status));
        colShiftStatus.setCellFactory(col -> createBadgeCell());
        tblShifts.setItems(shiftRows);
        tblShifts.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        // Bảng 2: Registrations
        colRegId.setCellValueFactory(d -> new SimpleStringProperty("#" + d.getValue().registrationId));
        colRegUser.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().fullName));
        colRegShift.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().shiftName));
        colRegBranch.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().branchName));
        colRegDate.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().shiftDate));
        colRegTime.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().startTime + " - " + d.getValue().endTime));
        colRegStatus.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().status));
        colRegStatus.setCellFactory(col -> createBadgeCell());
        colRegNote.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().note == null ? "" : d.getValue().note));
        colRegReviewer.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().reviewedByName == null ? "-" : d.getValue().reviewedByName));
        tblRegistrations.setItems(regRows);
        tblRegistrations.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        // Bảng 3: Staff Workload
        colWlName.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().fullName));
        colWlBranch.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().branchName));
        colWlPos.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().positionName));
        colWlApproved.setCellValueFactory(d -> new SimpleStringProperty(String.valueOf(d.getValue().approvedShifts)));
        colWlHours.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().totalHours + "h"));
        colWlStatus.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().balanceStatus));
        colWlStatus.setCellFactory(col -> createBadgeCell());
        tblWorkloads.setItems(workloadRows);
        tblWorkloads.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        // Bảng 4: Audit History (hiển thị badge tiếng Việt có màu ngữ nghĩa cho cả Hành động & Trạng thái)
        colHistTime.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().createdAt));
        colHistActor.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().actorName));
        colHistAction.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().actionType));
        colHistAction.setCellFactory(col -> createActionBadgeCell());
        colHistShift.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().shiftName));
        colHistStatus.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().newStatus == null ? "-" : d.getValue().newStatus));
        colHistStatus.setCellFactory(col -> createBadgeCell());
        colHistDetail.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().detail));
        tblHistory.setItems(historyRows);
        tblHistory.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }

    // Chuyển mã trạng thái CSDL sang nhãn tiếng Việt dễ đọc
    private String toVietnameseStatus(String code) {
        if (code == null) return "-";
        return switch (code) {
            case "OPEN" -> "Đang mở";
            case "FULL" -> "Đã đủ người";
            case "CLOSED" -> "Đã đóng";
            case "PENDING" -> "Chờ duyệt";
            case "APPROVED" -> "Đã duyệt";
            case "REJECTED" -> "Từ chối";
            case "CANCELLED" -> "Đã hủy";
            default -> code;
        };
    }

    // Chuyển mã hành động trong bảng ShiftHistory sang nhãn tiếng Việt trực quan
    private String toVietnameseAction(String action) {
        if (action == null) return "-";
        return switch (action) {
            case "CREATE_SHIFT" -> "Tạo ca mới";
            case "REGISTER_SHIFT" -> "Đăng ký ca";
            case "APPROVE_REG" -> "Duyệt đăng ký";
            case "REJECT_REG" -> "Từ chối đơn";
            case "CANCEL_REG" -> "Hủy đăng ký";
            case "UPDATE_SHIFT" -> "Đổi trạng thái";
            default -> action;
        };
    }

    // Cell renderer vẽ viên pill màu bo tròn (có chấm trạng thái + độ tương phản >= 4.5:1) bằng tiếng Việt
    private <T> TableCell<T, String> createBadgeCell() {
        return new TableCell<>() {
            @Override
            protected void updateItem(String status, boolean empty) {
                super.updateItem(status, empty);
                if (empty || status == null || status.isEmpty() || "-".equals(status)) {
                    setText(empty ? null : "—");
                    setGraphic(null);
                    return;
                }
                Label badge = new Label("● " + toVietnameseStatus(status));
                badge.getStyleClass().addAll("badge-pill", resolveBadgeClass(status));
                setText(null);
                setGraphic(badge);
                setAlignment(Pos.CENTER_LEFT);
            }
        };
    }

    // Cell renderer vẽ viên pill tiếng Việt cho cột Hành động trong bảng Lịch sử
    private <T> TableCell<T, String> createActionBadgeCell() {
        return new TableCell<>() {
            @Override
            protected void updateItem(String action, boolean empty) {
                super.updateItem(action, empty);
                if (empty || action == null || action.isEmpty()) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                Label badge = new Label(toVietnameseAction(action));
                badge.getStyleClass().addAll("badge-pill", resolveActionBadgeClass(action));
                setText(null);
                setGraphic(badge);
                setAlignment(Pos.CENTER_LEFT);
            }
        };
    }

    private String resolveActionBadgeClass(String action) {
        return switch (action) {
            case "CREATE_SHIFT" -> "badge-coffee";
            case "REGISTER_SHIFT" -> "badge-info";
            case "APPROVE_REG" -> "badge-ok";
            case "REJECT_REG" -> "badge-danger";
            case "UPDATE_SHIFT" -> "badge-warn";
            default -> "badge-muted";
        };
    }

    private String resolveBadgeClass(String s) {
        return switch (s) {
            case "OPEN", "APPROVED", "Cân bằng", "Đang mở", "Đã duyệt" -> "badge-ok";
            case "PENDING", "Thiếu ca", "Chờ duyệt" -> "badge-warn";
            case "FULL", "REJECTED", "Cao tải", "Quá tải", "Đã đủ người", "Từ chối" -> "badge-danger";
            case "CLOSED", "CANCELLED", "Đã đóng", "Đã hủy" -> "badge-muted";
            default -> "badge-info";
        };
    }

    // Lắng nghe WebSocket Push (chuyển về JavaFX Thread bằng Platform.runLater)
    private void attachWebSocketListener() {
        if (client == null) return;
        client.setListener(new ShiftWebSocketClient.ClientListener() {
            @Override
            public void onConnected() {
                Platform.runLater(() -> {
                    lblConnStatus.setText("Trực tuyến");
                    lblConnStatus.getStyleClass().setAll("status-online");
                    connPulse.setActive(true, Color.web("#147A4D"));
                });
            }

            @Override
            public void onMessageReceived(WsMessage msg) {
                Platform.runLater(() -> {
                    if ("SYNC_DATA".equals(msg.action) && msg.dashboard != null) {
                        renderDashboard(msg.dashboard);
                        if (msg.message != null && !msg.message.isEmpty()) {
                            appendNotification(msg.message, true);
                        }
                    } else if ("TEXT_RESULT".equals(msg.action) && msg.textResult != null) {
                        showStyledTextDialog("Kết quả tối ưu phân phối ca", msg.textResult);
                    } else if ("ERROR".equals(msg.status)) {
                        Alert warn = new Alert(Alert.AlertType.WARNING);
                        warn.setTitle("Kiểm tra nghiệp vụ");
                        warn.setHeaderText("Không thể thực hiện thao tác");
                        warn.setContentText(msg.message);
                        warn.showAndWait();
                    } else if (msg.message != null && !msg.message.isEmpty()) {
                        appendNotification(msg.message, true);
                    }
                });
            }

            @Override
            public void onDisconnected(String reason) {
                Platform.runLater(() -> {
                    lblConnStatus.setText("Mất kết nối");
                    lblConnStatus.getStyleClass().setAll("status-offline");
                    connPulse.setActive(false, Color.web("#B42318"));
                    appendNotification("Mất kết nối máy chủ: " + reason, false);
                });
            }

            @Override
            public void onErrorOccurred(String error) {
                Platform.runLater(() -> appendNotification("Lỗi mạng: " + error, false));
            }
        });
    }

    // Đổ dữ liệu mới nhất vào 4 bảng, lưới lịch tuần, biểu đồ cột và 4 thẻ KPI
    public void renderDashboard(DashboardData data) {
        this.latestData = data;

        updatingFilter = true;
        String currentBranch = cboFilterBranch.getValue() == null ? "Tất cả chi nhánh" : cboFilterBranch.getValue();
        List<String> branchNames = new ArrayList<>();
        branchNames.add("Tất cả chi nhánh");
        for (OptionItem b : data.branches) {
            branchNames.add(b.name);
        }
        cboFilterBranch.setItems(FXCollections.observableArrayList(branchNames));
        cboFilterBranch.setValue(branchNames.contains(currentBranch) ? currentBranch : "Tất cả chi nhánh");
        updatingFilter = false;

        renderShiftTable();
        renderWeeklyCalendar();
        regRows.setAll(data.registrations);
        workloadRows.setAll(data.workloads);
        historyRows.setAll(data.history);

        // Cập nhật badge số đơn chờ duyệt trên sidebar
        lblPendingBadge.setText(String.valueOf(data.pendingRegistrations));
        boolean showBadge = data.pendingRegistrations > 0;
        lblPendingBadge.setVisible(showBadge);
        lblPendingBadge.setManaged(showBadge);

        // Cập nhật 4 thẻ KPI
        lblKpiShiftsVal.setText(String.valueOf(data.totalShifts));
        lblKpiShiftsSub.setText("Đang mở: " + data.openShifts);
        lblKpiRegsVal.setText(String.valueOf(data.totalRegistrations));
        lblKpiRegsSub.setText("Chờ duyệt: " + data.pendingRegistrations);
        lblKpiFillVal.setText(data.fillRatePercent + "%");
        FxAnimations.animateProgress(prgFillRate, data.fillRatePercent / 100.0);
        lblKpiOnlineVal.setText(String.valueOf(data.onlineClients));
        lblSidebarOnline.setText("Đang trực tuyến: " + data.onlineClients);

        // Cập nhật biểu đồ cột giờ làm theo nhân viên
        renderWorkloadChart(data.workloads);
    }

    private void renderShiftTable() {
        String branchFilter = cboFilterBranch.getValue() == null ? "Tất cả chi nhánh" : cboFilterBranch.getValue();
        String statusFilter = cboFilterStatus.getValue() == null ? "Tất cả trạng thái" : cboFilterStatus.getValue();
        String keyword = txtSearchShift.getText() == null ? "" : txtSearchShift.getText().trim().toLowerCase();

        List<Shift> filtered = new ArrayList<>();
        for (Shift s : latestData.shifts) {
            if (!"Tất cả chi nhánh".equals(branchFilter) && !branchFilter.equals(s.branchName)) continue;
            if (!"Tất cả trạng thái".equals(statusFilter) && !statusFilter.equals(toVietnameseStatus(s.status))) continue;
            if (!keyword.isEmpty()) {
                String hay = (s.shiftName + " " + s.positionName + " " + s.branchName + " " + s.shiftDate).toLowerCase();
                if (!hay.contains(keyword)) continue;
            }
            filtered.add(s);
        }
        shiftRows.setAll(filtered);
    }

    // Dựng lưới Lịch Tuần (Cột = Ngày, Hàng = Ca Sáng / Chiều / Tối) bằng thẻ màu trực quan
    private void renderWeeklyCalendar() {
        gridCalendar.getChildren().clear();
        gridCalendar.getColumnConstraints().clear();

        TreeSet<String> dates = new TreeSet<>();
        for (Shift s : latestData.shifts) {
            dates.add(s.shiftDate);
        }
        if (dates.isEmpty()) {
            gridCalendar.add(new Label("Chưa có ca trực nào trong hệ thống."), 0, 0);
            return;
        }

        ColumnConstraints bandCol = new ColumnConstraints();
        bandCol.setPrefWidth(132);
        bandCol.setMinWidth(120);
        gridCalendar.getColumnConstraints().add(bandCol);

        List<String> dateList = new ArrayList<>(dates);
        for (int c = 0; c < dateList.size(); c++) {
            ColumnConstraints col = new ColumnConstraints();
            col.setMinWidth(230);
            col.setHgrow(Priority.ALWAYS);
            gridCalendar.getColumnConstraints().add(col);

            Label dayHeader = new Label("Ngày " + dateList.get(c));
            dayHeader.getStyleClass().add("cal-day-header");
            dayHeader.setMaxWidth(Double.MAX_VALUE);
            gridCalendar.add(dayHeader, c + 1, 0);
        }

        String[] bands = {"Ca Sáng\n07:00 – 12:00", "Ca Chiều\n12:00 – 17:00", "Ca Tối\n17:00 – 22:00"};
        Map<String, List<Shift>> cellMap = new LinkedHashMap<>();
        for (Shift s : latestData.shifts) {
            int bandIdx = getShiftBandIndex(s.startTime);
            String key = s.shiftDate + "|" + bandIdx;
            cellMap.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
        }

        for (int r = 0; r < bands.length; r++) {
            Label bandLbl = new Label(bands[r]);
            bandLbl.getStyleClass().add("cal-band-label");
            bandLbl.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
            gridCalendar.add(bandLbl, 0, r + 1);

            for (int c = 0; c < dateList.size(); c++) {
                VBox cellBox = new VBox(8);
                List<Shift> shiftsHere = cellMap.getOrDefault(dateList.get(c) + "|" + r, List.of());
                if (shiftsHere.isEmpty()) {
                    Label emptyLbl = new Label("— Trống —");
                    emptyLbl.getStyleClass().add("muted-text");
                    emptyLbl.setStyle("-fx-padding: 12 8 12 8;");
                    cellBox.getChildren().add(emptyLbl);
                } else {
                    for (Shift s : shiftsHere) {
                        cellBox.getChildren().add(createShiftSlotCard(s));
                    }
                }
                gridCalendar.add(cellBox, c + 1, r + 1);
            }
        }
    }

    private int getShiftBandIndex(String startTime) {
        if (startTime == null || startTime.length() < 2) return 0;
        try {
            int hour = Integer.parseInt(startTime.substring(0, 2));
            if (hour < 12) return 0;
            if (hour < 17) return 1;
            return 2;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private VBox createShiftSlotCard(Shift s) {
        VBox card = new VBox(4);
        String statusClass = "FULL".equals(s.status) ? "shift-slot-full"
                : ("CLOSED".equals(s.status) ? "shift-slot-closed" : "shift-slot-open");
        card.getStyleClass().addAll("shift-slot-card", statusClass);

        Label title = new Label(s.shiftName);
        title.setStyle("-fx-font-weight: bold; -fx-font-size: 12px; -fx-text-fill: #2C1810;");
        title.setWrapText(true);

        Label meta = new Label(s.branchName + " • " + s.positionName);
        meta.getStyleClass().add("muted-text");
        meta.setWrapText(true);

        HBox footerRow = new HBox(6);
        footerRow.setAlignment(Pos.CENTER_LEFT);
        Label slots = new Label(s.startTime + "–" + s.endTime + "  •  " + s.approvedCount + "/" + s.maxSlots + " người");
        slots.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: #5D4037;");
        Label statusPill = new Label(toVietnameseStatus(s.status));
        statusPill.getStyleClass().addAll("badge-pill", resolveBadgeClass(s.status));
        footerRow.getChildren().addAll(slots, statusPill);

        card.getChildren().addAll(title, meta, footerRow);
        FxAnimations.installHoverLift(card);
        card.setOnMouseClicked(e -> {
            if (currentUser != null && !"LANH_DAO".equals(currentUser.roleCode) && "OPEN".equals(s.status)) {
                sendRegisterShift(s.shiftId, s.shiftName);
            }
        });
        return card;
    }

    private void renderWorkloadChart(List<StaffWorkload> workloads) {
        List<String> labels = new ArrayList<>();
        for (StaffWorkload w : workloads) {
            labels.add(shortenVietnameseName(w.fullName));
        }

        // Tái sử dụng series khi danh sách nhân viên không đổi để cột mọc/co mượt mà
        if (workloadSeries != null && workloadSeries.getData().size() == workloads.size()) {
            boolean sameOrder = true;
            for (int i = 0; i < workloads.size(); i++) {
                if (!labels.get(i).equals(workloadSeries.getData().get(i).getXValue())) {
                    sameOrder = false;
                    break;
                }
            }
            if (sameOrder) {
                for (int i = 0; i < workloads.size(); i++) {
                    workloadSeries.getData().get(i).setYValue(workloads.get(i).totalHours);
                }
                return;
            }
        }

        workloadSeries = new XYChart.Series<>();
        for (int i = 0; i < workloads.size(); i++) {
            workloadSeries.getData().add(new XYChart.Data<>(labels.get(i), workloads.get(i).totalHours));
        }
        axisStaff.setCategories(FXCollections.observableArrayList(labels));
        chartWorkload.getData().setAll(workloadSeries);
    }

    private String shortenVietnameseName(String fullName) {
        if (fullName == null || fullName.isBlank()) return "-";
        String[] parts = fullName.trim().split("\\s+");
        if (parts.length >= 2) {
            return parts[parts.length - 2] + " " + parts[parts.length - 1];
        }
        return fullName;
    }

    // Chuyển đổi giữa 4 view trên vùng trung tâm và tô sáng nút điều hướng sidebar
    public void showView(String viewName) {
        setVisibleManaged(viewShifts, "SHIFTS".equals(viewName));
        setVisibleManaged(viewCalendar, "CALENDAR".equals(viewName));
        setVisibleManaged(viewRegs, "REGS".equals(viewName));
        setVisibleManaged(viewStats, "STATS".equals(viewName));

        navShifts.getStyleClass().setAll("SHIFTS".equals(viewName) ? "nav-btn-active" : "nav-btn");
        navCalendar.getStyleClass().setAll("CALENDAR".equals(viewName) ? "nav-btn-active" : "nav-btn");
        navRegs.getStyleClass().setAll("REGS".equals(viewName) ? "nav-btn-active" : "nav-btn");
        navStats.getStyleClass().setAll("STATS".equals(viewName) ? "nav-btn-active" : "nav-btn");

        switch (viewName) {
            case "CALENDAR" -> {
                lblPageTitle.setText("Lịch theo tuần");
                FxAnimations.playViewEntrance(viewCalendar);
            }
            case "REGS" -> {
                lblPageTitle.setText("Duyệt đăng ký");
                FxAnimations.playViewEntrance(viewRegs);
            }
            case "STATS" -> {
                lblPageTitle.setText("Thống kê & Lịch sử");
                FxAnimations.playViewEntrance(viewStats);
            }
            default -> {
                lblPageTitle.setText("Lịch ca trực");
                FxAnimations.playViewEntrance(viewShifts);
            }
        }
    }

    private void setVisibleManaged(VBox box, boolean show) {
        box.setVisible(show);
        box.setManaged(show);
    }

    public void appendNotification(String text, boolean withToast) {
        txtNotifications.appendText("[" + LocalTime.now().format(TIME_FMT) + "] " + text + "\n");
        txtNotifications.positionCaret(txtNotifications.getLength());
        if (withToast) {
            flashConsoleBorder();
            showToast(text);
        }
    }

    private void flashConsoleBorder() {
        pnlRealtime.getStyleClass().setAll("console-panel-flash");
        if (flashTimer != null) flashTimer.stop();
        flashTimer = new PauseTransition(Duration.millis(950));
        flashTimer.setOnFinished(e -> pnlRealtime.getStyleClass().setAll("console-panel"));
        flashTimer.play();
    }

    // Hiển thị thẻ Toast nổi góc dưới phải (tự trượt vào và ẩn sau 3.5 giây)
    public void showToast(String message) {
        lblToastMessage.setText(message);
        toastBox.setVisible(true);
        toastBox.setManaged(true);
        toastBox.setOpacity(0);
        toastBox.setTranslateY(16);

        FadeTransition fadeIn = new FadeTransition(Duration.millis(220), toastBox);
        fadeIn.setToValue(1.0);
        TranslateTransition slideIn = new TranslateTransition(Duration.millis(220), toastBox);
        slideIn.setToY(0);
        new ParallelTransition(fadeIn, slideIn).play();

        if (toastTimer != null) toastTimer.stop();
        toastTimer = new PauseTransition(Duration.seconds(3.5));
        toastTimer.setOnFinished(e -> {
            FadeTransition fadeOut = new FadeTransition(Duration.millis(260), toastBox);
            fadeOut.setToValue(0.0);
            fadeOut.setOnFinished(ev -> {
                toastBox.setVisible(false);
                toastBox.setManaged(false);
            });
            fadeOut.play();
        });
        toastTimer.play();
    }

    private void showStyledTextDialog(String title, String body) {
        Stage dialog = new Stage();
        dialog.initModality(Modality.APPLICATION_MODAL);
        if (ownerStage != null) dialog.initOwner(ownerStage);
        dialog.setTitle(title);

        TextArea area = new TextArea(body);
        area.setEditable(false);
        area.setWrapText(true);
        area.setStyle("-fx-font-family: 'Consolas'; -fx-font-size: 12.5px; -fx-control-inner-background: #FCF9F6;");

        Button btnClose = new Button("Đóng");
        btnClose.getStyleClass().add("btn-coffee");
        btnClose.setOnAction(e -> dialog.close());

        VBox root = new VBox(12, new Label(title) {{ getStyleClass().add("page-title"); }}, area, btnClose);
        root.setStyle("-fx-padding: 18; -fx-background-color: #F7F3EE;");
        VBox.setVgrow(area, Priority.ALWAYS);
        dialog.setScene(FxApp.createStyledScene(root));
        dialog.setWidth(620);
        dialog.setHeight(430);
        dialog.centerOnScreen();
        dialog.show();
    }

    // ==================== HANDLERS ====================
    @FXML private void handleShowShifts() { showView("SHIFTS"); }
    @FXML private void handleShowCalendar() { showView("CALENDAR"); }
    @FXML private void handleShowRegs() { showView("REGS"); }
    @FXML private void handleShowStats() { showView("STATS"); }

    @FXML
    private void handleFilterChanged() {
        if (!updatingFilter) renderShiftTable();
    }

    @FXML
    private void handleRefresh() {
        if (client != null) client.sendMessage(new WsMessage("GET_ALL_DATA"));
    }

    @FXML
    private void handleLogout() {
        if (client != null) client.close();
        try {
            FxApp.LoadedView loaded = FxApp.loadView("/coffeeshift/fe/fx/view/LoginView.fxml");
            Stage loginStage = new Stage();
            loginStage.setTitle("Đăng Nhập Client — Sài Gòn Brew Coffee (JavaFX)");
            loginStage.setScene(loaded.scene);
            loginStage.setResizable(false);
            loginStage.centerOnScreen();
            loginStage.show();
        } catch (Exception ex) {
            ex.printStackTrace();
        }
        if (ownerStage != null) ownerStage.close();
    }

    @FXML
    private void handleRegisterShift() {
        Shift selected = tblShifts.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showToast("Vui lòng chọn một ca trực trong bảng trước.");
            return;
        }
        sendRegisterShift(selected.shiftId, selected.shiftName);
    }

    private void sendRegisterShift(int shiftId, String shiftName) {
        TextInputDialog dlg = new TextInputDialog("");
        dlg.setTitle("Đăng ký ca trực");
        dlg.setHeaderText("Đăng ký ca: " + shiftName + " (#" + shiftId + ")");
        dlg.setContentText("Ghi chú (có thể để trống):");
        dlg.showAndWait().ifPresent(note -> {
            WsMessage req = new WsMessage("REGISTER_SHIFT");
            req.shiftId = shiftId;
            req.note = note;
            if (client != null) client.sendMessage(req);
        });
    }

    @FXML
    private void handleSuggestOptimal() {
        if (client != null) client.sendMessage(new WsMessage("SUGGEST_OPTIMAL_SHIFTS"));
    }

    @FXML
    private void handleCreateShift() {
        try {
            FxApp.LoadedView loaded = FxApp.loadView("/coffeeshift/fe/fx/view/CreateShiftView.fxml");
            FxCreateShiftController ctrl = (FxCreateShiftController) loaded.controller;
            Stage dialog = new Stage();
            dialog.initModality(Modality.APPLICATION_MODAL);
            if (ownerStage != null) dialog.initOwner(ownerStage);
            dialog.setTitle("Tạo Ca Trực Mới — Sài Gòn Brew Coffee");
            ctrl.initForm(client, latestData.branches, latestData.positions);
            dialog.setScene(loaded.scene);
            dialog.setResizable(false);
            dialog.centerOnScreen();
            dialog.show();
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    @FXML
    private void handleToggleShift() {
        Shift selected = tblShifts.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showToast("Vui lòng chọn một ca trực cần Đóng / Mở.");
            return;
        }
        WsMessage req = new WsMessage("UPDATE_SHIFT_STATUS");
        req.shiftId = selected.shiftId;
        req.newStatus = "CLOSED".equals(selected.status) ? "OPEN" : "CLOSED";
        if (client != null) client.sendMessage(req);
    }

    @FXML private void handleApproveReg() { reviewSelected(true); }
    @FXML private void handleRejectReg() { reviewSelected(false); }

    @FXML
    private void handleCancelReg() {
        Registration selected = tblRegistrations.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showToast("Vui lòng chọn một lượt đăng ký để hủy.");
            return;
        }
        WsMessage req = new WsMessage("CANCEL_REGISTRATION");
        req.registrationId = selected.registrationId;
        if (client != null) client.sendMessage(req);
    }

    @FXML
    private void handleAutoBalance() {
        if (client != null) client.sendMessage(new WsMessage("AUTO_BALANCE_PREVIEW"));
    }

    private void reviewSelected(boolean approve) {
        Registration selected = tblRegistrations.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showToast("Vui lòng chọn một đơn đăng ký trong bảng.");
            return;
        }
        WsMessage req = new WsMessage("REVIEW_REGISTRATION");
        req.registrationId = selected.registrationId;
        req.approve = approve;
        req.note = approve ? "Quản lý đã xác nhận ca" : "Chưa phù hợp khung giờ";
        if (client != null) client.sendMessage(req);
    }

    // Helper hiện toast tĩnh ngay lập tức để kiểm chứng giao diện chụp ảnh
    public void showStaticToast(String message) {
        lblToastMessage.setText(message);
        toastBox.setVisible(true);
        toastBox.setManaged(true);
        toastBox.setOpacity(1.0);
        toastBox.setTranslateY(0);
        pnlRealtime.getStyleClass().setAll("console-panel-flash");
    }
}
