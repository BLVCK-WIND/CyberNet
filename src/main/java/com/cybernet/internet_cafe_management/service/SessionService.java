package com.cybernet.internet_cafe_management.service;

import com.cybernet.internet_cafe_management.dto.request.ComputerLoginRequest;
import com.cybernet.internet_cafe_management.dto.request.ExtendSessionRequest;
import com.cybernet.internet_cafe_management.dto.request.StartSessionRequest;
import com.cybernet.internet_cafe_management.dto.request.TransferComputerRequest;
import com.cybernet.internet_cafe_management.dto.response.PageResponse;
import com.cybernet.internet_cafe_management.dto.response.SessionCheckResponse;
import com.cybernet.internet_cafe_management.dto.response.SessionResponse;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Computer;
import com.cybernet.internet_cafe_management.entity.Session;
import com.cybernet.internet_cafe_management.entity.Session.Status;
import com.cybernet.internet_cafe_management.exception.DomainException;
import com.cybernet.internet_cafe_management.exception.ErrorCode;
import com.cybernet.internet_cafe_management.exception.ResourceNotFoundException;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.ComputerRepository;
import com.cybernet.internet_cafe_management.repository.RefreshTokenRepository;
import com.cybernet.internet_cafe_management.repository.SessionRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
public class SessionService {

    public static final BigDecimal BASE_PRICE_PER_HOUR = BigDecimal.valueOf(10000);
    private static final LocalDateTime MAX_DATABASE_TIME = LocalDateTime.of(9999, 12, 31, 23, 59, 59);

    private final SessionRepository sessionRepository;
    private final ComputerRepository computerRepository;
    private final AccountRepository accountRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final RealtimeNotificationService realtimeNotificationService;
    private final AuditLogService auditLogService;

    // Dependency Injection qua Constructor
    public SessionService(SessionRepository sessionRepository,
                          ComputerRepository computerRepository,
                          AccountRepository accountRepository,
                          RefreshTokenRepository refreshTokenRepository,
                          PasswordEncoder passwordEncoder,
                          RealtimeNotificationService realtimeNotificationService,
                          AuditLogService auditLogService) {
        this.sessionRepository = sessionRepository;
        this.computerRepository = computerRepository;
        this.accountRepository = accountRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.realtimeNotificationService = realtimeNotificationService;
        this.auditLogService = auditLogService;
    }

    /**
     * 1. BẮT ĐẦU PHIÊN CHƠI (startSession)
     * Đồng bộ hai chiều giữa Account và Computer. Bắt buộc có @Transactional.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SessionResponse startSession(StartSessionRequest request) {
        // --- BƯỚC 1: VALIDATE KHÁCH HÀNG (ACCOUNT) ---
        Account account = accountRepository.findByIdWithLock(request.getAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản khách hàng với ID = " + request.getAccountId()));

        // Kiểm tra số dư giờ chơi
        if (account.getRole() != Account.Role.CUSTOMER) throw new IllegalArgumentException("Only customer accounts may start gaming sessions.");
        if (availablePlaytimeValue(account).signum() <= 0) {
            throw badRequest(ErrorCode.INSUFFICIENT_TIME, "Tài khoản đã hết thời gian chơi! Vui lòng nạp thêm giờ trước khi mở máy.");
        }

        // Quy tắc: 1 khách chỉ được mở tối đa 1 phiên ACTIVE cùng thời điểm
        if (sessionRepository.existsByAccountIdAndStatus(account.getId(), Status.ACTIVE)) {
            throw badRequest(ErrorCode.ACTIVE_SESSION_EXISTS, "Tài khoản này đang có phiên chơi tại máy khác! Không thể chơi 2 máy cùng lúc.");
        }

        // --- BƯỚC 2: VALIDATE MÁY TÍNH (COMPUTER) ---
        Computer computer = findComputerFromRequest(request);

        Session savedSession = activateSession(account, computer);
        long playableMinutes = Duration.between(savedSession.getStartedAt(), savedSession.getExpiresAt()).toMinutes();
        auditLogService.log("START_SESSION", "Session", savedSession.getId(),
                "Mở máy " + computer.getCode() + " cho khách " + account.getPhone() + " (" + playableMinutes + " phút chơi thực tế)");
        return SessionResponse.fromEntity(savedSession);
    }

    /**
     * 2. KẾT THÚC PHIÊN CHƠI (endSession)
     * Trả máy về AVAILABLE và tính toán hoàn lại số phút dư cho khách.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SessionResponse endSession(Long sessionId) {
        Session session = lockSession(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên chơi với ID = " + sessionId));

        if (session.getStatus() != Status.ACTIVE) {
            throw badRequest(ErrorCode.SESSION_NOT_ACTIVE, "Phiên chơi này đã kết thúc trước đó rồi!");
        }

        Computer computer = lockComputer(session.getComputer().getId());
        LocalDateTime now = LocalDateTime.now();

        // 1. Cập nhật Session
        session.setStatus(Status.ENDED);
        session.setEndedAt(now.isBefore(session.getExpiresAt()) ? now : session.getExpiresAt());

        // 2. Mở khoá máy tính trở lại AVAILABLE
        releaseComputer(computer, sessionId);

        // 3. Tính toán hoàn trả số phút chuẩn Standard chưa sử dụng về tài khoản
        Account account = session.getAccount();
        long remainingMinutesUntilExpiry = Math.max(0, Duration.between(now, session.getExpiresAt()).toMinutes());

        BigDecimal computerPrice = usableTariff(session.effectivePricePerHour());
        int refundStandardMinutes = BigDecimal.valueOf(remainingMinutesUntilExpiry)
                .multiply(computerPrice)
                .divide(BASE_PRICE_PER_HOUR, 0, RoundingMode.FLOOR)
                .min(BigDecimal.valueOf(account.getRemainingMinutes()))
                .intValueExact();
        settleClosedSession(account, session, refundStandardMinutes);

        Session updatedSession = sessionRepository.save(session);
        realtimeNotificationService.broadcastComputerStatus(computer);
        auditLogService.log("END_SESSION", "Session", sessionId,
                "Kết thúc phiên máy " + computer.getCode() + " cho khách " + account.getPhone() + ", số phút còn lại: " + account.getRemainingMinutes());
        return SessionResponse.fromEntity(updatedSession);
    }

    /**
     * 3. GIA HẠN THÊM GIỜ CHƠI (extendSession)
     * Dùng khi khách nạp thêm giờ trong lúc đang chơi game mà không làm gián đoạn phiên.
     */
    @Transactional
    public SessionResponse extendSession(Long sessionId, ExtendSessionRequest request) {
        if (request.getExtraMinutes() <= 0) {
            throw new IllegalArgumentException("Số phút nạp thêm phải lớn hơn 0!");
        }

        Session session = lockSession(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên chơi với ID = " + sessionId));

        if (session.getStatus() != Status.ACTIVE) {
            throw badRequest(ErrorCode.SESSION_NOT_ACTIVE, "Không thể gia hạn cho phiên chơi đã kết thúc!");
        }

        applyPurchasedMinutes(session.getAccount(), session, request.getExtraMinutes());
        return SessionResponse.fromEntity(session);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PlaytimeCredit creditPurchasedMinutes(Long accountId, int standardMinutes) {
        Account account = accountRepository.findByIdWithLock(accountId).orElseThrow();
        Session activeSession = sessionRepository.findActiveByAccountIdWithLock(accountId).orElse(null);
        long machineMinutes = applyPurchasedMinutes(account, activeSession, standardMinutes);
        return activeSession == null ? new PlaytimeCredit(account, 0, null, null)
                : new PlaytimeCredit(account, machineMinutes, activeSession.getId(), activeSession.effectivePricePerHour());
    }

    // The account and any active session must already be locked by this transaction.
    long applyPurchasedMinutes(Account account, Session activeSession, int standardMinutes) {
        if (account.getRole() != Account.Role.CUSTOMER) {
            throw badRequest(ErrorCode.VALIDATION_ERROR, "Chỉ tài khoản khách hàng mới được nạp giờ.");
        }
        long resultingMinutes = (long) account.getRemainingMinutes() + standardMinutes;
        if (standardMinutes <= 0 || resultingMinutes > Integer.MAX_VALUE) {
            throw badRequest(ErrorCode.VALIDATION_ERROR, "Số phút nạp vượt giới hạn của tài khoản.");
        }
        account.setRemainingMinutes((int) resultingMinutes);
        accountRepository.save(account);
        if (activeSession == null) {
            return 0;
        }

        BigDecimal purchasedValue = BigDecimal.valueOf(standardMinutes).multiply(BASE_PRICE_PER_HOUR)
                .add(activeSession.getPlaytimeRemainder());
        BigDecimal[] converted = purchasedValue.divideAndRemainder(usableTariff(activeSession.effectivePricePerHour()));
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = activeSession.getExpiresAt();
        LocalDateTime extensionStart = expiresAt.isBefore(now) ? now : expiresAt;
        long machineMinutes = minutesWithinLimit(extensionStart, converted[0]);
        activeSession.setPlaytimeRemainder(converted[1]);
        if (machineMinutes > 0) {
            if (expiresAt.isBefore(now)) {
                archiveComputerSegment(activeSession, expiresAt, now);
            }
            activeSession.setExpiresAt(extensionStart.plusMinutes(machineMinutes));
        }
        sessionRepository.save(activeSession);
        realtimeNotificationService.broadcastComputerStatus(activeSession.getComputer());
        return machineMinutes;
    }

    public record PlaytimeCredit(Account account, long machineMinutes, Long sessionId, BigDecimal pricePerHour) {}

    private BigDecimal usableTariff(BigDecimal tariff) {
        return tariff == null || tariff.signum() <= 0 ? BASE_PRICE_PER_HOUR : tariff;
    }

    private BigDecimal availablePlaytimeValue(Account account) {
        return BigDecimal.valueOf(account.getRemainingMinutes()).multiply(BASE_PRICE_PER_HOUR)
                .add(account.getPlaytimeRemainder());
    }

    private void restoreUnusedPlaytime(Account account, Session session, int refundMinutes) {
        BigDecimal[] restored = BigDecimal.valueOf(refundMinutes).multiply(BASE_PRICE_PER_HOUR)
                .add(session.getPlaytimeRemainder()).divideAndRemainder(BASE_PRICE_PER_HOUR);
        account.setRemainingMinutes(restored[0].intValueExact());
        account.setPlaytimeRemainder(restored[1]);
        session.setPlaytimeRemainder(BigDecimal.ZERO);
        accountRepository.save(account);
    }

    // Older databases can contain more than one ACTIVE session for a machine or account.
    private void releaseComputer(Computer computer, Long sessionId) {
        boolean stillOccupied = sessionRepository.existsByComputerIdAndStatusAndIdNot(computer.getId(), Status.ACTIVE, sessionId);
        computer.setStatus(stillOccupied ? Computer.Status.IN_USE : Computer.Status.AVAILABLE);
        computerRepository.save(computer);
    }

    private void settleClosedSession(Account account, Session session, int refundMinutes) {
        if (!sessionRepository.existsByAccountIdAndStatusAndIdNot(account.getId(), Status.ACTIVE, session.getId())) {
            restoreUnusedPlaytime(account, session, refundMinutes);
            refreshTokenRepository.deleteByAccountId(account.getId());
        }
    }

    private DomainException badRequest(ErrorCode errorCode, String message) {
        return new DomainException(HttpStatus.BAD_REQUEST, errorCode, message);
    }

    private long minutesWithinLimit(LocalDateTime from, BigDecimal minutes) {
        if (minutes.compareTo(BigDecimal.valueOf(Duration.between(from, MAX_DATABASE_TIME).toMinutes())) > 0) {
            throw badRequest(ErrorCode.VALIDATION_ERROR, "Thời hạn phiên vượt giới hạn lưu trữ.");
        }
        return minutes.longValueExact();
    }

    /**
     * 4. TRA CỨU PHIÊN ACTIVE BẰNG MÃ MÁY (Phục vụ tính năng quét mã QR)
     */
    @Transactional(readOnly = true)
    public SessionResponse getActiveSessionByComputerCode(String computerCode) {
        return getActiveSessionByComputerCode(computerCode, null);
    }

    @Transactional(readOnly = true)
    public SessionResponse getActiveSessionByComputerCode(String computerCode, String currentUserPhone) {
        Session session = sessionRepository.findByComputerCodeAndStatus(computerCode, Status.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("Máy tính [" + computerCode + "] hiện không có phiên chơi nào đang hoạt động!"));
        if (currentUserPhone != null) {
            CustomerOwnership.requireOwner(accountRepository.findByPhone(currentUserPhone).orElse(null), session.getAccount());
        }
        return SessionResponse.fromEntity(session);
    }

    /**
     * 4b. KIỂM TRA TRẠNG THÁI MÁY TRẠM CÔNG KHAI (Phục vụ quét mã QR)
     * Trả về thông tin cơ bản của máy và cờ hasActiveSession, không chứa dữ liệu cá nhân.
     */
    @Transactional(readOnly = true)
    public SessionCheckResponse checkComputerSession(String computerCode) {
        if (computerCode == null || computerCode.isBlank()) {
            throw new IllegalArgumentException("Mã máy tính không được để trống!");
        }
        Computer computer = computerRepository.findByCode(computerCode.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy tính với mã = " + computerCode.trim()));

        boolean hasActive = sessionRepository.findByComputerCodeAndStatus(computer.getCode(), Status.ACTIVE).isPresent();

        return new SessionCheckResponse(
                computer.getCode(),
                computer.getZone(),
                computer.getPricePerHour(),
                computer.getStatus(),
                hasActive
        );
    }

    /**
     * 5. LẤY CHI TIẾT 1 PHIÊN THEO ID
     */
    @Transactional(readOnly = true)
    public SessionResponse getSessionById(Long id) {
        Session session = sessionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên chơi với ID = " + id));
        return SessionResponse.fromEntity(session);
    }

    /**
     * 6. LẤY DANH SÁCH TẤT CẢ PHIÊN (Hỗ trợ lọc theo trạng thái, VD: status=ACTIVE để xem các máy đang chơi)
     */
    @Transactional(readOnly = true)
    public List<SessionResponse> getAllSessions(Status status) {
        List<Session> list = (status != null)
                ? sessionRepository.findByStatusOrderByStartedAtDesc(status)
                : sessionRepository.findAll();

        return list.stream()
                .map(SessionResponse::fromEntity)
                .toList();
    }

    /**
     * 6b. LẤY DANH SÁCH TẤT CẢ PHIÊN CÓ PHÂN TRANG & SẮP XẾP
     */
    @Transactional(readOnly = true)
    public PageResponse<SessionResponse> getAllSessions(Status status, Pageable pageable) {
        Page<Session> sessionPage = (status != null)
                ? sessionRepository.findByStatus(status, pageable)
                : sessionRepository.findAll(pageable);

        return PageResponse.fromPage(sessionPage, SessionResponse::fromEntity);
    }

    /**
     * 7. LẤY LỊCH SỬ CHƠI CỦA 1 KHÁCH HÀNG
     */
    @Transactional(readOnly = true)
    public List<SessionResponse> getSessionsByAccountId(Long accountId) {
        if (!accountRepository.existsById(accountId)) {
            throw new ResourceNotFoundException("Không tìm thấy tài khoản khách hàng với ID = " + accountId);
        }

        return sessionRepository.findByAccountIdOrderByStartedAtDesc(accountId)
                .stream()
                .map(SessionResponse::fromEntity)
                .toList();
    }

    /**
     * 7b. LẤY LỊCH SỬ CHƠI CỦA 1 KHÁCH HÀNG CÓ PHÂN TRANG
     */
    @Transactional(readOnly = true)
    public PageResponse<SessionResponse> getSessionsByAccountId(Long accountId, Pageable pageable) {
        if (!accountRepository.existsById(accountId)) {
            throw new ResourceNotFoundException("Không tìm thấy tài khoản khách hàng với ID = " + accountId);
        }

        Page<Session> sessionPage = sessionRepository.findByAccountId(accountId, pageable);
        return PageResponse.fromPage(sessionPage, SessionResponse::fromEntity);
    }

    /**
     * 7c. LẤY LỊCH SỬ PHIÊN CHƠI CỦA 1 MÁY TÍNH CÓ PHÂN TRANG
     */
    @Transactional(readOnly = true)
    public PageResponse<SessionResponse> getSessionsByComputerId(Long computerId, Pageable pageable) {
        if (!computerRepository.existsById(computerId)) {
            throw new ResourceNotFoundException("Không tìm thấy máy tính với ID = " + computerId);
        }

        Page<Session> sessionPage = sessionRepository.findByComputerId(computerId, pageable);
        return PageResponse.fromPage(sessionPage, SessionResponse::fromEntity);
    }

    /**
     * 8. TỰ ĐỘNG ĐÓNG PHIÊN HẾT GIỜ (Dành cho @Scheduled job)
     * Sử dụng Propagation.REQUIRES_NEW để mỗi phiên chạy trong 1 transaction độc lập,
     * tránh lỗi ở 1 phiên làm rollback cả mẻ quét của Scheduler.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public void autoEndExpiredSession(Long sessionId) {
        Session session = lockSession(sessionId).orElse(null);
        if (session == null || session.getStatus() != Status.ACTIVE || session.getExpiresAt().isAfter(LocalDateTime.now())) {
            return; // Đã kết thúc hoặc không tồn tại
        }

        Computer computer = lockComputer(session.getComputer().getId());

        // 1. Cập nhật Session sang ENDED
        session.setStatus(Status.ENDED);
        // Gán thời điểm kết thúc thực tế là mốc hết hạn
        session.setEndedAt(session.getExpiresAt());

        // 2. Mở khoá máy tính trở lại AVAILABLE
        releaseComputer(computer, sessionId);

        // 3. Khách đã chơi hết trọn vẹn số giờ dự kiến, cập nhật remainingMinutes = 0
        Account account = session.getAccount();
        settleClosedSession(account, session, 0);

        sessionRepository.save(session);
        realtimeNotificationService.broadcastComputerStatus(computer);
        log.info("UC-5 Scheduler: Tự động đóng phiên hết giờ [ID={}] trên máy [{}]",
                session.getId(), computer.getCode());
    }

    /**
     * 9. KHÁCH HÀNG ĐĂNG NHẬP MÁY TRẠM — MỞ PHIÊN CHƠI (UC-2)
     * Xác thực thông tin khách bằng SĐT + Mật khẩu, kiểm tra máy trống và mở phiên chơi.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SessionResponse loginAndStartSession(ComputerLoginRequest request) {
        // 1. Validate đầu vào
        if (request.getPhone() == null || request.getPhone().isBlank()) {
            throw new IllegalArgumentException("Số điện thoại không được để trống!");
        }
        if (request.getPassword() == null || request.getPassword().isBlank()) {
            throw new IllegalArgumentException("Mật khẩu không được để trống!");
        }
        if (request.getComputerCode() == null || request.getComputerCode().isBlank()) {
            throw new IllegalArgumentException("Mã máy tính không được để trống!");
        }

        // 2. Validate tài khoản khách hàng
        Account account = accountRepository.findByPhoneWithLock(request.getPhone().trim())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản với số điện thoại: " + request.getPhone()));

        // Kiểm tra mật khẩu bằng BCrypt
        if (!passwordEncoder.matches(request.getPassword(), account.getPasswordHash())) {
            throw new IllegalArgumentException("Mật khẩu không chính xác!");
        }

        // Chỉ tài khoản khách hàng (CUSTOMER) mới được đăng nhập mở phiên chơi máy trạm
        if (account.getRole() != Account.Role.CUSTOMER) {
            throw new IllegalArgumentException("Chỉ tài khoản khách hàng mới có thể đăng nhập mở máy chơi game!");
        }

        // Kiểm tra số dư thời gian chơi
        if (availablePlaytimeValue(account).signum() <= 0) {
            throw badRequest(ErrorCode.INSUFFICIENT_TIME, "Tài khoản đã hết thời gian chơi! Vui lòng nạp thêm giờ trước khi mở máy.");
        }

        // Quy tắc: 1 khách chỉ được mở tối đa 1 phiên ACTIVE cùng thời điểm
        if (sessionRepository.existsByAccountIdAndStatus(account.getId(), Status.ACTIVE)) {
            throw badRequest(ErrorCode.ACTIVE_SESSION_EXISTS, "Tài khoản này đang có phiên chơi tại máy khác! Không thể chơi 2 máy cùng lúc.");
        }

        // 3. Validate máy tính (Dùng Pessimistic Lock để chống 2 khách cùng đăng nhập 1 máy cùng lúc)
        Computer computer = computerRepository.findByCodeWithLock(request.getComputerCode().trim())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy tính với mã: " + request.getComputerCode()));

        Session savedSession = activateSession(account, computer);
        auditLogService.log(account.getPhone(), account.getRole().name(), "LOGIN_START_SESSION", "Session", savedSession.getId(),
                "Khách hàng tự đăng nhập tại máy " + computer.getCode(), null);
        log.info("UC-2 Login: Khách hàng [{}] đăng nhập mở máy [{}] thành công. Phiên: [ID={}], hạn: {}",
                account.getPhone(), computer.getCode(), savedSession.getId(), savedSession.getExpiresAt());
        return SessionResponse.fromEntity(savedSession);
    }

    // Call after locking the account and computer in that order.
    private Session activateSession(Account account, Computer computer) {
        if (computer.getStatus() != Computer.Status.AVAILABLE) {
            throw badRequest(ErrorCode.COMPUTER_NOT_AVAILABLE, "Máy tính [" + computer.getCode() + "] hiện không khả dụng! Trạng thái: " + computer.getStatus());
        }

        if (sessionRepository.existsByComputerIdAndStatus(computer.getId(), Status.ACTIVE)) {
            throw badRequest(ErrorCode.COMPUTER_NOT_AVAILABLE, "Máy tính [" + computer.getCode() + "] đang có phiên chơi đang hoạt động!");
        }

        LocalDateTime now = LocalDateTime.now();
        BigDecimal tariff = computer.getPricePerHour();
        BigDecimal[] converted = availablePlaytimeValue(account).divideAndRemainder(usableTariff(tariff));
        long playableMinutes = minutesWithinLimit(now, converted[0]);
        if (playableMinutes <= 0) {
            throw badRequest(ErrorCode.INSUFFICIENT_TIME, "Tài khoản không đủ thời gian chơi với giá của máy này.");
        }

        Session session = new Session();
        session.setAccount(account);
        session.setComputer(computer);
        session.setPricePerHourSnapshot(tariff);
        session.setPlaytimeRemainder(converted[1]);
        session.setStartedAt(now);
        session.setExpiresAt(now.plusMinutes(playableMinutes));
        session.setStatus(Status.ACTIVE);
        account.setPlaytimeRemainder(BigDecimal.ZERO);

        computer.setStatus(Computer.Status.IN_USE);
        computerRepository.save(computer);

        Session savedSession = sessionRepository.save(session);
        realtimeNotificationService.broadcastComputerStatus(computer);
        return savedSession;
    }

    /**
     * 10. CHUYỂN MÁY TÍNH CHO KHÁCH HÀNG (UC-6)
     * Giữ nguyên phiên chơi và các đơn hàng PENDING.
     * Quy đổi thời gian hết hạn mới theo tỉ lệ đơn giá giữa 2 máy (Dynamic Tariff).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SessionResponse transferComputer(Long sessionId, TransferComputerRequest request) {
        // 1. Kiểm tra phiên chơi
        Session session = lockSession(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên chơi với ID = " + sessionId));

        if (session.getStatus() != Status.ACTIVE) {
            throw badRequest(ErrorCode.SESSION_NOT_ACTIVE, "Chỉ có thể chuyển máy cho phiên chơi đang hoạt động (ACTIVE)!");
        }

        Long oldId = session.getComputer().getId();
        Long targetId = findTargetComputerId(request);
        if (oldId.equals(targetId)) {
            throw badRequest(ErrorCode.TRANSFER_SAME_COMPUTER, "Máy tính mới phải khác máy tính đang sử dụng hiện tại!");
        }
        Computer first = lockComputer(Math.min(oldId, targetId));
        Computer second = lockComputer(Math.max(oldId, targetId));
        Computer oldComputer = oldId.equals(first.getId()) ? first : second;
        Computer newComputer = targetId.equals(first.getId()) ? first : second;
        if (request.getToComputerId() == null && !newComputer.getCode().equalsIgnoreCase(request.getToComputerCode().trim())) {
            throw new ResourceNotFoundException("Không tìm thấy máy tính đích với mã = " + request.getToComputerCode());
        }

        // Kiểm tra máy mới phải AVAILABLE
        if (newComputer.getStatus() != Computer.Status.AVAILABLE) {
            throw badRequest(ErrorCode.COMPUTER_NOT_AVAILABLE, "Máy tính đích [" + newComputer.getCode() + "] hiện không khả dụng! Trạng thái: " + newComputer.getStatus());
        }

        // Đảm bảo máy mới không có phiên ACTIVE sót lại
        if (sessionRepository.existsByComputerIdAndStatus(newComputer.getId(), Status.ACTIVE)) {
            throw badRequest(ErrorCode.COMPUTER_NOT_AVAILABLE, "Máy tính đích [" + newComputer.getCode() + "] đang có phiên chơi đang hoạt động!");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime previousEnd = session.getExpiresAt();
        archiveComputerSegment(session, previousEnd.isBefore(now) ? previousEnd : now, now);

        // 3. THUẬT TOÁN QUY ĐỔI GIỜ ĐỘNG (Dynamic Tariff Calculation)
        // Tính số phút còn lại thực tế của phiên máy cũ
        long remainingMinutes = Math.max(0, Duration.between(now, session.getExpiresAt()).toMinutes());

        BigDecimal oldPrice = session.effectivePricePerHour();
        BigDecimal newPrice = newComputer.getPricePerHour();

        long convertedMinutes = remainingMinutes;
        if (oldPrice.compareTo(BigDecimal.ZERO) > 0 && newPrice.compareTo(BigDecimal.ZERO) > 0) {
            // newMinutes = remainingMinutes * (oldPrice / newPrice)
            BigDecimal converted = BigDecimal.valueOf(remainingMinutes)
                    .multiply(oldPrice)
                    .divide(newPrice, 0, RoundingMode.FLOOR);
            convertedMinutes = minutesWithinLimit(now, converted);
            session.setExpiresAt(now.plusMinutes(convertedMinutes));
        }

        // 4. CẬP NHẬT TRẠNG THÁI MÁY CŨ VÀ MÁY MỚI
        if (request.isMarkOldAsMaintenance()) {
            oldComputer.setStatus(Computer.Status.MAINTENANCE);
        } else {
            oldComputer.setStatus(Computer.Status.AVAILABLE);
        }
        computerRepository.save(oldComputer);

        newComputer.setStatus(Computer.Status.IN_USE);
        computerRepository.save(newComputer);

        // Orders keep the computer recorded when they were placed.
        session.setComputer(newComputer);
        session.setPricePerHourSnapshot(newPrice);
        Session savedSession = sessionRepository.save(session);
        realtimeNotificationService.broadcastComputerStatus(oldComputer);
        realtimeNotificationService.broadcastComputerStatus(newComputer);
        auditLogService.log("TRANSFER_COMPUTER", "Session", sessionId,
                "Chuyển phiên từ " + oldComputer.getCode() + " sang " + newComputer.getCode() + " (quy đổi: " + convertedMinutes + " phút, lý do: " + request.getReason() + ")");
        log.info("UC-6 Transfer: Chuyển máy thành công cho phiên [ID={}]: từ máy [{}] sang máy [{}]. Thời lượng quy đổi: {} phút",
                sessionId, oldComputer.getCode(), newComputer.getCode(), convertedMinutes);

        return SessionResponse.fromEntity(savedSession);
    }

    private void archiveComputerSegment(Session session, LocalDateTime endedAt, LocalDateTime nextStart) {
        boolean opening = session.getComputerSegmentStartedAt() == null;
        LocalDateTime startedAt = opening ? session.getStartedAt() : session.getComputerSegmentStartedAt();
        sessionRepository.insertComputerSegment(session.getId(), session.getComputer().getId(),
                startedAt, endedAt.isBefore(startedAt) ? startedAt : endedAt, opening);
        session.setComputerSegmentStartedAt(nextStart);
    }

    private Long findTargetComputerId(TransferComputerRequest request) {
        if (request.getToComputerId() != null) {
            return request.getToComputerId();
        } else if (request.getToComputerCode() != null && !request.getToComputerCode().isBlank()) {
            return computerRepository.findIdByCode(request.getToComputerCode().trim())
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy tính đích với mã = " + request.getToComputerCode()));
        } else {
            throw new IllegalArgumentException("Vui lòng cung cấp toComputerId hoặc toComputerCode của máy đích!");
        }
    }

    private Computer lockComputer(Long id) {
        return computerRepository.findByIdWithLock(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy tính với ID = " + id));
    }

    // --- HÀM PHỤ TRỢ (HELPER METHOD) TÌM MÁY THEO ID HOẶC THEO CODE (có Pessimistic Lock) ---
    private Computer findComputerFromRequest(StartSessionRequest request) {
        if (request.getComputerId() != null) {
            return computerRepository.findByIdWithLock(request.getComputerId())
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy tính với ID = " + request.getComputerId()));
        } else if (request.getComputerCode() != null && !request.getComputerCode().isBlank()) {
            return computerRepository.findByCodeWithLock(request.getComputerCode().trim())
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy tính với mã = " + request.getComputerCode()));
        } else {
            throw new IllegalArgumentException("Vui lòng cung cấp computerId hoặc computerCode để mở máy!");
        }
    }
    // Lock order for every gaming-balance operation: account -> session -> computers.
    private java.util.Optional<Session> lockSession(Long id) {
        var accountId = sessionRepository.findAccountId(id);
        if (accountId.isEmpty()) return java.util.Optional.empty();
        accountRepository.findByIdWithLock(accountId.get()).orElseThrow();
        return sessionRepository.findByIdWithLock(id);
    }
}
