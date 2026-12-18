package com.furkanfidanoglu.cruxaisummarize.fragment;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice;

enum CruxWeb {
    PRIVACY("privacy"), TERMS("terms"), SUPPORT("support");

    private final String path;

    CruxWeb(String path) { this.path = path; }

    String url(String language) {
        return "https://cruxai.netlify.app/" + ("tr".equals(language) ? "tr" : "en") + "/" + path + "/";
    }

    void open(Context context) {
        String language = context.getResources().getConfiguration().getLocales().get(0).getLanguage();
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url(language))));
        } catch (ActivityNotFoundException unavailable) {
            CruxNotice.makeText(context, R.string.crux_link_unavailable, Toast.LENGTH_SHORT).show();
        }
    }
}
