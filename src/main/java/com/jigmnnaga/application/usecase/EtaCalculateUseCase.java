package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.request.TransitRouteRequest;
import com.jigmnnaga.application.dto.response.EtaBroadcastResponse;
import com.jigmnnaga.application.dto.response.TransitRouteResponse;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.TravelMode;
import com.jigmnnaga.global.cache.EtaCache;
import com.jigmnnaga.global.cache.LatenessCache;
import com.jigmnnaga.global.client.kakao.KakaoMobilityApiClient;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class EtaCalculateUseCase {

    private static final String BUS_ROUTE_TYPE = "BUS";
    private static final String SUBWAY_ROUTE_TYPE = "SUBWAY";
    private static final String BUS_AND_SUBWAY_ROUTE_TYPE = "BUS_AND_SUBWAY";
    private static final String ETA_TOPIC_PREFIX = "/sub/appointments/";
    private static final String ETA_TOPIC_SUFFIX = "/eta";
    private static final int SECONDS_PER_MINUTE = 60;

    private final TransitRouteGetUseCase transitRouteGetUseCase;
    private final KakaoMobilityApiClient kakaoMobilityApiClient;
    private final EtaCache etaCache;
    private final LatenessCache latenessCache;
    private final LateNotificationUseCase lateNotificationUseCase;
    private final SimpMessagingTemplate messagingTemplate;

    /**
     * 현재 위치를 기반으로 ETA를 계산하고, 갱신된 경우 ACCEPTED 참여자 전체에게 브로드캐스트합니다.
     *
     * <p>쓰로틀: Redis SETNX를 사용해 30초 이내 중복 계산을 원자적으로 차단합니다.</p>
     * <p>stale 방지: putIfNewer로 오래된 결과가 최신 ETA를 덮어쓰지 않도록 합니다.</p>
     *
     * @param travelMode 참여자가 선택한 이동수단 (null이면 TAXI 기본 사용)
     */
    public void calculateAndBroadcast(Long memberId, Long appointmentId,
                                       double latitude, double longitude,
                                       TravelMode travelMode, Appointment appointment,
                                       LocalDateTime now) {
        try {
            // 1. 쓰로틀: 30초 이내 중복 계산 방지 (원자적 SETNX)
            if (!etaCache.tryAcquireCalculation(appointmentId, memberId)) {
                log.debug("ETA 계산 건너뜀: 30초 쓰로틀. memberId={} appointmentId={} calculatedAt={}",
                        memberId, appointmentId, now);
                return;
            }

            // 2. ETA 계산: 이동수단 기반 경로 API 호출
            OptionalInt durationMinutes = calculateDurationMinutes(latitude, longitude, travelMode, appointment);
            if (durationMinutes.isEmpty()) {
                log.warn("ETA 계산 불가 — 경로 조회 실패. memberId={} appointmentId={} travelMode={} calculatedAt={}",
                        memberId, appointmentId, travelMode == null ? TravelMode.TAXI : travelMode, now);
                return;
            }

            int minutes = durationMinutes.getAsInt();
            LocalDateTime eta = now.plusMinutes(minutes);

            // 3. 최신 결과만 저장 (오래된 결과가 더 최신 ETA를 덮어쓰지 않도록)
            if (!etaCache.putIfNewer(appointmentId, memberId, eta, minutes, now)) {
                return;
            }

            // 4. 지각 예측 계산 및 저장
            Integer expectedLatenessMinutes = null;
            Boolean isExpectedLate = null;
            LocalDateTime confirmedDateTime = appointment.getConfirmedDateTime();
            if (confirmedDateTime != null) {
                int latenessMinutes = calculateLatenessMinutes(eta, confirmedDateTime);
                boolean late = latenessMinutes > 0;
                boolean latenessUpdated = latenessCache.putIfNewer(appointmentId, memberId, latenessMinutes, late, now);
                expectedLatenessMinutes = latenessMinutes;
                isExpectedLate = late;

                // 최신 ETA 갱신 시에만 지각 예상 알림 발송 시도 (오래된 ETA는 latenessUpdated=false로 차단)
                if (latenessUpdated && late) {
                    lateNotificationUseCase.sendIfNeeded(memberId, appointmentId, appointment, latenessMinutes, now);
                }
            }

            // 5. ACCEPTED 참여자 전체에게 브로드캐스트
            String topic = ETA_TOPIC_PREFIX + appointmentId + ETA_TOPIC_SUFFIX;
            EtaBroadcastResponse response = new EtaBroadcastResponse(
                    memberId, eta, minutes, now, expectedLatenessMinutes, isExpectedLate);
            messagingTemplate.convertAndSend(topic, response);
            // convertAndSend 성공 후 실제 발행한 값 기록 (클라이언트 수신 성공을 의미하지는 않음)
            log.info("ETA 갱신 memberId={} appointmentId={} travelMode={} remainingMinutes={} expectedLate={} topic={} calculatedAt={} estimatedArrivalTime={} expectedLatenessMinutes={} sendStatus=PUBLISHED",
                    response.memberId(), appointmentId, travelMode == null ? TravelMode.TAXI : travelMode,
                    response.remainingMinutes(), response.isExpectedLate(), topic, response.calculatedAt(),
                    response.estimatedArrivalTime(), response.expectedLatenessMinutes());
        } catch (Exception e) {
            log.warn("ETA 계산 또는 전송 중 오류 발생 memberId={} appointmentId={} calculatedAt={} errorType={}",
                    memberId, appointmentId, now, e.getClass().getSimpleName());
        }
    }

    // 출발 응답과 실시간 ETA가 같은 경로 선택 및 분 단위 올림 기준을 사용한다.
    OptionalInt calculateDurationMinutes(double latitude, double longitude,
                                                  TravelMode travelMode, Appointment appointment) {
        // null이면 TAXI 기본 사용 (가장 안정적으로 경로 제공)
        TravelMode mode = travelMode != null ? travelMode : TravelMode.TAXI;
        return switch (mode) {
            // 대중교통 경로를 구할 수 없다고 해서 택시 경로로 대체하면
            // 선택한 이동수단과 다른 ETA·지각 예측을 표시하게 된다.
            case BUS, SUBWAY -> calculateTransitDuration(latitude, longitude, mode, appointment);
            case TAXI -> calculateCarDuration(latitude, longitude, appointment);
        };
    }

    private OptionalInt calculateTransitDuration(double latitude, double longitude,
                                                  TravelMode mode, Appointment appointment) {
        try {
            List<TransitRouteResponse.RouteResponse> routes = transitRouteGetUseCase.getRoutes(
                    new TransitRouteRequest(longitude, latitude,
                            appointment.getDestinationLongitude(), appointment.getDestinationLatitude())
            ).routes();
            Optional<TransitRouteResponse.RouteResponse> fastest = switch (mode) {
                case BUS -> fastestRoute(routes, BUS_ROUTE_TYPE);
                // 지하철 단독과 버스+지하철 혼합 중 실제 가장 짧은 경로를 고른다.
                case SUBWAY -> routes.stream()
                        .filter(r -> SUBWAY_ROUTE_TYPE.equals(r.type())
                                || BUS_AND_SUBWAY_ROUTE_TYPE.equals(r.type()))
                        .min(Comparator.comparingInt(TransitRouteResponse.RouteResponse::totalTime));
                default -> Optional.empty();
            };
            return fastest
                    .filter(r -> r.totalTime() > 0)
                    .map(r -> OptionalInt.of(toMinutes(r.totalTime())))
                    .orElse(OptionalInt.empty());
        } catch (BusinessException e) {
            log.warn("대중교통 ETA 계산 실패. mode={} errorCode={}", mode, e.getErrorCode());
            return OptionalInt.empty();
        }
    }

    private OptionalInt calculateCarDuration(double latitude, double longitude, Appointment appointment) {
        return kakaoMobilityApiClient.getCarRoute(
                longitude, latitude,
                appointment.getDestinationLongitude(), appointment.getDestinationLatitude()
        ).map(route -> OptionalInt.of(toMinutes(route.summary().duration())))
                .orElse(OptionalInt.empty());
    }

    private Optional<TransitRouteResponse.RouteResponse> fastestRoute(
            List<TransitRouteResponse.RouteResponse> routes, String type) {
        return routes.stream()
                .filter(r -> type.equals(r.type()))
                .min(Comparator.comparingInt(TransitRouteResponse.RouteResponse::totalTime));
    }

    static int calculateLatenessMinutes(LocalDateTime estimatedArrivalTime, LocalDateTime confirmedDateTime) {
        long latenessSeconds = ChronoUnit.SECONDS.between(confirmedDateTime, estimatedArrivalTime);
        if (latenessSeconds <= 0) {
            return 0;
        }
        return (int) ((latenessSeconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE);
    }

    private static int toMinutes(int seconds) {
        return (seconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE;
    }
}
