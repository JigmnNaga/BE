-- 출발하기를 누른 시각. 앱 재진입 시 이동 중 화면(남은 시간 등)을 복원하는 데 사용한다.
-- 이 컬럼 추가 전에 이미 출발한 참여자는 시각을 알 수 없어 NULL로 남는다.
ALTER TABLE appointment_participant
    ADD COLUMN departed_at DATETIME(6) DEFAULT NULL;
