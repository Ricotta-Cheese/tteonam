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

    private static RetroDraft filled() {
        RetroDraft draft = new RetroDraft("retro-1", false);
        for (int i = 0; i < RetroDraft.QUESTION_COUNT; i++) {
            draft.setPhotoId(i, i < 3 ? "photoA" : "photo" + i);
            draft.setAnswer(i, "  답변 " + i + "  ");
        }
        return draft;
    }

    @Test
    public void newDraftIdMatchesRuleIdPattern() {
        String id = RetroDraft.newDraft().retroId;
        assertTrue(id.matches("^[A-Za-z0-9_-]{1,128}$"));
        assertFalse(RetroDraft.newDraft().created);
    }

    @Test
    public void chaptersHaveExactlyFiveKeysWithAnswerAndPhoto() {
        Map<String, Object> chapters = filled().toChapters();
        assertEquals(5, chapters.size());
        for (int i = 1; i <= 5; i++) {
            Map<?, ?> chapter = (Map<?, ?>) chapters.get("q" + i);
            assertEquals(2, chapter.size());
            assertEquals("답변 " + (i - 1), chapter.get("answer"));   // 앞뒤 공백 제거
            assertTrue(chapter.get("photoId") instanceof String);
        }
    }

    @Test(expected = IllegalStateException.class)
    public void chaptersRequireEveryPhoto() {
        RetroDraft draft = filled();
        draft.setPhotoId(2, null);
        draft.toChapters();
    }

    @Test
    public void firstMissingPhotoAndDistinctCount() {
        RetroDraft draft = new RetroDraft("r", false);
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
        RetroDraft draft = new RetroDraft("r", false);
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
        RetroDraft draft = new RetroDraft("r", true);
        draft.fillFromChapters(chapters);
        assertEquals("바다", draft.answer(1));
        assertEquals("p2", draft.photoId(1));
        assertNull(draft.photoId(2));
        assertEquals("", draft.answer(0));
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
