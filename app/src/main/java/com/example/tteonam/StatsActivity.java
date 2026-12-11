package com.example.tteonam;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.RetroFormat;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.databinding.ActivityStatsBinding;
import com.example.tteonam.databinding.ItemMemberStatBinding;
import com.example.tteonam.util.TnLog;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class StatsActivity extends AuthenticatedActivity {

    private static final int HOURS_PER_BAR = 3;
    private static final int BAR_MAX_DP = 96;
    private static final int BAR_MIN_DP = 4;

    // 멤버 색
    private static final int[] AVATAR_COLORS = {
            R.color.tn_primary, R.color.tn_ink, R.color.tn_success, R.color.tn_text_secondary
    };

    private ActivityStatsBinding binding;
    private TripRepository repository;
    private static final ExecutorService SHARE_IO = Executors.newSingleThreadExecutor();   // 공유 이미지 저장용

    private boolean ready = false;   // 통계가 채워진 뒤에만 공유
    @Nullable
    private TripRepository.TripInfo trip;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) return;

        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityStatsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.main, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        setListeners();
        binding.rvMemberStats.setLayoutManager(new LinearLayoutManager(this));

        repository = new TripRepository(this);
        loadStats();
    }

    // ───────────────────────── init ─────────────────────────

    private void setListeners() {
        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnShare.setOnClickListener(v -> shareStats());
        binding.cardTravelType.setOnClickListener(v -> {
            TnLog.i(TnLog.SCREEN, "StatsActivity → TravelTypeActivity");
            startActivity(new Intent(this, TravelTypeActivity.class));
        });
        binding.cardAward.setOnClickListener(v -> {
            // 어워드는 여행이 끝난 뒤에 공개한다.
            if (trip != null && trip.isActive()) {
                Toast.makeText(this, R.string.award_locked, Toast.LENGTH_SHORT).show();
                return;
            }
            TnLog.i(TnLog.SCREEN, "StatsActivity → AwardActivity");
            startActivity(new Intent(this, AwardActivity.class));
        });
    }

    private void loadStats() {
        repository.loadCurrentTrip()
                .onSuccessTask(info -> {
                    if (info == null) throw new IllegalStateException("참여 중인 여행이 없어요");
                    trip = info;
                    binding.tvTripInfo.setText(tripInfo(info, -1));
                    binding.cardAward.setText(info.isActive() ? "멤버 어워드 🔒" : "멤버 어워드 보기 ›");
                    return repository.refreshTripStats(info.tripId);
                })
                .addOnCompleteListener(this, task -> {
                    if (!task.isSuccessful()) {
                        TnLog.w(TnLog.STATS, "통계 불러오기 실패", task.getException());
                        binding.tvTripInfo.setText("통계를 불러오지 못했어요");
                        return;
                    }
                    Map<String, Object> stats = task.getResult();
                    logStats(stats); 
                    showStats(stats);
                });
    }

    // ───────────────────────── show ─────────────────────────

    private void showStats(Map<String, Object> stats) {
        Map<String, Object> members = asMap(stats.get("members"));
        if (trip != null) binding.tvTripInfo.setText(tripInfo(trip, members != null ? members.size() : -1));

        binding.tvPhotoCount.setText(number(stats.get("photoCount")));
        binding.tvPlaceCount.setText(number(stats.get("placeCount")));
        binding.tvDistance.setText(number(stats.get("distanceKm")));

        showHourly(asList(stats.get("hourly")));
        showTopPlaces(asList(stats.get("topPlaces")));
        showMembers(members);
        showTravelType(asMap(stats.get("tripType")));

        ready = true;
    }

    private String tripInfo(TripRepository.TripInfo trip, int memberCount) {
        int count = memberCount > 0 ? memberCount : trip.memberCount;
        String text = trip.name + " · " + RetroFormat.period(trip.startAt, trip.endAt, trip.timeZone);
        return count > 0 ? text + " · " + count + "명" : text;
    }

    private void showHourly(@Nullable List<Object> hourly) {
        View[] bars = {binding.bar00, binding.bar03, binding.bar06, binding.bar09,
                binding.bar12, binding.bar15, binding.bar18, binding.bar21};
        long[] sums = new long[bars.length];
        int peakHour = -1;
        long peakHourCount = 0;
        if (hourly != null) {
            for (int hour = 0; hour < Math.min(24, hourly.size()); hour++) {
                long n = toLong(hourly.get(hour));
                sums[hour / HOURS_PER_BAR] += n;
                if (n > peakHourCount) {
                    peakHourCount = n;
                    peakHour = hour;
                }
            }
        }

        long max = 0;
        int peakBar = -1;
        for (int i = 0; i < sums.length; i++) {
            if (sums[i] > max) {
                max = sums[i];
                peakBar = i;
            }
        }

        int normal = ContextCompat.getColor(this, R.color.tn_chart_bar);
        int highlight = ContextCompat.getColor(this, R.color.tn_primary);
        for (int i = 0; i < bars.length; i++) {
            int heightDp = (max == 0 || sums[i] == 0) ? 0
                    : Math.max(BAR_MIN_DP, Math.round(BAR_MAX_DP * (float) sums[i] / max));
            ViewGroup.LayoutParams params = bars[i].getLayoutParams();
            params.height = dp(heightDp);
            bars[i].setLayoutParams(params);
            bars[i].setBackgroundTintList(ColorStateList.valueOf(i == peakBar ? highlight : normal));
        }

        if (peakHour >= 0) {
            binding.tvPeakTime.setVisibility(View.VISIBLE);
            binding.tvPeakTime.setText(hourLabel(peakHour) + "대");
        } else {
            binding.tvPeakTime.setVisibility(View.GONE);
        }
    }

    // 오전 오후 표기
    private static String hourLabel(int hour) {
        String half = hour < 12 ? "오전" : "오후";
        int h = hour % 12;
        return half + " " + (h == 0 ? 12 : h) + "시";
    }

    private void showTopPlaces(@Nullable List<Object> topPlaces) {
        View[] rows = {binding.rowPlace1, binding.rowPlace2, binding.rowPlace3};
        TextView[] names = {binding.tvPlace1Name, binding.tvPlace2Name, binding.tvPlace3Name};
        TextView[] counts = {binding.tvPlace1Count, binding.tvPlace2Count, binding.tvPlace3Count};

        int shown = 0;
        if (topPlaces != null) {
            for (Object item : topPlaces) {
                Map<String, Object> place = asMap(item);
                if (place == null || shown >= rows.length) continue;
                Object name = place.get("placeName");
                if (name == null || name.toString().trim().isEmpty()) continue;
                names[shown].setText(name.toString());
                counts[shown].setText(toLong(place.get("count")) + "장");
                rows[shown].setVisibility(View.VISIBLE);
                shown++;
            }
        }
        for (int i = shown; i < rows.length; i++) rows[i].setVisibility(View.GONE);
        binding.tvPlaceEmpty.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
    }

    private void showMembers(@Nullable Map<String, Object> members) {
        List<MemberStat> list = new ArrayList<>();
        if (members != null) {
            for (Map.Entry<String, Object> entry : members.entrySet()) {
                Map<String, Object> m = asMap(entry.getValue());
                if (m == null) continue;
                Object name = m.get("displayName");
                list.add(new MemberStat(name != null ? name.toString() : "알 수 없음", toLong(m.get("photoCount"))));
            }
        }
        // 많이 찍은 순
        Collections.sort(list, (a, b) -> a.photoCount != b.photoCount
                ? Long.compare(b.photoCount, a.photoCount) : a.name.compareTo(b.name));
        long max = 0;
        for (MemberStat stat : list) max = Math.max(max, stat.photoCount);
        binding.rvMemberStats.setAdapter(new MemberStatAdapter(list, max));
    }

    private void showTravelType(@Nullable Map<String, Object> tripType) {
        Object label = (tripType != null) ? tripType.get("groupTypeLabel") : null;
        if (label != null && !label.toString().isEmpty()) {
            binding.cardTravelType.setText("여행 유형 · " + label + " ›");
        }
    }

    // ───────────────────────── share ─────────────────────────

    // 이미지 공유
    private void shareStats() {
        if (!ready) {
            Toast.makeText(this, "통계를 불러오는 중이에요", Toast.LENGTH_SHORT).show();
            return;
        }
        View content = binding.statsContent;
        if (content.getWidth() == 0 || content.getHeight() == 0) return;

        Bitmap bitmap = Bitmap.createBitmap(content.getWidth(), content.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(ContextCompat.getColor(this, R.color.tn_background));
        content.draw(canvas);

        // PNG 압축·파일 쓰기는 백그라운드
        binding.btnShare.setEnabled(false);
        File dir = new File(getCacheDir(), "stats");
        SHARE_IO.execute(() -> {
            Uri uri = null;
            try {
                if (!dir.exists() && !dir.mkdirs()) throw new IOException("stats 폴더를 만들지 못함");
                File file = new File(dir, "trip_stats.png");
                try (FileOutputStream out = new FileOutputStream(file)) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
                uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            } catch (Exception e) {
                TnLog.e(TnLog.STATS, "통계 이미지 저장 실패", e);
            } finally {
                bitmap.recycle();
            }

            final Uri result = uri;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                binding.btnShare.setEnabled(true);
                if (result == null) {
                    Toast.makeText(this, "통계 이미지를 만들지 못했어요", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent send = new Intent(Intent.ACTION_SEND)
                        .setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, result)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                TnLog.i(TnLog.SCREEN, "StatsActivity → 공유 시트");
                startActivity(Intent.createChooser(send, "여행 통계 공유"));
            });
        });
    }

    // ───────────────────────── util ─────────────────────────

    private static void logStats(Map<String, Object> stats) {
        TnLog.d(TnLog.STATS, "refreshTripStats 키 " + stats.size() + "개: " + stats.keySet());
        for (Map.Entry<String, Object> entry : stats.entrySet()) {
            Object value = entry.getValue();
            String type = value == null ? "null" : value.getClass().getSimpleName();
            TnLog.d(TnLog.STATS, "  " + entry.getKey() + " = " + value + " [" + type + "]");
        }
    }

    private static String number(Object value) {
        if (!(value instanceof Number)) return "0";
        double d = ((Number) value).doubleValue();
        return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.KOREA, "%.1f", d);
    }

    private static long toLong(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return value instanceof List ? (List<Object>) value : null;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ───────────────────────── member recyclerView ─────────────────────────

    private static class MemberStat {
        private final String name;
        private final long photoCount;

        MemberStat(String name, long photoCount) {
            this.name = name;
            this.photoCount = photoCount;
        }
    }

    private class MemberStatViewHolder extends RecyclerView.ViewHolder {
        private final ItemMemberStatBinding item;

        MemberStatViewHolder(@NonNull ItemMemberStatBinding item) {
            super(item.getRoot());
            this.item = item;
        }

        void bind(MemberStat stat, long max, int position) {
            item.tvAvatar.setText(stat.name.isEmpty() ? "?" : stat.name.substring(0, stat.name.offsetByCodePoints(0, 1)));
            item.tvAvatar.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(StatsActivity.this, AVATAR_COLORS[position % AVATAR_COLORS.length])));
            item.tvMemberName.setText(stat.name);
            item.pbPhotoCount.setMax((int) Math.max(1, max));
            item.pbPhotoCount.setProgress((int) stat.photoCount);
            item.tvPhotoCount.setText(stat.photoCount + "장");
        }
    }

    private class MemberStatAdapter extends RecyclerView.Adapter<MemberStatViewHolder> {
        private final List<MemberStat> items;
        private final long max;

        MemberStatAdapter(List<MemberStat> items, long max) {
            this.items = items;
            this.max = max;
        }

        @NonNull
        @Override
        public MemberStatViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new MemberStatViewHolder(ItemMemberStatBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull MemberStatViewHolder holder, int position) {
            holder.bind(items.get(position), max, position);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}
