package com.jigmnnaga.domain.entity;

public enum ArrivalApprovalType {
    /** 최초 수동 도착 요청: DEPARTED → ARRIVED 전이를 위한 승인 요청 */
    ARRIVAL,
    /** 도착 시각 재수정 요청: 이미 ARRIVED 상태인 참여자의 arrivedAt 보정을 위한 승인 요청 */
    CORRECTION
}
