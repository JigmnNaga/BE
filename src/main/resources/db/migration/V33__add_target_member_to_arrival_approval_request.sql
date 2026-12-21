-- V33: arrival_approval_request 에 target_member_id 컬럼 추가
-- - CORRECTION 타입에서 도착 시각을 수정할 대상 참여자를 별도로 가리키기 위해 추가한다.
-- - ARRIVAL 타입에서는 requester 가 대상이므로 NULL 을 허용한다.
-- - pending_key 형식을 '{appointmentId}:{requesterId}:{type}' 에서
--   '{appointmentId}:{requesterId}' 로 변경한다 (코드 레벨 변경, 기존 완료 이력에는 영향 없음).

ALTER TABLE arrival_approval_request
    ADD COLUMN target_member_id BIGINT DEFAULT NULL AFTER requester_id,
    ADD CONSTRAINT fk_aar_target_member FOREIGN KEY (target_member_id) REFERENCES member (id);
