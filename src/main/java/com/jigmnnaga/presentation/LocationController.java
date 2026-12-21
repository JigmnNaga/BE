package com.jigmnnaga.presentation;

import com.jigmnnaga.application.dto.response.LocationSnapshotResponse;
import com.jigmnnaga.application.usecase.LocationSnapshotUseCase;
import com.jigmnnaga.global.auth.LoginMember;
import com.jigmnnaga.global.response.CommonResponse;
import com.jigmnnaga.global.response.ResponseMessage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Location", description = "실시간 위치 공유 관련 API")
@RestController
@RequestMapping("/api/v1/appointments/{appointmentId}/locations")
@RequiredArgsConstructor
public class LocationController {

    private final LocationSnapshotUseCase locationSnapshotUseCase;

    @Operation(summary = "참여자 현재 위치·ETA 조회", description = "지도 화면 진입 시 STOMP 갱신을 기다리지 않고 마커를 그릴 수 있도록, 출발했고 위치 공유 중인 참여자(나 포함)의 마지막 위치와 ETA를 내려줍니다. 위치가 한동안 안 와도 마지막 위치를 그대로 내려주므로 updatedAt으로 'N분 전 위치'를 표시하세요. ETA는 계산 후 10분이 지나면 null입니다. 이후 갱신은 /sub/appointments/{appointmentId}/location, /eta로 받습니다. ETA가 아직 계산되지 않았으면 ETA 필드는 null입니다.")
    @GetMapping
    public CommonResponse<LocationSnapshotResponse> getLocations(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId
    ) {
        return CommonResponse.success(ResponseMessage.LOCATION_SNAPSHOT_GET_SUCCESS,
                locationSnapshotUseCase.getLocations(memberId, appointmentId));
    }
}
