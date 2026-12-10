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
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.functions.FirebaseFunctions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// 07 앨범 · 08 사진 상세에서 쓰는 서버 접근 (박이든)
//  - 내 여행 목록: Firestore 직접 읽기 (users/{uid}/tripRefs -> trips/{tripId})
//  - 사진 공유 범위 변경 / 사진 삭제: 서버 함수 setPhotoVisibility / deletePhoto (us-west1)
// 결과는 모두 Task로 돌려준다 (호출한 화면에서 addOnSuccessListener / addOnFailureListener)
public final class AlbumRepository {

    private static final ExecutorService IO = Executors.newCachedThreadPool();

    private final Context appContext;
    private final FirebaseProvider provider;
    private final FirebaseFirestore db;
    private final FirebaseFunctions functions;

    public AlbumRepository(@NonNull Context context) {
        appContext = context.getApplicationContext();
        provider = FirebaseProvider.get(context);
        db = provider.getFirestore();
        functions = provider.getFunctions();
    }

    @NonNull
    private String requireUid() throws Exception {
        FirebaseUser user = provider.getAuth().getCurrentUser();
        if (user == null) {
            throw new BackendErrors.UserFacingException("로그인이 필요해요. 다시 로그인해 주세요.");
        }
        // 기기 시계가 틀려 만료된 토큰을 보내지 않도록 서버 시각 기준으로 확인 (TripRepository와 같은 방식)
        ServerClock.ensureFreshToken(provider.getAuth());
        return user.getUid();
    }

    // ───────────────────────── 내 여행 목록 ─────────────────────────

    // 내가 참여한 여행 전체 (최근에 참여한 순서). 나간 여행 등 읽을 수 없는 여행은 건너뛴다
    @NonNull
    public Task<List<TripRepository.TripInfo>> loadMyTrips() {
        return Tasks.call(IO, () -> {
            String uid = requireUid();

            // orderBy("joinedAt")를 쓰면 그 필드가 없는 문서는 결과에서 빠진다 -> 전부 받고 앱에서 정렬
            QuerySnapshot refs = Tasks.await(db.collection("users").document(uid)
                    .collection("tripRefs")
                    .get());
            List<DocumentSnapshot> refDocs = new ArrayList<>(refs.getDocuments());
            refDocs.sort((a, b) -> Long.compare(joinedAt(b), joinedAt(a)));   // 최근 참여가 앞

            LinkedHashSet<String> tripIds = new LinkedHashSet<>();
            // 기기에 저장된 "진행 중인 여행"(여행 만들기·참여 때 저장됨)이 tripRefs에 없어도 보이게 맨 앞에
            String current = new CurrentTripStore(appContext, uid).getTripId();
            if (current != null) tripIds.add(current);
            for (DocumentSnapshot ref : refDocs) {
                if ("left".equals(ref.getString("state"))) continue;   // 나간 여행은 규칙상 못 읽으니 건너뜀 (지난 그룹)
                tripIds.add(ref.getId());
            }

            List<TripRepository.TripInfo> trips = new ArrayList<>();
            for (String tripId : tripIds) {
                TripRepository.TripInfo trip = readTripOrNull(tripId);
                if (trip != null) trips.add(trip);
            }
            TnLog.d(TnLog.TRIP, "내 여행 목록: " + trips.size() + "개 (tripRefs " + refs.size()
                    + "개, 진행 중 여행 " + (current == null ? "없음" : TnLog.shortId(current)) + ")");
            return trips;
        });
    }

    // tripRefs 문서의 참여 시각 (필드가 없거나 형식이 다르면 0 -> 맨 뒤)
    private static long joinedAt(@NonNull DocumentSnapshot ref) {
        Object value = ref.get("joinedAt");
        return (value instanceof Timestamp) ? ((Timestamp) value).toDate().getTime() : 0L;
    }

    @Nullable
    private TripRepository.TripInfo readTripOrNull(@NonNull String tripId) throws Exception {
        try {
            DocumentSnapshot doc = Tasks.await(db.collection("trips").document(tripId).get());
            return doc.exists() ? new TripRepository.TripInfo(doc) : null;
        } catch (Exception e) {
            Throwable cause = BackendErrors.unwrap(e);
            // 멤버가 아니거나(나간 여행) 여행이 없으면 규칙이 거부한다 -> 목록에서 뺀다
            if (cause instanceof FirebaseFirestoreException
                    && ((FirebaseFirestoreException) cause).getCode()
                    == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                TnLog.w(TnLog.TRIP, "여행 읽기 거부(멤버 아님/없음): " + tripId);
                return null;
            }
            throw e;
        }
    }

    // ───────────────────────── 사진 (서버 함수) ─────────────────────────

    // 사진 그룹 공유 ON/OFF (작성자만)
    // visibility: PhotoDocument.VISIBILITY_GROUP("group") / VISIBILITY_PRIVATE("private")
    // TODO: 입력 이름(tripId, photoId, visibility)은 finalizePhoto와 같은 형식으로 가정 -> 서버 명세로 확인
    @NonNull
    public Task<Void> setPhotoVisibility(@NonNull String tripId, @NonNull String photoId,
                                         @NonNull String visibility) {
        return Tasks.call(IO, () -> {
            requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            input.put("photoId", photoId);
            input.put("visibility", visibility);
            Tasks.await(TnLog.track(TnLog.IMAGE, "setPhotoVisibility",
                    functions.getHttpsCallable("setPhotoVisibility").call(input)));
            TnLog.i(TnLog.IMAGE, "공유 범위 변경: photo=" + photoId + " -> " + visibility);
            return null;
        });
    }

    // 사진 삭제: 서버가 원본·썸네일·태그·댓글·좋아요를 모두 지운다 (되돌릴 수 없음)
    // TODO: 입력 이름(tripId, photoId)은 finalizePhoto와 같은 형식으로 가정 -> 서버 명세로 확인
    @NonNull
    public Task<Void> deletePhoto(@NonNull String tripId, @NonNull String photoId) {
        return Tasks.call(IO, () -> {
            requireUid();
            Map<String, Object> input = new HashMap<>();
            input.put("tripId", tripId);
            input.put("photoId", photoId);
            Tasks.await(TnLog.track(TnLog.IMAGE, "deletePhoto",
                    functions.getHttpsCallable("deletePhoto").call(input)));
            TnLog.i(TnLog.IMAGE, "사진 삭제: photo=" + photoId);
            return null;
        });
    }
}
