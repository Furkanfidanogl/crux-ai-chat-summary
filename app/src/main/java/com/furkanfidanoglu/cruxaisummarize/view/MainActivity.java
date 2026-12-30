package com.furkanfidanoglu.cruxaisummarize.view;

import android.os.Bundle;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.databinding.ActivityMainBinding;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.BaseActivity;

public class MainActivity extends BaseActivity {
    private ActivityMainBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        SplashActivity.revealWordmark(this, R.id.cruxWordmark, savedInstanceState);

        String notice = getIntent().getStringExtra("sessionNotice");
        getIntent().removeExtra("sessionNotice");
        if (savedInstanceState == null && notice != null) {
            binding.getRoot().post(() -> com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice
                    .makeText(this, "deleted".equals(notice) ? R.string.msg_account_deleted : R.string.msg_logged_out,
                            android.widget.Toast.LENGTH_SHORT).show());
        }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
    }
}