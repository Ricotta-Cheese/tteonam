package com.example.tteonam.auth;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.tteonam.data.AuthRepository;
import com.example.tteonam.util.TnLog;
// [병합 전] import android.util.Log;
// [병합 전] import com.example.tteonam.BuildConfig;

public class LoginViewModel extends AndroidViewModel {
    // [병합 전] private static final String TAG = "LoginViewModel";
    public enum Status {
        IDLE,

        LOADING,

        SUCCESS
    }

    public static final class UiState {
        @NonNull public final Status status;
        @Nullable public final String emailError;
        @Nullable public final String passwordError;
        @Nullable public final String formError;

        UiState(@NonNull Status status, @Nullable String emailError,
                @Nullable String passwordError, @Nullable String formError) {
            this.status = status;
            this.emailError = emailError;
            this.passwordError = passwordError;
            this.formError = formError;
        }

        static UiState idle() {
            return new UiState(Status.IDLE, null, null, null);
        }
    }

    private final AuthRepository repository;
    private final MutableLiveData<UiState> state = new MutableLiveData<>(UiState.idle());

    public LoginViewModel(@NonNull Application application) {
        super(application);
        repository = new AuthRepository(application);
    }

    @NonNull
    public LiveData<UiState> getState() {
        return state;
    }

    public boolean isAlreadySignedIn() {
        return repository.getCurrentUser() != null;
    }

    // Google 버튼을 눌렀을 때: 다른 로그인이 진행 중이 아니면 LOADING으로 바꾸고 true.
    // true일 때만 화면이 계정 선택 창을 띄운다(두 번 눌러도 한 번만 뜬다).
    public boolean beginGoogleSignIn() {
        UiState current = state.getValue();
        if (current != null && current.status != Status.IDLE) {
            return false;
        }
        state.setValue(new UiState(Status.LOADING, null, null, null));
        return true;
    }

    // 계정 선택 창에서 받은 ID 토큰으로 Firebase에 로그인한다. beginGoogleSignIn() 다음에 부른다.
    public void signInWithGoogle(@NonNull String idToken) {
        repository.signInWithGoogle(idToken).addOnCompleteListener(task -> {
            if (task.isSuccessful()) {
                TnLog.i(TnLog.AUTH, "Google 로그인 성공: uid=" + TnLog.shortId(
                        repository.getCurrentUser() == null ? null : repository.getCurrentUser().getUid()));
                state.setValue(new UiState(Status.SUCCESS, null, null, null));
            } else {
                TnLog.d(TnLog.AUTH, "Google 로그인 실패", task.getException());
                failGoogleSignIn(AuthErrorMessages.forGoogleSignIn(task.getException()));
            }
        });
    }

    // 계정 선택이 끝나지 못했을 때. message가 null이면(사용자가 취소) 안내 없이 원래 상태로 돌아간다.
    public void failGoogleSignIn(@Nullable String message) {
        state.setValue(new UiState(Status.IDLE, null, null, message));
    }

    public void signIn(@Nullable String rawEmail, @Nullable String rawPassword) {
        UiState current = state.getValue();
        if (current != null && current.status != Status.IDLE) {
            return;
        }

        String email = AuthValidator.normalizeEmail(rawEmail);
        String password = rawPassword == null ? "" : rawPassword;
        String emailError = AuthValidator.validateEmail(email);
        String passwordError = AuthValidator.validateLoginPassword(password);
        if (emailError != null || passwordError != null) {
            TnLog.d(TnLog.AUTH, "로그인 입력 오류(email=" + (emailError != null)
                    + ", password=" + (passwordError != null) + ")");
            state.setValue(new UiState(Status.IDLE, emailError, passwordError, null));
            return;
        }

        state.setValue(new UiState(Status.LOADING, null, null, null));
        repository.signIn(email, password).addOnCompleteListener(task -> {
            if (task.isSuccessful()) {
                TnLog.i(TnLog.AUTH, "로그인 성공: uid=" + TnLog.shortId(
                        repository.getCurrentUser() == null ? null : repository.getCurrentUser().getUid()));
                state.setValue(new UiState(Status.SUCCESS, null, null, null));
            } else {
                // [병합 전] if (BuildConfig.DEBUG) {
                // [병합 전]     Log.w(TAG, "로그인 실패", task.getException());
                // [병합 전] }
                // 인증 오류 상세는 개발 빌드에서만 남긴다(기존 방침 유지).
                TnLog.d(TnLog.AUTH, "로그인 실패", task.getException());
                String message = AuthErrorMessages.forSignIn(task.getException());
                state.setValue(new UiState(Status.IDLE, null, null, message));
            }
        });
    }
}
