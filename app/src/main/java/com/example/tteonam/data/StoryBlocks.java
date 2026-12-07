package com.example.tteonam.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 회고록 글(story.body)을 문단과 사진 자리로 나눈다.
// 빈 줄로 문단을 나누고, "[사진N]"만 있는 문단은 imageIds[N-1] 사진 자리다.
public final class StoryBlocks {
    private static final Pattern IMAGE = Pattern.compile("^\\[사진(\\d{1,2})\\]$");

    public static final class Block {
        @Nullable public final String text;     // 글 문단
        public final int imageIndex;            // 사진 자리(0부터), 글 문단이면 -1

        Block(@Nullable String text, int imageIndex) {
            this.text = text;
            this.imageIndex = imageIndex;
        }

        public boolean isImage() {
            return imageIndex >= 0;
        }
    }

    private StoryBlocks() {}

    @NonNull
    public static List<Block> parse(@Nullable String body, int imageCount) {
        List<Block> blocks = new ArrayList<>();
        if (body == null) return blocks;
        for (String raw : body.replace("\r\n", "\n").split("\n\\s*\n")) {
            String part = raw.trim();
            if (part.isEmpty()) continue;
            Matcher m = IMAGE.matcher(part);
            if (m.matches()) {
                int index = Integer.parseInt(m.group(1)) - 1;
                // 없는 사진 번호는 글로 두지 않고 건너뛴다(사용자가 고치다 남긴 자리).
                if (index >= 0 && index < imageCount) blocks.add(new Block(null, index));
                continue;
            }
            blocks.add(new Block(part, -1));
        }
        return blocks;
    }

    // 공유용 글: 사진 자리 줄을 뺀 본문
    @NonNull
    public static String plainText(@Nullable String body) {
        StringBuilder out = new StringBuilder();
        for (Block block : parse(body, Integer.MAX_VALUE)) {
            if (block.isImage()) continue;
            if (out.length() > 0) out.append("\n\n");
            out.append(block.text);
        }
        return out.toString();
    }
}
