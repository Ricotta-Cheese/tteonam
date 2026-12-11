package com.example.tteonam.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.location.Address;
import android.location.Geocoder;
import android.util.LruCache;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.GeoPoint;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.HttpsCallableResult;
import com.google.firebase.storage.FirebaseStorage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

// 17 둘러보기 + 회고록 공개.
//   공유 동의: trips/{tripId}/publishConsents/{uid} {agreed, updatedAt} (멤버 전원이 동의해야 공개 가능)
//   공개 상태·공개·공개 취소: getPublicationStatus / publishRetrospective / unpublishRetrospective
//   공개 글: publicRetrospectives/{id} (status == 'published'만 읽힘), 좋아요 likes/{uid}
//   저장함: users/{uid}/bookmarks/{publicationId}
//   공개 사진: publicRetrospectives/{id}/{assetId}.jpg, 썸네일 {assetId}_t.jpg
// 계약: FirebaseControl/functions/src/explore.ts, docs/plan-17-explore.md
public final class ExploreRepository {

    private static final ExecutorService IO = Executors.newCachedThreadPool();
    public static final String COLLECTION = "publicRetrospectives";
    public static final int PAGE_SIZE = 20;
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    private static final int DETAIL_LONG_SIDE = 1440;
    // 큰 사진은 몇 장만 기억한다(썸네일은 RetroRepository 캐시를 같이 쓴다).
    private static final LruCache<String, Bitmap> IMAGES = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private final Context appContext;
    private final FirebaseProvider provider;
    private final FirebaseFirestore db;
    private final FirebaseStorage storage;
    private final FirebaseFunctions functions;

    public ExploreRepository(@NonNull Context context) {
        appContext = context.getApplicationContext();
        provider = FirebaseProvider.get(context);
        db = provider.getFirestore();
        storage = provider.getStorage();
        functions = provider.getFunctions();
    }

    @Nullable
    public String currentUid() {
        FirebaseUser user = provider.getAuth().getCurrentUser();
        return user == null ? null : user.getUid();
    }

    // ───────────────────────── 공유 동의 ─────────────────────────

    // 내 동의 값. 아직 답하지 않았으면 null.
    @NonNull
    public Task<Boolean> loadMyConsent(@NonNull String tripId) {
        String uid = currentUid();
        if (uid == null) return Tasks.forResult(null);
        return db.collection("trips").document(tripId).collection("publishConsents").document(uid).get()
                .continueWith(task -> {
                    if (!task.isSuccessful()) return null;
                    Boolean agreed = task.getResult().getBoolean("agreed");
                    return agreed;
                });
    }

    @NonNull
    public Task<Void> setConsent(@NonNull String tripId, boolean agreed) {
        String uid = currentUid();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요해요"));
        Map<String, Object> data = new HashMap<>();
        data.put("agreed", agreed);
        data.put("updatedAt", FieldValue.serverTimestamp());
        return db.collection("trips").document(tripId).collection("publishConsents").document(uid).set(data);
    }

    // ───────────────────────── 공개 상태·공개·공개 취소 ─────────────────────────

    public static final class Status {
        public final int memberCount;
        public final int agreedCount;
        public final boolean allAgreed;
        @Nullable public final Boolean myConsent;
        @Nullable public final String publicationId;
        @Nullable public final String publicationStatus;   // published | hidden
        public final long likeCount;
        public final boolean anonymous;

        Status(@NonNull Map<?, ?> data) {
            memberCount = intOf(data.get("memberCount"));
            agreedCount = intOf(data.get("agreedCount"));
            allAgreed = Boolean.TRUE.equals(data.get("allAgreed"));
            Object mine = data.get("myConsent");
            myConsent = mine instanceof Boolean ? (Boolean) mine : null;
            Object pub = data.get("publication");
            Map<?, ?> p = pub instanceof Map ? (Map<?, ?>) pub : null;
            publicationId = p != null && p.get("publicationId") instanceof String
                    ? (String) p.get("publicationId") : null;
            publicationStatus = p != null && p.get("status") instanceof String ? (String) p.get("status") : null;
            likeCount = p != null ? intOf(p.get("likeCount")) : 0;
            anonymous = p != null && Boolean.TRUE.equals(p.get("anonymous"));
        }

        public boolean isPublished() {
            return "published".equals(publicationStatus);
        }
    }

    @NonNull
    public Task<Status> loadStatus(@NonNull String tripId) {
        return call("getPublicationStatus", map("tripId", tripId), 30)
                .continueWith(task -> new Status(asMap(task.getResult().getData())));
    }

    // mode: "story"(AI 글, 기본) | "chapters"(질문·답변). 국가는 앱이 사진 위치로 정한다.
    @NonNull
    public Task<String> publish(@NonNull String tripId, @NonNull String retroId, @NonNull String mode,
                                boolean anonymous) {
        return Tasks.call(IO, () -> detectCountry(tripId))
                .continueWithTask(country -> {
                    Map<String, Object> input = map("tripId", tripId);
                    input.put("retroId", retroId);
                    input.put("mode", mode);
                    input.put("anonymous", anonymous);
                    input.put("country", country.isSuccessful() ? country.getResult() : "ZZ");
                    return call("publishRetrospective", input, 120);
                })
                .continueWith(task -> {
                    Object id = asMap(task.getResult().getData()).get("publicationId");
                    return id instanceof String ? (String) id : "";
                });
    }

    @NonNull
    public Task<Void> unpublish(@NonNull String tripId) {
        return call("unpublishRetrospective", map("tripId", tripId), 60).continueWith(task -> {
            task.getResult();
            return null;
        });
    }

    // 내 그룹 공유 사진 중 위치를 공유한 사진 몇 장의 국가를 세어 가장 많은 국가를 고른다.
    // 위치가 없으면 여행 시간대로 짐작하고, 그래도 모르면 ZZ(기타).
    @NonNull
    String detectCountry(@NonNull String tripId) throws Exception {
        String uid = currentUid();
        Map<String, Integer> votes = new HashMap<>();
        if (uid != null && Geocoder.isPresent()) {
            QuerySnapshot photos = Tasks.await(db.collection("trips").document(tripId).collection("photos")
                    .whereEqualTo("authorId", uid)
                    .whereEqualTo("status", "ready")
                    .orderBy("capturedAt", Query.Direction.DESCENDING)
                    .limit(20).get(), 20, TimeUnit.SECONDS);
            Geocoder geocoder = new Geocoder(appContext, Locale.KOREA);
            int looked = 0;
            for (DocumentSnapshot doc : photos.getDocuments()) {
                GeoPoint point = doc.getGeoPoint("location");
                if (point == null || looked >= 5) continue;
                looked++;
                try {
                    @SuppressWarnings("deprecation")
                    List<Address> found = geocoder.getFromLocation(point.getLatitude(), point.getLongitude(), 1);
                    if (found != null && !found.isEmpty() && found.get(0).getCountryCode() != null) {
                        String code = found.get(0).getCountryCode().toUpperCase(Locale.ROOT);
                        Integer n = votes.get(code);
                        votes.put(code, n == null ? 1 : n + 1);
                    }
                } catch (Exception e) {
                    TnLog.d(TnLog.RETRO, "국가 찾기 실패", e);
                }
            }
        }
        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : votes.entrySet()) {
            if (e.getValue() > bestCount) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        if (best != null && best.matches("[A-Z]{2}")) return best;
        DocumentSnapshot trip = Tasks.await(db.collection("trips").document(tripId).get(), 20, TimeUnit.SECONDS);
        return countryFromTimeZone(trip.getString("timeZone"));
    }

    @NonNull
    static String countryFromTimeZone(@Nullable String timeZone) {
        if (timeZone == null) return "ZZ";
        switch (timeZone) {
            case "Asia/Seoul": return "KR";
            case "Asia/Tokyo": return "JP";
            case "Asia/Shanghai": return "CN";
            case "Asia/Taipei": return "TW";
            case "Asia/Hong_Kong": return "HK";
            case "Asia/Bangkok": return "TH";
            case "Asia/Ho_Chi_Minh": return "VN";
            case "Asia/Singapore": return "SG";
            case "Europe/London": return "GB";
            case "Europe/Paris": return "FR";
            case "Australia/Sydney": return "AU";
            case "America/New_York": case "America/Chicago": case "America/Denver":
            case "America/Los_Angeles": case "Pacific/Honolulu": return "US";
            default: return "ZZ";
        }
    }

    // 국가 코드 → 한국어 이름 (ZZ는 기타)
    @NonNull
    public static String countryName(@Nullable String code) {
        if (code == null || !code.matches("[A-Z]{2}") || "ZZ".equals(code)) return "기타";
        String name = new Locale("", code).getDisplayCountry(Locale.KOREAN);
        return name.isEmpty() ? code : name;
    }

    // ───────────────────────── 공개 글 ─────────────────────────

    public static final class Post {
        @NonNull public final String id;
        @NonNull public final String title;
        @NonNull public final String authorName;   // 빈 문자열이면 익명
        @NonNull public final String country;
        @NonNull public final String month;        // 2026-12
        public final int nights;
        public final int memberCount;
        @Nullable public final String typeLabel;
        @Nullable public final String coverAssetId;
        @NonNull public final String mode;
        public final long likeCount;
        @NonNull public final List<Block> blocks;

        Post(@NonNull DocumentSnapshot doc) {
            id = doc.getId();
            title = orEmpty(doc.getString("title"));
            authorName = Boolean.TRUE.equals(doc.getBoolean("anonymous")) ? "" : orEmpty(doc.getString("authorName"));
            country = orEmpty(doc.getString("country"));
            month = orEmpty(doc.getString("month"));
            nights = intOf(doc.get("nights"));
            memberCount = intOf(doc.get("memberCount"));
            typeLabel = doc.getString("typeLabel");
            coverAssetId = doc.getString("coverAssetId");
            mode = orEmpty(doc.getString("mode"));
            Long likes = doc.getLong("likeCount");
            likeCount = likes == null ? 0 : Math.max(0, likes);
            List<Block> parsed = new ArrayList<>();
            Object raw = doc.get("blocks");
            if (raw instanceof List) {
                for (Object item : (List<?>) raw) {
                    if (!(item instanceof Map)) continue;
                    Map<?, ?> b = (Map<?, ?>) item;
                    Object type = b.get("type");
                    if ("image".equals(type) && b.get("assetId") instanceof String) {
                        parsed.add(new Block("image", (String) b.get("assetId")));
                    } else if (("text".equals(type) || "question".equals(type)) && b.get("text") instanceof String) {
                        parsed.add(new Block((String) type, (String) b.get("text")));
                    }
                }
            }
            blocks = parsed;
        }

        // "대한민국 · 2026년 12월 · 1박 2일 · 3명"
        @NonNull
        public String metaLine() {
            StringBuilder s = new StringBuilder(countryName(country));
            if (month.matches("\\d{4}-\\d{2}")) {
                s.append(" · ").append(month, 0, 4).append("년 ")
                        .append(Integer.parseInt(month.substring(5))).append("월");
            }
            s.append(" · ").append(nights <= 0 ? "당일" : nights + "박 " + (nights + 1) + "일");
            if (memberCount > 0) s.append(" · ").append(memberCount).append("명");
            return s.toString();
        }

        @Nullable
        public String coverThumbPath() {
            return coverAssetId == null ? null : thumbPath(id, coverAssetId);
        }
    }

    public static final class Block {
        @NonNull public final String type;   // text | question | image
        @NonNull public final String value;  // 글 또는 assetId

        Block(@NonNull String type, @NonNull String value) {
            this.type = type;
            this.value = value;
        }
    }

    public static final class Page {
        @NonNull public final List<Post> posts;
        @Nullable public final DocumentSnapshot last;

        Page(@NonNull List<Post> posts, @Nullable DocumentSnapshot last) {
            this.posts = posts;
            this.last = last;
        }
    }

    // sort: "popular"(좋아요 순) | "latest"(최신). country가 null이면 전체.
    @NonNull
    public Task<Page> loadFeed(@NonNull String sort, @Nullable String country, @Nullable DocumentSnapshot after) {
        Query q = db.collection(COLLECTION).whereEqualTo("status", "published");
        if (country != null) q = q.whereEqualTo("country", country);
        q = "popular".equals(sort)
                ? q.orderBy("likeCount", Query.Direction.DESCENDING)
                : q.orderBy("publishedAt", Query.Direction.DESCENDING);
        if (after != null) q = q.startAfter(after);
        return q.limit(PAGE_SIZE).get().continueWith(task -> {
            QuerySnapshot snap = task.getResult();
            List<Post> posts = new ArrayList<>();
            for (DocumentSnapshot doc : snap.getDocuments()) posts.add(new Post(doc));
            List<DocumentSnapshot> docs = snap.getDocuments();
            return new Page(posts, docs.isEmpty() ? null : docs.get(docs.size() - 1));
        });
    }

    // 저장함: 저장한 순서(최근 먼저). 공개가 취소·숨겨진 글은 건너뛴다.
    @NonNull
    public Task<List<Post>> loadBookmarks() {
        return Tasks.call(IO, () -> {
            String uid = currentUid();
            List<Post> posts = new ArrayList<>();
            if (uid == null) return posts;
            QuerySnapshot marks = Tasks.await(db.collection("users").document(uid).collection("bookmarks")
                    .orderBy("createdAt", Query.Direction.DESCENDING).limit(50).get(), 20, TimeUnit.SECONDS);
            List<Task<DocumentSnapshot>> reads = new ArrayList<>();
            for (DocumentSnapshot mark : marks.getDocuments()) {
                reads.add(db.collection(COLLECTION).document(mark.getId()).get());
            }
            for (Task<DocumentSnapshot> read : reads) {
                try {
                    DocumentSnapshot doc = Tasks.await(read, 20, TimeUnit.SECONDS);
                    if (doc.exists()) posts.add(new Post(doc));
                } catch (Exception e) {
                    // 숨김·공개 취소된 글은 규칙상 읽을 수 없다.
                }
            }
            return posts;
        });
    }

    @NonNull
    public Task<Post> loadPost(@NonNull String publicationId) {
        return db.collection(COLLECTION).document(publicationId).get().continueWith(task -> {
            DocumentSnapshot doc = task.getResult();
            if (!doc.exists()) throw new IllegalStateException("공개가 취소된 회고록이에요");
            return new Post(doc);
        });
    }

    // [내가 좋아요 했는지, 저장했는지]
    @NonNull
    public Task<boolean[]> loadMyReactions(@NonNull String publicationId) {
        String uid = currentUid();
        if (uid == null) return Tasks.forResult(new boolean[]{false, false});
        Task<DocumentSnapshot> like = db.collection(COLLECTION).document(publicationId)
                .collection("likes").document(uid).get();
        Task<DocumentSnapshot> mark = db.collection("users").document(uid)
                .collection("bookmarks").document(publicationId).get();
        return Tasks.whenAllComplete(like, mark).continueWith(t -> new boolean[]{
                like.isSuccessful() && like.getResult().exists(),
                mark.isSuccessful() && mark.getResult().exists()});
    }

    @NonNull
    public Task<Void> setLiked(@NonNull String publicationId, boolean liked) {
        String uid = currentUid();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요해요"));
        com.google.firebase.firestore.DocumentReference ref = db.collection(COLLECTION).document(publicationId)
                .collection("likes").document(uid);
        return liked ? ref.set(map("createdAt", FieldValue.serverTimestamp())) : ref.delete();
    }

    @NonNull
    public Task<Void> setBookmarked(@NonNull String publicationId, boolean bookmarked) {
        String uid = currentUid();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요해요"));
        com.google.firebase.firestore.DocumentReference ref = db.collection("users").document(uid)
                .collection("bookmarks").document(publicationId);
        return bookmarked ? ref.set(map("createdAt", FieldValue.serverTimestamp())) : ref.delete();
    }

    // ───────────────────────── 사진 ─────────────────────────

    @NonNull
    public static String thumbPath(@NonNull String publicationId, @NonNull String assetId) {
        return COLLECTION + "/" + publicationId + "/" + assetId + "_t.jpg";
    }

    @NonNull
    public static String imagePath(@NonNull String publicationId, @NonNull String assetId) {
        return COLLECTION + "/" + publicationId + "/" + assetId + ".jpg";
    }

    @Nullable
    public static Bitmap cachedImage(@NonNull String path) {
        return IMAGES.get(path);
    }

    // 상세용 큰 사진: 긴 변 1440px 안팎으로 줄여 디코딩한다.
    @NonNull
    public Task<Bitmap> loadImage(@NonNull String path) {
        Bitmap cached = IMAGES.get(path);
        if (cached != null) return Tasks.forResult(cached);
        return Tasks.call(IO, () -> {
            byte[] bytes = Tasks.await(storage.getReference().child(path).getBytes(MAX_IMAGE_BYTES));
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= DETAIL_LONG_SIDE) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (bitmap == null) throw new IllegalStateException("사진을 읽지 못했어요");
            IMAGES.put(path, bitmap);
            return bitmap;
        });
    }

    // ───────────────────────── helpers ─────────────────────────

    @NonNull
    private Task<HttpsCallableResult> call(@NonNull String name, @NonNull Map<String, Object> input, long seconds) {
        return TnLog.track(TnLog.RETRO, name,
                functions.getHttpsCallable(name).withTimeout(seconds, TimeUnit.SECONDS).call(input));
    }

    @NonNull
    private static Map<String, Object> map(@NonNull String key, @NonNull Object value) {
        Map<String, Object> m = new HashMap<>();
        m.put(key, value);
        return m;
    }

    @NonNull
    private static Map<?, ?> asMap(@Nullable Object data) {
        return data instanceof Map ? (Map<?, ?>) data : new HashMap<>();
    }

    private static int intOf(@Nullable Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    @NonNull
    private static String orEmpty(@Nullable String value) {
        return value == null ? "" : value;
    }
}
