package com.example.tteonam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.TextUtils;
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

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.RetroDraft;
import com.example.tteonam.data.RetroFormat;
import com.example.tteonam.data.RetroRepository;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.util.TnLog;

import java.util.Map;

// 11 회고록 보기. 표지 · 요약(09 통계와 같은 데이터) · 질문 하나 = 챕터 하나 · 공유.
//   들어오는 곳: 10 회고 질문 완료 · 12 회고록 모음
// 아직 없는 것: 공개 회고 발행(서버 API 없음 → 스위치 비활성), 동행자의 한마디(읽을 데이터 없음),
//            17 둘러보기에서 들어오는 읽기 전용 보기(publicRetrospectives 연결 필요).
public class RetroViewActivity extends AuthenticatedActivity {

    public static final String EXTRA_TRIP_ID = "tripId";
    public static final String EXTRA_RETRO_ID = "retroId";

    private RetroRepository repository;
    private TripRepository tripRepository;
    private String tripId;
    private String retroId;
    private String[] questions;
    @Nullable private RetroRepository.RetroDetail detail;

    private View loading;
    private View content;
    private View errorSection;
    private TextView errorText;
    private View editButton;
    private ImageView coverImage;
    private TextView coverTitle;
    private TextView coverPeriod;
    private TextView coverWith;
    private TextView statPhotos;
    private TextView statPlaces;
    private TextView statDays;
    private ViewGroup chapters;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) return;

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_retro_view);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        tripId = getIntent().getStringExtra(EXTRA_TRIP_ID);
        retroId = getIntent().getStringExtra(EXTRA_RETRO_ID);
        if (tripId == null || retroId == null) {
            finish();
            return;
        }
        repository = new RetroRepository(this);
        tripRepository = new TripRepository(this);
        questions = getResources().getStringArray(R.array.retro_questions);

        loading = findViewById(R.id.loading);
        content = findViewById(R.id.content);
        errorSection = findViewById(R.id.error_section);
        errorText = findViewById(R.id.error_text);
        editButton = findViewById(R.id.btn_edit);
        coverImage = findViewById(R.id.cover_image);
        coverTitle = findViewById(R.id.cover_title);
        coverPeriod = findViewById(R.id.cover_period);
        coverWith = findViewById(R.id.cover_with);
        statPhotos = findViewById(R.id.stat_photos);
        statPlaces = findViewById(R.id.stat_places);
        statDays = findViewById(R.id.stat_days);
        chapters = findViewById(R.id.chapters);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_retry).setOnClickListener(v -> load());
        findViewById(R.id.btn_share).setOnClickListener(v -> share());
        editButton.setOnClickListener(v -> openEdit());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 수정하고 돌아오면 새로 읽는다.
        if (repository != null && !isRedirectingToLogin()) load();
    }

    private void load() {
        if (detail == null) showOnly(loading);
        repository.loadDetail(tripId, retroId).addOnCompleteListener(this, task -> {
            if (isFinishing() || isDestroyed()) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "회고록 불러오기 실패", task.getException());
                errorText.setText(BackendErrors.message(task.getException()));
                showOnly(errorSection);
                return;
            }
            detail = task.getResult();
            render(detail);
            loadStats();
        });
    }

    private void render(@NonNull RetroRepository.RetroDetail d) {
        showOnly(content);
        editButton.setVisibility(View.VISIBLE);

        coverTitle.setText(d.title.isEmpty() ? d.trip.name : d.title);
        coverPeriod.setText(RetroFormat.period(d.trip.startAt, d.trip.endAt, d.trip.timeZone));
        if (d.memberNames.isEmpty()) {
            coverWith.setVisibility(View.GONE);
        } else {
            coverWith.setVisibility(View.VISIBLE);
            coverWith.setText(getString(R.string.retro_with, TextUtils.join(", ", d.memberNames)));
        }
        int days = RetroFormat.days(d.trip.startAt, d.trip.endAt, d.trip.timeZone);
        statDays.setText(days > 0 ? days + "일" : "-");

        // 표지 = 첫 번째로 볼 수 있는 챕터 사진
        RetroRepository.RetroPhoto cover = null;
        for (int i = 0; i < RetroDraft.QUESTION_COUNT && cover == null; i++) {
            String photoId = d.content.photoId(i);
            if (photoId != null) cover = d.photos.get(photoId);
        }
        if (cover != null) loadInto(coverImage, cover.thumbnailPath);
        else coverImage.setImageDrawable(null);

        chapters.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < RetroDraft.QUESTION_COUNT; i++) {
            View chapter = inflater.inflate(R.layout.item_retro_chapter, chapters, false);
            ((TextView) chapter.findViewById(R.id.chapter_label))
                    .setText(getString(R.string.retro_chapter_label, i + 1));
            ((TextView) chapter.findViewById(R.id.chapter_question)).setText(questions[i]);

            TextView answer = chapter.findViewById(R.id.chapter_answer);
            String text = d.content.answer(i).trim();
            answer.setText(text.isEmpty() ? getString(R.string.retro_no_answer) : text);
            answer.setTextColor(getColor(text.isEmpty() ? R.color.tn_text_hint : R.color.tn_text));

            String photoId = d.content.photoId(i);
            RetroRepository.RetroPhoto photo = photoId == null ? null : d.photos.get(photoId);
            ImageView image = chapter.findViewById(R.id.chapter_photo);
            chapter.findViewById(R.id.chapter_photo_missing)
                    .setVisibility(photo == null ? View.VISIBLE : View.GONE);
            if (photo != null) loadInto(image, photo.thumbnailPath);
            chapters.addView(chapter);
        }
    }

    // 요약은 09 여행 통계와 같은 서버 값(refreshTripStats)을 쓴다. 실패해도 회고 본문은 보여 준다.
    private void loadStats() {
        tripRepository.refreshTripStats(tripId).addOnCompleteListener(this, task -> {
            if (isFinishing() || isDestroyed()) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "회고 요약 통계 실패", task.getException());
                return;
            }
            Map<String, Object> stats = task.getResult();
            statPhotos.setText(count(stats.get("photoCount"), "장"));
            statPlaces.setText(count(stats.get("placeCount"), "곳"));
        });
    }

    @NonNull
    private static String count(@Nullable Object value, @NonNull String unit) {
        return value instanceof Number ? ((Number) value).intValue() + unit : "-";
    }

    // 글만 공유한다. 사진은 토큰 URL을 만들 수 없고(보안 규칙), 공개 복사본 기능도 아직 없다.
    private void share() {
        if (detail == null) return;
        StringBuilder text = new StringBuilder();
        text.append(detail.title.isEmpty() ? detail.trip.name : detail.title).append('\n');
        String period = RetroFormat.period(detail.trip.startAt, detail.trip.endAt, detail.trip.timeZone);
        if (!period.isEmpty()) text.append(period).append('\n');
        if (!detail.memberNames.isEmpty()) {
            text.append(getString(R.string.retro_with, TextUtils.join(", ", detail.memberNames)))
                    .append('\n');
        }
        for (int i = 0; i < RetroDraft.QUESTION_COUNT; i++) {
            String answer = detail.content.answer(i).trim();
            if (answer.isEmpty()) continue;
            text.append("\nQ").append(i + 1).append(". ").append(questions[i])
                    .append('\n').append(answer).append('\n');
        }
        text.append("\n— 떠남에서 만든 회고록");

        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, detail.title);
        send.putExtra(Intent.EXTRA_TEXT, text.toString());
        TnLog.i(TnLog.RETRO, "회고록 공유");
        startActivity(Intent.createChooser(send, getString(R.string.retro_share_chooser)));
    }

    private void openEdit() {
        TnLog.i(TnLog.SCREEN, "RetroViewActivity → RetroQuestionActivity(수정)");
        Intent intent = new Intent(this, RetroQuestionActivity.class);
        intent.putExtra(RetroQuestionActivity.EXTRA_TRIP_ID, tripId);
        intent.putExtra(RetroQuestionActivity.EXTRA_RETRO_ID, retroId);
        startActivity(intent);
    }

    private void loadInto(@NonNull ImageView view, @NonNull String path) {
        view.setTag(path);
        Bitmap cached = RetroRepository.cachedThumbnail(path);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(null);
        repository.loadThumbnail(path)
                .addOnSuccessListener(this, bitmap -> {
                    if (path.equals(view.getTag())) view.setImageBitmap(bitmap);
                })
                .addOnFailureListener(this, e -> TnLog.d(TnLog.RETRO, "썸네일 읽기 실패", e));
    }

    private void showOnly(@NonNull View target) {
        View[] sections = {loading, content, errorSection};
        for (View section : sections) {
            section.setVisibility(section == target ? View.VISIBLE : View.GONE);
        }
    }
}
