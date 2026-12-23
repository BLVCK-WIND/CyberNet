package com.cybernet.internet_cafe_management.service;

import com.cybernet.internet_cafe_management.exception.DomainException;
import com.cybernet.internet_cafe_management.exception.ErrorCode;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;

/**
 * VND has no minor unit, so a sale or deposit must be a whole number of dong.
 * 10000.00 is whole; 10000.50 is not. The DTOs keep {@code @Digits(fraction = 2)}
 * because Bean Validation counts trailing zeros as fraction digits.
 */
public final class VndAmount {
    static final String NOT_WHOLE = "Số tiền phải là số nguyên VNĐ, không có phần lẻ.";

    private VndAmount() {}

    static boolean isWhole(BigDecimal amount) {
        return amount != null && amount.stripTrailingZeros().scale() <= 0;
    }

    static void requireWhole(BigDecimal amount) {
        if (!isWhole(amount)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR, NOT_WHOLE);
        }
    }
}
