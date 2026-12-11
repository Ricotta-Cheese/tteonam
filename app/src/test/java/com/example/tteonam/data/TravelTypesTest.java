package com.example.tteonam.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class TravelTypesTest {

    private static Map<String, Object> stats(String groupType, int tagged, String time, String move) {
        Map<String, Object> ratios = new HashMap<>();
        ratios.put("landscape", 0.6);
        ratios.put("food", 0.25);
        ratios.put("people", 0.1);
        ratios.put("city", 0.05);
        Map<String, Object> rhythm = new HashMap<>();
        rhythm.put("time", time);
        rhythm.put("move", move);
        Map<String, Object> tripType = new HashMap<>();
        tripType.put("ratios", ratios);
        tripType.put("taggedPhotoCount", tagged);
        tripType.put("groupType", groupType);
        tripType.put("groupTypeLabel", groupType == null ? null : "풍경파");
        tripType.put("rhythm", rhythm);
        Map<String, Object> alice = new HashMap<>();
        alice.put("displayName", "앨리스");
        alice.put("typeLabel", "풍경파");
        Map<String, Object> bob = new HashMap<>();
        bob.put("displayName", "");
        bob.put("typeLabel", null);
        Map<String, Object> members = new HashMap<>();
        members.put("a", alice);
        members.put("b", bob);
        Map<String, Object> stats = new HashMap<>();
        stats.put("tripType", tripType);
        stats.put("members", members);
        stats.put("final", true);
        return stats;
    }

    @Test
    public void namesComboFromSceneTimeAndMove() {
        Map<String, String> names = new HashMap<>();
        names.put("b", "밥");
        TravelTypes.Result result = TravelTypes.parse(stats("landscape", 8, "morning", "explore"), names);

        assertTrue(result.enough);
        assertTrue(result.isFinal);
        assertEquals("새벽 능선 탐험대", result.name);
        assertEquals("[#풍경파, #아침형, #탐험형]", result.tags.toString());
        assertEquals(60, result.ratios.get(0).percent);
        assertEquals("밥", result.members.get(1).name);
        assertNull(result.members.get(1).typeLabel);
        assertEquals("2명 중 1명이 풍경파예요", TravelTypes.sameTypeText(result));
    }

    @Test
    public void fallsBackToSceneLabelWithoutRhythm() {
        TravelTypes.Result result = TravelTypes.parse(stats("landscape", 8, null, null), new HashMap<>());
        assertEquals("풍경파", result.name);
        assertNull(result.timeText);
        assertNull(result.moveText);
    }

    @Test
    public void tooFewTaggedPhotosIsNotEnough() {
        TravelTypes.Result result = TravelTypes.parse(stats("landscape", 3, "night", "stay"), new HashMap<>());
        assertFalse(result.enough);
        assertEquals("아직 판단하기 일러요", result.name);
        assertTrue(result.tags.isEmpty());
        assertNotNull(result.timeText);   // 리듬은 사진이 적어도 보여 준다
        assertNull(TravelTypes.sameTypeText(result));
    }

    @Test
    public void everyComboHasAName() {
        for (String scene : TravelTypes.SCENES) {
            for (String time : new String[]{"morning", "night"}) {
                for (String move : new String[]{"explore", "stay"}) {
                    assertNotNull(scene + time + move, TravelTypes.combo(scene, time, move));
                }
            }
        }
    }
}
