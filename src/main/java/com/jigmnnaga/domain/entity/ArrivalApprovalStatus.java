package com.jigmnnaga.domain.entity;

public enum ArrivalApprovalStatus {
    /** 승인 대기 중 */
    PENDING,
    /** 승인 완료 */
    APPROVED,
    /** 거절됨 */
    REJECTED,
    /** 취소됨 (요청자 직접 취소 또는 승인 가능 참여자 소멸로 인한 자동 취소) */
    CANCELLED
}
