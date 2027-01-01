package com.jigmnnaga.presentation;

import com.jigmnnaga.application.dto.request.DepartureLocationRegisterRequest;
import com.jigmnnaga.application.dto.request.DepartureRequest;
import com.jigmnnaga.application.dto.request.TravelModeSelectRequest;
import com.jigmnnaga.application.dto.response.DepartureLocationResponse;
import com.jigmnnaga.application.dto.response.DepartureResponse;
import com.jigmnnaga.application.dto.response.TravelOptionsResponse;
import com.jigmnnaga.application.usecase.ManualArrivalUseCase;
import com.jigmnnaga.application.usecase.TravelOptionUseCase;
import com.jigmnnaga.global.auth.LoginMember;
import com.jigmnnaga.global.response.CommonResponse;
import com.jigmnnaga.global.response.ResponseMessage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Travel", description = "약속 당일 이동수단 및 출발 위치 관련 API")
@RestController
@RequestMapping("/api/v1/appointments/{appointmentId}/travel")
@RequiredArgsConstructor
public class TravelController {

    private final TravelOptionUseCase travelOptionUseCase;
    private final ManualArrivalUseCase manualArrivalUseCase;

    @Operation(summary = "등록된 출발 위치 기준 예상 이동시간 조회", description = "미리 등록한 출발 위치에서 확정된 약속 장소까지 버스·지하철·택시별 예상 이동시간을 계산합니다. 출발 위치를 먼저 등록해야 합니다. includeAlternatives=true이면 버스와 지하철(혼합 포함) 각각 최대 3개 경로를 소요 시간순으로 반환합니다.")
    @GetMapping("/estimated-time")
    public CommonResponse<TravelOptionsResponse> getEstimatedTravelTime(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @Parameter(description = "복수 대중교통 경로 조회", example = "true")
            @RequestParam(defaultValue = "false") boolean includeAlternatives
    ) {
        TravelOptionsResponse response = travelOptionUseCase.getEstimatedTravelTime(memberId, appointmentId, includeAlternatives);
        return CommonResponse.success(ResponseMessage.ESTIMATED_TRAVEL_TIME_GET_SUCCESS, response);
    }

    @Operation(summary = "이동수단 후보 조회", description = "현재 위치에서 확정된 약속 장소까지 버스·지하철·택시별 대표 경로(가장 빠른 경로)의 소요 시간, 구간 요약, 지도 경로, 지금 출발 시 도착 예정 시각을 조회합니다. includeAlternatives=true이면 버스와 지하철(혼합 포함) 각각 최대 3개 경로를 소요 시간순으로 반환합니다. 일부 수단의 경로를 조회하지 못하면 해당 수단만 제외됩니다. 요금은 제공하지 않습니다.")
    @GetMapping("/options")
    public CommonResponse<TravelOptionsResponse> getTravelOptions(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @Parameter(description = "현재 위치 위도", example = "37.4979") @RequestParam @DecimalMin("-90.0") @DecimalMax("90.0") double latitude,
            @Parameter(description = "현재 위치 경도", example = "127.0276") @RequestParam @DecimalMin("-180.0") @DecimalMax("180.0") double longitude,
            @Parameter(description = "복수 대중교통 경로 조회", example = "true")
            @RequestParam(defaultValue = "false") boolean includeAlternatives
    ) {
        TravelOptionsResponse response = travelOptionUseCase.getTravelOptions(memberId, appointmentId, latitude, longitude, includeAlternatives);
        return CommonResponse.success(ResponseMessage.TRAVEL_OPTIONS_GET_SUCCESS, response);
    }

    @Operation(summary = "이동수단 선택", description = "약속에 갈 이동수단과 그 예상 소요 시간을 저장합니다. 약속 시간 전까지 변경할 수 있습니다.")
    @PutMapping("/mode")
    public CommonResponse<Void> selectTravelMode(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @RequestBody @Valid TravelModeSelectRequest request
    ) {
        travelOptionUseCase.selectTravelMode(memberId, appointmentId, request);
        return CommonResponse.success(ResponseMessage.TRAVEL_MODE_SELECT_SUCCESS);
    }

    @Operation(summary = "출발하기", description = "확정된 약속의 참여자가 출발 상태를 DEPARTED로 변경합니다. 이미 출발했거나 도착한 경우에는 변경할 수 없습니다. 현재 좌표를 함께 보내면 선택한 이동수단(미선택 시 택시)의 서버 예상 소요 시간과 도착 예정 시각을 반환합니다. body가 없으면 기존대로 data는 null이며, 경로 조회 실패 시에도 출발은 성공하고 응답의 ETA 필드는 null입니다.")
    @PostMapping("/departure")
    public CommonResponse<DepartureResponse> depart(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @RequestBody(required = false) @Valid DepartureRequest request
    ) {
        DepartureResponse response = travelOptionUseCase.depart(memberId, appointmentId, request);
        return CommonResponse.success(ResponseMessage.DEPARTURE_SUCCESS, response);
    }

    @Operation(summary = "도착하기", description = "확정된 약속의 참여자가 출발 상태를 ARRIVED로 변경합니다. 출발(DEPARTED) 상태에서만 도착 처리가 가능하며, 이미 도착한 경우 중복 처리됩니다.")
    @PostMapping("/arrival")
    public CommonResponse<Void> arrive(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId
    ) {
        manualArrivalUseCase.arrive(memberId, appointmentId);
        return CommonResponse.success(ResponseMessage.ARRIVAL_SUCCESS);
    }

    @Operation(summary = "출발 위치 등록", description = "확정된 약속의 참여자가 자신의 출발 위치 이름과 좌표를 등록합니다.")
    @PutMapping("/departure-location")
    public CommonResponse<DepartureLocationResponse> registerDepartureLocation(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @RequestBody @Valid DepartureLocationRegisterRequest request
    ) {
        DepartureLocationResponse response = travelOptionUseCase.registerDepartureLocation(
                memberId, appointmentId, request
        );
        return CommonResponse.success(ResponseMessage.DEPARTURE_LOCATION_REGISTER_SUCCESS, response);
    }
}
