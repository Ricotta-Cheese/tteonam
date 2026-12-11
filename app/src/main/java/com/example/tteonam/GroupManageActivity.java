package com.example.tteonam;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.AwardSeenStore;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.FirebaseProvider;
import com.example.tteonam.data.InviteCodes;
import com.example.tteonam.data.JpegEncoder;
import com.example.tteonam.data.ServerClock;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.databinding.ActivityGroupManageBinding;
import com.example.tteonam.databinding.ItemGroupRowBinding;
import com.example.tteonam.databinding.ItemMemberBinding;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.journeyapps.barcodescanner.BarcodeEncoder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
// [병합 전] import android.net.Uri;
// [병합 전] import android.util.Log;
// [병합 전] import androidx.activity.result.ActivityResult;
// [병합 전] import androidx.activity.result.ActivityResultCallback;
// [병합 전] import androidx.appcompat.app.AppCompatActivity;
// [병합 전] import androidx.lifecycle.ViewTreeLifecycleOwner;

// 현재 여행의 정보·멤버·초대 코드. 여행 데이터는 서버(trips/{tripId})에서 읽는다.
public class GroupManageActivity extends AuthenticatedActivity {
    private ActivityGroupManageBinding binding;
    // [병합 전] private String groupName;
    // [병합 전] private String groupImage;
    // [병합 전] private String inviteCode;
    // [병합 전] private long getStartTime;
    // [병합 전] ArrayList<Member> members = new ArrayList<>();
    private TripRepository repository;

    @Nullable private TripRepository.TripInfo trip;
    @Nullable private TripRepository.Invite invite;
    private final ArrayList<Member> members = new ArrayList<>();
    private MemberAdapter adapter;
    private boolean issuingInvite = false;
    private static final ExecutorService IMAGE_IO = Executors.newSingleThreadExecutor();
    private boolean uploadingCover = false;

    // 방장이 대표 이미지를 바꿀 때 쓰는 사진 선택기
    private final ActivityResultLauncher<PickVisualMediaRequest> coverPicker = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri == null) {
                    TnLog.d(TnLog.GROUP, "대표 이미지 변경 취소");
                    return;
                }
                uploadCover(uri);
            });

    // 만료 시간 표시를 1분마다 갱신
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable expiryTicker = new Runnable() {
        @Override
        public void run() {
            renderInvite();
            handler.postDelayed(this, 30_000);
        }
    };

    private final ActivityResultLauncher<Intent> tripLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                // 생성·참여가 끝나면 서버에서 다시 읽는다(현재 여행은 저장소에 기록돼 있음).
                TnLog.d(TnLog.GROUP, "생성/참여 화면 결과: " + result.getResultCode());
                if (result.getResultCode() == RESULT_OK) {
                    loadTrip();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) {
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        // [병합 전] //setContentView(R.layout.activity_group_manage);
        binding = ActivityGroupManageBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        // [병합 전] //test
        // [병합 전] //groupName = "테스트";
        // [병합 전] //화면 상태 확인
        // [병합 전] groupViewUpdate();
        // [병합 전] //멤버확인
        // [병합 전] loadMembers();
        repository = new TripRepository(this);

        adapter = new MemberAdapter(members);
        binding.rvMembers.setLayoutManager(new LinearLayoutManager(this));
        // [병합 전] binding.rvMembers.setAdapter(new MemberAdapter(members));
        // [병합 전] ActivityResultLauncher<Intent> launcher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), new ActivityResultCallback<ActivityResult>() {
        // [병합 전]     @Override
        // [병합 전]     public void onActivityResult(ActivityResult o) {
        // [병합 전]         if(o.getResultCode() == RESULT_OK && o.getData() != null) {
        // [병합 전]             Intent data = o.getData();
        // [병합 전]             SimpleDateFormat fmt = new SimpleDateFormat("yyyy.MM.dd.", Locale.KOREA);
        // [병합 전]             fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        // [병합 전]             //그룹 이미지
        // [병합 전]             groupImage = data.getStringExtra("groupImage");
        // [병합 전]             if(groupImage != null){
        // [병합 전]                 binding.ivGroupImage.setImageURI(Uri.parse(groupImage));
        // [병합 전]             }
        // [병합 전]             //그룹이름
        // [병합 전]             groupName = data.getStringExtra("groupName");
        // [병합 전]             binding.tvGroupName.setText(groupName);
        // [병합 전]             //시작날짜
        // [병합 전]             long startDate = data.getLongExtra("startDate",-1);
        // [병합 전]             binding.gmStartDate.setText(fmt.format(new Date(startDate)));
        // [병합 전]             //종료날짜
        // [병합 전]             long endDate = data.getLongExtra("endDate",-1);
        // [병합 전]             binding.gmEndDate.setText(fmt.format(new Date(endDate)));
        // [병합 전]             //초대 코드
        // [병합 전]             inviteCode = data.getStringExtra("inviteCode");
        // [병합 전]             binding.tvInviteCode.setText(inviteCode);
        // [병합 전]             makeQr();
        // [병합 전]             //초대코드 시작시간
        // [병합 전]             getStartTime = data.getLongExtra("currentTime",-1);
        // [병합 전]             groupViewUpdate();
        // [병합 전]         }
        // [병합 전]     }
        // [병합 전] });
        binding.rvMembers.setAdapter(adapter);

        //코드복사터치
        binding.btnCopy.setOnClickListener(view -> {
            // [병합 전] //시스템한테 클립보드관리자를 받는다.
            if (invite == null) return;
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            // [병합 전] //복사할 문자열을 포장에 담는다.
            // [병합 전] ClipData clip = ClipData.newPlainText("inviteCode",inviteCode);
            // [병합 전] //클립보드에 올린다.
            // [병합 전] clipboard.setPrimaryClip(clip);
            // [병합 전] //토스트 띄우기
            clipboard.setPrimaryClip(ClipData.newPlainText("inviteCode", invite.code));
            TnLog.d(TnLog.GROUP, "초대 코드 복사");
            Toast.makeText(this, "복사완료", Toast.LENGTH_SHORT).show();
        });

        // [병합 전] //back버튼
        // [병합 전] binding.btnBack.setOnClickListener(new View.OnClickListener() {
        // [병합 전]     @Override
        // [병합 전]     public void onClick(View view) {
        // [병합 전]         finish();
        // [병합 전]     }
        // [병합 전] });
        // 코드가 없거나 만료됐으면 눌러서 새로 발급
        View.OnClickListener issue = view -> {
            if (invite == null || invite.expiresAt <= ServerClock.now()) issueInvite();
        };
        binding.tvInviteCode.setOnClickListener(issue);
        binding.ivQr.setOnClickListener(issue);

        binding.btnBack.setOnClickListener(view -> finish());

        //+새 그룹 버튼
        // [병합 전] binding.btnNewGroup.setOnClickListener(new View.OnClickListener() {
        // [병합 전]     @Override
        // [병합 전]     public void onClick(View view) {
        // [병합 전]         launcher.launch(new Intent(GroupManageActivity.this, GroupCreateActivity.class));
        // [병합 전]     }
        binding.btnNewGroup.setOnClickListener(view -> {
            TnLog.i(TnLog.SCREEN, "GroupManageActivity → GroupCreateActivity");
            tripLauncher.launch(new Intent(this, GroupCreateActivity.class));
        });

        //그룹참여 버튼
        // [병합 전] binding.btnJoinGroup.setOnClickListener(new View.OnClickListener() {
        // [병합 전]     @Override
        // [병합 전]     public void onClick(View view) {
        // [병합 전]         startActivity(new Intent(GroupManageActivity.this, GroupJoinActivity.class));
        // [병합 전]     }
        binding.btnJoinGroup.setOnClickListener(view -> {
            TnLog.i(TnLog.SCREEN, "GroupManageActivity → GroupJoinActivity");
            tripLauncher.launch(new Intent(this, GroupJoinActivity.class));
        });

        binding.btnLeaveGroup.setOnClickListener(view -> confirmLeave());

        // [병합 전] //여행끝내기 버튼
        // [병합 전] binding.btnEndTrip.setOnClickListener(new View.OnClickListener() {
        // [병합 전]     @Override
        // [병합 전]     public void onClick(View view) {
        // [병합 전]         //강제종료
        // [병합 전]     }
        // [병합 전] });
        // 여행 끝내기: 방장에게만 보인다. 종료일 0시부터 누를 수 있다(서버 endTrip도 같은 조건).
        binding.btnEndTrip.setOnClickListener(view -> confirmEndTrip());

        loadTrip();
    }

    @Override
    protected void onResume() {
        // [병합 전] //만료시간 표시
        // [병합 전] binding.expirationDate.setText(stringExpirationTime());
        super.onResume();
        if (binding != null) handler.post(expiryTicker);
    }

    // [병합 전] //만료기간 만들기
    // [병합 전] private String stringExpirationTime() {
    // [병합 전]     long currentTime = System.currentTimeMillis();
    // [병합 전]     long expirationTime = getStartTime+(24 * 60 * 60 * 1000L);
    // [병합 전]     SimpleDateFormat fmt = new SimpleDateFormat("HH시간 mm분 후 만료", Locale.KOREA);
    // [병합 전]     fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
    // [병합 전]     if(expirationTime>currentTime) return fmt.format(new Date(expirationTime-currentTime));
    // [병합 전]     else return "코드 만료됨";
    @Override
    protected void onPause() {
        handler.removeCallbacks(expiryTicker);
        super.onPause();
    }

    // [병합 전] //qr코드 만들기
    // [병합 전] private void makeQr(){
    // [병합 전]     if(inviteCode == null)  return;
    // ───────────────────────── 서버에서 읽기 ─────────────────────────

    // [병합 전] try {
    // [병합 전]     //바코드를 만들 인코더 생성
    // [병합 전]     BarcodeEncoder barcodeEncoder = new BarcodeEncoder();
    // [병합 전]     //바코드를 bitmap으로 생성
    // [병합 전]     Bitmap qr = barcodeEncoder.encodeBitmap(inviteCode, BarcodeFormat.QR_CODE, 400, 400);
    // [병합 전]     binding.ivQr.setImageBitmap(qr);
    // [병합 전] } catch (WriterException e) {
    // [병합 전]     Log.e("TN","QR 생성 실패", e);
    private void loadTrip() {
        showMessage("불러오는 중…");
        repository.loadCurrentTrip().addOnCompleteListener(this, task -> {
            if (!task.isSuccessful()) {
                TnLog.e(TnLog.GROUP, "여행 불러오기 실패", task.getException());
                showMessage(BackendErrors.message(task.getException()));
                return;
            }
            trip = task.getResult();
            loadTripLists();
            if (trip == null) {
                TnLog.i(TnLog.GROUP, "참여한 그룹 없음");
                showMessage("아직 참여한 그룹이 없어요");
                // 참여 중인 그룹이 없어도 지난 그룹 목록은 보여 준다.
                binding.inProcess.setVisibility(View.VISIBLE);
                binding.currentTripSection.setVisibility(View.GONE);
                return;
            }
            invite = repository.cachedInvite(trip.tripId);
            TnLog.i(TnLog.GROUP, "그룹 표시: " + trip.tripId + ", 멤버 " + trip.memberCount
                    + ", 상태 " + trip.status + ", 저장된 초대코드 " + (invite != null ? "있음" : "없음"));
            renderTrip();
            loadMembers(trip.tripId);
            loadCover(trip);
        });
    }

    // [병합 전] //화면에 그룹이 있을 때 없을 때 구분하는 함수
    // [병합 전] private void groupViewUpdate() {
    // [병합 전]     if(groupName == null) {
    // [병합 전]         binding.inProcess.setVisibility(View.GONE);
    // [병합 전]         binding.btnEndTrip.setVisibility(View.GONE);
    private void loadMembers(@NonNull String tripId) {
        repository.loadMembers(tripId).addOnCompleteListener(this, task -> {
            if (!task.isSuccessful()) {
                TnLog.e(TnLog.GROUP, "멤버 불러오기 실패", task.getException());
                return;
            }
            members.clear();
            for (TripRepository.MemberInfo m : task.getResult()) {
                members.add(new Member(m.displayName, m.owner));
            }
            adapter.notifyDataSetChanged();
            binding.tvMemberTitle.setText("멤버 " + members.size());
        });
    }

    private void loadCover(@NonNull TripRepository.TripInfo info) {
        if (info.coverImagePath == null) {
            binding.ivGroupImage.setImageDrawable(null);   // 다른 그룹의 사진이 남지 않게
            return;
        }
        String path = info.coverImagePath;
        repository.loadCover(path).addOnSuccessListener(this, bytes -> {
            if (trip == null || !path.equals(trip.coverImagePath)) return;   // 그 사이 다른 그룹으로 바뀜
            Bitmap bitmap = JpegEncoder.decode(bytes);
            if (bitmap != null) {
                binding.ivGroupImage.setImageBitmap(bitmap);
            } else {
                TnLog.w(TnLog.GROUP, "대표 이미지 디코딩 실패: " + info.coverImagePath);
            }
        });
    }

    // 대표 이미지 바꾸기(방장만): 새 파일로 올린 뒤 updateTrip으로 경로를 바꾼다.
    // 이전 파일은 덮어쓰지 않는다(Storage 규칙이 덮어쓰기를 막음).
    private void pickCover() {
        if (trip == null || uploadingCover) return;
        coverPicker.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build());
    }

    private void uploadCover(@NonNull Uri uri) {
        if (trip == null || uploadingCover) return;
        String tripId = trip.tripId;
        String assetId = UUID.randomUUID().toString();
        TnLog.i(TnLog.GROUP, "대표 이미지 변경 요청: " + tripId);
        setCoverBusy(true);
        Tasks.call(IMAGE_IO, () -> JpegEncoder.encodeCover(getContentResolver(), uri))
                .continueWithTask(t -> repository.setCover(tripId, assetId, t.getResult()))
                .addOnCompleteListener(this, t -> {
                    setCoverBusy(false);
                    if (!t.isSuccessful()) {
                        TnLog.w(TnLog.GROUP, "대표 이미지 변경 실패", t.getException());
                        Toast.makeText(this, "대표 이미지를 바꾸지 못했어요. "
                                + BackendErrors.message(t.getException()), Toast.LENGTH_LONG).show();
                        return;
                    }
                    TnLog.i(TnLog.GROUP, "대표 이미지 변경 완료: " + tripId);
                    Toast.makeText(this, "대표 이미지를 바꿨어요", Toast.LENGTH_SHORT).show();
                    loadTrip();
                });
    }

    private void setCoverBusy(boolean busy) {
        uploadingCover = busy;
        binding.coverProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        binding.ivGroupImage.setAlpha(busy ? 0.5f : 1f);
    }

    private void issueInvite() {
        if (trip == null || issuingInvite) return;
        issuingInvite = true;
        TnLog.i(TnLog.GROUP, "초대 코드 발급 요청: " + trip.tripId);
        binding.tvInviteCode.setText("발급 중…");
        repository.createInvite(trip.tripId).addOnCompleteListener(this, task -> {
            issuingInvite = false;
            if (task.isSuccessful()) {
                invite = task.getResult();
                // 초대 코드 원문은 남기지 않는다(로그가 공유되면 누구나 참여할 수 있음).
                TnLog.i(TnLog.GROUP, "초대 코드 발급됨, 만료까지 "
                        + InviteCodes.remainingText(invite.expiresAt, ServerClock.now()));
            } else {
                Toast.makeText(this, BackendErrors.message(task.getException()), Toast.LENGTH_LONG).show();
            }
            renderInvite();
        });
    }

    // ───────────────────────── 그룹 목록·나가기 ─────────────────────────

    // 참여 중인 다른 그룹(누르면 현재 그룹으로 전환)과 지난 그룹(내가 나간 그룹)을 그린다.
    private void loadTripLists() {
        repository.loadTripLists().addOnCompleteListener(this, task -> {
            if (!task.isSuccessful()) {
                TnLog.e(TnLog.GROUP, "여행 목록 불러오기 실패", task.getException());
                return;
            }
            TripRepository.TripLists lists = task.getResult();
            binding.otherGroupsList.removeAllViews();
            for (TripRepository.TripRef ref : lists.active) {
                if (trip != null && ref.tripId.equals(trip.tripId)) continue;
                addGroupRow(binding.otherGroupsList, ref, "전환", v -> {
                    repository.selectTrip(ref.tripId);
                    loadTrip();
                });
            }
            binding.otherGroupsSection.setVisibility(
                    binding.otherGroupsList.getChildCount() > 0 ? View.VISIBLE : View.GONE);
            binding.pastGroupsList.removeAllViews();
            for (TripRepository.TripRef ref : lists.past) {
                addGroupRow(binding.pastGroupsList, ref, "나감", null);
            }
            binding.pastGroupsSection.setVisibility(lists.past.isEmpty() ? View.GONE : View.VISIBLE);
        });
    }

    private void addGroupRow(@NonNull ViewGroup parent, @NonNull TripRepository.TripRef ref,
                             @NonNull String badge, @Nullable View.OnClickListener onClick) {
        ItemGroupRowBinding row = ItemGroupRowBinding.inflate(getLayoutInflater(), parent, false);
        row.tvRowName.setText(ref.name.isEmpty() ? "이름 없는 그룹" : ref.name);
        if (ref.startAt > 0) {
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy.MM.dd.", Locale.KOREA);
            fmt.setTimeZone(TimeZone.getTimeZone(ref.timeZone));
            row.tvRowDates.setText(fmt.format(new Date(ref.startAt)) + " ~ "
                    + fmt.format(new Date(ref.endAt)));
        }
        row.tvRowBadge.setText(badge);
        if (onClick != null) row.getRoot().setOnClickListener(onClick);
        parent.addView(row.getRoot());
    }

    private void confirmLeave() {
        if (trip == null) return;
        FirebaseUser user = FirebaseProvider.get(this).getAuth().getCurrentUser();
        boolean owner = trip.isOwner(user == null ? null : user.getUid());
        // 방장 위임은 없다. 방장은 다른 멤버가 모두 나간 뒤에만 나갈 수 있다(서버도 거부한다).
        if (owner && trip.memberCount > 1) {
            new AlertDialog.Builder(this)
                    .setTitle("지금은 나갈 수 없어요")
                    .setMessage("방장은 다른 멤버가 모두 나간 뒤에 나갈 수 있어요.")
                    .setPositiveButton("확인", null)
                    .show();
            return;
        }
        String message = owner
                ? "혼자 남은 그룹이라 나가면 여행이 종료돼요. 올린 사진은 그룹에 남아요."
                : "나가면 이 그룹의 사진을 더 볼 수 없어요. 올린 사진은 그룹에 남아요.";
        String tripId = trip.tripId;
        new AlertDialog.Builder(this)
                .setTitle("‘" + trip.name + "’에서 나갈까요?")
                .setMessage(message)
                .setPositiveButton("나가기", (dialog, which) -> {
                    binding.btnLeaveGroup.setEnabled(false);
                    repository.leaveTrip(tripId).addOnCompleteListener(this, task -> {
                        binding.btnLeaveGroup.setEnabled(true);
                        if (!task.isSuccessful()) {
                            Toast.makeText(this, BackendErrors.message(task.getException()),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        Toast.makeText(this, "그룹에서 나왔어요", Toast.LENGTH_SHORT).show();
                        trip = null;
                        invite = null;
                        loadTrip();   // 남은 그룹 중 가장 최근 그룹으로 바뀐다
                    });
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // ───────────────────────── 화면 그리기 ─────────────────────────

    private void showMessage(@NonNull String message) {
        binding.emptyGroup.setText(message);
        binding.emptyGroup.setVisibility(View.VISIBLE);
        binding.inProcess.setVisibility(View.GONE);
        // 여행이 없을 때만 새로 만들기·참여 버튼을 보여 준다.
        boolean noTrip = trip == null;
        binding.btnNewGroup.setVisibility(noTrip ? View.VISIBLE : View.GONE);
        binding.btnJoinGroup.setVisibility(noTrip ? View.VISIBLE : View.GONE);
        binding.btnEndTrip.setVisibility(View.GONE);
    }
    // [병합 전] else {
    // [병합 전]     binding.inProcess.setVisibility(View.VISIBLE);
    // [병합 전]     binding.btnEndTrip.setVisibility(View.VISIBLE);

    private void renderTrip() {
        if (trip == null) return;
        binding.emptyGroup.setVisibility(View.GONE);
        // [병합 전] //+그룹 버튼 잠금, 그룹참여
        binding.inProcess.setVisibility(View.VISIBLE);
        binding.currentTripSection.setVisibility(View.VISIBLE);
        // 끝난 여행이면 다음 여행을 만들거나 참여할 수 있게 버튼을 보여 준다.
        int nextTrip = trip.isActive() ? View.GONE : View.VISIBLE;
        binding.btnNewGroup.setVisibility(nextTrip);
        binding.btnJoinGroup.setVisibility(nextTrip);

        binding.tvGroupName.setText(trip.name);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy.MM.dd.", Locale.KOREA);
        fmt.setTimeZone(TimeZone.getTimeZone(trip.timeZone));
        binding.gmStartDate.setText(fmt.format(new Date(trip.startAt)));
        binding.gmEndDate.setText(fmt.format(new Date(trip.endAt)));
        binding.tvStatus.setText(trip.isActive() ? "진행 중" : "종료됨");
        binding.tvMemberTitle.setText("멤버 " + trip.memberCount);

        // 초대 코드는 진행 중인 여행의 방장만 만들 수 있다(createInvite).
        FirebaseUser user = FirebaseProvider.get(this).getAuth().getCurrentUser();
        boolean canInvite = trip.isOwner(user == null ? null : user.getUid()) && trip.isActive();
        binding.inviteCard.setVisibility(canInvite ? View.VISIBLE : View.GONE);
        // 대표 이미지는 방장만 바꿀 수 있다(updateTrip, Storage 규칙). 끝난 여행도 바꿀 수 있다.
        boolean canEditCover = trip.isOwner(user == null ? null : user.getUid());
        binding.ivGroupImageEdit.setVisibility(canEditCover ? View.VISIBLE : View.GONE);
        binding.groupImageArea.setOnClickListener(canEditCover ? v -> pickCover() : null);
        binding.groupImageArea.setClickable(canEditCover);
        binding.groupImageArea.setContentDescription(canEditCover ? "대표 이미지 바꾸기" : null);
        binding.groupImageArea.setImportantForAccessibility(canEditCover
                ? View.IMPORTANT_FOR_ACCESSIBILITY_YES : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        binding.btnEndTrip.setVisibility(canInvite ? View.VISIBLE : View.GONE);
        binding.btnEndTrip.setAlpha(ServerClock.now() >= trip.endableFrom() ? 1f : 0.5f);
        renderInvite();
    }

    private void confirmEndTrip() {
        if (trip == null || !trip.isActive()) return;
        if (ServerClock.now() < trip.endableFrom()) {
            new AlertDialog.Builder(this)
                    .setTitle("아직 끝낼 수 없어요")
                    .setMessage("여행 마지막 날부터 끝낼 수 있어요.")
                    .setPositiveButton("확인", null)
                    .show();
            return;
        }
        String tripId = trip.tripId;
        new AlertDialog.Builder(this)
                .setTitle("‘" + trip.name + "’ 여행을 끝낼까요?")
                .setMessage("모든 멤버에게 어워드가 열리고, 이후에는 사진을 더 올릴 수 없어요. 되돌릴 수 없어요.")
                .setPositiveButton("여행 끝내기", (dialog, which) -> {
                    binding.btnEndTrip.setEnabled(false);
                    repository.endTrip(tripId).addOnCompleteListener(this, task -> {
                        binding.btnEndTrip.setEnabled(true);
                        if (!task.isSuccessful()) {
                            TnLog.e(TnLog.GROUP, "여행 끝내기 실패", task.getException());
                            Toast.makeText(this, BackendErrors.forEndTrip(task.getException()),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        TnLog.i(TnLog.SCREEN, "GroupManageActivity → AwardActivity(여행 종료)");
                        FirebaseUser me = FirebaseProvider.get(this).getAuth().getCurrentUser();
                        if (me != null) new AwardSeenStore(this, me.getUid()).markSeen(tripId);
                        Intent intent = new Intent(this, AwardActivity.class);
                        intent.putExtra(AwardActivity.EXTRA_TRIP_ID, tripId);
                        startActivity(intent);
                        loadTrip();
                    });
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // [병합 전] private void loadMembers() {
    // [병합 전]     //멤버 레이어 테스트용
    // [병합 전]     members.add(new Member("전찬영",true));
    // [병합 전]     members.add(new Member("박이든",false));
    // [병합 전]     members.add(new Member("임성민",false));
    private void renderInvite() {
        if (binding == null || trip == null) return;
        long now = ServerClock.now();   // 초대 만료 시각은 서버 시계 기준
        if (invite == null || invite.expiresAt <= now) {
            if (!issuingInvite) binding.tvInviteCode.setText("코드 발급");
            binding.expirationDate.setText(invite == null
                    ? "눌러서 30분짜리 코드를 만들어요" : "코드 만료됨 · 눌러서 다시 발급");
            binding.btnCopy.setVisibility(View.GONE);
            binding.ivQr.setImageDrawable(null);
            return;
        }
        binding.tvInviteCode.setText(invite.code);
        binding.btnCopy.setVisibility(View.VISIBLE);
        binding.expirationDate.setText(InviteCodes.remainingText(invite.expiresAt, now));
        makeQr(invite.code);
    }

    //qr코드 만들기 (QR 내용은 6자리 코드 그대로. 참여 화면에서 스캔하면 바로 입력된다)
    private void makeQr(@NonNull String code) {
        try {
            BarcodeEncoder barcodeEncoder = new BarcodeEncoder();
            Bitmap qr = barcodeEncoder.encodeBitmap(code, BarcodeFormat.QR_CODE, 400, 400);
            binding.ivQr.setImageBitmap(qr);
        } catch (WriterException e) {
            TnLog.e(TnLog.GROUP, "QR 생성 실패", e);
        }
    }

    //Adapter
    // [병합 전] private class MemberAdapter extends RecyclerView.Adapter<MemberViewHolder> {
    private static class MemberAdapter extends RecyclerView.Adapter<MemberViewHolder> {

        // [병합 전] private List<Member> data;
        private final List<Member> data;

        private MemberAdapter(List<Member> data) {
            this.data = data;
        }

        @NonNull
        @Override
        public MemberViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemMemberBinding itemMemberBinding = ItemMemberBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
            return new MemberViewHolder(itemMemberBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull MemberViewHolder holder, int position) {
            // [병합 전] Member member = data.get(position);
            // [병합 전] holder.bind(member);
            // [병합 전] if(position == getItemCount() - 1) {
            // [병합 전]     holder.itemMemberBinding.divider.setVisibility(View.GONE);
            // [병합 전] }
            // [병합 전] else {
            // [병합 전]     holder.itemMemberBinding.divider.setVisibility(View.VISIBLE);
            // [병합 전] }
            holder.bind(data.get(position));
            holder.itemMemberBinding.divider.setVisibility(
                    position == getItemCount() - 1 ? View.GONE : View.VISIBLE);
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    //viewholder
    // [병합 전] private class MemberViewHolder extends RecyclerView.ViewHolder {
    // [병합 전]     private ItemMemberBinding itemMemberBinding;
    // [병합 전]     public MemberViewHolder(@NonNull ItemMemberBinding itemBinding) {
    private static class MemberViewHolder extends RecyclerView.ViewHolder {
        private final ItemMemberBinding itemMemberBinding;

        MemberViewHolder(@NonNull ItemMemberBinding itemBinding) {
            super(itemBinding.getRoot());
            this.itemMemberBinding = itemBinding;
        }

        private void bind(Member member) {
            String name = member.getName();
            itemMemberBinding.tvMemberName.setText(name);
            // [병합 전] itemMemberBinding.tvAvatar.setText(name.substring(0, 1));
            // [병합 전] if(member.isLeader()) {
            // [병합 전]     itemMemberBinding.tvLeaderBadge.setVisibility(View.VISIBLE);
            // [병합 전] }
            // [병합 전] else {
            // [병합 전]     itemMemberBinding.tvLeaderBadge.setVisibility(View.GONE);
            // [병합 전] }
            // 이모지 등 서로게이트 문자도 한 글자로 자른다.
            itemMemberBinding.tvAvatar.setText(name.isEmpty() ? "?"
                    : name.substring(0, name.offsetByCodePoints(0, 1)));
            itemMemberBinding.tvLeaderBadge.setVisibility(member.isLeader() ? View.VISIBLE : View.GONE);
        }
    }
}
