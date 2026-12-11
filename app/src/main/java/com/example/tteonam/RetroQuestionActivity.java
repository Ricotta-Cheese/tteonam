package com.example.tteonam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.RetroDraft;
import com.example.tteonam.data.RetroDraftStore;
import com.example.tteonam.data.RetroRepository;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Task;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 10 회고 질문. 질문(AI 질문 3~8개 또는 기본 질문 5개)을 하나씩 보여 주고, 질문마다 사진 1장과 답변(최대 300자)을 받는다.
//   새 회고를 시작하면 'AI 질문 만들기'와 '기본 질문 쓰기' 중 고른다. AI 질문은 한 번만 만들어 초안에 보관한다
//   (generateRetrospectiveQuestions는 실패해도 하루 사용 횟수에 포함되므로 다시 부르지 않는다).
//   들어오는 곳: 12 회고록 모음의 '회고 시작하기' (EXTRA_TRIP_ID)
//              11 회고록 보기의 '수정' (EXTRA_TRIP_ID + EXTRA_RETRO_ID)
//   마지막 질문에서 '회고록 만들기' → 저장 → 11 회고록 보기
// 작성 중인 내용은 바뀔 때마다 기기에 저장해 화면 회전·앱 종료 뒤에도 이어서 쓴다.
public class RetroQuestionActivity extends AuthenticatedActivity {

    public static final String EXTRA_TRIP_ID = "tripId";
    public static final String EXTRA_RETRO_ID = "retroId";

    private RetroRepository repository;
    private com.example.tteonam.data.ExploreRepository explore;
    private View photoFrame;
    private View answerLayout;
    private RetroDraftStore draftStore;
    private String tripId;
    @Nullable private String editRetroId;

    private String[] fixedQuestions;
    private RetroDraft draft;
    private boolean askingSource;   // 질문 고르기 대화상자가 떠 있는지
    private String tripName = "";
    private final List<RetroRepository.RetroPhoto> photos = new ArrayList<>();
    private final Map<String, RetroRepository.RetroPhoto> photoById = new HashMap<>();
    private boolean saving;
    private boolean binding;   // 화면에 값을 채우는 중에는 입력 감시를 무시한다

    // AI 질문 생성은 화면 회전·재진입에도 한 번만 진행한다.
    @Nullable private static Task<List<RetroRepository.AiQuestion>> generating;
    @Nullable private static String generatingTripId;

    private View loading;
    private TextView loadingText;
    private TextView optionsLabel;
    private ViewGroup optionsBox;
    private View content;
    private View navBar;
    private View errorSection;
    private TextView errorText;
    private View retryButton;
    private TextView tripNameText;
    private TextView progressText;
    private LinearProgressIndicator progressBar;
    private TextView questionLabel;
    private TextView questionText;
    private ImageView photoPreview;
    private View photoHint;
    private View changePhotoButton;
    private TextInputEditText answerInput;
    private Button prevButton;
    private Button nextButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) return;

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_retro_question);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        tripId = getIntent().getStringExtra(EXTRA_TRIP_ID);
        editRetroId = getIntent().getStringExtra(EXTRA_RETRO_ID);
        repository = new RetroRepository(this);
        explore = new com.example.tteonam.data.ExploreRepository(this);
        String uid = repository.currentUid();
        if (tripId == null || uid == null) {
            finish();
            return;
        }
        draftStore = repository.draftStore(uid);
        fixedQuestions = repository.fixedQuestions();

        bindViews();
        load();
    }

    private void bindViews() {
        loading = findViewById(R.id.loading);
        photoFrame = findViewById(R.id.photo_frame);
        answerLayout = findViewById(R.id.answer_layout);
        loadingText = findViewById(R.id.loading_text);
        optionsLabel = findViewById(R.id.options_label);
        optionsBox = findViewById(R.id.answer_options);
        content = findViewById(R.id.content);
        navBar = findViewById(R.id.nav_bar);
        errorSection = findViewById(R.id.error_section);
        errorText = findViewById(R.id.error_text);
        retryButton = findViewById(R.id.btn_retry);
        tripNameText = findViewById(R.id.trip_name);
        progressText = findViewById(R.id.progress_text);
        progressBar = findViewById(R.id.progress_bar);
        questionLabel = findViewById(R.id.question_label);
        questionText = findViewById(R.id.question_text);
        photoPreview = findViewById(R.id.photo_preview);
        photoHint = findViewById(R.id.photo_hint);
        changePhotoButton = findViewById(R.id.btn_change_photo);
        answerInput = findViewById(R.id.answer_input);
        prevButton = findViewById(R.id.btn_prev);
        nextButton = findViewById(R.id.btn_next);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        retryButton.setOnClickListener(v -> load());
        findViewById(R.id.photo_frame).setOnClickListener(v -> showPhotoPicker());
        changePhotoButton.setOnClickListener(v -> showPhotoPicker());
        prevButton.setOnClickListener(v -> move(-1));
        nextButton.setOnClickListener(v -> {
            if (draft == null || saving) return;
            if (draft.currentIndex == draft.size()) submit();
            else move(1);
        });
        answerInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (binding || draft == null || draft.currentIndex >= draft.size()) return;
                draft.setAnswer(draft.currentIndex, s.toString());
                persist();
            }
        });
    }

    private void load() {
        loadingText.setVisibility(View.GONE);
        showState(loading);
        // Activity 범위 리스너는 onStop에서 떨어져 백그라운드에서 끝난 결과를 놓치므로 쓰지 않는다.
        repository.loadWritingContext(tripId, editRetroId).addOnCompleteListener(task -> {
            if (isFinishing() || isDestroyed()) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "회고 작성 준비 실패", task.getException());
                showError(BackendErrors.message(task.getException()), true);
                return;
            }
            RetroRepository.WritingContext context = task.getResult();
            // 개인 회고록은 여행마다 한 편이다. 이미 있으면 새로 만들지 않고 그 회고록을 연다.
            if (editRetroId == null && context.existingRetroId != null) {
                Toast.makeText(this, R.string.retro_already_exists, Toast.LENGTH_SHORT).show();
                Intent intent = new Intent(this, RetroViewActivity.class);
                intent.putExtra(RetroViewActivity.EXTRA_TRIP_ID, tripId);
                intent.putExtra(RetroViewActivity.EXTRA_RETRO_ID, context.existingRetroId);
                startActivity(intent);
                finish();
                return;
            }
            tripName = context.trip.name;
            tripNameText.setText(tripName.isEmpty() ? getString(R.string.title_retro_question) : tripName);
            photos.clear();
            photoById.clear();
            photos.addAll(context.photos);
            for (RetroRepository.RetroPhoto photo : photos) photoById.put(photo.photoId, photo);

            if (photos.isEmpty() && editRetroId == null) {
                showError(getString(R.string.retro_no_photos), false);
                return;
            }
            draft = chooseDraft(context.serverDraft);
            if (draft == null) {
                // 새 회고: AI 질문을 만드는 중이면 그 결과를 기다리고, 아니면 질문 방식을 고른다.
                if (generating != null && tripId.equals(generatingTripId)) awaitQuestions(generating);
                else askQuestionSource();
                return;
            }
            showContent();
        });
    }

    private void showContent() {
        if (editRetroId == null) dropUnavailablePhotos();
        // 마지막 질문(공유 동의)은 이미 답했으면 그 값으로 채운다.
        if (draft.shareConsent == null) {
            RetroDraft current = draft;
            explore.loadMyConsent(tripId).addOnSuccessListener(this, agreed -> {
                if (agreed == null || draft != current || current.shareConsent != null) return;
                current.shareConsent = agreed;
                persist();
                if (current.currentIndex == current.size()) renderQuestion();
            });
        }
        showState(content);
        renderQuestion();
    }

    // ───────────────────────── 질문 고르기 (새 회고) ─────────────────────────

    private void askQuestionSource() {
        if (askingSource) return;
        askingSource = true;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.retro_source_title)
                .setMessage(R.string.retro_source_message)
                .setPositiveButton(R.string.retro_source_ai, (d, w) -> startGenerating())
                .setNegativeButton(R.string.retro_source_fixed, (d, w) -> useFixedQuestions(null))
                .setOnCancelListener(d -> finish())
                .setOnDismissListener(d -> askingSource = false)
                .show();
    }

    private void startGenerating() {
        TnLog.i(TnLog.RETRO, "AI 질문 만들기 요청");
        if (generating == null || !tripId.equals(generatingTripId)) {
            generatingTripId = tripId;
            generating = repository.generateQuestions(tripId);
        }
        awaitQuestions(generating);
    }

    // 결과는 이 화면이 사라져도 초안으로 남긴다(다시 열면 그 초안으로 이어 쓴다).
    private void awaitQuestions(@NonNull Task<List<RetroRepository.AiQuestion>> task) {
        loadingText.setText(R.string.retro_generating);
        loadingText.setVisibility(View.VISIBLE);
        showState(loading);
        RetroDraftStore store = draftStore;
        String trip = tripId;
        String retroId = newRetroId();
        Map<String, RetroRepository.RetroPhoto> mine = new HashMap<>(photoById);
        task.addOnCompleteListener(done -> {
            if (generating == task) {
                generating = null;
                generatingTripId = null;
            }
            RetroDraft built = null;
            String reason = null;
            if (done.isSuccessful()) {
                built = buildAiDraft(retroId, done.getResult(), mine);
                if (built == null) reason = getString(R.string.retro_ai_too_few);
            } else {
                TnLog.w(TnLog.RETRO, "AI 질문 만들기 실패", done.getException());
                reason = BackendErrors.forQuestions(done.getException());
            }
            if (built != null && store.load(trip, null, fixedQuestions) == null) {
                store.save(trip, null, built);
            }
            if (isFinishing() || isDestroyed()) return;
            if (built == null) {
                useFixedQuestions(reason);
                return;
            }
            RetroDraft saved = store.load(trip, null, fixedQuestions);
            draft = saved != null ? saved : built;
            showContent();
        });
    }

    // AI 질문(최대 RetroDraft.MAX_QUESTIONS개)으로 초안을 만든다. 3개보다 적으면 null(기본 질문으로 대신한다).
    // 질문마다 AI가 고른 사진 중 내가 고를 수 있는 첫 사진을 미리 넣어 둔다.
    @Nullable
    public static RetroDraft buildAiDraft(@NonNull String retroId, @NonNull List<RetroRepository.AiQuestion> list,
                                   @NonNull Map<String, RetroRepository.RetroPhoto> selectable) {
        int n = Math.min(RetroDraft.MAX_QUESTIONS, list.size());
        if (n < RetroDraft.MIN_QUESTIONS) return null;
        String[] texts = new String[n];
        for (int i = 0; i < n; i++) texts[i] = list.get(i).question;
        RetroDraft built = new RetroDraft(retroId, false, texts);
        built.aiQuestions = true;
        for (int i = 0; i < n; i++) {
            RetroRepository.AiQuestion q = list.get(i);
            built.setOptions(i, q.options);
            for (String photoId : q.photoIds) {
                if (selectable.containsKey(photoId)) {
                    built.setPhotoId(i, photoId);
                    break;
                }
            }
        }
        return built;
    }

    private void useFixedQuestions(@Nullable String reason) {
        if (reason != null) {
            Toast.makeText(this, getString(R.string.retro_generate_fallback, reason), Toast.LENGTH_LONG).show();
        }
        draft = new RetroDraft(newRetroId(), false, fixedQuestions);
        persist();
        showContent();
    }

    // 새 회고의 문서 ID는 내 uid로 고정해 여행마다 한 편만 생기게 한다.
    @NonNull
    private String newRetroId() {
        String uid = repository.currentUid();
        return uid != null ? uid : RetroDraft.newRetroId();
    }

    // 기기에 이어 쓰던 초안이 있으면 그것을, 수정이면 서버 내용을 쓴다.
    // 새 회고인데 초안이 없으면 null: 질문 방식을 먼저 고른다(고르기 전에는 초안을 저장하지 않는다).
    @Nullable
    private RetroDraft chooseDraft(@Nullable RetroDraft serverDraft) {
        RetroDraft local = draftStore.load(tripId, editRetroId, fixedQuestions);
        if (editRetroId != null) {
            if (local != null && editRetroId.equals(local.retroId)) return local;
            if (serverDraft != null) return serverDraft;
            return new RetroDraft(editRetroId, true, fixedQuestions);
        }
        return local;
    }

    // 새 회고를 이어 쓸 때, 그사이 삭제되거나 나만 보기로 바뀐 사진은 규칙이 저장을 거부하므로 선택을 푼다.
    // (수정 모드에서는 이미 저장된 사진 ID를 그대로 두면 규칙이 다시 검사하지 않아 그대로 둔다.)
    private void dropUnavailablePhotos() {
        boolean changed = false;
        for (int i = 0; i < draft.size(); i++) {
            String photoId = draft.photoId(i);
            if (photoId != null && !photoById.containsKey(photoId)) {
                draft.setPhotoId(i, null);
                changed = true;
            }
        }
        if (changed) {
            persist();
            Toast.makeText(this, R.string.retro_photo_reset, Toast.LENGTH_LONG).show();
        }
    }

    private void renderQuestion() {
        int index = draft.currentIndex;
        // 질문 N개 + 마지막 공유 동의 1개
        progressText.setText(getString(R.string.retro_progress, index + 1, draft.size() + 1));
        progressBar.setMax(draft.size() + 1);
        progressBar.setProgressCompat(index + 1, true);
        if (index == draft.size()) {
            renderConsent();
            return;
        }
        photoFrame.setVisibility(View.VISIBLE);
        answerLayout.setVisibility(View.VISIBLE);
        binding = true;
        questionLabel.setText(draft.aiQuestions ? "Q" + (index + 1) + " · AI 질문" : "Q" + (index + 1));
        questionText.setText(draft.question(index));
        answerInput.setText(draft.answer(index));
        answerInput.setSelection(answerInput.length());
        binding = false;
        renderOptions(index);

        bindSelectedPhoto();
        prevButton.setEnabled(index > 0 && !saving);
        nextButton.setEnabled(!saving);
        nextButton.setText(saving ? R.string.retro_saving : R.string.retro_next);
    }

    // 마지막 질문: 둘러보기 공유 동의. 고르는 즉시 서버(publishConsents)에 저장한다.
    // 그룹 전원이 동의해야 누구든 공개할 수 있고, 동의를 거두면 이미 공개한 글도 숨겨진다.
    private void renderConsent() {
        photoFrame.setVisibility(View.GONE);
        changePhotoButton.setVisibility(View.GONE);
        answerLayout.setVisibility(View.GONE);
        questionLabel.setText(R.string.retro_consent_label);
        questionText.setText(R.string.retro_consent_question);
        optionsLabel.setText(R.string.retro_consent_note);
        optionsLabel.setVisibility(View.VISIBLE);
        optionsBox.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        for (boolean value : new boolean[]{true, false}) {
            boolean selected = draft.shareConsent != null && draft.shareConsent == value;
            TextView chip = new TextView(this);
            String label = getString(value ? R.string.retro_consent_yes : R.string.retro_consent_no);
            chip.setText(selected ? "✓  " + label : label);
            chip.setTextSize(15);
            chip.setTextColor(getColor(selected ? R.color.tn_primary : R.color.tn_text));
            chip.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            chip.setBackgroundResource(R.drawable.bg_chip);
            int h = Math.round(16 * density), v = Math.round(14 * density);
            chip.setPadding(h, v, h, v);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(10 * density);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v1 -> chooseConsent(value));
            optionsBox.addView(chip);
        }
        prevButton.setEnabled(!saving);
        nextButton.setEnabled(!saving);
        nextButton.setText(saving ? R.string.retro_saving
                : editRetroId != null ? R.string.retro_update : R.string.retro_finish);
    }

    private void chooseConsent(boolean agreed) {
        if (draft == null || saving) return;
        // 동의 → 비동의는 그룹의 공개 글을 모두 숨기므로 한 번 더 묻는다.
        if (!agreed && Boolean.TRUE.equals(draft.shareConsent)) {
            new MaterialAlertDialogBuilder(this)
                    .setMessage(R.string.retro_consent_withdraw_confirm)
                    .setPositiveButton(R.string.retro_consent_no, (d, w) -> applyConsent(false))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        applyConsent(agreed);
    }

    private void applyConsent(boolean agreed) {
        if (draft == null || saving) return;
        draft.shareConsent = agreed;
        persist();
        renderQuestion();
        explore.setConsent(tripId, agreed).addOnFailureListener(e -> {
            TnLog.w(TnLog.RETRO, "공유 동의 저장 실패", e);
            if (!isFinishing() && !isDestroyed()) {
                Toast.makeText(this, R.string.retro_consent_failed, Toast.LENGTH_LONG).show();
            }
        });
    }

    // AI 예시 답변: 누르면 답변 칸을 그 문장으로 채운다(그대로 저장하지 않고 고쳐 쓸 수 있다).
    private void renderOptions(int index) {
        optionsBox.removeAllViews();
        List<String> options = draft.options(index);
        optionsLabel.setText(R.string.retro_options_label);
        optionsLabel.setVisibility(options.isEmpty() ? View.GONE : View.VISIBLE);
        float density = getResources().getDisplayMetrics().density;
        for (String option : options) {
            TextView chip = new TextView(this);
            chip.setText(option);
            chip.setTextSize(14);
            chip.setTextColor(getColor(R.color.tn_text));
            chip.setBackgroundResource(R.drawable.bg_chip);
            int h = Math.round(14 * density), v = Math.round(10 * density);
            chip.setPadding(h, v, h, v);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(8 * density);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v1 -> {
                if (saving) return;
                answerInput.setText(option);
                answerInput.setSelection(answerInput.length());
                answerInput.requestFocus();
            });
            optionsBox.addView(chip);
        }
    }

    private void bindSelectedPhoto() {
        String photoId = draft.photoId(draft.currentIndex);
        RetroRepository.RetroPhoto photo = photoId == null ? null : photoById.get(photoId);
        photoPreview.setImageDrawable(null);
        photoPreview.setTag(null);
        boolean selected = photoId != null;
        photoHint.setVisibility(selected ? View.GONE : View.VISIBLE);
        changePhotoButton.setVisibility(selected ? View.VISIBLE : View.GONE);
        if (photo == null) {
            // 수정 중인데 지금은 목록에 없는 사진(비공개로 바뀌었거나 삭제됨). 그대로 두면 저장은 된다.
            if (selected) photoPreview.setImageResource(R.drawable.ic_photo_empty);
            return;
        }
        loadInto(photoPreview, photo.thumbnailPath);
    }

    private void move(int delta) {
        if (draft == null || saving) return;
        int next = draft.currentIndex + delta;
        if (next < 0 || next > draft.size()) return;   // size()는 마지막 동의 페이지
        draft.currentIndex = next;
        persist();
        renderQuestion();
    }

    private void submit() {
        if (draft.shareConsent == null) {
            Toast.makeText(this, R.string.retro_consent_required, Toast.LENGTH_SHORT).show();
            draft.currentIndex = draft.size();
            renderQuestion();
            return;
        }
        int missing = draft.firstMissingPhoto();
        if (missing >= 0) {
            Toast.makeText(this, getString(R.string.retro_missing_photo, missing + 1),
                    Toast.LENGTH_SHORT).show();
            draft.currentIndex = missing;
            persist();
            renderQuestion();
            return;
        }
        saving = true;
        renderQuestion();
        // 저장 중 앱을 내려도 결과를 받아 초안 정리·화면 이동을 마치도록 Activity 범위 리스너를 쓰지 않는다.
        repository.save(tripId, tripName, draft).addOnCompleteListener(task -> {
            saving = false;
            if (isFinishing() || isDestroyed()) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.RETRO, "회고 저장 실패", task.getException());
                persist();   // created 값이 바뀌었을 수 있다
                renderQuestion();
                Toast.makeText(this, BackendErrors.message(task.getException()),
                        Toast.LENGTH_LONG).show();
                return;
            }
            String retroId = task.getResult();
            draftStore.clear(tripId, editRetroId);
            draft = null;   // onPause에서 지운 초안을 다시 저장하지 않도록
            TnLog.i(TnLog.SCREEN, "RetroQuestionActivity → RetroViewActivity");
            if (editRetroId == null) {
                Intent intent = new Intent(this, RetroViewActivity.class);
                intent.putExtra(RetroViewActivity.EXTRA_TRIP_ID, tripId);
                intent.putExtra(RetroViewActivity.EXTRA_RETRO_ID, retroId);
                startActivity(intent);
            }
            // 수정이면 열려 있던 11 회고록 보기로 돌아가 새로 읽는다.
            finish();
        });
    }

    private void persist() {
        if (draft != null) draftStore.save(tripId, editRetroId, draft);
    }

    @Override
    protected void onPause() {
        persist();
        super.onPause();
    }

    // ───────────────────────── 사진 고르기 ─────────────────────────

    private void showPhotoPicker() {
        if (draft == null || saving || draft.currentIndex >= draft.size()) return;
        if (photos.isEmpty()) {
            Toast.makeText(this, R.string.retro_no_photos, Toast.LENGTH_LONG).show();
            return;
        }
        GridView grid = new GridView(this);
        grid.setNumColumns(3);
        int pad = Math.round(getResources().getDisplayMetrics().density * 12);
        grid.setPadding(pad, pad, pad, pad);
        String current = draft.photoId(draft.currentIndex);
        PhotoAdapter adapter = new PhotoAdapter(current);
        grid.setAdapter(adapter);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.retro_picker_title)
                .setView(grid)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        grid.setOnItemClickListener((parent, view, position, id) -> {
            draft.setPhotoId(draft.currentIndex, photos.get(position).photoId);
            persist();
            bindSelectedPhoto();
            dialog.dismiss();
        });
        dialog.show();
    }

    private final class PhotoAdapter extends BaseAdapter {
        @Nullable private final String selectedId;

        PhotoAdapter(@Nullable String selectedId) {
            this.selectedId = selectedId;
        }

        @Override
        public int getCount() {
            return photos.size();
        }

        @Override
        public Object getItem(int position) {
            return photos.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View cell = convertView != null ? convertView
                    : LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_retro_photo, parent, false);
            RetroRepository.RetroPhoto photo = photos.get(position);
            ImageView thumb = cell.findViewById(R.id.photo_thumb);
            thumb.setContentDescription(photo.placeName.isEmpty() ? null : photo.placeName);
            cell.findViewById(R.id.photo_selected).setVisibility(
                    photo.photoId.equals(selectedId) ? View.VISIBLE : View.GONE);
            loadInto(thumb, photo.thumbnailPath);
            return cell;
        }
    }

    // 재사용되는 ImageView에 다른 사진이 늦게 들어가지 않도록 tag로 확인한다.
    private void loadInto(@NonNull ImageView view, @NonNull String path) {
        view.setTag(path);
        Bitmap cached = RetroRepository.cachedThumbnail(path);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(null);
        if (path.isEmpty()) return;
        repository.loadThumbnail(path)
                .addOnSuccessListener(this, bitmap -> {
                    if (path.equals(view.getTag())) view.setImageBitmap(bitmap);
                })
                .addOnFailureListener(this, e ->
                        TnLog.d(TnLog.RETRO, "썸네일 읽기 실패", e));
    }

    // ───────────────────────── 화면 상태 ─────────────────────────

    private void showState(@NonNull View target) {
        loading.setVisibility(target == loading ? View.VISIBLE : View.GONE);
        content.setVisibility(target == content ? View.VISIBLE : View.GONE);
        navBar.setVisibility(target == content ? View.VISIBLE : View.GONE);
        errorSection.setVisibility(target == errorSection ? View.VISIBLE : View.GONE);
        boolean showProgress = target == content;
        progressText.setVisibility(showProgress ? View.VISIBLE : View.INVISIBLE);
        progressBar.setVisibility(showProgress ? View.VISIBLE : View.INVISIBLE);
    }

    private void showError(@NonNull String message, boolean retryable) {
        errorText.setText(message);
        retryButton.setVisibility(retryable ? View.VISIBLE : View.GONE);
        showState(errorSection);
    }
}
