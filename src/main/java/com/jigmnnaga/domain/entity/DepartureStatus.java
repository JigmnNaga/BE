package com.jigmnnaga.domain.entity;

public enum DepartureStatus {
    BEFORE_DEPARTURE,
    DEPARTED,
    ARRIVED,
    /** 약속 자동 완료(약속 시각 + 24시간) 시점까지 도착하지 않은 참석자 */
    NO_SHOW
}
