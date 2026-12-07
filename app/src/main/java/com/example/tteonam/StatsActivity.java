package com.example.tteonam;

import android.os.Bundle;
import android.widget.TextView;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.TripRepository;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.Map;

// 목업: 현재 여행의 서버 통계를 불러와 주요 값만 글자로 보여 준다.
public class StatsActivity extends AuthenticatedActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_stats);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        TextView summary = findViewById(R.id.stats_summary);
        TripRepository repository = new TripRepository(this);
        repository.loadCurrentTrip()
                .onSuccessTask(trip -> {
                    if (trip == null) throw new IllegalStateException("참여 중인 여행이 없어요");
                    return repository.refreshTripStats(trip.tripId);
                })
                .addOnCompleteListener(this, task -> {
                    if (!task.isSuccessful()) {
                        summary.setText("통계를 불러오지 못했어요");
                        return;
                    }
                    summary.setText(describe(task.getResult()));
                });
    }

    private static String describe(Map<String, Object> stats) {
        Object type = stats.get("tripType");
        Object label = type instanceof Map ? ((Map<?, ?>) type).get("groupTypeLabel") : null;
        Object awards = stats.get("awards");
        StringBuilder text = new StringBuilder()
                .append("사진 ").append(stats.get("photoCount")).append("장 · 장소 ")
                .append(stats.get("placeCount")).append("곳 · 거리 ")
                .append(stats.get("distanceKm")).append("km\n")
                .append("여행 유형: ").append(label == null ? "-" : label).append("\n")
                .append("장소 TOP3: ").append(stats.get("topPlaces")).append("\n");
        if (awards instanceof Map) {
            for (Map.Entry<?, ?> award : ((Map<?, ?>) awards).entrySet()) {
                Object value = award.getValue();
                Object uid = value instanceof Map ? ((Map<?, ?>) value).get("uid") : null;
                text.append(award.getKey()).append(": ").append(uid == null ? "-" : uid).append("\n");
            }
        }
        return text.toString();
    }
}
