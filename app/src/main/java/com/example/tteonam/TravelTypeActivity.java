package com.example.tteonam;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.TravelTypes;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 15 여행 유형: 서버 통계(refreshTripStats)의 장면 비율·리듬·멤버별 유형을 보여 준다.
// 여행이 끝나면 서버가 확정한 값(final)을 그대로 쓴다. 계산 규칙은 서버 trip-stats-calc.ts.
public class TravelTypeActivity extends AuthenticatedActivity {

    // 09 통계에서 넘겨줄 수 있다. 없으면 현재 여행을 쓴다.
    public static final String EXTRA_TRIP_ID = "tripId";

    private TripRepository repository;
    private TextView message;
    private View content;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) return;

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_travel_type);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        message = findViewById(R.id.tv_message);
        content = findViewById(R.id.content);
        repository = new TripRepository(this);
        load();
    }

    private void load() {
        String requested = getIntent().getStringExtra(EXTRA_TRIP_ID);
        Task<TripRepository.TripInfo> tripTask = requested != null
                ? repository.loadTrip(requested) : repository.loadCurrentTrip();
        tripTask.addOnCompleteListener(this, task -> {
            if (!task.isSuccessful()) {
                TnLog.e(TnLog.STATS, "여행 유형: 여행 불러오기 실패", task.getException());
                showMessage(BackendErrors.message(task.getException()));
                return;
            }
            TripRepository.TripInfo trip = task.getResult();
            if (trip == null) {
                showMessage("아직 참여한 여행이 없어요");
                return;
            }
            Task<List<TripRepository.MemberInfo>> membersTask = repository.loadMembers(trip.tripId);
            Task<Map<String, Object>> statsTask = repository.refreshTripStats(trip.tripId);
            Tasks.whenAllComplete(membersTask, statsTask).addOnCompleteListener(this, all -> {
                if (!statsTask.isSuccessful()) {
                    TnLog.e(TnLog.STATS, "여행 유형: 통계 불러오기 실패", statsTask.getException());
                    showMessage(BackendErrors.message(statsTask.getException()));
                    return;
                }
                Map<String, String> names = new HashMap<>();
                if (membersTask.isSuccessful()) {
                    for (TripRepository.MemberInfo member : membersTask.getResult()) {
                        names.put(member.uid, member.displayName);
                    }
                }
                render(TravelTypes.parse(statsTask.getResult(), names));
            });
        });
    }

    private void showMessage(@NonNull String text) {
        message.setText(text);
        message.setVisibility(View.VISIBLE);
        content.setVisibility(View.GONE);
    }

    private void render(@NonNull TravelTypes.Result result) {
        TnLog.i(TnLog.STATS, "여행 유형: " + (result.enough ? result.name : "판단 보류")
                + ", 태그 사진 " + result.taggedPhotoCount + "장" + (result.isFinal ? " (확정)" : ""));
        message.setVisibility(View.GONE);
        content.setVisibility(View.VISIBLE);

        text(R.id.tv_stage, result.isFinal ? "최종 결과" : "지금까지의 결과");
        text(R.id.tv_icon, result.icon);
        text(R.id.tv_type_name, result.name);
        text(R.id.tv_type_desc, result.description);
        TextView tags = findViewById(R.id.tv_tags);
        tags.setText(String.join("  ", result.tags));
        tags.setVisibility(result.tags.isEmpty() ? View.GONE : View.VISIBLE);

        LinearLayout ratioList = findViewById(R.id.ratio_list);
        ratioList.removeAllViews();
        for (TravelTypes.Ratio ratio : result.ratios) {
            ratioList.addView(ratioRow(ratio, ratio.scene.equals(result.scene)));
        }
        text(R.id.tv_ratio_note, "태그가 붙은 사진 " + result.taggedPhotoCount + "장 기준");

        boolean hasRhythm = result.timeText != null || result.moveText != null;
        findViewById(R.id.tv_rhythm_title).setVisibility(hasRhythm ? View.VISIBLE : View.GONE);
        findViewById(R.id.rhythm_card).setVisibility(hasRhythm ? View.VISIBLE : View.GONE);
        optionalText(R.id.tv_time, result.timeText == null ? null : "⏰  " + result.timeText);
        optionalText(R.id.tv_move, result.moveText == null ? null : "🧭  " + result.moveText);

        LinearLayout memberList = findViewById(R.id.member_list);
        memberList.removeAllViews();
        for (TravelTypes.MemberType member : result.members) {
            memberList.addView(memberRow(member));
        }
        boolean hasMembers = !result.members.isEmpty();
        findViewById(R.id.tv_members_title).setVisibility(hasMembers ? View.VISIBLE : View.GONE);
        memberList.setVisibility(hasMembers ? View.VISIBLE : View.GONE);
        optionalText(R.id.tv_same_type, TravelTypes.sameTypeText(result));
    }

    @NonNull
    private View ratioRow(@NonNull TravelTypes.Ratio ratio, boolean highlight) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        TextView label = new TextView(this);
        label.setText(ratio.label);
        label.setTextSize(14);
        label.setTextColor(ContextCompat.getColor(this, R.color.tn_text));
        row.addView(label, new LinearLayout.LayoutParams(dp(44), LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearProgressIndicator bar = new LinearProgressIndicator(this);
        bar.setMax(100);
        bar.setProgressCompat(ratio.percent, false);
        bar.setTrackThickness(dp(10));
        bar.setTrackCornerRadius(dp(5));
        bar.setIndicatorColor(ContextCompat.getColor(this, highlight ? R.color.tn_primary : R.color.tn_chart_bar));
        bar.setTrackColor(ContextCompat.getColor(this, R.color.tn_track));
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        barParams.setMarginEnd(dp(10));
        row.addView(bar, barParams);

        TextView percent = new TextView(this);
        percent.setText(ratio.percent + "%");
        percent.setTextSize(13);
        percent.setGravity(Gravity.END);
        percent.setTextColor(ContextCompat.getColor(this, R.color.tn_text_secondary));
        row.addView(percent, new LinearLayout.LayoutParams(dp(44), LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    @NonNull
    private View memberRow(@NonNull TravelTypes.MemberType member) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, dp(10));

        TextView name = new TextView(this);
        name.setText(member.name);
        name.setTextSize(15);
        name.setTextColor(ContextCompat.getColor(this, R.color.tn_text));
        row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView type = new TextView(this);
        type.setText(member.typeLabel != null ? member.typeLabel : "분석할 사진 부족");
        type.setTextSize(14);
        type.setTextColor(ContextCompat.getColor(this,
                member.typeLabel != null ? R.color.tn_primary : R.color.tn_text_hint));
        row.addView(type);
        return row;
    }

    private void text(int id, @NonNull String value) {
        ((TextView) findViewById(id)).setText(value);
    }

    private void optionalText(int id, String value) {
        TextView view = findViewById(id);
        view.setText(value);
        view.setVisibility(value == null ? View.GONE : View.VISIBLE);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
