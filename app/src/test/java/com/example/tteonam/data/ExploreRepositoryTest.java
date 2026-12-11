package com.example.tteonam.data;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ExploreRepositoryTest {

    @Test
    public void timeZoneFallbackMapsToCountry() {
        assertEquals("KR", ExploreRepository.countryFromTimeZone("Asia/Seoul"));
        assertEquals("US", ExploreRepository.countryFromTimeZone("America/Los_Angeles"));
        assertEquals("ZZ", ExploreRepository.countryFromTimeZone("Antarctica/Troll"));
        assertEquals("ZZ", ExploreRepository.countryFromTimeZone(null));
    }

    @Test
    public void countryNamesInKorean() {
        assertEquals("대한민국", ExploreRepository.countryName("KR"));
        assertEquals("일본", ExploreRepository.countryName("JP"));
        assertEquals("기타", ExploreRepository.countryName("ZZ"));
        assertEquals("기타", ExploreRepository.countryName("kr"));
        assertEquals("기타", ExploreRepository.countryName(null));
    }

    @Test
    public void storagePathsMatchServerLayout() {
        assertEquals("publicRetrospectives/p1/a1_t.jpg", ExploreRepository.thumbPath("p1", "a1"));
        assertEquals("publicRetrospectives/p1/a1.jpg", ExploreRepository.imagePath("p1", "a1"));
    }
}
