package com.example.tteonam.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

// 여행이 끝났을 때 어워드 화면을 기기마다 한 번만 자동으로 띄우기 위한 기록.
public final class AwardSeenStore {
    private static final String PREFS = "award_seen";

    private final SharedPreferences prefs;
    private final String uid;

    public AwardSeenStore(@NonNull Context context, @NonNull String uid) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.uid = uid;
    }

    public boolean seen(@NonNull String tripId) {
        return prefs.getBoolean(uid + "." + tripId, false);
    }

    public void markSeen(@NonNull String tripId) {
        prefs.edit().putBoolean(uid + "." + tripId, true).apply();
    }
}
