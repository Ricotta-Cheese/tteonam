package com.example.tteonam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.ExploreRepository;
import com.example.tteonam.data.RetroRepository;
import com.example.tteonam.util.TnLog;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.firebase.firestore.DocumentSnapshot;

import java.util.ArrayList;
import java.util.List;

// 17 둘러보기: 다른 여행자가 공개한 회고록.
//   탭: 인기(좋아요 순) · 최신 · 저장함, 국가 필터(저장함에서는 숨김), 20개씩 이어 받기
//   카드 → PublicRetroActivity (좋아요 · 저장)
// 공개는 11 회고록 보기에서 한다(그룹 전원 동의 필요). 계약: docs/plan-17-explore.md
public class ExploreActivity extends AuthenticatedActivity {

    private static final String TAB_POPULAR = "popular";
    private static final String TAB_LATEST = "latest";
    private static final String TAB_SAVED = "saved";
    // 국가 필터(코드 null = 전체). 나머지 나라는 '전체'에서 본다.
    private static final String[] COUNTRIES = {null, "KR", "JP", "US", "CN", "TW", "VN", "TH", "FR", "ZZ"};

    private ExploreRepository repository;
    private RetroRepository thumbnails;
    private final List<ExploreRepository.Post> posts = new ArrayList<>();
    private final FeedAdapter adapter = new FeedAdapter();
    private String tab = TAB_POPULAR;
    @Nullable private String country;
    @Nullable private DocumentSnapshot lastDoc;
    private boolean loadingMore;
    private boolean endReached;
    private int generation;   // 탭·필터가 바뀌면 늦게 온 예전 결과를 버린다

    private View loading;
    private TextView emptyText;
    private View countryScroll;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) return;

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_explore);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
        repository = new ExploreRepository(this);
        thumbnails = new RetroRepository(this);
        loading = findViewById(R.id.loading);
        emptyText = findViewById(R.id.empty_text);
        countryScroll = findViewById(R.id.country_scroll);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());

        ChipGroup tabs = findViewById(R.id.tabs);
        addChip(tabs, getString(R.string.explore_tab_popular), TAB_POPULAR, true);
        addChip(tabs, getString(R.string.explore_tab_latest), TAB_LATEST, false);
        addChip(tabs, getString(R.string.explore_tab_saved), TAB_SAVED, false);
        tabs.setOnCheckedStateChangeListener((group, ids) -> {
            if (ids.isEmpty()) return;
            tab = (String) group.findViewById(ids.get(0)).getTag();
            countryScroll.setVisibility(TAB_SAVED.equals(tab) ? View.GONE : View.VISIBLE);
            reload();
        });
        ChipGroup countries = findViewById(R.id.countries);
        for (String code : COUNTRIES) {
            addChip(countries, code == null ? getString(R.string.explore_country_all)
                    : ExploreRepository.countryName(code), code, code == null);
        }
        countries.setOnCheckedStateChangeListener((group, ids) -> {
            if (ids.isEmpty()) return;
            country = (String) group.findViewById(ids.get(0)).getTag();
            reload();
        });

        RecyclerView feed = findViewById(R.id.feed);
        GridLayoutManager layout = new GridLayoutManager(this, 2);
        feed.setLayoutManager(layout);
        feed.setAdapter(adapter);
        feed.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                if (dy > 0 && layout.findLastVisibleItemPosition() >= posts.size() - 4) loadMore();
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 상세에서 좋아요·저장을 바꾸고 돌아오면 새로 읽는다.
        if (repository != null && !isRedirectingToLogin()) reload();
    }

    private void addChip(@NonNull ChipGroup group, @NonNull String label, @Nullable String tag, boolean checked) {
        Chip chip = new Chip(this);
        chip.setId(View.generateViewId());
        chip.setText(label);
        chip.setTag(tag);
        chip.setCheckable(true);
        chip.setCheckedIconVisible(false);
        group.addView(chip);
        if (checked) group.check(chip.getId());
    }

    private void reload() {
        generation++;
        posts.clear();
        adapter.notifyDataSetChanged();
        lastDoc = null;
        endReached = false;
        loadingMore = false;
        emptyText.setVisibility(View.GONE);
        loading.setVisibility(View.VISIBLE);
        if (TAB_SAVED.equals(tab)) {
            int gen = generation;
            repository.loadBookmarks().addOnCompleteListener(this, task -> {
                if (gen != generation) return;
                loading.setVisibility(View.GONE);
                endReached = true;
                if (!task.isSuccessful()) {
                    showEmpty(BackendErrors.message(task.getException()));
                    return;
                }
                posts.addAll(task.getResult());
                adapter.notifyDataSetChanged();
                if (posts.isEmpty()) showEmpty(getString(R.string.explore_empty_saved));
            });
            return;
        }
        loadMore();
    }

    private void loadMore() {
        if (loadingMore || endReached || TAB_SAVED.equals(tab)) return;
        loadingMore = true;
        int gen = generation;
        repository.loadFeed(tab, country, lastDoc).addOnCompleteListener(this, task -> {
            if (gen != generation) return;
            loadingMore = false;
            loading.setVisibility(View.GONE);
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "둘러보기 불러오기 실패", task.getException());
                endReached = true;
                if (posts.isEmpty()) showEmpty(BackendErrors.message(task.getException()));
                return;
            }
            ExploreRepository.Page page = task.getResult();
            int start = posts.size();
            posts.addAll(page.posts);
            adapter.notifyItemRangeInserted(start, page.posts.size());
            lastDoc = page.last;
            if (page.posts.size() < ExploreRepository.PAGE_SIZE) endReached = true;
            if (posts.isEmpty()) showEmpty(getString(R.string.explore_empty));
        });
    }

    private void showEmpty(@NonNull String message) {
        emptyText.setText(message);
        emptyText.setVisibility(View.VISIBLE);
    }

    private void open(@NonNull ExploreRepository.Post post) {
        TnLog.i(TnLog.SCREEN, "ExploreActivity → PublicRetroActivity");
        Intent intent = new Intent(this, PublicRetroActivity.class);
        intent.putExtra(PublicRetroActivity.EXTRA_PUBLICATION_ID, post.id);
        startActivity(intent);
    }

    private final class FeedAdapter extends RecyclerView.Adapter<FeedAdapter.Holder> {
        final class Holder extends RecyclerView.ViewHolder {
            final ImageView cover;
            final TextView title;
            final TextView meta;
            final TextView type;
            final TextView footer;

            Holder(@NonNull View view) {
                super(view);
                cover = view.findViewById(R.id.cover);
                title = view.findViewById(R.id.title);
                meta = view.findViewById(R.id.meta);
                type = view.findViewById(R.id.type_tag);
                footer = view.findViewById(R.id.footer);
                view.setClipToOutline(true);
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_explore_card, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            ExploreRepository.Post post = posts.get(position);
            h.title.setText(post.title);
            h.meta.setText(post.metaLine());
            h.type.setVisibility(post.typeLabel == null ? View.GONE : View.VISIBLE);
            h.type.setText(post.typeLabel == null ? "" : "#" + post.typeLabel);
            String author = post.authorName.isEmpty() ? getString(R.string.explore_anonymous) : post.authorName;
            h.footer.setText(author + "  ·  ♥ " + post.likeCount);
            h.itemView.setOnClickListener(v -> open(post));
            String path = post.coverThumbPath();
            h.cover.setTag(path);
            h.cover.setImageDrawable(null);
            if (path == null) {
                h.cover.setScaleType(ImageView.ScaleType.CENTER);
                h.cover.setImageResource(R.drawable.ic_photo_empty);
                return;
            }
            h.cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Bitmap cached = RetroRepository.cachedThumbnail(path);
            if (cached != null) {
                h.cover.setImageBitmap(cached);
                return;
            }
            thumbnails.loadThumbnail(path).addOnSuccessListener(ExploreActivity.this, bitmap -> {
                if (path.equals(h.cover.getTag())) h.cover.setImageBitmap(bitmap);
            });
        }

        @Override
        public int getItemCount() {
            return posts.size();
        }
    }
}
