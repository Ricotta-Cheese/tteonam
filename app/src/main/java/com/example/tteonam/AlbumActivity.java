package com.example.tteonam;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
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
import com.example.tteonam.util.GallerySaver;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Tasks;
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

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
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
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
    // 한 번에 받는 사진 수. 끝 근처까지 스크롤하면 다음 PAGE_SIZE장을 이어서 받음 (startAfter)
    private static final int PAGE_SIZE = 60;
    private static final int LOAD_MORE_THRESHOLD = 9;   // 끝에서 몇 칸 남았을 때 미리 받을지 (3줄)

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

    // ───── 더 불러오기 (서버 모드만) ─────
    private final List<AlbumPhoto> loadedPhotos = new ArrayList<>();   // 지금까지 받은 사진 (최신순)
    @Nullable
    private DocumentSnapshot lastDocument;   // 다음 페이지는 이 문서 다음부터
    private boolean hasMore = false;
    private boolean loadingMore = false;

    // ───── 여러 장 선택 · 다운로드 ─────
    // 길게 누르면 선택 모드 → 누를 때마다 선택/해제 → 아래 바의 "저장"으로 갤러리(Pictures/떠남)에 원본 저장
    private boolean selecting = false;
    private final Set<String> selectedIds = new LinkedHashSet<>();   // photoId (선택한 순서)
    private boolean downloading = false;
    private static final ExecutorService DOWNLOAD_IO = Executors.newSingleThreadExecutor();

    private OnBackPressedCallback exitSelectionCallback;

    // Android 9 이하는 공용 폴더 쓰기 권한이 필요
    private final ActivityResultLauncher<String> storagePermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    downloadSelected();
                } else {
                    Toast.makeText(this, "저장 권한이 있어야 사진을 저장할 수 있어요", Toast.LENGTH_SHORT).show();
                }
            });

    // 사진 상세에서 삭제하고 돌아오면 목록을 다시 받음 (onCreate에서 이미 받았으니 첫 진입은 제외)
    private boolean loadedOnce = false;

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
        setSelectionBar();

        setMode(MODE_ALL);
        loadedOnce = true;
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        if (loadedOnce && !selecting && !downloading) setMode(mode);   // 상세에서 지운 사진 반영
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
        binding.photoList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy > 0) maybeLoadMore();   // 아래로 내릴 때만
            }
        });
    }

    private void setListeners() {
        binding.allAlbumButton.setOnClickListener(v -> setMode(MODE_ALL));
        binding.myAlbumButton.setOnClickListener(v -> setMode(MODE_MINE));
        binding.locationAlbumButton.setOnClickListener(v -> setMode(MODE_LOCATION));
        binding.unuploadedAlbumButton.setOnClickListener(v -> setMode(MODE_UNUPLOADED));
    }

    // ───────────────────────── mode ─────────────────────────

    private void setMode(int newMode) {
        if (selecting && !downloading) exitSelection();   // 보기를 바꾸면 선택 해제
        mode = newMode;
        int seq = ++requestSeq;
        TnLog.d(TnLog.ALBUM,"mode: "+newMode);

        loadedPhotos.clear();
        lastDocument = null;
        hasMore = false;
        loadingMore = false;

        if (newMode == MODE_UNUPLOADED) {
            loadUnuploadedPhotos(seq);
        } else {
            loadServerPage(seq);
        }
    }

    // ───────────────────────── query ─────────────────────────

    private CollectionReference photosRef() {
        return fireStore.collection("trips").document(tripId).collection("photos");
    }

    // 모드별 쿼리 (limit·startAfter 붙이기 전)
    //   전체 / 장소별: (그룹에 공유되거나 자신의) 업로드 완료 사진
    //   내 사진: 내가 올린 사진 (uploading은 앱에서 거름)
    private Query serverQuery(int forMode) {
        if (forMode == MODE_MINE) {
            return photosRef()
                    .whereEqualTo("authorId", uid)
                    .orderBy("capturedAt", Query.Direction.DESCENDING);
        }
        return photosRef()
                .where(Filter.or(
                        Filter.equalTo("visibility", PhotoDocument.VISIBILITY_GROUP),
                        Filter.equalTo("authorId", uid)
                ))
                .whereEqualTo("status", PhotoDocument.STATUS_READY)
                .orderBy("capturedAt", Query.Direction.DESCENDING);
    }

    // 첫 페이지 또는 다음 페이지 (lastDocument가 있으면 그 다음부터)
    private void loadServerPage(int seq) {
        int forMode = mode;
        Query query = serverQuery(forMode);
        if (lastDocument != null) query = query.startAfter(lastDocument);
        loadingMore = true;

        query.limit(PAGE_SIZE)
                .get()
                .addOnSuccessListener(this, snapshot -> {
                    if (seq != requestSeq) return;   // 그 사이 다른 버튼을 누름
                    loadingMore = false;
                    List<DocumentSnapshot> docs = snapshot.getDocuments();
                    if (!docs.isEmpty()) lastDocument = docs.get(docs.size() - 1);
                    hasMore = docs.size() == PAGE_SIZE;   // 꽉 차게 왔으면 더 있을 수 있음

                    loadedPhotos.addAll(toAlbumPhotos(snapshot, forMode == MODE_MINE));
                    TnLog.d(TnLog.ALBUM, "사진 " + docs.size() + "장 더 받음 (누적 " + loadedPhotos.size() + "장, 더 있음=" + hasMore + ")");
                    showItems(forMode == MODE_LOCATION ? groupByPlace(loadedPhotos) : groupByDate(loadedPhotos));
                })
                .addOnFailureListener(this, e -> {
                    loadingMore = false;
                    if (lastDocument == null) {
                        onLoadFailed(seq, e);   // 첫 페이지 실패
                    } else if (seq == requestSeq) {
                        TnLog.d(TnLog.ALBUM, "다음 페이지 실패", e);
                        Toast.makeText(this, "사진을 더 불러오지 못했어요", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    // 스크롤이 끝 근처에 오면 다음 페이지
    private void maybeLoadMore() {
        if (!hasMore || loadingMore || mode == MODE_UNUPLOADED) return;
        GridLayoutManager manager = (GridLayoutManager) binding.photoList.getLayoutManager();
        if (manager == null) return;
        int lastVisible = manager.findLastVisibleItemPosition();
        if (lastVisible >= albumAdapter.getItemCount() - LOAD_MORE_THRESHOLD) {
            loadServerPage(requestSeq);
        }
    }

    // 서버에 올라가지 않고 Room에 남아있는 사진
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

        if (selecting) {
            toggleSelected(photo);
            return;
        }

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

    // 길게 눌러서 선택
    private void onPhotoLongClick(AlbumPhoto photo, int position) {
        TnLog.d(TnLog.ALBUM,"길게 터치: " + photo.photoId);
        if (downloading) return;
        if (!selecting) {
            selecting = true;
            exitSelectionCallback.setEnabled(true);
        }
        toggleSelected(photo);
    }

    // ───────────────────────── select · download ─────────────────────────

    private void setSelectionBar() {
        binding.cancelSelectionButton.setOnClickListener(v -> exitSelection());
        binding.downloadButton.setOnClickListener(v -> startDownload());

        // 선택 모드에서 뒤로 가기 = 선택 해제 (화면을 닫지 않음)
        exitSelectionCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (!downloading) exitSelection();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, exitSelectionCallback);
    }

    private void toggleSelected(AlbumPhoto photo) {
        if (!selectedIds.remove(photo.photoId)) selectedIds.add(photo.photoId);
        if (selectedIds.isEmpty()) {
            exitSelection();
            return;
        }
        refreshSelection();
    }

    private void exitSelection() {
        selecting = false;
        selectedIds.clear();
        if (exitSelectionCallback != null) exitSelectionCallback.setEnabled(false);
        refreshSelection();
    }

    // 아래 바 + 칸마다 체크 표시 다시 그리기
    private void refreshSelection() {
        binding.selectionBar.setVisibility(selecting ? View.VISIBLE : View.GONE);
        binding.selectionCountText.setText(selectedIds.size() + "장 선택됨");
        binding.downloadButton.setEnabled(!downloading && !selectedIds.isEmpty());
        binding.cancelSelectionButton.setEnabled(!downloading);
        albumAdapter.notifyItemRangeChanged(0, albumAdapter.getItemCount(), PAYLOAD_SELECTION);
    }

    private void startDownload() {
        if (downloading || selectedIds.isEmpty()) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            return;
        }
        downloadSelected();
    }

    // 선택한 사진의 원본을 갤러리에 저장
    private void downloadSelected() {
        List<AlbumPhoto> targets = new ArrayList<>();
        for (AlbumItem item : albumAdapter.getCurrentList()) {
            if (item.type == AlbumItem.TYPE_PHOTO && selectedIds.contains(item.photo.photoId)) targets.add(item.photo);
        }
        if (targets.isEmpty()) return;

        downloading = true;
        refreshSelection();
        int total = targets.size();
        binding.selectionCountText.setText("저장 중 0/" + total);
        TnLog.d(TnLog.ALBUM, "다운로드 시작: " + total + "장");

        SimpleDateFormat nameFormat = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        if (tripTimeZone != null) nameFormat.setTimeZone(TimeZone.getTimeZone(tripTimeZone));

        DOWNLOAD_IO.execute(() -> {
            int saved = 0;
            int done = 0;
            for (AlbumPhoto photo : targets) {
                try {
                    byte[] jpeg = readOriginal(photo);
                    String name = "tteonam_" + nameFormat.format(new Date(photo.capturedAt)) + "_"
                            + photo.photoId.substring(0, Math.min(6, photo.photoId.length())) + ".jpg";
                    GallerySaver.saveJpeg(getApplicationContext(), jpeg, name, photo.capturedAt);
                    saved++;
                } catch (Exception e) {
                    TnLog.d(TnLog.ALBUM, "사진 저장 실패: " + photo.photoId, e);
                }
                done++;
                final int progress = done;
                runOnUiThread(() -> {
                    if (!isDestroyed()) binding.selectionCountText.setText("저장 중 " + progress + "/" + total);
                });
            }
            final int savedCount = saved;
            runOnUiThread(() -> {
                downloading = false;
                if (isDestroyed()) return;
                String message = (savedCount == total)
                        ? savedCount + "장을 갤러리(" + GallerySaver.FOLDER + ")에 저장했어요"
                        : savedCount + "장 저장, " + (total - savedCount) + "장 실패";
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                exitSelection();
            });
        });
    }

    // 백그라운드 스레드에서 호출
    private byte[] readOriginal(AlbumPhoto photo) throws Exception {
        if (photo.isLocal) {
            if (photo.local == null) throw new IllegalStateException("로컬 사진 정보 없음");
            File file = new File(photo.local.path);
            byte[] bytes = new byte[(int) file.length()];
            try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                int read = 0;
                while (read < bytes.length) {
                    int n = in.read(bytes, read, bytes.length - read);
                    if (n < 0) break;
                    read += n;
                }
            }
            return bytes;
        }
        if (photo.doc == null || photo.doc.getImagePath() == null) throw new IllegalStateException("원본 경로 없음");
        return Tasks.await(firebaseStorage.getReference(photo.doc.getImagePath()).getBytes(JpegEncoder.MAX_IMAGE_BYTES));
    }

    // ───────────────────────── album data ─────────────────────────

    // 사진 한 장 (서버 사진이면 doc, 미업로드 사진이면 local)
    // 공유 중인 서버 사진만 좋아요·댓글 수를 보인다(나만 보기·업로드 전은 빈 문자열)
    @NonNull
    private static String reactionsOf(@NonNull AlbumPhoto photo) {
        if (photo.isLocal || photo.doc == null
                || !PhotoDocument.VISIBILITY_GROUP.equals(photo.doc.getVisibility())) return "";
        return PhotoDocument.reactionText(photo.doc.getLikeCount(), photo.doc.getCommentCount());
    }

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
                    && a.photo.isLocal.equals(b.photo.isLocal)
                    && reactionsOf(a.photo).equals(reactionsOf(b.photo));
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

        // 선택 표시만 바꿈 (사진은 다시 안 받음)
        void bindSelection(AlbumPhoto photo) {
            boolean selected = selecting && selectedIds.contains(photo.photoId);
            itemPhotoBinding.selectedOverlay.setVisibility(selected ? View.VISIBLE : View.GONE);
            itemPhotoBinding.selectedCheck.setVisibility(selected ? View.VISIBLE : View.GONE);
        }

        void bind(AlbumPhoto photo) {
            bindSelection(photo);
            // 그룹 공유 사진의 좋아요·댓글 수 (없으면 숨김)
            String reactions = reactionsOf(photo);
            itemPhotoBinding.reactionBadge.setText(reactions);
            itemPhotoBinding.reactionBadge.setVisibility(reactions.isEmpty() ? View.GONE : View.VISIBLE);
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

    private static final String PAYLOAD_SELECTION = "selection";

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

        // 선택 표시만 바뀐 경우 (refreshSelection) -> 썸네일을 다시 그리지 않음
        @Override
        public void onBindViewHolder(@NonNull AlbumViewHolder holder, int position, @NonNull List<Object> payloads) {
            AlbumItem item = getItem(position);
            if (payloads.contains(PAYLOAD_SELECTION)) {
                if (item.type == AlbumItem.TYPE_PHOTO && holder.photoViewHolder != null) holder.photoViewHolder.bindSelection(item.photo);
                return;
            }
            super.onBindViewHolder(holder, position, payloads);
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
