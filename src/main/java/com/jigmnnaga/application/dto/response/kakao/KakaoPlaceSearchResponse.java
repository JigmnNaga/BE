package com.jigmnnaga.application.dto.response.kakao;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record KakaoPlaceSearchResponse(
        List<KakaoPlace> documents,
        KakaoMeta meta
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KakaoPlace(
            String id,
            @JsonProperty("place_name") String placeName,
            @JsonProperty("category_name") String categoryName,
            @JsonProperty("address_name") String addressName,
            @JsonProperty("road_address_name") String roadAddressName,
            String x,
            String y,
            /** 요청에 기준 좌표(x, y)를 넘긴 경우에만 채워지는 기준점과의 거리(미터). 아니면 빈 문자열 */
            String distance
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KakaoMeta(
            @JsonProperty("is_end") boolean isEnd
    ) {
    }
}
