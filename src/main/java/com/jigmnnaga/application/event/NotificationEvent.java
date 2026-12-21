package com.jigmnnaga.application.event;

import com.jigmnnaga.domain.entity.NotificationType;
import java.util.List;

public record NotificationEvent(
        List<Long> recipientIds,
        Long appointmentId,
        NotificationType type,
        String title,
        String body,
        Long approvalId
) {
    /** 기존 호출 호환용 보조 생성자 (approvalId = null) */
    public NotificationEvent(List<Long> recipientIds, Long appointmentId, NotificationType type,
                             String title, String body) {
        this(recipientIds, appointmentId, type, title, body, null);
    }
}
