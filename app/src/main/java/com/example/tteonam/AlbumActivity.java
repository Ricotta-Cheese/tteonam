package com.example.tteonam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.FirebaseProvider;
import com.example.tteonam.data.JpegEncoder;
import com.example.tteonam.databinding.ActivityAlbumBinding;
import com.example.tteonam.databinding.ItemAlbumHeaderBinding;
import com.example.tteonam.databinding.ItemPhotoBinding;
import com.example.tteonam.databinding.ItemTripBinding;
import com.example.tteonam.util.TnLog;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.Filter;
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
import androidx.viewbinding.ViewBinding;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TimeZone;

public class AlbumActivity extends AuthenticatedActivity {
    // Intent
    public static final String EXTRA_TRIP_ID = "trip_id";
    public static final String EXTRA_TRIP_NAME = "trip_name";
    public static final String EXTRA_TRIP_TIME_ZONE = "trip_time_zone";

    // 미업로드 사진 판정
    public static final String EXTRA_TRIP_END_AT = "trip_end_at";
    public static final String EXTRA_TRIP_START_AT = "trip_start_at";

    // 앨범 모드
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

    private int requestSeq = 0;

    private final Map<String, byte[]> photoCache = new HashMap<>();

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
        TnLog.d(TnLog.ALBUM,tripName + " (" + tripId + ")");

        setPhotoList();
        setListeners();

        setMode(MODE_ALL);
    }

    // ───────────────────────── init ─────────────────────────

    private void setPhotoList() {
        albumAdapter = new AlbumAdapter((photo,position) -> openPhotoDetail(photo, position), (photo, position) -> onPhotoLongClick(photo, position));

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
        TnLog.d(TnLog.ALBUM,"mode: "+newMode);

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

    // 전체 / 장소별: (그룹에 공유되거나 자신의) 업로드 완료 사진
    private void loadGroupPhotos(int seq, boolean byPlace) {
        photosRef()
                .where(Filter.or(
                        Filter.equalTo("visibility", PhotoDocument.VISIBILITY_GROUP),
                        Filter.equalTo("authorId", uid)
                ))
                .whereEqualTo("status", PhotoDocument.STATUS_READY)
                .orderBy("capturedAt", Query.Direction.DESCENDING)
                .limit(PAGE_SIZE)
                .get()
                .addOnSuccessListener(this, snapshot -> {
                    if (seq != requestSeq) return;   // 그 사이 다른 버튼을 누름
                    List<AlbumPhoto> photos = toAlbumPhotos(snapshot, false);
                    TnLog.d(TnLog.ALBUM,"전체 사진 " + photos.size()+"장");
                    showItems(byPlace ? groupByPlace(photos) : groupByDate(photos));
                })
                .addOnFailureListener(this, e -> onLoadFailed(seq, e));
    }

    // Room 사진은 제외
    private void loadMyPhotos(int seq) {
        photosRef()
                .whereEqualTo("authorId", uid)
                .orderBy("capturedAt", Query.Direction.DESCENDING)
                .limit(PAGE_SIZE)
                .get()
                .addOnSuccessListener(this, snapshot -> {
                    if (seq != requestSeq) return;
                    List<AlbumPhoto> photos = toAlbumPhotos(snapshot, true);
                    TnLog.d(TnLog.ALBUM,"내 사진: " + photos.size() + "장");
                    showItems(groupByDate(photos));
                })
                .addOnFailureListener(this, e -> onLoadFailed(seq, e));
    }

    // 서버에 올라가지 않고 Room에 남아있는 사진(공유하다만 사진 + 여행이 안 정해진 사진)
    // 한 기기에 여러 개의 계정이 같은 여행?
    private void loadUnuploadedPhotos(int seq) {
        PhotoDB.dbExecutor.execute(() -> {
            List<Photo> locals = PhotoDB.get(AlbumActivity.this.getApplicationContext()).photoDao().findUnuploadedForTrip(tripId, tripStartAt, tripEndAt);
            List<AlbumPhoto> photos = new ArrayList<>();
            for (Photo local : locals) {
                photos.add(AlbumPhoto.fromLocal(local));
            }
            runOnUiThread(() -> {
                if (seq != requestSeq || isFinishing() || isDestroyed()) return;
                TnLog.d(TnLog.ALBUM,"미업로드: "+photos.size()+"장");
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
            } catch (Exception e) {
                TnLog.d(TnLog.ALBUM,"사진 문서 읽기 실패: "+document.getId(), e);
            }
        }
        return photos;
    }

    private void onLoadFailed(int seq, Exception e) {
        if (seq != requestSeq) return;
        TnLog.d(TnLog.ALBUM,"사진 불러오기 실패");

        if (e instanceof FirebaseFirestoreException
                && ((FirebaseFirestoreException) e).getCode() == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
            TnLog.d(TnLog.ALBUM,"사진 인덱스 없음: " + e);

        }
        Toast.makeText(this, "서버에서 사진을 불러오지 못했어요", Toast.LENGTH_SHORT).show();
        showItems(new ArrayList<>());
    }

    // ───────────────────────── group ─────────────────────────

    // 날짜별 정렬 (photos는 최신순으로 정렬돼 있다고 가정)
    private List<AlbumItem> groupByDate(List<AlbumPhoto> photos) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy.MM.dd (E)");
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
    private void openPhotoDetail(AlbumPhoto photo, int position) {
        TnLog.d(TnLog.ALBUM,"사진 클릭: " + photo.photoId + (photo.isLocal ? " (미업로드)" : ""));

//        Toast.makeText(AlbumActivity.this, "사진 상세 (준비 중)", Toast.LENGTH_SHORT).show();

        if(photo.isLocal){
            Intent intent = new Intent(AlbumActivity.this, ShareActivity.class);
            intent.putExtra(ShareActivity.EXTRA_PHOTO_ID, Long.parseLong(photo.photoId));
            startActivity(intent);
        }
        else{
            Intent intent = new Intent(AlbumActivity.this, PhotoDetailActivity.class);

            // 상세에서 넘겨 볼 목록 = 헤더를 뺀 사진만 (화면 순서)
            // position은 헤더까지 센 칸 번호라 ids와 어긋남 → 누른 사진의 위치를 ids에서 다시 찾음
            ArrayList<String> ids = new ArrayList<>();
            int detailPosition = 0;
            for (AlbumItem item : albumAdapter.getCurrentList()) {
                if (item.type != AlbumItem.TYPE_PHOTO) continue;
                if (item.photo.photoId.equals(photo.photoId)) detailPosition = ids.size();
                ids.add(item.photo.photoId);
            }
            intent.putStringArrayListExtra(PhotoDetailActivity.EXTRA_LIST, ids);
            intent.putExtra(PhotoDetailActivity.EXTRA_POSITION, detailPosition);
            intent.putExtra(PhotoDetailActivity.EXTRA_TRIP_ID, tripId);

            startActivity(intent);
        }
    }

    // TODO: 여러 장 선택, 폰에 저장
    private void onPhotoLongClick(AlbumPhoto photo, int position) {
        TnLog.d(TnLog.ALBUM,"길게 터치");
    }

    // ───────────────────────── album data ─────────────────────────

    // 사진 한 장 (서버 사진이면 doc, 미업로드 사진이면 local)
    private static class AlbumPhoto {
        private final String photoId;
        private final long capturedAt;
        private final Boolean isLocal;
        @Nullable
        private final PhotoDocument doc; // 서버
        @Nullable
        private final Photo local;   // Room 저장된 Photo

        private AlbumPhoto(String photoId, long capturedAt, Boolean isLocal, @Nullable PhotoDocument doc, @Nullable Photo local) {
            this.photoId = photoId;
            this.capturedAt = capturedAt;
            this.isLocal = isLocal;
            this.doc = doc;
            this.local = local;
        }

        private static AlbumPhoto fromServer(String photoId, PhotoDocument doc) {
            Timestamp at = doc.getCapturedAt();
            return new AlbumPhoto(photoId, at != null ? at.toDate().getTime() : 0L, false, doc, null);
        }

        private static AlbumPhoto fromLocal(Photo local) {
            return new AlbumPhoto(Long.toString(local.id), local.capturedAt, true, null, local);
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

    // 이전 목록과 새 목록을 비교해서 바뀐 칸만 다시 그림
    private static final DiffUtil.ItemCallback<AlbumItem> ALBUM_DIFF = new DiffUtil.ItemCallback<AlbumItem>() {
        @Override
        public boolean areItemsTheSame(@NonNull AlbumItem a, @NonNull AlbumItem b) {
            return a.key().equals(b.key());
        }

        @Override
        public boolean areContentsTheSame(@NonNull AlbumItem a, @NonNull AlbumItem b) {
            if (a.type == AlbumItem.TYPE_HEADER) return Objects.equals(a.label, b.label);
            return Objects.equals(a.photo.thumbnailPath(), b.photo.thumbnailPath())
                    && a.photo.isLocal.equals(b.photo.isLocal);
        }
    };

    // ───────────────────────── item_photo recyclerView ─────────────────────────

    private interface OnPhotoClickListener {
        void onPhotoClick(AlbumPhoto photo, int position);
    }

    // 사진 저장 등 동작
    private interface OnPhotoLongClickListener {
        void onPhotoLongClick(AlbumPhoto photo, int position);
    }

    private class HeaderViewHolder extends RecyclerView.ViewHolder {
        private final ItemAlbumHeaderBinding itemAlbumHeaderBinding;

        public HeaderViewHolder(@NonNull ItemAlbumHeaderBinding itemAlbumHeaderBinding) {
            super(itemAlbumHeaderBinding.getRoot());
            this.itemAlbumHeaderBinding = itemAlbumHeaderBinding;
        }

        void bind(AlbumItem albumItem) {
            itemAlbumHeaderBinding.headerText.setText(albumItem.label);
        }
    }

    private class PhotoViewHolder extends RecyclerView.ViewHolder {
        private final ItemPhotoBinding itemPhotoBinding;

        public PhotoViewHolder(@NonNull ItemPhotoBinding itemPhotoBinding) {
            super(itemPhotoBinding.getRoot());
            this.itemPhotoBinding = itemPhotoBinding;
        }

        void bind(AlbumPhoto photo) {
            Glide.with(AlbumActivity.this).clear(itemPhotoBinding.thumbImage);
            itemPhotoBinding.thumbImage.setBackgroundColor(photo.isLocal ? Color.rgb(255, 224, 178) : Color.LTGRAY);   // 테스트용: 미업로드는 주황
            itemPhotoBinding.thumbImage.setTag(photo.isLocal ? photo.local.path : photo.thumbnailPath());

//            final int photoSize = 300;

            if(photo.isLocal){
                Glide.with(AlbumActivity.this).load(new File(photo.local.path)).centerCrop().into(itemPhotoBinding.thumbImage);
//                Glide.with(AlbumActivity.this).load(new File(photo.local.path)).override(photoSize).centerCrop().into(itemPhotoBinding.thumbImage);
            }
            else{
                if(photoCache.containsKey(photo.photoId) && photoCache.get(photo.photoId)!=null){
                    Glide.with(AlbumActivity.this).load(photoCache.get(photo.photoId)).centerCrop().into(itemPhotoBinding.thumbImage);
//                    Glide.with(AlbumActivity.this).load(bytes).override(photoSize).centerCrop().into(itemPhotoBinding.thumbImage);
                    return;
                }

                String path = photo.thumbnailPath();
                if(path == null) return;

                firebaseStorage.getReference(path).getBytes(JpegEncoder.MAX_THUMB_BYTES)
                        .addOnSuccessListener(AlbumActivity.this, bytes -> {
                            if(!path.equals(itemPhotoBinding.thumbImage.getTag())){
                                TnLog.d(TnLog.ALBUM,"사진 패싱");
                                return;
                            }
                            photoCache.put(photo.photoId,bytes);
                            Glide.with(AlbumActivity.this).load(bytes).centerCrop().into(itemPhotoBinding.thumbImage);
//                            Glide.with(AlbumActivity.this).load(bytes).override(photoSize).centerCrop().into(itemPhotoBinding.thumbImage);
                        })
                        .addOnFailureListener(AlbumActivity.this, e -> TnLog.d(TnLog.ALBUM,"썸네일 받기 실패"));

            }
        }
    }

    public static int bindCnt = 0;

    private class AlbumViewHolder extends RecyclerView.ViewHolder {
        @Nullable
        private HeaderViewHolder headerViewHolder;
        @Nullable
        private PhotoViewHolder photoViewHolder;

        public AlbumViewHolder(@NonNull ViewBinding binding){
            super(binding.getRoot());
            if(binding instanceof ItemAlbumHeaderBinding){
                this.headerViewHolder = new HeaderViewHolder((ItemAlbumHeaderBinding)binding);
                this.photoViewHolder = null;
            }
            else{
                this.headerViewHolder = null;
                this.photoViewHolder =new PhotoViewHolder((ItemPhotoBinding)binding);
            }
        }

        private void bind(AlbumItem albumItem){
            TnLog.d(TnLog.ALBUM,(++bindCnt) + "번 바인딩");
            if(albumItem.type == AlbumItem.TYPE_HEADER){
                headerViewHolder.bind(albumItem);
            }
            else{
                photoViewHolder.bind(albumItem.photo);
            }
        }
    }

    private class AlbumAdapter extends ListAdapter<AlbumItem, AlbumViewHolder> {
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
        public AlbumViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == AlbumItem.TYPE_HEADER) {
                return new AlbumViewHolder(ItemAlbumHeaderBinding.inflate(inflater, parent, false));
            }
            return new AlbumViewHolder(ItemPhotoBinding.inflate(inflater, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull AlbumViewHolder holder, int position) {
            AlbumItem item = getItem(position);
            holder.bind(item);
            if(item.type == AlbumItem.TYPE_HEADER) return;
            holder.itemView.setOnClickListener(v -> listener.onPhotoClick(item.photo, position));
//            holder.itemView.setOnLongClickListener(v -> longListener.onPhotoLongClick(item.photo));
            holder.itemView.setOnLongClickListener(v -> {
                longListener.onPhotoLongClick(item.photo, position);
                return true;
            });
        }
    }
}
