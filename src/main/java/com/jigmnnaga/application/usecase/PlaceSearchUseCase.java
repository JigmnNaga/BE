package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.request.PlaceSearchType;
import com.jigmnnaga.application.dto.response.PlaceSearchResponse;
import com.jigmnnaga.application.dto.response.kakao.KakaoPlaceSearchResponse;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.application.mapper.PlaceMapper;
import com.jigmnnaga.global.client.kakao.KakaoLocalApiClient;
import com.jigmnnaga.global.client.kakao.KakaoLocalApiClient.Coordinate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PlaceSearchUseCase {

    private static final String SUBWAY_CATEGORY_GROUP_CODE = "SW8";
    private static final String STATION_SUFFIX = "역";

    private final KakaoLocalApiClient kakaoLocalApiClient;
    private final PlaceMapper placeMapper;

    public PlaceSearchResponse searchPlaces(String query, PlaceSearchType type, int page, int size,
                                           Double latitude, Double longitude) {
        Coordinate origin = toOrigin(latitude, longitude);
        if (type == PlaceSearchType.STATION) {
            KakaoPlaceSearchResponse response = kakaoLocalApiClient.searchByKeyword(
                    toStationQuery(query.strip()), SUBWAY_CATEGORY_GROUP_CODE, page, size, origin);
            return placeMapper.toStationSearchResponse(response);
        }

        KakaoPlaceSearchResponse response = kakaoLocalApiClient.searchByKeyword(query.strip(), null, page, size, origin);
        return placeMapper.toPlaceSearchResponse(response);
    }

    /** 기준 좌표는 위도·경도를 함께 보내야 하며, 둘 다 없으면 기존처럼 정확도순으로 검색한다. */
    private Coordinate toOrigin(Double latitude, Double longitude) {
        if (latitude == null && longitude == null) {
            return null;
        }
        if (latitude == null || longitude == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return new Coordinate(latitude, longitude);
    }

    private String toStationQuery(String query) {
        return query.endsWith(STATION_SUFFIX) ? query : query + STATION_SUFFIX;
    }
}
