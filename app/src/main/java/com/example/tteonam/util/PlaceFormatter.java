package com.example.tteonam.util;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// 좌표 -> "서울특별시 마포구" 같은 행정구역 주소 (사진 상세에서 표시용)
// 서버의 placeName은 업로드 때 정해진 짧은 지명(예: "마포구")이라 그대로 두고, 화면에서만 자세히 보여 준다
//   - Geocoder는 네트워크를 쓰므로 백그라운드에서 실행
//   - 같은 좌표(약 10m 단위)는 다시 묻지 않도록 캐시
public final class PlaceFormatter {


    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Map<String, String> CACHE = new HashMap<>();

    private PlaceFormatter() {
    }

    // 실패하거나 결과가 없으면 빈 문자열. 시·도 + 시·군·구 (예: 서울특별시 마포구)
    @NonNull
    public static Task<String> format(@NonNull Context context, double lat, double lng) {
        return format(context, lat, lng, false);
    }

    // withDong = true면 동·읍·면까지 (예: 서울특별시 마포구 서교동)
    @NonNull
    public static Task<String> format(@NonNull Context context, double lat, double lng, boolean withDong) {
        String key = String.format(Locale.US, "%.4f,%.4f,%b", lat, lng, withDong);
        synchronized (CACHE) {
            String cached = CACHE.get(key);
            if (cached != null) return Tasks.forResult(cached);
        }
        Context appContext = context.getApplicationContext();
        return Tasks.call(IO, () -> {
            String result = "";
            if (Geocoder.isPresent()) {
                try {
                    @SuppressWarnings("deprecation")
                    List<Address> found = new Geocoder(appContext, Locale.KOREA).getFromLocation(lat, lng, 1);
                    if (found != null && !found.isEmpty()) result = join(found.get(0), withDong);
                } catch (Exception e) {
                    TnLog.d(TnLog.ALBUM, "주소 변환 실패", e);
                }
            }
            synchronized (CACHE) {
                CACHE.put(key, result);
            }
            return result;
        });
    }

    // 한국 주소 예)
    //   서울: adminArea=서울특별시, subLocality=마포구, thoroughfare=서교동   -> 서울특별시 마포구
    //   경기: adminArea=경기도, locality=수원시, subLocality=영통구           -> 경기도 수원시 영통구
    //   제주: adminArea=제주특별자치도, locality=제주시, thoroughfare=조천읍  -> 제주특별자치도 제주시
    // 위에서부터 겹치지 않게 이어 붙임 (기기·지역마다 비어 있는 칸이 달라서 있는 것만)
    @NonNull
    private static String join(@NonNull Address a, boolean withDong) {
        List<String> parts = new ArrayList<>();
        add(parts, a.getAdminArea());        // 시·도
        add(parts, a.getLocality());         // 시
        add(parts, a.getSubAdminArea());     // 군
        add(parts, a.getSubLocality());      // 구
        if (withDong) add(parts, a.getThoroughfare());   // 동·읍·면
        return TextUtils.join(" ", parts);
    }

    private static void add(List<String> parts, @Nullable String value) {
        if (value == null) return;
        String v = value.trim();
        if (v.isEmpty() || parts.contains(v)) return;
        parts.add(v);
    }
}
