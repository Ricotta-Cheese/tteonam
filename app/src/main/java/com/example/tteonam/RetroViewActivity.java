package com.example.tteonam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.text.InputType;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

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
import com.example.tteonam.data.StoryBlocks;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.util.TnLog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Map;

// 11 회고록 보기. 표지 · 요약(09 통계와 같은 데이터) · 질문 하나 = 챕터 하나 · 공유.
//   들어오는 곳: 10 회고 질문 완료 · 12 회고록 모음
// AI로 엮은 글(story): 엮기는 서버 composeRetrospectiveStory(여행당 1회), 이후 '글 고치기'로 직접 수정.
// 둘러보기 공개: 그룹 전원이 공유에 동의(10의 마지막 질문)하면 공개할 수 있다(AI 글 기본, 익명 선택).
//   공개본은 스냅숏이라 고친 뒤에는 '공개본 업데이트'로 다시 보낸다. 17 PublicRetroActivity가 공개본을 보여 준다.
// 아직 없는 것: 동행자의 한마디(읽을 데이터 없음).
public class RetroViewActivity extends AuthenticatedActivity {

    public static final String EXTRA_TRIP_ID = "tripId";
    public static final String EXTRA_RETRO_ID = "retroId";

    private RetroRepository repository;
    private TripRepository tripRepository;
    private String tripId;
    private String retroId;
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
    private TextView storyHeading;
    private TextView storyLabel;
    private TextView storyHint;
    private ViewGroup storyBlocks;
    private TextView storyEditButton;
    private TextView storyComposeButton;
    private boolean composing;

    private com.example.tteonam.data.ExploreRepository explore;
    private TextView publicStatus;
    private android.widget.Button publishButton;
    private android.widget.Button publishSecondaryButton;
    private android.widget.Button unpublishButton;
    private boolean publishBusy;
    @Nullable private com.example.tteonam.data.ExploreRepository.Status pubStatus;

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
        explore = new com.example.tteonam.data.ExploreRepository(this);
        publicStatus = findViewById(R.id.public_status);
        publishButton = findViewById(R.id.btn_publish);
        publishSecondaryButton = findViewById(R.id.btn_publish_secondary);
        unpublishButton = findViewById(R.id.btn_unpublish);
        unpublishButton.setOnClickListener(v -> confirmUnpublish());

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
        storyHeading = findViewById(R.id.story_heading);
        storyLabel = findViewById(R.id.story_label);
        storyHint = findViewById(R.id.story_hint);
        storyBlocks = findViewById(R.id.story_blocks);
        storyEditButton = findViewById(R.id.btn_story_edit);
        storyComposeButton = findViewById(R.id.btn_story_compose);
        storyComposeButton.setOnClickListener(v -> confirmCompose());
        storyEditButton.setOnClickListener(v -> showStoryEditor());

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
            loadPublication();
        });
    }

    // ───────────────────────── 둘러보기 공개 ─────────────────────────

    private void loadPublication() {
        if (publishBusy) return;
        explore.loadStatus(tripId).addOnCompleteListener(this, task -> {
            if (isFinishing() || isDestroyed() || publishBusy) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "공개 상태 불러오기 실패", task.getException());
                hidePublishButtons();
                publicStatus.setText(R.string.retro_public_error);
                return;
            }
            pubStatus = task.getResult();
            renderPublication(pubStatus);
        });
    }

    private void hidePublishButtons() {
        publishButton.setVisibility(View.GONE);
        publishSecondaryButton.setVisibility(View.GONE);
        unpublishButton.setVisibility(View.GONE);
    }

    private void showButton(@NonNull android.widget.Button button, int text, @NonNull View.OnClickListener click) {
        button.setText(text);
        button.setOnClickListener(click);
        button.setVisibility(View.VISIBLE);
    }

    private void renderPublication(@NonNull com.example.tteonam.data.ExploreRepository.Status st) {
        hidePublishButtons();
        boolean agreedByMe = Boolean.TRUE.equals(st.myConsent);
        if (st.isPublished() && st.publicationId != null) {
            publicStatus.setText(getString(R.string.retro_public_published, (int) st.likeCount,
                    st.anonymous ? " · 익명" : ""));
            String id = st.publicationId;
            showButton(publishButton, R.string.retro_publish_view, v -> openPublic(id));
            showButton(publishSecondaryButton, R.string.retro_publish_update, v -> showPublishDialog());
            unpublishButton.setVisibility(View.VISIBLE);
        } else if (st.publicationId != null) {
            // 숨김(hidden): 누군가 동의를 거뒀다
            publicStatus.setText(R.string.retro_public_hidden);
            if (!agreedByMe) showButton(publishButton, R.string.retro_consent_agree, v -> changeConsent(true));
            unpublishButton.setVisibility(View.VISIBLE);
        } else if (st.allAgreed) {
            publicStatus.setText(getString(R.string.retro_public_ready, st.memberCount));
            showButton(publishButton, R.string.retro_publish, v -> showPublishDialog());
            showButton(publishSecondaryButton, R.string.retro_consent_withdraw, v -> changeConsent(false));
        } else {
            publicStatus.setText(getString(R.string.retro_public_waiting, st.agreedCount, st.memberCount,
                    getString(agreedByMe ? R.string.retro_public_mine_yes : R.string.retro_public_mine_no)));
            if (agreedByMe) {
                showButton(publishSecondaryButton, R.string.retro_consent_withdraw, v -> changeConsent(false));
            } else {
                showButton(publishButton, R.string.retro_consent_agree, v -> changeConsent(true));
            }
        }
    }

    private void changeConsent(boolean agreed) {
        if (publishBusy) return;
        Runnable apply = () -> {
            publishBusy = true;
            hidePublishButtons();
            explore.setConsent(tripId, agreed).addOnCompleteListener(this, task -> {
                publishBusy = false;
                if (!task.isSuccessful()) {
                    TnLog.w(TnLog.RETRO, "공유 동의 바꾸기 실패", task.getException());
                    Toast.makeText(this, R.string.retro_consent_failed, Toast.LENGTH_SHORT).show();
                }
                loadPublication();
            });
        };
        if (agreed) {
            apply.run();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.retro_withdraw_confirm)
                .setPositiveButton(R.string.retro_consent_withdraw, (d, w) -> apply.run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showPublishDialog() {
        if (publishBusy || detail == null) return;
        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(24 * density);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(pad, Math.round(8 * density), pad, 0);
        android.widget.RadioGroup modes = new android.widget.RadioGroup(this);
        android.widget.RadioButton story = new android.widget.RadioButton(this);
        story.setId(View.generateViewId());
        story.setText(R.string.retro_publish_story);
        story.setEnabled(detail.story != null);
        android.widget.RadioButton chaptersMode = new android.widget.RadioButton(this);
        chaptersMode.setId(View.generateViewId());
        chaptersMode.setText(R.string.retro_publish_chapters);
        modes.addView(story);
        modes.addView(chaptersMode);
        modes.check(detail.story != null ? story.getId() : chaptersMode.getId());   // 기본: AI 글
        box.addView(modes);
        android.widget.CheckBox anonymous = new android.widget.CheckBox(this);
        anonymous.setText(R.string.retro_publish_anonymous);
        anonymous.setChecked(pubStatus != null && pubStatus.anonymous);
        box.addView(anonymous);
        TextView note = new TextView(this);
        note.setText(R.string.retro_publish_note);
        note.setTextSize(12);
        note.setTextColor(getColor(R.color.tn_text_secondary));
        note.setPadding(0, Math.round(8 * density), 0, 0);
        box.addView(note);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.retro_publish_title)
                .setView(box)
                .setPositiveButton(R.string.retro_publish_confirm, (d, w) -> publish(
                        modes.getCheckedRadioButtonId() == story.getId() ? "story" : "chapters",
                        anonymous.isChecked()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void publish(@NonNull String mode, boolean anonymous) {
        publishBusy = true;
        hidePublishButtons();
        publicStatus.setText(R.string.retro_saving);
        explore.publish(tripId, retroId, mode, anonymous).addOnCompleteListener(task -> {
            publishBusy = false;
            if (isFinishing() || isDestroyed()) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "회고록 공개 실패", task.getException());
                Toast.makeText(this, BackendErrors.forPublish(task.getException()), Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, R.string.retro_publish_done, Toast.LENGTH_SHORT).show();
            }
            loadPublication();
        });
    }

    private void confirmUnpublish() {
        if (publishBusy) return;
        new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.retro_unpublish_confirm)
                .setPositiveButton(R.string.retro_unpublish, (d, w) -> {
                    publishBusy = true;
                    hidePublishButtons();
                    explore.unpublish(tripId).addOnCompleteListener(task -> {
                        publishBusy = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (!task.isSuccessful()) {
                            TnLog.w(TnLog.RETRO, "공개 취소 실패", task.getException());
                            Toast.makeText(this, BackendErrors.message(task.getException()),
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(this, R.string.retro_unpublish_done, Toast.LENGTH_SHORT).show();
                        }
                        loadPublication();
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openPublic(@NonNull String publicationId) {
        TnLog.i(TnLog.SCREEN, "RetroViewActivity → PublicRetroActivity");
        Intent intent = new Intent(this, PublicRetroActivity.class);
        intent.putExtra(PublicRetroActivity.EXTRA_PUBLICATION_ID, publicationId);
        startActivity(intent);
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
        for (int i = 0; i < d.content.size() && cover == null; i++) {
            String photoId = d.content.photoId(i);
            if (photoId != null) cover = d.photos.get(photoId);
        }
        if (cover != null) loadInto(coverImage, cover.thumbnailPath);
        else coverImage.setImageDrawable(null);

        renderStory(d);

        chapters.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < d.content.size(); i++) {
            View chapter = inflater.inflate(R.layout.item_retro_chapter, chapters, false);
            ((TextView) chapter.findViewById(R.id.chapter_label))
                    .setText(getString(R.string.retro_chapter_label, i + 1));
            ((TextView) chapter.findViewById(R.id.chapter_question)).setText(d.content.question(i));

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

    // ───────── AI로 엮은 회고록 ─────────

    private void renderStory(@NonNull RetroRepository.RetroDetail d) {
        RetroRepository.RetroStory story = d.story;
        storyBlocks.removeAllViews();
        if (story == null) {
            storyLabel.setText(R.string.retro_story_title);
            storyHeading.setVisibility(View.GONE);
            storyEditButton.setVisibility(View.GONE);
            storyHint.setVisibility(View.VISIBLE);
            storyHint.setText(composing ? R.string.retro_story_composing : R.string.retro_story_empty);
            storyComposeButton.setVisibility(View.VISIBLE);
            storyComposeButton.setEnabled(!composing);
            return;
        }
        storyLabel.setText(story.edited() ? R.string.retro_story_edited : R.string.retro_story_title);
        storyHeading.setVisibility(View.VISIBLE);
        storyHeading.setText(story.title);
        storyEditButton.setVisibility(View.VISIBLE);
        storyHint.setVisibility(View.GONE);
        storyComposeButton.setVisibility(View.GONE);
        float density = getResources().getDisplayMetrics().density;
        for (StoryBlocks.Block block : StoryBlocks.parse(story.body, story.imageIds.size())) {
            if (block.isImage()) {
                RetroRepository.RetroPhoto photo = d.photos.get(story.imageIds.get(block.imageIndex));
                if (photo == null) continue;   // 지웠거나 볼 수 없게 된 사진은 자리만 건너뛴다
                ImageView image = new ImageView(this);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setAdjustViewBounds(false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.round(200 * density));
                lp.topMargin = Math.round(12 * density);
                image.setLayoutParams(lp);
                image.setContentDescription(getString(R.string.retro_story_title));
                storyBlocks.addView(image);
                loadInto(image, photo.thumbnailPath);
            } else {
                TextView text = new TextView(this);
                text.setText(block.text);
                text.setTextColor(getColor(R.color.tn_text));
                text.setTextSize(15);
                text.setLineSpacing(0, 1.4f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = Math.round(12 * density);
                text.setLayoutParams(lp);
                storyBlocks.addView(text);
            }
        }
    }

    private void confirmCompose() {
        if (detail == null || composing) return;
        boolean answered = false;
        for (int i = 0; i < detail.content.size(); i++) {
            if (!detail.content.answer(i).trim().isEmpty()) answered = true;
        }
        if (!answered) {
            Toast.makeText(this, R.string.retro_story_need_answer, Toast.LENGTH_LONG).show();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.retro_story_consent_title)
                .setMessage(R.string.retro_story_consent)
                .setPositiveButton(R.string.retro_story_confirm, (dialog, which) -> compose())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void compose() {
        composing = true;
        if (detail != null) renderStory(detail);
        TnLog.i(TnLog.RETRO, "회고록 글 엮기 요청");
        // 생성은 1분 가까이 걸릴 수 있다. 화면을 잠깐 벗어나도 결과를 놓치지 않게 Activity 범위 리스너를 쓰지 않는다.
        repository.composeStory(tripId, retroId, storyQuestions()).addOnCompleteListener(task -> {
            composing = false;
            if (isFinishing() || isDestroyed()) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "회고록 글 엮기 실패", task.getException());
                Toast.makeText(this, BackendErrors.forComposeStory(task.getException()), Toast.LENGTH_LONG).show();
                load();   // 이미 만들어졌다면(already-exists) 새로 읽어 보여 준다
                return;
            }
            int excluded = task.getResult().excludedPhotoCount;
            if (excluded > 0) {
                Toast.makeText(this, getString(R.string.retro_story_excluded, excluded),
                        Toast.LENGTH_LONG).show();
            }
            load();
        });
    }

    // 글 엮기에 보낼 질문 문구(서버는 회고 문서에 저장된 문구를 먼저 쓴다. 예전 회고용)
    @NonNull
    private String[] storyQuestions() {
        if (detail == null) return new String[0];
        String[] texts = new String[detail.content.size()];
        for (int i = 0; i < texts.length; i++) texts[i] = detail.content.question(i);
        return texts;
    }

    private void showStoryEditor() {
        if (detail == null || detail.story == null) return;
        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(20 * density);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(pad, Math.round(8 * density), pad, 0);

        EditText title = new EditText(this);
        title.setHint(R.string.retro_story_edit_title_hint);
        title.setSingleLine(true);
        title.setText(detail.story.title);
        form.addView(title);

        EditText body = new EditText(this);
        body.setHint(R.string.retro_story_edit_body_hint);
        body.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        body.setMinLines(6);
        body.setMaxLines(14);
        body.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        body.setText(detail.story.body);
        form.addView(body);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.retro_story_edit)
                .setView(form)
                .setPositiveButton(R.string.retro_story_save, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String newTitle = title.getText().toString().trim();
            String newBody = body.getText().toString().trim();
            // 규칙: 제목 1~80자, 본문 1~4000자
            if (newTitle.isEmpty() || newTitle.length() > 80) {
                title.setError("제목은 1~80자로 써 주세요");
                return;
            }
            if (newBody.isEmpty() || newBody.length() > 4000) {
                body.setError("본문은 1~4,000자로 써 주세요");
                return;
            }
            v.setEnabled(false);
            repository.saveStory(tripId, retroId, newTitle, newBody).addOnCompleteListener(this, task -> {
                v.setEnabled(true);
                if (!task.isSuccessful()) {
                    TnLog.w(TnLog.RETRO, "회고록 글 저장 실패", task.getException());
                    Toast.makeText(this, BackendErrors.message(task.getException()), Toast.LENGTH_LONG).show();
                    return;
                }
                Toast.makeText(this, R.string.retro_story_saved, Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                load();
            });
        }));
        dialog.show();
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
        if (detail.story != null) {
            text.append('\n').append(detail.story.title).append("\n\n")
                    .append(StoryBlocks.plainText(detail.story.body)).append('\n');
        } else {
            for (int i = 0; i < detail.content.size(); i++) {
                String answer = detail.content.answer(i).trim();
                if (answer.isEmpty()) continue;
                text.append("\nQ").append(i + 1).append(". ").append(detail.content.question(i))
                        .append('\n').append(answer).append('\n');
            }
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
