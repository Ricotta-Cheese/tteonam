package com.example.tteonam;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.PhotoRepository;
import com.example.tteonam.data.PhotoUploader;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.databinding.ActivityShareBinding;
import com.example.tteonam.util.TnLog;
import com.google.android.material.chip.Chip;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
// [병합 전] import android.graphics.drawable.BitmapDrawable;
// [병합 전] import android.net.Uri;
// [병합 전] import android.util.Log;
// [병합 전] import android.widget.ImageView;
// [병합 전] import com.example.tteonam.data.FirebaseProvider;
// [병합 전] import androidx.annotation.NonNull;
// [병합 전] import androidx.appcompat.app.AppCompatActivity;
// [병합 전] import com.google.android.gms.tasks.Task;
// [병합 전] import com.google.firebase.firestore.CollectionReference;
// [병합 전] import com.google.firebase.firestore.DocumentReference;
// [병합 전] import com.google.firebase.firestore.FirebaseFirestore;
// [병합 전] import com.google.firebase.storage.FirebaseStorage;
// [병합 전] import com.google.firebase.storage.StorageReference;
// [병합 전] import java.io.ByteArrayOutputStream;
// [병합 전] import java.text.SimpleDateFormat;
// [병합 전] import java.util.Date;

public class ShareActivity extends AuthenticatedActivity {

    // [병합 전] private static final String TAG = "tn";
    // Intent 키
    public static final String EXTRA_PHOTO_ID = "photo_id";

    private ActivityShareBinding binding;

    // [병합 전] private long photoId;
    // room
    private PhotoDB photoRoomDB;
    private Photo photo;

    // [병합 전] // firestore
    // [병합 전] private FirebaseFirestore photoInfoDB;
    // 사진을 올릴 여행 (서버의 내 여행 중 현재 여행)
    private TripRepository.TripInfo trip;
    private boolean tripLoaded = false;
    private boolean uploading = false;

    private PhotoUploader uploader;
    private PhotoRepository photos;

    // 업로드가 끝나면 화면을 닫지 않고 "업로드 후" 상태로 바꾼다(목업 수준 UI).
    //   - Jev 태그 확인·끄기·목록에서 추가 → 저장(updatePhotoTags)
    //   - 공유 취소 / 다시 공유(setPhotoVisibility), 서버 사진 삭제(deletePhoto)
    private PhotoUploader.Uploaded uploaded;
    private String uploadedVisibility;
    private PhotoRepository.TagState tagState;
    private boolean busy = false;
    private int tagPollRounds = 0;

    // [병합 전] // 태그 수정
    // 태그 수정 (서버 AI 분석 결과와 연결 예정, 지금은 화면에서 숨김)
    private final LinkedHashSet<String> currentTagIds = new LinkedHashSet<>();
    private final Set<String> aiTagIds = new HashSet<>();
    private final LinkedHashMap<String, String> tagLabels = new LinkedHashMap<>();

    // [병합 전] // trip 별로 사진 저장
    // [병합 전] private String tripId;
    // [병합 전] private String uid;
    // [병합 전] // 디버깅용
    // [병합 전] private int checker = 0;
    // ───────────────────────── Lifecycle ─────────────────────────

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) {   // 로그인 안 돼 있으면 LoginActivity로 이동 중 -> 화면 만들지 않음
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityShareBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.main, (v, insets) -> {
            // [병합 전] Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            // [병합 전] v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        // [병합 전] Log.d(TAG, "share act " + checker++);
        // [병합 전] setIds();
        // [병합 전] Log.d(TAG, "share act " + checker++);
        // [병합 전] setListeners();
        // [병합 전] Log.d(TAG, "share act " + checker++);
        photoRoomDB = PhotoDB.get(this);
        uploader = new PhotoUploader(this);
        photos = new PhotoRepository(this);
        setListeners();
        updateButtons();

        // [병합 전] Log.d(TAG, "share act " + checker++);
        // [병합 전] initializeCloudFirestore();
        // [병합 전] Log.d(TAG, "share act " + checker++);
        // [병합 전] photoId = getIntent().getLongExtra(EXTRA_PHOTO_ID, -1);
        // [병합 전] Log.d(TAG, "share act " + checker++);
        long photoId = getIntent().getLongExtra(EXTRA_PHOTO_ID, -1);
        PhotoDB.dbExecutor.execute(() -> {
            Photo loaded = photoRoomDB.photoDao().findById(photoId);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (loaded == null) {
                    // [병합 전] Toast.makeText(this, "share act 사진 찾지 못함", Toast.LENGTH_SHORT).show();
                    TnLog.w(TnLog.SHARE, "Room에 사진 없음: local=" + photoId);
                    Toast.makeText(this, "사진을 찾지 못했어요", Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                photo = loaded;
                // [병합 전] showPhoto();
                TnLog.d(TnLog.SHARE, "사진 불러옴: local=" + photo.id + ", 위치 "
                        + (photo.lat != null ? "있음" : "없음") + ", docCreated=" + photo.docCreated);
                if (!showPhoto()) return;
                bindPhotoOptions();
                binding.loading.setVisibility(View.GONE);
                binding.content.setVisibility(View.VISIBLE);
                updateButtons();
            });
        });

        loadTrip();
    }

    // ───────────────────────── init ─────────────────────────

    // [병합 전] // 임시
    // [병합 전] private void setIds(){
    // [병합 전]     tripId = "12341234";
    // [병합 전]     uid = "01234567";
    private void loadTrip() {
        binding.tripText.setText("여행 정보를 불러오는 중…");
        new TripRepository(this).loadCurrentTrip().addOnCompleteListener(this, task -> {
            tripLoaded = true;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.SHARE, "현재 여행 불러오기 실패", task.getException());
                trip = null;
                binding.tripText.setText(BackendErrors.message(task.getException()));
            } else {
                trip = task.getResult();
                TnLog.d(TnLog.SHARE, "업로드 대상 여행: " + (trip == null ? "없음" : trip.tripId));
                binding.tripText.setText(trip == null
                        ? "참여 중인 여행이 없어요. 그룹을 만들거나 참여하면 올릴 수 있어요."
                        : "‘" + trip.name + "’ 여행에 올려요");
            }
            updateButtons();
        });
    }

    // [병합 전] private void initializeCloudFirestore() {
    // [병합 전]     photoInfoDB = FirebaseProvider.get(this).getFirestore();   // merge-test: 팀 공통 FirebaseProvider 사용 (debug=에뮬레이터)
    private void setListeners() {
        // [병합 전] binding.backButton.setOnClickListener(v -> finish());
        // [병합 전] binding.deletePhoto.setOnClickListener(new View.OnClickListener() {
        // [병합 전]     @Override
        // [병합 전]     public void onClick(View v) {
        // [병합 전]         deletePhoto(photo);
        // [병합 전]     }
        binding.backButton.setOnClickListener(v -> {
            TnLog.i(TnLog.SHARE, "나중에: 사진을 기기에 남김 (local=" + (photo == null ? -1 : photo.id) + ")");
            finish();   // 사진은 기기에 남겨 둔다
        });
        binding.deletePhoto.setOnClickListener(v -> confirmDelete());
        // 업로드 후에는 같은 버튼을 "공유 취소/다시 공유", "태그 저장 후 닫기"로 쓴다.
        binding.noShareButton.setOnClickListener(v -> {
            if (uploaded == null) uploadPhoto(PhotoDocument.VISIBILITY_PRIVATE);
            else toggleVisibility();
        });
        binding.groupShareButton.setOnClickListener(v -> {
            if (uploaded == null) uploadPhoto(PhotoDocument.VISIBILITY_GROUP);
            else saveTagsAndClose();
        });
        binding.addTagButton.setOnClickListener(v -> openTagPicker());
    }

    // 위치가 없는 사진은 위치 공유를 켤 수 없다.
    private void bindPhotoOptions() {
        boolean hasLocation = photo.lat != null && photo.lng != null;
        binding.shareLocationSwitch.setEnabled(hasLocation);
        binding.shareLocationSwitch.setChecked(hasLocation);
        if (!hasLocation) {
            binding.shareLocationSwitch.setText("촬영 위치 정보가 없어요");
        }
        if (photo.docCreated) {
            // 이전 시도에서 서버 문서가 만들어졌으면 코멘트·위치 선택은 그때 값으로 고정된다.
            binding.commentInput.setEnabled(false);
            binding.shareLocationSwitch.setEnabled(false);
        }
    }

    // ───────────────────────── Photo ─────────────────────────

    // [병합 전] private void showPhoto() {
    // [병합 전]     int rotation = photo.rotation;
    private boolean showPhoto() {
        String photoPath = photo.path;
        // [병합 전] if (photoPath == null || !new File(photoPath).exists()) {
        if (!new File(photoPath).exists()) {
            Toast.makeText(this, "사진을 찾을 수 없어요", Toast.LENGTH_SHORT).show();
            // [병합 전] Log.d(TAG, "사진 없음: " + photoPath);
            TnLog.w(TnLog.SHARE, "사진 파일 없음: " + photoPath);
            finish();
            // [병합 전] return;
            return false;
        }

        // [병합 전] // 가로 세로 1/4 압축
        // 화면 표시용으로 가로 세로 1/4 압축 (업로드용 인코딩은 PhotoUploader가 따로 한다)
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 4;
        Bitmap bitmap = BitmapFactory.decodeFile(photoPath, options);
        if (bitmap == null) {
            Toast.makeText(this, "사진을 열 수 없어요", Toast.LENGTH_SHORT).show();
            // [병합 전] Log.d(TAG, "사진 디코딩 실패: " + photoPath);
            TnLog.w(TnLog.SHARE, "사진 디코딩 실패: " + photoPath);
            finish();
            // [병합 전] return;
            return false;
        }

        // [병합 전] if (rotation != 0) {
        if (photo.rotation != 0) {
            Matrix matrix = new Matrix();
            // [병합 전] matrix.postRotate(rotation);
            matrix.postRotate(photo.rotation);
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        }
        binding.photoImage.setImageBitmap(bitmap);
        return true;
    }

    // ───────────────────────── Upload ─────────────────────────
    // [병합 전] private static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;   // 원본 10MiB
    // [병합 전] private static final int MAX_THUMB_BYTES = 512 * 1024;            // 썸네일 512KiB
    // [병합 전] private static final int THUMB_LONG_SIDE = 640;                   // 썸네일 긴 변(px)

    private void uploadPhoto(String visibility) {
        // [병합 전] if (photo == null) return;
        if (photo == null || trip == null || uploading) return;

        // [병합 전] File original = new File(photo.path);
        // [병합 전] if (original.length() > MAX_IMAGE_BYTES) {
        // [병합 전]     Toast.makeText(this, "사진 10MB 초과", Toast.LENGTH_SHORT).show();
        CharSequence comment = binding.commentInput.getText();
        boolean shareLocation = binding.shareLocationSwitch.isEnabled()
                && binding.shareLocationSwitch.isChecked();

        TnLog.i(TnLog.SHARE, "업로드 요청: " + visibility + ", 위치공유=" + shareLocation
                + ", 코멘트 " + (comment == null ? 0 : comment.length()) + "자");
        setUploading(true);
        uploader.upload(photo.id, trip.tripId, visibility,
                        comment == null ? "" : comment.toString(), shareLocation)
                .addOnCompleteListener(this, task -> {
                    if (task.isSuccessful()) {
                        TnLog.i(TnLog.SHARE, "업로드 성공: photo=" + task.getResult().photoId);
                        Toast.makeText(this, PhotoDocument.VISIBILITY_GROUP.equals(visibility)
                                ? "그룹에 공유했어요" : "내 앨범에 올렸어요", Toast.LENGTH_SHORT).show();
                        setUploading(false);
                        enterUploadedMode(task.getResult(), visibility);
                        return;
                    }
                    // [병합 전] byte[] thumbBytes = makeThumbnail();
                    // [병합 전] if (thumbBytes.length > MAX_THUMB_BYTES) {
                    // [병합 전]     Toast.makeText(this, "썸네일 크기 초과", Toast.LENGTH_SHORT).show();
                    // [병합 전]     Log.d(TAG, "썸네일 크기 초과: " + thumbBytes.length);
                    // [병합 전]     return;
                    TnLog.e(TnLog.SHARE, "업로드 실패", task.getException());
                    Toast.makeText(this, BackendErrors.message(task.getException()),
                            Toast.LENGTH_LONG).show();
                    setUploading(false);
                    // 공개 범위·코멘트는 첫 시도에서 서버 문서에 고정될 수 있으므로 최신 상태를 다시 읽는다.
                    reloadPhotoState();
                });
    }

    // [병합 전] setUploading(true); // 버튼 끄고 로딩
    // [병합 전] CollectionReference photosRef = photoInfoDB
    // [병합 전]         .collection("trips")
    // [병합 전]         .document(tripId)
    // [병합 전]         .collection("photos");
    // [병합 전] // 재시도 -> id 재사용
    // [병합 전] DocumentReference docRef = (photo.serverPhotoId != null)
    // [병합 전]         ? photosRef.document(photo.serverPhotoId)
    // [병합 전]         : photosRef.document();
    // [병합 전] String serverPhotoId = docRef.getId();
    // [병합 전] long localId = photo.id;
    // [병합 전] if (photo.serverPhotoId == null) {
    // [병합 전]     photo.serverPhotoId = serverPhotoId;
    // [병합 전]     PhotoDB.dbExecutor.execute(() -> photoRoomDB.photoDao().updateServerPhotoId(localId, serverPhotoId));
    // [병합 전] }
    // [병합 전] PhotoDocument doc = PhotoDocument.builder(tripId, uid, serverPhotoId)
    // [병합 전]         .visibility(visibility)
    // [병합 전]         .capturedAt(photo.capturedAt)
    // [병합 전]         .comment(binding.commentInput.getText().toString())
    // [병합 전]         .location(photo.lat, photo.lng, getShareLocationChecked())
    // [병합 전]         .build();
    // [병합 전] StorageReference root = FirebaseProvider.get(this).getStorage().getReference();
    // [병합 전] docRef.set(doc.toMap())
    // [병합 전]         .continueWithTask(t -> { //  문서가 생긴 뒤에 원본 업로드
    // [병합 전]             if (!t.isSuccessful()) throw failure(t);
    // [병합 전]             Log.d(TAG, "share act 문서 생성 완료: " + serverPhotoId);
    // [병합 전]             return root.child(doc.getImagePath()).putFile(Uri.fromFile(original));
    // [병합 전]         })
    // [병합 전]         .continueWithTask(t -> { // 원본이 올라간 뒤에 썸네일 업로드
    // [병합 전]             if (!t.isSuccessful()) throw failure(t);
    // [병합 전]             Log.d(TAG, "share act 원본 업로드 완료");
    // [병합 전]             return root.child(doc.getThumbnailPath()).putBytes(thumbBytes);
    // [병합 전]         })
    // [병합 전]         .addOnSuccessListener(r -> {
    // [병합 전]             Log.d(TAG, "share act 업로드 완료: " + serverPhotoId);
    private void reloadPhotoState() {
        long id = photo.id;
        PhotoDB.dbExecutor.execute(() -> {
            // [병합 전] //                        photoRoomDB.photoDao().markUploaded(localId);
            // [병합 전]                         deletePhoto(photo);
            // [병합 전]                         runOnUiThread(this::finish);
            Photo latest = photoRoomDB.photoDao().findById(id);
            runOnUiThread(() -> {
                if (latest == null || isFinishing()) return;
                photo = latest;
                if (photo.docCreated) {
                    // 문서가 이미 만들어졌으면 코멘트·위치 선택은 처음 값으로 유지된다.
                    binding.commentInput.setEnabled(false);
                    binding.shareLocationSwitch.setEnabled(false);
                }
            });
        // [병합 전] })
        // [병합 전] .addOnFailureListener(e -> {
        // [병합 전]     Log.e(TAG, "share act 업로드 실패", e);
        // [병합 전]     Toast.makeText(this, "업로드에 실패했어요. 다시 시도해 주세요", Toast.LENGTH_SHORT).show();
        // [병합 전]     setUploading(false); // 다시 누르기
        });
    }

    // [병합 전] // 실패한 Task의 예외
    // [병합 전] private static Exception failure(Task<?> t) {
    // [병합 전]     Exception e = t.getException();
    // [병합 전]     return (e != null) ? e : new Exception("작업 취소");
    private void setUploading(boolean value) {
        uploading = value;
        binding.loading.setVisibility(value ? View.VISIBLE : View.GONE);
        updateButtons();
    }

    // [병합 전] private void setUploading(boolean uploading) {
    // [병합 전]     binding.noShareButton.setEnabled(!uploading);
    // [병합 전]     binding.groupShareButton.setEnabled(!uploading);
    // [병합 전]     binding.deletePhoto.setEnabled(!uploading);
    // [병합 전]     binding.loading.setVisibility(uploading ? View.VISIBLE : View.GONE);
    // [병합 전] }
    // [병합 전] // 화면에 띄운 비트맵으로 썸네일
    // [병합 전] private byte[] makeThumbnail() {
    // [병합 전]     Bitmap src = ((BitmapDrawable) binding.photoImage.getDrawable()).getBitmap();
    // [병합 전]     float scale = (float) THUMB_LONG_SIDE / Math.max(src.getWidth(), src.getHeight());
    // [병합 전]     Bitmap small = (scale < 1f)
    // [병합 전]             ? Bitmap.createScaledBitmap(src, Math.round(src.getWidth() * scale), Math.round(src.getHeight() * scale), true)
    // [병합 전]             : src;
    // [병합 전]     ByteArrayOutputStream baos = new ByteArrayOutputStream();
    // [병합 전]     small.compress(Bitmap.CompressFormat.JPEG, 50, baos);
    // [병합 전]     return baos.toByteArray();
    private void updateButtons() {
        if (uploaded != null) {
            renderUploadedButtons();
            return;
        }
        boolean canUpload = photo != null && trip != null && tripLoaded && !uploading;
        binding.noShareButton.setEnabled(canUpload);
        binding.groupShareButton.setEnabled(canUpload);
        binding.deletePhoto.setEnabled(photo != null && !uploading);
        binding.backButton.setEnabled(!uploading);
    }

    // ───────────────────────── delete photo ─────────────────────────
    // [병합 전] private void deletePhoto(Photo photo) {
    // [병합 전]     if (photo == null || !deleteCheckAndReturnYes()) return;

    private void confirmDelete() {
        if (uploaded != null) {
            confirmServerDelete();
            return;
        }
        if (photo == null || uploading) return;
        new AlertDialog.Builder(this)
                .setTitle("사진 삭제")
                .setMessage("기기에 저장된 이 사진을 삭제할까요? 되돌릴 수 없어요.")
                .setPositiveButton("삭제", (dialog, which) -> {
                    TnLog.i(TnLog.SHARE, "사진 삭제: local=" + photo.id);
                    deletePhoto(photo);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void deletePhoto(Photo target) {
        PhotoDB.dbExecutor.execute(() -> {
            // [병합 전] photoRoomDB.photoDao().delete(photo);
            // [병합 전] new File(photo.path).delete();      // 사진 파일도 같이 삭제
            photoRoomDB.photoDao().delete(target);
            if (!new File(target.path).delete()) {
                TnLog.w(TnLog.SHARE, "사진 파일 삭제 실패: " + target.path);
            }
            runOnUiThread(this::finish);         // 삭제가 끝나면 화면 닫기
        });
    }

    // [병합 전] private boolean deleteCheckAndReturnYes(){
    // [병합 전]     //
    // [병합 전]     return true;
    // [병합 전] }
    // ───────────────────────── image self labeling ─────────────────────────
    // ───────────────────────── 업로드 후: 태그·공유 취소·삭제 ─────────────────────────

    private void enterUploadedMode(@NonNull PhotoUploader.Uploaded result, @NonNull String visibility) {
        uploaded = result;
        uploadedVisibility = visibility;
        binding.commentLayout.setVisibility(View.GONE);
        binding.shareLocationSwitch.setVisibility(View.GONE);
        binding.tagChips.setVisibility(View.VISIBLE);
        binding.addTagButton.setVisibility(View.VISIBLE);
        binding.backButton.setContentDescription("닫기");   // 아이콘 버튼(새 레이아웃)이라 글자 대신 설명만 바꾼다
        binding.deletePhoto.setText("사진 삭제");
        binding.groupShareButton.setText("태그 저장 후 닫기");
        binding.tripText.setText("Jev가 태그를 고르는 중…");
        updateButtons();
        photos.loadTagCatalog().addOnCompleteListener(this, task -> {
            if (task.isSuccessful()) {
                tagLabels.clear();
                tagLabels.putAll(task.getResult());
                showTags();
            } else {
                TnLog.w(TnLog.SHARE, "태그 목록 불러오기 실패", task.getException());
            }
        });
        tagPollRounds = 0;
        loadTags(20_000);
    }

    // 분석이 끝날 때까지 서버에서 기다린다(한 번에 최대 25초, 최대 3번).
    private void loadTags(int waitMs) {
        if (uploaded == null) return;
        photos.loadTags(uploaded.tripId, uploaded.photoId, waitMs).addOnCompleteListener(this, task -> {
            if (isFinishing() || isDestroyed()) return;
            if (!task.isSuccessful()) {
                binding.tripText.setText(BackendErrors.message(task.getException()));
                return;
            }
            applyTagState(task.getResult());
            if (tagState.waiting() && ++tagPollRounds < 3) loadTags(25_000);
        });
    }

    private void applyTagState(@NonNull PhotoRepository.TagState state) {
        tagState = state;
        aiTagIds.clear();
        aiTagIds.addAll(state.aiTagIds);
        currentTagIds.clear();
        currentTagIds.addAll(state.currentTagIds());
        binding.tripText.setText(statusText(state));
        showTags();
        updateButtons();
    }

    @NonNull
    private static String statusText(@NonNull PhotoRepository.TagState state) {
        switch (state.analysisStatus) {
            case "complete":
                return state.aiTagIds.isEmpty()
                        ? "Jev가 고른 태그가 없어요. 목록에서 직접 추가할 수 있어요."
                        : "Jev가 고른 태그예요. 눌러서 끄거나 목록에서 추가하세요.";
            case "pending":
            case "processing":
                return "Jev가 아직 분석 중이에요. 나중에 다시 확인할 수 있어요.";
            default:
                return "자동 태그를 받지 못했어요. 목록에서 직접 추가할 수 있어요.";
        }
    }

    // Jev 태그는 체크 칩(끄고 켤 수 있음), 직접 추가한 태그는 X로 지우는 칩으로 보여 준다.
    private void showTags() {
        binding.tagChips.removeAllViews();
        for (String id : aiTagIds) {
            Chip chip = new Chip(this);
            chip.setText(tagLabels.getOrDefault(id, id));
            chip.setCheckable(true);
            chip.setChecked(currentTagIds.contains(id));
            chip.setOnCheckedChangeListener((v, checked) -> {
                if (checked) currentTagIds.add(id);
                else currentTagIds.remove(id);
            });
            binding.tagChips.addView(chip);
        }
        for (String id : currentTagIds) {
            if (aiTagIds.contains(id)) continue;
            Chip chip = new Chip(this);
            chip.setText(tagLabels.getOrDefault(id, id));
            chip.setCloseIconVisible(true);
            chip.setOnCloseIconClickListener(v -> {
                currentTagIds.remove(id);
                showTags();
            });
            binding.tagChips.addView(chip);
        }
    }

    // + 태그: 아직 붙지 않은 태그 중에서 고른다(서버는 목록에 있는 태그만 받는다).
    private void openTagPicker() {
        if (tagLabels.isEmpty()) return;
        List<String> ids = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (Map.Entry<String, String> entry : tagLabels.entrySet()) {
            if (currentTagIds.contains(entry.getKey()) || aiTagIds.contains(entry.getKey())) continue;
            ids.add(entry.getKey());
            labels.add(entry.getValue());
        }
        boolean[] checked = new boolean[ids.size()];
        new AlertDialog.Builder(this)
                .setTitle("태그 추가")
                .setMultiChoiceItems(labels.toArray(new String[0]), checked,
                        (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("추가", (dialog, w) -> {
                    for (int i = 0; i < ids.size(); i++) {
                        if (checked[i]) currentTagIds.add(ids.get(i));
                    }
                    showTags();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private boolean tagsChanged() {
        return tagState != null && !new HashSet<>(tagState.currentTagIds()).equals(currentTagIds);
    }

    private void saveTagsAndClose() {
        if (uploaded == null || busy) return;
        if (!tagsChanged()) {
            finish();
            return;
        }
        setBusy(true);
        photos.saveTags(uploaded.tripId, uploaded.photoId, tagState, new ArrayList<>(currentTagIds))
                .addOnCompleteListener(this, task -> {
                    setBusy(false);
                    if (task.isSuccessful()) {
                        Toast.makeText(this, "태그를 저장했어요", Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                    // 다른 기기에서 먼저 고쳤으면(aborted) 최신 태그를 다시 불러온다.
                    Toast.makeText(this, BackendErrors.message(task.getException()),
                            Toast.LENGTH_LONG).show();
                    loadTags(0);
                });
    }

    private void toggleVisibility() {
        if (uploaded == null || busy) return;
        String next = PhotoDocument.VISIBILITY_GROUP.equals(uploadedVisibility)
                ? PhotoDocument.VISIBILITY_PRIVATE : PhotoDocument.VISIBILITY_GROUP;
        setBusy(true);
        photos.setVisibility(uploaded.tripId, uploaded.photoId, next).addOnCompleteListener(this, task -> {
            setBusy(false);
            if (!task.isSuccessful()) {
                Toast.makeText(this, BackendErrors.message(task.getException()), Toast.LENGTH_LONG).show();
                return;
            }
            uploadedVisibility = next;
            Toast.makeText(this, PhotoDocument.VISIBILITY_GROUP.equals(next)
                    ? "그룹에 다시 공유했어요" : "공유를 취소했어요. 나만 볼 수 있어요.", Toast.LENGTH_SHORT).show();
            updateButtons();
        });
    }

    private void confirmServerDelete() {
        if (uploaded == null || busy) return;
        new AlertDialog.Builder(this)
                .setTitle("올린 사진 삭제")
                .setMessage("서버에서 사진과 태그·댓글·좋아요를 모두 지워요. 되돌릴 수 없어요.")
                .setPositiveButton("삭제", (dialog, which) -> {
                    setBusy(true);
                    photos.deletePhoto(uploaded.tripId, uploaded.photoId).addOnCompleteListener(this, task -> {
                        setBusy(false);
                        if (!task.isSuccessful()) {
                            Toast.makeText(this, BackendErrors.message(task.getException()),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        Toast.makeText(this, "사진을 삭제했어요", Toast.LENGTH_SHORT).show();
                        finish();
                    });
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void setBusy(boolean value) {
        busy = value;
        binding.loading.setVisibility(value ? View.VISIBLE : View.GONE);
        updateButtons();
    }

    private void renderUploadedButtons() {
        binding.noShareButton.setText(PhotoDocument.VISIBILITY_GROUP.equals(uploadedVisibility)
                ? "공유 취소" : "그룹에 공유");
        binding.noShareButton.setEnabled(!busy);
        binding.groupShareButton.setEnabled(!busy && (tagState == null || !tagState.waiting()
                || tagPollRounds >= 3));
        binding.addTagButton.setEnabled(!busy && tagState != null);
        binding.deletePhoto.setEnabled(!busy);
        binding.backButton.setEnabled(!busy);
    }

    // [병합 전] private boolean isNetworkConnected(){
    // [병합 전]     return true;
    // [병합 전]     private boolean getShareLocationChecked(){
    // [병합 전]         return true;
    // [병합 전]     }
    // [병합 전] }
}
