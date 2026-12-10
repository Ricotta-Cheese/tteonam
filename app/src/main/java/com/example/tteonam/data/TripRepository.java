package com.example.tteonam.data;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.tteonam.util.TnLog;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.HttpsCallableResult;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageMetadata;
import com.google.firebase.storage.StorageReference;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// 여행(그룹) 관련 서버 호출을 한 곳에 모은다.
// 여행·멤버 문서는 서버만 쓸 수 있으므로 생성·가입·수정은 모두 callable로 한다.
// 각 메서드는 백그라운드 스레드에서 실행되고 Task로 결과를 돌려준다.
public final class TripRepository {

    private static final ExecutorService IO = Executors.newCachedThreadPool();

    public static final class TripInfo {
        @NonNull public final String tripId;
        @NonNull public final String name;
        @NonNull public final String ownerId;
        @NonNull public final String status;
        public final long startAt;
        public final long endAt;
        @NonNull public final String timeZone;
        @Nullable public final String coverImagePath;
        public final int memberCount;

        TripInfo(@NonNull DocumentSnapshot doc) {
            tripId = doc.getId();
            name = orEmpty(doc.getString("name"));
            ownerId = orEmpty(doc.getString("ownerId"));
            status = orEmpty(doc.getString("status"));
            startAt = millis(doc.getTimestamp("startAt"));
            endAt = millis(doc.getTimestamp("endAt"));
            String zone = doc.getString("timeZone");
            timeZone = zone == null ? "UTC" : zone;
            coverImagePath = doc.getString("coverImagePath");
            Long count = doc.getLong("memberCount");
            memberCount = count == null ? 0 : count.intValue();
        }

        public boolean isOwner(@Nullable String uid) {
            return uid != null && uid.equals(ownerId);
        }

        public boolean isActive() {
            return "active".equals(status);
        }

        // 여행 끝내기를 누를 수 있는 시각: 마지막 날 0시(endAt은 마지막 날 23:59:59.999).
        public long endableFrom() {
            return endAt + 1 - 24L * 60 * 60 * 1000;
        }
    }

    // users/{uid}/tripRefs 한 건. 나간 뒤에는 여행 문서를 읽을 수 없으므로 목록은 이 값만 쓴다.
    public static final class TripRef {
        @NonNull public final String tripId;
        @NonNull public final String name;
        public final long startAt;
        public final long endAt;
        @NonNull public final String timeZone;
        public final long joinedAt;
        public final long leftAt;
        public final boolean left;

        TripRef(@NonNull DocumentSnapshot doc) {
            tripId = doc.getId();
            name = orEmpty(doc.getString("name"));
            startAt = millis(doc.getTimestamp("startAt"));
            endAt = millis(doc.getTimestamp("endAt"));
            String zone = doc.getString("timeZone");
            timeZone = zone == null ? "UTC" : zone;
            joinedAt = millis(doc.getTimestamp("joinedAt"));
            leftAt = millis(doc.getTimestamp("leftAt"));
            left = "left".equals(doc.getString("state"));
        }
    }

    public static final class TripLists {
        @NonNull public final List<TripRef> active;
        @NonNull public final List<TripRef> past;

        TripLists(@NonNull List<TripRef> active, @NonNull List<TripRef> past) {
            this.active = active;
            this.past = past;
        }
    }

    public static final class MemberInfo {
        @NonNull public final String uid;
        @NonNull public final String displayName;
        public final boolean owner;

        MemberInfo(@NonNull DocumentSnapshot doc) {
            uid = doc.getId();
            displayName = orEmpty(doc.getString("displayName"));
            owner = "owner".equals(doc.getString("role"));
        }
    }

    public static final class Invite {
        @NonNull public final String code;
        public final long expiresAt;

        Invite(@NonNull String code, long expiresAt) {
            this.code = code;
            this.expiresAt = expiresAt;
        }
    }

    private final Context appContext;
    private final FirebaseProvider provider;
    private final FirebaseFirestore db;
    private final FirebaseFunctions functions;
    private final FirebaseStorage storage;

    public TripRepository(@NonNull Context context) {
        appContext = context.getApplicationContext();
        provider = FirebaseProvider.get(context);
        db = provider.getFirestore();
        functions = provider.getFunctions();
        storage = provider.getStorage();
    }

    @NonNull
    private String requireUid() throws Exception {
        FirebaseUser user = provider.getAuth().getCurrentUser();
        if (user == null) {
            throw new BackendErrors.UserFacingException("로그인이 필요해요. 다시 로그인해 주세요.");
        }
        // 기기 시계가 틀려 만료된 토큰을 보내지 않도록 서버 시각 기준으로 확인
        ServerClock.ensureFreshToken(provider.getAuth());
        return user.getUid();
    }

    @NonNull
    private CurrentTripStore store(@NonNull String uid) {
        return new CurrentTripStore(appContext, uid);
    }

    // ───────────────────────── 현재 여행 ─────────────────────────

    // 기기에 기억한 여행을 먼저 확인하고, 없거나 더 이상 멤버가 아니면 가장 최근에 참여한 여행을 고른다.
    // 참여한 여행이 하나도 없으면 결과가 null이다.
    @NonNull
    public Task<TripInfo> loadCurrentTrip() {
        return Tasks.call(IO, () -> {
            String uid = requireUid();
            CurrentTripStore store = store(uid);
            String saved = store.getTripId();
            if (saved != null) {
                TripInfo trip = readTripOrNull(saved);
                if (trip != null) {
                    TnLog.d(TnLog.TRIP, "현재 여행(저장값) 사용: " + trip.tripId);
                    return trip;
                }
                TnLog.w(TnLog.TRIP, "저장된 여행에 접근할 수 없어 초기화: " + saved);
                store.setTripId(null);
            }
            // 나간 여행(state=left)은 건너뛰고, 참여 중인 여행 중 가장 최근 것을 고른다.
            for (TripRef ref : readTripRefs(uid).active) {
                TripInfo trip = readTripOrNull(ref.tripId);
                if (trip != null) {
                    store.setTripId(trip.tripId);
                    TnLog.i(TnLog.TRIP, "현재 여행(최근 참여) 선택: " + trip.tripId);
                    return trip;
                }
            }
            TnLog.i(TnLog.TRIP, "참여한 여행 없음");
            return null;
        });
    }

    // 내 여행 목록(users/{uid}/tripRefs)을 참여 중 / 지난 그룹으로 나눈다.
    // 한 사람의 여행 수는 적으므로 한 번에 읽고 기기에서 나눈다(state가 없는 예전 문서는 참여 중).
    @NonNull
    public Task<TripLists> loadTripLists() {
        return Tasks.call(IO, () -> readTripRefs(requireUid()));
    }

    @NonNull
    private TripLists readTripRefs(@NonNull String uid) throws Exception {
        QuerySnapshot refs = Tasks.await(db.collection("users").document(uid)
                .collection("tripRefs")
                .orderBy("joinedAt", Query.Direction.DESCENDING)
                .get());
        List<TripRef> active = new ArrayList<>();
        List<TripRef> past = new ArrayList<>();
        for (DocumentSnapshot doc : refs.getDocuments()) {
            TripRef ref = new TripRef(doc);
            (ref.left ? past : active).add(ref);
        }
        // 지난 그룹은 최근에 나간 순서로 보여 준다.
        past.sort((a, b) -> Long.compare(b.leftAt, a.leftAt));
        TnLog.d(TnLog.TRIP, "여행 목록: 참여 중 " + active.size() + ", 지난 그룹 " + past.size());
        return new TripLists(active, past);
    }

    // 그룹 관리 화면에서 다른 그룹을 고르면 그 그룹을 현재 여행으로 기억한다.
    public void selectTrip(@NonNull String tripId) {
        FirebaseUser user = provider.getAuth().getCurrentUser();
        if (user == null) return;
        store(user.getUid()).setTripId(tripId);
        TnLog.i(TnLog.TRIP, "현재 여행 변경: " + tripId);
    }

    // 그룹 나가기. 서버가 멤버 목록과 내 여행 목록(state=left)을 한 번에 바꾼다.
    // 방장은 혼자 남았을 때만 나갈 수 있다(아니면 failed-precondition). 결과는 방장 uid(남은 멤버가 없으면 null).
    @NonNull
    public Task<String> leaveTrip(@NonNull String tripId) {
        return Tasks.call(IO, () -> {
            String uid = requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            HttpsCallableResult result = Tasks.await(TnLog.track(TnLog.TRIP, "leaveTrip",
                    functions.getHttpsCallable("leaveTrip").call(input)));
            CurrentTripStore store = store(uid);
            if (tripId.equals(store.getTripId())) store.setTripId(null);
            TnLog.i(TnLog.TRIP, "여행 나감: " + tripId);
            return stringField(result, "ownerId", null);
        });
    }

    // 여행 끝내기(방장, 종료일 0시부터). 서버가 completed로 바꾸고 통계·어워드를 확정한다.
    // 이미 끝난 여행이면 그대로 성공한다.
    @NonNull
    public Task<Void> endTrip(@NonNull String tripId) {
        return Tasks.call(IO, () -> {
            requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            Tasks.await(TnLog.track(TnLog.TRIP, "endTrip",
                    functions.getHttpsCallable("endTrip").call(input)));
            TnLog.i(TnLog.TRIP, "여행 끝냄: " + tripId);
            return null;
        });
    }

    // 홈의 '우리의 최근 순간': 그룹에 공유된 ready 사진 최신순(그룹 피드와 같은 쿼리).
    public static final class RecentPhoto {
        @NonNull public final String photoId;
        @NonNull public final String thumbnailPath;
        @NonNull public final String authorId;
        @NonNull public final String placeName;
        @NonNull public final String comment;
        public final long capturedAt;
        public final long likeCount;
        public final long commentCount;

        RecentPhoto(@NonNull DocumentSnapshot doc, @NonNull String thumbnailPath) {
            this.photoId = doc.getId();
            this.thumbnailPath = thumbnailPath;
            authorId = orEmpty(doc.getString("authorId"));
            placeName = orEmpty(doc.getString("placeName"));
            comment = orEmpty(doc.getString("comment"));
            com.google.firebase.Timestamp at = doc.getTimestamp("capturedAt");
            capturedAt = at == null ? 0L : at.toDate().getTime();
            Long likes = doc.getLong("likeCount");
            Long comments = doc.getLong("commentCount");
            likeCount = likes == null ? 0 : Math.max(0, likes);
            commentCount = comments == null ? 0 : Math.max(0, comments);
        }
    }

    // 멤버마다 그룹에 공유한 가장 최근 사진 한 장(홈의 멤버별 칸). 사진이 없는 멤버는 맵에 없다.
    // 색인: visibility · status · authorId · capturedAt desc
    @NonNull
    public Task<Map<String, RecentPhoto>> loadLatestPhotoByMember(@NonNull String tripId,
                                                                  @NonNull List<String> authorIds) {
        return Tasks.call(IO, () -> {
            requireUid();
            Map<String, Task<QuerySnapshot>> queries = new java.util.LinkedHashMap<>();
            for (String uid : authorIds) {
                queries.put(uid, db.collection("trips").document(tripId).collection("photos")
                        .whereEqualTo("visibility", "group")
                        .whereEqualTo("status", "ready")
                        .whereEqualTo("authorId", uid)
                        .orderBy("capturedAt", Query.Direction.DESCENDING)
                        .limit(3)
                        .get());
            }
            Map<String, RecentPhoto> latest = new HashMap<>();
            for (Map.Entry<String, Task<QuerySnapshot>> entry : queries.entrySet()) {
                try {
                    for (DocumentSnapshot doc : Tasks.await(entry.getValue()).getDocuments()) {
                        String thumb = doc.getString("thumbnailPath");
                        if (thumb == null || thumb.isEmpty()) continue;
                        latest.put(entry.getKey(), new RecentPhoto(doc, thumb));
                        break;
                    }
                } catch (Exception e) {
                    TnLog.w(TnLog.TRIP, "멤버 최근 사진 읽기 실패", e);
                }
            }
            return latest;
        });
    }

    // 여행 하나를 읽는다. 멤버가 아니거나 없으면 null.
    @NonNull
    public Task<TripInfo> loadTrip(@NonNull String tripId) {
        return Tasks.call(IO, () -> {
            requireUid();
            return readTripOrNull(tripId);
        });
    }

    // 여행 문서를 실시간으로 지켜본다(여행 끝내기 감지용). 화면이 멈출 때 remove()한다.
    @NonNull
    public ListenerRegistration listenTrip(@NonNull String tripId,
                                           @NonNull java.util.function.Consumer<TripInfo> onChange) {
        return db.collection("trips").document(tripId).addSnapshotListener((doc, error) -> {
            if (error != null) {
                TnLog.w(TnLog.TRIP, "여행 실시간 구독 실패: " + tripId, error);
                return;
            }
            if (doc != null && doc.exists()) onChange.accept(new TripInfo(doc));
        });
    }

    // 여행 통계·유형·어워드를 서버가 계산해 돌려준다(trips/{tripId}/stats/summary와 같은 내용).
    // 30초 안에 다시 부르면 저장된 값을 준다(cached=true). 필드 정의는 FirebaseControl/docs/backend.md.
    @NonNull
    @SuppressWarnings("unchecked")
    public Task<Map<String, Object>> refreshTripStats(@NonNull String tripId) {
        return Tasks.call(IO, () -> {
            requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            HttpsCallableResult result = Tasks.await(TnLog.track(TnLog.TRIP, "refreshTripStats",
                    functions.getHttpsCallable("refreshTripStats").call(input)));
            Object data = result.getData();
            return data instanceof Map ? (Map<String, Object>) data : new HashMap<>();
        });
    }

    @Nullable
    private TripInfo readTripOrNull(@NonNull String tripId) throws Exception {
        try {
            DocumentSnapshot doc = Tasks.await(db.collection("trips").document(tripId).get());
            return doc.exists() ? new TripInfo(doc) : null;
        } catch (Exception e) {
            Throwable cause = BackendErrors.unwrap(e);
            // 멤버가 아니거나 여행이 없으면 규칙이 거부한다 → 다른 여행으로 넘어간다.
            if (cause instanceof FirebaseFirestoreException
                    && ((FirebaseFirestoreException) cause).getCode()
                    == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                TnLog.w(TnLog.TRIP, "여행 읽기 거부(멤버 아님/없음): " + tripId);
                return null;
            }
            throw e;
        }
    }

    @NonNull
    public Task<List<MemberInfo>> loadMembers(@NonNull String tripId) {
        return Tasks.call(IO, () -> {
            QuerySnapshot snapshot = Tasks.await(db.collection("trips").document(tripId)
                    .collection("members")
                    .orderBy("joinedAt", Query.Direction.ASCENDING)
                    .get());
            TnLog.d(TnLog.TRIP, "멤버 " + snapshot.size() + "명: " + tripId);
            List<MemberInfo> members = new ArrayList<>();
            for (DocumentSnapshot doc : snapshot.getDocuments()) {
                members.add(new MemberInfo(doc));
            }
            return members;
        });
    }

    // 대표 이미지는 토큰 URL을 쓰지 않고 인증된 SDK로 받는다(backend.md).
    @NonNull
    public Task<byte[]> loadCover(@NonNull String coverImagePath) {
        return TnLog.track(TnLog.TRIP, "loadCover",
                storage.getReference().child(coverImagePath).getBytes(JpegEncoder.MAX_COVER_BYTES));
    }

    // ───────────────────────── 생성·가입 ─────────────────────────

    // tripId는 재시도 때 같은 값을 넘겨야 멱등하게 처리된다.
    @NonNull
    public Task<String> createTrip(@NonNull String tripId, @NonNull String name,
                                   long startAt, long endAt, @NonNull String timeZone) {
        return Tasks.call(IO, () -> {
            String uid = requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            input.put("name", name);
            input.put("startAt", startAt);
            input.put("endAt", endAt);
            input.put("timeZone", timeZone);
            HttpsCallableResult result = Tasks.await(TnLog.track(TnLog.TRIP, "createTrip",
                    functions.getHttpsCallable("createTrip").call(input)));
            String created = stringField(result, "tripId", tripId);
            store(uid).setTripId(created);
            TnLog.i(TnLog.TRIP, "여행 생성 완료: " + created);
            return created;
        });
    }

    // 방장만 가능. Storage에 올린 뒤 updateTrip으로 대표 이미지를 지정한다.
    // assetId는 재시도에도 같은 값을 쓴다. 이미 올라간 파일은 덮어쓸 수 없으므로 건너뛴다.
    @NonNull
    public Task<String> setCover(@NonNull String tripId, @NonNull String assetId, @NonNull byte[] jpeg) {
        return Tasks.call(IO, () -> {
            requireUid();
            String path = "trips/" + tripId + "/covers/" + assetId + ".jpg";
            StorageReference ref = storage.getReference().child(path);
            TnLog.d(TnLog.TRIP, "대표 이미지 업로드: " + path + " (" + jpeg.length + "B)");
            StorageUploads.putIfAbsent(ref, jpeg, jpegMetadata());
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            input.put("coverImagePath", path);
            Tasks.await(TnLog.track(TnLog.TRIP, "updateTrip(cover)",
                    functions.getHttpsCallable("updateTrip").call(input)));
            return path;
        });
    }

    @NonNull
    public Task<Invite> createInvite(@NonNull String tripId) {
        return Tasks.call(IO, () -> {
            String uid = requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            HttpsCallableResult result = Tasks.await(TnLog.track(TnLog.TRIP, "createInvite",
                    functions.getHttpsCallable("createInvite").call(input)));
            Map<?, ?> data = (Map<?, ?>) result.getData();
            String code = data == null ? null : (String) data.get("code");
            Object expires = data == null ? null : data.get("expiresAt");
            if (code == null || !(expires instanceof Number)) {
                throw new BackendErrors.UserFacingException("초대 코드를 받지 못했어요. 다시 시도해 주세요.");
            }
            Invite invite = new Invite(code, ((Number) expires).longValue());
            store(uid).saveInvite(tripId, invite.code, invite.expiresAt);
            return invite;
        });
    }

    // 기기에 저장해 둔 초대 코드가 아직 유효하면 돌려준다. 다시 발급하면 이전 코드가 무효가 되므로
    // 화면을 열 때마다 자동으로 발급하지 않는다.
    @Nullable
    public Invite cachedInvite(@NonNull String tripId) {
        FirebaseUser user = provider.getAuth().getCurrentUser();
        if (user == null) return null;
        CurrentTripStore store = store(user.getUid());
        String code = store.getInviteCode(tripId);
        long expiresAt = store.getInviteExpiresAt(tripId);
        if (!InviteCodes.isValid(code) || expiresAt <= ServerClock.now()) return null;
        return new Invite(code, expiresAt);
    }

    @NonNull
    public Task<String> joinTrip(@NonNull String code) {
        return Tasks.call(IO, () -> {
            String uid = requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("code", code);
            HttpsCallableResult result = Tasks.await(TnLog.track(TnLog.TRIP, "joinTrip",
                    functions.getHttpsCallable("joinTrip").call(input)));
            String tripId = stringField(result, "tripId", null);
            if (tripId == null) {
                throw new BackendErrors.UserFacingException("여행 정보를 받지 못했어요. 다시 시도해 주세요.");
            }
            store(uid).setTripId(tripId);
            TnLog.i(TnLog.TRIP, "여행 참여 완료: " + tripId);
            return tripId;
        });
    }

    // ───────────────────────── helpers ─────────────────────────

    @NonNull
    static StorageMetadata jpegMetadata() {
        return new StorageMetadata.Builder().setContentType("image/jpeg").build();
    }

    @Nullable
    private static String stringField(@NonNull HttpsCallableResult result, @NonNull String key,
                                      @Nullable String fallback) {
        Object data = result.getData();
        if (data instanceof Map) {
            Object value = ((Map<?, ?>) data).get(key);
            if (value instanceof String) return (String) value;
        }
        return fallback;
    }

    @NonNull
    private static String orEmpty(@Nullable String value) {
        return value == null ? "" : value;
    }

    private static long millis(@Nullable Timestamp timestamp) {
        return timestamp == null ? 0L : timestamp.toDate().getTime();
    }
}
