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
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.RetroDraft;
import com.example.tteonam.data.RetroFormat;
import com.example.tteonam.data.RetroRepository;
import com.example.tteonam.util.TnLog;

// 12 회고록 모음. 하단 '회고' 탭에서 들어온다.
//   회고 시작하기 → 10 회고 질문 · 회고록 카드 → 11 회고록 보기 · 둘러보기 → 17
public class RetroListActivity extends AuthenticatedActivity {

    private RetroRepository repository;

    private View loading;
    private View content;
    private View errorSection;
    private TextView errorText;
    private View pendingBanner;
    private TextView pendingBody;
    private TextView pendingMore;
    private View startButton;
    private TextView emptyText;
    private ViewGroup cards;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) return;

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_retro_list);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        repository = new RetroRepository(this);
        loading = findViewById(R.id.loading);
        content = findViewById(R.id.content);
        errorSection = findViewById(R.id.error_section);
        errorText = findViewById(R.id.error_text);
        pendingBanner = findViewById(R.id.pending_banner);
        pendingBody = findViewById(R.id.pending_body);
        pendingMore = findViewById(R.id.pending_more);
        startButton = findViewById(R.id.btn_start_retro);
        emptyText = findViewById(R.id.empty_text);
        cards = findViewById(R.id.retro_cards);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_retry).setOnClickListener(v -> load());
        findViewById(R.id.btn_explore).setOnClickListener(v -> {
            TnLog.i(TnLog.SCREEN, "RetroListActivity → ExploreActivity");
            startActivity(new Intent(this, ExploreActivity.class));
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 회고를 만들거나 고친 뒤 돌아오면 목록을 새로 읽는다.
        if (repository != null && !isRedirectingToLogin()) load();
    }

    private void load() {
        if (cards.getChildCount() == 0) showOnly(loading);
        repository.loadHome().addOnCompleteListener(this, task -> {
            if (isFinishing() || isDestroyed()) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "회고 목록 불러오기 실패", task.getException());
                errorText.setText(BackendErrors.message(task.getException()));
                showOnly(errorSection);
                return;
            }
            render(task.getResult());
        });
    }

    private void render(@NonNull RetroRepository.RetroHome home) {
        showOnly(content);

        if (home.pending.isEmpty()) {
            pendingBanner.setVisibility(View.GONE);
        } else {
            RetroRepository.PendingTrip first = home.pending.get(0);
            pendingBanner.setVisibility(View.VISIBLE);
            pendingBody.setText(getString(R.string.retro_banner_body, first.name));
            int more = home.pending.size() - 1;
            pendingMore.setVisibility(more > 0 ? View.VISIBLE : View.GONE);
            pendingMore.setText(getString(R.string.retro_banner_more, more));
            String uid = repository.currentUid();
            boolean hasDraft = uid != null
                    && repository.draftStore(uid).load(first.tripId, null, repository.fixedQuestions()) != null;
            ((TextView) startButton).setText(hasDraft ? R.string.retro_continue : R.string.retro_start);
            startButton.setOnClickListener(v -> openQuestion(first.tripId));
        }

        cards.removeAllViews();
        emptyText.setVisibility(home.retros.isEmpty() && home.pending.isEmpty()
                ? View.VISIBLE : View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (RetroRepository.RetroSummary retro : home.retros) {
            View card = inflater.inflate(R.layout.item_retro_card, cards, false);
            // AI로 엮은 글이 있으면 그 제목을 카드 제목으로 쓴다.
            String cardTitle = retro.storyTitle != null ? retro.storyTitle
                    : retro.title.isEmpty() ? retro.trip.name : retro.title;
            ((TextView) card.findViewById(R.id.card_title)).setText(cardTitle);
            String period = RetroFormat.period(retro.trip.startAt, retro.trip.endAt, retro.trip.timeZone);
            ((TextView) card.findViewById(R.id.card_meta)).setText(
                    getString(R.string.retro_card_meta, period, retro.trip.memberCount));
            ((TextView) card.findViewById(R.id.card_counts)).setText(
                    getString(R.string.retro_card_counts, retro.questionCount, retro.photoCount));
            bindCover(card.findViewById(R.id.card_cover), retro.coverThumbnailPath);
            card.setOnClickListener(v -> openView(retro.tripId, retro.retroId));
            cards.addView(card);
        }
    }

    private void bindCover(@NonNull ImageView view, String path) {
        view.setImageDrawable(null);
        if (path == null) return;
        view.setTag(path);
        Bitmap cached = RetroRepository.cachedThumbnail(path);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        repository.loadThumbnail(path).addOnSuccessListener(this, bitmap -> {
            if (path.equals(view.getTag())) view.setImageBitmap(bitmap);
        });
    }

    private void openQuestion(@NonNull String tripId) {
        TnLog.i(TnLog.SCREEN, "RetroListActivity → RetroQuestionActivity");
        Intent intent = new Intent(this, RetroQuestionActivity.class);
        intent.putExtra(RetroQuestionActivity.EXTRA_TRIP_ID, tripId);
        startActivity(intent);
    }

    private void openView(@NonNull String tripId, @NonNull String retroId) {
        TnLog.i(TnLog.SCREEN, "RetroListActivity → RetroViewActivity");
        Intent intent = new Intent(this, RetroViewActivity.class);
        intent.putExtra(RetroViewActivity.EXTRA_TRIP_ID, tripId);
        intent.putExtra(RetroViewActivity.EXTRA_RETRO_ID, retroId);
        startActivity(intent);
    }

    private void showOnly(@NonNull View target) {
        View[] sections = {loading, content, errorSection};
        for (View section : sections) {
            section.setVisibility(section == target ? View.VISIBLE : View.GONE);
        }
    }
}
