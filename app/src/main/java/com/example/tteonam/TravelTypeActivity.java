package com.example.tteonam;

import android.os.Bundle;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.tteonam.auth.AuthenticatedActivity;

// 15 여행 유형: 아직 만들지 않은 화면(더미). 흐름 확인용으로 제목·안내·뒤로가기만 둔다.
public class TravelTypeActivity extends AuthenticatedActivity {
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

        ((TextView) findViewById(R.id.screen_title)).setText(R.string.title_travel_type);
        ((TextView) findViewById(R.id.placeholder_body)).setText(R.string.placeholder_travel_type);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
    }
}
