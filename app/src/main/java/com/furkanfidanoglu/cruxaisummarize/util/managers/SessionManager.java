package com.furkanfidanoglu.cruxaisummarize.util.managers;

import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.data.model.ConversationMemory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class SessionManager {
    private static final SessionManager INSTANCE = new SessionManager();
    private String activeChatId;
    private boolean temporary;

    public boolean isTemporary() { return temporary; }

    public boolean supportsTemporary() {
        String project = com.google.firebase.FirebaseApp.getInstance().getOptions().getProjectId();
        return (com.furkanfidanoglu.cruxaisummarize.BuildConfig.DEBUG && "demo-crux-p02".equals(project))
                || "cruxai-summarize".equals(project);
    }

    public void beginTemporary() {
        if (!supportsTemporary()) throw new IllegalStateException("Temporary chat unavailable");
        setActiveChatId("temporary_" + java.util.UUID.randomUUID());
        temporary = true;
        activeLoaded = true;
    }
    private boolean activeLoaded;
    private boolean activeSaved;
    private ConversationMemory memory;
    private FirebaseDBManager.MessageCursor olderMessagesCursor;
    private final Map<String, MessageModel> activeMessages = new LinkedHashMap<>();
    private final Map<String, ChatDelivery> deliveries = new LinkedHashMap<>();
    private Runnable listener;

    private SessionManager() {}

    public static SessionManager getInstance() { return INSTANCE; }

    public String getActiveChatId() { return activeChatId; }

    public void setActiveChatId(String chatId) {
        if (Objects.equals(chatId, activeChatId)) return;
        if (temporary) {
            ChatDelivery pending = deliveries.remove(activeChatId);
            if (pending != null) pending.cancel();
            temporary = false;
        }
        activeChatId = chatId;
        activeLoaded = false;
        activeSaved = false;
        memory = null;
        olderMessagesCursor = null;
        activeMessages.clear();
    }

    public List<MessageModel> getActiveMessages() {
        return new ArrayList<>(activeMessages.values());
    }

    public boolean hasLoadedChat() { return activeLoaded; }
    public boolean isSavedChat() { return activeSaved; }
    public void markSavedChat() { activeSaved = true; }
    public ConversationMemory getMemory() { return memory; }
    public void setMemory(ConversationMemory memory) { this.memory = memory; }

    public FirebaseDBManager.MessageCursor getOlderMessagesCursor() { return olderMessagesCursor; }
    public void setOlderMessagesCursor(FirebaseDBManager.MessageCursor cursor) { olderMessagesCursor = cursor; }

    public void mergeLoadedMessages(List<MessageModel> messages) {
        List<MessageModel> recent = getActiveMessages();
        activeMessages.clear();
        for (MessageModel message : messages) addMessage(message);
        for (MessageModel message : recent) addMessage(message);
        activeLoaded = true;
    }

    public void addMessage(MessageModel message) {
        activeMessages.put(message.getId(), message);
        activeLoaded = true;
    }

    public boolean register(ChatDelivery delivery) {
        if (deliveries.containsKey(delivery.chatId) || deliveries.size() >= 4) return false;
        deliveries.put(delivery.chatId, delivery);
        changed(delivery.chatId);
        return true;
    }

    public ChatDelivery delivery(String chatId) { return deliveries.get(chatId); }

    public void changed(String chatId) {
        if (listener != null && Objects.equals(chatId, activeChatId)) listener.run();
    }

    private java.util.function.BiConsumer<String, MessageModel> savedListener;

    public void observeSaved(java.util.function.BiConsumer<String, MessageModel> observer) {
        savedListener = observer;
    }

    public void stopObservingSaved(java.util.function.BiConsumer<String, MessageModel> observer) {
        if (savedListener == observer) savedListener = null;
    }

    void complete(ChatDelivery delivery, MessageModel reply) {
        if (!deliveries.remove(delivery.chatId, delivery)) return;
        if (Objects.equals(delivery.chatId, activeChatId)) {
            activeSaved = !temporary;
            if (delivery.getMemory() != null) memory = delivery.getMemory();
            addMessage(delivery.message);
            for (MessageModel extra : delivery.additionalMessages()) addMessage(extra);
            addMessage(reply);
            changed(delivery.chatId);
        }
        if (!delivery.isTemporary() && savedListener != null) savedListener.accept(delivery.chatId, reply);
    }

    public void abandon(String chatId) {
        ChatDelivery delivery = deliveries.remove(chatId);
        if (delivery != null) {
            delivery.cancel();
            changed(chatId);
        }
    }

    public void cancelOrDismiss(String chatId) {
        ChatDelivery delivery = deliveries.get(chatId);
        if (delivery == null) return;
        ChatDelivery.State state = delivery.getState();
        if (state == ChatDelivery.State.PREPARING || state == ChatDelivery.State.GENERATING) {
            delivery.cancel();
            changed(chatId);
        } else if (state != ChatDelivery.State.SAVING) {
            abandon(chatId);
        }
    }

    public void clearSession() {
        for (ChatDelivery delivery : deliveries.values()) delivery.cancel();
        deliveries.clear();
        setActiveChatId(null);
        activeMessages.clear();
    }

    public void setListener(Runnable listener) { this.listener = listener; }
    public void clearListener(Runnable listener) {
        if (this.listener == listener) this.listener = null;
    }
}
