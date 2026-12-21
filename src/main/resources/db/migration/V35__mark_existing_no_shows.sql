-- 노쇼(NO_SHOW) 도입 전에 이미 자동 완료된 약속에서, 끝내 도착하지 않은 참석자를 노쇼로 기록한다.
-- 앞으로는 약속 자동 완료(약속 시각 + 24시간) 시 애플리케이션이 같은 기준으로 기록한다.
UPDATE appointment_participant p
    JOIN appointment a ON a.id = p.appointment_id
SET p.departure_status = 'NO_SHOW'
WHERE a.completed_at IS NOT NULL
  AND a.canceled = FALSE
  AND p.status = 'ACCEPTED'
  AND p.attendance_status = 'ATTENDING'
  AND p.departure_status <> 'ARRIVED';
