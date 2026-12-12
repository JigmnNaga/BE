package com.jigmnnaga.application.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Builder;

@Builder
public record PlaceSearchResponse(
        List<PlaceResponse> places,
        boolean isEnd
) {

    @Builder
    public record PlaceResponse(
            String kakaoPlaceId,
            String placeName,
            String lineNames,
            String roadAddress,
            String jibunAddress,
            Double latitude,
            Double longitude,
            @Schema(description = "기준 좌표(latitude·longitude 파라미터)와의 거리(미터). 기준 좌표 없이 검색하면 null", example = "350")
            Integer distance
    ) {
    }
}
