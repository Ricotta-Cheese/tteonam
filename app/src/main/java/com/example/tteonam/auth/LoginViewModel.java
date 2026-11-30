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
