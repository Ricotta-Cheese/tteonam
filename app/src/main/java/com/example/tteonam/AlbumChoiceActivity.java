package com.example.tteonam;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Toast;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.AlbumRepository;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.JpegEncoder;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.databinding.ActivityAlbumChoiceBinding;
import com.example.tteonam.databinding.ItemTripBinding;
import com.google.android.gms.tasks.Task;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

// 앨범을 볼 여행 고르기 -> 고른 여행으로 AlbumActivity 열기
public class AlbumChoiceActivity extends AuthenticatedActivity {
    private static final String TAG = "tn";

    private final List<TripRepository.TripInfo> tripItemList = new ArrayList<>();

    private TripAdapter tripAdapter;

    private TripRepository tripRepository;   // 여행 대표 사진 받기 (loadCover)
    private final Map<String, Bitmap> coverCache = new HashMap<>();   // 받은 대표 사진 (스크롤할 때 다시 안 받게)

    private ActivityAlbumChoiceBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) {   // 로그인 안 돼 있으면 LoginActivity로 이동
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityAlbumChoiceBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        tripRepository = new TripRepository(this);

        binding.tripRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        tripAdapter = new TripAdapter(tripItemList, tripInfo -> openAlbum(tripInfo));
        binding.tripRecyclerView.setAdapter(tripAdapter);

        showTripList();
    }

    // ───────────────────────── trip list ─────────────────────────
    private void showTripList() {
        loadMyTrips()
                .addOnSuccessListener(this, trips -> {
                    tripItemList.clear();
                    tripItemList.addAll(trips);
                    tripAdapter.notifyDataSetChanged();
                    Log.d(TAG,tripItemList.size()+"개");
                    if (trips.isEmpty()) {
                        Toast.makeText(this, "참여한 여행이 없어요", Toast.LENGTH_SHORT).show();
                    }
                })
                .addOnFailureListener(this, e -> {
                    Log.d(TAG, "여행 목록 불러오기 실패", e);
                    Toast.makeText(this, BackendErrors.message(e), Toast.LENGTH_SHORT).show();
                });
    }

    // 내 여행 목록 (users/{uid}/tripRefs -> trips/{tripId}, 최근 참여 순)
    private Task<List<TripRepository.TripInfo>> loadMyTrips() {
        return new AlbumRepository(this).loadMyTrips();
    }

    // ───────────────────────── item_trip recyclerView ─────────────────────────

    private class TripViewHolder extends RecyclerView.ViewHolder{
        private ItemTripBinding itemTripBinding;

        public TripViewHolder(@NonNull ItemTripBinding itemTripBinding){
            super(itemTripBinding.getRoot());
            this.itemTripBinding = itemTripBinding;
        }

        private void setTripName(String tripName){
            itemTripBinding.tripName.setText(tripName);
        }

        private void setTripPeriod(Long startAt, Long endAt, String timeZone){
            SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy.MM.dd");
            dateFormat.setTimeZone(TimeZone.getTimeZone(timeZone));
            String startDate = dateFormat.format(startAt);
            String endDate = dateFormat.format(endAt);
            itemTripBinding.tripDate.setText(startDate + " ~ " + endDate);
        }

        private void setTripMember(int memberCnt){
            itemTripBinding.tripMember.setText(memberCnt + "명");
        }

        // 대표 사진: 없으면 기본 그림, 있으면 서버에서 받아서 넣기 (한 번 받은 건 coverCache에서)
        private void setTripCover(String coverImagePath){
            itemTripBinding.tripCover.setTag(coverImagePath);   // 칸이 재사용되므로 늦게 도착한 사진이 다른 칸에 안 들어가게
            if (coverImagePath == null) {
                itemTripBinding.tripCover.setImageResource(R.drawable.bg_basic_group_image);
                return;
            }
            Bitmap cached = coverCache.get(coverImagePath);
            if (cached != null) {
                itemTripBinding.tripCover.setImageBitmap(cached);
                return;
            }
            itemTripBinding.tripCover.setImageResource(R.drawable.bg_basic_group_image);
            tripRepository.loadCover(coverImagePath)
                    .addOnSuccessListener(AlbumChoiceActivity.this, bytes -> {
                        Bitmap bitmap = JpegEncoder.decode(bytes);
                        if (bitmap == null) {
                            Log.d(TAG, "대표 사진 디코딩 실패: " + coverImagePath);
                            return;
                        }
                        coverCache.put(coverImagePath, bitmap);
                        if (coverImagePath.equals(itemTripBinding.tripCover.getTag())) {
                            itemTripBinding.tripCover.setImageBitmap(bitmap);
                        }
                    })
                    .addOnFailureListener(AlbumChoiceActivity.this, e -> Log.d(TAG, "대표 사진 받기 실패: " + coverImagePath, e));
        }

        private void bind(TripRepository.TripInfo tripInfo){
            setTripName(tripInfo.name);
            setTripPeriod(tripInfo.startAt, tripInfo.endAt, tripInfo.timeZone);
            setTripMember(tripInfo.memberCount);
            setTripCover(tripInfo.coverImagePath);
        }
    }

    public interface OnTripClickListener {
        void onTripClick(TripRepository.TripInfo tripInfo);
    }

    private class TripAdapter extends RecyclerView.Adapter<TripViewHolder> {
        private List<TripRepository.TripInfo> list;
        private OnTripClickListener listener;

        private TripAdapter(List<TripRepository.TripInfo> list, OnTripClickListener listener){
            this.list = list;
            this.listener = listener;
        }

        @NonNull
        @Override
        public TripViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType){
            ItemTripBinding itemTripBinding = ItemTripBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
            return new TripViewHolder(itemTripBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull TripViewHolder holder, int position){
            TripRepository.TripInfo tripInfo = list.get(position);
            holder.bind(tripInfo);
            holder.itemView.setOnClickListener(v -> listener.onTripClick(tripInfo));
        }

        @Override
        public int getItemCount(){
            return list.size();
        }


    }

    // ───────────────────────── open album ─────────────────────────

    private void openAlbum(TripRepository.TripInfo tripInfo){
        Intent intent = new Intent(AlbumChoiceActivity.this, AlbumActivity.class);
        intent.putExtra(AlbumActivity.EXTRA_TRIP_ID, tripInfo.tripId);
        intent.putExtra(AlbumActivity.EXTRA_TRIP_NAME, tripInfo.name);
        intent.putExtra(AlbumActivity.EXTRA_TRIP_TIME_ZONE, tripInfo.timeZone);   // 날짜별로 묶을 때 여행 시간대 기준
        intent.putExtra(AlbumActivity.EXTRA_TRIP_START_AT, tripInfo.startAt);   // 미업로드 사진 판정용
        intent.putExtra(AlbumActivity.EXTRA_TRIP_END_AT, tripInfo.endAt);
        startActivity(intent);
    }
}
