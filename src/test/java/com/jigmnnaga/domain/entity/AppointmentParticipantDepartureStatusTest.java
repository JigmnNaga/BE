package com.jigmnnaga.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AppointmentParticipantDepartureStatusTest {

    private AppointmentParticipant participant() {
        return AppointmentParticipant.builder()
                .member(mock(Member.class))
                .role(ParticipantRole.MEMBER)
                .status(ParticipationStatus.ACCEPTED)
                .build();
    }

    @Test
    @DisplayName("참여자 생성 시 출발 상태의 초기값은 BEFORE_DEPARTURE이다")
    void initialStatusIsBeforeDeparture() {
        AppointmentParticipant participant = participant();

        assertThat(participant.getDepartureStatus()).isEqualTo(DepartureStatus.BEFORE_DEPARTURE);
    }

    @Test
    @DisplayName("BEFORE_DEPARTURE 상태에서 depart()를 호출하면 DEPARTED로 전이된다")
    void departFromBeforeDeparture() {
        AppointmentParticipant participant = participant();

        participant.depart(LocalDateTime.now());

        assertThat(participant.getDepartureStatus()).isEqualTo(DepartureStatus.DEPARTED);
    }

    @Test
    @DisplayName("DEPARTED 상태에서 arrive()를 호출하면 ARRIVED로 전이된다")
    void arriveFromDeparted() {
        AppointmentParticipant participant = participant();
        participant.depart(LocalDateTime.now());

        participant.arrive(LocalDateTime.now());

        assertThat(participant.getDepartureStatus()).isEqualTo(DepartureStatus.ARRIVED);
    }

    @Test
    @DisplayName("DEPARTED 상태에서 depart()를 다시 호출하면 ALREADY_DEPARTED 예외가 발생한다")
    void departAgainWhenAlreadyDeparted() {
        AppointmentParticipant participant = participant();
        participant.depart(LocalDateTime.now());

        assertThatThrownBy(() -> participant.depart(LocalDateTime.now()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ALREADY_DEPARTED);
    }

    @Test
    @DisplayName("ARRIVED 상태에서 arrive()를 다시 호출하면 ALREADY_ARRIVED 예외가 발생한다")
    void arriveAgainWhenAlreadyArrived() {
        AppointmentParticipant participant = participant();
        participant.depart(LocalDateTime.now());
        participant.arrive(LocalDateTime.now());

        assertThatThrownBy(() -> participant.arrive(LocalDateTime.now()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ALREADY_ARRIVED);
    }

    @Test
    @DisplayName("BEFORE_DEPARTURE 상태에서 arrive()를 호출하면 NOT_YET_DEPARTED 예외가 발생한다")
    void arriveBeforeDeparting() {
        AppointmentParticipant participant = participant();

        assertThatThrownBy(() -> participant.arrive(LocalDateTime.now()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_YET_DEPARTED);
    }

    @Test
    @DisplayName("ARRIVED 상태에서 depart()를 호출하면 ALREADY_ARRIVED 예외가 발생한다")
    void departAfterArrived() {
        AppointmentParticipant participant = participant();
        participant.depart(LocalDateTime.now());
        participant.arrive(LocalDateTime.now());

        assertThatThrownBy(() -> participant.depart(LocalDateTime.now()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ALREADY_ARRIVED);
    }

    @Test
    @DisplayName("출발하면 참여 상태는 그대로이고, 참석 응답 전이어도 참석(ATTENDING)으로 바뀐다")
    void departMarksAttendingWithoutChangingParticipation() {
        AppointmentParticipant participant = participant();
        assertThat(participant.getAttendanceStatus()).isEqualTo(AttendanceStatus.PENDING);

        participant.depart(LocalDateTime.now());
        participant.arrive(LocalDateTime.now());

        assertThat(participant.getStatus()).isEqualTo(ParticipationStatus.ACCEPTED);
        assertThat(participant.getAttendanceStatus()).isEqualTo(AttendanceStatus.ATTENDING);
    }

    @Test
    @DisplayName("참석했지만 도착하지 않은 참여자만 노쇼로 기록되고, 노쇼 이후에는 출발·도착할 수 없다")
    void markNoShowIfNotArrived() {
        AppointmentParticipant departed = participant();
        departed.depart(LocalDateTime.now());
        AppointmentParticipant arrived = participant();
        arrived.depart(LocalDateTime.now());
        arrived.arrive(LocalDateTime.now());
        AppointmentParticipant noResponse = participant();

        assertThat(departed.markNoShowIfNotArrived()).isTrue();
        assertThat(arrived.markNoShowIfNotArrived()).isFalse();
        assertThat(noResponse.markNoShowIfNotArrived()).isFalse();
        assertThat(departed.getDepartureStatus()).isEqualTo(DepartureStatus.NO_SHOW);
        assertThat(arrived.getDepartureStatus()).isEqualTo(DepartureStatus.ARRIVED);
        assertThat(noResponse.getDepartureStatus()).isEqualTo(DepartureStatus.BEFORE_DEPARTURE);

        assertThatThrownBy(() -> departed.arrive(LocalDateTime.now()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.MARKED_NO_SHOW);
        assertThatThrownBy(() -> departed.depart(LocalDateTime.now()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.MARKED_NO_SHOW);
    }
}
