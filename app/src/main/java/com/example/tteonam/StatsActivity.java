package com.example.tteonam;

import android.os.Bundle;
import android.widget.TextView;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.util.TnLog;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.data.RetroFormat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.List;
import java.util.Map;

// 09 여행 통계. 레이아웃은 chanyoung 브랜치의 activity_stats.xml.
// 병합 단계에서는 서버 통계(refreshTripStats)의 요약 값만 채운다.
// 시간대 그래프(chartArea)·장소 TOP3·멤버별 기록(rvMemberStats)·공유는 통계 담당 작업에서 연결한다.
public class StatsActivity extends AuthenticatedActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) return;

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_stats);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        // 바로가기: 15 여행 유형(준비 중 화면) · 16 멤버 어워드
        findViewById(R.id.cardTravelType).setOnClickListener(v -> {
            TnLog.i(TnLog.SCREEN, "StatsActivity → TravelTypeActivity");
            startActivity(new android.content.Intent(this, TravelTypeActivity.class));
        });
        findViewById(R.id.cardAward).setOnClickListener(v -> {
            TnLog.i(TnLog.SCREEN, "StatsActivity → AwardActivity");
            startActivity(new android.content.Intent(this, AwardActivity.class));
        });

        TextView tripInfo = findViewById(R.id.tvTripInfo);
        TextView photoCount = findViewById(R.id.tvPhotoCount);
        TextView placeCount = findViewById(R.id.tvPlaceCount);
        TextView distance = findViewById(R.id.tvDistance);
        TextView peakTime = findViewById(R.id.tvPeakTime);

        TripRepository repository = new TripRepository(this);
        repository.loadCurrentTrip()
                .onSuccessTask(trip -> {
                    if (trip == null) throw new IllegalStateException("참여 중인 여행이 없어요");
                    tripInfo.setText(trip.name + " · "
                            + RetroFormat.period(trip.startAt, trip.endAt, trip.timeZone));
                    return repository.refreshTripStats(trip.tripId);
                })
                .addOnCompleteListener(this, task -> {
                    if (!task.isSuccessful()) {
                        tripInfo.setText("통계를 불러오지 못했어요");
                        return;
                    }
                    Map<String, Object> stats = task.getResult();
                    photoCount.setText(number(stats.get("photoCount")));
                    placeCount.setText(number(stats.get("placeCount")));
                    distance.setText(number(stats.get("distanceKm")));
                    int peak = peakHour(stats.get("hourly"));
                    if (peak >= 0) peakTime.setText(peak + "시");
                });
    }

    private static String number(Object value) {
        if (!(value instanceof Number)) return "0";
        double d = ((Number) value).doubleValue();
        return d == Math.rint(d) ? String.valueOf((long) d) : String.format(java.util.Locale.KOREA, "%.1f", d);
    }

    // hourly[24] 중 가장 많은 시간. 사진이 없으면 -1.
    private static int peakHour(Object hourly) {
        if (!(hourly instanceof List)) return -1;
        List<?> list = (List<?>) hourly;
        int best = -1;
        long max = 0;
        for (int i = 0; i < list.size(); i++) {
            Object v = list.get(i);
            long n = v instanceof Number ? ((Number) v).longValue() : 0;
            if (n > max) {
                max = n;
                best = i;
            }
        }
        return best;
    }
}
