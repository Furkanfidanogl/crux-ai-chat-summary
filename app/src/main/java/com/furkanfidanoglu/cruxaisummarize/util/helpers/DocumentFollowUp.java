package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.content.Context;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.PdfRendererPreV;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.ext.SdkExtensions;

import com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.storage.FirebaseStorage;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** Resolve only attachments already bound to this account, chat and message. Worker thread only. */
public final class DocumentFollowUp {
    private DocumentFollowUp() {}

    public static String read(Context context, String uid, String chat, MessageModel item) {
        if (!"user".equals(item.getRole()) || !"DOC".equals(item.getType())) return "";
        if (ChatContext.hasText(item.getDocumentText())) return item.getDocumentText();
        if (item.getDocUrl() == null) return "";
        try {
            FirebaseStorage storage = FirebaseStorage.getInstance();
            String path = AttachmentStorage.resolveOwnedPath(item.getDocUrl(),
                    storage.getReference().getBucket(), uid, chat, item.getId());
            if (path == null || !path.startsWith("uploads/" + uid + "/" + chat + "/")) return "";
            boolean pdf = path.endsWith(".pdf");
            if (pdf ? !supportsPdf() : !path.endsWith(".txt")) return "";
            if (item.cachedExcerpt() != null) return item.cachedExcerpt();
            byte[] bytes = Tasks.await(storage.getReference().child(path)
                    .getBytes(AttachmentInput.MAX_DOCUMENT_BYTES), 8, TimeUnit.SECONDS);
            String text = pdf ? pdfText(context, bytes) : DocumentText.decode(bytes);
            String excerpt = ChatContext.clip(text, DocumentText.MAX_TEXT);
            item.cacheExcerpt(excerpt);
            return excerpt;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | java.util.concurrent.ExecutionException |
                 java.util.concurrent.TimeoutException | RuntimeException unavailable) {
            // Keep the remaining sources and the earlier answer when one document is unavailable.
        }
        return "";
    }

    private static boolean supportsPdf() {
        return Build.VERSION.SDK_INT >= 35 || (Build.VERSION.SDK_INT >= 31
                && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13);
    }

    static String pdfText(Context context, byte[] data) throws IOException {
        if (!supportsPdf() || data.length > AttachmentInput.MAX_DOCUMENT_BYTES) return "";
        File copy = AttachmentInput.newPreview(context);
        try {
            try (FileOutputStream out = new FileOutputStream(copy)) { out.write(data); }
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)) {
                // The open descriptor survives unlinking; no extra copy remains after parsing.
                copy.delete();
                return extract(fd);
            }
        } finally {
            copy.delete();
        }
    }

    @android.annotation.SuppressLint("NewApi") // guarded by supportsPdf including S extension 13
    private static String extract(ParcelFileDescriptor fd) throws IOException {
        StringBuilder result = new StringBuilder();
        if (Build.VERSION.SDK_INT >= 35) {
            try (PdfRenderer pdf = new PdfRenderer(fd)) {
                for (int i = 0; i < Math.min(80, pdf.getPageCount()) && result.length() < DocumentText.MAX_TEXT; i++)
                    try (PdfRenderer.Page page = pdf.openPage(i)) {
                        for (var block : page.getTextContents()) if (!append(result, block.getText())) break;
                    }
            }
        } else {
            try (PdfRendererPreV pdf = new PdfRendererPreV(fd)) {
                for (int i = 0; i < Math.min(80, pdf.getPageCount()) && result.length() < DocumentText.MAX_TEXT; i++)
                    try (PdfRendererPreV.Page page = pdf.openPage(i)) {
                        for (var block : page.getTextContents()) if (!append(result, block.getText())) break;
                    }
            }
        }
        return ChatContext.clip(result.toString(), DocumentText.MAX_TEXT);
    }

    private static boolean append(StringBuilder result, String text) {
        result.append(ChatContext.clip(text, DocumentText.MAX_TEXT - result.length())).append('\n');
        return result.length() < DocumentText.MAX_TEXT;
    }
}
