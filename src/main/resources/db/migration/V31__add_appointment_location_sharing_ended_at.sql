-- 약속 종료(약속 시각 + 1시간) 또는 취소로 위치 공유를 마감한 시각.
-- 스케줄러가 한 번만 종료 처리하도록 표시하는 용도이며, 약속 시각이 바뀌면 다시 NULL로 돌아간다.
ALTER TABLE appointment
    ADD COLUMN location_sharing_ended_at DATETIME(6) DEFAULT NULL;
