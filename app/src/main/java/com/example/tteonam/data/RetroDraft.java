package com.example.tteonam.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

// 회고 한 편의 작성 상태(10 회고 질문 화면).
// Firestore 계약: trips/{tripId}/retrospectives/{retroId}
//   authorId, title(1~80자), chapters{q1..q5: {answer(0~300자), photoId}}, createdAt, updatedAt
// 질문 문구는 저장하지 않으므로 고정 질문 5개(strings.xml retro_questions)를 순서대로 q1~q5에 대응한다.
// 규칙(firestore.rules validRetro)이 다섯 챕터 모두에 사진을 요구하므로 사진이 다 골라져야 저장할 수 있다.
public final class RetroDraft {

    public static final int QUESTION_COUNT = 5;
    public static final int MAX_ANSWER_LENGTH = 300;
    public static final int MAX_TITLE_LENGTH = 80;

    @NonNull public final String retroId;
    // 서버에 이미 만들어진 회고인지. true면 수정(update), false면 처음 저장(create)한다.
    public boolean created;
    public int currentIndex;
    @NonNull private final String[] answers = new String[QUESTION_COUNT];
    @NonNull private final String[] photoIds = new String[QUESTION_COUNT];

    public RetroDraft(@NonNull String retroId, boolean created) {
        this.retroId = retroId;
        this.created = created;
        for (int i = 0; i < QUESTION_COUNT; i++) answers[i] = "";
    }

    @NonNull
    public static RetroDraft newDraft() {
        // 규칙의 id(): 영문·숫자·_- 1~128자. 재시도해도 같은 ID를 쓰도록 초안에 함께 보관한다.
        return new RetroDraft(UUID.randomUUID().toString(), false);
    }

    @NonNull
    public static String chapterKey(int index) {
        return "q" + (index + 1);
    }

    @NonNull
    public String answer(int index) {
        return answers[index];
    }

    public void setAnswer(int index, @Nullable String answer) {
        answers[index] = clip(answer == null ? "" : answer, MAX_ANSWER_LENGTH);
    }

    @Nullable
    public String photoId(int index) {
        return photoIds[index];
    }

    public void setPhotoId(int index, @Nullable String photoId) {
        photoIds[index] = (photoId == null || photoId.isEmpty()) ? null : photoId;
    }

    // 사진이 빠진 첫 질문 번호(0부터). 모두 골랐으면 -1.
    public int firstMissingPhoto() {
        for (int i = 0; i < QUESTION_COUNT; i++) if (photoIds[i] == null) return i;
        return -1;
    }

    public boolean isComplete() {
        return firstMissingPhoto() < 0;
    }

    public boolean isEmpty() {
        for (int i = 0; i < QUESTION_COUNT; i++) {
            if (photoIds[i] != null || !answers[i].trim().isEmpty()) return false;
        }
        return true;
    }

    // 서로 다른 사진 수 (같은 사진을 여러 질문에 골라도 된다)
    public int distinctPhotoCount() {
        Set<String> ids = new LinkedHashSet<>();
        for (String id : photoIds) if (id != null) ids.add(id);
        return ids.size();
    }

    // Firestore에 보낼 chapters 맵. 사진이 빠졌으면 호출하지 않는다.
    @NonNull
    public Map<String, Object> toChapters() {
        if (!isComplete()) throw new IllegalStateException("모든 질문에 사진이 필요해요");
        Map<String, Object> chapters = new HashMap<>();
        for (int i = 0; i < QUESTION_COUNT; i++) {
            Map<String, Object> chapter = new HashMap<>();
            chapter.put("answer", answers[i].trim());
            chapter.put("photoId", photoIds[i]);
            chapters.put(chapterKey(i), chapter);
        }
        return chapters;
    }

    // 서버의 chapters 맵을 읽어 채운다. 형식이 다른 값은 비워 둔다.
    public void fillFromChapters(@Nullable Map<?, ?> chapters) {
        if (chapters == null) return;
        for (int i = 0; i < QUESTION_COUNT; i++) {
            Object value = chapters.get(chapterKey(i));
            if (!(value instanceof Map)) continue;
            Object answer = ((Map<?, ?>) value).get("answer");
            Object photoId = ((Map<?, ?>) value).get("photoId");
            setAnswer(i, answer instanceof String ? (String) answer : "");
            setPhotoId(i, photoId instanceof String ? (String) photoId : null);
        }
    }

    // 회고 제목: 여행 이름을 쓰되 1~80자를 지킨다.
    @NonNull
    public static String titleFor(@Nullable String tripName) {
        String name = tripName == null ? "" : tripName.trim();
        String title = name.isEmpty() ? "우리의 여행" : name;
        return clip(title, MAX_TITLE_LENGTH);
    }

    // UTF-16 길이 기준으로 자른다. 규칙의 글자 수(코드 포인트)보다 항상 작거나 같아 안전하다.
    // 이모지 같은 서로게이트 쌍을 반으로 자르지 않는다.
    @NonNull
    static String clip(@NonNull String value, int max) {
        if (value.length() <= max) return value;
        int end = max;
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end);
    }
}
