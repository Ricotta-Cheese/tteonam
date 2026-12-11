package com.example.tteonam.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

public class RetroDraftTest {

    private static final String[] FIXED = {"질문1", "질문2", "질문3", "질문4", "질문5"};

    private static RetroDraft filled() {
        RetroDraft draft = new RetroDraft("retro-1", false, FIXED);
        for (int i = 0; i < draft.size(); i++) {
            draft.setPhotoId(i, i < 3 ? "photoA" : "photo" + i);
            draft.setAnswer(i, "  답변 " + i + "  ");
        }
        return draft;
    }

    @Test
    public void newDraftIdMatchesRuleIdPattern() {
        String id = RetroDraft.newRetroId();
        assertTrue(id.matches("^[A-Za-z0-9_-]{1,128}$"));
    }

    @Test
    public void chaptersHaveQuestionAnswerAndPhoto() {
        Map<String, Object> chapters = filled().toChapters();
        assertEquals(5, chapters.size());
        for (int i = 1; i <= 5; i++) {
            Map<?, ?> chapter = (Map<?, ?>) chapters.get("q" + i);
            assertEquals(3, chapter.size());
            assertEquals("답변 " + (i - 1), chapter.get("answer"));   // 앞뒤 공백 제거
            assertEquals("질문" + i, chapter.get("question"));
            assertTrue(chapter.get("photoId") instanceof String);
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void questionCountMustFitRules() {
        new RetroDraft("r", false, new String[]{"a", "b"});
    }

    @Test
    public void upToEightQuestionsFitRules() {
        RetroDraft draft = new RetroDraft("r", false, new String[]{"1", "2", "3", "4", "5", "6", "7", "8"});
        for (int i = 0; i < draft.size(); i++) draft.setPhotoId(i, "p" + i);
        assertEquals(8, draft.toChapters().size());
    }

    @Test(expected = IllegalArgumentException.class)
    public void nineQuestionsAreTooMany() {
        new RetroDraft("r", false, new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9"});
    }

    @Test
    public void questionTextIsClippedToSixty() {
        StringBuilder longQ = new StringBuilder();
        for (int i = 0; i < 70; i++) longQ.append('가');
        RetroDraft draft = new RetroDraft("r", false, new String[]{longQ.toString(), "b", "c"});
        assertEquals(60, draft.question(0).length());
        assertEquals(3, draft.size());
    }

    @Test(expected = IllegalStateException.class)
    public void chaptersRequireEveryPhoto() {
        RetroDraft draft = filled();
        draft.setPhotoId(2, null);
        draft.toChapters();
    }

    @Test
    public void firstMissingPhotoAndDistinctCount() {
        RetroDraft draft = new RetroDraft("r", false, FIXED);
        assertTrue(draft.isEmpty());
        assertEquals(0, draft.firstMissingPhoto());
        RetroDraft full = filled();
        assertEquals(-1, full.firstMissingPhoto());
        assertTrue(full.isComplete());
        assertEquals(3, full.distinctPhotoCount());   // photoA, photo3, photo4
        full.setPhotoId(3, "");
        assertEquals(3, full.firstMissingPhoto());
    }

    @Test
    public void answerIsClippedTo300WithoutSplittingEmoji() {
        RetroDraft draft = new RetroDraft("r", false, FIXED);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 299; i++) text.append('가');
        text.append("😀");   // 서로게이트 쌍: 300번째·301번째 char
        draft.setAnswer(0, text.toString());
        assertEquals(299, draft.answer(0).length());
        assertFalse(Character.isHighSurrogate(draft.answer(0).charAt(298)));
    }

    @Test
    public void titleFallsBackAndFitsRule() {
        assertEquals("우리의 여행", RetroDraft.titleFor("  "));
        assertEquals("우리의 여행", RetroDraft.titleFor(null));
        assertEquals("제주 3박 4일", RetroDraft.titleFor(" 제주 3박 4일 "));
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 100; i++) longName.append('a');
        assertEquals(80, RetroDraft.titleFor(longName.toString()).length());
    }

    @Test
    public void fillFromServerChapters() {
        Map<String, Object> chapters = new HashMap<>();
        Map<String, Object> q2 = new HashMap<>();
        q2.put("answer", "바다");
        q2.put("photoId", "p2");
        chapters.put("q2", q2);
        chapters.put("q3", "잘못된 값");
        // q1부터 이어지지 않으면 고정 질문 5개로 읽고, 읽을 수 있는 값만 채운다(예전 회고).
        RetroDraft draft = RetroDraft.fromChapters("r", true, chapters, FIXED);
        assertEquals(5, draft.size());
        assertEquals("바다", draft.answer(1));
        assertEquals("p2", draft.photoId(1));
        assertEquals("질문2", draft.question(1));
        assertNull(draft.photoId(2));
        assertEquals("", draft.answer(0));
    }

    @Test
    public void fillFromAiChaptersUsesStoredQuestions() {
        Map<String, Object> chapters = new HashMap<>();
        for (int i = 1; i <= 4; i++) {
            Map<String, Object> q = new HashMap<>();
            q.put("answer", "답" + i);
            q.put("photoId", "p" + i);
            if (i != 3) q.put("question", "AI 질문 " + i);
            chapters.put("q" + i, q);
        }
        RetroDraft draft = RetroDraft.fromChapters("r", true, chapters, FIXED);
        assertEquals(4, draft.size());
        assertEquals("AI 질문 1", draft.question(0));
        assertEquals("질문3", draft.question(2));   // 문구가 없으면 고정 질문
        assertEquals("답4", draft.answer(3));
    }

    @Test
    public void aiDraftTakesUpToEightAndSelectablePhotos() {
        java.util.List<RetroRepository.AiQuestion> list = new java.util.ArrayList<>();
        for (int i = 1; i <= 9; i++) {
            list.add(new RetroRepository.AiQuestion("질문 " + i,
                    java.util.Arrays.asList("other" + i, "mine" + i),
                    java.util.Arrays.asList("가", "나", " ", "라")));
        }
        Map<String, RetroRepository.RetroPhoto> mine = new HashMap<>();
        for (int i = 1; i <= 9; i++) mine.put("mine" + i, null);
        RetroDraft draft = com.example.tteonam.RetroQuestionActivity.buildAiDraft("uid", list, mine);
        assertEquals(8, draft.size());             // 서버가 더 줘도 8개까지
        assertTrue(draft.aiQuestions);
        assertEquals("질문 8", draft.question(7));
        assertEquals("mine1", draft.photoId(0));   // 내가 고를 수 없는 사진은 건너뛴다
        assertEquals(3, draft.options(0).size());  // 빈 예시는 뺀다
        assertNull(com.example.tteonam.RetroQuestionActivity.buildAiDraft("uid", list.subList(0, 2), mine));
    }

    @Test
    public void periodAndDaysUseTripTimeZone() {
        // 2026-12-01 00:00 KST ~ 2026-12-03 23:59 KST
        long start = 1796050800000L;   // 2026-11-30T15:00:00Z
        long end = start + 3L * 24 * 60 * 60 * 1000 - 60_000;
        assertEquals("2026.12.01 – 12.03", RetroFormat.period(start, end, "Asia/Seoul"));
        assertEquals(3, RetroFormat.days(start, end, "Asia/Seoul"));
        // UTC 기준으로 보면 11/30에 시작한다
        assertEquals(4, RetroFormat.days(start, end, "UTC"));
        assertEquals("2026.12.01", RetroFormat.period(start, start + 3600_000, "Asia/Seoul"));
        assertEquals(0, RetroFormat.days(0, end, "Asia/Seoul"));
        assertEquals("", RetroFormat.period(0, 0, TimeZone.getDefault().getID()));
    }
}
