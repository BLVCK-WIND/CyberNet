package com.cybernet.internet_cafe_management.service;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cybernet.internet_cafe_management.dto.request.CreateComputerRequest;
import com.cybernet.internet_cafe_management.dto.request.UpdateComputerRequest;
import com.cybernet.internet_cafe_management.dto.response.ComputerResponse;
import com.cybernet.internet_cafe_management.dto.response.PageResponse;
import com.cybernet.internet_cafe_management.entity.Computer;
import com.cybernet.internet_cafe_management.entity.Session;
import com.cybernet.internet_cafe_management.exception.ResourceNotFoundException;
import com.cybernet.internet_cafe_management.repository.ComputerRepository;
import com.cybernet.internet_cafe_management.repository.OrderRepository;
import com.cybernet.internet_cafe_management.repository.SessionRepository;
import com.cybernet.internet_cafe_management.repository.specification.ComputerSpecification;

@Service
public class ComputerService {
    private final ComputerRepository computerRepository;
    private final com.cybernet.internet_cafe_management.repository.ZoneRepository zoneRepository;
    private final SessionRepository sessionRepository;
    private final OrderRepository orderRepository;
    private final RealtimeNotificationService realtimeNotificationService;

    public ComputerService(
            ComputerRepository computerRepository,
            com.cybernet.internet_cafe_management.repository.ZoneRepository zoneRepository,
            SessionRepository sessionRepository,
            OrderRepository orderRepository,
            RealtimeNotificationService realtimeNotificationService) {
        this.computerRepository = computerRepository;
        this.zoneRepository = zoneRepository;
        this.sessionRepository = sessionRepository;
        this.orderRepository = orderRepository;
        this.realtimeNotificationService = realtimeNotificationService;
    }

    // Tạo máy mới
    public ComputerResponse createComputer(CreateComputerRequest request) {
        String cleanCode = request.getCode() != null ? request.getCode().trim().toUpperCase() : "";
        if (computerRepository.existsByCode(cleanCode)) {
            throw new IllegalArgumentException("Mã máy tính [" + cleanCode + "] đã tồn tại!");
        }

        String cleanIp = request.getIpAddress() != null ? request.getIpAddress().trim() : "";
        if (computerRepository.existsByIpAddress(cleanIp)) {
            throw new IllegalArgumentException("Địa chỉ IP [" + cleanIp + "] đã được sử dụng bởi máy khác!");
        }

        Computer computer = new Computer();
        computer.setCode(cleanCode);
        computer.setPricePerHour(request.getPricePerHour());
        computer.setIpAddress(cleanIp);
        computer.setStatus(request.getStatus() != null ? request.getStatus() : Computer.Status.AVAILABLE);
        computer.setZone(validateZone(request.getZone(), null));

        Computer saved = computerRepository.save(computer);
        realtimeNotificationService.broadcastComputerStatus(saved);
        return ComputerResponse.fromEntity(saved);
    }

    // Lấy tất cả máy
    public List<ComputerResponse> getAllComputers() {
        return computerRepository.findAll()
                .stream()
                .map(ComputerResponse::fromEntity)
                .toList();
    }

    // Lấy danh sách máy có phân trang & lọc theo status/zone
    public PageResponse<ComputerResponse> getAllComputers(Computer.Status status, String zone, Pageable pageable) {
        Page<Computer> page;
        if (status != null) {
            page = computerRepository.findByStatus(status, pageable);
        } else if (zone != null) {
            page = computerRepository.findByZone(zone, pageable);
        } else {
            page = computerRepository.findAll(pageable);
        }
        return PageResponse.fromPage(page, ComputerResponse::fromEntity);
    }

    // Tìm kiếm và lọc máy tính nâng cao (Specification Pattern)
    public PageResponse<ComputerResponse> searchComputers(
            Computer.Status status,
            String zone,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            String keyword,
            Pageable pageable) {

        Specification<Computer> spec = ComputerSpecification.filter(status, zone == null ? null : zone.trim().toUpperCase(java.util.Locale.ROOT), minPrice, maxPrice, keyword);
        Page<Computer> page = computerRepository.findAll(spec, pageable);
        return PageResponse.fromPage(page, ComputerResponse::fromEntity);
    }

    // Lấy máy theo id
    public ComputerResponse getComputerById(Long id) {
        Computer computer = computerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy có id:" + id));
        return ComputerResponse.fromEntity(computer);
    }

    // Xoá máy theo id
    @Transactional
    public void deleteComputer(Long id) {
        Computer computer = computerRepository.findByIdWithLock(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy có id:" + id));

        if (computer.getStatus() == Computer.Status.IN_USE || sessionRepository.existsByComputerIdAndStatus(computer.getId(), Session.Status.ACTIVE)) {
            throw new IllegalStateException("Không thể xóa máy trạm đang có phiên chơi hoạt động!");
        }

        if (sessionRepository.existsByComputerId(computer.getId())) {
            throw new IllegalStateException("Không thể xóa máy trạm đã có lịch sử phiên chơi. Hãy chuyển trạng thái máy sang BẢO TRÌ!");
        }

        if (orderRepository.existsByComputerId(computer.getId())) {
            throw new IllegalStateException("Không thể xóa máy trạm đã có lịch sử đơn hàng. Hãy chuyển trạng thái máy sang BẢO TRÌ!");
        }

        computerRepository.delete(computer);
    }

    // Cập nhật thông tin máy trạm
    @Transactional
    public ComputerResponse updateComputer(Long id, UpdateComputerRequest request) {
        Computer computer = computerRepository.findByIdWithLock(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy máy có id:" + id));

        if (request.getCode() != null && !request.getCode().isBlank() && !request.getCode().trim().equalsIgnoreCase(computer.getCode())) {
            String cleanCode = request.getCode().trim().toUpperCase();
            if (computerRepository.existsByCode(cleanCode)) {
                throw new IllegalArgumentException("Mã máy tính [" + cleanCode + "] đã tồn tại!");
            }
            computer.setCode(cleanCode);
        }

        if (request.getIpAddress() != null && !request.getIpAddress().isBlank() && !request.getIpAddress().trim().equalsIgnoreCase(computer.getIpAddress())) {
            String cleanIp = request.getIpAddress().trim();
            if (computerRepository.existsByIpAddressAndIdNot(cleanIp, computer.getId())) {
                throw new IllegalArgumentException("Địa chỉ IP [" + cleanIp + "] đã được sử dụng bởi máy khác!");
            }
            computer.setIpAddress(cleanIp);
        }

        if (request.getStatus() != null && request.getStatus() != computer.getStatus()) {
            if (sessionRepository.existsByComputerIdAndStatus(computer.getId(), Session.Status.ACTIVE)) {
                throw new IllegalStateException("Không thể đổi trạng thái khi máy đang có phiên chơi hoạt động!");
            }
            computer.setStatus(request.getStatus());
        }

        if (request.getPricePerHour() != null) {
            computer.setPricePerHour(request.getPricePerHour());
        }
        if (request.getZone() != null) {
            computer.setZone(validateZone(request.getZone(), computer.getZone()));
        }

        Computer saved = computerRepository.save(computer);
        realtimeNotificationService.broadcastComputerStatus(saved);
        return ComputerResponse.fromEntity(saved);
    }
    private String validateZone(String value, String existing) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Zone code is required.");
        String code = value.trim().toUpperCase(java.util.Locale.ROOT);
        var zone = zoneRepository.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new ResourceNotFoundException("Zone does not exist: " + code));
        if (!zone.isActive() && !code.equals(existing)) {
            throw new IllegalArgumentException("Zone is inactive: " + code);
        }
        return code;
    }
}
