package com.example.tteonam;

import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.databinding.ActivityAlbumBinding;
import com.example.tteonam.databinding.ItemTripBinding;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class AlbumActivity extends AuthenticatedActivity {
    private static final String TAG = "tn";

    private final List<TripRepository.TripInfo> tripItemList = new ArrayList<>();

    private TripAdapter tripAdapter;

    private ActivityAlbumBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isRedirectingToLogin()) {   // 로그인 안 돼 있으면 LoginActivity로 이동
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityAlbumBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        binding.tripRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        tripAdapter = new TripAdapter(tripItemList, tripInfo -> showAlbum(tripInfo));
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
                });
    }

    // 구현해야 함
    private Task<List<TripRepository.TripInfo>> loadMyTrips() {
        return Tasks.forResult(new ArrayList<>());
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

        private void bind(TripRepository.TripInfo tripInfo){
            setTripName(tripInfo.name);
            setTripPeriod(tripInfo.startAt, tripInfo.endAt, tripInfo.timeZone);
            setTripMember(tripInfo.memberCount);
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

    // ───────────────────────── item_photo recyclerView ─────────────────────────

    // ───────────────────────── showAlbum ─────────────────────────

    private void showAlbum(TripRepository.TripInfo tripInfo){
        binding.tripChoice.setVisibility(View.GONE);
        binding.album.setVisibility(View.VISIBLE);
    }
}
