package com.cybernet.internet_cafe_management.service;

import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Order;
import com.cybernet.internet_cafe_management.entity.TimePurchase;
import com.cybernet.internet_cafe_management.exception.DomainException;
import com.cybernet.internet_cafe_management.exception.ErrorCode;
import com.cybernet.internet_cafe_management.exception.ResourceNotFoundException;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.OrderRepository;
import com.cybernet.internet_cafe_management.repository.TimePurchaseRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;

@Service
@Transactional(readOnly = true)
public class VietQrService {
    private final OrderRepository orderRepository;
    private final TimePurchaseRepository timePurchaseRepository;
    private final AccountRepository accountRepository;
    private final String bankId;
    private final String accountNo;
    private final String accountName;
    private final String template;

    public VietQrService(OrderRepository orderRepository, TimePurchaseRepository timePurchaseRepository,
                         AccountRepository accountRepository,
                         @Value("${payments.vietqr.bank-id}") String bankId,
                         @Value("${payments.vietqr.account-no}") String accountNo,
                         @Value("${payments.vietqr.account-name}") String accountName,
                         @Value("${payments.vietqr.template}") String template) {
        this.orderRepository = orderRepository;
        this.timePurchaseRepository = timePurchaseRepository;
        this.accountRepository = accountRepository;
        this.bankId = bankId.trim();
        this.accountNo = accountNo.trim();
        this.accountName = accountName.trim();
        this.template = template.trim();
    }

    public VietQrResponse forOrder(Long id, String callerPhone) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn hàng!"));
        Account owner = order.getAccount();
        if (owner == null && order.getSession() != null) {
            owner = order.getSession().getAccount();
        }
        CustomerOwnership.requireOwner(accountRepository.findByPhone(callerPhone).orElse(null), owner);
        if (order.getPaymentMethod() != Order.PaymentMethod.QR
                || order.getStatus() != Order.Status.PENDING_PAYMENT) {
            throw new DomainException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
                    "Chỉ có thể tạo mã VietQR cho đơn chuyển khoản đang chờ thanh toán.");
        }
        return create(order.getTotalAmount(), "ORDER CYBERNET " + id);
    }

    public VietQrResponse forTimePurchase(Long id) {
        TimePurchase purchase = timePurchaseRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiếu nạp giờ!"));
        if (purchase.getPaymentMethod() != TimePurchase.PaymentMethod.QR
                || purchase.getStatus() != TimePurchase.Status.PENDING_PAYMENT) {
            throw new DomainException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
                    "Chỉ có thể tạo mã VietQR cho phiếu nạp chuyển khoản đang chờ thanh toán.");
        }
        return create(purchase.getAmount(), "NAP GIO " + id);
    }

    private VietQrResponse create(BigDecimal amount, String content) {
        if (!bankId.matches("[a-zA-Z0-9]{2,30}") || !accountNo.matches("[a-zA-Z0-9]{1,19}")
                || !template.matches("[a-zA-Z0-9_-]{1,40}")) {
            throw new DomainException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.PAYMENT_UNAVAILABLE,
                    "Quán chưa cấu hình tài khoản nhận tiền VietQR. Vui lòng liên hệ nhân viên.");
        }

        BigDecimal wholeAmount = amount.stripTrailingZeros();
        if (wholeAmount.signum() <= 0 || !VndAmount.isWhole(amount)
                || wholeAmount.precision() - wholeAmount.scale() > 13) {
            throw new DomainException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    "Số tiền VietQR phải là số nguyên dương và tối đa 13 chữ số.");
        }

        String amountText = wholeAmount.toPlainString();
        var link = UriComponentsBuilder.fromUriString("https://img.vietqr.io/image")
                .pathSegment("{bankId}-{accountNo}-{template}.svg")
                .queryParam("amount", "{amount}")
                .queryParam("addInfo", "{content}");
        if (!accountName.isBlank()) {
            link.queryParam("accountName", "{accountName}");
        }
        Object[] values = accountName.isBlank()
                ? new Object[]{bankId, accountNo, template, amountText, content}
                : new Object[]{bankId, accountNo, template, amountText, content, accountName};
        String url = link.encode().buildAndExpand(values).toUriString();
        return new VietQrResponse(url, amountText, accountNo, bankId, content);
    }

    public record VietQrResponse(String qrUrl, String amount, String accountNo, String bankId, String content) {}
}
