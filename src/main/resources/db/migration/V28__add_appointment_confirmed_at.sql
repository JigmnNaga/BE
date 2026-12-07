-- 방장이 "약속 확정하기"로 최종 확정한 시각. NULL이면 날짜·장소가 저장돼 있어도 확정 전이다.
ALTER TABLE appointment
    ADD COLUMN confirmed_at DATETIME(6) DEFAULT NULL;

-- 기존에는 세 항목(날짜·시간, 장소, 세부 장소)이 모두 저장되면 확정으로 봤으므로, 그런 약속은 확정 상태를 유지한다.
UPDATE appointment
SET confirmed_at = COALESCE(updated_at, created_at, NOW(6))
WHERE confirmed_date IS NOT NULL
  AND confirmed_time IS NOT NULL
  AND confirmed_location_id IS NOT NULL
  AND detail_place_name IS NOT NULL;
