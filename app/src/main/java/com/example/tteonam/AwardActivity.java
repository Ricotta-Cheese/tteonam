package com.example.tteonam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.FirebaseProvider;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.databinding.ActivityAwardBinding;
import com.example.tteonam.databinding.ItemAwardBinding;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

// 16 멤버 어워드: 현재 여행에서 그룹에 공유된 사진으로 여행 MVP와 상 5개를 정한다.
// 사진은 trips/{tripId}/photos 에서 visibility=group, status=ready 인 것만 읽는다(보안 규칙상 이 조건이 필요).
// 동점이면 그 기록을 먼저 달성한 멤버에게 준다.
public class AwardActivity extends AuthenticatedActivity {

    // 여행 끝내기 직후·자동 표시에서 넘겨준다. 없으면 현재 여행(CurrentTripStore)을 쓴다.
    public static final String EXTRA_TRIP_ID = "tripId";

    private static final int MAX_ITEM = 500;   // 한 여행에서 읽을 사진 수 상한
    private static final int DAWN_HOUR = 7;    // 이 시각 전에 찍은 사진 = 새벽 사진 (여행 시간대 기준)

    private ActivityAwardBinding binding;
    private FirebaseFirestore fireStore;
    private TripRepository repository;

    private String tripId;
    @Nullable private TripRepository.TripInfo trip;
    private boolean ready = false;   // 어워드가 그려져서 공유할 수 있는 상태

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) {
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityAwardBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        fireStore = FirebaseProvider.get(this).getFirestore();
        repository = new TripRepository(this);

        binding.btnBack.setOnClickListener(view -> finish());
        binding.btnShareTop.setOnClickListener(view -> shareCard());
        binding.btnShareCard.setOnClickListener(view -> shareCard());

        loadTrip();
    }

    // ───────────────────────── 서버에서 읽기 ─────────────────────────

    // 현재 여행(기기에 기억한 tripId, CurrentTripStore)을 읽는다. 시간대·이름·기간이 필요해서 여행 문서까지 받는다.
    private void loadTrip() {
        showMessage("어워드를 집계하는 중…");
        String requested = getIntent().getStringExtra(EXTRA_TRIP_ID);
        Task<TripRepository.TripInfo> load = requested != null
                ? repository.loadTrip(requested) : repository.loadCurrentTrip();
        load.addOnCompleteListener(this, task -> {
            if (!task.isSuccessful()) {
                TnLog.e(TnLog.TRIP, "어워드: 여행 불러오기 실패", task.getException());
                showMessage(BackendErrors.message(task.getException()));
                return;
            }
            trip = task.getResult();
            if (trip == null) {
                showMessage("아직 참여한 여행이 없어요");
                return;
            }
            tripId = trip.tripId;
            bindRetroButton(trip);
            loadAwards();
        });
    }

    // 끝난 여행이면 어워드 다음 단계(10 회고 질문)로 가는 버튼을 보여 준다.
    private void bindRetroButton(@NonNull TripRepository.TripInfo info) {
        if (info.isActive()) return;
        binding.btnWriteRetro.setVisibility(View.VISIBLE);
        binding.btnWriteRetro.setOnClickListener(v -> {
            TnLog.i(TnLog.SCREEN, "AwardActivity → RetroQuestionActivity");
            Intent intent = new Intent(this, RetroQuestionActivity.class);
            intent.putExtra(RetroQuestionActivity.EXTRA_TRIP_ID, info.tripId);
            startActivity(intent);
        });
    }

    private CollectionReference photosRef() {
        return fireStore.collection("trips").document(tripId).collection("photos");
    }

    // 멤버 목록과 그룹 사진을 함께 받은 뒤 집계한다.
    private void loadAwards() {
        Task<List<TripRepository.MemberInfo>> membersTask = repository.loadMembers(tripId);
        Task<QuerySnapshot> photosTask = photosRef()
                .whereEqualTo("visibility", PhotoDocument.VISIBILITY_GROUP)
                .whereEqualTo("status", PhotoDocument.STATUS_READY)
                .limit(MAX_ITEM)
                .get();

        Tasks.whenAllComplete(membersTask, photosTask).addOnCompleteListener(this, all -> {
            if (!membersTask.isSuccessful() || !photosTask.isSuccessful()) {
                Exception e = membersTask.isSuccessful() ? photosTask.getException() : membersTask.getException();
                TnLog.e(TnLog.TRIP, "어워드: 데이터 불러오기 실패", e);
                showMessage(BackendErrors.message(e));
                return;
            }
            render(compute(membersTask.getResult(), photosTask.getResult()));
        });
    }

    // TODO: 좋아요 수를 사진 문서의 likeCount 필드로 가정 -> 서버 명세로 확인 (없으면 0)
    private static long likeCountOf(@NonNull DocumentSnapshot documentSnapshot) {
        Long count = documentSnapshot.getLong("likeCount");
        return count == null ? 0 : count;
    }

    // ───────────────────────── 집계 ─────────────────────────

    // 멤버 한 명의 기록 (시각은 모두 오름차순으로 정렬해 둔다)
    private static final class MemberStat {
        final String name;
        final List<Long> photoTimes = new ArrayList<>();
        final List<Long> dawnTimes = new ArrayList<>();
        final Map<String, Long> placeFirstTimes = new HashMap<>();   // 장소 이름 -> 처음 찍은 시각
        long likes = 0;

        MemberStat(@NonNull String name) {
            this.name = name;
        }

        List<Long> placeTimes() {
            List<Long> times = new ArrayList<>(placeFirstTimes.values());
            Collections.sort(times);
            return times;
        }
    }

    // 상 하나 (수상자가 없으면 winner == null)
    private static final class Award {
        final String icon;
        final String title;
        @Nullable final String winner;
        final String reason;

        Award(String icon, String title, @Nullable String winner, String reason) {
            this.icon = icon;
            this.title = title;
            this.winner = winner;
            this.reason = reason;
        }
    }

    private static final class Result {
        @Nullable Award mvp;
        final List<Award> awards = new ArrayList<>();
        int memberCount;
        int photoCount;
    }

    private interface Score {
        long of(MemberStat stat);
    }

    // 그 점수를 달성한 시각 (동점 처리용)
    private interface ReachTime {
        long of(MemberStat stat, long score);
    }

    @NonNull
    private Result compute(@NonNull List<TripRepository.MemberInfo> members, @NonNull QuerySnapshot document) {
        Result result = new Result();
        result.memberCount = members.size();

        Map<String, MemberStat> stats = new LinkedHashMap<>();
        for (TripRepository.MemberInfo member : members) {
            stats.put(member.uid, new MemberStat(member.displayName));
        }

        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone(trip.timeZone));
        MemberStat popularAuthor = null;   // 인기 사진상: 좋아요가 가장 많은 사진 한 장의 작성자
        long popularLikes = 0;
        long popularTime = Long.MAX_VALUE;

        for (DocumentSnapshot documentSnapshot : document.getDocuments()) {
            PhotoDocument photo = PhotoDocument.fromSnapshot(documentSnapshot);
            if (photo == null) continue;   // 필드가 빠진 문서는 건너뜀
            MemberStat stat = stats.get(photo.getAuthorId());
            if (stat == null) continue;    // 나간 멤버의 사진은 집계하지 않는다
            result.photoCount++;

            long time = photo.getCapturedAt().toDate().getTime();
            stat.photoTimes.add(time);

            calendar.setTimeInMillis(time);
            if (calendar.get(Calendar.HOUR_OF_DAY) < DAWN_HOUR) {
                stat.dawnTimes.add(time);
            }

            String place = photo.getPlaceName().trim();
            if (!place.isEmpty()) {
                Long first = stat.placeFirstTimes.get(place);
                if (first == null || time < first) stat.placeFirstTimes.put(place, time);
            }

            long likes = likeCountOf(documentSnapshot);
            stat.likes += likes;
            if (likes > popularLikes || (likes > 0 && likes == popularLikes && time < popularTime)) {
                popularAuthor = stat;
                popularLikes = likes;
                popularTime = time;
            }
        }
        for (MemberStat stat : stats.values()) {
            Collections.sort(stat.photoTimes);
            Collections.sort(stat.dawnTimes);
        }
        Collection<MemberStat> all = stats.values();

        // 여행 MVP: 사진 수 + 받은 좋아요. 동점이면 마지막 사진을 먼저 올린(먼저 점수를 채운) 멤버
        MemberStat mvp = pick(all, s -> s.photoTimes.size() + s.likes,
                (s, n) -> s.photoTimes.get(s.photoTimes.size() - 1));
        if (mvp != null) {
            result.mvp = new Award("🏆", "여행 MVP", mvp.name, String.format(Locale.KOREA,
                    "사진 %d장 · 좋아요 합계 %d개", mvp.photoTimes.size(), mvp.likes));
        }

        MemberStat most = pick(all, s -> s.photoTimes.size(), (s, n) -> nth(s.photoTimes, n));
        result.awards.add(award("📷", "최다 촬영상", most,
                most == null ? 0 : most.photoTimes.size(), "사진 %d장"));

        MemberStat dawn = pick(all, s -> s.dawnTimes.size(), (s, n) -> nth(s.dawnTimes, n));
        result.awards.add(award("🌅", "새벽형 인간상", dawn,
                dawn == null ? 0 : dawn.dawnTimes.size(), "오전 " + DAWN_HOUR + "시 전 %d장"));

        result.awards.add(award("❤️", "인기 사진상", popularAuthor, popularLikes, "사진 한 장에 좋아요 %d개"));

        // TODO: 댓글 데이터 구조(누가 몇 개 썼는지)를 서버 명세로 확인한 뒤 집계
        result.awards.add(new Award("💬", "댓글왕", null, "댓글 집계 준비 중이에요"));

        MemberStat explorer = pick(all, s -> s.placeFirstTimes.size(), (s, n) -> nth(s.placeTimes(), n));
        result.awards.add(award("🧭", "탐험가상", explorer,
                explorer == null ? 0 : explorer.placeFirstTimes.size(), "다녀온 장소 %d곳"));
        return result;
    }

    // 점수가 가장 높은 멤버. 0점이면 수상하지 않고, 동점이면 그 점수를 먼저 달성한 멤버
    @Nullable
    private static MemberStat pick(@NonNull Collection<MemberStat> stats, @NonNull Score score,
                                   @NonNull ReachTime reachTime) {
        MemberStat best = null;
        long bestScore = 0;
        long bestTime = Long.MAX_VALUE;
        for (MemberStat stat : stats) {
            long value = score.of(stat);
            if (value <= 0) continue;
            long time = reachTime.of(stat, value);
            if (value > bestScore || (value == bestScore && time < bestTime)) {
                best = stat;
                bestScore = value;
                bestTime = time;
            }
        }
        return best;
    }

    // n번째 기록을 남긴 시각 = n점을 달성한 시각
    private static long nth(@NonNull List<Long> sortedTimes, long n) {
        return sortedTimes.get((int) n - 1);
    }

    @NonNull
    private static Award award(String icon, String title, @Nullable MemberStat winner, long value, String format) {
        if (winner == null) {
            return new Award(icon, title, null, "아직 수상자가 없어요");
        }
        return new Award(icon, title, winner.name, String.format(Locale.KOREA, format, value));
    }

    // ───────────────────────── 화면 그리기 ─────────────────────────

    private void showMessage(@NonNull String message) {
        ready = false;
        binding.tvMessage.setText(message);
        binding.tvMessage.setVisibility(View.VISIBLE);
        binding.awardScroll.setVisibility(View.GONE);
        binding.btnShareCard.setVisibility(View.GONE);
        binding.btnShareTop.setVisibility(View.INVISIBLE);
    }

    private void render(@NonNull Result result) {
        binding.tvTripInfo.setText(tripInfoText(result.memberCount));
        if (result.photoCount == 0) {
            showMessage("아직 그룹에 공유된 사진이 없어요\n사진을 공유하면 어워드가 열려요");
            return;
        }
        TnLog.i(TnLog.TRIP, "어워드 집계: 사진 " + result.photoCount + "장, 멤버 " + result.memberCount + "명");

        binding.tvMessage.setVisibility(View.GONE);
        binding.awardScroll.setVisibility(View.VISIBLE);
        binding.btnShareCard.setVisibility(View.VISIBLE);
        binding.btnShareTop.setVisibility(View.VISIBLE);
        ready = true;

        if (result.mvp != null) {
            binding.tvMvpName.setText(result.mvp.winner);
            binding.tvMvpReason.setText(result.mvp.reason);
            binding.tvMvpAvatar.setText(initial(result.mvp.winner));
        }

        binding.tvAwardTitle.setText("수상 내역 " + result.awards.size());
        binding.awardList.removeAllViews();
        for (Award award : result.awards) {
            ItemAwardBinding item = ItemAwardBinding.inflate(getLayoutInflater(), binding.awardList, false);
            item.tvAwardIcon.setText(award.icon);
            item.tvAwardName.setText(award.title);
            item.tvAwardReason.setText(award.reason);
            if (award.winner == null) {
                item.tvWinnerAvatar.setVisibility(View.GONE);
                item.tvWinnerName.setText("-");
            } else {
                item.tvWinnerAvatar.setVisibility(View.VISIBLE);
                item.tvWinnerAvatar.setText(initial(award.winner));
                item.tvWinnerName.setText(award.winner);
            }
            binding.awardList.addView(item.getRoot());
        }
    }

    @NonNull
    private String tripInfoText(int memberCount) {
        if (trip == null) return "";
        SimpleDateFormat fmt = new SimpleDateFormat("M월 d일", Locale.KOREA);
        fmt.setTimeZone(TimeZone.getTimeZone(trip.timeZone));
        return trip.name + " · " + fmt.format(new Date(trip.startAt)) + " ~ "
                + fmt.format(new Date(trip.endAt)) + " · " + memberCount + "명";
    }

    // 이모지 등 서로게이트 문자도 한 글자로 자른다 (GroupManageActivity와 같은 방식)
    @NonNull
    private static String initial(@Nullable String name) {
        if (name == null || name.isEmpty()) return "?";
        return name.substring(0, name.offsetByCodePoints(0, 1));
    }

    // ───────────────────────── 카드 공유 ─────────────────────────

    // 어워드 영역(awardCard)을 이미지로 만들어 공유 시트로 넘긴다. 갤러리 저장도 공유 시트에서 고를 수 있다.
    private void shareCard() {
        if (!ready) return;
        View card = binding.awardCard;
        if (card.getWidth() == 0 || card.getHeight() == 0) return;

        Bitmap bitmap = Bitmap.createBitmap(card.getWidth(), card.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(ContextCompat.getColor(this, R.color.tn_background));
        card.draw(canvas);

        try {
            File dir = new File(getCacheDir(), "award");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("award 폴더를 만들지 못함");
            }
            File file = new File(dir, "award_card.png");
            try (FileOutputStream out = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent send = new Intent(Intent.ACTION_SEND)
                    .setType("image/png")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            TnLog.i(TnLog.SCREEN, "AwardActivity → 공유 시트");
            startActivity(Intent.createChooser(send, "어워드 카드 공유"));
        } catch (IOException e) {
            TnLog.e(TnLog.TRIP, "어워드 카드 저장 실패", e);
            Toast.makeText(this, "카드 이미지를 만들지 못했어요", Toast.LENGTH_SHORT).show();
        } finally {
            bitmap.recycle();
        }
    }
}
