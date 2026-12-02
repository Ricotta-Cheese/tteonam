package com.example.tteonam;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Toast;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.FirebaseProvider;
import com.example.tteonam.databinding.ActivityAlbumBinding;
import com.example.tteonam.databinding.ItemAlbumHeaderBinding;
import com.example.tteonam.databinding.ItemPhotoBinding;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.storage.FirebaseStorage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TimeZone;

public class AlbumActivity extends AuthenticatedActivity {
    private static final String TAG = "tn";

    // Intent로 받는 값 이름 (AlbumChoiceActivity에서 보냄)
    public static final String EXTRA_TRIP_ID = "trip_id";
    public static final String EXTRA_TRIP_NAME = "trip_name";
    public static final String EXTRA_TRIP_TIME_ZONE = "trip_time_zone";

    // 미업로드 사진 판정
    public static final String EXTRA_TRIP_END_AT = "trip_end_at";
    public static final String EXTRA_TRIP_START_AT = "trip_start_at";

    // 보기 모드 (버튼 4개)
    private static final int MODE_ALL = 0;
    private static final int MODE_MINE = 1;
    private static final int MODE_LOCATION = 2;
    private static final int MODE_UNUPLOADED = 3;

    private static final int GRID_COLUMNS = 3;
    // TODO: 끝까지 스크롤하면 더 받기 (startAfter)
    private static final int PAGE_SIZE = 60;

    private String tripId;
    private String tripName;
    private String tripTimeZone;
    private long tripStartAt;
    private long tripEndAt;
    private String uid;

    private ActivityAlbumBinding binding;

    private FirebaseFirestore fireStore;
    private FirebaseStorage firebaseStorage;

    private AlbumAdapter albumAdapter;
    private int mode = MODE_ALL;

    // 버튼을 연달아 누르면 늦게 도착한 예전 결과는 버리기 위한 번호
    private int requestSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) {   // 로그인 안 돼 있으면 LoginActivity로 이동
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityAlbumBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        fireStore = FirebaseProvider.get(this).getFirestore();
        firebaseStorage = FirebaseProvider.get(this).getStorage();

        FirebaseUser user = FirebaseProvider.get(this).getAuth().getCurrentUser();
        uid = (user != null) ? user.getUid() : null;

        tripId = getIntent().getStringExtra(EXTRA_TRIP_ID);
        tripName = getIntent().getStringExtra(EXTRA_TRIP_NAME);
        tripTimeZone = getIntent().getStringExtra(EXTRA_TRIP_TIME_ZONE);
        tripStartAt = getIntent().getLongExtra(EXTRA_TRIP_START_AT, 0L);
        tripEndAt = getIntent().getLongExtra(EXTRA_TRIP_END_AT, 0L);
        if (tripId == null || uid == null) {
            Toast.makeText(this, "여행을 먼저 선택해 주세요", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        Log.d(TAG, "album act: " + tripName + " (" + tripId + ")");

        setPhotoList();
        setListeners();

        setMode(MODE_ALL);
    }

    // ───────────────────────── init ─────────────────────────

    private void setPhotoList() {
        albumAdapter = new AlbumAdapter(photo -> openPhotoDetail(photo), photo -> onPhotoLongClick(photo));

        GridLayoutManager layoutManager = new GridLayoutManager(this, GRID_COLUMNS);
        layoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return albumAdapter.getItemViewType(position) == AlbumItem.TYPE_HEADER ? GRID_COLUMNS : 1;
            }
        });

        binding.photoList.setLayoutManager(layoutManager);
        binding.photoList.setAdapter(albumAdapter);
    }

    private void setListeners() {
        binding.allAlbumButton.setOnClickListener(v -> setMode(MODE_ALL));
        binding.myAlbumButton.setOnClickListener(v -> setMode(MODE_MINE));
        binding.locationAlbumButton.setOnClickListener(v -> setMode(MODE_LOCATION));
        binding.unuploadedAlbumButton.setOnClickListener(v -> setMode(MODE_UNUPLOADED));
    }

    // ───────────────────────── mode ─────────────────────────

    private void setMode(int newMode) {
        mode = newMode;
        int seq = ++requestSeq;
        Log.d(TAG, "album act mode: " + newMode);

        switch (newMode) {
            case MODE_ALL:
                loadGroupPhotos(seq, false);
                break;
            case MODE_MINE:
                loadMyPhotos(seq);
                break;
            case MODE_LOCATION:
                loadGroupPhotos(seq, true);
                break;
            case MODE_UNUPLOADED:
                loadUnuploadedPhotos(seq);
                break;
        }
    }

    // ───────────────────────── query ─────────────────────────

    private CollectionReference photosRef() {
        return fireStore.collection("trips").document(tripId).collection("photos");
    }

    // 전체 / 장소별: 그룹에 공유된 업로드 완료 사진
    // 보안 규칙상 조건 없이 photos 전체를 읽으면 거부됨 -> visibility, status 조건 필수
    private void loadGroupPhotos(int seq, boolean byPlace) {
        photosRef()
                .whereEqualTo("visibility", PhotoDocument.VISIBILITY_GROUP)
                .whereEqualTo("status", PhotoDocument.STATUS_READY)
                .orderBy("capturedAt", Query.Direction.DESCENDING)
                .limit(PAGE_SIZE)
                .get()
                .addOnSuccessListener(this, snapshot -> {
                    if (seq != requestSeq) return;   // 그사이 다른 버튼을 누름
                    List<AlbumPhoto> photos = toAlbumPhotos(snapshot, false);
                    Log.d(TAG, "album act 그룹 사진: " + photos.size() + "장");
                    showItems(byPlace ? groupByPlace(photos) : groupByDate(photos));
                })
                .addOnFailureListener(this, e -> onLoadFailed(seq, e));
    }

    // 내 사진: 나만 보기 포함, 아직 업로드 중인 건 앱에서 거름
    private void loadMyPhotos(int seq) {
        photosRef()
                .whereEqualTo("authorId", uid)
                .orderBy("capturedAt", Query.Direction.DESCENDING)
                .limit(PAGE_SIZE)
                .get()
                .addOnSuccessListener(this, snapshot -> {
                    if (seq != requestSeq) return;
                    List<AlbumPhoto> photos = toAlbumPhotos(snapshot, true);
                    Log.d(TAG, "album act 내 사진: " + photos.size() + "장");
                    showItems(groupByDate(photos));
                })
                .addOnFailureListener(this, e -> onLoadFailed(seq, e));
    }

    // 미업로드: Room에 남아 있는 사진 (업로드가 끝나면 PhotoUploader가 Room에서 지움)
    // 이 여행으로 공유하다 만 사진 + 여행 기간에 찍었는데 아직 여행이 안 정해진 사진
    private void loadUnuploadedPhotos(int seq) {
        PhotoDB.dbExecutor.execute(() -> {
            List<Photo> locals = PhotoDB.get(this).photoDao().findUnuploadedForTrip(tripId, tripStartAt, tripEndAt);
            List<AlbumPhoto> photos = new ArrayList<>();
            for (Photo local : locals) {
                photos.add(AlbumPhoto.fromLocal(local));
            }
            runOnUiThread(() -> {
                if (seq != requestSeq || isFinishing() || isDestroyed()) return;
                Log.d(TAG, "album act 미업로드 사진: " + photos.size() + "장");
                showItems(groupByDate(photos));
            });
        });
    }

    private List<AlbumPhoto> toAlbumPhotos(QuerySnapshot snapshot, boolean onlyReady) {
        List<AlbumPhoto> photos = new ArrayList<>();
        for (DocumentSnapshot document : snapshot.getDocuments()) {
            try {
                PhotoDocument doc = PhotoDocument.fromSnapshot(document);
                if (onlyReady && !PhotoDocument.STATUS_READY.equals(doc.getStatus())) continue;
                photos.add(AlbumPhoto.fromServer(document.getId(), doc));
            } catch (Exception e) {   // 필드가 빠진 문서 등은 건너뜀
                Log.d(TAG, "album act 사진 문서 읽기 실패: " + document.getId(), e);
            }
        }
        return photos;
    }

    private void onLoadFailed(int seq, Exception e) {
        if (seq != requestSeq) return;
        Log.d(TAG, "album act 사진 불러오기 실패", e);

        // 쿼리에 필요한 복합 인덱스가 서버에 없으면 FAILED_PRECONDITION (메시지에 인덱스 만드는 링크가 있음)
        if (e instanceof FirebaseFirestoreException
                && ((FirebaseFirestoreException) e).getCode() == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
            Log.d(TAG, "album act 인덱스 필요: " + e.getMessage());
        }
        Toast.makeText(this, "서버에서 사진을 불러오지 못했어요", Toast.LENGTH_SHORT).show();
        showItems(new ArrayList<>());
    }

    // ───────────────────────── group ─────────────────────────

    // 날짜별 (여행 시간대 기준). photos는 최신순으로 정렬돼 있다고 가정
    private List<AlbumItem> groupByDate(List<AlbumPhoto> photos) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy.MM.dd (E)", Locale.KOREA);
        if (tripTimeZone != null) format.setTimeZone(TimeZone.getTimeZone(tripTimeZone));

        List<AlbumItem> items = new ArrayList<>();
        String lastDate = null;
        for (AlbumPhoto photo : photos) {
            String date = format.format(new Date(photo.capturedAt));
            if (!date.equals(lastDate)) {   // 날짜가 바뀌는 지점에 헤더 끼워 넣기
                items.add(AlbumItem.header(date));
                lastDate = date;
            }
            items.add(AlbumItem.photo(photo));
        }
        return items;
    }

    // 장소별 (장소 이름이 없으면 "장소 없음", 맨 뒤로)
    private List<AlbumItem> groupByPlace(List<AlbumPhoto> photos) {
        final String NO_PLACE = "장소 없음";
        Map<String, List<AlbumPhoto>> groups = new LinkedHashMap<>();   // 최근에 찍은 장소부터
        for (AlbumPhoto photo : photos) {
            String place = photo.placeName().isEmpty() ? NO_PLACE : photo.placeName();
            if (!groups.containsKey(place)) groups.put(place, new ArrayList<>());
            groups.get(place).add(photo);
        }
        List<AlbumPhoto> noPlace = groups.remove(NO_PLACE);
        if (noPlace != null) groups.put(NO_PLACE, noPlace);

        List<AlbumItem> items = new ArrayList<>();
        for (Map.Entry<String, List<AlbumPhoto>> entry : groups.entrySet()) {
            items.add(AlbumItem.header(entry.getKey() + " (" + entry.getValue().size() + ")"));
            for (AlbumPhoto photo : entry.getValue()) {
                items.add(AlbumItem.photo(photo));
            }
        }
        return items;
    }

    private void showItems(List<AlbumItem> items) {
        albumAdapter.submitList(items);
        if (items.isEmpty()) {
            Toast.makeText(this, "사진이 없어요", Toast.LENGTH_SHORT).show();
        }
    }

    // ───────────────────────── click ─────────────────────────

    // TODO: PhotoDetailActivity로 이동 (tripId, photoId). 미업로드 사진은 ShareActivity로 보낼지 팀과 정하기
    private void openPhotoDetail(AlbumPhoto photo) {
        Log.d(TAG, "album act 사진 클릭: " + photo.photoId + (photo.isLocal() ? " (미업로드)" : ""));
//        Toast.makeText(AlbumActivity.this, "사진 상세 (준비 중)", Toast.LENGTH_SHORT).show();
        Intent intent = new Intent(AlbumActivity.this, PhotoDetailActivity.class);
        intent.putExtra(PhotoDetailActivity.EXTRA_POSITION, 1);
        intent.putExtra(PhotoDetailActivity.EXTRA_LIST, );

        startActivity(intent);
    }

    // TODO: 여러 장 선택, 폰에 저장
    private void onPhotoLongClick(AlbumPhoto photo) {
        Log.d(TAG, "album act 사진 길게 누름: " + photo.photoId);
    }

    // ───────────────────────── album data ─────────────────────────

    // 사진 한 장 (서버 사진이면 doc, 미업로드 사진이면 local)
    private static class AlbumPhoto {
        final String photoId;
        final long capturedAt;
        @Nullable
        final PhotoDocument doc;
        @Nullable
        final Photo local;   // Room 저장된 Photo

        private AlbumPhoto(String photoId, long capturedAt, @Nullable PhotoDocument doc, @Nullable Photo local) {
            this.photoId = photoId;
            this.capturedAt = capturedAt;
            this.doc = doc;
            this.local = local;
        }

        private static AlbumPhoto fromServer(String photoId, PhotoDocument doc) {
            Timestamp at = doc.getCapturedAt();
            return new AlbumPhoto(photoId, at != null ? at.toDate().getTime() : 0L, doc, null);
        }

        private static AlbumPhoto fromLocal(Photo local) {
            return new AlbumPhoto("local-" + local.id, local.capturedAt, null, local);
        }

        private boolean isLocal() {
            return local != null;
        }

        private String placeName() {
            return (doc != null && doc.getPlaceName() != null) ? doc.getPlaceName() : "";
        }

        @Nullable
        private String thumbnailPath() {
            return doc != null ? doc.getThumbnailPath() : null;
        }
    }

    // 격자 한 칸 (날짜/장소 헤더 또는 사진)
    private static class AlbumItem {
        private static final int TYPE_HEADER = 0;
        private static final int TYPE_PHOTO = 1;

        private final int type;

        // 헤더
        private final String label;

        // 사진
        @Nullable
        private final AlbumPhoto photo;

        private AlbumItem(int type, String label, @Nullable AlbumPhoto photo) {
            this.type = type;
            this.label = label;
            this.photo = photo;
        }

        private static AlbumItem header(String label) {
            return new AlbumItem(TYPE_HEADER, label, null);
        }

        private static AlbumItem photo(AlbumPhoto photo) {
            return new AlbumItem(TYPE_PHOTO, null, photo);
        }

        private String key() {   // DiffUtil에서 같은 칸인지 비교할 때
            return type == TYPE_HEADER ? "h:" + label : "p:" + photo.photoId;
        }
    }

    // 이전 목록과 새 목록을 비교해서 바뀐 칸만 다시 그림 (inner class 안에는 static을 못 둬서 여기에)
    private static final DiffUtil.ItemCallback<AlbumItem> ALBUM_DIFF = new DiffUtil.ItemCallback<AlbumItem>() {
        @Override
        public boolean areItemsTheSame(@NonNull AlbumItem a, @NonNull AlbumItem b) {
            return a.key().equals(b.key());
        }

        @Override
        public boolean areContentsTheSame(@NonNull AlbumItem a, @NonNull AlbumItem b) {
            if (a.type == AlbumItem.TYPE_HEADER) return Objects.equals(a.label, b.label);
            return Objects.equals(a.photo.thumbnailPath(), b.photo.thumbnailPath())
                    && a.photo.isLocal() == b.photo.isLocal();
        }
    };

    // ───────────────────────── item_photo recyclerView ─────────────────────────

    private interface OnPhotoClickListener {
        void onPhotoClick(AlbumPhoto photo);
    }

    // 사진 저장 등 동작
    private interface OnPhotoLongClickListener {
        void onPhotoLongClick(AlbumPhoto photo);
    }

    private class HeaderViewHolder extends RecyclerView.ViewHolder {
        private final ItemAlbumHeaderBinding itemAlbumHeaderBinding;

        HeaderViewHolder(@NonNull ItemAlbumHeaderBinding itemAlbumHeaderBinding) {
            super(itemAlbumHeaderBinding.getRoot());
            this.itemAlbumHeaderBinding = itemAlbumHeaderBinding;
        }

        void bind(AlbumItem item) {
            itemAlbumHeaderBinding.headerText.setText(item.label);
        }
    }

    private class PhotoViewHolder extends RecyclerView.ViewHolder {
        private final ItemPhotoBinding itemPhotoBinding;

        PhotoViewHolder(@NonNull ItemPhotoBinding itemPhotoBinding) {
            super(itemPhotoBinding.getRoot());
            this.itemPhotoBinding = itemPhotoBinding;
        }

        void bind(AlbumPhoto photo) {
            // TODO: 썸네일 넣기 (서버: thumbnailPath -> Storage getBytes, 미업로드: local.path 파일)
            //       칸이 재사용되므로 늦게 도착한 이미지가 다른 칸에 그려지지 않게 경로를 tag로 비교
            itemPhotoBinding.thumbImage.setImageDrawable(null);
            itemPhotoBinding.thumbImage.setBackgroundColor(photo.isLocal() ? Color.rgb(255, 224, 178) : Color.LTGRAY);   // 테스트용: 미업로드는 주황
            itemPhotoBinding.thumbImage.setTag(photo.isLocal() ? photo.local.path : photo.thumbnailPath());
        }
    }

    private class AlbumAdapter extends ListAdapter<AlbumItem, RecyclerView.ViewHolder> {
        private final OnPhotoClickListener listener;
        private final OnPhotoLongClickListener longListener;

        private AlbumAdapter(OnPhotoClickListener listener, OnPhotoLongClickListener longListener) {
            super(ALBUM_DIFF);
            this.listener = listener;
            this.longListener = longListener;
        }

        @Override
        public int getItemViewType(int position) {
            return getItem(position).type;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == AlbumItem.TYPE_HEADER) {
                return new HeaderViewHolder(ItemAlbumHeaderBinding.inflate(inflater, parent, false));
            }
            return new PhotoViewHolder(ItemPhotoBinding.inflate(inflater, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            AlbumItem item = getItem(position);
            if (holder instanceof HeaderViewHolder) {
                ((HeaderViewHolder) holder).bind(item);
                return;
            }
            AlbumPhoto photo = item.photo;
            ((PhotoViewHolder) holder).bind(photo);
            holder.itemView.setOnClickListener(v -> listener.onPhotoClick(photo));
            holder.itemView.setOnLongClickListener(v -> {
                longListener.onPhotoLongClick(photo);
                return true;
            });
        }
    }
}
