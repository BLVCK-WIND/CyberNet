package com.cybernet.internet_cafe_management.repository;

import com.cybernet.internet_cafe_management.entity.Account;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.List;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<Account> {

    interface SpendingRank {
        Long getAccountId();
        String getName();
        String getPhone();
        BigDecimal getTotalSpent();
        int getRemainingMinutes();
    }

    @Query(value = """
            SELECT a.id AS accountId, a.name, a.phone, totals.spent AS totalSpent,
                   a.remaining_minutes AS remainingMinutes
            FROM (
                SELECT account_id, SUM(amount) AS spent
                FROM (
                    SELECT COALESCE(o.account_id, s.account_id) AS account_id, SUM(o.total_amount) AS amount
                    FROM orders o LEFT JOIN sessions s ON s.id = o.session_id AND o.account_id IS NULL
                    WHERE o.status = 'CONFIRMED' AND o.confirmed_at >= :fromTime AND o.confirmed_at < :toTime
                    GROUP BY COALESCE(o.account_id, s.account_id)
                    UNION ALL
                    SELECT p.account_id, SUM(p.amount)
                    FROM time_purchases p
                    WHERE p.status = 'CONFIRMED' AND p.confirmed_at >= :fromTime AND p.confirmed_at < :toTime
                    GROUP BY p.account_id
                ) payments
                WHERE account_id IS NOT NULL
                GROUP BY account_id
                ORDER BY spent DESC, account_id
                LIMIT :limit
            ) totals JOIN accounts a ON a.id = totals.account_id
            ORDER BY totals.spent DESC, a.id
            """, nativeQuery = true)
    List<SpendingRank> findTopSpenders(@Param("fromTime") LocalDateTime fromTime,
                                       @Param("toTime") LocalDateTime toTime, @Param("limit") int limit);

    interface RoleTotals {
        Account.Role getRole();
        long getAccountCount();
        long getRemainingMinutes();
    }

    @org.springframework.data.jpa.repository.Query("select a.role as role, count(a) as accountCount, coalesce(sum(a.remainingMinutes), 0) as remainingMinutes from Account a group by a.role")
    java.util.List<RoleTotals> summarizeRoles();

    @org.springframework.data.jpa.repository.Query("select a.role as role, count(a) as accountCount, coalesce(sum(a.remainingMinutes), 0) as remainingMinutes from Account a where a.role = :role group by a.role")
    java.util.List<RoleTotals> summarizeRole(@org.springframework.data.repository.query.Param("role") Account.Role role);

    @org.springframework.data.jpa.repository.Query(value = "SELECT * FROM accounts WHERE id = :id FOR UPDATE", nativeQuery = true)
    java.util.Optional<Account> findByIdWithLock(@org.springframework.data.repository.query.Param("id") Long id);

    @org.springframework.data.jpa.repository.Query(value = "SELECT * FROM accounts WHERE phone = :phone FOR UPDATE", nativeQuery = true)
    java.util.Optional<Account> findByPhoneWithLock(@org.springframework.data.repository.query.Param("phone") String phone);

    // Tìm kiếm tài khoản theo SĐT (dùng khi đăng nhập hoặc kiểm tra)
    Optional<Account> findByPhone(String phone);

    @Query("SELECT a.id FROM Account a WHERE a.phone = :phone")
    Optional<Long> findAccountIdByPhone(@Param("phone") String phone);

    @Query("SELECT a.role FROM Account a WHERE a.id = :id AND a.phone = :phone")
    Optional<Account.Role> findRoleByIdAndPhone(@Param("id") Long id, @Param("phone") String phone);

    // Kiểm tra xem SĐT đã có người đăng ký chưa (tránh trùng tài khoản)
    boolean existsByPhone(String phone);

    // Phân trang danh sách tài khoản theo vai trò
    Page<Account> findByRole(Account.Role role, Pageable pageable);

    long countByRole(Account.Role role);

    long countByRoleAndPasswordHashNot(Account.Role role, String passwordHash);
}
