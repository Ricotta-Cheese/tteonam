package com.example.tteonam.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

// 회고 한 편의 작성 상태(10 회고 질문 화면).
// Firestore 계약: trips/{tripId}/retrospectives/{retroId}
//   authorId, title(1~80자), chapters{q1..qN: {question(1~60자), answer(0~300자), photoId}}, createdAt, updatedAt
//   N은 3~8(firestore.rules validChapters, 서버 MAX_CHAPTERS와 같다). 예전 회고는 question이 없고 고정 질문 5개(strings.xml retro_questions)를 쓴다.
// 질문은 AI 질문(generateRetrospectiveQuestions, 3~8개) 또는 고정 질문 5개다.
// 예시 답변(options)은 기기 초안에만 두고 서버에는 저장하지 않는다.
// 규칙이 모든 챕터에 사진을 요구하므로 사진이 다 골라져야 저장할 수 있다.
public final class RetroDraft {

    public static final int MIN_QUESTIONS = 3;
    public static final int MAX_QUESTIONS = 8;
    public static final int MAX_QUESTION_LENGTH = 60;
    public static final int MAX_ANSWER_LENGTH = 300;
    public static final int MAX_TITLE_LENGTH = 80;

    @NonNull public final String retroId;
    // 서버에 이미 만들어진 회고인지. true면 수정(update), false면 처음 저장(create)한다.
    public boolean created;
    public int currentIndex;
    // AI가 만든 질문이면 true(화면 안내용)
    public boolean aiQuestions;
    // 마지막 질문: 둘러보기 공유 동의. 아직 답하지 않았으면 null. 서버의 publishConsents에 저장한다.
    // currentIndex == size()이면 이 동의 페이지다.
    @Nullable public Boolean shareConsent;
    @NonNull private final String[] questions;
    @NonNull private final String[] answers;
    @NonNull private final String[] photoIds;
    @NonNull private final List<List<String>> options;

    public RetroDraft(@NonNull String retroId, boolean created, @NonNull String[] questions) {
        if (questions.length < MIN_QUESTIONS || questions.length > MAX_QUESTIONS) {
            throw new IllegalArgumentException("질문은 " + MIN_QUESTIONS + "~" + MAX_QUESTIONS + "개예요");
        }
        this.retroId = retroId;
        this.created = created;
        int n = questions.length;
        this.questions = new String[n];
        this.answers = new String[n];
        this.photoIds = new String[n];
        this.options = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            this.questions[i] = clip(questions[i] == null ? "" : questions[i].trim(), MAX_QUESTION_LENGTH);
            answers[i] = "";
            options.add(Collections.emptyList());
        }
    }

    @NonNull
    public static String newRetroId() {
        // 규칙의 id(): 영문·숫자·_- 1~128자. 재시도해도 같은 ID를 쓰도록 초안에 함께 보관한다.
        return UUID.randomUUID().toString();
    }

    @NonNull
    public static String chapterKey(int index) {
        return "q" + (index + 1);
    }

    public int size() {
        return questions.length;
    }

    @NonNull
    public String question(int index) {
        return questions[index];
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

    // AI가 제안한 예시 답변(없으면 빈 목록)
    @NonNull
    public List<String> options(int index) {
        return options.get(index);
    }

    public void setOptions(int index, @Nullable List<String> values) {
        List<String> clean = new ArrayList<>();
        if (values != null) {
            for (String v : values) if (v != null && !v.trim().isEmpty()) clean.add(v.trim());
        }
        options.set(index, Collections.unmodifiableList(clean));
    }

    // 사진이 빠진 첫 질문 번호(0부터). 모두 골랐으면 -1.
    public int firstMissingPhoto() {
        for (int i = 0; i < photoIds.length; i++) if (photoIds[i] == null) return i;
        return -1;
    }

    public boolean isComplete() {
        return firstMissingPhoto() < 0;
    }

    public boolean isEmpty() {
        for (int i = 0; i < photoIds.length; i++) {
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
        for (int i = 0; i < questions.length; i++) {
            Map<String, Object> chapter = new HashMap<>();
            chapter.put("answer", answers[i].trim());
            chapter.put("photoId", photoIds[i]);
            if (!questions[i].isEmpty()) chapter.put("question", questions[i]);
            chapters.put(chapterKey(i), chapter);
        }
        return chapters;
    }

    // 서버의 chapters 맵으로 초안을 만든다. q1부터 이어지는 챕터만 읽고(3~8개),
    // 질문 문구가 없으면 fallbackQuestions[i](고정 질문)를 쓴다. 형식이 다른 값은 비워 둔다.
    @NonNull
    public static RetroDraft fromChapters(@NonNull String retroId, boolean created,
                                          @Nullable Map<?, ?> chapters,
                                          @NonNull String[] fallbackQuestions) {
        int n = 0;
        while (chapters != null && n < MAX_QUESTIONS && chapters.get(chapterKey(n)) instanceof Map) n++;
        if (n < MIN_QUESTIONS) n = Math.min(MAX_QUESTIONS, fallbackQuestions.length);
        String[] texts = new String[n];
        for (int i = 0; i < n; i++) {
            Object value = chapters == null ? null : chapters.get(chapterKey(i));
            Object q = value instanceof Map ? ((Map<?, ?>) value).get("question") : null;
            String stored = q instanceof String ? ((String) q).trim() : "";
            texts[i] = !stored.isEmpty() ? stored : i < fallbackQuestions.length ? fallbackQuestions[i] : "";
        }
        RetroDraft draft = new RetroDraft(retroId, created, texts);
        if (chapters == null) return draft;
        for (int i = 0; i < n; i++) {
            Object value = chapters.get(chapterKey(i));
            if (!(value instanceof Map)) continue;
            Object answer = ((Map<?, ?>) value).get("answer");
            Object photoId = ((Map<?, ?>) value).get("photoId");
            draft.setAnswer(i, answer instanceof String ? (String) answer : "");
            draft.setPhotoId(i, photoId instanceof String ? (String) photoId : null);
        }
        return draft;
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
