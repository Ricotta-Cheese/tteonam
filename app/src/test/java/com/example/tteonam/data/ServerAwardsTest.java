package com.example.tteonam.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class ServerAwardsTest {

    private static Map<String, Object> award(String uid, long value) {
        Map<String, Object> award = new HashMap<>();
        award.put("uid", uid);
        award.put("value", value);
        award.put("achievedAt", 1L);
        return award;
    }

    private static Map<String, Object> member(String name, int photos, int likes) {
        Map<String, Object> member = new HashMap<>();
        member.put("displayName", name);
        member.put("photoCount", photos);
        member.put("likesReceived", likes);
        return member;
    }

    @Test
    public void parsesServerAwardsIncludingCommentKing() {
        Map<String, Object> awards = new HashMap<>();
        awards.put("mvp", award("a", 5));
        awards.put("mostPhotos", award("a", 3));
        awards.put("earlyBird", null);
        awards.put("popularPhoto", award("b", 2));
        awards.put("commentKing", award("b", 4));
        awards.put("explorer", award("a", 2));
        Map<String, Object> members = new HashMap<>();
        members.put("a", member("앨리스", 3, 2));
        members.put("b", member("", 1, 2));   // 이름이 비면 멤버 문서 이름을 쓴다
        Map<String, Object> stats = new HashMap<>();
        stats.put("photoCount", 4);
        stats.put("final", true);
        stats.put("awards", awards);
        stats.put("members", members);
        Map<String, String> names = new HashMap<>();
        names.put("b", "밥");

        ServerAwards.Summary summary = ServerAwards.parse(stats, names);

        assertEquals(4, summary.photoCount);
        assertTrue(summary.isFinal);
        assertEquals("앨리스", summary.mvp.winnerName);
        assertEquals("사진 3장 · 좋아요 합계 2개", summary.mvp.reason);
        assertEquals(5, summary.awards.size());
        assertNull(summary.awards.get(1).winnerName);        // 새벽형 수상자 없음
        assertEquals("아직 수상자가 없어요", summary.awards.get(1).reason);
        assertEquals("밥", summary.awards.get(3).winnerName); // 댓글왕
        assertEquals("댓글 4개", summary.awards.get(3).reason);
        assertEquals("다녀온 장소 2곳", summary.awards.get(4).reason);
    }

    @Test
    public void emptyStatsHaveNoWinners() {
        ServerAwards.Summary summary = ServerAwards.parse(new HashMap<>(), new HashMap<>());
        assertNull(summary.mvp);
        assertEquals(0, summary.photoCount);
        for (ServerAwards.Entry entry : summary.awards) {
            assertNull(entry.winnerName);
        }
    }
}
