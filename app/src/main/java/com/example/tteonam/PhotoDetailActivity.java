package com.example.tteonam;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.AlbumRepository;
import com.example.tteonam.data.FirebaseProvider;
import com.example.tteonam.data.JpegEncoder;
import com.example.tteonam.databinding.ActivityPhotoDetailBinding;
import com.example.tteonam.databinding.DialogCommentsBinding;
import com.example.tteonam.databinding.ItemPhotoPageBinding;
import com.example.tteonam.util.TnLog;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.storage.FirebaseStorage;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// TODO: setDeleteButton 실행 위치 조정

// 앨범에서 선택한 기준, 사진(인덱스)에 맞춰서
public class PhotoDetailActivity extends AuthenticatedActivity {
    public static final String EXTRA_POSITION = "position";
    public static final String EXTRA_LIST = "list";
    public static final String EXTRA_TRIP_ID = "trip_id";

    private ActivityPhotoDetailBinding binding;

    private FirebaseFirestore fireStore;
    private FirebaseStorage firebaseStorage;

    private String tripId;
    private String uid;
    private ArrayList<String> photoIds;

    private final Map<String, PhotoDocument> docCache = new HashMap<>();
    private final Map<String, String> nameCache = new HashMap<>();   // uid -> 닉네임

    private final SimpleDateFormat timeFormat = new SimpleDateFormat("M월 d일 a h:mm", Locale.getDefault());

    private AlbumRepository albumRepository;

    private PhotoPageAdapter photoPageAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) {   // 로그인 안 돼 있으면 LoginActivity로 이동
            return;
        }
        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityPhotoDetailBinding.inflate(getLayoutInflater());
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
        photoIds = getIntent().getStringArrayListExtra(EXTRA_LIST);
        if (tripId == null || photoIds == null || photoIds.isEmpty()) {
            Toast.makeText(this, "사진 정보가 없어요", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        int index = getIntent().getIntExtra(EXTRA_POSITION, 0);
        TnLog.d(TnLog.ALBUM, "photo detail: " + photoIds.size() + "장 중 " + index + "번째부터");

        albumRepository = new AlbumRepository(this);

        setPager(index);
        setListeners();
    }

    private void setDeleteButton(String photoId, String userUid){
        // 테스트 용
        if(photoId == null || userUid == null || !userUid.equals(uid)){
            binding.deleteButton.setImageTintList(ColorStateList.valueOf(getResources().getColor(R.color.black)));
            binding.deleteButton.setEnabled(false);
        }
        else{
            binding.deleteButton.setImageTintList(ColorStateList.valueOf(getResources().getColor(R.color.white)));
            binding.deleteButton.setEnabled(true);
            binding.deleteButton.setOnClickListener(v -> {
                AlbumRepository repository = new AlbumRepository(PhotoDetailActivity.this);

                new AlertDialog.Builder(PhotoDetailActivity.this)
                        .setTitle("삭제")
                        .setMessage("이 사진을 삭제하시겠습니까?")
                        .setPositiveButton("삭제", (dialog, which) -> {
                            repository.deletePhoto(tripId, photoId);
                        })
                        .setNegativeButton("취소", (dialog, which) -> {
                            dialog.dismiss();
                        }).create().show();
            });
        }
    }

    // ───────────────────────── init ─────────────────────────

    private void setPager(int index) {
        photoPageAdapter = new PhotoPageAdapter(photoIds);
        binding.photoPager.setAdapter(photoPageAdapter);
        binding.photoPager.setOffscreenPageLimit(1);
        binding.photoPager.setCurrentItem(index, false);
        updatePageIndex(index);

        binding.photoPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updatePageIndex(position);
//                tryExecuteAction(position);
            }
        });
    }

    private void onServerDataLoaded(int position, String photoId, String userId){

    }

    private void tryExecuteAction(int position){

        String photoId = photoPageAdapter.getViewHolderAt(position).boundId;
        String userId = photoPageAdapter.getViewHolderAt(position).userId;
        Toast.makeText(PhotoDetailActivity.this, userId + "\n" + uid, Toast.LENGTH_SHORT).show();
        if(userId == null || photoId == null) return;

        setDeleteButton(photoId, userId);
    }

    private void setListeners() {
        binding.backButton.setOnClickListener(v -> finish());
    }

    private void updatePageIndex(int position) {
        binding.pageIndex.setText((position + 1) + " / " + photoIds.size());
    }

    // ───────────────────────── db ─────────────────────────
    private CollectionReference photosRef() {
        return fireStore.collection("trips")
                .document(tripId)
                .collection("photos");
    }

    private DocumentReference photoRef(String photoId) {
        return photosRef()
                .document(photoId);
    }

    // ───────────────────────── comments ─────────────────────────

    // 댓글 버튼 -> BottomSheetDialog
    // TODO: comments 쿼리
    private void showComments(String photoId) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        DialogCommentsBinding commentsBinding = DialogCommentsBinding.inflate(getLayoutInflater());
        dialog.setContentView(commentsBinding.getRoot());

        // 댓글 구현하기
        commentsBinding.emptyText.setVisibility(View.VISIBLE);
        commentsBinding.sendButton.setOnClickListener(v -> {
                Toast.makeText(this, "댓글 (준비 중)", Toast.LENGTH_SHORT).show();

                String comment = commentsBinding.commentInput.getText().toString();
                postComment(comment);
            }
        );

        // 댓글 입력 시 위치 조절
        if(dialog.getWindow() != null){
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        }

        dialog.show();
    }

    private void postComment(String comment){

    }

    // ───────────────────────── page recyclerView ─────────────────────────

    private class PhotoPageViewHolder extends RecyclerView.ViewHolder {
        private final ItemPhotoPageBinding page;

        private String boundId;
        private boolean originalShown;

        private String userId;

        private boolean like;
        private int likes;

        public PhotoPageViewHolder(@NonNull ItemPhotoPageBinding page) {
            super(page.getRoot());
            this.page = page;
        }

        void bind(String photoId) {
            boundId = photoId;
            originalShown = false;

            Glide.with(PhotoDetailActivity.this).clear(page.photoImage);
            page.photoLoading.setVisibility(View.VISIBLE);
            page.pageMessage.setVisibility(View.GONE);
            page.infoLayout.setVisibility(View.INVISIBLE);

            initLike(photoId);

            page.commentButton.setOnClickListener(v -> showComments(photoId));

            // TODO: 좋아요 (likes/{uid})
            page.likeButton.setOnClickListener(v -> convertLike());

            PhotoDocument cached = docCache.get(photoId);
            if (cached != null) {
                show(photoId, cached);
                return;
            }

            photoRef(photoId).get()
                    .addOnSuccessListener(PhotoDetailActivity.this, snapshot -> {
                        if (!photoId.equals(boundId)) return;
                        if (!snapshot.exists()) {
                            showMessage("삭제된 사진이에요");
                            return;
                        }
                        PhotoDocument doc = PhotoDocument.fromSnapshot(snapshot);
                        if (doc == null) {
                            showMessage("사진 정보를 읽지 못했어요");
                            return;
                        }
                        if (!PhotoDocument.STATUS_READY.equals(doc.getStatus())) {
                            showMessage("아직 올리는 중인 사진이에요");
                            return;
                        }

                        userId = doc.getAuthorId();
                        docCache.put(photoId, doc);

                        setDeleteButton(photoId, userId);

                        show(photoId, doc);
                    })
                    .addOnFailureListener(PhotoDetailActivity.this, e -> {
                        if (!photoId.equals(boundId)) return;
                        TnLog.d(TnLog.ALBUM, "사진 문서 읽기 실패: " + photoId, e);
                        if (e instanceof FirebaseFirestoreException
                                && ((FirebaseFirestoreException) e).getCode() == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                            showMessage("볼 수 없는 사진이에요");

                            // TODO: 사진 삭제 시 페이지 이동?
                        }
                        else {
                            showMessage("사진을 불러오지 못했어요");
                        }
                    });
        }

        // TODO: 중복 클릭 시
        void initLike(String photoId){
            photoRef(photoId)
                    .collection("like")
                    .get()
                    .addOnSuccessListener(PhotoDetailActivity.this, snapshot -> {
                        likes = snapshot.getDocuments().size();
                        like = snapshot.getDocuments().contains(uid);
                    })
                    .addOnFailureListener(PhotoDetailActivity.this, e ->{
                       TnLog.d(TnLog.ALBUM, e.toString());
                    });
            if(like){
                page.likeButton.setIconResource(R.drawable.ic_favorite_border);
            }
            else{
                page.likeButton.setIconResource(R.drawable.ic_favorite);
            }
            page.likeButton.setText(likes+"");
        }

        void convertLike(){
            if(like){
                page.likeButton.setIconResource(R.drawable.ic_favorite_border);
                like = false;
            }
            else{
                page.likeButton.setIconResource(R.drawable.ic_favorite);
                like = true;
            }
        }

        private void show(String photoId, PhotoDocument doc) {
            page.infoLayout.setVisibility(View.VISIBLE);

            Timestamp at = doc.getCapturedAt();
            page.capturedAtText.setText(at != null ? timeFormat.format(at.toDate()) : "");

            String place = doc.getPlaceName();
            page.placeText.setVisibility(place != null && !place.isEmpty() ? View.VISIBLE : View.GONE);
            page.placeText.setText(place);

            String comment = doc.getComment();
            page.commentText.setVisibility(comment != null && !comment.isEmpty() ? View.VISIBLE : View.GONE);
            page.commentText.setText(comment);

            setAuthor(photoId, doc.getAuthorId());
            loadImage(photoId, doc);
        }

        private void loadImage(String photoId, PhotoDocument doc) {
            String imagePath = doc.getImagePath();
            if (imagePath == null) {
                page.photoLoading.setVisibility(View.GONE);
                return;
            }
            firebaseStorage.getReference(imagePath).getBytes(JpegEncoder.MAX_IMAGE_BYTES)
                    .addOnSuccessListener(PhotoDetailActivity.this, bytes -> {
                        if (!photoId.equals(boundId)) return;
                        originalShown = true;
                        page.photoLoading.setVisibility(View.GONE);
                        Glide.with(PhotoDetailActivity.this)
                                .load(bytes)
                                .placeholder(page.photoImage.getDrawable())   // 바꾸는 동안 썸네일 유지 (깜빡임 방지)
                                .fitCenter()
                                .into(page.photoImage);
                    })
                    .addOnFailureListener(PhotoDetailActivity.this, e -> {
                        if (!photoId.equals(boundId)) return;
                        page.photoLoading.setVisibility(View.GONE);
                        TnLog.d(TnLog.ALBUM, "원본 받기 실패: " + photoId, e);
                    });
        }

        // 유저 닉네임 저장
        private void setAuthor(String photoId, String uid) {
            String cachedName = nameCache.get(uid);
            if (cachedName != null) {
                applyAuthor(cachedName);
                return;
            }
            applyAuthor("");
            fireStore.collection("trips").document(tripId).collection("members").document(uid).get()   // 남의 users/{uid}는 규칙상 못 읽음 → 여행 멤버 문서의 닉네임
                    .addOnSuccessListener(PhotoDetailActivity.this, snapshot -> {
                        String name = snapshot.getString("displayName");
                        if (name == null || name.isEmpty()) name = "알 수 없음";   // 탈퇴 등
                        nameCache.put(uid, name);
                        if (photoId.equals(boundId)) applyAuthor(name);
                    })
                    .addOnFailureListener(PhotoDetailActivity.this, e -> {
                        TnLog.d(TnLog.ALBUM, "작성자 읽기 실패: " + TnLog.shortId(uid), e);
                        if (photoId.equals(boundId)) applyAuthor("알 수 없음");
                    });
        }

        private void applyAuthor(String name) {
            page.authorName.setText(name);
            page.authorAvatar.setText(name.isEmpty() ? "" : name.substring(0, 1));
        }

        private void showMessage(String message) {
            page.photoLoading.setVisibility(View.GONE);
            page.infoLayout.setVisibility(View.GONE);
            page.pageMessage.setVisibility(View.VISIBLE);
            page.pageMessage.setText(message);
        }
    }

    private class PhotoPageAdapter extends RecyclerView.Adapter<PhotoPageViewHolder> {
        private final List<String> ids;

        private RecyclerView recyclerView;

        @Override
        public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
            super.onAttachedToRecyclerView(recyclerView);
            this.recyclerView = recyclerView;
        }

        @Override
        public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
            super.onDetachedFromRecyclerView(recyclerView);
            this.recyclerView = null;
        }

        private PhotoPageAdapter(List<String> ids) {
            this.ids = ids;
        }

        @NonNull
        @Override
        public PhotoPageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            // ViewPager2의 한 칸은 반드시 match_parent (item_photo_page.xml 맨 바깥)
            return new PhotoPageViewHolder(ItemPhotoPageBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull PhotoPageViewHolder holder, int position) {
            holder.bind(ids.get(position));
        }

        @Override
        public int getItemCount() {
            return ids.size();
        }


        @Override
        public void onViewAttachedToWindow(@NonNull PhotoPageViewHolder holder) {
            super.onViewAttachedToWindow(holder);
            try{
                setDeleteButton(holder.boundId, holder.userId);
            }
            catch(Exception e){
                TnLog.d(TnLog.ALBUM, "에러: " , e);
            }
        }

        public PhotoPageViewHolder getViewHolderAt(int position){
            if(recyclerView == null) return null;
            PhotoPageViewHolder holder = (PhotoPageViewHolder)recyclerView.findViewHolderForAdapterPosition(position);
            return holder;
        }
    }
}
