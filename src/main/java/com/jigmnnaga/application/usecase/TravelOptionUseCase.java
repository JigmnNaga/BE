
package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.request.DepartureLocationRegisterRequest;
import com.jigmnnaga.application.dto.request.DepartureRequest;
import com.jigmnnaga.application.dto.request.TransitRouteRequest;
import com.jigmnnaga.application.dto.request.TravelModeSelectRequest;
import com.jigmnnaga.application.dto.response.DepartureBroadcastResponse;
import com.jigmnnaga.application.dto.response.DepartureLocationResponse;
import com.jigmnnaga.application.dto.response.DepartureResponse;
import com.jigmnnaga.application.dto.response.TransitRouteResponse;
import com.jigmnnaga.application.dto.response.TravelOptionsResponse;
import com.jigmnnaga.application.dto.response.TravelOptionsResponse.TravelOptionResponse;
import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.application.mapper.TravelOptionMapper;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.AttendanceStatus;
import com.jigmnnaga.domain.entity.TravelMode;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.global.client.kakao.KakaoMobilityApiClient;
import com.jigmnnaga.global.util.TimeZones;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Component
@RequiredArgsConstructor
public class TravelOptionUseCase {

    private static final int MAX_TRANSIT_CANDIDATES_PER_MODE = 3;
    private static final String BUS_ROUTE_TYPE = "BUS";
    private static final String SUBWAY_ROUTE_TYPE = "SUBWAY";
    private static final String BUS_AND_SUBWAY_ROUTE_TYPE = "BUS_AND_SUBWAY";
    private static final String DEPARTURE_TOPIC_PREFIX = "/sub/appointments/";
    private static final String DEPARTURE_TOPIC_SUFFIX = "/departure";

    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final TransitRouteGetUseCase transitRouteGetUseCase;
    private final KakaoMobilityApiClient kakaoMobilityApiClient;
    private final TravelOptionMapper travelOptionMapper;
    private final AppointmentEventPublisher appointmentEventPublisher;
    private final AppointmentEventFactory appointmentEventFactory;
    private final SimpMessagingTemplate messagingTemplate;
    private final EtaCalculateUseCase etaCalculateUseCase;

    @Transactional(readOnly = true)
    public TravelOptionsResponse getTravelOptions(Long memberId, Long appointmentId, double latitude, double longitude) {
        return getTravelOptions(memberId, appointmentId, latitude, longitude, false);
    }

    @Transactional(readOnly = true)
    public TravelOptionsResponse getTravelOptions(Long memberId, Long appointmentId, double latitude, double longitude,
                                                  boolean includeAlternatives) {
        AppointmentParticipant me = getTravelableParticipant(memberId, appointmentId);
        return calculateTravelOptions(me, latitude, longitude, includeAlternatives);
    }

    @Transactional(readOnly = true)
    public TravelOptionsResponse getEstimatedTravelTime(Long memberId, Long appointmentId) {
        return getEstimatedTravelTime(memberId, appointmentId, false);
    }

    @Transactional(readOnly = true)
    public TravelOptionsResponse getEstimatedTravelTime(Long memberId, Long appointmentId, boolean includeAlternatives) {
        AppointmentParticipant me = getTravelableParticipant(memberId, appointmentId);
        BigDecimal depLatitude = me.getDepartureLatitude();
        BigDecimal depLongitude = me.getDepartureLongitude();
        if (depLatitude == null || depLongitude == null) {
            throw new BusinessException(ErrorCode.DEPARTURE_LOCATION_NOT_REGISTERED);
        }
        return calculateTravelOptions(me, depLatitude.doubleValue(), depLongitude.doubleValue(), includeAlternatives);
    }

    private TravelOptionsResponse calculateTravelOptions(AppointmentParticipant me, double latitude, double longitude,
                                                          boolean includeAlternatives) {
        Appointment appointment = me.getAppointment();
        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);

        List<TravelOptionResponse> options = new ArrayList<>();
        List<TransitRouteResponse.RouteResponse> transitRoutes = findTransitRoutes(appointment, latitude, longitude);
        if (includeAlternatives) {
            appendTransitCandidates(options, transitRoutes, TravelMode.BUS, List.of(BUS_ROUTE_TYPE), now);
            appendTransitCandidates(options, transitRoutes, TravelMode.SUBWAY,
                    List.of(SUBWAY_ROUTE_TYPE, BUS_AND_SUBWAY_ROUTE_TYPE), now);
        } else {
            fastestRoute(transitRoutes, BUS_ROUTE_TYPE)
                    .ifPresent(route -> options.add(travelOptionMapper.fromTransitRoute(TravelMode.BUS, route, now)));
            fastestRoute(transitRoutes, SUBWAY_ROUTE_TYPE)
                    .or(() -> fastestRoute(transitRoutes, BUS_AND_SUBWAY_ROUTE_TYPE))
                    .ifPresent(route -> options.add(travelOptionMapper.fromTransitRoute(TravelMode.SUBWAY, route, now)));
        }
        kakaoMobilityApiClient.getCarRoute(longitude, latitude,
                        appointment.getDestinationLongitude(), appointment.getDestinationLatitude())
                .ifPresent(route -> options.add(travelOptionMapper.fromCarRoute(route, now)));

        return travelOptionMapper.toTravelOptionsResponse(appointment, me, options, now);
    }

    @Transactional
    public void selectTravelMode(Long memberId, Long appointmentId, TravelModeSelectRequest request) {
        AppointmentParticipant me = getTravelableParticipant(memberId, appointmentId);
        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
        if (me.getAppointment().isAppointmentTimePassed(now)) {
            throw new BusinessException(ErrorCode.TRAVEL_MODE_TIME_PASSED);
        }
        me.selectTravelMode(request.mode(), request.durationMinutes(), now);
    }

    @Transactional
    public DepartureResponse depart(Long memberId, Long appointmentId, DepartureRequest request) {
        AppointmentParticipant me = getTravelableParticipant(memberId, appointmentId);
        LocalDateTime departedAt = LocalDateTime.now(TimeZones.SEOUL);
        AttendanceStatus attendanceBeforeDeparture = me.getAttendanceStatus();
        me.depart(departedAt);
        if (attendanceBeforeDeparture != AttendanceStatus.ATTENDING) {
            log.info("출발로 참석 처리 memberId={} appointmentId={} before={}",
                    memberId, appointmentId, attendanceBeforeDeparture);
        }

        // 상태 전이 성공 후 다른 ACCEPTED + ATTENDING 참여자에게 출발 알림 발송
        // me.depart()가 예외를 던지면 아래 코드에 도달하지 않으므로 중복 발송 없음
        String nickname = me.getMember().getNickname();
        List<Long> recipientIds = me.getAppointment().getAcceptedAttendingMemberIdsExcept(memberId);
        appointmentEventPublisher.publishNotification(
                appointmentEventFactory.departed(me.getAppointment(), nickname, recipientIds));

        // 지도·현황 화면을 보고 있는 참여자가 위치 전송을 기다리지 않고 바로 출발 상태를 반영하도록 커밋 후 브로드캐스트
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                messagingTemplate.convertAndSend(
                        DEPARTURE_TOPIC_PREFIX + appointmentId + DEPARTURE_TOPIC_SUFFIX,
                        new DepartureBroadcastResponse(memberId, departedAt));
            }
        });

        // 기존 앱(body 없음)은 기존 응답과 동일하게 data:null을 반환한다.
        if (request == null) {
            return null;
        }
        return calculateDepartureResponse(me, memberId, appointmentId, request, departedAt);
    }

    private DepartureResponse calculateDepartureResponse(AppointmentParticipant participant, Long memberId,
                                                          Long appointmentId, DepartureRequest request,
                                                          LocalDateTime calculatedAt) {
        // 실제 출발 좌표는 등록 출발 위치/선택 소요시간을 덮어쓰지 않는다.
        // 실시간 위치 공유, ETA 캐시/알림 발행과 별도로 최초 HTTP 응답만 계산한다.
        try {
            OptionalInt duration = etaCalculateUseCase.calculateDurationMinutes(
                    request.latitude().doubleValue(), request.longitude().doubleValue(),
                    participant.getTravelMode(), participant.getAppointment());
            if (duration.isPresent() && duration.getAsInt() >= 0) {
                int minutes = duration.getAsInt();
                return new DepartureResponse(minutes, calculatedAt.plusMinutes(minutes), calculatedAt);
            }
            log.warn("출발 ETA 계산 불가 memberId={} appointmentId={}", memberId, appointmentId);
        } catch (RuntimeException e) {
            // 경로 제공자 장애로 이미 유효한 출발 상태 전이를 실패시키지 않는다.
            log.warn("출발 ETA 계산 실패 memberId={} appointmentId={} errorType={}",
                    memberId, appointmentId, e.getClass().getSimpleName());
        }
        return new DepartureResponse(null, null, null);
    }

    @Transactional
    public DepartureLocationResponse registerDepartureLocation(
            Long memberId,
            Long appointmentId,
            DepartureLocationRegisterRequest request
    ) {
        AppointmentParticipant me = getTravelableParticipant(memberId, appointmentId);

        me.registerDepartureLocation(
                request.name(),
                request.latitude(),
                request.longitude()
        );

        return DepartureLocationResponse.from(me);
    }

    private AppointmentParticipant getTravelableParticipant(Long memberId, Long appointmentId) {
        AppointmentParticipant participant = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));
        Appointment appointment = participant.getAppointment();
        if (appointment.isCanceled()) {
            throw new BusinessException(ErrorCode.APPOINTMENT_CANCELED);
        }
        if (!appointment.isConfirmed()) {
            throw new BusinessException(ErrorCode.TRAVEL_DESTINATION_NOT_CONFIRMED);
        }
        return participant;
    }

    private List<TransitRouteResponse.RouteResponse> findTransitRoutes(Appointment appointment, double latitude,
                                                                       double longitude) {
        try {
            return transitRouteGetUseCase.getRoutes(new TransitRouteRequest(longitude, latitude,
                    appointment.getDestinationLongitude(), appointment.getDestinationLatitude())).routes();
        } catch (BusinessException e) {
            log.warn("대중교통 경로를 조회하지 못해 버스·지하철 후보를 제외합니다. reason={}", e.getErrorCode());
            return List.of();
        }
    }

    private void appendTransitCandidates(List<TravelOptionResponse> options,
                                         List<TransitRouteResponse.RouteResponse> routes, TravelMode mode,
                                         List<String> types, LocalDateTime now) {
        routes.stream()
                .filter(route -> route.type() != null && types.contains(route.type()))
                .distinct()
                .sorted(Comparator.comparingInt(TransitRouteResponse.RouteResponse::totalTime))
                .limit(MAX_TRANSIT_CANDIDATES_PER_MODE)
                .map(route -> travelOptionMapper.fromTransitRoute(mode, route, now))
                .forEach(options::add);
    }

    private Optional<TransitRouteResponse.RouteResponse> fastestRoute(List<TransitRouteResponse.RouteResponse> routes,
                                                                      String type) {
        return routes.stream()
                .filter(route -> type.equals(route.type()))
                .min(Comparator.comparingInt(TransitRouteResponse.RouteResponse::totalTime));
    }
}
