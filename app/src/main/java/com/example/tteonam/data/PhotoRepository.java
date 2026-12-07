package com.example.tteonam.data;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.HttpsCallableResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// 업로드한 사진의 서버 작업: Jev 태그 확인·수정, 공유 취소(공개 범위 변경), 삭제.
// 모두 callable이며 권한(작성자 본인) 확인은 서버가 한다(FirebaseControl/docs/backend.md).
public final class PhotoRepository {

    private static final ExecutorService IO = Executors.newCachedThreadPool();

    // 태그 목록은 taxonomy 버전이 바뀔 때만 달라지므로 앱 실행 중 한 번만 받는다.
    @Nullable private static volatile Map<String, String> catalogCache;

    // getPhotoAnalysis / finalizePhoto 응답 중 태그 편집에 필요한 값.
    public static final class TagState {
        @NonNull public final String analysisStatus;   // pending, processing, complete, failed, disabled, cancelled, not_requested
        @NonNull public final List<String> aiTagIds;    // Jev가 고른 태그 (분석 완료 전에는 빈 목록)
        @NonNull public final List<String> addedTagIds;
        @NonNull public final List<String> removedTagIds;
        public final int editRevision;                  // updatePhotoTags의 expectedRevision으로 보낸다
        public final boolean timedOut;

        TagState(@NonNull Map<?, ?> data) {
            Object status = data.get("analysisStatus");
            analysisStatus = status instanceof String ? (String) status : "not_requested";
            aiTagIds = strings(data.get("aiTagIds"));
            addedTagIds = strings(data.get("addedTagIds"));
            removedTagIds = strings(data.get("removedTagIds"));
            Object revision = data.get("editRevision");
            editRevision = revision instanceof Number ? ((Number) revision).intValue() : 0;
            timedOut = Boolean.TRUE.equals(data.get("timedOut"));
        }

        public boolean waiting() {
            return "pending".equals(analysisStatus) || "processing".equals(analysisStatus);
        }

        // 지금 사진에 붙은 태그 = (Jev 태그 - 끈 태그) + 추가한 태그. 서버의 effectiveTags와 같다.
        @NonNull
        public List<String> currentTagIds() {
            List<String> result = new ArrayList<>(aiTagIds);
            result.removeAll(removedTagIds);
            for (String id : addedTagIds) if (!result.contains(id)) result.add(id);
            return result;
        }
    }

    private final FirebaseProvider provider;
    private final FirebaseFunctions functions;

    public PhotoRepository(@NonNull Context context) {
        provider = FirebaseProvider.get(context);
        functions = provider.getFunctions();
    }

    // id → 화면 표시 이름. 카테고리 순서대로 정렬돼 있다.
    @NonNull
    public Task<Map<String, String>> loadTagCatalog() {
        return Tasks.call(IO, () -> {
            Map<String, String> cached = catalogCache;
            if (cached != null) return cached;
            requireSignedIn();
            Map<?, ?> data = call("getPhotoTagCatalog", new HashMap<>());
            Map<String, String> labels = new LinkedHashMap<>();
            Object tags = data.get("tags");
            if (tags instanceof List) {
                for (Object tag : (List<?>) tags) {
                    if (!(tag instanceof Map)) continue;
                    Object id = ((Map<?, ?>) tag).get("id");
                    Object label = ((Map<?, ?>) tag).get("label");
                    if (id instanceof String) {
                        labels.put((String) id, label instanceof String ? (String) label : (String) id);
                    }
                }
            }
            catalogCache = Collections.unmodifiableMap(labels);
            TnLog.d(TnLog.UPLOAD, "태그 목록 " + labels.size() + "개");
            return catalogCache;
        });
    }

    // waitMs 동안 서버에서 분석 완료를 기다린다(0~25000). Jev를 다시 부르지 않는다.
    @NonNull
    public Task<TagState> loadTags(@NonNull String tripId, @NonNull String photoId, int waitMs) {
        return Tasks.call(IO, () -> {
            requireSignedIn();
            Map<String, Object> input = photoInput(tripId, photoId);
            input.put("waitTimeoutMs", waitMs);
            return new TagState(call("getPhotoAnalysis", input));
        });
    }

    // 원하는 최종 태그를 Jev 태그와 비교해 끈 태그·추가한 태그로 나눠 저장한다.
    // 다른 기기에서 먼저 고쳤으면 서버가 aborted로 거절하므로 다시 불러와야 한다.
    @NonNull
    public Task<TagState> saveTags(@NonNull String tripId, @NonNull String photoId,
                                   @NonNull TagState base, @NonNull List<String> wanted) {
        return Tasks.call(IO, () -> {
            requireSignedIn();
            List<String> added = new ArrayList<>(wanted);
            added.removeAll(base.aiTagIds);
            List<String> removed = new ArrayList<>(base.aiTagIds);
            removed.removeAll(wanted);
            Map<String, Object> input = photoInput(tripId, photoId);
            input.put("addedTagIds", added);
            input.put("removedTagIds", removed);
            input.put("expectedRevision", base.editRevision);
            call("updatePhotoTags", input);
            TnLog.i(TnLog.UPLOAD, "태그 저장: +" + added.size() + " -" + removed.size());
            Map<String, Object> reload = photoInput(tripId, photoId);
            reload.put("waitTimeoutMs", 0);
            return new TagState(call("getPhotoAnalysis", reload));
        });
    }

    // visibility: PhotoDocument.VISIBILITY_PRIVATE(공유 취소) 또는 VISIBILITY_GROUP(다시 공유)
    @NonNull
    public Task<Void> setVisibility(@NonNull String tripId, @NonNull String photoId,
                                    @NonNull String visibility) {
        return Tasks.call(IO, () -> {
            requireSignedIn();
            Map<String, Object> input = photoInput(tripId, photoId);
            input.put("visibility", visibility);
            call("setPhotoVisibility", input);
            TnLog.i(TnLog.UPLOAD, "공개 범위 변경: " + photoId + " → " + visibility);
            return null;
        });
    }

    // 서버의 사진 문서·원본·썸네일·댓글·좋아요·태그를 모두 지운다. 되돌릴 수 없다.
    @NonNull
    public Task<Void> deletePhoto(@NonNull String tripId, @NonNull String photoId) {
        return Tasks.call(IO, () -> {
            requireSignedIn();
            call("deletePhoto", photoInput(tripId, photoId));
            TnLog.i(TnLog.UPLOAD, "서버 사진 삭제: " + photoId);
            return null;
        });
    }

    // ───────────────────────── helpers ─────────────────────────

    private void requireSignedIn() throws Exception {
        if (provider.getAuth().getCurrentUser() == null) {
            throw new BackendErrors.UserFacingException("로그인이 필요해요. 다시 로그인해 주세요.");
        }
        ServerClock.ensureFreshToken(provider.getAuth());
    }

    @NonNull
    private Map<?, ?> call(@NonNull String name, @NonNull Map<String, Object> input) throws Exception {
        HttpsCallableResult result = Tasks.await(TnLog.track(TnLog.UPLOAD, name,
                functions.getHttpsCallable(name).call(input)));
        Object data = result.getData();
        return data instanceof Map ? (Map<?, ?>) data : new HashMap<>();
    }

    @NonNull
    private static Map<String, Object> photoInput(@NonNull String tripId, @NonNull String photoId) {
        Map<String, Object> input = new HashMap<>();
        input.put("tripId", tripId);
        input.put("photoId", photoId);
        return input;
    }

    @NonNull
    private static List<String> strings(@Nullable Object value) {
        List<String> result = new ArrayList<>();
        if (value instanceof List) {
            for (Object item : (List<?>) value) if (item instanceof String) result.add((String) item);
        }
        return result;
    }
}
