package com.example.tteonam.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 서버가 계산한 어워드(refreshTripStats 결과의 awards·members)를 화면용으로 바꾼다.
// 여행을 끝내면(endTrip) 서버가 stats/summary에 확정 저장하고(final=true), 이후에는 그 값을 그대로 돌려준다.
// 좋아요·댓글은 서버가 likes·comments 하위 문서를 직접 세므로 기기의 likeCount 추정보다 정확하다.
// 필드 정의: FirebaseControl/functions/src/trip-stats-calc.ts
public final class ServerAwards {

    public static final int DAWN_HOUR = 7;   // trip-stats-calc.ts의 DAWN_HOUR와 같다

    public static final class Entry {
        @NonNull public final String icon;
        @NonNull public final String title;
        @Nullable public final String winnerName;   // null이면 수상자 없음
        @NonNull public final String reason;

        public Entry(@NonNull String icon, @NonNull String title,
                     @Nullable String winnerName, @NonNull String reason) {
            this.icon = icon;
            this.title = title;
            this.winnerName = winnerName;
            this.reason = reason;
        }
    }

    public static final class Summary {
        @Nullable public Entry mvp;
        public final List<Entry> awards = new ArrayList<>();
        public int photoCount;
        public boolean isFinal;   // 여행 종료 때 확정된 값
    }

    private ServerAwards() {
    }

    // names: 멤버 문서에서 읽은 이름(서버 통계에 이름이 없을 때 대신 쓴다).
    @NonNull
    public static Summary parse(@NonNull Map<String, Object> stats, @NonNull Map<String, String> names) {
        Summary summary = new Summary();
        summary.photoCount = (int) number(stats.get("photoCount"));
        summary.isFinal = Boolean.TRUE.equals(stats.get("final"));
        Map<?, ?> awards = asMap(stats.get("awards"));
        Map<?, ?> members = asMap(stats.get("members"));

        Map<?, ?> mvp = asMap(awards.get("mvp"));
        String mvpUid = uidOf(mvp);
        if (mvpUid != null) {
            Map<?, ?> member = asMap(members.get(mvpUid));
            summary.mvp = new Entry("🏆", "여행 MVP", nameOf(mvpUid, members, names),
                    String.format(Locale.KOREA, "사진 %d장 · 좋아요 합계 %d개",
                            number(member.get("photoCount")), number(member.get("likesReceived"))));
        }
        summary.awards.add(entry(awards, members, names, "mostPhotos", "📷", "최다 촬영상", "사진 %d장"));
        summary.awards.add(entry(awards, members, names, "earlyBird", "🌅", "새벽형 인간상",
                "오전 " + DAWN_HOUR + "시 전 %d장"));
        summary.awards.add(entry(awards, members, names, "popularPhoto", "❤️", "인기 사진상",
                "사진 한 장에 좋아요 %d개"));
        summary.awards.add(entry(awards, members, names, "commentKing", "💬", "댓글왕", "댓글 %d개"));
        summary.awards.add(entry(awards, members, names, "explorer", "🧭", "탐험가상", "다녀온 장소 %d곳"));
        return summary;
    }

    @NonNull
    private static Entry entry(@NonNull Map<?, ?> awards, @NonNull Map<?, ?> members,
                               @NonNull Map<String, String> names, @NonNull String key,
                               @NonNull String icon, @NonNull String title, @NonNull String format) {
        Map<?, ?> award = asMap(awards.get(key));
        String uid = uidOf(award);
        long value = number(award.get("value"));
        if (uid == null || value <= 0) {
            return new Entry(icon, title, null, "아직 수상자가 없어요");
        }
        return new Entry(icon, title, nameOf(uid, members, names), String.format(Locale.KOREA, format, value));
    }

    @Nullable
    private static String uidOf(@NonNull Map<?, ?> award) {
        Object uid = award.get("uid");
        return uid instanceof String && !((String) uid).isEmpty() ? (String) uid : null;
    }

    // 서버 통계의 이름 → 멤버 문서의 이름 → "알 수 없는 멤버"(나간 멤버 등)
    @NonNull
    private static String nameOf(@NonNull String uid, @NonNull Map<?, ?> members, @NonNull Map<String, String> names) {
        Object name = asMap(members.get(uid)).get("displayName");
        if (name instanceof String && !((String) name).trim().isEmpty()) return (String) name;
        String fallback = names.get(uid);
        if (fallback != null && !fallback.trim().isEmpty()) return fallback;
        return "알 수 없는 멤버";
    }

    @NonNull
    private static Map<?, ?> asMap(@Nullable Object value) {
        return value instanceof Map ? (Map<?, ?>) value : java.util.Collections.emptyMap();
    }

    private static long number(@Nullable Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0;
    }
}
