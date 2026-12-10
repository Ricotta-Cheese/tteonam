package com.example.tteonam;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.TextUtils;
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
import com.example.tteonam.data.PhotoRepository;
import com.example.tteonam.databinding.ActivityPhotoDetailBinding;
import com.example.tteonam.databinding.DialogCommentsBinding;
import com.example.tteonam.databinding.ItemCommentBinding;
import com.example.tteonam.databinding.ItemPhotoPageBinding;
import com.example.tteonam.util.PlaceFormatter;
import com.example.tteonam.util.TnLog;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.Chip;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.AggregateSource;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.GeoPoint;
import com.google.firebase.firestore.Query;
import com.google.firebase.storage.FirebaseStorage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class PhotoDetailActivity extends AuthenticatedActivity {
    public static final String EXTRA_POSITION = "position";
    public static final String EXTRA_LIST = "list";
    public static final String EXTRA_TRIP_ID = "trip_id";

    private static final int MAX_COMMENT_LENGTH = 300;

    private ActivityPhotoDetailBinding binding;

    private FirebaseFirestore fireStore;
    private FirebaseStorage firebaseStorage;

    private String tripId;
    private String uid;
    private ArrayList<String> photoIds;

    private final Map<String, PhotoDocument> docCache = new HashMap<>();
    private final Map<String, String> nameCache = new HashMap<>();   // uid -> 닉네임

    // 좋아요 상태 (페이지가 재사용돼도 유지되게 Activity에 둠)
    private final Map<String, Boolean> likedMap = new HashMap<>();     // photoId -> 내가 눌렀는지
    private final Map<String, Long> likeCountMap = new HashMap<>();    // photoId -> 좋아요 수
    private final Map<String, Long> commentCountMap = new HashMap<>(); // photoId -> 댓글 수
    private final Set<String> likeBusy = new HashSet<>();              // 요청 중인 사진 (연타 방지)

    // 공개 범위를 이 화면에서 바꾼 사진 (photoId -> group/private). 캐시된 문서보다 우선
    private final Map<String, String> visibilityMap = new HashMap<>();
    private final Set<String> visibilityBusy = new HashSet<>();
    // 태그: photoId -> 표시 이름 목록 (tags/current.finalTagIds + 태그 목록)
    private final Map<String, List<String>> tagCache = new HashMap<>();
    private PhotoRepository photoRepository;

    private final SimpleDateFormat timeFormat = new SimpleDateFormat("M월 d일 a h:mm", Locale.KOREA);

    private AlbumRepository albumRepository;

    private PhotoPageAdapter photoPageAdapter;

    private boolean deleting = false;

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
        if (tripId == null || uid == null || photoIds == null || photoIds.isEmpty()) {
            Toast.makeText(this, "사진 정보가 없어요", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        int index = getIntent().getIntExtra(EXTRA_POSITION, 0);
        index = Math.max(0, Math.min(index, photoIds.size() - 1));
        TnLog.d(TnLog.DETAIL, "photo detail: " + photoIds.size() + "장 중 " + index + "번째부터");

        albumRepository = new AlbumRepository(this);
        photoRepository = new PhotoRepository(this);

        setPager(index);
        setListeners();
    }

    // ───────────────────────── init ─────────────────────────

    private void setPager(int index) {
        photoPageAdapter = new PhotoPageAdapter(photoIds);
        binding.photoPager.setAdapter(photoPageAdapter);
        binding.photoPager.setOffscreenPageLimit(1);
        binding.photoPager.setCurrentItem(index, false);
        updatePageIndex(index);
        updateDeleteButton();

        binding.photoPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updatePageIndex(position);
                updateDeleteButton();
            }
        });
    }

    private void setListeners() {
        binding.backButton.setOnClickListener(v -> finish());
        binding.deleteButton.setOnClickListener(v -> confirmDelete());
    }

    private void updatePageIndex(int position) {
        binding.pageIndex.setText((position + 1) + " / " + photoIds.size());
    }

    @Nullable
    private String currentPhotoId() {
        int position = binding.photoPager.getCurrentItem();
        return (position >= 0 && position < photoIds.size()) ? photoIds.get(position) : null;
    }

    // ───────────────────────── delete ─────────────────────────

    // 삭제 버튼은 화면에 하나 -> 지금 보고 있는 사진이 내 사진일 때만 보임
    // (옆 페이지는 미리 bind되므로 bind 안에서 버튼을 바꾸면 옆 사진 기준이 돼 버림)
    private void updateDeleteButton() {
        String photoId = currentPhotoId();
        PhotoDocument doc = (photoId != null) ? docCache.get(photoId) : null;
        boolean mine = doc != null && uid.equals(doc.getAuthorId());
        binding.deleteButton.setVisibility(mine ? View.VISIBLE : View.GONE);
        binding.deleteButton.setEnabled(!deleting);
    }

    private void confirmDelete() {
        String photoId = currentPhotoId();
        if (photoId == null || deleting) return;
        new AlertDialog.Builder(this)
                .setTitle("사진 삭제")
                .setMessage("이 사진을 삭제할까요?\n좋아요와 댓글도 함께 지워지고 되돌릴 수 없어요.")
                .setPositiveButton("삭제", (dialog, which) -> deletePhoto(photoId))
                .setNegativeButton("취소", null)
                .show();
    }

    private void deletePhoto(String photoId) {
        deleting = true;
        updateDeleteButton();
        albumRepository.deletePhoto(tripId, photoId)
                .addOnSuccessListener(this, unused -> {
                    deleting = false;
                    Toast.makeText(this, "사진을 삭제했어요", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);   // 앨범이 돌아왔을 때 다시 불러오도록 (AlbumActivity에서 처리)
                    removePage(photoId);
                })
                .addOnFailureListener(this, e -> {
                    deleting = false;
                    updateDeleteButton();
                    TnLog.d(TnLog.DETAIL, "사진 삭제 실패: " + photoId, e);
                    Toast.makeText(this, "삭제하지 못했어요", Toast.LENGTH_SHORT).show();
                });
    }

    // 지운 사진을 목록에서 빼고 옆 사진으로 (마지막 한 장이면 닫기)
    private void removePage(String photoId) {
        int position = photoIds.indexOf(photoId);
        docCache.remove(photoId);
        if (position < 0) return;
        photoIds.remove(position);
        if (photoIds.isEmpty()) {
            finish();
            return;
        }
        photoPageAdapter.notifyItemRemoved(position);
        int current = binding.photoPager.getCurrentItem();
        updatePageIndex(current);
        updateDeleteButton();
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

    // ───────────────────────── visibility ─────────────────────────

    private String visibilityOf(String photoId, PhotoDocument doc) {
        String changed = visibilityMap.get(photoId);
        return changed != null ? changed : doc.getVisibility();
    }

    // 그룹 공유 <-> 나만 보기 (작성자만, 서버 함수 setPhotoVisibility)
    // 나만 보기로 바꾸면 좋아요·댓글은 그룹원에게 안 보임 (서버가 지우는지는 서버 정책)
    private void confirmVisibility(String photoId, String current, Runnable onChanged) {
        if (visibilityBusy.contains(photoId)) return;
        boolean toPrivate = PhotoDocument.VISIBILITY_GROUP.equals(current);
        String next = toPrivate ? PhotoDocument.VISIBILITY_PRIVATE : PhotoDocument.VISIBILITY_GROUP;
        new AlertDialog.Builder(this)
                .setMessage(toPrivate ? "이 사진을 나만 보기로 바꿀까요?\n그룹원은 더 이상 볼 수 없어요." : "이 사진을 그룹에 공유할까요?")
                .setPositiveButton(toPrivate ? "나만 보기" : "공유", (d, w) -> {
                    visibilityBusy.add(photoId);
                    onChanged.run();
                    photoRepository.setVisibility(tripId, photoId, next)
                            .addOnSuccessListener(this, unused -> {
                                visibilityBusy.remove(photoId);
                                visibilityMap.put(photoId, next);
                                setResult(RESULT_OK);   // 앨범이 돌아왔을 때 다시 불러옴
                                Toast.makeText(this, toPrivate ? "나만 보기로 바꿨어요" : "그룹에 공유했어요", Toast.LENGTH_SHORT).show();
                                onChanged.run();
                            })
                            .addOnFailureListener(this, e -> {
                                visibilityBusy.remove(photoId);
                                TnLog.d(TnLog.ALBUM, "공개 범위 변경 실패: " + photoId, e);
                                Toast.makeText(this, "공개 범위를 바꾸지 못했어요", Toast.LENGTH_SHORT).show();
                                onChanged.run();
                            });
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // ───────────────────────── tags ─────────────────────────

    private interface OnTagsLoaded {
        void onLoaded(List<String> labels);
    }

    // tags/current(멤버 읽기 가능)의 finalTagIds -> 태그 목록(getPhotoTagCatalog, 앱 실행 중 한 번)으로 이름 바꾸기
    // 아직 분석 전이거나 태그가 없으면 빈 목록
    private void loadTags(String photoId, OnTagsLoaded callback) {
        List<String> cached = tagCache.get(photoId);
        if (cached != null) {
            callback.onLoaded(cached);
            return;
        }
        photoRef(photoId).collection("tags").document("current").get()
                .addOnSuccessListener(this, snapshot -> {
                    List<String> ids = new ArrayList<>();
                    Object raw = snapshot.get("finalTagIds");
                    if (raw instanceof List) {
                        for (Object id : (List<?>) raw) if (id instanceof String) ids.add((String) id);
                    }
                    if (ids.isEmpty()) {
                        tagCache.put(photoId, new ArrayList<>());
                        callback.onLoaded(new ArrayList<>());
                        return;
                    }
                    photoRepository.loadTagCatalog()
                            .addOnCompleteListener(this, task -> {
                                Map<String, String> catalog = task.isSuccessful() ? task.getResult() : new HashMap<>();
                                List<String> labels = new ArrayList<>();
                                for (String id : ids) {
                                    String label = catalog.get(id);
                                    labels.add(label != null ? label : id);
                                }
                                tagCache.put(photoId, labels);
                                callback.onLoaded(labels);
                            });
                })
                .addOnFailureListener(this, e -> TnLog.d(TnLog.ALBUM, "태그 읽기 실패: " + photoId, e));
    }

    // ───────────────────────── like ─────────────────────────

    // 내가 눌렀는지(likes/{uid} 있는지) + 전체 수(count) 불러오기
    private void loadLike(String photoId, Runnable onLoaded) {
        CollectionReference likes = photoRef(photoId).collection("likes");
        likes.document(uid).get()
                .addOnSuccessListener(this, snapshot -> {
                    likedMap.put(photoId, snapshot.exists());
                    onLoaded.run();
                })
                .addOnFailureListener(this, e -> TnLog.d(TnLog.DETAIL, "좋아요 상태 읽기 실패: " + photoId, e));

        likes.count().get(AggregateSource.SERVER)
                .addOnSuccessListener(this, result -> {
                    likeCountMap.put(photoId, result.getCount());
                    onLoaded.run();
                })
                .addOnFailureListener(this, e -> TnLog.d(TnLog.DETAIL, "좋아요 수 읽기 실패: " + photoId, e));
    }

    // 누르면 바로 화면을 바꾸고(빠르게 보이게) 실패하면 되돌림
    private void toggleLike(String photoId, Runnable onChanged) {
        if (likeBusy.contains(photoId) || !likedMap.containsKey(photoId)) return;   // 요청 중이거나 아직 상태를 모름
        boolean liked = Boolean.TRUE.equals(likedMap.get(photoId));
        long count = likeCountMap.containsKey(photoId) ? likeCountMap.get(photoId) : 0L;

        likeBusy.add(photoId);
        likedMap.put(photoId, !liked);
        likeCountMap.put(photoId, Math.max(0, count + (liked ? -1 : 1)));
        onChanged.run();

        DocumentReference myLike = photoRef(photoId).collection("likes").document(uid);
        com.google.android.gms.tasks.Task<Void> task;
        if (liked) {
            task = myLike.delete();
        } else {
            Map<String, Object> data = new HashMap<>();
            data.put("createdAt", FieldValue.serverTimestamp());   // 필드는 createdAt 하나만 (서버 규칙)
            task = myLike.set(data);
        }
        task.addOnCompleteListener(this, t -> {
            likeBusy.remove(photoId);
            if (!t.isSuccessful()) {
                TnLog.d(TnLog.DETAIL, "좋아요 변경 실패: " + photoId, t.getException());
                likedMap.put(photoId, liked);
                likeCountMap.put(photoId, count);
                onChanged.run();
                Toast.makeText(this, "좋아요를 바꾸지 못했어요", Toast.LENGTH_SHORT).show();
            }
        });
    }

    // ───────────────────────── comments ─────────────────────────

    private void loadCommentCount(String photoId, Runnable onLoaded) {
        photoRef(photoId).collection("comments").count().get(AggregateSource.SERVER)
                .addOnSuccessListener(this, result -> {
                    commentCountMap.put(photoId, result.getCount());
                    onLoaded.run();
                })
                .addOnFailureListener(this, e -> TnLog.d(TnLog.DETAIL, "댓글 수 읽기 실패: " + photoId, e));
    }

    // 댓글 버튼 -> BottomSheetDialog (열 때 목록을 받음)
    private void showComments(String photoId, Runnable onCountChanged) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        DialogCommentsBinding commentsBinding = DialogCommentsBinding.inflate(getLayoutInflater());
        dialog.setContentView(commentsBinding.getRoot());

        CommentAdapter adapter = new CommentAdapter(comment -> confirmDeleteComment(photoId, comment, commentsBinding, onCountChanged));
        commentsBinding.commentList.setAdapter(adapter);
        commentsBinding.commentList.setTag(adapter);

        commentsBinding.sendButton.setOnClickListener(v -> postComment(photoId, commentsBinding, onCountChanged));

        // 댓글 입력 시 위치 조절
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        }

        dialog.show();
        loadComments(photoId, commentsBinding);
    }

    private void loadComments(String photoId, DialogCommentsBinding commentsBinding) {
        CommentAdapter adapter = (CommentAdapter) commentsBinding.commentList.getTag();
        commentsBinding.commentLoading.setVisibility(View.VISIBLE);
        commentsBinding.emptyText.setVisibility(View.GONE);

        photoRef(photoId).collection("comments")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .get()
                .addOnSuccessListener(this, snapshot -> {
                    commentsBinding.commentLoading.setVisibility(View.GONE);
                    List<Comment> comments = new ArrayList<>();
                    for (DocumentSnapshot document : snapshot.getDocuments()) {
                        Comment comment = Comment.from(document);
                        if (comment != null) comments.add(comment);
                    }
                    adapter.submit(comments);
                    commentsBinding.emptyText.setVisibility(comments.isEmpty() ? View.VISIBLE : View.GONE);
                    if (!comments.isEmpty()) commentsBinding.commentList.scrollToPosition(comments.size() - 1);
                    commentCountMap.put(photoId, (long) comments.size());
                })
                .addOnFailureListener(this, e -> {
                    commentsBinding.commentLoading.setVisibility(View.GONE);
                    TnLog.d(TnLog.DETAIL, "댓글 불러오기 실패: " + photoId, e);
                    Toast.makeText(this, "댓글을 불러오지 못했어요", Toast.LENGTH_SHORT).show();
                });
    }

    private void postComment(String photoId, DialogCommentsBinding commentsBinding, Runnable onCountChanged) {
        CharSequence input = commentsBinding.commentInput.getText();
        String body = (input != null) ? input.toString().trim() : "";
        if (body.isEmpty()) return;
        if (body.length() > MAX_COMMENT_LENGTH) {
            Toast.makeText(this, "댓글은 " + MAX_COMMENT_LENGTH + "자까지 쓸 수 있어요", Toast.LENGTH_SHORT).show();
            return;
        }

        Map<String, Object> data = new HashMap<>();
        data.put("authorId", uid);
        data.put("body", body);
        data.put("createdAt", FieldValue.serverTimestamp());
        data.put("updatedAt", FieldValue.serverTimestamp());

        commentsBinding.sendButton.setEnabled(false);   // 연타 방지
        photoRef(photoId).collection("comments").add(data)
                .addOnSuccessListener(this, ref -> {
                    commentsBinding.sendButton.setEnabled(true);
                    commentsBinding.commentInput.setText("");
                    loadComments(photoId, commentsBinding);   // 서버 시각이 채워진 목록으로 다시 받기
                    long count = commentCountMap.containsKey(photoId) ? commentCountMap.get(photoId) : 0L;
                    commentCountMap.put(photoId, count + 1);
                    onCountChanged.run();
                })
                .addOnFailureListener(this, e -> {
                    commentsBinding.sendButton.setEnabled(true);
                    TnLog.d(TnLog.DETAIL, "댓글 쓰기 실패: " + photoId, e);
                    Toast.makeText(this, "댓글을 올리지 못했어요", Toast.LENGTH_SHORT).show();
                });
    }

    // 내 댓글만 삭제 (수정은 생략)
    private void confirmDeleteComment(String photoId, Comment comment, DialogCommentsBinding commentsBinding, Runnable onCountChanged) {
        if (!uid.equals(comment.authorId)) return;
        new AlertDialog.Builder(this)
                .setMessage("이 댓글을 삭제할까요?")
                .setPositiveButton("삭제", (d, w) ->
                        photoRef(photoId).collection("comments").document(comment.id).delete()
                                .addOnSuccessListener(this, unused -> {
                                    loadComments(photoId, commentsBinding);
                                    long count = commentCountMap.containsKey(photoId) ? commentCountMap.get(photoId) : 1L;
                                    commentCountMap.put(photoId, Math.max(0, count - 1));
                                    onCountChanged.run();
                                })
                                .addOnFailureListener(this, e -> {
                                    TnLog.d(TnLog.DETAIL, "댓글 삭제 실패: " + comment.id, e);
                                    Toast.makeText(this, "댓글을 삭제하지 못했어요", Toast.LENGTH_SHORT).show();
                                }))
                .setNegativeButton("취소", null)
                .show();
    }

    // 닉네임: trips/{tripId}/members/{uid}.displayName (남의 users/{uid}는 규칙상 못 읽음), 캐시
    private interface OnNameLoaded {
        void onLoaded(String name);
    }

    private void loadName(String userUid, OnNameLoaded callback) {
        String cachedName = nameCache.get(userUid);
        if (cachedName != null) {
            callback.onLoaded(cachedName);
            return;
        }

        fireStore.collection("trips").document(tripId).collection("members").document(userUid).get()
                .addOnSuccessListener(this, snapshot -> {
                    String name = snapshot.getString("displayName");
                    if (name == null || name.isEmpty()) name = "알 수 없음";   // 그룹을 나간 사람 등
                    nameCache.put(userUid, name);
                    callback.onLoaded(name);
                })
                .addOnFailureListener(this, e -> {
                    TnLog.d(TnLog.DETAIL, "닉네임 읽기 실패: " + TnLog.shortId(userUid), e);
                    callback.onLoaded("알 수 없음");
                });
    }

    // ───────────────────────── comment recyclerView ─────────────────────────

    private static class Comment {
        private final String id;
        private final String authorId;
        private final String body;
        @Nullable
        private final Timestamp createdAt;

        private Comment(String id, String authorId, String body, @Nullable Timestamp createdAt) {
            this.id = id;
            this.authorId = authorId;
            this.body = body;
            this.createdAt = createdAt;
        }

        @Nullable
        private static Comment from(DocumentSnapshot document) {
            String authorId = document.getString("authorId");
            String body = document.getString("body");
            if (authorId == null || body == null) return null;
            return new Comment(document.getId(), authorId, body, document.getTimestamp("createdAt"));
        }
    }

    private interface OnCommentLongClick {
        void onLongClick(Comment comment);
    }

    private class CommentViewHolder extends RecyclerView.ViewHolder {
        private final ItemCommentBinding itemBinding;

        CommentViewHolder(@NonNull ItemCommentBinding itemBinding) {
            super(itemBinding.getRoot());
            this.itemBinding = itemBinding;
        }

        void bind(Comment comment) {
            itemBinding.commentBody.setText(comment.body);
            itemBinding.commentTime.setText(comment.createdAt != null ? timeFormat.format(comment.createdAt.toDate()) : "");
            itemBinding.commentAuthor.setText("");
            itemBinding.commentAvatar.setText("");
            itemBinding.commentAuthor.setTag(comment.id);
            loadName(comment.authorId, name -> {
                if (!comment.id.equals(itemBinding.commentAuthor.getTag())) return;   // 칸이 재사용됨
                itemBinding.commentAuthor.setText(name);
                itemBinding.commentAvatar.setText(name.substring(0, 1));
            });
        }
    }

    private class CommentAdapter extends RecyclerView.Adapter<CommentViewHolder> {
        private final List<Comment> items = new ArrayList<>();
        private final OnCommentLongClick longClick;

        CommentAdapter(OnCommentLongClick longClick) {
            this.longClick = longClick;
        }

        void submit(List<Comment> comments) {
            items.clear();
            items.addAll(comments);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public CommentViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new CommentViewHolder(ItemCommentBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull CommentViewHolder holder, int position) {
            Comment comment = items.get(position);
            holder.bind(comment);
            holder.itemView.setOnLongClickListener(v -> {
                longClick.onLongClick(comment);
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    // ───────────────────────── page recyclerView ─────────────────────────

    private class PhotoPageViewHolder extends RecyclerView.ViewHolder {
        private final ItemPhotoPageBinding page;

        private String boundId;
        @Nullable
        private String imageLoadedFor;   // 이 칸에 사진을 받기 시작한 photoId

        public PhotoPageViewHolder(@NonNull ItemPhotoPageBinding page) {
            super(page.getRoot());
            this.page = page;
        }

        void bind(String photoId) {
            boundId = photoId;
            imageLoadedFor = null;

            Glide.with(PhotoDetailActivity.this).clear(page.photoImage);
            page.photoLoading.setVisibility(View.VISIBLE);
            page.pageMessage.setVisibility(View.GONE);
            page.infoLayout.setVisibility(View.INVISIBLE);

            page.likeButton.setOnClickListener(v -> toggleLike(photoId, () -> renderCounts(photoId)));
            page.commentButton.setOnClickListener(v -> showComments(photoId, () -> renderCounts(photoId)));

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
                        docCache.put(photoId, doc);
                        if (photoId.equals(currentPhotoId())) updateDeleteButton();   // 지금 보는 사진이면 버튼 갱신
                        show(photoId, doc);
                    })
                    .addOnFailureListener(PhotoDetailActivity.this, e -> {
                        if (!photoId.equals(boundId)) return;
                        TnLog.d(TnLog.DETAIL, "사진 문서 읽기 실패: " + photoId, e);
                        if (e instanceof FirebaseFirestoreException
                                && ((FirebaseFirestoreException) e).getCode() == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                            showMessage("볼 수 없는 사진이에요");
                        } else {
                            showMessage("사진을 불러오지 못했어요");
                        }
                    });
        }

        private void show(String photoId, PhotoDocument doc) {
            page.infoLayout.setVisibility(View.VISIBLE);

            Timestamp at = doc.getCapturedAt();
            page.capturedAtText.setText(at != null ? timeFormat.format(at.toDate()) : "");

            showPlace(photoId, doc);

            String comment = doc.getComment();
            page.commentText.setVisibility(comment != null && !comment.isEmpty() ? View.VISIBLE : View.GONE);
            page.commentText.setText(comment);

            renderVisibility(photoId, doc);
            showTags(photoId);

            // 좋아요·댓글은 그룹 공유 사진에만 (나만 보기 사진은 서버가 막음)
            boolean shared = PhotoDocument.VISIBILITY_GROUP.equals(visibilityOf(photoId, doc));
            page.likeButton.setVisibility(shared ? View.VISIBLE : View.GONE);
            page.commentButton.setVisibility(shared ? View.VISIBLE : View.GONE);
            if (shared) {
                renderCounts(photoId);
                if (!likedMap.containsKey(photoId)) loadLike(photoId, () -> renderCounts(photoId));
                if (!commentCountMap.containsKey(photoId)) loadCommentCount(photoId, () -> renderCounts(photoId));
            }

            setAuthor(photoId, doc.getAuthorId());
            if (!photoId.equals(imageLoadedFor)) {   // 공개 범위만 바꿔서 다시 그릴 때는 사진을 다시 안 받음
                imageLoadedFor = photoId;
                loadImage(photoId, doc);
            }
        }

        // 작성자에게만 공개 범위 줄. 바꾸면 좋아요·댓글 버튼도 다시 그림(show 다시 부르기)
        private void renderVisibility(String photoId, PhotoDocument doc) {
            boolean mine = uid.equals(doc.getAuthorId());
            page.visibilityRow.setVisibility(mine ? View.VISIBLE : View.GONE);
            if (!mine) return;
            String current = visibilityOf(photoId, doc);
            boolean shared = PhotoDocument.VISIBILITY_GROUP.equals(current);
            boolean busy = visibilityBusy.contains(photoId);
            page.visibilityText.setText(shared ? "그룹에 공유 중" : "나만 보기");
            page.visibilityButton.setText(busy ? "바꾸는 중…" : (shared ? "나만 보기로 바꾸기" : "그룹에 공유하기"));
            page.visibilityButton.setEnabled(!busy);
            page.visibilityButton.setOnClickListener(v -> confirmVisibility(photoId, current, () -> {
                if (photoId.equals(boundId)) show(photoId, doc);
            }));
        }

        private void showTags(String photoId) {
            page.tagChips.removeAllViews();
            page.tagChips.setVisibility(View.GONE);
            loadTags(photoId, labels -> {
                if (!photoId.equals(boundId)) return;
                page.tagChips.removeAllViews();
                for (String label : labels) {
                    Chip chip = new Chip(PhotoDetailActivity.this);
                    chip.setText("#" + label);
                    chip.setClickable(false);
                    chip.setCheckable(false);
                    chip.setTextSize(12);
                    chip.setChipMinHeight(28 * getResources().getDisplayMetrics().density);
                    chip.setChipBackgroundColor(ColorStateList.valueOf(
                            ContextCompat.getColor(PhotoDetailActivity.this, R.color.tn_primary_soft)));
                    chip.setTextColor(ContextCompat.getColor(PhotoDetailActivity.this, R.color.tn_primary));
                    chip.setChipStrokeWidth(0);
                    page.tagChips.addView(chip);
                }
                page.tagChips.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
            });
        }

        // 하트 모양·좋아요 수·댓글 수 (지금 이 칸이 그 사진일 때만)
        private void renderCounts(String photoId) {
            if (!photoId.equals(boundId)) return;
            boolean liked = Boolean.TRUE.equals(likedMap.get(photoId));
            page.likeButton.setIconResource(liked ? R.drawable.ic_favorite : R.drawable.ic_favorite_border);
            Long likes = likeCountMap.get(photoId);
            page.likeButton.setText(likes != null ? String.valueOf(likes) : "");
            Long comments = commentCountMap.get(photoId);
            page.commentButton.setText(comments != null && comments > 0 ? "댓글 " + comments : "댓글");
        }

        // 위치: 좌표가 있으면 "서울특별시 마포구"처럼 자세히, 없으면 서버 placeName
        private void showPlace(String photoId, PhotoDocument doc) {
            String placeName = doc.getPlaceName();
            setPlaceText(placeName);
            GeoPoint point = doc.getLocation();
            if (point == null) return;
            PlaceFormatter.format(PhotoDetailActivity.this, point.getLatitude(), point.getLongitude())
                    .addOnSuccessListener(PhotoDetailActivity.this, address -> {
                        if (!photoId.equals(boundId) || address.isEmpty()) return;
                        setPlaceText(address);
                    });
        }

        private void setPlaceText(@Nullable String place) {
            page.placeText.setVisibility(!TextUtils.isEmpty(place) ? View.VISIBLE : View.GONE);
            page.placeText.setText(place);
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
                        TnLog.d(TnLog.DETAIL, "원본 받기 실패: " + photoId, e);
                    });
        }

        private void setAuthor(String photoId, String authorUid) {
            applyAuthor("");
            loadName(authorUid, name -> {
                if (photoId.equals(boundId)) applyAuthor(name);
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
    }
}
