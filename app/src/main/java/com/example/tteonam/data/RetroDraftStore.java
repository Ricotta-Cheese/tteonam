package com.example.tteonam.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

// 작성 중인 회고를 기기에 보관한다(API 문서: 질문별 미완성 입력은 로컬에 보관).
// 새 회고는 계정·여행별로 하나, 기존 회고 수정은 회고별로 하나를 둔다(retroId == null이면 새 회고).
// 서버 저장에 성공하면 지운다. 질문 문구·예시 답변도 함께 보관한다(AI 질문을 다시 만들지 않도록).
// 질문이 없는 예전 초안은 고정 질문(fallback)으로 읽는다.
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
    public RetroDraft load(@NonNull String tripId, @Nullable String retroId,
                           @NonNull String[] fallbackQuestions) {
        String json = prefs.getString(key(tripId, retroId), null);
        if (json == null) return null;
        try {
            return fromJson(new JSONObject(json), fallbackQuestions);
        } catch (JSONException | IllegalArgumentException e) {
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
        json.put("ai", draft.aiQuestions);
        if (draft.shareConsent != null) json.put("consent", draft.shareConsent.booleanValue());
        JSONArray questions = new JSONArray();
        JSONArray answers = new JSONArray();
        JSONArray photos = new JSONArray();
        JSONArray options = new JSONArray();
        for (int i = 0; i < draft.size(); i++) {
            questions.put(draft.question(i));
            answers.put(draft.answer(i));
            String photoId = draft.photoId(i);
            photos.put(photoId == null ? "" : photoId);
            options.put(new JSONArray(draft.options(i)));
        }
        json.put("questions", questions);
        json.put("answers", answers);
        json.put("photoIds", photos);
        json.put("options", options);
        return json;
    }

    @NonNull
    static RetroDraft fromJson(@NonNull JSONObject json, @NonNull String[] fallbackQuestions)
            throws JSONException {
        JSONArray storedQuestions = json.optJSONArray("questions");
        String[] questions;
        if (storedQuestions != null && storedQuestions.length() > 0) {
            questions = new String[storedQuestions.length()];
            for (int i = 0; i < questions.length; i++) questions[i] = storedQuestions.optString(i, "");
        } else {
            questions = fallbackQuestions;
        }
        RetroDraft draft = new RetroDraft(json.getString("retroId"), json.optBoolean("created"), questions);
        draft.aiQuestions = json.optBoolean("ai");
        if (json.has("consent")) draft.shareConsent = json.optBoolean("consent");
        // size()는 마지막 동의 페이지
        draft.currentIndex = Math.max(0, Math.min(draft.size(), json.optInt("index")));
        JSONArray answers = json.optJSONArray("answers");
        JSONArray photos = json.optJSONArray("photoIds");
        JSONArray options = json.optJSONArray("options");
        for (int i = 0; i < draft.size(); i++) {
            if (answers != null) draft.setAnswer(i, answers.optString(i, ""));
            if (photos != null) draft.setPhotoId(i, photos.optString(i, ""));
            JSONArray list = options == null ? null : options.optJSONArray(i);
            if (list != null) {
                List<String> values = new ArrayList<>();
                for (int k = 0; k < list.length(); k++) values.add(list.optString(k, ""));
                draft.setOptions(i, values);
            }
        }
        return draft;
    }
}
