package com.furkanfidanoglu.cruxaisummarize.permission;

import android.net.Uri;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.Fragment;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.ContentUriUtil;

/** Selects documents by URI and defers all I/O to the consumer's background executor. */
public final class DocPermission {
    public interface DocCallback {
        void onDocSelected(Uri uri, String fileName, long fileSize);
    }

    private final Fragment fragment;
    private final DocCallback callback;
    private final ActivityResultLauncher<String[]> docPickerLauncher;

    public DocPermission(Fragment fragment, DocCallback callback) {
        this.fragment = fragment;
        this.callback = callback;
        docPickerLauncher = fragment.registerForActivityResult(
                new ActivityResultContracts.OpenMultipleDocuments(),
                files -> files.forEach(this::handleSelection));
    }

    public void checkPermissionsAndOpenPicker() {
        docPickerLauncher.launch(new String[]{
                "application/pdf",
                "text/plain",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        });
    }

    private void handleSelection(Uri uri) {
        if (uri == null || !fragment.isAdded()) return;

        // Provider size is advisory only. A wrong high value must not reject a valid file, and a
        // wrong low value must not let an oversized stream through. The staged copy enforces the
        // real byte ceiling and reports a localized error when it is exceeded.
        ContentUriUtil.Metadata metadata = ContentUriUtil.getMetadata(fragment.requireContext(), uri);
        if (callback != null) {
            callback.onDocSelected(uri, metadata.displayName, metadata.size);
        }
    }
}
