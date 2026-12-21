-- 서버 JVM 기본 시간대(UTC)와 JDBC serverTimezone=Asia/Seoul이 어긋나, 앱이 만든 KST 시각이
-- DATETIME 컬럼에 +9시간으로 저장돼 왔다. 이번 배포부터 JVM 기본 시간대를 Asia/Seoul로 고정하므로
-- 기존 값을 실제 KST 시각으로 되돌린다. (DATE·TIME 컬럼은 영향이 없어 제외)
-- 배포 스크립트가 기존 컨테이너를 내린 뒤 새 컨테이너가 이 마이그레이션을 실행하므로, 보정 중 이전 방식으로 쓰이는 값은 없다.

UPDATE appointment
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR,
    response_deadline = response_deadline - INTERVAL 9 HOUR,
    deadline_reminder_sent_at = deadline_reminder_sent_at - INTERVAL 9 HOUR,
    deadline_closed_notified_at = deadline_closed_notified_at - INTERVAL 9 HOUR,
    pre_appointment_notified_at = pre_appointment_notified_at - INTERVAL 9 HOUR,
    completed_at = completed_at - INTERVAL 9 HOUR,
    confirmed_at = confirmed_at - INTERVAL 9 HOUR,
    location_sharing_ended_at = location_sharing_ended_at - INTERVAL 9 HOUR;

UPDATE appointment_candidate_date
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR;

UPDATE appointment_candidate_location
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR;

UPDATE appointment_participant
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR,
    travel_mode_selected_at = travel_mode_selected_at - INTERVAL 9 HOUR,
    arrived_at = arrived_at - INTERVAL 9 HOUR,
    departure_notif_initial_sent_at = departure_notif_initial_sent_at - INTERVAL 9 HOUR,
    departure_notif_periodic_am_sent_at = departure_notif_periodic_am_sent_at - INTERVAL 9 HOUR,
    departure_notif_periodic_pm_sent_at = departure_notif_periodic_pm_sent_at - INTERVAL 9 HOUR,
    departure_notif_upcoming_24h_sent_at = departure_notif_upcoming_24h_sent_at - INTERVAL 9 HOUR,
    departure_notif_upcoming_12h_sent_at = departure_notif_upcoming_12h_sent_at - INTERVAL 9 HOUR,
    departure_notif_upcoming_6h_sent_at = departure_notif_upcoming_6h_sent_at - INTERVAL 9 HOUR,
    departure_notif_upcoming_3h_sent_at = departure_notif_upcoming_3h_sent_at - INTERVAL 9 HOUR,
    departure_notif_upcoming_1h_sent_at = departure_notif_upcoming_1h_sent_at - INTERVAL 9 HOUR,
    departure_prepare_notif_sent_at = departure_prepare_notif_sent_at - INTERVAL 9 HOUR,
    departure_start_time_notif_sent_at = departure_start_time_notif_sent_at - INTERVAL 9 HOUR,
    late_notif_sent_at = late_notif_sent_at - INTERVAL 9 HOUR,
    departed_at = departed_at - INTERVAL 9 HOUR;

UPDATE arrival_approval_request
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR,
    requested_at = requested_at - INTERVAL 9 HOUR,
    approved_at = approved_at - INTERVAL 9 HOUR,
    rejected_at = rejected_at - INTERVAL 9 HOUR,
    cancelled_at = cancelled_at - INTERVAL 9 HOUR,
    proposed_arrived_at = proposed_arrived_at - INTERVAL 9 HOUR,
    previous_arrived_at = previous_arrived_at - INTERVAL 9 HOUR;

UPDATE chat_message
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR;

UPDATE device_token
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR;

UPDATE member
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR,
    withdrawn_at = withdrawn_at - INTERVAL 9 HOUR;

UPDATE member_location
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR;

UPDATE notification
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR,
    read_at = read_at - INTERVAL 9 HOUR;

UPDATE participant_availability
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR;

UPDATE refresh_token
SET created_at = created_at - INTERVAL 9 HOUR,
    updated_at = updated_at - INTERVAL 9 HOUR;
