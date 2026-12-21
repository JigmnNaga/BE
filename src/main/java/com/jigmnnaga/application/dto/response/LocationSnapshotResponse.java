package com.jigmnnaga.application.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import lombok.Builder;

@Builder
public record LocationSnapshotResponse(
        @Schema(description = "지금 지도에 표시할 참여자 (출발했고 위치 공유 중이며 위치를 한 번이라도 보낸 참여자. 나 포함. 오래된 위치도 마지막 위치로 포함되니 updatedAt으로 경과 시간을 표시)")
        List<MemberLocationResponse> members
) {

    @Builder
    public record MemberLocationResponse(
            Long memberId,
            double latitude,
            double longitude,
            @Schema(description = "이 위치를 받은 시각")
            LocalDateTime updatedAt,
            @Schema(description = "도착 예정 시각. 아직 계산되지 않았으면 null (/eta 브로드캐스트와 같은 값)")
            LocalDateTime estimatedArrivalTime,
            Integer remainingMinutes,
            LocalDateTime calculatedAt,
            Integer expectedLatenessMinutes,
            Boolean isExpectedLate
    ) {
    }
}
