package com.furkanfidanoglu.cruxaisummarize.permission;

import android.net.Uri;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.Fragment;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.ContentUriUtil;

/** Selects audio by URI so large files are never duplicated in application memory. */
public final class AudioPermission {
    public interface AudioCallback {
        void onAudioSelected(Uri uri, String fileName, long fileSize);
    }

    private final Fragment fragment;
    private final AudioCallback callback;
    private final ActivityResultLauncher<String[]> audioPickerLauncher;

    public AudioPermission(Fragment fragment, AudioCallback callback) {
        this.fragment = fragment;
        this.callback = callback;
        audioPickerLauncher = fragment.registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                this::handleSelection);
    }

    public void checkPermissionsAndOpenPicker() {
        // Only the MIME types the parser and Storage rules accept are offered. The dialog shown
        // before this picker lists the same formats in the user's language.
        audioPickerLauncher.launch(new String[]{
                "audio/mpeg", "audio/mp3", "audio/wav", "audio/x-wav", "audio/wave",
                "audio/vnd.wave", "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac",
                "audio/aac-adts", "audio/aacp", "audio/x-aac", "audio/flac", "audio/x-flac", "audio/ogg",
                "application/ogg"
        });
    }

    private void handleSelection(Uri uri) {
        if (uri == null || !fragment.isAdded()) return;

        // Provider size is advisory only. A wrong high value must not reject a valid file, and a
        // wrong low value must not let an oversized stream through. The staged copy enforces the
        // real byte ceiling and reports a localized error when it is exceeded.
        ContentUriUtil.Metadata metadata = ContentUriUtil.getMetadata(fragment.requireContext(), uri);
        if (callback != null) {
            callback.onAudioSelected(uri, metadata.displayName, metadata.size);
        }
    }
}
