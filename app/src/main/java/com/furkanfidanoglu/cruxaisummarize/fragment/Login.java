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
import com.furkanfidanoglu.cruxaisummarize.databinding.FragmentLoginBinding;
import com.furkanfidanoglu.cruxaisummarize.util.managers.GoogleAuthManager;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.GoogleAuthProvider;

public class Login extends Fragment {

    private FragmentLoginBinding binding;
    private FirebaseAuth auth;
    private CancellationSignal googleSignInCancellation;
    private boolean busy;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
            Bundle savedInstanceState) {
        // XML Bağlantısı
        binding = FragmentLoginBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        busy = false;
        AuthForm.exposeErrors(binding.emailInputLayout);
        AuthForm.exposeErrors(binding.passwordInputLayout);

        auth = FirebaseAuth.getInstance();

        binding.btnGoogleLogin.setOnClickListener(v -> signInWithGoogle());

        // Normal Giriş
        binding.btnLogin.setOnClickListener(v -> loginFunc());
        binding.passwordInput.setOnEditorActionListener((field, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            loginFunc();
            return true;
        });

        // Link: Kayıt Ol Ekranına Git
        binding.tvGoToSignUp.setOnClickListener(v -> {
            Navigation.findNavController(v).navigate(R.id.action_login_to_signUp);
        });

        // Link: Şifremi Unuttum
        binding.tvForgotPassword.setOnClickListener(v -> forgotPasswordFunc());
    }

    private void signInWithGoogle() {
        if (binding == null || busy) return;
        final FragmentLoginBinding screen = binding;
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

    private void firebaseAuthWithGoogle(String idToken) {
        final FragmentLoginBinding screen = binding;
        AuthCredential credential = GoogleAuthProvider.getCredential(idToken, null);

        auth.signInWithCredential(credential)
                .addOnSuccessListener(authResult -> {

                                        boolean isNewUser = authResult.getAdditionalUserInfo() != null
                            && authResult.getAdditionalUserInfo().isNewUser();

                    if (isNewUser) {
                        // A first-time user must accept the registration terms first.
                        if (auth.getCurrentUser() == null || auth.getCurrentUser() != authResult.getUser()) {
                            setLoadingState(false);
                        } else {
                            authResult.getUser().delete().addOnCompleteListener(task -> {
                                if (auth.getCurrentUser() == null || auth.getCurrentUser() == authResult.getUser())
                                    handleNewGoogleUser();
                            });
                        }
                    } else if (binding == screen) {
                        changeScreen();
                    }
                })
                .addOnFailureListener(e -> {
                    if (binding != screen || screen == null) return;
                    setLoadingState(false);
                    CruxNotice.makeText(requireContext(), AuthForm.errorLabel(e, R.string.google_error),
                            Toast.LENGTH_LONG).show();
                });
    }

    private void handleNewGoogleUser() {
        auth.signOut();
        if (!isAdded() || binding == null) return;
        GoogleAuthManager.clearCredentialState(requireContext(), () -> {});
        setLoadingState(false);
        CruxNotice.makeText(requireContext(), R.string.error_login_new_user, Toast.LENGTH_LONG).show();
        Navigation.findNavController(requireView()).navigate(R.id.action_login_to_signUp);
    }


    private void loginFunc() {
        if (binding == null || busy) return;
        final FragmentLoginBinding screen = binding;
        String email = AuthForm.email(binding.emailInput.getText());
        binding.emailInputLayout.setError(null);
        if (!AuthForm.validEmail(email)) {
            binding.emailInputLayout.setError(getString(R.string.crux_invalid_email));
            binding.emailInput.requestFocus();
            return;
        }
        String password = binding.passwordInput.getText().toString();

        binding.passwordInputLayout.setError(null);
        if (password.isEmpty()) {
            binding.passwordInputLayout.setError(getString(R.string.msg_fill_all_fields));
            binding.passwordInput.requestFocus();
            return;
        }

        setLoadingState(true);

        auth.signInWithEmailAndPassword(email, password)
                .addOnSuccessListener(authResult -> {
                    if (binding == screen) changeScreen();
                })
                .addOnFailureListener(e -> {
                    if (binding != screen) return;
                    setLoadingState(false);
                    CruxNotice.makeText(requireContext(), AuthForm.errorLabel(e, R.string.error_login_failed),
                            Toast.LENGTH_LONG).show();
                });
    }

    private void forgotPasswordFunc() {
        if (binding == null || busy) return;
        final FragmentLoginBinding screen = binding;
        String email = AuthForm.email(screen.emailInput.getText());
        if (!AuthForm.validEmail(email)) {
            screen.emailInputLayout.setError(getString(R.string.crux_invalid_email));
            screen.emailInput.requestFocus();
            return;
        }
        screen.emailInputLayout.setError(null);
        setLoadingState(true);
        auth.sendPasswordResetEmail(email).addOnCompleteListener(result -> {
            if (binding != screen) return;
            setLoadingState(false);
            int notice = result.getException() instanceof com.google.firebase.FirebaseNetworkException
                    ? R.string.crux_auth_network : R.string.crux_reset_generic;
            CruxNotice.makeText(requireContext(), notice, Toast.LENGTH_LONG).show();
        });
    }

    private void setLoadingState(boolean isLoading) {
        if (binding == null) return;
        busy = isLoading;
        binding.tvForgotPassword.setEnabled(!isLoading);
        binding.tvGoToSignUp.setEnabled(!isLoading);
        if (isLoading) {
            binding.btnLogin.setEnabled(false);

            binding.progressBar.setVisibility(android.animation.ValueAnimator.areAnimatorsEnabled()
                    ? View.VISIBLE : View.GONE);
            binding.btnGoogleLogin.setEnabled(false); // Google'ı da kilitle
        } else {
            binding.btnLogin.setEnabled(true);
            binding.btnLogin.setText(getString(R.string.btn_login));
            binding.progressBar.setVisibility(View.GONE);
            binding.btnGoogleLogin.setEnabled(true);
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
