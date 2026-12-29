package com.cybernet.internet_cafe_management.service;

import com.cybernet.internet_cafe_management.dto.request.CreateAccountRequest;
import com.cybernet.internet_cafe_management.dto.request.RegisterCustomerWithDepositRequest;
import com.cybernet.internet_cafe_management.dto.request.UpdateAccountRequest;
import com.cybernet.internet_cafe_management.dto.response.AccountResponse;
import com.cybernet.internet_cafe_management.dto.response.AccountSummaryResponse;
import com.cybernet.internet_cafe_management.repository.specification.AccountSpecification;
import com.cybernet.internet_cafe_management.dto.response.PageResponse;
import com.cybernet.internet_cafe_management.dto.response.RegisterCustomerResponse;
import com.cybernet.internet_cafe_management.dto.response.TimePurchaseResponse;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Session;
import com.cybernet.internet_cafe_management.entity.TimePurchase;
import com.cybernet.internet_cafe_management.exception.ResourceNotFoundException;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.OrderRepository;
import com.cybernet.internet_cafe_management.repository.SessionRepository;
import com.cybernet.internet_cafe_management.repository.TimePurchaseRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final PasswordEncoder passwordEncoder;
    private final TimePurchaseRepository timePurchaseRepository;
    private final SessionRepository sessionRepository;
    private final OrderRepository orderRepository;
    private final AuditLogService auditLogService;

    // Dependency Injection qua Constructor (chuẩn của Spring Boot)
    public AccountService(AccountRepository accountRepository,
                          PasswordEncoder passwordEncoder,
                          TimePurchaseRepository timePurchaseRepository,
                          SessionRepository sessionRepository,
                          OrderRepository orderRepository,
                          AuditLogService auditLogService) {
        this.accountRepository = accountRepository;
        this.passwordEncoder = passwordEncoder;
        this.timePurchaseRepository = timePurchaseRepository;
        this.sessionRepository = sessionRepository;
        this.orderRepository = orderRepository;
        this.auditLogService = auditLogService;
    }

    @Transactional(readOnly = true)
    public AccountResponse getCurrentAccount(String phone) {
        Account account = accountRepository.findByPhone(phone)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found."));
        return AccountResponse.fromEntity(account);
    }

    // 1. Tạo tài khoản mới
    public AccountResponse createAccount(CreateAccountRequest request) {
        String cleanPhone = request.getPhone() != null ? request.getPhone().trim() : "";
        String cleanName = request.getName() != null ? request.getName().trim() : "";
        if (cleanPhone.isEmpty()) {
            throw new IllegalArgumentException("Số điện thoại không được để trống!");
        }
        if (cleanName.isEmpty()) {
            throw new IllegalArgumentException("Họ và tên không được để trống!");
        }
        if (accountRepository.existsByPhone(cleanPhone)) {
            throw new IllegalArgumentException("Số điện thoại này đã được đăng ký!");
        }

        Account account = new Account();
        account.setPhone(cleanPhone);
        account.setName(cleanName);
        // Mã hoá mật khẩu bằng BCrypt trước khi lưu vào database
        account.setPasswordHash(passwordEncoder.encode(request.getPassword().trim()));
        if (request.getRole() != null) {
            account.setRole(request.getRole());
        }

        Account saved = accountRepository.save(account);
        return AccountResponse.fromEntity(saved);
    }

    /**
     * 1b. Đăng ký tài khoản hội viên mới trực tiếp tại quầy POS kèm nạp tiền ban đầu.
     * Quy tắc nghiệp vụ bắt buộc:
     * - Khách phải nạp tối thiểu 10.000 VNĐ.
     * - Tự động quy đổi sang số phút chuẩn cơ sở (@ 10.000đ = 60 phút).
     * - Tiền mặt: tạo ngay giao dịch nạp giờ CONFIRMED gắn với nhân viên trực ca (staffId) và cộng giờ.
     * - VietQR: chưa ai thấy tiền về, nên tài khoản bắt đầu với 0 phút và phiếu nạp ở PENDING_PAYMENT.
     *   Giờ chơi và doanh thu chỉ được ghi khi thu ngân xác nhận phiếu qua luồng xác nhận phiếu nạp
     *   (TimePurchaseService.confirmTimePurchase). Khách bỏ ngang thì hủy phiếu; tài khoản vẫn được giữ.
     * - Ghi vết kiểm toán (AuditLog) để quản lý gian lận và đối soát camera.
     */
    @Transactional
    public RegisterCustomerResponse registerCustomerWithDeposit(RegisterCustomerWithDepositRequest request, Long staffId) {
        VndAmount.requireWhole(request.getInitialDeposit());
        String cleanPhone = request.getPhone().trim();
        if (accountRepository.existsByPhone(cleanPhone)) {
            throw new IllegalArgumentException("Số điện thoại này đã được đăng ký trong hệ thống!");
        }
        boolean awaitingTransfer = request.getPaymentMethod() == TimePurchase.PaymentMethod.QR;

        // 1. Phân giải mật khẩu: Nếu không nhập hoặc rỗng, mặc định lấy 4 số cuối của SĐT
        String rawPassword;
        if (request.getPassword() != null && !request.getPassword().trim().isEmpty()) {
            rawPassword = request.getPassword().trim();
        } else {
            rawPassword = cleanPhone.substring(cleanPhone.length() - 4);
        }

        // 2. Tính số phút chuẩn Standard cơ sở (10.000đ = 60 phút)
        int minutes = request.getInitialDeposit()
                .multiply(BigDecimal.valueOf(60))
                .divide(BigDecimal.valueOf(10000), 0, RoundingMode.FLOOR)
                .intValue();

        // 3. Tạo tài khoản hội viên mới (Cố định vai trò CUSTOMER, không cho phép gán vai trò khác)
        Account account = new Account();
        account.setPhone(cleanPhone);
        account.setName(request.getName().trim());
        account.setPasswordHash(passwordEncoder.encode(rawPassword));
        account.setRole(Account.Role.CUSTOMER);
        // VietQR: chưa cộng phút nào cho tới khi thu ngân xác nhận tiền về
        account.setRemainingMinutes(awaitingTransfer ? 0 : minutes);
        Account savedAccount = accountRepository.save(account);

        // 4. Tìm nhân viên thực hiện thu tiền & đăng ký
        Account staff = accountRepository.findById(staffId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy thông tin nhân viên với ID = " + staffId));

        // 5. Tạo bản ghi giao dịch nạp tiền lần đầu: tiền mặt CONFIRMED ngay, VietQR chờ xác nhận như mọi phiếu QR
        TimePurchase timePurchase = new TimePurchase();
        timePurchase.setAccount(savedAccount);
        timePurchase.setMinutes(minutes);
        timePurchase.setAmount(request.getInitialDeposit());
        timePurchase.setPaymentMethod(request.getPaymentMethod());
        if (awaitingTransfer) {
            timePurchase.setStatus(TimePurchase.Status.PENDING_PAYMENT);
        } else {
            timePurchase.setStatus(TimePurchase.Status.CONFIRMED);
            timePurchase.setConfirmedByStaff(staff);
            timePurchase.setConfirmedAt(LocalDateTime.now());
        }
        TimePurchase savedPurchase = timePurchaseRepository.save(timePurchase);

        // 6. Ghi vết kiểm toán (Audit Trail)
        auditLogService.log(
                "REGISTER_CUSTOMER_WITH_DEPOSIT",
                "Account",
                savedAccount.getId(),
                awaitingTransfer
                        ? String.format("Đăng ký hội viên mới SĐT=%s, phiếu nạp đầu #%d=%sđ (%dp) qua VietQR đang chờ xác nhận tiền về, bởi staff=%s (ID=%d)",
                                cleanPhone, savedPurchase.getId(), request.getInitialDeposit(), minutes, staff.getName(), staff.getId())
                        : String.format("Đăng ký hội viên mới SĐT=%s, nạp đầu=%sđ (%dp) bởi staff=%s (ID=%d)",
                                cleanPhone, request.getInitialDeposit(), minutes, staff.getName(), staff.getId())
        );

        String formattedDeposit = new DecimalFormat("#,###").format(request.getInitialDeposit());
        return RegisterCustomerResponse.builder()
                .account(AccountResponse.fromEntity(savedAccount))
                .initialPurchase(TimePurchaseResponse.fromEntity(savedPurchase))
                .initialPassword(rawPassword)
                .message(awaitingTransfer
                        ? String.format("Đã tạo hội viên %s. Phiếu nạp #%d (%s VNĐ, %d phút) đang chờ khách chuyển khoản; giờ chơi được cộng khi thu ngân xác nhận tiền về.",
                                savedAccount.getName(), savedPurchase.getId(), formattedDeposit, minutes)
                        : String.format("Đăng ký hội viên thành công! Đã nạp %s VNĐ (%d phút) cho khách %s",
                                formattedDeposit, minutes, savedAccount.getName()))
                .build();
    }

    // 2. Lấy danh sách tất cả tài khoản (dùng Stream API chuyển Entity -> DTO)
    public List<AccountResponse> getAllAccounts() {
        return accountRepository.findAll()
                .stream()
                .map(AccountResponse::fromEntity)
                .toList();
    }

    // 2b. Lấy danh sách tài khoản có phân trang & sắp xếp (hỗ trợ lọc theo Role)
    @Transactional(readOnly = true)
    public PageResponse<AccountResponse> getAllAccounts(Account.Role role, String keyword, Pageable pageable, String callerPhone) {
        role = visibleRole(role, callerPhone);
        return PageResponse.fromPage(accountRepository.findAll(AccountSpecification.filter(role, keyword), pageable), AccountResponse::fromEntity);
    }

    @Transactional(readOnly = true)
    public AccountSummaryResponse getAccountSummary(String callerPhone) {
        Account.Role scope = visibleRole(null, callerPhone);
        var counts = new java.util.EnumMap<Account.Role, Long>(Account.Role.class);
        if (scope == null) for (Account.Role role : Account.Role.values()) counts.put(role, 0L);
        else counts.put(scope, 0L);
        var rows = scope == null ? accountRepository.summarizeRoles() : accountRepository.summarizeRole(scope);
        long total = 0, minutes = 0;
        for (var row : rows) {
            counts.put(row.getRole(), row.getAccountCount());
            total += row.getAccountCount();
            if (row.getRole() == Account.Role.CUSTOMER) minutes += row.getRemainingMinutes();
        }
        return new AccountSummaryResponse(total, counts, minutes);
    }

    private Account.Role visibleRole(Account.Role role, String callerPhone) {
        Account caller = getManagementCaller(callerPhone);
        if (caller.getRole() == Account.Role.STAFF) {
            if (role != null && role != Account.Role.CUSTOMER) {
                throw new AccessDeniedException("Nhân viên chỉ có quyền xem danh sách Hội viên (CUSTOMER)!");
            }
            role = Account.Role.CUSTOMER;
        }
        return role;
    }

    // 3. Lấy chi tiết 1 tài khoản theo ID
    @Transactional(readOnly = true)
    public AccountResponse getAccountById(Long id, String callerPhone) {
        Account caller = getManagementCaller(callerPhone);
        Account account = accountRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy Account với id = " + id));
        if (caller.getRole() == Account.Role.STAFF
                && account.getRole() != Account.Role.CUSTOMER
                && !account.getId().equals(caller.getId())) {
            throw new AccessDeniedException("Nhân viên chỉ có quyền xem Hội viên (CUSTOMER) hoặc hồ sơ của chính mình!");
        }
        return AccountResponse.fromEntity(account);
    }

    private Account getManagementCaller(String phone) {
        Account caller = accountRepository.findByPhone(phone)
                .orElseThrow(() -> new AccessDeniedException("Không xác định được tài khoản đang đăng nhập!"));
        if (caller.getRole() != Account.Role.ADMIN && caller.getRole() != Account.Role.STAFF) {
            throw new AccessDeniedException("Bạn không có quyền quản lý tài khoản!");
        }
        return caller;
    }

    // 4. Xóa tài khoản theo ID (tương thích backward)
    public void deleteAccount(Long id) {
        deleteAccount(id, null);
    }

    // 4b. Xóa tài khoản có xác thực bảo vệ Admin & toàn vẹn dữ liệu
    public void deleteAccount(Long id, Long currentAdminId) {
        if (id != null && id.equals(currentAdminId)) {
            throw new IllegalArgumentException("Bạn không thể xóa tài khoản đang đăng nhập của chính mình!");
        }

        Account account = accountRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy Account với id = " + id));

        // 1. Chặn xóa Quản trị viên duy nhất còn lại trong hệ thống
        if (isLastUsableAdmin(account)) {
            throw new IllegalArgumentException("Không thể xóa tài khoản Quản trị viên duy nhất còn lại trong hệ thống!");
        }

        // 2. Chặn xóa tài khoản đang có phiên chơi ACTIVE trên máy trạm
        if (sessionRepository.existsByAccountIdAndStatus(id, Session.Status.ACTIVE)) {
            throw new IllegalArgumentException("Tài khoản đang có phiên chơi hoạt động trên máy trạm! Vui lòng kết thúc phiên chơi trước khi xóa.");
        }

        // 3. Chặn xóa tài khoản đã phát sinh lịch sử (Safe Delete: bảo toàn toàn vẹn CSDL và sổ sách kế toán)
        boolean hasSessionHistory = sessionRepository.existsByAccountId(id);
        boolean hasTimePurchaseHistory = timePurchaseRepository.existsByAccountId(id);
        boolean hasOrderHistory = orderRepository.existsByAccountId(id);
        boolean hasStaffConfirmTimeHistory = timePurchaseRepository.existsByConfirmedByStaffId(id);
        boolean hasStaffConfirmOrderHistory = orderRepository.existsByConfirmedByStaffId(id);

        if (hasSessionHistory || hasTimePurchaseHistory || hasOrderHistory || hasStaffConfirmTimeHistory || hasStaffConfirmOrderHistory) {
            throw new IllegalArgumentException("Tài khoản này đã phát sinh lịch sử giao dịch (nạp giờ / phiên chơi / hóa đơn). Không thể xóa để bảo toàn dữ liệu sổ sách kế toán!");
        }

        accountRepository.deleteById(id);
    }

    // 5. Cập nhật thông tin tài khoản
    @Transactional
    public AccountResponse updateAccount(Long id, UpdateAccountRequest request, boolean callerIsAdmin) {
        Account account = accountRepository.findByIdWithLock(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy Account với id = " + id));

        if (!callerIsAdmin && account.getRole() != Account.Role.CUSTOMER) {
            throw new AccessDeniedException(
                    "Nhân viên chỉ có quyền cập nhật và đổi mật khẩu cho tài khoản Hội viên (CUSTOMER)!");
        }
        Account.Role requestedRole = callerIsAdmin ? request.getRole() : Account.Role.CUSTOMER;

        // Nếu có thay đổi vai trò (Role)
        if (requestedRole != null && requestedRole != account.getRole()) {
            // 1. Chặn đổi role nếu tài khoản đang có phiên chơi ACTIVE trên máy trạm
            if (sessionRepository.existsByAccountIdAndStatus(id, Session.Status.ACTIVE)) {
                throw new IllegalArgumentException("Tài khoản đang có phiên chơi hoạt động trên máy trạm! Không thể thay đổi vai trò lúc này.");
            }

            // 2. Chặn hạ quyền Quản trị viên duy nhất còn lại
            if (isLastUsableAdmin(account)) {
                throw new IllegalArgumentException("Hệ thống chỉ còn 1 Quản trị viên duy nhất, không thể hạ quyền tài khoản này!");
            }

            account.setRole(requestedRole);
            account.rotateAuthGeneration();
        }

        account.setName(request.getName().trim());
        if (request.getPassword() != null && !request.getPassword().isBlank()) {
            account.setPasswordHash(passwordEncoder.encode(request.getPassword().trim()));
        }

        Account saved = accountRepository.save(account);
        return AccountResponse.fromEntity(saved);
    }

    private boolean isLastUsableAdmin(Account account) {
        return account.getRole() == Account.Role.ADMIN
                && !Account.DISABLED_DEMO_PASSWORD_HASH.equals(account.getPasswordHash())
                && accountRepository.countByRoleAndPasswordHashNot(Account.Role.ADMIN, Account.DISABLED_DEMO_PASSWORD_HASH) <= 1;
    }
}
