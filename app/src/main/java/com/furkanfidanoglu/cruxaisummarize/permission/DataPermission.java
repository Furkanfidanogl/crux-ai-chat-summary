package com.furkanfidanoglu.cruxaisummarize.permission;

import android.net.Uri;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.Fragment;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.ContentUriUtil;

/** Selects CSV/Excel data without materializing the complete file on the main thread. */
public final class DataPermission {
    public interface DataCallback {
        void onDataSelected(Uri uri, String fileName, long fileSize);
    }

    private final Fragment fragment;
    private final DataCallback callback;
    private final ActivityResultLauncher<String[]> dataPickerLauncher;

    public DataPermission(Fragment fragment, DataCallback callback) {
        this.fragment = fragment;
        this.callback = callback;
        dataPickerLauncher = fragment.registerForActivityResult(
                new ActivityResultContracts.OpenMultipleDocuments(),
                files -> files.forEach(this::handleSelection));
    }

    public void checkPermissionsAndOpenPicker() {
        dataPickerLauncher.launch(new String[]{
                "text/csv",
                "text/comma-separated-values",
                "text/plain",
                "application/vnd.ms-excel",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        });
    }

    private void handleSelection(Uri uri) {
        if (uri == null || !fragment.isAdded()) return;

        // Provider size is advisory only. A wrong high value must not reject a valid file, and a
        // wrong low value must not let an oversized stream through. The staged copy enforces the
        // real byte ceiling and reports a localized error when it is exceeded.
        ContentUriUtil.Metadata metadata = ContentUriUtil.getMetadata(fragment.requireContext(), uri);
        if (callback != null) {
            callback.onDataSelected(uri, metadata.displayName, metadata.size);
        }
    }
}
