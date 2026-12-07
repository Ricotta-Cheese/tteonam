package com.example.tteonam.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// 작성 중인 회고를 기기에 보관한다(API 문서: 질문별 미완성 입력은 로컬에 보관).
// 새 회고는 계정·여행별로 하나, 기존 회고 수정은 회고별로 하나를 둔다(retroId == null이면 새 회고).
// 서버 저장에 성공하면 지운다.
public final class RetroDraftStore {
    private static final String PREFS = "retro_drafts";

    private final SharedPreferences prefs;
    private final String uid;

    public RetroDraftStore(@NonNull Context context, @NonNull String uid) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.uid = uid;
    }

    @NonNull
    private String key(@NonNull String tripId, @Nullable String retroId) {
        return uid + ".draft." + tripId + (retroId == null ? "" : ".edit." + retroId);
    }

    @Nullable
    public RetroDraft load(@NonNull String tripId, @Nullable String retroId) {
        String json = prefs.getString(key(tripId, retroId), null);
        if (json == null) return null;
        try {
            return fromJson(new JSONObject(json));
        } catch (JSONException e) {
            prefs.edit().remove(key(tripId, retroId)).apply();
            return null;
        }
    }

    public void save(@NonNull String tripId, @Nullable String retroId, @NonNull RetroDraft draft) {
        try {
            prefs.edit().putString(key(tripId, retroId), toJson(draft).toString()).apply();
        } catch (JSONException ignored) {
            // 문자열·숫자만 넣으므로 일어나지 않는다.
        }
    }

    public void clear(@NonNull String tripId, @Nullable String retroId) {
        prefs.edit().remove(key(tripId, retroId)).apply();
    }

    @NonNull
    static JSONObject toJson(@NonNull RetroDraft draft) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("retroId", draft.retroId);
        json.put("created", draft.created);
        json.put("index", draft.currentIndex);
        JSONArray answers = new JSONArray();
        JSONArray photos = new JSONArray();
        for (int i = 0; i < RetroDraft.QUESTION_COUNT; i++) {
            answers.put(draft.answer(i));
            String photoId = draft.photoId(i);
            photos.put(photoId == null ? "" : photoId);
        }
        json.put("answers", answers);
        json.put("photoIds", photos);
        return json;
    }

    @NonNull
    static RetroDraft fromJson(@NonNull JSONObject json) throws JSONException {
        RetroDraft draft = new RetroDraft(json.getString("retroId"), json.optBoolean("created"));
        draft.currentIndex = Math.max(0,
                Math.min(RetroDraft.QUESTION_COUNT - 1, json.optInt("index")));
        JSONArray answers = json.optJSONArray("answers");
        JSONArray photos = json.optJSONArray("photoIds");
        for (int i = 0; i < RetroDraft.QUESTION_COUNT; i++) {
            if (answers != null) draft.setAnswer(i, answers.optString(i, ""));
            if (photos != null) draft.setPhotoId(i, photos.optString(i, ""));
        }
        return draft;
    }
}
