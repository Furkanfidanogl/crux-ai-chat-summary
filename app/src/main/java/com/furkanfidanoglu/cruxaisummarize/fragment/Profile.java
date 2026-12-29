package com.furkanfidanoglu.cruxaisummarize.fragment;

import com.furkanfidanoglu.cruxaisummarize.MyApp;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.furkanfidanoglu.cruxaisummarize.BuildConfig;
import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.databinding.FragmentProfileBinding;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AuthForm;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.SummaryPreferences;
import com.furkanfidanoglu.cruxaisummarize.util.managers.ProfilePhoto;
import com.furkanfidanoglu.cruxaisummarize.util.managers.GoogleAuthManager;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.EmailAuthProvider;
import com.google.firebase.auth.GoogleAuthProvider;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class Profile extends Fragment {
    private FirebaseAuth auth;
    private boolean deleting;
    private android.os.CancellationSignal googleReauthentication;
    private androidx.appcompat.app.AlertDialog confirmation;
    private FragmentProfileBinding binding;
    private SharedPreferences prefs;
    private String photoPickerUid;
    private boolean photoBusy;
    private boolean hasPhoto;
    private int photoRevision;
    private static final int[] THEMES = {R.string.crux_theme_system, R.string.crux_theme_light, R.string.crux_theme_dark};
    private final androidx.activity.result.ActivityResultLauncher<PickVisualMediaRequest> photoPicker =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), this::onPhotoPicked);

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = FragmentProfileBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        auth = FirebaseAuth.getInstance();

        prefs = requireContext().getSharedPreferences("UserStats", Context.MODE_PRIVATE);

        com.google.firebase.auth.FirebaseUser user = auth.getCurrentUser();
        String email = user == null ? null : user.getEmail();
        binding.emailText.setText(email == null ? getString(R.string.crux_value_unavailable) : email);
        binding.btnChangeEmail.setClickable(false);
        binding.btnChangeEmail.setFocusable(false);

        binding.btnHelpSupport.setOnClickListener(v -> {
            CruxSheet sheet = sheet(R.string.crux_help_feedback, R.string.crux_open_support);
            var mark = new android.widget.ImageView(requireContext());
            mark.setImageResource(R.drawable.logo);
            mark.setAdjustViewBounds(true);
            mark.setScaleX(1.8f);
            mark.setScaleY(1.8f);
            mark.setMaxHeight(Math.round(76 * getResources().getDisplayMetrics().density));
            sheet.add(mark, 12);
            var intro = sheet.text(R.string.crux_support_intro, 16, false);
            intro.setGravity(android.view.Gravity.CENTER);
            sheet.add(intro, 8);
            var version = sheet.text(R.string.crux_help_feedback, 13, false);
            version.setText(getString(R.string.crux_app_version, BuildConfig.VERSION_NAME));
            version.setGravity(android.view.Gravity.CENTER);
            sheet.add(version, 10);
            sheet.present(this::openSupport);
        });
        binding.btnLogout.setOnClickListener(this::btnLogout);
        binding.btnChangePassword.setOnClickListener(this::btnChangePassword);
        binding.btnDeleteAccount.setOnClickListener(this::btnDeleteAccount);
        setDeleting(deleting);

        photoPickerUid = savedInstanceState == null ? null : savedInstanceState.getString("photoPickerUid");
        binding.cardProfileImage.setOnClickListener(v -> showPhotoOptions());
        binding.photoAction.setOnClickListener(v -> showPhotoOptions());
        binding.photoStatus.setOnClickListener(v -> {
            if (!photoBusy) loadPhoto();
        });
        binding.appearanceValue.setText(THEMES[Appearance.choice(requireContext())]);
        binding.appearanceAction.setOnClickListener(v -> showAppearance());
        binding.memoryAction.setEnabled(user != null || localPreview());
        binding.memoryAction.setOnClickListener(v -> showMemory());
        binding.summaryPreferences.setEnabled(user != null || localPreview());
        binding.summaryPreferences.setOnClickListener(v -> showSummaryPreferences());
        FirebaseUser owner = auth.getCurrentUser();
        sessionPhoto = new androidx.lifecycle.ViewModelProvider(requireActivity()).get(SessionPhoto.class);
        if (sessionPhoto.owner != owner) sessionPhoto.reset(owner);
        com.google.android.gms.tasks.Task<?> pending = ProfilePhoto.pendingWrite(owner);
        if (pending == null) {
            loadPhoto();
        } else {
            FragmentProfileBinding screen = binding;
            setPhotoBusy(true);
            pending.addOnCompleteListener(result -> {
                if (binding != screen || owner != auth.getCurrentUser()) return;
                setPhotoBusy(false);
                if (!result.isSuccessful()) showPhotoStatus(R.string.crux_photo_save_failed);
                else loadPhoto();
            });
        }
    }

    private CruxSheet currentSheet;
    private CruxSheet memoryDialog;
    // Activity scope keeps the test avatar across navigation without writing account data.
    public static final class SessionPhoto extends androidx.lifecycle.ViewModel {
        private byte[] jpeg;
        private FirebaseUser owner;

        private void reset(FirebaseUser next) {
            jpeg = null;
            owner = next;
        }
    }

    private SessionPhoto sessionPhoto;

    private void displaySessionPhoto(byte[] jpeg) {
        sessionPhoto.jpeg = jpeg;
        renderPhoto(jpeg);
    }

    private String demoNote = "";
    private SummaryPreferences demoSummary = new SummaryPreferences(1, 0);

    private boolean localPreview() {
        return MyApp.isLocalDemo() && auth.getCurrentUser() == null;
    }

    private CruxSheet sheet(int title, int action) {
        if (currentSheet != null) currentSheet.dismiss();
        CruxSheet panel = new CruxSheet(requireContext(), title, action);
        currentSheet = panel;
        panel.setOnDismissListener(d -> { if (currentSheet == panel) currentSheet = null; });
        return panel;
    }

    private void showAppearance() {
        int[] selected = {Appearance.choice(requireContext())};
        CruxSheet sheet = sheet(R.string.crux_appearance, R.string.crux_memory_save);
        sheet.choices(THEMES, selected, 0, true);
        sheet.present(() -> {
            if (binding == null) return;
            binding.appearanceValue.setText(THEMES[selected[0]]);
            Appearance.set(requireContext(), selected[0]);
        });
    }

    private void showMemory() {
        FirebaseUser owner = auth.getCurrentUser();
        if ((owner == null && !localPreview()) || deleting || memoryDialog != null) return;
        var editor = getLayoutInflater().inflate(R.layout.dialog_memory, null);
        var field = (com.google.android.material.textfield.TextInputLayout) editor.findViewById(R.id.memoryField);
        android.widget.EditText input = editor.findViewById(R.id.memoryNote);
        var dialog = sheet(R.string.crux_memory, R.string.crux_memory_save);
        dialog.add(editor, 8);
        memoryDialog = dialog;
        dialog.setOnDismissListener(d -> {
            input.setText("");
            if (memoryDialog == dialog) memoryDialog = null;
            if (currentSheet == dialog) currentSheet = null;
        });
        var save = dialog.action;
        if (owner == null) {
            editor.findViewById(R.id.memoryProgress).setVisibility(View.GONE);
            editor.<android.widget.TextView>findViewById(R.id.memoryInfo).setText(R.string.crux_demo_memory);
            input.setText(demoNote);
            dialog.present(() -> {});
            save.setOnClickListener(v -> {
                if (localPreview()) demoNote = input.getText().toString().trim();
                dialog.dismiss();
            });
            return;
        }
        var document = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                .collection("users").document(owner.getUid()).collection("private").document("context");
        dialog.present(() -> {});
        // Keep unsaved input through a failed read. Never overwrite an unseen note.
        boolean[] loaded = {false};
        Runnable reload = () -> {
            save.setEnabled(false);
            save.setAlpha(0.5f);
            field.setError(null);
            editor.findViewById(R.id.memoryProgress).setVisibility(View.VISIBLE);
            document.get(com.google.firebase.firestore.Source.SERVER).addOnCompleteListener(read -> {
                if (memoryDialog != dialog || owner != auth.getCurrentUser()) return;
                editor.findViewById(R.id.memoryProgress).setVisibility(View.GONE);
                save.setAlpha(1f);
                save.setEnabled(true);
                if (!read.isSuccessful()) {
                    field.setError(getString(R.string.crux_memory_load_error));
                    save.setText(R.string.crux_chat_retry);
                    return;
                }
                Object value = read.getResult().get("note");
                String stored = value instanceof String ? (String) value : null;
                if (input.length() == 0) input.setText(stored);
                else if (stored != null && !stored.contentEquals(input.getText())) {
                    var original = editor.<android.widget.TextView>findViewById(R.id.existingNote);
                    original.setText(getString(R.string.crux_existing_note, stored));
                    original.setVisibility(View.VISIBLE);
                }
                loaded[0] = true;
                save.setText(R.string.crux_memory_save);
            });
        };
        reload.run();
        save.setOnClickListener(v -> {
            if (memoryDialog != dialog || owner != auth.getCurrentUser()) return;
            if (!loaded[0]) {
                reload.run();
                return;
            }
            String note = input.getText().toString().trim();
            input.setEnabled(false);
            save.setEnabled(false);
            save.setText(R.string.crux_memory_saving);
            field.setError(null);
            var write = note.isEmpty() ? document.delete()
                    : document.set(java.util.Collections.singletonMap("note", note));
            write.addOnCompleteListener(result -> {
                if (memoryDialog != dialog || owner != auth.getCurrentUser()) return;
                if (result.isSuccessful()) {
                    dialog.dismiss();
                    CruxNotice.makeText(requireContext(), R.string.crux_memory_saved, Toast.LENGTH_SHORT).show();
                } else {
                    input.setEnabled(true);
                    save.setEnabled(true);
                    save.setText(R.string.crux_memory_save);
                    field.setError(getString(R.string.crux_memory_save_error));
                }
            });
        });
    }

    private void showSummaryPreferences() {
        FirebaseUser owner = auth.getCurrentUser();
        if (owner == null && !localPreview()) return;
        SummaryPreferences saved = owner == null ? demoSummary
                : SummaryPreferences.read(requireContext(), owner.getUid());
        int[] selected = {saved.length, saved.format};
        CruxSheet dialog = sheet(R.string.crux_summary_preferences, R.string.crux_memory_save);
        dialog.add(dialog.text(R.string.crux_summary_length, 15, true), 22);
        dialog.choices(new int[]{R.string.crux_summary_short, R.string.crux_summary_balanced,
                R.string.crux_summary_detailed}, selected, 0, false);
        dialog.add(dialog.text(R.string.crux_summary_format, 15, true), 20);
        dialog.choices(new int[]{R.string.crux_summary_paragraph, R.string.crux_summary_bullets},
                selected, 1, false);
        dialog.present(() -> {
            if (binding == null || owner != auth.getCurrentUser()) return;
            var result = new SummaryPreferences(selected[0], selected[1]);
            if (owner == null) demoSummary = result;
            else result.save(requireContext(), owner.getUid());
        });
    }

    private void loadPhoto() {
        FirebaseUser owner = auth.getCurrentUser();
        FragmentProfileBinding screen = binding;
        if (localPreview()) {
            displaySessionPhoto(sessionPhoto.jpeg);
            return;
        }
        if (owner == null) {
            screen.photoAction.setEnabled(false);
            screen.cardProfileImage.setEnabled(false);
            return;
        }
        screen.photoStatus.setVisibility(View.GONE);
        int request = ++photoRevision;
        ProfilePhoto.load(owner).addOnCompleteListener(result -> {
            if (binding != screen || auth.getCurrentUser() != owner || photoRevision != request) return;
            if (result.isSuccessful()) renderPhoto(result.getResult());
            else showPhotoStatus(R.string.crux_photo_load_failed);
        });
    }

    private void showPhotoOptions() {
        FirebaseUser owner = auth.getCurrentUser();
        if ((owner == null && !localPreview()) || photoBusy || deleting) return;
        if (!hasPhoto) {
            choosePhoto(owner);
            return;
        }
        var dialog = sheet(R.string.crux_profile_photo, R.string.crux_photo_choose);
        var preview = new com.google.android.material.imageview.ShapeableImageView(requireContext());
        int size = Math.round(108 * getResources().getDisplayMetrics().density);
        preview.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        preview.setShapeAppearanceModel(preview.getShapeAppearanceModel().toBuilder().setAllCornerSizes(size / 2f).build());
        var current = binding.imgProfile.getDrawable();
        if (current != null && current.getConstantState() != null)
            preview.setImageDrawable(current.getConstantState().newDrawable(getResources()).mutate());
        var frame = new android.widget.FrameLayout(requireContext());
        frame.addView(preview, new android.widget.FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER));
        dialog.add(frame, 18);
        var remove = dialog.text(R.string.crux_photo_remove, 16, true);
        remove.setGravity(android.view.Gravity.CENTER);
        remove.setMinHeight(Math.round(52 * getResources().getDisplayMetrics().density));
        remove.setTextColor(requireContext().getColor(R.color.crux_danger));
        remove.setBackgroundResource(R.drawable.crux_quiet_background);
        remove.setOnClickListener(v -> {
            dialog.dismiss();
            if (owner != auth.getCurrentUser() || binding == null) return;
            if (localPreview()) displaySessionPhoto(null);
            else if (owner != null) removePhoto(owner);
        });
        dialog.present(() -> {
            if (owner == auth.getCurrentUser() && binding != null) choosePhoto(owner);
        });
        dialog.add(remove, 8);
    }

    private void choosePhoto(FirebaseUser owner) {
        photoPickerUid = owner == null ? "" : owner.getUid();
        try {
            photoPicker.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
        } catch (android.content.ActivityNotFoundException unavailable) {
            photoPickerUid = null;
            showPhotoStatus(R.string.crux_photo_save_failed);
        }
    }

    private void onPhotoPicked(Uri image) {
        FirebaseUser owner = auth == null ? null : auth.getCurrentUser();
        String pickerUid = photoPickerUid;
        photoPickerUid = null;
        if (image == null || binding == null) return;
        if (owner != null && !owner.getUid().equals(pickerUid)) return;
        if (owner == null && !"".equals(pickerUid)) return;
        if (localPreview()) {
            var screen = binding;
            var app = requireContext().getApplicationContext();
            setPhotoBusy(true);
            com.google.android.gms.tasks.Tasks.call(java.util.concurrent.ForkJoinPool.commonPool(),
                    () -> com.furkanfidanoglu.cruxaisummarize.util.helpers.ImageUtil.processProfileImage(app, image))
                    .addOnCompleteListener(task -> {
                        if (binding != screen || owner != auth.getCurrentUser() || !localPreview()) return;
                        setPhotoBusy(false);
                        if (task.isSuccessful() && task.getResult() != null) displaySessionPhoto(task.getResult());
                        else showPhotoStatus(R.string.crux_photo_save_failed);
                    });
            return;
        }
        if (owner != null) saveProfilePhoto(owner, image);
    }

    private void saveProfilePhoto(FirebaseUser owner, Uri image) {
        FragmentProfileBinding screen = binding;
        setPhotoBusy(true);
        photoRevision++;
        ProfilePhoto.save(requireContext(), owner, image).addOnCompleteListener(result -> {
            if (binding != screen || owner != auth.getCurrentUser()) return;
            setPhotoBusy(false);
            if (result.isSuccessful()) renderPhoto(result.getResult());
            else showPhotoStatus(R.string.crux_photo_save_failed);
        });
    }

    private void removePhoto(FirebaseUser owner) {
        FragmentProfileBinding screen = binding;
        setPhotoBusy(true);
        photoRevision++;
        ProfilePhoto.remove(owner).addOnCompleteListener(result -> {
            if (binding != screen || owner != auth.getCurrentUser()) return;
            setPhotoBusy(false);
            if (result.isSuccessful()) renderPhoto(null);
            else showPhotoStatus(R.string.crux_photo_save_failed);
        });
    }

    private void renderPhoto(byte[] jpeg) {
        hasPhoto = jpeg != null;
        binding.photoAction.setText(hasPhoto ? R.string.crux_photo_choose : R.string.crux_pick_avatar);
        binding.imgProfile.setImageTintList(hasPhoto ? null : android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(requireContext(), R.color.crux_accent)));
        int padding = hasPhoto ? 0 : Math.round(25 * getResources().getDisplayMetrics().density);
        binding.imgProfile.setPadding(padding, padding, padding, padding);
        if (hasPhoto) {
            com.bumptech.glide.Glide.with(this).load(jpeg)
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.NONE)
                    .skipMemoryCache(true).circleCrop()
                    .error(R.drawable.crux_icon_profile).into(binding.imgProfile);
        } else {
            com.bumptech.glide.Glide.with(this).clear(binding.imgProfile);
            binding.imgProfile.setImageResource(R.drawable.crux_icon_profile);
        }
    }

    private void setPhotoBusy(boolean busy) {
        photoBusy = busy;
        binding.cardProfileImage.setEnabled(!busy && !deleting);
        binding.photoAction.setEnabled(!busy && !deleting);
        binding.btnDeleteAccount.setEnabled(!busy && !deleting);
        binding.photoAction.setText(busy ? R.string.crux_photo_saving : R.string.crux_profile_photo);
        binding.photoProgress.setVisibility(busy && android.animation.ValueAnimator.areAnimatorsEnabled()
                ? View.VISIBLE : View.GONE);
        binding.photoStatus.setVisibility(View.GONE);
    }

    private void showPhotoStatus(int label) {
        binding.photoStatus.setText(label);
        binding.photoStatus.setVisibility(View.VISIBLE);
    }

    @Override public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("photoPickerUid", photoPickerUid);
    }

    private void openSupport() {
        CruxWeb.SUPPORT.open(requireContext());
    }

    public void btnLogout(View view) {
        finishSession(requireContext().getApplicationContext(), false);
    }

    private void finishSession(Context context, boolean deleted) {
        FirebaseUser owner = auth.getCurrentUser();
        if (deleted && owner != null) SummaryPreferences.clear(context, owner.getUid());
        sessionPhoto.reset(null);
        prefs.edit().clear().apply();
        SessionManager session = SessionManager.getInstance();
        session.clearSession();
        auth.signOut();
        com.bumptech.glide.Glide.get(context).clearMemory();
        Context app = context.getApplicationContext();
        app.getSharedPreferences("CameraPrefs", Context.MODE_PRIVATE).edit().clear().apply();
        java.io.File directory = new java.io.File(app.getCacheDir(), "chat-attachments");
        java.io.File[] staged = directory.listFiles();
        new Thread(() -> {
            if (staged != null) for (java.io.File item : staged) {
                com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.deleteOwned(app, item);
            }
            com.bumptech.glide.Glide.get(app).clearDiskCache();
        }, "crux-signout").start();
        GoogleAuthManager.clearCredentialState(context, () -> {});
        Intent intent = new Intent(context, com.furkanfidanoglu.cruxaisummarize.view.MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        intent.putExtra("sessionNotice", deleted ? "deleted" : "logout");
        if (isAdded()) requireActivity().finish();
        context.startActivity(intent);
    }

    public void btnChangePassword(View view) {
        com.google.firebase.auth.FirebaseUser owner = auth.getCurrentUser();
        if (owner == null || owner.getEmail() == null || !view.isEnabled()) return;
        boolean passwordAccount = owner.getProviderData().stream()
                .anyMatch(provider -> "password".equals(provider.getProviderId()));
        if (!passwordAccount) {
            CruxNotice.makeText(requireContext(), R.string.crux_provider_password, Toast.LENGTH_LONG).show();
            return;
        }
        View screen = binding.getRoot();
        view.setEnabled(false);
        auth.sendPasswordResetEmail(owner.getEmail()).addOnCompleteListener(result -> {
            if (binding == null || binding.getRoot() != screen || owner != auth.getCurrentUser()) return;
            view.setEnabled(true);
            int notice = result.getException() instanceof com.google.firebase.FirebaseNetworkException
                    ? R.string.crux_auth_network : R.string.crux_reset_generic;
            CruxNotice.makeText(requireContext(), notice, Toast.LENGTH_LONG).show();
        });
    }

    public void btnDeleteAccount(View view) {
        FirebaseUser owner = auth.getCurrentUser();
        if (owner == null || deleting || photoBusy) return;
        boolean password = owner.getProviderData().stream()
                .anyMatch(p -> EmailAuthProvider.PROVIDER_ID.equals(p.getProviderId()));
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.action_delete_account)
                .setMessage(R.string.privacy_confirm)
                .setNegativeButton(R.string.action_cancel, null);
        android.widget.EditText field = new android.widget.EditText(requireContext());
        if (password) {
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            field.setId(android.R.id.edit);
            field.setSaveEnabled(false);
            field.setHint(R.string.hint_password);
            float density = getResources().getDisplayMetrics().density;
            field.setSingleLine(true);
            field.setMinHeight(Math.round(48 * density));
            field.setGravity(android.view.Gravity.CENTER);
            android.widget.FrameLayout holder = new android.widget.FrameLayout(requireContext());
            int inset = Math.round(32 * density);
            holder.setPadding(inset, 0, inset, 0);
            field.setMaxWidth(Math.round(288 * density));
            field.setMinWidth(Math.round(288 * density));
            holder.addView(field, new android.widget.FrameLayout.LayoutParams(
                    -2, -2, android.view.Gravity.CENTER));
            dialog.setView(holder);
        }
        confirmation = dialog.setPositiveButton(R.string.action_delete_forever, (d, w) -> {
            if (binding == null || deleting || owner != auth.getCurrentUser()) return;
            setDeleting(true);
            if (password) {
                String value = field.getText().toString();
                field.getText().clear();
                if (value.isEmpty() || owner.getEmail() == null) {
                    deletionError(R.string.error_reauth_needed);
                    return;
                }
                verify(owner, EmailAuthProvider.getCredential(owner.getEmail(), value));
            } else {
                FragmentProfileBinding screen = binding;
                googleReauthentication = GoogleAuthManager.signIn(requireActivity(), new GoogleAuthManager.SignInCallback() {
                    public void onIdToken(@NonNull String token) {
                        if (binding != screen || owner != auth.getCurrentUser()) return;
                        googleReauthentication = null;
                        verify(owner, GoogleAuthProvider.getCredential(token, null));
                    }
                    public void onCancelled() {
                        if (binding != screen || owner != auth.getCurrentUser()) return;
                        googleReauthentication = null;
                        setDeleting(false);
                    }
                    public void onError(@NonNull Exception error) {
                        if (binding != screen || owner != auth.getCurrentUser()) return;
                        googleReauthentication = null;
                        deletionError(AuthForm.errorLabel(error, R.string.error_reauth_needed));
                    }
                });
            }
        }).show();
        android.widget.Button delete = confirmation.getButton(
                android.content.DialogInterface.BUTTON_POSITIVE);
        delete.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.crux_danger));
        androidx.core.view.ViewCompat.setBackgroundTintList(delete, androidx.core.content.ContextCompat.getColorStateList(
                requireContext(), R.color.crux_danger_soft));
        focusDismissAction(confirmation);
    }

    private static void focusDismissAction(androidx.appcompat.app.AlertDialog dialog) {
        android.widget.Button cancel = dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
        cancel.setFocusableInTouchMode(true);
        cancel.requestFocus();
    }

    private void setDeleting(boolean busy) {
        deleting = busy;
        if (binding == null) return;
        binding.btnDeleteAccount.setEnabled(!busy && !photoBusy);
        binding.btnLogout.setEnabled(!busy);
        binding.cardProfileImage.setEnabled(!busy && !photoBusy && (auth.getCurrentUser() != null || localPreview()));
        binding.photoAction.setEnabled(!busy && !photoBusy && (auth.getCurrentUser() != null || localPreview()));
        binding.btnDeleteAccount.setText(busy ? R.string.privacy_busy : R.string.action_delete_account);
    }

    private void deletionError(int label) {
        setDeleting(false);
        if (binding != null) CruxNotice.makeText(requireContext(), label, Toast.LENGTH_LONG).show();
    }

    private void verify(FirebaseUser owner, com.google.firebase.auth.AuthCredential credential) {
        if (binding == null || owner != auth.getCurrentUser()) { setDeleting(false); return; }
        owner.reauthenticate(credential).onSuccessTask(unused -> owner.getIdToken(true))
                .addOnFailureListener(error -> deletionError(R.string.error_reauth_needed))
                .addOnSuccessListener(token -> {
                    if (binding == null || owner != auth.getCurrentUser()) { setDeleting(false); return; }
                    Context appContext = requireContext().getApplicationContext();
                    FirebaseFunctions.getInstance().getHttpsCallable("deleteCruxAccount")
                            .withTimeout(310, java.util.concurrent.TimeUnit.SECONDS)
                            .call(java.util.Collections.singletonMap("confirm", owner.getUid()))
                            .addOnCompleteListener(result -> {
                                Object data = result.isSuccessful() ? result.getResult().getData() : null;
                                if (!(data instanceof java.util.Map)
                                        || !Boolean.TRUE.equals(((java.util.Map<?, ?>) data).get("complete"))) {
                                    deletionError(R.string.privacy_pending);
                                    return;
                                }
                                setDeleting(false);
                                if (owner != auth.getCurrentUser()) return;
                                finishSession(appContext, true);
                            });
                });
    }

    @Override
    public void onDestroyView() {
        if (currentSheet != null) currentSheet.dismiss();
        currentSheet = null;
        memoryDialog = null;
        if (confirmation != null) confirmation.dismiss();
        confirmation = null;
        com.bumptech.glide.Glide.with(this).clear(binding.imgProfile);
        photoRevision++;
        photoBusy = false;
        hasPhoto = false;
        binding = null;
        if (googleReauthentication != null) {
            googleReauthentication.cancel();
            googleReauthentication = null;
            deleting = false;
        }
        super.onDestroyView();
    }
}
