-- V32: 도착 확인 승인 요청 테이블 생성
-- - type: ARRIVAL(최초 수동 도착 요청) / CORRECTION(도착 시각 재수정 요청)
-- - status: PENDING(대기) / APPROVED(승인) / REJECTED(거절) / CANCELLED(취소)
-- - pending_key: PENDING 상태일 때만 값이 있는 보조 컬럼.
--   UNIQUE 인덱스로 동일 약속·요청자·타입의 중복 PENDING 요청을 DB 레벨에서 방지한다.
--   APPROVED/REJECTED/CANCELLED 로 전이 시 NULL 로 초기화된다.
--   MySQL UNIQUE 인덱스는 NULL 을 중복으로 취급하지 않으므로 완료된 이력은 충돌 없이 보관된다.

CREATE TABLE arrival_approval_request
(
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    created_at          DATETIME(6)  DEFAULT NULL,
    updated_at          DATETIME(6)  DEFAULT NULL,
    appointment_id      BIGINT       NOT NULL,
    requester_id        BIGINT       NOT NULL,
    approver_id         BIGINT       DEFAULT NULL,
    type                VARCHAR(20)  NOT NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    requested_at        DATETIME(6)  NOT NULL,
    approved_at         DATETIME(6)  DEFAULT NULL,
    rejected_at         DATETIME(6)  DEFAULT NULL,
    cancelled_at        DATETIME(6)  DEFAULT NULL,
    proposed_arrived_at DATETIME(6)  DEFAULT NULL,
    previous_arrived_at DATETIME(6)  DEFAULT NULL,
    pending_key         VARCHAR(100) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_aar_pending_key (pending_key),
    KEY idx_aar_appointment_status (appointment_id, status),
    KEY idx_aar_requester_appointment (requester_id, appointment_id),
    CONSTRAINT fk_aar_appointment FOREIGN KEY (appointment_id) REFERENCES appointment (id),
    CONSTRAINT fk_aar_requester FOREIGN KEY (requester_id) REFERENCES member (id),
    CONSTRAINT fk_aar_approver FOREIGN KEY (approver_id) REFERENCES member (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;
