package com.example.tteonam.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.tteonam.PhotoDocument;
import com.example.tteonam.R;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.HttpsCallableResult;
import com.google.firebase.storage.FirebaseStorage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

// 회고록(10·11·12 화면)의 Firestore·Storage 접근.
// 경로·필드 계약: docs/API.md 8절 "개인 회고 초안", FirebaseControl/firestore.rules validRetro.
//   - 회고는 작성자 본인만 읽고 쓴다. 목록은 여행마다 authorId == uid, createdAt DESC로 조회한다.
//   - 규칙이 trips/{tripId}/retrospectives 경로만 허용하므로 collectionGroup 조회는 쓰지 않는다.
//   - 사진은 토큰 URL 없이 thumbnailPath를 인증된 SDK로 읽는다.
public final class RetroRepository {

    private static final ExecutorService IO = Executors.newCachedThreadPool();
    private static final int PHOTO_PAGE = 200;
    private static final long WRITE_TIMEOUT_SECONDS = 20;

    // 썸네일 메모리 캐시 (앱 메모리의 1/8, KB 단위)
    private static final LruCache<String, Bitmap> THUMBS = new LruCache<String, Bitmap>(
            (int) Math.min(Integer.MAX_VALUE, Runtime.getRuntime().maxMemory() / 1024 / 8)) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount() / 1024;
        }
    };

    // 회고에 고를 수 있는 사진 한 장 (ready 상태이고 내가 볼 수 있는 사진)
    public static final class RetroPhoto {
        @NonNull public final String photoId;
        @NonNull public final String authorId;
        @NonNull public final String thumbnailPath;
        @NonNull public final String placeName;
        public final long capturedAt;

        RetroPhoto(@NonNull DocumentSnapshot doc) {
            photoId = doc.getId();
            authorId = orEmpty(doc.getString("authorId"));
            thumbnailPath = orEmpty(doc.getString("thumbnailPath"));
            placeName = orEmpty(doc.getString("placeName"));
            capturedAt = millis(doc.getTimestamp("capturedAt"));
        }
    }

    // 12 회고록 모음의 카드 한 장
    public static final class RetroSummary {
        @NonNull public final String tripId;
        @NonNull public final String retroId;
        @NonNull public final String title;
        public final long createdAt;
        @NonNull public final TripRepository.TripInfo trip;
        public final int photoCount;
        @Nullable public final String firstPhotoId;
        @Nullable public String coverThumbnailPath;   // 첫 챕터 사진의 썸네일 (읽지 못하면 null)
        @Nullable public final String storyTitle;     // AI로 엮은 글이 있으면 그 제목

        public final int questionCount;

        RetroSummary(@NonNull TripRepository.TripInfo trip, @NonNull DocumentSnapshot doc,
                     @NonNull String[] fixedQuestions) {
            this.trip = trip;
            tripId = trip.tripId;
            retroId = doc.getId();
            title = orEmpty(doc.getString("title"));
            createdAt = millis(doc.getTimestamp("createdAt"));
            Object chapters = doc.get("chapters");
            RetroDraft parsed = RetroDraft.fromChapters(retroId, true,
                    chapters instanceof Map ? (Map<?, ?>) chapters : null, fixedQuestions);
            questionCount = parsed.size();
            photoCount = parsed.distinctPhotoCount();
            firstPhotoId = parsed.photoId(0);
            RetroStory story = RetroStory.from(doc.get("story"));
            storyTitle = story == null ? null : story.title;
        }
    }

    // 끝났지만 아직 회고를 쓰지 않은 여행 (상단 배너)
    public static final class PendingTrip {
        @NonNull public final String tripId;
        @NonNull public final String name;
        public final long endAt;

        PendingTrip(@NonNull TripRepository.TripInfo trip) {
            tripId = trip.tripId;
            name = trip.name;
            endAt = trip.endAt;
        }
    }

    public static final class RetroHome {
        @NonNull public final List<RetroSummary> retros;
        @NonNull public final List<PendingTrip> pending;

        RetroHome(@NonNull List<RetroSummary> retros, @NonNull List<PendingTrip> pending) {
            this.retros = retros;
            this.pending = pending;
        }
    }

    // AI로 엮은 회고록 글(story). 서버(composeRetrospectiveStory)만 만들고, 작성자는 제목·본문만 고친다.
    // 본문의 "[사진N]" 한 줄은 imageIds[N-1] 사진 자리다.
    public static final class RetroStory {
        @NonNull public final String title;
        @NonNull public final String body;
        @NonNull public final List<String> imageIds;
        public final long generatedAt;
        public final long editedAt;

        RetroStory(@NonNull String title, @NonNull String body, @NonNull List<String> imageIds,
                   long generatedAt, long editedAt) {
            this.title = title;
            this.body = body;
            this.imageIds = imageIds;
            this.generatedAt = generatedAt;
            this.editedAt = editedAt;
        }

        @Nullable
        static RetroStory from(@Nullable Object value) {
            if (!(value instanceof Map)) return null;
            Map<?, ?> map = (Map<?, ?>) value;
            Object title = map.get("title");
            Object body = map.get("body");
            if (!(title instanceof String) || !(body instanceof String)) return null;
            List<String> ids = new ArrayList<>();
            Object images = map.get("imageIds");
            if (images instanceof List) {
                for (Object id : (List<?>) images) if (id instanceof String) ids.add((String) id);
            }
            return new RetroStory((String) title, (String) body, ids,
                    stamp(map.get("generatedAt")), stamp(map.get("editedAt")));
        }

        public boolean edited() {
            return editedAt > generatedAt;
        }

        private static long stamp(@Nullable Object value) {
            return value instanceof Timestamp ? ((Timestamp) value).toDate().getTime() : 0L;
        }
    }

    // 글 엮기 결과
    public static final class ComposeResult {
        public final int excludedPhotoCount;

        ComposeResult(int excludedPhotoCount) {
            this.excludedPhotoCount = excludedPhotoCount;
        }
    }

    // 10 회고 질문을 시작할 때 필요한 값
    public static final class WritingContext {
        @NonNull public final TripRepository.TripInfo trip;
        @NonNull public final List<RetroPhoto> photos;
        @Nullable public final RetroDraft serverDraft;   // 수정할 때 서버에 저장된 내용
        // 새로 쓰려는데 이 여행에 내 회고가 이미 있으면 그 id (여행마다 한 편)
        @Nullable public final String existingRetroId;

        WritingContext(@NonNull TripRepository.TripInfo trip, @NonNull List<RetroPhoto> photos,
                       @Nullable RetroDraft serverDraft, @Nullable String existingRetroId) {
            this.trip = trip;
            this.photos = photos;
            this.serverDraft = serverDraft;
            this.existingRetroId = existingRetroId;
        }
    }

    // 11 회고록 보기
    public static final class RetroDetail {
        @NonNull public final TripRepository.TripInfo trip;
        @NonNull public final String retroId;
        @NonNull public final String title;
        public final long createdAt;
        @NonNull public final RetroDraft content;
        // photoId → 사진. 지워졌거나 비공개로 바뀌어 읽을 수 없으면 값이 null이다.
        @NonNull public final Map<String, RetroPhoto> photos;
        @NonNull public final List<String> memberNames;
        @Nullable public final RetroStory story;

        RetroDetail(@NonNull TripRepository.TripInfo trip, @NonNull DocumentSnapshot doc,
                    @NonNull RetroDraft content, @NonNull Map<String, RetroPhoto> photos,
                    @NonNull List<String> memberNames) {
            this.trip = trip;
            retroId = doc.getId();
            title = orEmpty(doc.getString("title"));
            createdAt = millis(doc.getTimestamp("createdAt"));
            this.content = content;
            this.photos = photos;
            this.memberNames = memberNames;
            story = RetroStory.from(doc.get("story"));
        }
    }

    private final Context appContext;
    private final FirebaseProvider provider;
    private final FirebaseFirestore db;
    private final FirebaseStorage storage;
    private final FirebaseFunctions functions;
    // 질문 문구가 없는 예전 회고·기본 질문 선택 시 쓰는 고정 질문 5개
    @NonNull private final String[] fixedQuestions;

    public RetroRepository(@NonNull Context context) {
        appContext = context.getApplicationContext();
        provider = FirebaseProvider.get(context);
        db = provider.getFirestore();
        storage = provider.getStorage();
        functions = provider.getFunctions();
        fixedQuestions = appContext.getResources().getStringArray(R.array.retro_questions);
    }

    @NonNull
    public String[] fixedQuestions() {
        return fixedQuestions.clone();
    }

    @Nullable
    public String currentUid() {
        FirebaseUser user = provider.getAuth().getCurrentUser();
        return user == null ? null : user.getUid();
    }

    @NonNull
    public RetroDraftStore draftStore(@NonNull String uid) {
        return new RetroDraftStore(appContext, uid);
    }

    // ───────────────────────── 12 회고록 모음 ─────────────────────────

    // 참여 중인 여행마다 내 회고를 읽어 최신순으로 합친다.
    // 나간 여행은 규칙상 회고를 읽을 수 없으므로 제외한다.
    @NonNull
    public Task<RetroHome> loadHome() {
        return Tasks.call(IO, () -> {
            String uid = requireUid();
            QuerySnapshot refs = Tasks.await(db.collection("users").document(uid)
                    .collection("tripRefs")
                    .orderBy("joinedAt", Query.Direction.DESCENDING)
                    .get());
            List<RetroSummary> retros = new ArrayList<>();
            List<PendingTrip> pending = new ArrayList<>();
            long now = ServerClock.now();
            for (DocumentSnapshot refDoc : refs.getDocuments()) {
                TripRepository.TripRef ref = new TripRepository.TripRef(refDoc);
                if (ref.left) continue;
                TripRepository.TripInfo trip = readTripOrNull(ref.tripId);
                if (trip == null) continue;
                QuerySnapshot mine;
                try {
                    mine = Tasks.await(retroCollection(trip.tripId)
                            .whereEqualTo("authorId", uid)
                            .orderBy("createdAt", Query.Direction.DESCENDING)
                            .get());
                } catch (Exception e) {
                    if (isPermissionDenied(e)) continue;
                    throw e;
                }
                for (DocumentSnapshot doc : mine.getDocuments()) {
                    retros.add(new RetroSummary(trip, doc, fixedQuestions));
                }
                if (mine.isEmpty() && isFinished(trip, now)) {
                    pending.add(new PendingTrip(trip));
                }
            }
            retros.sort((a, b) -> Long.compare(b.createdAt, a.createdAt));
            pending.sort((a, b) -> Long.compare(b.endAt, a.endAt));
            for (RetroSummary summary : retros) {
                RetroPhoto cover = summary.firstPhotoId == null ? null
                        : readPhotoOrNull(summary.tripId, summary.firstPhotoId);
                summary.coverThumbnailPath = cover == null ? null : cover.thumbnailPath;
            }
            TnLog.d(TnLog.RETRO, "회고 " + retros.size() + "편, 작성 대기 여행 " + pending.size());
            return new RetroHome(retros, pending);
        });
    }

    // 여행이 끝났는지: 서버가 종료 처리했거나 종료일이 지났다.
    static boolean isFinished(@NonNull TripRepository.TripInfo trip, long now) {
        return !trip.isActive() || (trip.endAt > 0 && trip.endAt <= now);
    }

    // ───────────────────────── 10 회고 질문 ─────────────────────────

    // 여행 정보와 고를 수 있는 사진(그룹 공유 ready + 내 ready 사진)을 읽는다.
    // retroId가 있으면 수정 모드로, 저장된 답변·사진도 함께 읽는다.
    @NonNull
    public Task<WritingContext> loadWritingContext(@NonNull String tripId, @Nullable String retroId) {
        return Tasks.call(IO, () -> {
            String uid = requireUid();
            TripRepository.TripInfo trip = readTripOrNull(tripId);
            if (trip == null) {
                throw new BackendErrors.UserFacingException("이 여행에 접근할 수 없어요.");
            }
            List<RetroPhoto> photos = readSelectablePhotos(tripId, uid);
            RetroDraft serverDraft = null;
            String existing = null;
            if (retroId == null) {
                QuerySnapshot mine = Tasks.await(retroCollection(tripId)
                        .whereEqualTo("authorId", uid)
                        .orderBy("createdAt", Query.Direction.DESCENDING)
                        .limit(1)
                        .get());
                if (!mine.isEmpty()) existing = mine.getDocuments().get(0).getId();
            } else {
                DocumentSnapshot doc = Tasks.await(retroCollection(tripId).document(retroId).get());
                if (!doc.exists()) {
                    throw new BackendErrors.UserFacingException("회고록을 찾을 수 없어요.");
                }
                Object chapters = doc.get("chapters");
                serverDraft = RetroDraft.fromChapters(retroId, true,
                        chapters instanceof Map ? (Map<?, ?>) chapters : null, fixedQuestions);
            }
            TnLog.d(TnLog.RETRO, "회고 작성 준비: 사진 " + photos.size() + "장");
            return new WritingContext(trip, photos, serverDraft, existing);
        });
    }

    // 개인 회고록은 내가 찍은 사진만으로 만든다(나만 보기 사진 포함, AI 글에서는 빠진다).
    @NonNull
    private List<RetroPhoto> readSelectablePhotos(@NonNull String tripId, @NonNull String uid)
            throws Exception {
        CollectionReference photos = db.collection("trips").document(tripId).collection("photos");
        QuerySnapshot mine = Tasks.await(photos
                .whereEqualTo("authorId", uid)
                .whereEqualTo("status", PhotoDocument.STATUS_READY)
                .orderBy("capturedAt", Query.Direction.DESCENDING)
                .limit(PHOTO_PAGE)
                .get());
        List<RetroPhoto> result = new ArrayList<>();
        for (DocumentSnapshot doc : mine.getDocuments()) result.add(new RetroPhoto(doc));
        return result;
    }

    // 다섯 질문 모두 사진이 골라진 초안을 저장한다. 결과는 retroId.
    // 처음 저장은 createdAt·updatedAt을 서버 시각으로 만들고, 이후 수정은 createdAt을 건드리지 않는다.
    @NonNull
    public Task<String> save(@NonNull String tripId, @NonNull String title, @NonNull RetroDraft draft) {
        return Tasks.call(IO, () -> {
            String uid = requireUid();
            if (!draft.isComplete()) {
                throw new BackendErrors.UserFacingException("모든 질문에 사진을 골라 주세요.");
            }
            DocumentReference ref = retroCollection(tripId).document(draft.retroId);
            Map<String, Object> chapters = draft.toChapters();
            String safeTitle = RetroDraft.titleFor(title);
            Exception createError = null;
            if (!draft.created) {
                Map<String, Object> data = new HashMap<>();
                data.put("authorId", uid);
                data.put("title", safeTitle);
                data.put("chapters", chapters);
                data.put("createdAt", FieldValue.serverTimestamp());
                data.put("updatedAt", FieldValue.serverTimestamp());
                try {
                    awaitWrite(TnLog.track(TnLog.RETRO, "createRetro", ref.set(data)));
                    draft.created = true;
                    TnLog.i(TnLog.RETRO, "회고 생성: " + TnLog.shortId(draft.retroId));
                    return draft.retroId;
                } catch (Exception e) {
                    // 앞선 생성이 응답만 놓치고 실제로 저장된 경우, set은 수정으로 판정돼 거부된다.
                    // 그때는 아래 수정 경로로 한 번 더 시도한다.
                    if (!isPermissionDenied(e)) throw e;
                    TnLog.w(TnLog.RETRO, "생성 거부 → 수정으로 재시도", e);
                    createError = e;
                }
            }
            try {
                awaitWrite(TnLog.track(TnLog.RETRO, "updateRetro", ref.update(
                        "title", safeTitle,
                        "chapters", chapters,
                        "updatedAt", FieldValue.serverTimestamp())));
            } catch (Exception e) {
                Throwable cause = BackendErrors.unwrap(e);
                boolean notFound = cause instanceof FirebaseFirestoreException
                        && ((FirebaseFirestoreException) cause).getCode()
                        == FirebaseFirestoreException.Code.NOT_FOUND;
                // 문서가 없는데 생성도 거부됐다면 생성 실패가 진짜 원인이다.
                Exception real = (notFound && createError != null) ? createError : e;
                if (isPermissionDenied(real)) {
                    throw new BackendErrors.UserFacingException(
                            "저장하지 못했어요. 고른 사진이 삭제되었거나 나만 보기로 바뀌지 않았는지 확인해 주세요.");
                }
                throw real;
            }
            draft.created = true;
            TnLog.i(TnLog.RETRO, "회고 수정: " + TnLog.shortId(draft.retroId));
            return draft.retroId;
        });
    }

    // ───────────────────────── 11 회고록 보기 ─────────────────────────

    @NonNull
    public Task<RetroDetail> loadDetail(@NonNull String tripId, @NonNull String retroId) {
        return Tasks.call(IO, () -> {
            requireUid();
            TripRepository.TripInfo trip = readTripOrNull(tripId);
            if (trip == null) {
                throw new BackendErrors.UserFacingException("이 여행에 접근할 수 없어요.");
            }
            DocumentSnapshot doc = Tasks.await(retroCollection(tripId).document(retroId).get());
            if (!doc.exists()) {
                throw new BackendErrors.UserFacingException("회고록을 찾을 수 없어요.");
            }
            Object chapters = doc.get("chapters");
            RetroDraft content = RetroDraft.fromChapters(retroId, true,
                    chapters instanceof Map ? (Map<?, ?>) chapters : null, fixedQuestions);

            Map<String, RetroPhoto> photos = new HashMap<>();
            for (int i = 0; i < content.size(); i++) {
                String photoId = content.photoId(i);
                if (photoId != null && !photos.containsKey(photoId)) {
                    photos.put(photoId, readPhotoOrNull(tripId, photoId));
                }
            }

            RetroStory story = RetroStory.from(doc.get("story"));
            if (story != null) {
                for (String photoId : story.imageIds) {
                    if (!photos.containsKey(photoId)) photos.put(photoId, readPhotoOrNull(tripId, photoId));
                }
            }

            List<String> names = new ArrayList<>();
            QuerySnapshot members = Tasks.await(db.collection("trips").document(tripId)
                    .collection("members")
                    .orderBy("joinedAt", Query.Direction.ASCENDING)
                    .get());
            for (DocumentSnapshot member : members.getDocuments()) {
                String name = member.getString("displayName");
                if (name != null && !name.isEmpty()) names.add(name);
            }
            return new RetroDetail(trip, doc, content, photos, names);
        });
    }

    // AI 질문 하나: 질문 문구 · 관련 사진(내 그룹 공유 사진) · 예시 답변
    public static final class AiQuestion {
        @NonNull public final String question;
        @NonNull public final List<String> photoIds;
        @NonNull public final List<String> options;

        public AiQuestion(@NonNull String question, @NonNull List<String> photoIds, @NonNull List<String> options) {
            this.question = question;
            this.photoIds = photoIds;
            this.options = options;
        }
    }

    // AI 질문 만들기(generateRetrospectiveQuestions). 내가 그룹에 공유한 ready 사진의 태그·코멘트로
    // 질문 3~8개와 예시 답변을 받는다. 실패해도 하루 사용 횟수(10회)에 포함된다.
    @NonNull
    public Task<List<AiQuestion>> generateQuestions(@NonNull String tripId) {
        return Tasks.call(IO, () -> {
            requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            HttpsCallableResult result = Tasks.await(TnLog.track(TnLog.RETRO, "generateRetrospectiveQuestions",
                    functions.getHttpsCallable("generateRetrospectiveQuestions")
                            .withTimeout(150, TimeUnit.SECONDS)
                            .call(input)));
            List<AiQuestion> questions = new ArrayList<>();
            Object data = result.getData();
            Object list = data instanceof Map ? ((Map<?, ?>) data).get("questions") : null;
            if (list instanceof List) {
                for (Object item : (List<?>) list) {
                    if (!(item instanceof Map)) continue;
                    Map<?, ?> q = (Map<?, ?>) item;
                    Object text = q.get("question");
                    if (!(text instanceof String) || ((String) text).trim().isEmpty()) continue;
                    List<String> photoIds = new ArrayList<>();
                    if (q.get("photoIds") instanceof List) {
                        for (Object id : (List<?>) q.get("photoIds")) if (id instanceof String) photoIds.add((String) id);
                    }
                    List<String> options = new ArrayList<>();
                    if (q.get("answerOptions") instanceof List) {
                        for (Object o : (List<?>) q.get("answerOptions")) {
                            Object t = o instanceof Map ? ((Map<?, ?>) o).get("text") : o;
                            if (t instanceof String) options.add((String) t);
                        }
                    }
                    questions.add(new AiQuestion(((String) text).trim(), photoIds, options));
                }
            }
            TnLog.i(TnLog.RETRO, "AI 질문 " + questions.size() + "개");
            return questions;
        });
    }

    // AI로 회고록 글 엮기(사람마다 여행당 성공 1회). 서버가 저장된 답변·사진으로 글을 만들어 story에 저장한다.
    @NonNull
    public Task<ComposeResult> composeStory(@NonNull String tripId, @NonNull String retroId,
                                            @NonNull String[] questions) {
        return Tasks.call(IO, () -> {
            requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            input.put("retroId", retroId);
            input.put("questions", Arrays.asList(questions));
            HttpsCallableResult result = Tasks.await(TnLog.track(TnLog.RETRO, "composeRetrospectiveStory",
                    functions.getHttpsCallable("composeRetrospectiveStory")
                            .withTimeout(150, TimeUnit.SECONDS)
                            .call(input)));
            Object data = result.getData();
            Object excluded = data instanceof Map ? ((Map<?, ?>) data).get("excludedPhotoCount") : null;
            TnLog.i(TnLog.RETRO, "회고록 글 엮기 완료: " + TnLog.shortId(retroId));
            return new ComposeResult(excluded instanceof Number ? ((Number) excluded).intValue() : 0);
        });
    }

    // 엮은 글을 직접 고친다. 규칙상 title·body·editedAt만 바꿀 수 있다.
    @NonNull
    public Task<Void> saveStory(@NonNull String tripId, @NonNull String retroId,
                                @NonNull String title, @NonNull String body) {
        return Tasks.call(IO, () -> {
            requireUid();
            awaitWrite(TnLog.track(TnLog.RETRO, "editStory",
                    retroCollection(tripId).document(retroId).update(
                            "story.title", title,
                            "story.body", body,
                            "story.editedAt", FieldValue.serverTimestamp(),
                            "updatedAt", FieldValue.serverTimestamp())));
            return null;
        });
    }

    // ───────────────────────── 썸네일 ─────────────────────────

    @Nullable
    public static Bitmap cachedThumbnail(@NonNull String path) {
        return THUMBS.get(path);
    }

    @NonNull
    public Task<Bitmap> loadThumbnail(@NonNull String path) {
        Bitmap cached = THUMBS.get(path);
        if (cached != null) return Tasks.forResult(cached);
        return Tasks.call(IO, () -> {
            byte[] bytes = Tasks.await(storage.getReference().child(path)
                    .getBytes(JpegEncoder.MAX_THUMB_BYTES));
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bitmap == null) throw new IllegalStateException("썸네일을 읽지 못했어요");
            THUMBS.put(path, bitmap);
            return bitmap;
        });
    }

    // ───────────────────────── helpers ─────────────────────────

    @NonNull
    private CollectionReference retroCollection(@NonNull String tripId) {
        return db.collection("trips").document(tripId).collection("retrospectives");
    }

    @NonNull
    private String requireUid() throws Exception {
        FirebaseUser user = provider.getAuth().getCurrentUser();
        if (user == null) {
            throw new BackendErrors.UserFacingException("로그인이 필요해요. 다시 로그인해 주세요.");
        }
        ServerClock.ensureFreshToken(provider.getAuth());
        return user.getUid();
    }

    @Nullable
    private TripRepository.TripInfo readTripOrNull(@NonNull String tripId) throws Exception {
        try {
            DocumentSnapshot doc = Tasks.await(db.collection("trips").document(tripId).get());
            return doc.exists() ? new TripRepository.TripInfo(doc) : null;
        } catch (Exception e) {
            if (isPermissionDenied(e)) return null;
            throw e;
        }
    }

    // 지워졌거나 다른 사람이 나만 보기로 바꾼 사진은 읽을 수 없다 → null
    @Nullable
    private RetroPhoto readPhotoOrNull(@NonNull String tripId, @NonNull String photoId) {
        try {
            DocumentSnapshot doc = Tasks.await(db.collection("trips").document(tripId)
                    .collection("photos").document(photoId).get());
            if (!doc.exists()) return null;
            RetroPhoto photo = new RetroPhoto(doc);
            return photo.thumbnailPath.isEmpty() ? null : photo;
        } catch (Exception e) {
            TnLog.d(TnLog.RETRO, "챕터 사진 읽기 실패: " + TnLog.shortId(photoId), e);
            return null;
        }
    }

    // 오프라인이면 쓰기가 대기열에 남아 응답이 오지 않는다. 오래 기다리지 않고 안내한다.
    // 대기열의 쓰기는 연결되면 저장되고, 다시 누르면 수정 경로로 이어진다.
    private static void awaitWrite(@NonNull Task<Void> task) throws Exception {
        try {
            Tasks.await(task, WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new BackendErrors.UserFacingException(
                    "저장 응답이 늦어요. 인터넷 연결을 확인한 뒤 다시 눌러 주세요.");
        }
    }

    private static boolean isPermissionDenied(@NonNull Exception e) {
        Throwable cause = BackendErrors.unwrap(e);
        return cause instanceof FirebaseFirestoreException
                && ((FirebaseFirestoreException) cause).getCode()
                == FirebaseFirestoreException.Code.PERMISSION_DENIED;
    }

    @NonNull
    private static String orEmpty(@Nullable String value) {
        return value == null ? "" : value;
    }

    private static long millis(@Nullable Timestamp timestamp) {
        return timestamp == null ? 0L : timestamp.toDate().getTime();
    }
}
