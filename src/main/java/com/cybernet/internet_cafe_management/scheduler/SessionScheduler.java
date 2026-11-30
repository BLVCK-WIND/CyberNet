package com.cybernet.internet_cafe_management.scheduler;

import com.cybernet.internet_cafe_management.entity.Session;
import com.cybernet.internet_cafe_management.repository.SessionRepository;
import com.cybernet.internet_cafe_management.service.SessionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component
@Slf4j
public class SessionScheduler {
    private static final PageRequest BATCH = PageRequest.ofSize(100);

    private final SessionRepository sessionRepository;
    private final SessionService sessionService;

    public SessionScheduler(SessionRepository sessionRepository, SessionService sessionService) {
        this.sessionRepository = sessionRepository;
        this.sessionService = sessionService;
    }

    /**
     * Tự động quét và kết thúc các phiên chơi đã hết hạn (UC-5).
     * Chạy định kỳ mỗi 30 giây (fixedDelay = 30000ms tính từ thời điểm lần chạy trước hoàn tất).
     * Mỗi phiên được xử lý độc lập qua Propagation.REQUIRES_NEW của autoEndExpiredSession.
     */
    @Scheduled(fixedDelay = 30000)
    public void scanAndCloseExpiredSessions() {
        LocalDateTime cutoff = LocalDateTime.now();
        long afterId = 0;
        List<Long> expiredIds;
        do {
            expiredIds = sessionRepository.findExpiredIds(Session.Status.ACTIVE, cutoff, afterId, BATCH);
            for (Long sessionId : expiredIds) {
                try {
                    sessionService.autoEndExpiredSession(sessionId);
                } catch (Exception e) {
                    log.error("Lỗi khi tự động kết thúc phiên chơi [ID: {}]: {}", sessionId, e.getMessage(), e);
                }
                afterId = sessionId;
            }
        } while (expiredIds.size() == BATCH.getPageSize());
    }
}
