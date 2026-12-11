package com.example.tteonam.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 15 여행 유형: 서버 통계(refreshTripStats의 tripType·members)를 화면용 결과로 바꾼다.
// 장면 4 × 시간 2 × 이동 2 = 16가지 이름. 시간·이동을 모르면 장면 이름(풍경파 등)만 쓴다.
// 필드 정의: FirebaseControl/functions/src/trip-stats-calc.ts (categoryRatios, rhythm)
public final class TravelTypes {

    // 이보다 태그 붙은 사진이 적으면 유형을 단정하지 않는다.
    public static final int MIN_TAGGED_PHOTOS = 5;

    public static final String[] SCENES = {"landscape", "food", "people", "city"};

    public static final class Ratio {
        @NonNull public final String scene;
        @NonNull public final String label;
        public final int percent;

        Ratio(@NonNull String scene, @NonNull String label, int percent) {
            this.scene = scene;
            this.label = label;
            this.percent = percent;
        }
    }

    public static final class MemberType {
        @NonNull public final String name;
        @Nullable public final String typeLabel;   // null이면 분석할 사진 부족

        MemberType(@NonNull String name, @Nullable String typeLabel) {
            this.name = name;
            this.typeLabel = typeLabel;
        }
    }

    public static final class Result {
        public boolean enough;             // 유형을 말할 만큼 사진이 있는지
        public boolean isFinal;            // 여행 종료 때 확정된 값
        public int taggedPhotoCount;
        @Nullable public String scene;     // landscape | food | people | city
        @NonNull public String icon = "❔";
        @NonNull public String name = "아직 판단하기 일러요";
        @NonNull public String description = "";
        public final List<String> tags = new ArrayList<>();
        public final List<Ratio> ratios = new ArrayList<>();
        @Nullable public String timeText;  // "아침형 · 12시 전 사진이 더 많아요"
        @Nullable public String moveText;
        public final List<MemberType> members = new ArrayList<>();
    }

    private TravelTypes() {
    }

    @NonNull
    public static String sceneLabel(@NonNull String scene) {
        switch (scene) {
            case "landscape": return "풍경";
            case "food": return "음식";
            case "people": return "인물";
            case "city": return "도시";
            default: return scene;
        }
    }

    @NonNull
    private static String sceneIcon(@NonNull String scene) {
        switch (scene) {
            case "landscape": return "🏞️";
            case "food": return "🍜";
            case "people": return "📸";
            case "city": return "🏙️";
            default: return "❔";
        }
    }

    // {이름, 한 줄 설명}. 키: 장면/시간/이동
    @Nullable
    static String[] combo(@NonNull String scene, @NonNull String time, @NonNull String move) {
        switch (scene + "/" + time + "/" + move) {
            case "landscape/morning/explore": return new String[]{"새벽 능선 탐험대", "해 뜨기 전부터 풍경을 찾아 바쁘게 움직였어요"};
            case "landscape/morning/stay": return new String[]{"아침 풍경 감상가", "아침 햇살 아래 한 곳의 풍경을 오래 바라봤어요"};
            case "landscape/night/explore": return new String[]{"노을 사냥꾼", "해 질 녘마다 새로운 풍경을 찾아 나섰어요"};
            case "landscape/night/stay": return new String[]{"노을 지킴이", "한 곳에 오래 머물며 저녁 하늘을 담았어요"};
            case "food/morning/explore": return new String[]{"아침 시장 탐방단", "이른 아침부터 이곳저곳의 맛을 찾아다녔어요"};
            case "food/morning/stay": return new String[]{"브런치 단골손님", "느긋한 아침 한 끼가 여행의 중심이었어요"};
            case "food/night/explore": return new String[]{"야식 원정대", "밤마다 새 맛집을 찾아 나섰어요"};
            case "food/night/stay": return new String[]{"단골집 충성파", "마음에 든 한 곳에서 저녁을 즐겼어요"};
            case "people/morning/explore": return new String[]{"아침 인증샷 원정대", "가는 곳마다 함께 아침 인증샷을 남겼어요"};
            case "people/morning/stay": return new String[]{"느긋한 아침 수다방", "풍경보다 서로의 얼굴을 더 많이 담았어요"};
            case "people/night/explore": return new String[]{"밤마실 사진사", "밤거리를 돌며 서로를 찍어 줬어요"};
            case "people/night/stay": return new String[]{"우리끼리 파티", "장소보다 사람, 밤새 서로를 찍었어요"};
            case "city/morning/explore": return new String[]{"골목 산책러", "아침 골목과 건물을 부지런히 누볐어요"};
            case "city/morning/stay": return new String[]{"아침 카페 관찰자", "한 동네에 머물며 도시의 아침을 담았어요"};
            case "city/night/explore": return new String[]{"야경 투어단", "밤이 되면 도시 곳곳의 불빛을 찾아다녔어요"};
            case "city/night/stay": return new String[]{"도시 야경 감상가", "한 자리에서 도시의 밤을 오래 바라봤어요"};
            default: return null;
        }
    }

    @NonNull
    private static String baseDescription(@NonNull String scene) {
        switch (scene) {
            case "landscape": return "자연과 하늘을 가장 많이 담았어요";
            case "food": return "먹은 것을 가장 많이 남겼어요";
            case "people": return "함께한 사람들을 가장 많이 찍었어요";
            case "city": return "거리와 건물을 가장 많이 담았어요";
            default: return "";
        }
    }

    // names: 멤버 문서의 이름(통계에 이름이 비었을 때 대신 쓴다)
    @NonNull
    public static Result parse(@NonNull Map<String, Object> stats, @NonNull Map<String, String> names) {
        Result result = new Result();
        result.isFinal = Boolean.TRUE.equals(stats.get("final"));
        Map<?, ?> tripType = asMap(stats.get("tripType"));
        result.taggedPhotoCount = (int) number(tripType.get("taggedPhotoCount"));
        Map<?, ?> ratios = asMap(tripType.get("ratios"));
        for (String scene : SCENES) {
            double ratio = ratios.get(scene) instanceof Number ? ((Number) ratios.get(scene)).doubleValue() : 0;
            result.ratios.add(new Ratio(scene, sceneLabel(scene), (int) Math.round(ratio * 100)));
        }

        Object groupType = tripType.get("groupType");
        String scene = groupType instanceof String ? (String) groupType : null;
        result.enough = scene != null && result.taggedPhotoCount >= MIN_TAGGED_PHOTOS;
        Map<?, ?> rhythm = asMap(tripType.get("rhythm"));
        String time = rhythm.get("time") instanceof String ? (String) rhythm.get("time") : null;
        String move = rhythm.get("move") instanceof String ? (String) rhythm.get("move") : null;

        if (result.enough) {
            result.scene = scene;
            result.icon = sceneIcon(scene);
            String[] named = time != null && move != null ? combo(scene, time, move) : null;
            Object label = tripType.get("groupTypeLabel");
            String base = label instanceof String ? (String) label : sceneLabel(scene) + "파";
            result.name = named != null ? named[0] : base;
            result.description = named != null ? named[1] : baseDescription(scene);
            result.tags.add("#" + base);
        } else {
            result.description = "태그가 붙은 사진이 " + MIN_TAGGED_PHOTOS + "장 이상 모이면 유형을 알려 드려요.\n"
                    + "그룹에 사진을 더 공유해 보세요.";
        }
        if (time != null) {
            boolean morning = "morning".equals(time);
            if (result.enough) result.tags.add(morning ? "#아침형" : "#야행성");
            result.timeText = morning ? "아침형 · 낮 12시 전 사진이 더 많아요"
                    : "야행성 · 저녁 6시 이후 사진이 더 많아요";
        }
        if (move != null) {
            boolean explore = "explore".equals(move);
            if (result.enough) result.tags.add(explore ? "#탐험형" : "#머무는형");
            result.moveText = explore ? "탐험형 · 하루에 여러 장소를 다녔어요"
                    : "머무는형 · 한 곳에 오래 머물렀어요";
        }

        Map<?, ?> members = asMap(stats.get("members"));
        List<String> uids = new ArrayList<>();
        for (Object key : members.keySet()) uids.add(String.valueOf(key));
        Collections.sort(uids);
        for (String uid : uids) {
            Map<?, ?> member = asMap(members.get(uid));
            Object display = member.get("displayName");
            String name = display instanceof String && !((String) display).trim().isEmpty()
                    ? (String) display : names.getOrDefault(uid, "알 수 없는 멤버");
            Object typeLabel = member.get("typeLabel");
            result.members.add(new MemberType(name,
                    typeLabel instanceof String && !((String) typeLabel).isEmpty() ? (String) typeLabel : null));
        }
        return result;
    }

    // "3명 중 2명이 미식파예요"
    @Nullable
    public static String sameTypeText(@NonNull Result result) {
        if (!result.enough || result.members.isEmpty() || result.tags.isEmpty()) return null;
        String base = result.tags.get(0).substring(1);
        int same = 0;
        for (MemberType member : result.members) {
            if (base.equals(member.typeLabel)) same++;
        }
        return String.format(Locale.KOREA, "%d명 중 %d명이 %s예요", result.members.size(), same, base);
    }

    @NonNull
    private static Map<?, ?> asMap(@Nullable Object value) {
        return value instanceof Map ? (Map<?, ?>) value : Collections.emptyMap();
    }

    private static long number(@Nullable Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0;
    }
}
