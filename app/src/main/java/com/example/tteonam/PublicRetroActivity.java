package com.example.tteonam;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.ExploreRepository;
import com.example.tteonam.data.RetroRepository;
import com.example.tteonam.util.TnLog;
import com.google.android.material.button.MaterialButton;

// 17 둘러보기 → 공개 회고록 읽기 전용 보기.
//   표지 · 제목 · 작성자(익명 가능) · 국가 · 월 · 기간 · 인원 · 유형 · 글 블록(질문/글/사진)
//   아래 막대: 좋아요(likes/{uid}) · 저장(users/{uid}/bookmarks)
public class PublicRetroActivity extends AuthenticatedActivity {

    public static final String EXTRA_PUBLICATION_ID = "publicationId";

    private ExploreRepository repository;
    private RetroRepository thumbnails;
    private String publicationId;
    @Nullable private ExploreRepository.Post post;
    private boolean liked;
    private boolean bookmarked;
    private long likeCount;
    private boolean busy;

    private MaterialButton likeButton;
    private Button bookmarkButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) return;

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_public_retro);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
        publicationId = getIntent().getStringExtra(EXTRA_PUBLICATION_ID);
        if (publicationId == null) {
            finish();
            return;
        }
        repository = new ExploreRepository(this);
        thumbnails = new RetroRepository(this);
        likeButton = findViewById(R.id.btn_like);
        bookmarkButton = findViewById(R.id.btn_bookmark);
        likeButton.setOnClickListener(v -> toggleLike());
        bookmarkButton.setOnClickListener(v -> toggleBookmark());
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        load();
    }

    private void load() {
        repository.loadPost(publicationId).addOnCompleteListener(this, task -> {
            findViewById(R.id.loading).setVisibility(View.GONE);
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "공개 회고록 불러오기 실패", task.getException());
                TextView error = findViewById(R.id.error_text);
                error.setText(R.string.explore_post_gone);
                error.setVisibility(View.VISIBLE);
                return;
            }
            post = task.getResult();
            likeCount = post.likeCount;
            render(post);
            repository.loadMyReactions(publicationId).addOnSuccessListener(this, mine -> {
                liked = mine[0];
                bookmarked = mine[1];
                renderReactions();
            });
        });
    }

    private void render(@NonNull ExploreRepository.Post p) {
        findViewById(R.id.content).setVisibility(View.VISIBLE);
        findViewById(R.id.reaction_bar).setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.title)).setText(p.title);
        String author = p.authorName.isEmpty() ? getString(R.string.explore_anonymous) : p.authorName;
        ((TextView) findViewById(R.id.meta)).setText(author + " · " + p.metaLine());
        TextView type = findViewById(R.id.type_tag);
        type.setVisibility(p.typeLabel == null ? View.GONE : View.VISIBLE);
        type.setText(p.typeLabel == null ? "" : "#" + p.typeLabel);
        ImageView cover = findViewById(R.id.cover);
        cover.setClipToOutline(true);
        if (p.coverAssetId == null) {
            cover.setVisibility(View.GONE);
        } else {
            loadThumb(cover, ExploreRepository.thumbPath(p.id, p.coverAssetId));
        }

        LinearLayout blocks = findViewById(R.id.blocks);
        blocks.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        boolean skipCover = true;
        for (ExploreRepository.Block block : p.blocks) {
            if ("image".equals(block.type)) {
                // 표지와 같은 첫 사진은 한 번만 보인다.
                if (skipCover && block.value.equals(p.coverAssetId)) {
                    skipCover = false;
                    continue;
                }
                ImageView image = new ImageView(this);
                image.setAdjustViewBounds(true);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setBackgroundResource(R.drawable.bg_card);
                image.setClipToOutline(true);
                image.setMinimumHeight(Math.round(160 * density));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = Math.round(12 * density);
                image.setLayoutParams(lp);
                blocks.addView(image);
                loadImage(image, p.id, block.value);
                continue;
            }
            TextView text = new TextView(this);
            text.setText(block.value);
            boolean question = "question".equals(block.type);
            text.setTextSize(question ? 16 : 15);
            text.setTextColor(getColor(question ? R.color.tn_primary : R.color.tn_text));
            if (question) text.setTypeface(null, android.graphics.Typeface.BOLD);
            text.setLineSpacing(4 * density, 1f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round((question ? 20 : 12) * density);
            text.setLayoutParams(lp);
            blocks.addView(text);
        }
        renderReactions();
    }

    private void renderReactions() {
        likeButton.setIconResource(liked ? R.drawable.ic_favorite : R.drawable.ic_favorite_border);
        likeButton.setText(String.valueOf(likeCount));
        bookmarkButton.setText(bookmarked ? R.string.explore_bookmarked : R.string.explore_bookmark);
    }

    private void toggleLike() {
        if (busy || post == null) return;
        boolean next = !liked;
        busy = true;
        liked = next;
        likeCount = Math.max(0, likeCount + (next ? 1 : -1));
        renderReactions();
        repository.setLiked(publicationId, next).addOnCompleteListener(this, task -> {
            busy = false;
            if (task.isSuccessful()) return;
            TnLog.w(TnLog.RETRO, "좋아요 바꾸기 실패", task.getException());
            liked = !next;
            likeCount = Math.max(0, likeCount + (next ? -1 : 1));
            renderReactions();
            Toast.makeText(this, BackendErrors.message(task.getException()), Toast.LENGTH_SHORT).show();
        });
    }

    private void toggleBookmark() {
        if (busy || post == null) return;
        boolean next = !bookmarked;
        busy = true;
        bookmarked = next;
        renderReactions();
        repository.setBookmarked(publicationId, next).addOnCompleteListener(this, task -> {
            busy = false;
            if (task.isSuccessful()) {
                Toast.makeText(this, next ? R.string.explore_bookmark_added : R.string.explore_bookmark_removed,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            TnLog.w(TnLog.RETRO, "저장 바꾸기 실패", task.getException());
            bookmarked = !next;
            renderReactions();
            Toast.makeText(this, BackendErrors.message(task.getException()), Toast.LENGTH_SHORT).show();
        });
    }

    private void loadThumb(@NonNull ImageView view, @NonNull String path) {
        Bitmap cached = RetroRepository.cachedThumbnail(path);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        thumbnails.loadThumbnail(path).addOnSuccessListener(this, view::setImageBitmap)
                .addOnFailureListener(this, e -> TnLog.d(TnLog.RETRO, "공개 썸네일 읽기 실패", e));
    }

    // 썸네일을 먼저 보이고 큰 사진으로 바꾼다.
    private void loadImage(@NonNull ImageView view, @NonNull String pubId, @NonNull String assetId) {
        String full = ExploreRepository.imagePath(pubId, assetId);
        Bitmap cached = ExploreRepository.cachedImage(full);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        loadThumb(view, ExploreRepository.thumbPath(pubId, assetId));
        repository.loadImage(full).addOnSuccessListener(this, view::setImageBitmap)
                .addOnFailureListener(this, e -> TnLog.d(TnLog.RETRO, "공개 사진 읽기 실패", e));
    }
}
