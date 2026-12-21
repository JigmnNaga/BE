package com.jigmnnaga.application.event;

import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.NotificationType;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class AppointmentEventFactory {

    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("M월 d일(E) a h:mm", Locale.KOREAN);
    private static final String SEPARATOR = " · ";

    public NotificationEvent invited(Appointment appointment, String hostNickname, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.INVITED,
                "약속에 초대됐어요",
                hostNickname + "님이 '" + appointment.getTitle() + "' 약속에 초대했어요. 가능한 일정과 장소를 선택해 주세요.");
    }

    public NotificationEvent scheduleInputRequested(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.SCHEDULE_INPUT_REQUESTED,
                "가능한 일정을 알려주세요",
                "'" + appointment.getTitle() + "' 약속의 가능한 시간과 희망 장소를 선택해 주세요.");
    }

    public NotificationEvent confirmed(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.APPOINTMENT_CONFIRMED,
                "약속이 확정됐어요",
                "'" + appointment.getTitle() + "' " + confirmedSummary(appointment));
    }

    public NotificationEvent confirmedChanged(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.APPOINTMENT_CHANGED,
                "확정된 약속이 변경됐어요",
                "'" + appointment.getTitle() + "' " + confirmedSummary(appointment) + "(으)로 변경됐어요.");
    }

    public NotificationEvent infoChanged(Appointment appointment, String change, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.APPOINTMENT_CHANGED,
                "약속 정보가 변경됐어요",
                "'" + appointment.getTitle() + "' 약속의 " + change);
    }

    public NotificationEvent attendanceRequested(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.ATTENDANCE_REQUESTED,
                "참석 여부를 알려주세요",
                "'" + appointment.getTitle() + "' 약속에 참석할 수 있는지 응답해 주세요.");
    }

    public NotificationEvent departureInputRequested(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.DEPARTURE_INPUT_REQUESTED,
                "출발 정보를 알려주세요",
                "'" + appointment.getTitle() + "' 약속에 출발할 위치를 등록해 주세요.");
    }

    public NotificationEvent departurePrepareReminder(Appointment appointment, LocalDateTime departureTime,
                                                       List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.DEPARTURE_PREPARATION_REMINDER,
                "출발 준비하세요",
                "'" + appointment.getTitle() + "' 약속을 위해 " + formatDateTime(departureTime) + "에 출발하세요.");
    }

    public NotificationEvent departureStartTimeReminder(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.DEPARTURE_START_TIME_REMINDER,
                "출발 시간이에요",
                "'" + appointment.getTitle() + "' 약속을 위해 지금 출발하세요.");
    }

    public NotificationEvent departed(Appointment appointment, String nickname, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.DEPARTED,
                nickname + "님이 출발했어요!",
                "'" + appointment.getTitle() + "' 약속을 위해 " + nickname + "님이 출발했어요.");
    }

    public NotificationEvent lateExpected(Appointment appointment, int latenessMinutes, Long recipientId) {
        return new NotificationEvent(List.of(recipientId), appointment.getId(), NotificationType.LATE_EXPECTED,
                "지각이 예상돼요",
                "'" + appointment.getTitle() + "' 약속에 약 " + latenessMinutes + "분 늦을 것으로 예상돼요.");
    }

    public NotificationEvent arrived(Appointment appointment, String nickname, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.ARRIVED,
                nickname + "님이 도착했어요!",
                "'" + appointment.getTitle() + "' 약속 장소에 " + nickname + "님이 도착했어요.");
    }

    public NotificationEvent canceled(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.APPOINTMENT_CANCELED,
                "약속이 취소됐어요",
                "'" + appointment.getTitle() + "' 약속이 취소됐어요.");
    }

    public NotificationEvent hostDelegated(Appointment appointment, Long newHostId) {
        return new NotificationEvent(List.of(newHostId), appointment.getId(), NotificationType.HOST_DELEGATED,
                "방장이 되었어요",
                "'" + appointment.getTitle() + "' 약속의 방장을 위임받았어요.");
    }

    public NotificationEvent kicked(Appointment appointment, Long kickedMemberId) {
        return new NotificationEvent(List.of(kickedMemberId), appointment.getId(), NotificationType.KICKED,
                "약속방에서 내보내졌어요",
                "'" + appointment.getTitle() + "' 약속방에서 내보내졌어요.");
    }

    public NotificationEvent voteDeadlineSoon(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.VOTE_DEADLINE_SOON,
                "투표 마감이 다가와요",
                "'" + appointment.getTitle() + "' 약속의 응답 기한이 " + formatDateTime(appointment.getResponseDeadline())
                        + "에 마감돼요. 가능한 시간과 희망 장소를 선택해 주세요.");
    }

    public NotificationEvent responseDeadlineClosed(Appointment appointment, Long hostId) {
        return new NotificationEvent(List.of(hostId), appointment.getId(), NotificationType.RESPONSE_DEADLINE_CLOSED,
                "응답 기한이 마감됐어요",
                "'" + appointment.getTitle() + "' 약속의 응답이 마감됐어요. 멤버들의 일정을 확인하고 약속을 확정해 주세요.");
    }

    public NotificationEvent appointmentSoon(Appointment appointment, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(), NotificationType.APPOINTMENT_SOON,
                "약속 5시간 전이에요",
                "'" + appointment.getTitle() + "' " + confirmedSummary(appointment));
    }

    public NotificationEvent rescheduleRequested(Appointment appointment, String requesterNickname, Long hostId) {
        return new NotificationEvent(List.of(hostId), appointment.getId(), NotificationType.RESCHEDULE_REQUESTED,
                "일정 조율 요청이 왔어요",
                requesterNickname + "님이 '" + appointment.getTitle() + "' 약속의 일정 조율을 요청했어요.");
    }

    public String rescheduleRequestedChatMessage(String requesterNickname) {
        return requesterNickname + "님이 일정 조율을 요청했어요";
    }

    public String responseDeadlineClosedChatMessage() {
        return "응답 기한이 마감됐어요. 방장은 일정을 확정해 주세요.";
    }

    public String confirmedChatMessage(Appointment appointment) {
        return "약속이 확정됐어요" + SEPARATOR + confirmedSummary(appointment);
    }

    public String confirmedChangedChatMessage(Appointment appointment) {
        return "약속이 변경됐어요" + SEPARATOR + confirmedSummary(appointment);
    }

    public String joinedChatMessage(String nickname) {
        return nickname + "님이 들어왔어요";
    }

    public String leftChatMessage(String nickname) {
        return nickname + "님이 나갔어요";
    }

    public String kickedChatMessage(String nickname) {
        return "방장이 " + nickname + "님을 내보냈어요";
    }

    public String canceledChatMessage() {
        return "약속이 취소됐어요";
    }

    // ── 수동 도착 확인 요청 알림 ──────────────────────────────────────────────────

    public NotificationEvent arrivalApprovalRequested(Appointment appointment, String requesterNickname,
                                                       Long approvalId, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(),
                NotificationType.ARRIVAL_APPROVAL_REQUESTED,
                requesterNickname + "님이 도착 확인을 요청했어요",
                "'" + appointment.getTitle() + "' 약속에서 " + requesterNickname + "님이 도착 확인을 요청했어요.",
                approvalId);
    }

    public NotificationEvent arrivalApproved(Appointment appointment, Long approvalId,
                                              List<Long> recipientIds,
                                              String approverNickname, String requesterNickname) {
        return new NotificationEvent(recipientIds, appointment.getId(),
                NotificationType.ARRIVAL_APPROVED,
                approverNickname + "님이 도착을 확인했어요",
                "'" + appointment.getTitle() + "' 약속에서 " + approverNickname + "님이 "
                        + requesterNickname + "님의 도착을 확인했어요.",
                approvalId);
    }

    public String arrivalApprovedChatMessage(String approverNickname, String requesterNickname) {
        return approverNickname + "님이 " + requesterNickname + "님의 도착을 승인했어요";
    }

    public NotificationEvent arrivalRejected(Appointment appointment, Long approvalId, Long requesterId) {
        return new NotificationEvent(List.of(requesterId), appointment.getId(),
                NotificationType.ARRIVAL_REJECTED,
                "도착 확인 요청이 거절됐어요",
                "'" + appointment.getTitle() + "' 약속에서 도착 확인 요청이 거절됐어요.",
                approvalId);
    }

    public NotificationEvent arrivalApprovalCancelled(Appointment appointment, String requesterNickname,
                                                       Long approvalId, List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(),
                NotificationType.ARRIVAL_APPROVAL_CANCELLED,
                requesterNickname + "님이 도착 확인 요청을 취소했어요",
                "'" + appointment.getTitle() + "' 약속에서 " + requesterNickname + "님이 도착 확인 요청을 취소했어요.",
                approvalId);
    }

    public NotificationEvent arrivalApprovalAutoCancelled(Appointment appointment, Long approvalId,
                                                           Long requesterId) {
        return new NotificationEvent(List.of(requesterId), appointment.getId(),
                NotificationType.ARRIVAL_APPROVAL_CANCELLED,
                "도착 확인 요청이 자동으로 취소됐어요",
                "'" + appointment.getTitle() + "' 약속에서 승인 가능한 참여자가 없어 도착 확인 요청이 취소됐어요.",
                approvalId);
    }

    public NotificationEvent correctionRequested(Appointment appointment, String requesterNickname,
                                                  String targetNickname, Long approvalId,
                                                  List<Long> recipientIds) {
        return new NotificationEvent(recipientIds, appointment.getId(),
                NotificationType.CORRECTION_REQUESTED,
                requesterNickname + "님이 도착 시각 수정을 요청했어요",
                "'" + appointment.getTitle() + "' 약속에서 " + targetNickname + "님의 도착 시각 수정을 요청했어요.",
                approvalId);
    }

    public NotificationEvent correctionApproved(Appointment appointment, Long approvalId,
                                                 List<Long> recipientIds,
                                                 String approverNickname, String requesterNickname) {
        return new NotificationEvent(recipientIds, appointment.getId(),
                NotificationType.CORRECTION_APPROVED,
                approverNickname + "님이 도착 시각 수정을 완료했어요",
                "'" + appointment.getTitle() + "' 약속에서 " + approverNickname + "님이 "
                        + requesterNickname + "님의 도착 시각 수정을 완료했어요.",
                approvalId);
    }

    public String correctionApprovedChatMessage(String approverNickname, String requesterNickname) {
        return approverNickname + "님이 " + requesterNickname + "님의 도착 시각 수정을 완료했어요";
    }

    public NotificationEvent correctionRejected(Appointment appointment, Long approvalId, Long requesterId) {
        return new NotificationEvent(List.of(requesterId), appointment.getId(),
                NotificationType.CORRECTION_REJECTED,
                "도착 시각 수정 요청이 거절됐어요",
                "'" + appointment.getTitle() + "' 약속에서 도착 시각 수정 요청이 거절됐어요.",
                approvalId);
    }

    public String formatDateTime(LocalDateTime dateTime) {
        return dateTime.format(DATE_TIME_FORMATTER);
    }

    private String confirmedSummary(Appointment appointment) {
        String place = appointment.getConfirmedLocation().getPlaceName();
        if (appointment.getDetailPlaceName() != null) {
            place += " " + appointment.getDetailPlaceName();
        }
        return formatDateTime(appointment.getConfirmedDateTime()) + SEPARATOR + place;
    }
}
