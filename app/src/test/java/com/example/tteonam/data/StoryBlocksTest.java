package com.example.tteonam.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class StoryBlocksTest {

    @Test
    public void splitsParagraphsAndImageSlots() {
        String body = "첫 문단이다.\n\n[사진1]\n\n둘째 문단\n이어지는 줄.\r\n\r\n[사진2]\n\n끝.";
        List<StoryBlocks.Block> blocks = StoryBlocks.parse(body, 2);
        assertEquals(5, blocks.size());
        assertEquals("첫 문단이다.", blocks.get(0).text);
        assertTrue(blocks.get(1).isImage());
        assertEquals(0, blocks.get(1).imageIndex);
        assertEquals("둘째 문단\n이어지는 줄.", blocks.get(2).text);
        assertEquals(1, blocks.get(3).imageIndex);
        assertFalse(blocks.get(4).isImage());
    }

    @Test
    public void unknownImageNumbersAreDroppedAndInlineMarkersStayText() {
        List<StoryBlocks.Block> blocks = StoryBlocks.parse("글 [사진1] 사이\n\n[사진3]\n\n[사진0]", 2);
        assertEquals(1, blocks.size());
        assertEquals("글 [사진1] 사이", blocks.get(0).text);
        assertTrue(StoryBlocks.parse(null, 1).isEmpty());
    }

    @Test
    public void plainTextRemovesImageLines() {
        assertEquals("가\n\n나", StoryBlocks.plainText("가\n\n[사진1]\n\n나"));
    }
}
