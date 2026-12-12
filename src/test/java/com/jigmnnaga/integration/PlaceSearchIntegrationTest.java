package com.jigmnnaga.integration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.application.dto.response.kakao.KakaoPlaceSearchResponse;
import com.jigmnnaga.application.dto.response.kakao.KakaoPlaceSearchResponse.KakaoMeta;
import com.jigmnnaga.application.dto.response.kakao.KakaoPlaceSearchResponse.KakaoPlace;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.global.client.kakao.KakaoLocalApiClient;
import com.jigmnnaga.global.client.kakao.KakaoLocalApiClient.Coordinate;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class PlaceSearchIntegrationTest extends IntegrationTestSupport {

    private static final String SEARCH_PATH = "/api/v1/places/search";

    @MockitoBean
    private KakaoLocalApiClient kakaoLocalApiClient;

    private KakaoPlaceSearchResponse cafes(String distance) {
        return new KakaoPlaceSearchResponse(List.of(
                new KakaoPlace("1", "카페 A", "음식점 > 카페", "서울 강남구 역삼동", "", "127.0280", "37.4980", distance)
        ), new KakaoMeta(true));
    }

    @Test
    @DisplayName("기준 좌표를 보내면 그 좌표로 카카오 거리순 검색을 하고 거리(미터)를 내려준다")
    void searchNearOrigin() throws Exception {
        Member member = createMember("태양");
        when(kakaoLocalApiClient.searchByKeyword(eq("카페"), isNull(), anyInt(), anyInt(), any()))
                .thenReturn(cafes("350"));

        perform(get(SEARCH_PATH).param("query", "카페").param("type", "PLACE")
                .param("latitude", "37.4979").param("longitude", "127.0276"), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.places[0].placeName").value("카페 A"))
                .andExpect(jsonPath("$.data.places[0].distance").value(350));

        verify(kakaoLocalApiClient).searchByKeyword("카페", null, 1, 15, new Coordinate(37.4979, 127.0276));
    }

    @Test
    @DisplayName("기준 좌표가 없으면 기존처럼 정확도순으로 검색하고 distance는 null이다")
    void searchWithoutOrigin() throws Exception {
        Member member = createMember("태양");
        when(kakaoLocalApiClient.searchByKeyword(eq("카페"), isNull(), anyInt(), anyInt(), isNull()))
                .thenReturn(cafes(""));

        perform(get(SEARCH_PATH).param("query", "카페").param("type", "PLACE"), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.places[0].distance").isEmpty());

        verify(kakaoLocalApiClient).searchByKeyword("카페", null, 1, 15, null);
    }

    @Test
    @DisplayName("위도·경도 중 하나만 보내거나 범위를 벗어나면 400이고 카카오를 호출하지 않는다")
    void invalidOrigin() throws Exception {
        Member member = createMember("태양");

        perform(get(SEARCH_PATH).param("query", "카페").param("type", "PLACE").param("latitude", "37.4979"), member)
                .andExpect(status().isBadRequest());
        perform(get(SEARCH_PATH).param("query", "카페").param("type", "PLACE")
                .param("latitude", "91").param("longitude", "127.0276"), member)
                .andExpect(status().isBadRequest());

        verify(kakaoLocalApiClient, never()).searchByKeyword(any(), any(), anyInt(), anyInt(), any());
    }
}
