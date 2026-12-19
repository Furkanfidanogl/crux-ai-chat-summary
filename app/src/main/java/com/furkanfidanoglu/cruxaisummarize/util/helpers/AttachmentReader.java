package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaPlayer;
import android.os.ParcelFileDescriptor;
import android.view.*;
import android.widget.*;
import androidx.lifecycle.*;
import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.storage.FirebaseStorage;
import java.io.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** Local previews never upload a file. Remote reads use an authenticated, scoped Storage path. */
public final class AttachmentReader {
    private final Dialog dialog;
    private final LinearLayout root;
    private final FrameLayout body;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private MediaPlayer audio;
    private File temporary;
    private volatile boolean closed;
    private final String uid = FirebaseAuth.getInstance().getUid();
    private final String chat = SessionManager.getInstance().getActiveChatId();
    private final android.content.Context context;
    private final String filename;

    public static void open(View anchor, MessageModel item, File file, String text) {
        LifecycleOwner owner = ViewTreeLifecycleOwner.get(anchor);
        if (owner == null) return;
        AttachmentReader reader = new AttachmentReader(anchor, item);
        ChatDelivery delivery = SessionManager.getInstance().delivery(reader.chat);
        ChatDelivery.Part pending = file == null && text == null && delivery != null
                ? delivery.acquirePreview(item) : null;
        LifecycleEventObserver observer = (source, event) -> {
            if (event == Lifecycle.Event.ON_STOP) reader.dialog.dismiss();
        };
        FirebaseAuth.AuthStateListener account = auth -> {
            if (reader.uid == null || !reader.uid.equals(auth.getUid())) reader.dialog.dismiss();
        };
        FirebaseAuth.getInstance().addAuthStateListener(account);
        owner.getLifecycle().addObserver(observer);
        reader.dialog.setOnDismissListener(d -> {
            FirebaseAuth.getInstance().removeAuthStateListener(account);
            owner.getLifecycle().removeObserver(observer);
            reader.closed = true;
            reader.worker.shutdownNow();
            if (reader.audio != null) reader.audio.release();
            if (pending != null) pending.closeReader();
            if (reader.temporary != null) reader.temporary.delete();
        });
        reader.dialog.show();
        if (pending != null) reader.load(item, pending.file, pending.extracted);
        else reader.load(item, file, text);
    }

    private AttachmentReader(View anchor, MessageModel item) {
        context = anchor.getContext();
        filename = AttachmentFormat.safeName(item.getFileName());
        dialog = new Dialog(context, android.R.style.Theme_Material_NoActionBar);
        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.color.crux_surface);
        root.setPadding(dp(12),dp(12),dp(12),dp(12));
        root.setFitsSystemWindows(true);
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label(filename,17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        bar.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView close = button("×");
        close.setTextSize(26);
        close.setContentDescription(context.getString(R.string.crux_close));
        close.setOnClickListener(v -> dialog.dismiss());
        bar.addView(close);
        root.addView(bar);
        body = new FrameLayout(context);
        body.addView(new ProgressBar(context),new FrameLayout.LayoutParams(dp(36),dp(36),Gravity.CENTER));
        root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        dialog.setContentView(root);
        if (SessionManager.getInstance().isTemporary()
                || !filename.toLowerCase(java.util.Locale.ROOT).endsWith(".docx")) {
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    private int dp(int n) { return Math.round(n * context.getResources().getDisplayMetrics().density); }
    private TextView label(String s,int size) {
        TextView t = new TextView(context);
        t.setTextColor(context.getColor(R.color.crux_text));
        t.setTextSize(size);
        t.setText(s);
        t.setPadding(dp(12),dp(10),dp(12),dp(10));
        return t;
    }
    private TextView button(String s) {
        TextView t = label(s,16);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(dp(48));
        t.setMinHeight(dp(48));
        t.setBackgroundResource(R.drawable.crux_quiet_background);
        t.setTextColor(context.getColor(R.color.crux_accent));
        t.setFocusable(true);
        return t;
    }
    private boolean active() {
        return !closed && dialog.isShowing() && uid != null && uid.equals(FirebaseAuth.getInstance().getUid());
    }
    private void showText(String s) {
        if (!active()) return;
        body.removeAllViews();
        ScrollView scroll = new ScrollView(context);
        TextView t = label(s,17);
        t.setLineSpacing(0,1.35f);
        t.setTextIsSelectable(true);
        scroll.addView(t);
        body.addView(scroll);
    }
    private void error() { showText(context.getString(R.string.reader_unavailable)); }

    private void load(MessageModel m, File local, String extracted) {
        String text = extracted != null ? extracted : m.getDocumentText();
        if (text != null) { showText(text); return; }
        boolean sound = "AUDIO".equals(m.getType());
        if (local != null) { read(local,sound); return; }
        FirebaseStorage storage = FirebaseStorage.getInstance();
        String path = AttachmentStorage.resolveOwnedPath(sound ? m.getAudioUrl() : m.getDocUrl(),
                storage.getReference().getBucket(), uid, chat, m.getId());
        if (path == null) { error(); return; }
        storage.getReference().child(path).getBytes(sound ? AttachmentInput.MAX_AUDIO_BYTES : AttachmentInput.MAX_DOCUMENT_BYTES)
            .addOnFailureListener(e -> error()).addOnSuccessListener(bytes -> {
                if (!active()) return;
                try {
                    File copy = AttachmentInput.newPreview(context);
                    temporary = copy;
                    worker.execute(() -> {
                        try (FileOutputStream out = new FileOutputStream(copy)) {
                            out.write(bytes);
                            body.post(() -> { if (active()) read(copy,sound); else copy.delete(); });
                        } catch (IOException e) { body.post(this::error); }
                        finally { if (closed) copy.delete(); }
                    });
                } catch (IOException e) { error(); }
            });
    }

    private void read(File file, boolean sound) {
        if (sound) {
            if (!filename.toLowerCase(java.util.Locale.ROOT).endsWith(".ogg")) { player(file,null); return; }
            worker.execute(() -> {
                try (FileInputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    AttachmentInput.copyBounded(in,out,AttachmentInput.MAX_AUDIO_BYTES);
                    byte[] stream = OggFlac.unwrap(out.toByteArray());
                    body.post(() -> { if (active()) player(file,stream); });
                } catch (IOException e) { body.post(this::error); }
            });
            return;
        }
        if (filename.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")) { page(file,0); return; }
        worker.execute(() -> {
            try (FileInputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                AttachmentInput.copyBounded(in,out,AttachmentInput.MAX_DOCUMENT_BYTES);
                String text = DocumentText.decode(out.toByteArray());
                body.post(() -> showText(text));
            } catch (IOException e) { body.post(this::error); }
        });
    }

    private void player(File file, byte[] stream) {
        audio = new MediaPlayer();
        TextView toggle = button(context.getString(R.string.crux_audio_play));
        audio.setOnErrorListener((mp,w,e) -> { error(); return true; });
        audio.setOnCompletionListener(mp -> toggle.setText(R.string.crux_audio_play));
        audio.setOnPreparedListener(mp -> {
            if (!active()) return;
            body.removeAllViews();
            body.addView(toggle,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
            toggle.setOnClickListener(v -> {
                if (mp.isPlaying()) { mp.pause(); toggle.setText(R.string.crux_audio_play); }
                else { mp.start(); toggle.setText(R.string.crux_audio_pause); }
            });
        });
        try {
            if (stream == null) audio.setDataSource(file.getAbsolutePath());
            else audio.setDataSource(new android.media.MediaDataSource() {
                public long getSize() { return stream.length; }
                public int readAt(long pos, byte[] buffer, int offset, int size) {
                    if (pos < 0 || pos >= stream.length) return -1;
                    int length = Math.min(size, stream.length - (int)pos);
                    System.arraycopy(stream,(int)pos,buffer,offset,length);
                    return length;
                }
                public void close() {}
            });
            audio.prepareAsync();
        } catch (IOException | RuntimeException e) { error(); }
    }

    private void page(File file,int index) {
        worker.execute(() -> {
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer renderer = new PdfRenderer(fd);
                 PdfRenderer.Page p = renderer.openPage(index)) {
                int count = renderer.getPageCount();
                float scale = 2048f / Math.max(p.getWidth(),p.getHeight());
                Bitmap image = Bitmap.createBitmap(Math.max(1,Math.round(p.getWidth()*scale)),
                        Math.max(1,Math.round(p.getHeight()*scale)),Bitmap.Config.ARGB_8888);
                image.eraseColor(android.graphics.Color.WHITE);
                p.render(image,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                body.post(() -> {
                    if (!active()) { image.recycle(); return; }
                    body.removeAllViews();
                    TouchImageView art = new TouchImageView(context);
                    art.setImageBitmap(image);
                    art.setContentDescription(filename + " " + (index+1));
                    body.addView(art);
                    if (count <= 1) return;
                    if (root.getChildCount()>2) root.removeViewAt(2);
                    LinearLayout nav = new LinearLayout(context);
                    nav.setGravity(Gravity.CENTER);
                    TextView prev = button("‹"), next = button("›");
                    prev.setContentDescription(context.getString(R.string.reader_previous));
                    next.setContentDescription(context.getString(R.string.reader_next));
                    prev.setVisibility(index>0 ? View.VISIBLE : View.INVISIBLE);
                    next.setVisibility(index+1<count ? View.VISIBLE : View.INVISIBLE);
                    prev.setOnClickListener(v -> { nav.setVisibility(View.GONE); page(file,index-1); });
                    next.setOnClickListener(v -> { nav.setVisibility(View.GONE); page(file,index+1); });
                    nav.addView(prev);
                    nav.addView(label((index+1)+" / "+count,15));
                    nav.addView(next);
                    root.addView(nav);
                });
            } catch (IOException | RuntimeException e) { body.post(this::error); }
        });
    }
}
