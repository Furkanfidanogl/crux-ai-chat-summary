package com.furkanfidanoglu.cruxaisummarize.fragment;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice;

import android.content.Intent;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import android.view.inputmethod.EditorInfo;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AuthForm;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.Navigation;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.databinding.FragmentSignUpBinding;
import com.furkanfidanoglu.cruxaisummarize.util.managers.GoogleAuthManager;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.GoogleAuthProvider;

public class SignUp extends Fragment {

    private FragmentSignUpBinding binding;
    private FirebaseAuth auth;
    private CancellationSignal googleSignInCancellation;
    private boolean busy;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
            Bundle savedInstanceState) {
        // XML Bağlantısı
        binding = FragmentSignUpBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        busy = false;
        AuthForm.exposeErrors(binding.emailInputLayout);
        AuthForm.exposeErrors(binding.passwordInputLayout);

        auth = FirebaseAuth.getInstance();

        binding.btnGoogleSignUp.setOnClickListener(v -> signInWithGoogle());

        // Linkleri ayarla
        setupWebLinks();

        // Buton: Kayıt Ol
        binding.btnSignUp.setOnClickListener(v -> signUpFunc());
        binding.passwordInput2.setOnEditorActionListener((field, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            signUpFunc();
            return true;
        });

        // Link: Zaten hesabım var (Geri Dön)
        binding.tvGoToLogin.setOnClickListener(v -> {
            Navigation.findNavController(v).popBackStack();
        });
    }

    private void signInWithGoogle() {
        if (binding == null || busy) return;
        final FragmentSignUpBinding screen = binding;
        if (!binding.cbPrivacy.isChecked() || !binding.cbTerms.isChecked()) {
            CruxNotice.makeText(requireContext(), R.string.msg_accept_terms, Toast.LENGTH_LONG).show();
            return;
        }

        setLoadingState(true);
        if (googleSignInCancellation != null) googleSignInCancellation.cancel();
        googleSignInCancellation = GoogleAuthManager.signIn(requireActivity(),
                new GoogleAuthManager.SignInCallback() {
                    @Override
                    public void onIdToken(@NonNull String idToken) {
                        if (binding != screen) return;
                        googleSignInCancellation = null;
                        firebaseAuthWithGoogle(idToken);
                    }

                    @Override
                    public void onCancelled() {
                        if (binding != screen) return;
                        googleSignInCancellation = null;
                        if (binding != null) setLoadingState(false);
                    }

                    @Override
                    public void onError(@NonNull Exception error) {
                        if (binding != screen) return;
                        googleSignInCancellation = null;
                        if (binding != null) {
                            setLoadingState(false);
                            CruxNotice.makeText(requireContext(), AuthForm.errorLabel(error, R.string.google_error), Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    // --- FIREBASE İLE KAYIT/GİRİŞ YAPAR ---
    private void firebaseAuthWithGoogle(String idToken) {
        final FragmentSignUpBinding screen = binding;
        AuthCredential credential = GoogleAuthProvider.getCredential(idToken, null);
        auth.signInWithCredential(credential)
                .addOnSuccessListener(authResult -> {
                    if (binding != screen) return;
                    // Kayıt Ol sayfasındayız.
                    // Adam yeni de olsa, eski de olsa Google ile doğrulandıysa içeri alıyoruz.
                    // "Hesap zaten var" hatası vermez, direkt giriş yapar.

                    boolean isNewUser = authResult.getAdditionalUserInfo() != null
                            && authResult.getAdditionalUserInfo().isNewUser();

                    if (isNewUser) {
                        CruxNotice.makeText(requireContext(), getString(R.string.msg_account_created), Toast.LENGTH_SHORT)
                                .show();
                    }
                    changeScreen();
                })
                .addOnFailureListener(e -> {
                    if (binding != screen || screen == null) return;
                    setLoadingState(false);
                    CruxNotice.makeText(requireContext(), AuthForm.errorLabel(e, R.string.google_error),
                            Toast.LENGTH_LONG).show();
                });
    }

    private void signUpFunc() {
        if (binding == null || busy) return;
        final FragmentSignUpBinding screen = binding;
        String email = AuthForm.email(binding.emailInput.getText());
        binding.emailInputLayout.setError(null);
        if (!AuthForm.validEmail(email)) {
            binding.emailInputLayout.setError(getString(R.string.crux_invalid_email));
            binding.emailInput.requestFocus();
            return;
        }
        String password = binding.passwordInput.getText().toString();
        String confirmPassword = binding.passwordInput2.getText().toString();

        // 1. Boşluk Kontrolü
        binding.passwordInputLayout.setError(null);
        if (password.isEmpty()) {
            binding.passwordInputLayout.setError(getString(R.string.msg_fill_all_fields));
            binding.passwordInput.requestFocus();
            return;
        }

        if (password.length() < 6) {
            binding.passwordInputLayout.setError(getString(R.string.crux_password_min));
            binding.passwordInput.requestFocus();
            return;
        }

        // 2. Sözleşme Kontrolü
        if (!binding.cbPrivacy.isChecked() || !binding.cbTerms.isChecked()) {
            CruxNotice.makeText(requireContext(), getString(R.string.msg_accept_terms), Toast.LENGTH_LONG).show();
            return;
        }

        // 3. Şifre Tekrar Kontrolü
        if (confirmPassword.isEmpty()) {
            CruxNotice.makeText(requireContext(), getString(R.string.msg_confirm_password), Toast.LENGTH_SHORT).show();
            return;
        }

        if (!password.equals(confirmPassword)) {
            CruxNotice.makeText(requireContext(), getString(R.string.msg_password_mismatch), Toast.LENGTH_SHORT).show();
            return;
        }

        setLoadingState(true);

        // 4. Firebase Kayıt İşlemi
        auth.createUserWithEmailAndPassword(email, password)
                .addOnSuccessListener(authResult -> {
                    if (binding != screen) return;
                    CruxNotice.makeText(requireContext(), getString(R.string.msg_account_created), Toast.LENGTH_SHORT)
                            .show();
                    changeScreen();
                })
                .addOnFailureListener(e -> {
                    if (binding != screen) return;
                    int notice = AuthForm.errorLabel(e, R.string.error_signup_failed);
                    CruxNotice.makeText(requireContext(), notice, Toast.LENGTH_LONG).show();
                    setLoadingState(false);
                });
    }

    private void setupWebLinks() {
        binding.tvPrivacyPolicy.setOnClickListener(v -> CruxWeb.PRIVACY.open(requireContext()));
        binding.tvTerms.setOnClickListener(v -> CruxWeb.TERMS.open(requireContext()));
    }

    private void setLoadingState(boolean isLoading) {
        if (binding == null) return;
        busy = isLoading;
        binding.tvGoToLogin.setEnabled(!isLoading);
        if (isLoading) {
            binding.btnSignUp.setEnabled(false);

            binding.progressBar.setVisibility(android.animation.ValueAnimator.areAnimatorsEnabled()
                    ? View.VISIBLE : View.GONE);
            // Google butonu da kilitlensin
            binding.btnGoogleSignUp.setEnabled(false);
        } else {
            binding.btnSignUp.setEnabled(true);
            binding.btnSignUp.setText(getString(R.string.btn_create_account));
            binding.progressBar.setVisibility(View.GONE);
            binding.btnGoogleSignUp.setEnabled(true);
        }
    }

    private void changeScreen() {
        if (binding != null && getActivity() != null && auth.getCurrentUser() != null) {
            Intent intent = new Intent(getActivity(), HomeActivity.class);
            intent.addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            requireActivity().finish();
        }
    }

    @Override
    public void onDestroyView() {
        if (googleSignInCancellation != null) {
            googleSignInCancellation.cancel();
            googleSignInCancellation = null;
        }
        super.onDestroyView();
        binding = null;
    }
}
