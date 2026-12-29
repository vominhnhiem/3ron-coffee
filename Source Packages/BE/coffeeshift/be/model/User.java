package coffeeshift.be.model;

// Lớp dữ liệu người dùng (Nhân viên, Quản lý, Lãnh đạo) gửi giữa Server và Client qua JSON
public class User {
    public int userId;
    public String username;
    public String fullName;
    public String phone;
    public String email;
    public String roleCode;     // NHAN_VIEN, QUAN_LY, LANH_DAO
    public String roleName;
    public Integer branchId;    // null nếu là Lãnh đạo toàn chuỗi
    public String branchName;
    public Integer positionId;  // vị trí chính của nhân viên (Pha chế / Thu ngân / Phục vụ)
    public String positionName;
    public boolean active = true;

    public User() {}

    public User(int userId, String username, String fullName, String phone,
                String roleCode, String roleName, Integer branchId, String branchName,
                Integer positionId, String positionName) {
        this.userId = userId;
        this.username = username;
        this.fullName = fullName;
        this.phone = phone;
        this.roleCode = roleCode;
        this.roleName = roleName;
        this.branchId = branchId;
        this.branchName = branchName;
        this.positionId = positionId;
        this.positionName = positionName;
        this.active = true;
    }
}
