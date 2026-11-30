package com.cybernet.internet_cafe_management.controller;

import com.cybernet.internet_cafe_management.service.VietQrService;
import com.cybernet.internet_cafe_management.service.VietQrService.VietQrResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

@RestController
public class VietQrController {
    private final VietQrService vietQrService;

    public VietQrController(VietQrService vietQrService) {
        this.vietQrService = vietQrService;
    }

    @GetMapping("/api/orders/{id}/vietqr")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'STAFF', 'ADMIN')")
    public ResponseEntity<VietQrResponse> order(@PathVariable Long id, Principal caller) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(vietQrService.forOrder(id, caller.getName()));
    }

    @GetMapping("/api/time-purchases/{id}/vietqr")
    @PreAuthorize("hasAnyRole('STAFF', 'ADMIN')")
    public ResponseEntity<VietQrResponse> timePurchase(@PathVariable Long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(vietQrService.forTimePurchase(id));
    }
}
