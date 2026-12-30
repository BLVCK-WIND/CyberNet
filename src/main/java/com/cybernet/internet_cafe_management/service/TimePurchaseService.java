package com.cybernet.internet_cafe_management.service;

import com.cybernet.internet_cafe_management.dto.request.CreateTimePurchaseRequest;
import com.cybernet.internet_cafe_management.dto.response.PageResponse;
import com.cybernet.internet_cafe_management.dto.response.TimePurchaseResponse;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.PlaytimeMinutes;
import com.cybernet.internet_cafe_management.entity.TimePurchase;
import com.cybernet.internet_cafe_management.entity.TimePurchase.Status;
import com.cybernet.internet_cafe_management.exception.DomainException;
import com.cybernet.internet_cafe_management.exception.ErrorCode;
import com.cybernet.internet_cafe_management.exception.ResourceNotFoundException;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.TimePurchaseRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
public class TimePurchaseService {

    // What 15 standard minutes cost. Checked on the amount: 2,417 to 2,499 VND also round to 15 minutes.
    // The sale screens use the same minimum and message (MIN_SALE_MINUTES in vndAmount.ts).
    private static final BigDecimal MINIMUM_SALE = BigDecimal.valueOf(2_500);

    private final TimePurchaseRepository timePurchaseRepository;
    private final AccountRepository accountRepository;
    private final SessionService sessionService;
    private final AuditLogService auditLogService;

    // Dependency Injection qua Constructor
    public TimePurchaseService(TimePurchaseRepository timePurchaseRepository,
                               AccountRepository accountRepository,
                               SessionService sessionService,
                               AuditLogService auditLogService) {
        this.timePurchaseRepository = timePurchaseRepository;
        this.accountRepository = accountRepository;
        this.sessionService = sessionService;
        this.auditLogService = auditLogService;
    }

    /**
     * 1. Tạo yêu cầu mua giờ chơi mới (Trạng thái ban đầu luôn là PENDING_PAYMENT).
     * Được gọi khi khách quét QR chọn mua giờ trên điện thoại hoặc nhân viên tạo đơn tại quầy.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TimePurchaseResponse createTimePurchase(CreateTimePurchaseRequest request, Long actorId, String idempotencyKey) {
        // Validate dữ liệu đầu vào cơ bản
        if (request.getMinutes() <= 0) {
            throw new IllegalArgumentException("Số phút nạp phải lớn hơn 0!");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Số tiền thanh toán phải lớn hơn 0!");
        }
        // Reject before saving: a fractional QR purchase would stay PENDING with no usable quote.
        VndAmount.requireWhole(request.getAmount());
        if (request.getPaymentMethod() == null) {
            throw new IllegalArgumentException("Phương thức thanh toán không được để trống (chọn QR hoặc CASH)!");
        }

        String key = normalizeIdempotencyKey(idempotencyKey);
        if (key != null) {
            // Serialize requests by cashier so a simultaneous retry reads the committed purchase.
            Account actor = accountRepository.findByIdWithLock(actorId)
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy nhân viên tạo phiếu nạp giờ!"));
            if (actor.getRole() == Account.Role.CUSTOMER) {
                throw new DomainException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                        "Tài khoản khách hàng không được tạo phiếu nạp giờ tại quầy.");
            }
            var existing = timePurchaseRepository.findByIdempotencyActorIdAndIdempotencyKey(actorId, key);
            if (existing.isPresent()) {
                return replayPurchase(existing.get(), request);
            }
        }

        // Only a new sale is checked. A purchase saved before these rules can still be replayed, confirmed or cancelled.
        // The minimum comes first: correcting 7 minutes to 8 would only lead to a second refusal.
        requireMinimumSale(request);
        requireMatchingMinutes(request);

        // Tìm tài khoản khách hàng được cộng giờ
        Account customer = accountRepository.findById(request.getAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản khách hàng với ID = " + request.getAccountId()));
        if (customer.getRole() != Account.Role.CUSTOMER) {
            throw new DomainException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    "Chỉ có thể nạp giờ cho tài khoản khách hàng.");
        }

        // Chuyển đổi từ DTO sang Entity để chuẩn bị lưu vào Database
        TimePurchase timePurchase = new TimePurchase();
        timePurchase.setAccount(customer);
        timePurchase.setMinutes(request.getMinutes());
        timePurchase.setAmount(request.getAmount());
        timePurchase.setPaymentMethod(request.getPaymentMethod());
        timePurchase.setStatus(Status.PENDING_PAYMENT); // Mặc định là chờ thanh toán
        if (key != null) {
            timePurchase.setIdempotencyActorId(actorId);
            timePurchase.setIdempotencyKey(key);
        }

        TimePurchase saved = timePurchaseRepository.save(timePurchase);
        log.info("TimePurchase: Tạo yêu cầu nạp giờ [ID={}] cho tài khoản [{}], số phút: {}, số tiền: {} VND, phương thức: {}",
                saved.getId(), customer.getPhone(), saved.getMinutes(), saved.getAmount(), saved.getPaymentMethod());
        return TimePurchaseResponse.fromEntity(saved);
    }

    private void requireMinimumSale(CreateTimePurchaseRequest request) {
        if (request.getAmount().compareTo(MINIMUM_SALE) < 0) {
            throw new DomainException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    "Mua giờ tối thiểu là 15 phút (2.500đ).");
        }
    }

    private void requireMatchingMinutes(CreateTimePurchaseRequest request) {
        int expected = PlaytimeMinutes.forAmount(request.getAmount());
        if (request.getMinutes() != expected) {
            throw new DomainException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    String.format(Locale.forLanguageTag("vi-VN"),
                            "Số phút (%d) không khớp số tiền %,dđ: 10.000đ = 60 phút, nên phải là %d phút.",
                            request.getMinutes(), request.getAmount().toBigInteger(), expected));
        }
    }

    private String normalizeIdempotencyKey(String header) {
        if (header == null) return null;
        try {
            String uuid = UUID.fromString(header).toString();
            if (uuid.equalsIgnoreCase(header)) return uuid;
        } catch (IllegalArgumentException ignored) {
            // Non-canonical UUID values get the same error response.
        }
        throw new DomainException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                "Idempotency-Key phải là một UUID hợp lệ.");
    }

    private TimePurchaseResponse replayPurchase(TimePurchase purchase, CreateTimePurchaseRequest request) {
        if (!purchase.getAccount().getId().equals(request.getAccountId())
                || purchase.getMinutes() != request.getMinutes()
                || purchase.getAmount().compareTo(request.getAmount()) != 0
                || purchase.getPaymentMethod() != request.getPaymentMethod()) {
            throw new DomainException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
                    "Mã giao dịch này đã được dùng cho một phiếu nạp khác.");
        }
        return TimePurchaseResponse.fromEntity(purchase);
    }

    /**
     * 2. Nhân viên xác nhận thanh toán (CONFIRM).
     * CỰC KỲ QUAN TRỌNG: Phải dùng @Transactional để đảm bảo tính nguyên tử (Atomicity).
     * Cả 2 thao tác: (1) Đổi trạng thái giao dịch thành CONFIRMED và (2) Cộng giờ cho khách
     * phải cùng thành công. Nếu 1 trong 2 gặp lỗi, DB sẽ tự rollback toàn bộ!
     */
    @Transactional
    public TimePurchaseResponse confirmTimePurchase(Long timePurchaseId, Long staffAccountId) {
        // Tìm giao dịch nạp giờ
        TimePurchase timePurchase = timePurchaseRepository.findByIdWithLock(timePurchaseId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch mua giờ với ID = " + timePurchaseId));

        // Kiểm tra logic trạng thái: Chỉ đơn PENDING_PAYMENT mới được phép xác nhận
        if (timePurchase.getStatus() != Status.PENDING_PAYMENT) {
            throw new IllegalStateException("Giao dịch không ở trạng thái chờ thanh toán! Trạng thái hiện tại: " + timePurchase.getStatus());
        }

        // Tìm tài khoản nhân viên xác nhận
        Account staff = accountRepository.findById(staffAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản nhân viên với ID = " + staffAccountId));

        // Kiểm tra quyền: Chỉ STAFF hoặc ADMIN mới được duyệt thanh toán
        if (staff.getRole() == Account.Role.CUSTOMER) {
            throw new IllegalArgumentException("Tài khoản này là Khách hàng, không có quyền duyệt thanh toán!");
        }

        // 1. Cập nhật thông tin xác nhận cho TimePurchase
        timePurchase.setStatus(Status.CONFIRMED);
        timePurchase.setConfirmedByStaff(staff);
        timePurchase.setConfirmedAt(LocalDateTime.now());

        var credit = sessionService.creditPurchasedMinutes(timePurchase.getAccount().getId(), timePurchase.getMinutes());
        Account customer = credit.account();
        timePurchase.setAppliedMachineMinutes(credit.machineMinutes());
        timePurchase.setAppliedSessionId(credit.sessionId());
        timePurchase.setAppliedPricePerHour(credit.pricePerHour());

        // 3. Lưu giao dịch đã cập nhật
        TimePurchase updated = timePurchaseRepository.save(timePurchase);
        auditLogService.log("CONFIRM_TIME_PURCHASE", "TimePurchase", timePurchaseId,
                "Duyệt nạp " + timePurchase.getMinutes() + " phút cho khách " + customer.getPhone() + " bởi staffId=" + staffAccountId);
        log.info("TimePurchase Confirm: Nhân viên [ID={}] duyệt nạp giờ [ID={}]. Cộng {} phút cho khách [{}], gia hạn máy {} phút",
                staffAccountId, timePurchaseId, timePurchase.getMinutes(), customer.getPhone(), credit.machineMinutes());
        return TimePurchaseResponse.fromEntity(updated);
    }

    /**
     * 3. Huỷ giao dịch mua giờ (khi khách đổi ý hoặc quá thời gian không thanh toán).
     * Chỉ huỷ được khi đang ở trạng thái PENDING_PAYMENT.
     */
    @Transactional
    public TimePurchaseResponse cancelTimePurchase(Long timePurchaseId) {
        TimePurchase timePurchase = timePurchaseRepository.findByIdWithLock(timePurchaseId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch mua giờ với ID = " + timePurchaseId));

        if (timePurchase.getStatus() != Status.PENDING_PAYMENT) {
            throw new IllegalStateException("Chỉ có thể huỷ giao dịch đang chờ thanh toán! Trạng thái hiện tại: " + timePurchase.getStatus());
        }

        timePurchase.setStatus(Status.CANCELLED);
        TimePurchase updated = timePurchaseRepository.save(timePurchase);
        auditLogService.log("CANCEL_TIME_PURCHASE", "TimePurchase", timePurchaseId, "Hủy yêu cầu nạp giờ #" + timePurchaseId);
        log.warn("TimePurchase Cancel: Đã huỷ yêu cầu nạp giờ [ID={}]", timePurchaseId);
        return TimePurchaseResponse.fromEntity(updated);
    }

    /**
     * 4. Lấy chi tiết 1 giao dịch theo ID.
     */
    @Transactional(readOnly = true)
    public TimePurchaseResponse getTimePurchaseById(Long id) {
        TimePurchase timePurchase = timePurchaseRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch mua giờ với ID = " + id));
        return TimePurchaseResponse.fromEntity(timePurchase);
    }

    /**
     * 5. Lấy danh sách giao dịch (hỗ trợ lọc theo trạng thái, VD: PENDING_PAYMENT).
     */
    @Transactional(readOnly = true)
    public List<TimePurchaseResponse> getAllTimePurchases(Status status) {
        List<TimePurchase> list = (status != null)
                ? timePurchaseRepository.findByStatusOrderByCreatedAtDesc(status)
                : timePurchaseRepository.findAll();

        return list.stream()
                .map(TimePurchaseResponse::fromEntity)
                .toList();
    }

    /**
     * 5b. Lấy danh sách giao dịch có phân trang & sắp xếp
     */
    @Transactional(readOnly = true)
    public PageResponse<TimePurchaseResponse> getAllTimePurchases(Status status, Pageable pageable) {
        Page<TimePurchase> page = (status != null)
                ? timePurchaseRepository.findByStatus(status, pageable)
                : timePurchaseRepository.findAll(pageable);

        return PageResponse.fromPage(page, TimePurchaseResponse::fromEntity);
    }

    /**
     * 6. Lấy toàn bộ lịch sử nạp giờ của 1 tài khoản khách hàng cụ thể.
     */
    @Transactional(readOnly = true)
    public List<TimePurchaseResponse> getTimePurchasesByAccountId(Long accountId) {
        if (!accountRepository.existsById(accountId)) {
            throw new ResourceNotFoundException("Không tìm thấy tài khoản khách hàng với ID = " + accountId);
        }

        return timePurchaseRepository.findByAccountIdOrderByCreatedAtDesc(accountId)
                .stream()
                .map(TimePurchaseResponse::fromEntity)
                .toList();
    }

    /**
     * 6b. Lấy toàn bộ lịch sử nạp giờ của 1 tài khoản có phân trang
     */
    @Transactional(readOnly = true)
    public PageResponse<TimePurchaseResponse> getTimePurchasesByAccountId(Long accountId, Pageable pageable) {
        if (!accountRepository.existsById(accountId)) {
            throw new ResourceNotFoundException("Không tìm thấy tài khoản khách hàng với ID = " + accountId);
        }

        Page<TimePurchase> page = timePurchaseRepository.findByAccountId(accountId, pageable);
        return PageResponse.fromPage(page, TimePurchaseResponse::fromEntity);
    }
}
