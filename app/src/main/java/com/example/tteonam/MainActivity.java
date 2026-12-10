package com.example.tteonam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.view.View;
import android.widget.Button;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;

import com.example.tteonam.auth.AuthValidator;
import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.auth.HomeViewModel;
import com.example.tteonam.data.AwardSeenStore;
import com.example.tteonam.data.FirebaseProvider;
import com.example.tteonam.data.RetroFormat;
import com.example.tteonam.data.RetroRepository;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.util.TnLog;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.ListenerRegistration;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AuthenticatedActivity {
    private HomeViewModel viewModel;

    private View loadingSection;
    private View homeSection;
    private View profileSection;
    private View errorSection;

    private TextView welcomeText;

    private TextInputLayout nicknameLayout;
    private TextInputEditText nicknameInput;
    private TextView profileErrorText;
    private Button saveProfileButton;

    private TextView errorText;

    // 여행 끝내기 감지: 앱이 켜져 있는 동안 현재 여행 문서를 지켜보다가
    // completed가 되면 어워드(16)를 기기마다 한 번 띄운다.
    private TripRepository tripRepository;
    private ListenerRegistration tripListener;
    private boolean watching;

    // 그룹 참여 현황: 여행 카드(이름·기간·멤버) · 기록 요약 · 멤버별 가장 최근 그룹 사진(한 사람당 한 칸)
    private RetroRepository thumbnails;
    @androidx.annotation.Nullable private TripRepository.TripInfo currentTrip;
    private int shownMemberCount = -1;
    @androidx.annotation.Nullable private String welcomeName;   // 여행이 없을 때 인사에 쓰는 닉네임

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (isRedirectingToLogin()) {
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        bindViews();

        viewModel = new ViewModelProvider(this).get(HomeViewModel.class);
        viewModel.getState().observe(this, this::render);
        viewModel.start();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (isRedirectingToLogin()) return;
        watching = true;
        if (tripRepository == null) tripRepository = new TripRepository(this);
        if (thumbnails == null) thumbnails = new RetroRepository(this);
        tripRepository.loadCurrentTrip().addOnCompleteListener(this, task -> {
            if (!watching) return;
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.TRIP, "홈: 현재 여행 불러오기 실패", task.getException());
                return;
            }
            TripRepository.TripInfo trip = task.getResult();
            showTrip(trip);
            if (trip == null) return;
            loadMembers(trip.tripId);
            loadStats(trip.tripId);
            stopWatchingTrip();
            tripListener = tripRepository.listenTrip(trip.tripId, this::onTripChanged);
        });
    }

    @Override
    protected void onStop() {
        watching = false;
        stopWatchingTrip();
        super.onStop();
    }

    private void stopWatchingTrip() {
        if (tripListener != null) {
            tripListener.remove();
            tripListener = null;
        }
    }

    private void onTripChanged(TripRepository.TripInfo trip) {
        if (!watching) return;
        // 누가 들어오거나 나가면 멤버 칩을 다시 읽는다.
        boolean membersChanged = trip.memberCount != shownMemberCount;
        showTrip(trip);
        if (membersChanged) loadMembers(trip.tripId);
        if (trip.isActive()) return;
        FirebaseUser user = FirebaseProvider.get(this).getAuth().getCurrentUser();
        if (user == null) return;
        AwardSeenStore seen = new AwardSeenStore(this, user.getUid());
        if (seen.seen(trip.tripId)) return;
        seen.markSeen(trip.tripId);
        TnLog.i(TnLog.SCREEN, "MainActivity → AwardActivity(여행 종료 감지)");
        Intent intent = new Intent(this, AwardActivity.class);
        intent.putExtra(AwardActivity.EXTRA_TRIP_ID, trip.tripId);
        startActivity(intent);
    }

    // ───────── 그룹 참여 현황 (기획서 03 홈) ─────────
    // 위쪽 바: 그룹 이름 · 인원 / 그 아래 멤버 칩 / 기록 요약(여행 N일차) / 그룹원 최근 사진 2열 피드

    private static final int[] AVATAR_COLORS = {
            0xFFE2603D, 0xFF3E7CB1, 0xFF7A5BA6, 0xFF3E8D60, 0xFFC28A2C, 0xFF2F8F8A};

    private void showTrip(@androidx.annotation.Nullable TripRepository.TripInfo trip) {
        currentTrip = trip;
        View card = findViewById(R.id.trip_card);
        TextView caption = findViewById(R.id.stats_caption);
        View createButton = findViewById(R.id.create_trip_button);
        View joinButton = findViewById(R.id.join_trip_button);
        if (trip == null) {
            if (welcomeName != null) welcomeText.setText(getString(R.string.home_welcome, welcomeName));
            card.setVisibility(View.GONE);
            caption.setText(R.string.home_stats_caption);
            findViewById(R.id.stats_more).setVisibility(View.GONE);
            ((TextView) findViewById(R.id.stat_photos_value)).setText("0장");
            ((TextView) findViewById(R.id.stat_places_value)).setText("0곳");
            ((TextView) findViewById(R.id.stat_distance_value)).setText("0km");
            findViewById(R.id.recent_all).setVisibility(View.GONE);
            findViewById(R.id.recent_grid).setVisibility(View.GONE);
            findViewById(R.id.empty_card).setVisibility(View.VISIBLE);
            ((TextView) findViewById(R.id.empty_text)).setText(R.string.home_empty_photos);
            createButton.setVisibility(View.VISIBLE);
            joinButton.setVisibility(View.VISIBLE);
            return;
        }
        // 위쪽 바: "제주도 여행 · 4명 ▾" — 누르면 그룹 관리(다른 그룹으로 전환)
        welcomeText.setText(getString(R.string.home_trip_title, trip.name, trip.memberCount));
        card.setVisibility(View.VISIBLE);
        findViewById(R.id.stats_more).setVisibility(View.VISIBLE);
        findViewById(R.id.recent_all).setVisibility(View.VISIBLE);
        caption.setText(statsCaption(trip));
        findViewById(R.id.trip_hint).setVisibility(trip.isActive() ? View.GONE : View.VISIBLE);
        findViewById(R.id.trip_ended_actions).setVisibility(trip.isActive() ? View.GONE : View.VISIBLE);
        // 참여 중이면 새로 만들기·참여는 그룹 관리에서 다룬다.
        createButton.setVisibility(trip.isActive() ? View.GONE : View.VISIBLE);
        joinButton.setVisibility(trip.isActive() ? View.GONE : View.VISIBLE);
    }

    // "여행 2일차 · 12월 10일"(진행 중), 시작 전·끝난 뒤에는 기간을 보여 준다.
    @NonNull
    private String statsCaption(@NonNull TripRepository.TripInfo trip) {
        long now = com.example.tteonam.data.ServerClock.now();
        String period = RetroFormat.period(trip.startAt, trip.endAt, trip.timeZone);
        if (!trip.isActive() || now > trip.endAt) return getString(R.string.home_stats_caption_trip, trip.name);
        if (now < trip.startAt) return getString(R.string.home_stats_caption_before, period);
        java.text.SimpleDateFormat today = new java.text.SimpleDateFormat("M월 d일", Locale.KOREA);
        today.setTimeZone(java.util.TimeZone.getTimeZone(trip.timeZone));
        return getString(R.string.home_stats_caption_day,
                RetroFormat.days(trip.startAt, now, trip.timeZone), today.format(new java.util.Date(now)));
    }

    private void loadMembers(@NonNull String tripId) {
        tripRepository.loadMembers(tripId).addOnCompleteListener(this, task -> {
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.TRIP, "홈: 멤버 불러오기 실패", task.getException());
                return;
            }
            if (currentTrip == null || !tripId.equals(currentTrip.tripId)) return;
            List<TripRepository.MemberInfo> members = task.getResult();
            shownMemberCount = members.size();
            welcomeText.setText(getString(R.string.home_trip_title, currentTrip.name, members.size()));
            ViewGroup row = findViewById(R.id.trip_members);
            row.removeAllViews();
            float density = getResources().getDisplayMetrics().density;
            for (TripRepository.MemberInfo member : members) {
                TextView chip = new TextView(this);
                chip.setText(member.owner
                        ? getString(R.string.home_member_owner, member.displayName) : member.displayName);
                chip.setTextSize(13);
                chip.setTextColor(getColor(R.color.tn_text));
                chip.setBackgroundResource(R.drawable.bg_chip);
                int h = Math.round(12 * density), v = Math.round(6 * density);
                chip.setPadding(h, v, h, v);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMarginEnd(Math.round(6 * density));
                chip.setLayoutParams(lp);
                row.addView(chip);
            }
            loadMemberPhotos(tripId, members);
        });
    }

    // 통계 새로 계산(refreshTripStats)은 사진 문서의 좋아요·댓글 수가 어긋났으면 함께 고친다.
    // 멤버별 사진 칸은 이 작업이 끝난 뒤 읽어 맞는 개수를 보인다.
    @androidx.annotation.Nullable private com.google.android.gms.tasks.Task<?> statsTask;

    private void loadStats(@NonNull String tripId) {
        statsTask = tripRepository.refreshTripStats(tripId);
        statsTask.addOnCompleteListener(this, task -> {
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.TRIP, "홈: 통계 불러오기 실패", task.getException());
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> stats = (Map<String, Object>) task.getResult();
            ((TextView) findViewById(R.id.stat_photos_value)).setText(whole(stats.get("photoCount")) + "장");
            ((TextView) findViewById(R.id.stat_places_value)).setText(whole(stats.get("placeCount")) + "곳");
            Object km = stats.get("distanceKm");
            double distance = km instanceof Number ? ((Number) km).doubleValue() : 0;
            ((TextView) findViewById(R.id.stat_distance_value)).setText(distance >= 10 || distance == 0
                    ? Math.round(distance) + "km" : String.format(Locale.KOREA, "%.1fkm", distance));
        });
    }

    private static long whole(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0;
    }

    // 멤버 한 명당 한 칸: 그 멤버가 그룹에 공유한 가장 최근 사진(없으면 빈 칸)
    private static final class MemberCard {
        @NonNull final TripRepository.MemberInfo member;
        @androidx.annotation.Nullable final TripRepository.RecentPhoto photo;

        MemberCard(@NonNull TripRepository.MemberInfo member,
                   @androidx.annotation.Nullable TripRepository.RecentPhoto photo) {
            this.member = member;
            this.photo = photo;
        }
    }

    private void loadMemberPhotos(@NonNull String tripId, @NonNull List<TripRepository.MemberInfo> members) {
        java.util.ArrayList<String> uids = new java.util.ArrayList<>();
        for (TripRepository.MemberInfo member : members) uids.add(member.uid);
        com.google.android.gms.tasks.Task<?> gate = statsTask != null ? statsTask
                : com.google.android.gms.tasks.Tasks.forResult(null);
        // 통계가 실패해도 사진은 읽는다(개수만 늦게 맞을 수 있음).
        gate.continueWithTask(ignored -> tripRepository.loadLatestPhotoByMember(tripId, uids))
                .addOnCompleteListener(this, task -> {
            if (!task.isSuccessful()) {
                TnLog.w(TnLog.TRIP, "홈: 멤버별 최근 사진 불러오기 실패", task.getException());
                return;
            }
            if (currentTrip == null || !tripId.equals(currentTrip.tripId)) return;
            Map<String, TripRepository.RecentPhoto> latest = task.getResult();
            java.util.ArrayList<MemberCard> cards = new java.util.ArrayList<>();
            for (TripRepository.MemberInfo member : members) cards.add(new MemberCard(member, latest.get(member.uid)));
            // 최근에 찍은 멤버가 앞에, 사진이 없는 멤버는 멤버 순서대로 뒤에
            java.util.Collections.sort(cards, (a, b) -> {
                if (a.photo == null || b.photo == null) return a.photo == null ? (b.photo == null ? 0 : 1) : -1;
                return Long.compare(b.photo.capturedAt, a.photo.capturedAt);
            });
            renderRecent(cards, !latest.isEmpty());
        });
    }

    private void renderRecent(@NonNull List<MemberCard> cards, boolean anyPhoto) {
        ViewGroup grid = findViewById(R.id.recent_grid);
        grid.removeAllViews();
        boolean empty = !anyPhoto;
        grid.setVisibility(empty ? View.GONE : View.VISIBLE);
        findViewById(R.id.empty_card).setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            ((TextView) findViewById(R.id.empty_text)).setText(R.string.home_recent_empty);
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int gap = Math.round(10 * density);
        android.view.LayoutInflater inflater = android.view.LayoutInflater.from(this);
        // 사진 상세에서는 사진이 있는 칸만 좌우로 넘겨 본다.
        java.util.ArrayList<String> ids = new java.util.ArrayList<>();
        for (MemberCard c : cards) if (c.photo != null) ids.add(c.photo.photoId);
        LinearLayout row = null;
        for (int i = 0; i < cards.size(); i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rp.topMargin = gap;
                row.setLayoutParams(rp);
                grid.addView(row);
            }
            MemberCard item = cards.get(i);
            View card = inflater.inflate(R.layout.item_home_photo, row, false);
            LinearLayout.LayoutParams cp = (LinearLayout.LayoutParams) card.getLayoutParams();
            if (i % 2 == 0) cp.setMarginEnd(gap / 2); else cp.setMarginStart(gap / 2);
            // 같은 줄 카드 높이를 맞춘다(혼자인 마지막 카드는 제 높이 그대로)
            boolean alone = cards.size() % 2 == 1 && i == cards.size() - 1;
            if (!alone) cp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            card.setClipToOutline(true);                       // 사진 위쪽 모서리도 카드처럼 둥글게
            bindPhotoCard(card, item);
            if (item.photo != null) {
                int position = ids.indexOf(item.photo.photoId);
                card.setOnClickListener(v -> openPhoto(ids, position));
            }
            row.addView(card);
        }
        // 홀수 칸이면 오른쪽 칸을 비워 왼쪽 카드 폭을 맞춘다.
        if (cards.size() % 2 == 1 && row != null) {
            View spacer = new View(this);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1f);
            sp.setMarginStart(gap / 2);
            spacer.setLayoutParams(sp);
            row.addView(spacer);
        }
    }

    private void bindPhotoCard(@NonNull View card, @NonNull MemberCard item) {
        String uid = item.member.uid;
        String name = item.member.displayName;
        if (name.isEmpty()) name = getString(R.string.home_unknown_author);
        TextView initial = card.findViewById(R.id.author_initial);
        initial.setText(name.substring(0, name.offsetByCodePoints(0, 1)));
        initial.getBackground().mutate().setTint(
                AVATAR_COLORS[Math.abs(uid.hashCode() % AVATAR_COLORS.length)]);
        ((TextView) card.findViewById(R.id.author_name)).setText(name);
        TripRepository.RecentPhoto photo = item.photo;
        TextView time = card.findViewById(R.id.photo_time);
        ImageView image = card.findViewById(R.id.photo_image);
        if (photo == null) {
            // 아직 그룹에 공유한 사진이 없는 멤버
            time.setVisibility(View.GONE);
            card.findViewById(R.id.photo_place).setVisibility(View.GONE);
            TextView comment = card.findViewById(R.id.photo_comment);
            comment.setVisibility(View.VISIBLE);
            comment.setText(R.string.home_member_no_photo);
            card.findViewById(R.id.photo_reactions).setVisibility(View.GONE);
            image.setTag(null);
            image.setScaleType(ImageView.ScaleType.CENTER);
            image.setBackgroundColor(getColor(R.color.tn_divider));
            image.setImageResource(R.drawable.ic_photo_empty);
            return;
        }
        time.setText(timeAgo(photo.capturedAt));
        TextView place = card.findViewById(R.id.photo_place);
        place.setVisibility(photo.placeName.isEmpty() ? View.GONE : View.VISIBLE);
        place.setText("⌖ " + photo.placeName);
        TextView comment = card.findViewById(R.id.photo_comment);
        comment.setVisibility(photo.comment.isEmpty() ? View.GONE : View.VISIBLE);
        comment.setText(photo.comment);
        TextView reactions = card.findViewById(R.id.photo_reactions);
        String reactionText = PhotoDocument.reactionText(photo.likeCount, photo.commentCount);
        reactions.setText(reactionText);
        reactions.setVisibility(reactionText.isEmpty() ? View.GONE : View.VISIBLE);

        image.setTag(photo.thumbnailPath);
        Bitmap cached = RetroRepository.cachedThumbnail(photo.thumbnailPath);
        if (cached != null) {
            image.setImageBitmap(cached);
        } else {
            thumbnails.loadThumbnail(photo.thumbnailPath).addOnSuccessListener(this, bitmap -> {
                if (photo.thumbnailPath.equals(image.getTag())) image.setImageBitmap(bitmap);
            });
        }
    }

    // 피드 사진 → 08 사진 상세 (홈에 보이는 사진들을 넘겨 좌우로 넘겨 볼 수 있게)
    private void openPhoto(@NonNull java.util.ArrayList<String> ids, int position) {
        if (currentTrip == null) return;
        TnLog.i(TnLog.SCREEN, "MainActivity → PhotoDetailActivity");
        Intent intent = new Intent(this, PhotoDetailActivity.class);
        intent.putExtra(PhotoDetailActivity.EXTRA_TRIP_ID, currentTrip.tripId);
        intent.putStringArrayListExtra(PhotoDetailActivity.EXTRA_LIST, ids);
        intent.putExtra(PhotoDetailActivity.EXTRA_POSITION, position);
        startActivity(intent);
    }

    @NonNull
    private String timeAgo(long at) {
        if (at <= 0) return "";
        long diff = Math.max(0, com.example.tteonam.data.ServerClock.now() - at) / 60_000;
        if (diff < 1) return "방금";
        if (diff < 60) return diff + "분 전";
        if (diff < 24 * 60) return (diff / 60) + "시간 전";
        return (diff / (24 * 60)) + "일 전";
    }

    private void bindViews() {
        loadingSection = findViewById(R.id.loading_section);
        homeSection = findViewById(R.id.home_section);
        profileSection = findViewById(R.id.profile_section);
        errorSection = findViewById(R.id.error_section);

        welcomeText = findViewById(R.id.welcome_text);

        nicknameLayout = findViewById(R.id.nickname_layout);
        nicknameInput = findViewById(R.id.nickname_input);
        profileErrorText = findViewById(R.id.profile_error_text);
        saveProfileButton = findViewById(R.id.save_profile_button);

        // TODO: 닉네임 카운터를 코드포인트 기준으로 통일한다.
        nicknameLayout.setCounterMaxLength(AuthValidator.NICKNAME_MAX_LENGTH);

        errorText = findViewById(R.id.error_text);

        saveProfileButton.setOnClickListener(v -> {
            CharSequence text = nicknameInput.getText();
            viewModel.saveProfile(text == null ? "" : text.toString());
        });
        findViewById(R.id.retry_button).setOnClickListener(v -> viewModel.retry());

        View.OnClickListener logout = v -> viewModel.logout();
        findViewById(R.id.profile_logout_button).setOnClickListener(logout);
        findViewById(R.id.error_logout_button).setOnClickListener(logout);
        // 홈 오른쪽 위 계정 아이콘: 누르면 "로그아웃" 메뉴를 띄운다.
        findViewById(R.id.logout_button).setOnClickListener(this::showAccountMenu);

        // 지금 화면은 홈이므로 홈 탭을 "선택됨"으로 표시한다 (아이콘·글자가 주황색이 된다).
        findViewById(R.id.nav_home).setSelected(true);

        // 하단 탭·버튼: 아직 화면 내용은 비어 있지만 기획서의 화면 이동 순서대로 연결해 둔다.
        openOnClick(R.id.camera_button, CameraActivity.class);       // 04 촬영
        openOnClick(R.id.nav_map, PhotoMapActivity.class);           // 06 지도
        openOnClick(R.id.nav_album, AlbumChoiceActivity.class);            // 07 앨범
        openOnClick(R.id.nav_retro, RetroListActivity.class);        // 12 회고 모음
        openOnClick(R.id.stats_card, StatsActivity.class);           // 09 여행 통계
        openOnClick(R.id.trip_card, GroupManageActivity.class);      // 멤버 현황 → 13
        openOnClick(R.id.welcome_text, GroupManageActivity.class);   // 그룹 이름 · 인원 → 13(그룹 전환)
        openOnClick(R.id.recent_all, AlbumChoiceActivity.class);     // 전체 보기 → 07
        findViewById(R.id.trip_award_button).setOnClickListener(v -> {
            if (currentTrip == null) return;
            Intent intent = new Intent(this, AwardActivity.class);
            intent.putExtra(AwardActivity.EXTRA_TRIP_ID, currentTrip.tripId);
            startActivity(intent);
        });
        findViewById(R.id.trip_retro_button).setOnClickListener(v -> {
            if (currentTrip == null) return;
            Intent intent = new Intent(this, RetroQuestionActivity.class);
            intent.putExtra(RetroQuestionActivity.EXTRA_TRIP_ID, currentTrip.tripId);
            startActivity(intent);
        });
        openOnClick(R.id.group_button, GroupManageActivity.class);   // 13 그룹 관리
        openOnClick(R.id.create_trip_button, GroupManageActivity.class);
        openOnClick(R.id.join_trip_button, GroupJoinActivity.class); // 14 그룹 참여
    }

    private void openOnClick(int viewId, Class<?> screen) {
        // [병합 전] findViewById(viewId).setOnClickListener(v -> startActivity(new Intent(this, screen)));
        findViewById(viewId).setOnClickListener(v -> {
            TnLog.i(TnLog.SCREEN, "MainActivity → " + screen.getSimpleName());
            startActivity(new Intent(this, screen));
        });
    }

    private void showAccountMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.inflate(R.menu.menu_account);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_logout) {
                viewModel.logout();
                return true;
            }
            return false;
        });
        menu.show();
    }

    private void render(HomeViewModel.UiState state) {
        if (state.status == HomeViewModel.Status.SIGNED_OUT) {
            goToLogin();
            return;
        }

        boolean saving = state.status == HomeViewModel.Status.SAVING_PROFILE;

        showOnly(state.status == HomeViewModel.Status.LOADING ? loadingSection
                : state.status == HomeViewModel.Status.READY ? homeSection
                : state.status == HomeViewModel.Status.ERROR ? errorSection
                : profileSection);

        switch (state.status) {
            case READY:
                welcomeName = state.nickname;
                if (currentTrip == null) {
                    welcomeText.setText(getString(R.string.home_welcome, state.nickname));
                }
                break;
            case ERROR:
                errorText.setText(state.message);
                break;
            case NEEDS_PROFILE:
            case SAVING_PROFILE:
                nicknameLayout.setError(state.nicknameError);
                profileErrorText.setText(state.message);
                profileErrorText.setVisibility(state.message == null ? View.GONE : View.VISIBLE);
                saveProfileButton.setEnabled(!saving);
                nicknameInput.setEnabled(!saving);
                saveProfileButton.setText(saving
                        ? R.string.action_saving : R.string.action_save_profile);
                break;
            default:
                break;
        }
    }

    private void showOnly(View target) {
        View[] sections = {loadingSection, homeSection, profileSection, errorSection};
        for (View section : sections) {
            section.setVisibility(section == target ? View.VISIBLE : View.GONE);
        }
    }
}
