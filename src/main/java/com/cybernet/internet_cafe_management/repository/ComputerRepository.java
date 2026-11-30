package com.cybernet.internet_cafe_management.repository;

import java.util.Optional;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.cybernet.internet_cafe_management.entity.Computer;

@Repository
public interface ComputerRepository extends JpaRepository<Computer, Long>, JpaSpecificationExecutor<Computer> {
    boolean existsByCode(String code);
    boolean existsByIpAddress(String ipAddress);
    boolean existsByIpAddressAndIdNot(String ipAddress, Long id);

    Optional<Computer> findByCode(String code);

    @Query("SELECT c.id FROM Computer c WHERE c.code = :code")
    Optional<Long> findIdByCode(@Param("code") String code);

    Page<Computer> findByStatus(Computer.Status status, Pageable pageable);

    Page<Computer> findByZone(String zone, Pageable pageable);

    // Đếm số lượng máy trạm thuộc một khu vực (theo chuỗi mã zone code)
    @Query(value = "SELECT COUNT(*) FROM computers WHERE UPPER(zone) = UPPER(:zoneCode)", nativeQuery = true)
    long countComputersByZoneCode(@Param("zoneCode") String zoneCode);

    interface ZoneCount {
        String getZoneCode();
        long getComputerCount();
    }

    @Query("SELECT UPPER(c.zone) AS zoneCode, COUNT(c) AS computerCount FROM Computer c GROUP BY UPPER(c.zone)")
    List<ZoneCount> countComputersByZone();

    // Khóa bi quan (Pessimistic Lock) khi mở máy hoặc chuyển máy theo ID - Dùng nativeQuery tương thích mọi phiên bản MySQL/MariaDB
    @Query(value = "SELECT * FROM computers WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<Computer> findByIdWithLock(@Param("id") Long id);

    // Khóa bi quan (Pessimistic Lock) khi mở máy hoặc chuyển máy theo Code - Dùng nativeQuery tương thích mọi phiên bản MySQL/MariaDB
    @Query(value = "SELECT * FROM computers WHERE code = :code FOR UPDATE", nativeQuery = true)
    Optional<Computer> findByCodeWithLock(@Param("code") String code);
}
