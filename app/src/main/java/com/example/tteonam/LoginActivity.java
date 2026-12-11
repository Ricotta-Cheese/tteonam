package com.example.tteonam;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;

import com.example.tteonam.auth.AuthErrorMessages;
import com.example.tteonam.auth.AuthValidator;
import com.example.tteonam.auth.LoginViewModel;
import com.example.tteonam.data.AuthRepository;
import com.example.tteonam.util.TnLog;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

public class LoginActivity extends AppCompatActivity {
    private static final String PERMISSION_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";

    private LoginViewModel viewModel;

    private final ActivityResultLauncher<Intent> signUpLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    this::onSignUpFinished);

    private final ActivityResultLauncher<String> localNetworkPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            });

    private TextInputLayout emailLayout;
    private TextInputLayout passwordLayout;
    private TextInputEditText emailInput;
    private TextInputEditText passwordInput;
    private TextView formErrorText;
    private TextView infoText;
    private Button loginButton;
    private TextView signUpButton;
    private ProgressBar progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        TnLog.i(TnLog.SCREEN, "LoginActivity 열림");
        viewModel = new ViewModelProvider(this).get(LoginViewModel.class);

        if (viewModel.isAlreadySignedIn()) {
            TnLog.i(TnLog.AUTH, "이미 로그인됨 → 홈");
            goToHome();
            return;
        }

        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_login);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        bindViews();
        setUpListeners();
        requestLocalNetworkPermissionForEmulator();

        viewModel.getState().observe(this, this::render);
    }

    private void bindViews() {
        emailLayout = findViewById(R.id.email_layout);
        passwordLayout = findViewById(R.id.password_layout);
        emailInput = findViewById(R.id.email_input);
        passwordInput = findViewById(R.id.password_input);
        formErrorText = findViewById(R.id.form_error_text);
        infoText = findViewById(R.id.info_text);
        loginButton = findViewById(R.id.login_button);
        signUpButton = findViewById(R.id.sign_up_button);
        progress = findViewById(R.id.login_progress);
    }

    private void setUpListeners() {
        loginButton.setOnClickListener(v -> submit());

        passwordInput.setOnEditorActionListener((TextView v, int actionId, KeyEvent event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit();
                return true;
            }
            return false;
        });

        signUpButton.setOnClickListener(v ->
                signUpLauncher.launch(new Intent(this, SignUpActivity.class)));

        findViewById(R.id.forgot_password_button).setOnClickListener(v -> showPasswordResetDialog());
        // Google 로그인은 다음 단계에서 연결한다. 지금은 준비 중 안내만 한다.
        findViewById(R.id.google_button).setOnClickListener(v ->
                Toast.makeText(this, R.string.coming_soon, Toast.LENGTH_SHORT).show());
    }

    // 비밀번호 찾기 = 비밀번호 변경 메일 보내기. 메일의 링크에서 새 비밀번호를 정한 뒤 다시 로그인한다.
    private void showPasswordResetDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_password_reset, null);
        TextInputLayout layout = view.findViewById(R.id.reset_email_layout);
        TextInputEditText input = view.findViewById(R.id.reset_email_input);
        CharSequence typed = emailInput.getText();
        if (typed != null) input.setText(typed.toString().trim());

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("비밀번호 변경")
                .setView(view)
                .setNegativeButton("취소", null)
                .setPositiveButton("메일 보내기", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            String email = AuthValidator.normalizeEmail(input.getText() == null ? null : input.getText().toString());
            String error = AuthValidator.validateEmail(email);
            layout.setError(error);
            if (error != null) return;
            b.setEnabled(false);
            TnLog.i(TnLog.AUTH, "비밀번호 변경 메일 요청");
            new AuthRepository(this).sendPasswordReset(email).addOnCompleteListener(this, task -> {
                b.setEnabled(true);
                String message = task.isSuccessful() ? null
                        : AuthErrorMessages.forPasswordReset(task.getException());
                if (message != null) {
                    TnLog.w(TnLog.AUTH, "비밀번호 변경 메일 실패", task.getException());
                    layout.setError(message);
                    return;
                }
                dialog.dismiss();
                emailInput.setText(email);
                new AlertDialog.Builder(this)
                        .setTitle("메일을 보냈어요")
                        .setMessage(email + " 로 비밀번호 변경 링크를 보냈어요.\n"
                                + "메일의 링크에서 새 비밀번호를 정한 뒤 다시 로그인해 주세요.\n\n"
                                + "가입한 이메일이 맞는지, 스팸함에 들어가지 않았는지도 확인해 주세요.")
                        .setPositiveButton("확인", null)
                        .show();
            });
        }));
        dialog.show();
    }

    private void requestLocalNetworkPermissionForEmulator() {
        if (!BuildConfig.USE_FIREBASE_EMULATOR || Build.VERSION.SDK_INT < 37) {
            return;
        }
        if (ContextCompat.checkSelfPermission(this, PERMISSION_LOCAL_NETWORK)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        localNetworkPermissionLauncher.launch(PERMISSION_LOCAL_NETWORK);
    }

    private void onSignUpFinished(ActivityResult result) {
        if (result.getResultCode() != RESULT_OK || result.getData() == null) {
            return;
        }
        String email = result.getData().getStringExtra(SignUpActivity.EXTRA_SIGNED_UP_EMAIL);
        if (email != null) {
            emailInput.setText(email);
        }
        passwordInput.setText("");
        passwordInput.requestFocus();
        infoText.setVisibility(View.VISIBLE);
    }

    private void submit() {
        infoText.setVisibility(View.GONE);
        viewModel.signIn(textOf(emailInput), textOf(passwordInput));
    }

    private void render(LoginViewModel.UiState state) {
        if (state.status == LoginViewModel.Status.SUCCESS) {
            goToHome();
            return;
        }

        boolean loading = state.status == LoginViewModel.Status.LOADING;

        progress.setVisibility(loading ? View.VISIBLE : View.GONE);
        loginButton.setEnabled(!loading);
        signUpButton.setEnabled(!loading);
        emailInput.setEnabled(!loading);
        passwordInput.setEnabled(!loading);

        emailLayout.setError(state.emailError);
        passwordLayout.setError(state.passwordError);

        if (state.formError != null) {
            formErrorText.setText(state.formError);
            formErrorText.setVisibility(View.VISIBLE);
        } else {
            formErrorText.setVisibility(View.GONE);
        }
    }

    private void goToHome() {
        TnLog.i(TnLog.SCREEN, "LoginActivity → MainActivity");
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private static String textOf(TextInputEditText input) {
        return input.getText() == null ? "" : input.getText().toString();
    }
}
