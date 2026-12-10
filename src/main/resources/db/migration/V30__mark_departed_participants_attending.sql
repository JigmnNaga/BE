-- 참석 응답 없이(또는 불참·일정 변경 요청 상태에서) 출발·도착한 참여자는 실제로 약속에 나온 것이므로 참석으로 보정한다.
-- 이후에는 출발하기 시 서버가 참석으로 바꾼다. 마이페이지 통계(참석 약속만 집계)에서 빠지던 기록이 반영된다.
UPDATE appointment_participant
SET attendance_status = 'ATTENDING'
WHERE departure_status IN ('DEPARTED', 'ARRIVED')
  AND attendance_status <> 'ATTENDING';
