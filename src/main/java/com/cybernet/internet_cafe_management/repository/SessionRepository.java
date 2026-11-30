package com.cybernet.internet_cafe_management.repository;

import com.cybernet.internet_cafe_management.entity.Session;
import com.cybernet.internet_cafe_management.entity.Session.Status;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SessionRepository extends JpaRepository<Session, Long> {

    @org.springframework.data.jpa.repository.Query(value = "SELECT * FROM sessions WHERE id = :id FOR UPDATE", nativeQuery = true)
    java.util.Optional<Session> findByIdWithLock(@org.springframework.data.repository.query.Param("id") Long id);

    @org.springframework.data.jpa.repository.Query("select s.account.id from Session s where s.id = :id")
    java.util.Optional<Long> findAccountId(@org.springframework.data.repository.query.Param("id") Long id);

    @org.springframework.data.jpa.repository.Query(value = "SELECT * FROM sessions WHERE account_id = :id AND status = 'ACTIVE' FOR UPDATE", nativeQuery = true)
    java.util.Optional<Session> findActiveByAccountIdWithLock(@org.springframework.data.repository.query.Param("id") Long id);

    // Phân trang danh sách phiên theo trạng thái
    @EntityGraph(attributePaths = {"account", "computer"})
    Page<Session> findByStatus(Status status, Pageable pageable);

    @Override
    @EntityGraph(attributePaths = {"account", "computer"})
    Page<Session> findAll(Pageable pageable);

    // Phân trang lịch sử phiên chơi của 1 khách hàng
    @EntityGraph(attributePaths = {"account", "computer"})
    Page<Session> findByAccountId(Long accountId, Pageable pageable);

    // Phân trang lịch sử phiên chơi của 1 máy tính cụ thể
    @EntityGraph(attributePaths = {"account", "computer"})
    Page<Session> findByComputerId(Long computerId, Pageable pageable);

    // Tìm phiên chơi đang ACTIVE của 1 máy tính cụ thể (1 máy chỉ có tối đa 1 phiên ACTIVE)
    Optional<Session> findByComputerIdAndStatus(Long computerId, Status status);

    // Tìm phiên chơi đang ACTIVE dựa vào mã máy (VD: "PC-01") — Phục vụ tính năng quét mã QR tại bàn
    Optional<Session> findByComputerCodeAndStatus(String computerCode, Status status);

    // Tìm phiên chơi đang ACTIVE của 1 tài khoản khách hàng (1 khách chỉ có tối đa 1 phiên ACTIVE)
    Optional<Session> findByAccountIdAndStatus(Long accountId, Status status);

    // Kiểm tra nhanh xem máy tính có đang có phiên ACTIVE nào không
    boolean existsByComputerIdAndStatus(Long computerId, Status status);

    boolean existsByComputerIdAndStatusAndIdNot(Long computerId, Status status, Long excludedId);

    // Kiểm tra xem máy tính đã từng có phiên chơi nào trong lịch sử chưa
    @Query(value = """
            SELECT CASE WHEN EXISTS (SELECT 1 FROM sessions WHERE computer_id = :computerId)
                  OR EXISTS (SELECT 1 FROM session_computer_segments WHERE computer_id = :computerId)
                  THEN 1 ELSE 0 END
            """, nativeQuery = true)
    int hasComputerHistory(@Param("computerId") Long computerId);

    default boolean existsByComputerId(Long computerId) {
        return hasComputerHistory(computerId) != 0;
    }

    // Kiểm tra nhanh xem khách hàng có đang chơi tại máy nào khác không
    boolean existsByAccountIdAndStatus(Long accountId, Status status);

    boolean existsByAccountIdAndStatusAndIdNot(Long accountId, Status status, Long excludedId);

    // Kiểm tra xem tài khoản đã từng có phiên chơi nào trong lịch sử chưa
    boolean existsByAccountId(Long accountId);

    // Lấy toàn bộ danh sách phiên theo trạng thái (VD: lấy tất cả phiên ACTIVE để hiển thị màn hình giám sát máy)
    List<Session> findByStatusOrderByStartedAtDesc(Status status);

    // Lấy lịch sử tất cả phiên chơi của 1 khách hàng (mới nhất lên đầu)
    List<Session> findByAccountIdOrderByStartedAtDesc(Long accountId);

    @Query("""
            SELECT s.id FROM Session s WHERE s.status = :status AND s.expiresAt <= :cutoff AND s.id > :afterId
            ORDER BY s.id
            """)
    List<Long> findExpiredIds(@Param("status") Status status, @Param("cutoff") LocalDateTime cutoff,
                              @Param("afterId") long afterId, Pageable pageable);

    @Modifying
    @Query(value = """
            INSERT INTO session_computer_segments (session_id, computer_id, started_at, ended_at, opening)
            VALUES (:sessionId, :computerId, :startedAt, :endedAt, :opening)
            """, nativeQuery = true)
    void insertComputerSegment(@Param("sessionId") Long sessionId, @Param("computerId") Long computerId,
                               @Param("startedAt") LocalDateTime startedAt, @Param("endedAt") LocalDateTime endedAt,
                               @Param("opening") boolean opening);

    interface ComputerUsageRow {
        Long getComputerId();
        String getComputerCode();
        String getZone();
        long getTotalSessions();
        long getTotalMinutesUsed();
    }

    interface CustomerUsageRow {
        Long getAccountId();
        long getTotalMinutesPlayed();
    }

    // The current interval lives on the session row. Earlier intervals are immutable.
    String USAGE_SEGMENTS = """
            SELECT s.account_id, s.computer_id, COALESCE(s.computer_segment_started_at, s.started_at) AS started_at,
                   LEAST(COALESCE(s.ended_at, s.expires_at), s.expires_at) AS ended_at,
                   s.computer_segment_started_at IS NULL AS opening
            FROM sessions s
            UNION ALL
            SELECT s.account_id, h.computer_id, h.started_at, h.ended_at, h.opening
            FROM session_computer_segments h JOIN sessions s ON s.id = h.session_id
            """;

    String OVERLAP_MICROS = """
            GREATEST(0, TIMESTAMPDIFF(MICROSECOND, GREATEST(s.started_at, :fromTime),
                LEAST(s.ended_at, :usageEnd)))
            """;

    @Query(value = "WITH usage_segments AS (" + USAGE_SEGMENTS + """
            )
            SELECT c.id AS computerId, c.code AS computerCode, c.zone AS zone,
                   COUNT(CASE WHEN s.opening AND s.started_at >= :fromTime THEN 1 END) AS totalSessions,
                   COALESCE(SUM(
            """ + OVERLAP_MICROS + """
                   ), 0) DIV 60000000 AS totalMinutesUsed
            FROM computers c LEFT JOIN usage_segments s ON s.computer_id = c.id
                AND s.started_at < :toTime
                AND (s.started_at >= :fromTime OR s.ended_at > :fromTime)
            GROUP BY c.id, c.code, c.zone
            ORDER BY totalSessions DESC, totalMinutesUsed DESC, c.id
            """, nativeQuery = true)
    List<ComputerUsageRow> findComputerUsage(
            @Param("fromTime") LocalDateTime fromTime,
            @Param("toTime") LocalDateTime toTime,
            @Param("usageEnd") LocalDateTime usageEnd);

    @Query(value = "WITH usage_segments AS (" + USAGE_SEGMENTS + """
            )
            SELECT s.account_id AS accountId, SUM(
            """ + OVERLAP_MICROS + """
                   ) DIV 60000000 AS totalMinutesPlayed
            FROM usage_segments s
            WHERE s.account_id IN (:accountIds)
              AND s.started_at < :usageEnd AND s.ended_at > :fromTime
            GROUP BY s.account_id
            """, nativeQuery = true)
    List<CustomerUsageRow> findCustomerUsage(
            @Param("accountIds") List<Long> accountIds,
            @Param("fromTime") LocalDateTime fromTime,
            @Param("usageEnd") LocalDateTime usageEnd);
}
