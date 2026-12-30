package com.cybernet.internet_cafe_management.dto.request;

import com.cybernet.internet_cafe_management.entity.Computer.Status;
import jakarta.validation.constraints.NotNull;

/** Request DTO: chỉ đổi trạng thái máy trạm (Admin / Staff), không mang giá hay thông số. */
public record UpdateComputerStatusRequest(
        @NotNull(message = "Trạng thái máy không được để trống") Status status) {
}
