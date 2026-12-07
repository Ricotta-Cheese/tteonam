package com.example.tteonam.data;

import androidx.annotation.NonNull;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

// 회고 화면의 날짜 표시. 서버는 UTC로 저장하고 화면은 여행의 timeZone 기준으로 보여 준다
// (기획서 위험 분석: 해외 시간대에서 일차 계산이 꼬이지 않게).
public final class RetroFormat {
    private RetroFormat() {
    }

    // 예) 2026.12.01 – 12.03, 해가 바뀌면 2026.12.30 – 2027.01.02
    @NonNull
    public static String period(long startAt, long endAt, @NonNull String timeZone) {
        if (startAt <= 0) return "";
        TimeZone zone = TimeZone.getTimeZone(timeZone);
        String start = format("yyyy.MM.dd", startAt, zone);
        if (endAt <= 0 || sameDay(startAt, endAt, zone)) return start;
        boolean sameYear = year(startAt, zone) == year(endAt, zone);
        String end = format(sameYear ? "MM.dd" : "yyyy.MM.dd", endAt, zone);
        return start + " – " + end;
    }

    // 여행 일수 = 시작일부터 종료일까지 달력 날짜 수(당일치기 1일). 날짜가 없으면 0.
    public static int days(long startAt, long endAt, @NonNull String timeZone) {
        if (startAt <= 0 || endAt < startAt) return 0;
        TimeZone zone = TimeZone.getTimeZone(timeZone);
        Calendar start = startOfDay(startAt, zone);
        Calendar end = startOfDay(endAt, zone);
        int count = 1;
        while (start.before(end) && count < 3660) {
            start.add(Calendar.DAY_OF_MONTH, 1);
            count++;
        }
        return count;
    }

    @NonNull
    private static String format(@NonNull String pattern, long millis, @NonNull TimeZone zone) {
        SimpleDateFormat fmt = new SimpleDateFormat(pattern, Locale.KOREA);
        fmt.setTimeZone(zone);
        return fmt.format(new Date(millis));
    }

    private static boolean sameDay(long a, long b, @NonNull TimeZone zone) {
        return startOfDay(a, zone).equals(startOfDay(b, zone));
    }

    private static int year(long millis, @NonNull TimeZone zone) {
        Calendar cal = Calendar.getInstance(zone);
        cal.setTimeInMillis(millis);
        return cal.get(Calendar.YEAR);
    }

    @NonNull
    private static Calendar startOfDay(long millis, @NonNull TimeZone zone) {
        Calendar cal = Calendar.getInstance(zone);
        cal.setTimeInMillis(millis);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal;
    }
}
