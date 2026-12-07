package com.example.tteonam;

import android.os.Bundle;
import android.widget.Toast;

import com.example.tteonam.auth.AuthenticatedActivity;
import com.example.tteonam.data.BackendErrors;
import com.example.tteonam.data.FirebaseProvider;
import com.example.tteonam.data.TripRepository;
import com.example.tteonam.databinding.ActivityStatsBinding;
import com.example.tteonam.util.TnLog;
import com.google.android.gms.tasks.Task;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.storage.FirebaseStorage;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

public class StatsActivity extends AuthenticatedActivity {

    private FirebaseStorage firebaseStorage;
    private FirebaseFirestore firestore;

    private ActivityStatsBinding binding;

    private TripRepository tripRepository;
    private TripRepository.TripInfo tripInfo;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if(isRedirectingToLogin()){
            return;
        }
        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityStatsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        firestore = FirebaseProvider.get(this).getFirestore();
        firebaseStorage = FirebaseProvider.get(this).getStorage();

        tripRepository = new TripRepository(this);
        loadTrip();
    }

    private void loadTrip() {
        tripRepository.loadCurrentTrip()
                .addOnSuccessListener(info -> {
                    tripInfo = info;
                    if(tripInfo == null){
                        Toast.makeText(StatsActivity.this, "참여한 여행이 없습니다.", Toast.LENGTH_SHORT).show();
                        TnLog.d(TnLog.STATS, "참여한 여행이 없습니다.");
                        finish();
                    }
                })
                .addOnFailureListener(e -> {
                    TnLog.d(TnLog.STATS,"여행 불러오기 실패", e);
                });
    }

    private void getTotalDistance(){

    }
}
