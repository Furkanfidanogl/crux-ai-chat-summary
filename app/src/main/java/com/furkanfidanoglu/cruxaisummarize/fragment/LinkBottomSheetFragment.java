package com.furkanfidanoglu.cruxaisummarize.fragment;

import android.os.Bundle;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.WebScraper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.databinding.BottomSheetLinkBinding;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

public class LinkBottomSheetFragment extends BottomSheetDialogFragment {

    private BottomSheetLinkBinding binding;
    private OnLinkSelectedListener listener;

    public interface OnLinkSelectedListener {
        void onLinkSummarize(String url);
    }

    public void setListener(OnLinkSelectedListener listener) {
        this.listener = listener;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = BottomSheetLinkBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getDialog() != null && getDialog().getWindow() != null) {
            getDialog().getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        binding.linkPreview.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        binding.etLinkInput.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable value) {
                try {
                    binding.linkPreview.setText(WebScraper.origin(WebScraper.normalize(value.toString())));
                } catch (IllegalArgumentException invalid) { binding.linkPreview.setText(""); }
            }
        });
        binding.btnSummarizeLink.setOnClickListener(v -> {
            try {
                okhttp3.HttpUrl link = WebScraper.normalize(binding.etLinkInput.getText().toString());
                for (String site : new String[]{"youtube.com","youtu.be","instagram.com","tiktok.com",
                        "twitter.com","x.com","facebook.com","spotify.com","netflix.com","linkedin.com"}) {
                    if (link.host().equals(site) || link.host().endsWith("." + site)) {
                        binding.etLinkInput.setError(getString(R.string.msg_unsupported_link));
                        return;
                    }
                }
                if (listener != null) listener.onLinkSummarize(link.toString());
                dismiss();
            } catch (IllegalArgumentException invalid) {
                binding.etLinkInput.setError(getString(R.string.error_invalid_website));
            }
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getDialog() == null) return;
        View sheet = getDialog().findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null) {
            com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet).setState(
                    com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
        listener = null;
    }
}