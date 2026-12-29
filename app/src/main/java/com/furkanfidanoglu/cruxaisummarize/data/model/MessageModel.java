package com.furkanfidanoglu.cruxaisummarize.data.model;

import androidx.annotation.Keep;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.Exclude;

@Keep
public class MessageModel {
    private String id;
    private String role;
    private String content;
    private String contextText;
    // The reader snapshot is never copied to general history, memory or conversation titles.
    @Exclude private transient volatile String localExcerpt;
    public String cachedExcerpt() { return localExcerpt; }
    public void cacheExcerpt(String text) { localExcerpt = text; }
    private String documentText;
    private String modelVersion;
    private String type; // Değerler: "TEXT", "IMAGE", "AUDIO", "DOC" (YENİ)
    private Timestamp timestamp;

    // Medya URL'leri (Firestore'a kaydedilir)
    private String imageUrl;
    private String audioUrl;
    private String docUrl; // YENİ: PDF/TXT linki

    // Dosya İsmi
    private String fileName;
    private long mediaSize;
    private String mediaMime;

    @Exclude
    private byte[] image;

    // Local animation state follows the reply across recycled rows. Never persist it.
    @Exclude private transient long revealedAt;
    @Exclude private transient float revealedFraction;

    public void markFresh() {
        revealedAt = android.os.SystemClock.elapsedRealtime();
        revealedFraction = 0f;
    }

    public float resumeReveal(int durationMs) {
        if (revealedAt == 0) return 1f;
        long elapsed = android.os.SystemClock.elapsedRealtime() - revealedAt;
        return Math.max(revealedFraction, Math.min(1f, (float) elapsed / durationMs));
    }

    public void advanceReveal(float fraction) {
        revealedFraction = Math.max(revealedFraction, fraction);
        if (revealedFraction >= 1f) revealedAt = 0;
    }

    @Exclude
    private byte[] audio;

    @Exclude
    private byte[] doc; // YENİ: PDF/TXT verisi

    public MessageModel() {
        // Firestore için boş constructor şart
    }

    public MessageModel(String id, String role, String content, String type, Timestamp timestamp) {
        this.id = id;
        this.role = role;
        this.content = content;
        this.type = type;
        this.timestamp = timestamp;
    }

    // --- GETTERS & SETTERS ---

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getDocumentText() {
        return "user".equals(role) && "DOC".equals(type) ? documentText : null;
    }
    public void setDocumentText(String text) {
        documentText = text != null && text.length() <= 45_000 ? text : null;
    }

    public String getContextText() { return contextText; }
    public void setContextText(String contextText) { this.contextText = contextText; }
    public String getModelVersion() { return modelVersion; }
    public void setModelVersion(String modelVersion) { this.modelVersion = modelVersion; }

    public void normalizeLegacy(String documentId) {
        id = documentId;
        if ("assistant".equalsIgnoreCase(role) || "model".equalsIgnoreCase(role)) role = "model";
        else role = "user";
        if (type == null || type.trim().isEmpty()) {
            if (imageUrl != null) type = "IMAGE";
            else if (audioUrl != null) type = "AUDIO";
            else if (docUrl != null) type = "DOC";
            else type = "TEXT";
        }
        if (content == null) content = "";
    }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public Timestamp getTimestamp() { return timestamp; }
    public void setTimestamp(Timestamp timestamp) { this.timestamp = timestamp; }

    // --- IMAGE ---
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }

    @Exclude
    public byte[] getImage() { return image; }
    @Exclude
    public void setImage(byte[] image) { this.image = image; }

    // --- AUDIO ---
    public String getAudioUrl() { return audioUrl; }
    public void setAudioUrl(String audioUrl) { this.audioUrl = audioUrl; }

    @Exclude
    public byte[] getAudio() { return audio; }
    @Exclude
    public void setAudio(byte[] audio) { this.audio = audio; }

    // --- DOC (YENİ) ---
    public String getDocUrl() { return docUrl; }
    public void setDocUrl(String docUrl) { this.docUrl = docUrl; }

    @Exclude
    public byte[] getDoc() { return doc; }
    @Exclude
    public void setDoc(byte[] doc) { this.doc = doc; }

    // --- FILE NAME ---
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public long getMediaSize() { return mediaSize; }
    public void setMediaSize(long mediaSize) { this.mediaSize = mediaSize; }
    public String getMediaMime() { return mediaMime; }
    public void setMediaMime(String mediaMime) { this.mediaMime = mediaMime; }
}
