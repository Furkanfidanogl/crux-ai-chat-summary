package com.furkanfidanoglu.cruxaisummarize.fragment;

import com.furkanfidanoglu.cruxaisummarize.network.AppVerification;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.furkanfidanoglu.cruxaisummarize.BuildConfig;
import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.adapter.ChatAdapter;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.databinding.FragmentTextDocBinding;
import com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext;
import com.furkanfidanoglu.cruxaisummarize.data.model.ConversationMemory;
import com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery;
import com.furkanfidanoglu.cruxaisummarize.permission.AudioPermission;
import com.furkanfidanoglu.cruxaisummarize.permission.DataPermission;
import com.furkanfidanoglu.cruxaisummarize.permission.DocPermission;
import com.furkanfidanoglu.cruxaisummarize.permission.GalleryPermission;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentJob;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.DocumentText;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.MessageLinks;
import com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.ImageUtil;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TextDoc extends Fragment {
    private static final long CONNECTION_SETTLE_MS = 750;
    private FragmentTextDocBinding binding;
    private final ChatAdapter adapter = new ChatAdapter();
    private FirebaseDBManager dbManager;
    private SessionManager sessionManager;

    // Helper Classes
    private GalleryPermission textDocPermission;
    private AudioPermission audioPermission;
    private DocPermission docPermission;
    private DataPermission dataPermission;

    // Flags & Data
    private boolean isLoading = false;
    private String currentChatId;
    private String previousComposerChat;
    private boolean currentChatSaved;
    private boolean savedChatLoading;
    private boolean historyLoadFailed;
    private boolean loadingOlderMessages;
    private boolean olderMessagesFailed;
    private int loadVersion;
    private int mediaVersion;
    private String pickerChat;
    private int pickerCredits = 3;
    private int pickerRequest;
    private boolean checkingCredits;

    private void checkPickerCredits(boolean audio, Runnable launch) {
        if (checkingCredits || isLoading || mediaJob != null || sessionManager.isTemporary()) return;
        int selected = previousFiles.size() + (selectedFormat == null ? 0 : 1);
        if (selected >= 3 || (selected > 0 && (audio || "AUDIO".equals(selectedMediaType)))) {
            CruxNotice.makeText(requireContext(), R.string.crux_file_limit, Toast.LENGTH_SHORT).show();
            return;
        }
        var owner = screenOwner;
        if (owner == null || owner != FirebaseAuth.getInstance().getCurrentUser()) {
            CruxNotice.makeText(requireContext(), R.string.error_auth, Toast.LENGTH_SHORT).show();
            return;
        }
        int request = ++pickerRequest;
        var screen = binding;
        String chat = currentChatId;
        checkingCredits = true;
        screen.creditNotice.setVisibility(View.GONE);
        screen.creditProgress.setVisibility(View.VISIBLE);
        com.furkanfidanoglu.cruxaisummarize.network.CruxUsage.load(owner).addOnCompleteListener(task -> {
            if (binding != screen || request != pickerRequest) return;
            checkingCredits = false;
            screen.creditProgress.setVisibility(View.GONE);
            if (!isResumed() || !Objects.equals(chat, currentChatId) || isLoading || mediaJob != null
                    || owner != FirebaseAuth.getInstance().getCurrentUser() || sessionManager.isTemporary()
                    || screen.layoutAttachments.getVisibility() != View.VISIBLE) return;
            if (!task.isSuccessful()) {
                screen.creditNotice.setText(AppVerification.message(task.getException(), R.string.crux_usage_unavailable));
                screen.creditNotice.setVisibility(View.VISIBLE);
                return;
            }
            pickerCredits = task.getResult().remaining;
            if (pickerCredits <= selected) {
                screen.creditNotice.setText(R.string.crux_no_file_credit);
                screen.creditNotice.setVisibility(View.VISIBLE);
                return;
            }
            pickerChat = chat;
            hideAttachmentMenu();
            launch.run();
        });
    }
    private FirebaseUser screenOwner;
    private final Runnable chatListener = this::renderSession;
    private boolean isUserScrollingUp = false;
    private final Handler connectionHandler = new Handler(Looper.getMainLooper());
    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback connectionCallback;
    private boolean offline;
    private final Runnable showConnectionState = () -> {
        if (binding == null || connectionCallback == null) return;
        NetworkCapabilities caps = connectivity.getNetworkCapabilities(connectivity.getActiveNetwork());
        offline = caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        updateConnectionNotice();
    };

    // Selected Media Data
    private byte[] selectedImageBytes;
    private File selectedFile;
    private AttachmentFormat selectedFormat;
    private long selectedFileSize;
    private final java.util.List<ChatDelivery.Part> previousFiles = new java.util.ArrayList<>();
    private final java.util.ArrayDeque<Runnable> pendingFiles = new java.util.ArrayDeque<>();
    private AttachmentJob mediaJob;

    private void enqueueFile(boolean audio, Runnable task) {
        if (!pickerMatchesChat()) return;
        int count = previousFiles.size() + (selectedFormat == null ? 0 : 1)
                + pendingFiles.size() + (mediaJob == null ? 0 : 1);
        if (count >= pickerCredits && pickerCredits < 3) {
            CruxNotice.makeText(requireContext(), R.string.crux_no_file_credit, Toast.LENGTH_LONG).show();
            return;
        }
        if (count >= 3 || (count > 0 && (audio || "AUDIO".equals(selectedMediaType)))) {
            CruxNotice.makeText(requireContext(), R.string.crux_file_limit, Toast.LENGTH_SHORT).show();
            return;
        }
        if (mediaJob == null) task.run();
        else pendingFiles.add(task);
    }

    private void nextFile() {
        mediaJob = null;
        if (!pendingFiles.isEmpty() && pickerMatchesChat()) pendingFiles.remove().run();
        else if (binding != null) setLoadingState(isLoading);
    }

    private ChatDelivery.Part selection() {
        String type = selectedMediaType == null ? "DOC" : selectedMediaType;
        MessageModel item = new MessageModel(UUID.randomUUID().toString(), "user",
                "IMAGE".equals(type) ? "" : selectedFileName, type, Timestamp.now());
        item.setFileName(selectedFileName);
        item.setMediaSize(selectedFileSize);
        item.setMediaMime(selectedFormat.mime);
        item.setImage(selectedImageBytes);
        item.setDocumentText(extractedDocText != null ? extractedDocText : extractedDataText);
        return new ChatDelivery.Part(item, selectedFormat, selectedFile,
                extractedDocText != null ? extractedDocText : extractedDataText);
    }

    private void stashSelection() {
        if (selectedFormat != null) previousFiles.add(selection());
    }

    private void removeFile(int index) {
        if (mediaJob != null) return;
        if (index < previousFiles.size()) previousFiles.remove(index).release();
        else if (!previousFiles.isEmpty()) {
            AttachmentInput.delete(selectedFile);
            ChatDelivery.Part last = previousFiles.remove(previousFiles.size() - 1);
            selectedFile = last.file;
            selectedFileName = last.item.getFileName();
            selectedFileSize = last.item.getMediaSize();
            selectedImageBytes = last.item.getImage();
            selectedFormat = last.format;
            selectedMediaType = selectedFormat.mediaType;
            extractedDocText = selectedFormat == AttachmentFormat.DOCX ? last.extracted : null;
            extractedDataText = selectedFormat == AttachmentFormat.DOCX ? null : last.extracted;
        } else {
            resetMediaSelections();
            return;
        }
        renderAttachment();
    }
    private String selectedMediaType;
    private String selectedFileName;
    private String extractedDocText;
    private String extractedDataText;
    private ExecutorService mediaExecutor;

    private final ActivityResultLauncher<Uri> cameraLauncher = registerForActivityResult(
            new ActivityResultContracts.TakePicture(),
            success -> {
                File photo = restoreCameraFile();
                clearStoredCameraFile();
                if (photo == null) {
                    if (Boolean.TRUE.equals(success) && binding != null)
                        CruxNotice.makeText(requireContext(), R.string.msg_camera_error, Toast.LENGTH_SHORT).show();
                    return;
                }
                Context context = getContext();
                if (!photo.isFile()) {
                    AttachmentInput.deleteOwned(context, photo);
                    return;
                }

                boolean usable = Boolean.TRUE.equals(success) && context != null && cameraMatchesChat();
                if (usable) {
                    Uri photoUri;
                    try {
                        photoUri = FileProvider.getUriForFile(context,
                                BuildConfig.APPLICATION_ID + ".fileprovider", photo);
                    } catch (RuntimeException unavailable) {
                        AttachmentInput.delete(photo);
                        return;
                    }
                    if (previousFiles.size() >= 2 || "AUDIO".equals(selectedMediaType)) {
                        AttachmentInput.delete(photo);
                        CruxNotice.makeText(requireContext(), R.string.crux_file_limit, Toast.LENGTH_SHORT).show();
                    } else processSelectedImage(photoUri, photo);
                } else {
                    AttachmentInput.deleteOwned(context, photo);
                }
            });

    private OnDeviceDictation dictation;
    private String microphoneChat;
    private boolean microphoneGranted;
    private final ActivityResultLauncher<String> microphonePermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (dictation == null || microphoneChat == null) return;
                if (!granted) {
                    microphoneChat = null;
                    CruxNotice.makeText(requireContext(), R.string.perm_denied, Toast.LENGTH_SHORT).show();
                    return;
                }
                microphoneGranted = true;
                startGrantedDictation();
            });

    private final ActivityResultLauncher<String> cameraPermissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(),
            granted -> {
                if (Boolean.TRUE.equals(granted)) {
                    openCamera();
                } else if (isAdded() && binding != null) {
                    if (shouldShowRequestPermissionRationale(android.Manifest.permission.CAMERA)) {
                        CruxNotice.makeText(requireContext(), R.string.perm_denied, Toast.LENGTH_SHORT).show();
                    } else {
                        prompt(R.string.menu_camera, R.string.perm_denied, R.string.crux_drawer_settings, () -> {
                                    Context context = getContext();
                                    if (context == null) return;
                                    try {
                                        startActivity(new android.content.Intent(
                                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.getPackageName(), null)));
                                    } catch (android.content.ActivityNotFoundException unavailable) {
                                        CruxNotice.makeText(context, R.string.crux_link_unavailable, Toast.LENGTH_SHORT).show();
                                    }
                        });
                    }
                }
            });

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = FragmentTextDocBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (savedInstanceState != null) {
            pickerChat = savedInstanceState.getString("pickerChat");
            pickerCredits = savedInstanceState.getInt("pickerCredits", 3);
        }
        screenOwner = FirebaseAuth.getInstance().getCurrentUser();
        dbManager = FirebaseDBManager.getInstance();
        sessionManager = SessionManager.getInstance();
        mediaExecutor = Executors.newSingleThreadExecutor();
        Context cacheContext = requireContext().getApplicationContext();
        mediaExecutor.execute(() -> AttachmentInput.cleanExpired(cacheContext));
        android.content.res.Configuration configuration = getResources().getConfiguration();
        boolean stackCards = configuration.fontScale >= 1.5f || configuration.screenWidthDp < 340;
        if (stackCards) {
            binding.conversationBubbles.getLayoutParams().height = dpToPx(96);
            binding.chatTemplates.setOrientation(android.widget.LinearLayout.VERTICAL);
            binding.templateColumn.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            android.widget.LinearLayout.LayoutParams website = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            website.topMargin = dpToPx(10);
            binding.templateWebsite.setLayoutParams(website);
        }
        binding.layoutEmptyState.addOnLayoutChangeListener((viewport, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            boolean compact = stackCards || configuration.fontScale >= 1.25f
                    || bottom - top < dpToPx(590);
            int artHeight = dpToPx(compact ? 96 : 158);
            if (binding != null && binding.conversationBubbles.getLayoutParams().height != artHeight) {
                binding.conversationBubbles.getLayoutParams().height = artHeight;
                binding.conversationBubbles.requestLayout();
            }
            int spacing = compact ? dpToPx(16)
                    : Math.min(dpToPx(104), Math.max(dpToPx(12), (bottom - top) / 7));
            View welcome = binding == null ? null : binding.chatWelcome;
            if (welcome != null && welcome.getPaddingTop() != spacing) {
                welcome.setPaddingRelative(welcome.getPaddingStart(), spacing, welcome.getPaddingEnd(),
                        welcome.getPaddingBottom());
            }
        });
        if ((configuration.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES) {
            binding.chatTitle.setImageTintList(android.content.res.ColorStateList.valueOf(
                    requireContext().getColor(R.color.crux_wordmark_start)));
        }
        setupRecyclerView();
        setupPermissions();
        setupClickListeners();
        // The dialog is recreated independently on rotation. Only its original chat may send.
        getParentFragmentManager().setFragmentResultListener(LinkBottomSheetFragment.RESULT,
                getViewLifecycleOwner(), (key, result) -> {
                    String url = result.getString(LinkBottomSheetFragment.URL);
                    if (url != null && currentChatId != null
                            && currentChatId.equals(result.getString(LinkBottomSheetFragment.CHAT))) {
                        send(url, true);
                    }
                });
        setupBackPressHandler();
        sessionManager.setListener(chatListener);
        previousComposerChat = savedInstanceState == null ? currentChatId
                : savedInstanceState.getString("composerChat", currentChatId);
        // Android can reclaim the process while the external camera owns the screen.
        // Restore only its original chat, before ActivityResult delivers the capture.
        if (savedInstanceState != null && screenOwner != null && sessionManager.getActiveChatId() == null
                && pickerChat != null && pickerChat.equals(previousComposerChat)
                && screenOwner.getUid().equals(savedInstanceState.getString("captureOwner"))
                && restoreCameraFile() != null) {
            sessionManager.setActiveChatId(pickerChat);
            if (savedInstanceState.getBoolean("captureSaved")) sessionManager.markSavedChat();
            else sessionManager.mergeLoadedMessages(java.util.Collections.emptyList());
        }
        setupSessionManagement(getArguments());
        dictation = new OnDeviceDictation(binding);
        dictation.onLocalUnavailable(this::requestDictation);
        if (sessionManager.supportsTemporary()) {
            binding.startTemporary.setVisibility(View.VISIBLE);
            binding.conversationArt.setBackground(null);
            binding.conversationArt.setFocusable(true);
            binding.conversationArt.setOnClickListener(v -> {
                if (!isResumed() || isLoading || sessionManager.isTemporary()) return;
                prompt(R.string.crux_temporary, temporaryInfo(), R.string.crux_start_temporary, () -> {
                    if (binding == null || !isResumed() || isLoading || selectedFormat != null
                            || binding.etMessage.length() != 0 || adapter.getItemCount() != 0) return;
                    hideAttachmentMenu();
                    startNewChatInternal();
                    sessionManager.beginTemporary();
                    currentChatId = sessionManager.getActiveChatId();
                    showTemporaryMode();
                });
            });
        }
        if (sessionManager.isTemporary()) showTemporaryMode();
    }

    private int temporaryInfo() {
        return R.string.crux_temporary_info;
    }

    private boolean addedSecureFlag;

    private void releaseTemporaryProtection() {
        if (addedSecureFlag && getActivity() != null) {
            requireActivity().getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            addedSecureFlag = false;
        }
    }

    private void showTemporaryMode() {
        android.view.Window window = requireActivity().getWindow();
        int secure = android.view.WindowManager.LayoutParams.FLAG_SECURE;
        if ((window.getAttributes().flags & secure) == 0) {
            window.addFlags(secure);
            addedSecureFlag = true;
        }
        pickerChat = null;
        binding.etMessage.setSaveEnabled(false);
        binding.etMessage.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        binding.etMessage.setImeOptions(binding.etMessage.getImeOptions()
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        binding.btnAttach.setVisibility(View.GONE);
        binding.etMessage.setHint(R.string.crux_temporary);
        binding.greeting.setText(R.string.crux_temporary);
        binding.chatOpening.setText(temporaryInfo());
        updateChatTemplates();
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private long lastExitPress;
    private long lastNewChat;
    private CruxNotice chatNotice;

    private void notifyChat(int label) {
        if (chatNotice != null) chatNotice.cancel();
        chatNotice = CruxNotice.makeText(requireContext(), label, android.widget.Toast.LENGTH_SHORT);
        chatNotice.show();
    }

    private void setupBackPressHandler() {
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(),
                new androidx.activity.OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        if (dictation != null && dictation.active()) {
                            dictation.cancel();
                        } else if (binding != null && binding.layoutAttachments.getVisibility() == View.VISIBLE) {
                            hideAttachmentMenu();
                        } else if (sessionManager.isTemporary() || adapter.getItemCount() > 0 || savedChatLoading || historyLoadFailed) {
                            startNewChatInternal();
                            notifyChat(R.string.new_chat);
                        } else {
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (lastExitPress != 0 && now - lastExitPress < 2000) {
                                if (chatNotice != null) chatNotice.cancel();
                                requireActivity().finish();
                            } else {
                                lastExitPress = now;
                                notifyChat(R.string.crux_exit_again);
                            }
                        }
                    }
                });
    }

    private void setupRecyclerView() {
        LinearLayoutManager lm = new LinearLayoutManager(getContext());
        lm.setStackFromEnd(false);
        binding.chatRecyclerView.setLayoutManager(lm);
        binding.chatRecyclerView.setAdapter(adapter);
        binding.chatRecyclerView.setItemAnimator(null);
        var list = binding.chatRecyclerView;
        adapter.setOnReplyGrowth(() -> followLatest(list, 0));
        list.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int lostSpace = (oldBottom - oldTop) - (bottom - top);
            if (lostSpace > 0) followLatest(list, lostSpace);
        });

        binding.chatRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING || newState == RecyclerView.SCROLL_STATE_SETTLING) {
                    isUserScrollingUp = true;
                } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    // A reply taller than the viewport can never be completely visible.
                    isUserScrollingUp = recyclerView.canScrollVertically(1);
                    updateJumpButton();
                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                if (dy < 0) isUserScrollingUp = true;
                if (!recyclerView.canScrollVertically(1)) isUserScrollingUp = false;
                updateJumpButton();
            }
        });
    }

    private void setupSessionManagement(Bundle args) {
        String incoming = args == null ? null : args.getString("chatId");
        String active = sessionManager.getActiveChatId();
        if (incoming != null && !incoming.equals(active)) {
            sessionManager.setActiveChatId(incoming);
            currentChatId = incoming;
            isUserScrollingUp = false;
            resetMediaSelections();
            loadOldMessages(incoming);
        } else if (active != null) {
            currentChatId = active;
            currentChatSaved = sessionManager.isSavedChat();
            if (currentChatSaved && !sessionManager.hasLoadedChat()) loadOldMessages(active);
            else renderSession();
        } else {
            startNewChatInternal();
        }
        if (args != null) args.remove("chatId");
    }

    private void setupPermissions() {
        textDocPermission = new GalleryPermission(this, uri -> {
            enqueueFile(false, () -> processSelectedImage(uri, null));
        });
        audioPermission = new AudioPermission(this, (uri, name, size) -> enqueueFile(true, () -> prepareAttachment(uri, name, true, false)));
        docPermission = new DocPermission(this, (uri, name, size) -> enqueueFile(false, () -> prepareAttachment(uri, name, false, false)));
        dataPermission = new DataPermission(this, (uri, name, size) -> enqueueFile(false, () -> prepareAttachment(uri, name, false, true)));
    }

    private boolean cameraMatchesChat() {
        return pickerMatchesChat() || (binding != null && (savedChatLoading || historyLoadFailed)
                && currentChatId != null && currentChatId.equals(pickerChat)
                && currentChatId.equals(sessionManager.getActiveChatId())
                && sessionManager.delivery(currentChatId) == null && !sessionManager.isTemporary()
                && screenOwner != null && screenOwner == FirebaseAuth.getInstance().getCurrentUser());
    }

    private boolean pickerMatchesChat() {
        return binding != null && !isLoading && !sessionManager.isTemporary() && Objects.equals(pickerChat, currentChatId)
                && screenOwner != null && screenOwner == FirebaseAuth.getInstance().getCurrentUser();
    }

    private void prepareAttachment(Uri uri, String name, boolean audio, boolean table) {
        if (uri == null || !pickerMatchesChat()) return;
        cancelPendingMediaTask();
        int version = ++mediaVersion;
        FragmentTextDocBinding screen = binding;
        Context context = requireContext().getApplicationContext();
        String safeName = AttachmentFormat.safeName(name);
        java.util.Locale locale = getResources().getConfiguration().getLocales().get(0);
        screen.etMessage.setHint(R.string.crux_chat_preparing);
        AttachmentJob job = new AttachmentJob(null);
        mediaJob = job;
        binding.btnSend.setEnabled(false);
        binding.btnAttach.setEnabled(false);
        java.util.concurrent.Future<?> running;
        try {
            running = mediaExecutor.submit(() -> {
                if (!job.begin()) return;
                File cached = null;
            AttachmentFormat format = null;
            String parsed = null;
            int problem = 0;
            try {
                format = AttachmentFormat.identify(safeName, context.getContentResolver().getType(uri), audio);
                if (format == null || (table && format != AttachmentFormat.CSV
                        && format != AttachmentFormat.XLS && format != AttachmentFormat.XLSX)) {
                    throw new AttachmentInput.InvalidType();
                }
                long limit = table ? AttachmentInput.MAX_TABLE_BYTES
                        : audio ? AttachmentInput.MAX_AUDIO_BYTES
                        : AttachmentInput.MAX_DOCUMENT_BYTES;
                cached = AttachmentInput.stage(context, uri, format, limit);
                if (format.mediaType == null) parsed = DocumentText.extract(cached, format, locale);
            } catch (AttachmentInput.TooLarge e) {
                problem = audio ? R.string.msg_audio_large
                        : table ? R.string.msg_dataset_large : R.string.msg_file_large;
            } catch (DocumentText.UnsupportedEncoding e) {
                problem = R.string.crux_attachment_encoding;
            } catch (DocumentText.CorruptDocument e) {
                problem = R.string.crux_attachment_corrupt;
            } catch (AttachmentInput.InvalidType e) {
                problem = audio ? R.string.crux_attachment_audio_invalid : R.string.crux_attachment_type;
            } catch (DocumentText.EmptyDocument e) {
                problem = R.string.crux_attachment_empty;
            } catch (org.apache.poi.EncryptedDocumentException e) {
                problem = R.string.crux_attachment_encrypted;
            } catch (java.io.IOException | RuntimeException e) {
                problem = R.string.crux_attachment_corrupt;
            }
            File staged = cached;
            AttachmentFormat selected = format;
            String extracted = parsed;
            int error = problem;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (binding != screen || version != mediaVersion || !pickerMatchesChat()) {
                    AttachmentInput.delete(staged);
                    return;
                }
                if (error != 0) {
                    AttachmentInput.delete(staged);
                    screen.etMessage.setHint(R.string.hint_type_message);
                    if (isAdded()) {
                        CruxNotice.makeText(requireContext(), error, Toast.LENGTH_SHORT).show();
                    }
                    renderAttachment();
                    nextFile();
                    return;
                }
                replaceSelectedAttachment(staged, selected, extracted, safeName);
                nextFile();
            });
            });
            job.attach(running);
        } catch (java.util.concurrent.RejectedExecutionException unavailable) {
            job.release();
            nextFile();
        }
    }

    private void replaceSelectedAttachment(File staged, AttachmentFormat format,
                                           String extracted, String safeName) {
        stashSelection();
        selectedFile = null;
        selectedImageBytes = null;
        extractedDocText = null;
        extractedDataText = null;

        selectedFileSize = staged.length();
        selectedFormat = format;
        selectedFileName = safeName.isEmpty() ? "attachment." + format.extension : safeName;
        if (extracted == null) {
            selectedFile = staged;
            selectedMediaType = format.mediaType;
        } else {
            AttachmentInput.delete(staged);
            selectedMediaType = null;
            if (format == AttachmentFormat.DOCX) extractedDocText = extracted;
            else extractedDataText = extracted;
        }
        renderAttachment();
    }

    private void cancelPendingMediaTask() {
        AttachmentJob job = mediaJob;
        mediaJob = null;
        if (job != null) job.cancel();
    }

    private void renderAttachment() {
        if (binding == null) return;
        boolean selected = selectedFileName != null && selectedFormat != null;
        binding.attachmentPreview.setVisibility(selected ? View.VISIBLE : View.GONE);
        updateChatTemplates();
        binding.etMessage.setHint(sessionManager.isTemporary() ? R.string.crux_temporary : R.string.hint_type_message);
        binding.attachmentPreview.removeAllViews();
        if (!selected) return;
        java.util.List<ChatDelivery.Part> files = new java.util.ArrayList<>(previousFiles);
        files.add(selection());
        for (int i = 0; i < files.size(); i++) {
            int index = i;
            MessageModel item = files.get(i).item;
            View chip = getLayoutInflater().inflate(R.layout.crux_file_preview, binding.attachmentPreview, false);
            android.widget.ImageView art = chip.findViewById(R.id.fileArt);
            android.widget.TextView name = chip.findViewById(R.id.attachmentName);
            String label = AttachmentFormat.safeName(item.getFileName());
            if (label.isEmpty() && item.getImage() != null) label = getString(R.string.crux_attached_photo);
            name.setText(label);
            if (item.getImage() != null) {
                name.setVisibility(View.GONE);
                art.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                art.setPadding(0,0,0,0);
                art.setFocusable(true);
                art.setContentDescription(label);
                com.bumptech.glide.Glide.with(art).load(item.getImage()).centerCrop().skipMemoryCache(true)
                        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.NONE)
                        .into(art);
                art.setOnClickListener(v -> ChatAdapter.UserViewHolder.showFullScreenImage(
                        requireContext(), item, AttachmentFormat.safeName(item.getFileName())));
            } else if ("AUDIO".equals(item.getType())) art.setImageResource(R.drawable.crux_attachment_audio);
            if (item.getImage() == null) {
                ChatDelivery.Part part = files.get(i);
                View card = (View) art.getParent();
                card.setFocusable(true);
                card.setOnClickListener(v -> com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentReader.open(v, item, part.file, part.extracted));
            }
            View remove = chip.findViewById(R.id.removeAttachment);
            remove.setContentDescription(getString(R.string.crux_attachment_remove) + " " + (i + 1) + " " + label);
            remove.setOnClickListener(v -> removeFile(index));
            binding.attachmentPreview.addView(chip);
        }
    }

    private void processSelectedImage(Uri uri, File cameraFile) {
        if (uri == null || binding == null || mediaExecutor == null) {
            AttachmentInput.deleteOwned(getContext(), cameraFile);
            return;
        }
        cancelPendingMediaTask();
        int version = ++mediaVersion;
        FragmentTextDocBinding screen = binding;
        boolean fromCamera = cameraFile != null;
        screen.etMessage.setHint(fromCamera ? R.string.msg_processing_photo : R.string.msg_processing_image);
        Context context = requireContext().getApplicationContext();
        AttachmentJob job = new AttachmentJob(cameraFile == null
                ? null : () -> AttachmentInput.delete(cameraFile));
        mediaJob = job;
        binding.btnSend.setEnabled(false);
        binding.btnAttach.setEnabled(false);
        java.util.concurrent.Future<?> running;
        try {
            running = mediaExecutor.submit(() -> {
            if (!job.begin()) return;
            byte[] image;
            try {
                image = fromCamera ? ImageUtil.processCapture(context, cameraFile)
                        : ImageUtil.processImage(context, uri);
            } finally {
                // The camera copy exists only for this capture and is never the user's gallery file.
                job.release();
            }
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (binding != screen || version != mediaVersion) return;
                if (!(fromCamera ? cameraMatchesChat() : pickerMatchesChat())) {
                    nextFile();
                    return;
                }
                if (image == null || image.length == 0) {
                    screen.etMessage.setHint(R.string.hint_type_message);
                    if (isAdded()) {
                        CruxNotice.makeText(requireContext(), R.string.error_read_file, Toast.LENGTH_SHORT).show();
                    }
                    renderAttachment();
                    nextFile();
                    return;
                }
                stashSelection();
                selectedFile = null;
                extractedDocText = null;
                extractedDataText = null;
                selectedImageBytes = image;
                selectedFormat = AttachmentFormat.JPEG;
                selectedFileName = "image.jpg";
                selectedFileSize = image.length;
                selectedMediaType = "IMAGE";
                renderAttachment();
                nextFile();
            });
            });
            job.attach(running);
        } catch (java.util.concurrent.RejectedExecutionException unavailable) {
            job.release();
            nextFile();
        }
    }

    private void setupClickListeners() {
        binding.etMessage.setFilters(new InputFilter[] { new InputFilter.LengthFilter(ChatContext.MAX_INPUT) });

        binding.templateCapabilities.setOnClickListener(v -> sendTemplate(R.string.msg_prompt_capabilities));
        binding.templateAudio.setOnClickListener(v -> sendTemplate(R.string.msg_prompt_audio));
        binding.templateWebsite.setOnClickListener(v -> sendTemplate(R.string.msg_prompt_website));

        binding.voiceCancel.setOnClickListener(v -> dictation.cancel());
        binding.voiceStop.setOnClickListener(v -> dictation.stop());
        binding.voiceSend.setOnClickListener(v -> {
            if (!dictation.active() || isLoading || !ChatContext.hasText(binding.etMessage.getText().toString())) return;
            dictation.finish();
            binding.btnSend.performClick();
        });
        binding.btnAttach.setOnClickListener(v -> {
            if (dictation != null && dictation.active()) dictation.finish();
            if (!isLoading && !sessionManager.isTemporary())
                toggleAttachmentMenu();
        });

        binding.btnSend.setOnClickListener(v -> {
            if (dictation != null && dictation.active()) {
                dictation.stop();
                return;
            }
            if (isLoading)
                return;
            hideAttachmentMenu();
            String message = binding.etMessage.getText().toString().trim();

            boolean hasMedia = selectedImageBytes != null || selectedFile != null;
            boolean hasTextData = extractedDocText != null || extractedDataText != null;

            if (!ChatContext.hasText(message)) {
                if (!hasMedia && !hasTextData) {
                    if (!sessionManager.isTemporary() && selectedFormat == null && binding.etMessage.length() == 0)
                        requestDictation();
                    return;
                }
                message = "";
            }

            if (!hasMedia && !hasTextData) {
                if (MessageLinks.containsWebAddress(message)) {
                    CruxNotice.makeText(getContext(), getString(R.string.msg_use_link_option), Toast.LENGTH_LONG).show();
                    return;
                }
            }
            send(message, false);
        });

        binding.menuGallery.setOnClickListener(v -> checkPickerCredits(false,
                () -> textDocPermission.checkPermissionsAndOpenGallery()));
        binding.menuDocument.setOnClickListener(v -> checkPickerCredits(false,
                () -> docPermission.checkPermissionsAndOpenPicker()));
        binding.menuAudio.setOnClickListener(v -> checkPickerCredits(true, () ->
                prompt(R.string.menu_audio, R.string.crux_attachment_audio_help, android.R.string.ok,
                        () -> audioPermission.checkPermissionsAndOpenPicker())));
        binding.menuData.setOnClickListener(v -> checkPickerCredits(false,
                () -> dataPermission.checkPermissionsAndOpenPicker()));
        binding.menuCamera.setOnClickListener(v -> checkPickerCredits(false, () -> {
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    requireContext(), android.Manifest.permission.CAMERA)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                openCamera();
            } else {
                cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA);
            }
        }));

        binding.menuLink.setOnClickListener(v -> {
            hideAttachmentMenu();
            showLinkBottomSheet();
        });

        binding.btnRetryChat.setOnClickListener(v -> {
            ChatDelivery delivery = sessionManager.delivery(currentChatId);
            if (historyLoadFailed) loadOldMessages(currentChatId);
            else if (delivery != null) delivery.retry();
        });
        binding.typingDots.setOnClickListener(v -> sessionManager.cancelOrDismiss(currentChatId));
        binding.typingDots.setContentDescription(getString(R.string.status_typing) + ", " + getString(R.string.action_cancel));
        binding.btnCancelChat.setOnClickListener(v -> sessionManager.cancelOrDismiss(currentChatId));
        binding.btnJumpToLatest.setOnClickListener(v -> scrollToBottom());
        binding.btnOlderMessages.setOnClickListener(v -> loadOlderMessages());
        binding.etMessage.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NONE);
        binding.etMessage.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                binding.chatInputCount.setVisibility(text.length() >= ChatContext.MAX_INPUT - 250
                        ? View.VISIBLE : View.GONE);
                binding.chatInputCount.setText(getString(R.string.crux_chat_input_count,
                        text.length(), ChatContext.MAX_INPUT));
            }
            public void afterTextChanged(android.text.Editable text) {
                updateChatTemplates();
            }
        });

        binding.btnNewChat.setOnClickListener(v -> {
            long now = android.os.SystemClock.elapsedRealtime();
            if (lastNewChat != 0 && now - lastNewChat < 500 && adapter.getItemCount() == 0
                    && binding.etMessage.length() == 0 && !savedChatLoading && !historyLoadFailed) return;
            lastNewChat = now;
            startNewChatInternal();
            notifyChat(R.string.new_chat);
        });

        binding.etMessage.setOnClickListener(v -> hideAttachmentMenu());
        binding.etMessage.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus)
                hideAttachmentMenu();
        });

    }

    private void openCamera() {
        if (!isAdded()) return;

        File file;
        try {
            File directory = new File(requireContext().getCacheDir(), "chat-attachments");
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
                throw new java.io.IOException("Camera cache unavailable.");
            }
            file = File.createTempFile("crux-camera-", ".jpg", directory);
        } catch (java.io.IOException | RuntimeException unavailable) {
            CruxNotice.makeText(getContext(), getString(R.string.msg_camera_error), Toast.LENGTH_SHORT).show();
            return;
        }

        Uri target;
        try {
            target = FileProvider.getUriForFile(requireContext(),
                    BuildConfig.APPLICATION_ID + ".fileprovider", file);
        } catch (RuntimeException unavailable) {
            AttachmentInput.delete(file);
            CruxNotice.makeText(getContext(), getString(R.string.msg_camera_error), Toast.LENGTH_SHORT).show();
            return;
        }

        // Store only the app-private path; the FileProvider URI is recreated after recreation.
        getContext().getSharedPreferences("CameraPrefs", Context.MODE_PRIVATE)
                .edit()
                .putString("currentPhotoPath", file.getAbsolutePath())
                .apply();

        try {
            cameraLauncher.launch(target);
        } catch (Exception e) {
            AttachmentInput.delete(file);
            clearStoredCameraFile();
            CruxNotice.makeText(getContext(), getString(R.string.msg_camera_error), Toast.LENGTH_SHORT).show();
        }
    }

    @Nullable
    private File restoreCameraFile() {
        if (!isAdded()) return null;
        String path = requireContext().getSharedPreferences("CameraPrefs", Context.MODE_PRIVATE)
                .getString("currentPhotoPath", null);
        if (path == null || path.isEmpty()) return null;
        File file = new File(path);
        // Never open or delete a path that escaped the app-private attachment cache or does not
        // carry the camera prefix this screen creates.
        if (!file.getName().startsWith("crux-camera-")
                || !AttachmentInput.isOwnedCacheFile(requireContext(), file)) {
            return null;
        }
        if (file.isFile()) return file;
        AttachmentInput.delete(file);
        return null;
    }

    private void clearStoredCameraFile() {
        if (!isAdded()) return;
        requireContext().getSharedPreferences("CameraPrefs", Context.MODE_PRIVATE)
                .edit()
                .remove("currentPhotoPath")
                .apply();
    }

    private void showLinkBottomSheet() {
        LinkBottomSheetFragment bottomSheet = new LinkBottomSheetFragment();
        Bundle args = new Bundle();
        args.putString(LinkBottomSheetFragment.CHAT, currentChatId);
        bottomSheet.setArguments(args);
        bottomSheet.show(getParentFragmentManager(), "LinkBottomSheet");
    }

    private void sendTemplate(@androidx.annotation.StringRes int prompt) {
        if (binding == null || !binding.chatTemplates.isShown() || isLoading) return;
        hideAttachmentMenu();
        hideKeyboard();
        send(getString(prompt), false);
    }

    private void updateChatTemplates() {
        boolean available = !sessionManager.isTemporary() && !isLoading && selectedFormat == null
                && !ChatContext.hasText(binding.etMessage.getText().toString());
        boolean audioShortcut = available && binding.etMessage.length() == 0;
        if (dictation == null || !dictation.active()) {
            binding.btnSend.setImageResource(audioShortcut ? R.drawable.crux_wave : R.drawable.crux_icon_arrow_up);
            binding.btnSend.setContentDescription(getString(audioShortcut ? R.string.crux_dictate : R.string.crux_send_message));
        }
        int visibility = available ? View.VISIBLE : View.GONE;
        binding.conversationArt.setVisibility(visibility);
        if (binding.chatTemplates.getVisibility() != visibility) {
            binding.chatTemplates.setVisibility(visibility);
        }
    }

    private void send(String text, boolean link) {
        FirebaseUser owner = FirebaseAuth.getInstance().getCurrentUser();
        if (binding == null || isLoading || mediaJob != null || currentChatId == null) return;
        if (dictation != null && dictation.active()) dictation.finish();
        if (!Objects.equals(currentChatId, sessionManager.getActiveChatId())) return;
        if (owner == null || owner != screenOwner) {
            CruxNotice.makeText(requireContext(), R.string.error_auth, Toast.LENGTH_SHORT).show();
            return;
        }
        String type = link ? "LINK" : selectedImageBytes != null ? "IMAGE"
                : selectedFile != null ? selectedMediaType
                : extractedDocText != null || extractedDataText != null ? "DOC" : "TEXT";
        if (sessionManager.isTemporary() && !"TEXT".equals(type)) return;
        String content = selectedFileName == null || link || "IMAGE".equals(type) ? text
                : text.isEmpty() ? selectedFileName : text + "\n" + selectedFileName;
        MessageModel message = new MessageModel(UUID.randomUUID().toString(), "user", content, type, Timestamp.now());
        if (!link && selectedFormat != null) {
            message.setFileName(selectedFileName);
            message.setMediaSize(selectedFileSize);
            message.setMediaMime(selectedFormat.mime);
            message.setImage(selectedImageBytes);
        }
        String prompt = text;
        if (link) {
            String origin = com.furkanfidanoglu.cruxaisummarize.util.helpers.WebScraper.origin(okhttp3.HttpUrl.get(text));
            message.setContent(origin);
            message.setContextText("[LINK] " + origin);
        } else if (!"TEXT".equals(type)) {
            message.setContextText(ChatContext.clip(ChatContext.historyText(message), ChatContext.MAX_HISTORY_TEXT));
            String source = extractedDocText != null ? extractedDocText : extractedDataText;
            if (source != null) {
                message.setDocumentText(source);
                int prefix = extractedDocText != null ? R.string.msg_docx_prompt : R.string.msg_data_prompt;
                prompt = ChatContext.prompt(getString(prefix), source, "\n\n" + text);
            }
        }
        java.util.List<ChatDelivery.Part> batch = new java.util.ArrayList<>();
        if (!link && !previousFiles.isEmpty()) {
            batch.addAll(previousFiles);
            batch.add(selection());
            long now = System.currentTimeMillis();
            for (int i = 0; i < batch.size(); i++) {
                MessageModel item = batch.get(i).item;
                item.setTimestamp(new Timestamp(new java.util.Date(now - batch.size() + i)));
                if (i == 0) {
                    String name = "IMAGE".equals(item.getType()) ? "" : item.getFileName();
                    item.setContent(text.isEmpty() ? name : name.isEmpty() ? text : text + "\n" + name);
                }
                item.setContextText(ChatContext.clip(ChatContext.historyText(item), ChatContext.MAX_HISTORY_TEXT));
            }
            message = batch.get(0).item;
            prompt = text;
        }
        boolean single = !link && batch.isEmpty();
        ChatDelivery delivery = new ChatDelivery(requireContext(), owner, currentChatId, !currentChatSaved,
                message, sessionManager.getActiveMessages(), prompt,
                link ? getString(R.string.msg_web_prompt) : null,
                single ? selectedFile : null, single ? selectedFormat : null);
        if (!batch.isEmpty()) delivery.setBatch(batch);
        if (!sessionManager.register(delivery)) {
            CruxNotice.makeText(requireContext(), R.string.system_busy, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!link) {
            previousFiles.clear();
            selectedFile = null;
            resetMediaSelections();
            binding.etMessage.setText("");
        }
        scrollToBottom();
        delivery.start();
    }

    private void startNewChatInternal() {
        microphoneGranted = false;
        microphoneChat = null;
        if (dictation != null) dictation.cancel();
        if (binding == null) return;
        hideAttachmentMenu();
        if (sessionManager.isTemporary()) {
            releaseTemporaryProtection();
            binding.btnAttach.setVisibility(View.VISIBLE);
            binding.etMessage.setSaveEnabled(true);
            binding.etMessage.setHint(R.string.hint_type_message);
            binding.etMessage.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_AUTO);
            binding.etMessage.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NONE);
            binding.chatOpening.setText(R.string.crux_chat_headline);
            binding.greeting.setText(R.string.crux_greeting);
        }
        lastExitPress = 0;
        currentChatId = "chat_" + UUID.randomUUID();
        currentChatSaved = false;
        historyLoadFailed = false;
        savedChatLoading = false;
        loadingOlderMessages = false;
        olderMessagesFailed = false;
        loadVersion++;
        isUserScrollingUp = false;
        sessionManager.setActiveChatId(currentChatId);
        sessionManager.mergeLoadedMessages(java.util.Collections.emptyList());
        if (selectedFormat != null || mediaJob != null || !pendingFiles.isEmpty()) resetMediaSelections();
        if (binding.etMessage.length() > 0) binding.etMessage.setText("");
        if (getArguments() != null) getArguments().remove("chatId");
        renderSession();
    }

    private void renderSession() {
        if (binding == null) return;
        ChatDelivery delivery = sessionManager.delivery(currentChatId);
        List<MessageModel> messages = sessionManager.getActiveMessages();
        if (!messages.isEmpty()) currentChatSaved = !sessionManager.isTemporary();
        String firstPrompt = messages.stream().filter(message -> "user".equals(message.getRole()))
                .map(message -> AttachmentFormat.safeDisplayText(message.getContent()).trim())
                .filter(message -> !message.isEmpty()).findFirst().orElse("");
        androidx.core.view.ViewCompat.setAccessibilityPaneTitle(binding.chatRecyclerView,
                firstPrompt.isEmpty() ? null : ChatContext.clip(firstPrompt.replaceAll("\\s+", " "), 56));
        if (delivery != null) {
            messages.add(delivery.message);
            messages.addAll(delivery.additionalMessages());
            if (delivery.getReply() != null) messages.add(delivery.getReply());
        }
        boolean follow = !isUserScrollingUp;
        boolean rowsChanged = adapter.setMessages(messages);
        renderDeliveryStatus(delivery);
        updateEmptyState();
        // Upload progress and the save acknowledgement can arrive during a reveal.
        // Don't reset the position of an otherwise unchanged, already displayed row.
        if (follow && (rowsChanged || binding.chatRecyclerView.getChildCount() == 0)) scrollToBottom();
        else updateJumpButton();
    }

    private void renderDeliveryStatus(ChatDelivery delivery) {
        ChatDelivery.State state = delivery == null ? null : delivery.getState();
        int progress = delivery == null ? -1 : delivery.getProgress();
        boolean indeterminate = delivery != null && delivery.isProgressIndeterminate();
        boolean waiting = savedChatLoading || state == ChatDelivery.State.PREPARING
                || state == ChatDelivery.State.GENERATING || state == ChatDelivery.State.SAVING;
        boolean determinate = progress >= 0 && !indeterminate;
        boolean typing = state == ChatDelivery.State.GENERATING && !savedChatLoading && !historyLoadFailed;
        binding.typingDots.setVisibility(typing ? View.VISIBLE : View.GONE);
        boolean showProgress = waiting && !typing && state != ChatDelivery.State.SAVING && (determinate || android.animation.ValueAnimator.areAnimatorsEnabled());
        binding.attachmentProgress.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        if (showProgress) {
            binding.attachmentProgress.setIndeterminate(!determinate);
            if (determinate) binding.attachmentProgress.setProgressCompat(progress, false);
        }
        boolean actionable = state == ChatDelivery.State.FAILED || state == ChatDelivery.State.SAVE_FAILED;
        boolean running = state == ChatDelivery.State.PREPARING || state == ChatDelivery.State.GENERATING;
        boolean canceled = state == ChatDelivery.State.CANCELED;
        boolean error = actionable || historyLoadFailed;
        binding.chatStatus.setBackgroundResource(error ? R.drawable.crux_delivery_notice
                : state == ChatDelivery.State.SAVING || canceled ? R.drawable.crux_message_status
                : R.drawable.crux_message_loading);
        binding.chatStatusText.setTextColor(androidx.core.content.ContextCompat.getColor(
                requireContext(), R.color.crux_text));
        binding.chatStatusText.setCompoundDrawablesRelativeWithIntrinsicBounds(error
                ? R.drawable.ic_delivery_notice : 0, 0, 0, 0);
        binding.chatStatusText.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(requireContext(), R.color.crux_danger)));
        if (state == ChatDelivery.State.SAVING) binding.chatStatus.setBackground(null);
        binding.chatStatus.setVisibility(savedChatLoading || historyLoadFailed || (state != null && !typing) ? View.VISIBLE : View.GONE);
        updateConnectionNotice();
        binding.btnRetryChat.setVisibility(actionable || historyLoadFailed ? View.VISIBLE : View.GONE);
        binding.btnCancelChat.setVisibility(running || actionable || canceled ? View.VISIBLE : View.GONE);
        binding.btnCancelChat.setText(running ? R.string.action_cancel : R.string.crux_chat_dismiss);
        int statusLabel = 0;
        if (savedChatLoading) statusLabel = R.string.crux_history_loading;
        else if (historyLoadFailed) statusLabel = R.string.crux_history_load_failed;
        else if (canceled) statusLabel = R.string.crux_chat_canceled;
        else if (state == ChatDelivery.State.PREPARING) statusLabel =
                progress >= 0 ? R.string.crux_attachment_uploading : R.string.crux_chat_preparing;
        else if (state == ChatDelivery.State.GENERATING) statusLabel = R.string.status_typing;
        else if (state == ChatDelivery.State.SAVING) statusLabel = R.string.crux_chat_saving;
        CharSequence statusText = actionable && !savedChatLoading && !historyLoadFailed
                ? delivery.getError() : statusLabel == 0 ? "" : getText(statusLabel);
        if (!android.text.TextUtils.equals(binding.chatStatusText.getText(), statusText)) {
            binding.chatStatusText.setText(statusText);
        }
        setLoadingState(savedChatLoading || historyLoadFailed || delivery != null);
        adapter.setPendingMessage(delivery == null ? null : delivery.message);
    }

    private void loadOldMessages(String chatId) {
        int version = ++loadVersion;
        FragmentTextDocBinding screen = binding;
        FirebaseUser owner = FirebaseAuth.getInstance().getCurrentUser();
        currentChatSaved = true;
        sessionManager.markSavedChat();
        savedChatLoading = true;
        historyLoadFailed = false;
        renderSession();
        dbManager.getMessages(chatId, null, new FirebaseDBManager.MessagesCallback() {
            private boolean current() {
                return screen == binding && version == loadVersion && Objects.equals(chatId, currentChatId)
                        && owner == FirebaseAuth.getInstance().getCurrentUser();
            }

            @Override public void onSuccess(List<MessageModel> messages, ConversationMemory memory, FirebaseDBManager.MessageCursor cursor) {
                if (!current()) return;
                sessionManager.setOlderMessagesCursor(cursor);
                sessionManager.setMemory(memory);
                sessionManager.mergeLoadedMessages(messages);
                savedChatLoading = false;
                renderSession();
            }

            @Override public void onError(String error) {
                if (!current()) return;
                savedChatLoading = false;
                historyLoadFailed = true;
                renderSession();
            }
        });
    }

    private void loadOlderMessages() {
        if (binding == null || loadingOlderMessages || savedChatLoading || historyLoadFailed) return;
        FirebaseDBManager.MessageCursor cursor = sessionManager.getOlderMessagesCursor();
        if (cursor == null) return;
        FragmentTextDocBinding screen = binding;
        FirebaseUser owner = FirebaseAuth.getInstance().getCurrentUser();
        String chatId = currentChatId;
        int version = loadVersion;
        loadingOlderMessages = true;
        olderMessagesFailed = false;
        updateJumpButton();

        dbManager.getMessages(chatId, cursor, new FirebaseDBManager.MessagesCallback() {
            private boolean current() {
                return screen == binding && version == loadVersion && Objects.equals(chatId, currentChatId)
                        && owner == FirebaseAuth.getInstance().getCurrentUser();
            }

            @Override public void onSuccess(List<MessageModel> messages, ConversationMemory memory, FirebaseDBManager.MessageCursor next) {
                if (!current()) return;
                loadingOlderMessages = false;
                LinearLayoutManager layout = (LinearLayoutManager) screen.chatRecyclerView.getLayoutManager();
                int first = layout.findFirstVisibleItemPosition();
                View anchor = layout.findViewByPosition(first);
                int y = anchor == null ? 0 : layout.getDecoratedTop(anchor) - screen.chatRecyclerView.getPaddingTop();
                int previous = sessionManager.getActiveMessages().size();
                boolean keepPosition = first != RecyclerView.NO_POSITION;
                sessionManager.setOlderMessagesCursor(next);
                sessionManager.mergeLoadedMessages(messages);
                if (keepPosition) isUserScrollingUp = true;
                renderSession();
                if (keepPosition) {
                    layout.scrollToPositionWithOffset(first + sessionManager.getActiveMessages().size() - previous, y);
                }
            }

            @Override public void onError(String error) {
                if (!current()) return;
                loadingOlderMessages = false;
                olderMessagesFailed = true;
                updateJumpButton();
            }
        });
    }

    private void resetMediaSelections() {
        pendingFiles.clear();
        for (ChatDelivery.Part part : previousFiles) part.release();
        previousFiles.clear();
        selectedImageBytes = null;
        cancelPendingMediaTask();
        AttachmentInput.delete(selectedFile);
        selectedFile = null;
        selectedFormat = null;
        selectedFileSize = 0;
        selectedMediaType = null;
        selectedFileName = null;
        extractedDocText = null;
        extractedDataText = null;
        mediaVersion++;
        if (binding != null) {
            binding.etMessage.setHint(sessionManager.isTemporary() ? R.string.crux_temporary : R.string.hint_type_message);
            renderAttachment();
        }
    }

    private void toggleAttachmentMenu() {
        if (binding == null)
            return;
        if (binding.layoutAttachments.getVisibility() == View.VISIBLE)
            hideAttachmentMenu();
        else
            showAttachmentMenu();
    }

    private CruxSheet activeSheet;

    private void prompt(int title, int message, int action, Runnable confirm) {
        if (activeSheet != null) activeSheet.dismiss();
        var sheet = new CruxSheet(requireContext(), title, action);
        activeSheet = sheet;
        sheet.add(sheet.text(message, 16, false), 16);
        sheet.setOnDismissListener(d -> { if (activeSheet == sheet) activeSheet = null; });
        sheet.present(confirm);
    }

    private void showAttachmentMenu() {
        if (binding == null)
            return;
        if (binding.etMessage.hasFocus()) {
            hideKeyboard();
            binding.etMessage.clearFocus();
        }
        binding.layoutAttachments.setVisibility(View.VISIBLE);
        binding.btnAttach.setImageResource(R.drawable.crux_chevron_down);
        binding.btnAttach.setContentDescription(getString(R.string.crux_close));
        var menu = binding.layoutAttachments;
        int available = binding.getRoot().getHeight();
        int cap = Math.max(dpToPx(96), available * 45 / 100);
        int width = binding.bottomInputLayout.getWidth();
        if (width > 0) {
            menu.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST));
            menu.getLayoutParams().height = menu.getMeasuredHeight();
        }
        menu.scrollTo(0, 0);
    }

    public boolean dismissAttachmentsOutside(float x, float y) {
        if (binding == null || !binding.layoutAttachments.isShown()) return false;
        var rect = new android.graphics.Rect();
        for (View target : new View[]{binding.layoutAttachments, binding.btnAttach}) {
            if (target.getGlobalVisibleRect(rect) && rect.contains((int) x, (int) y)) return false;
        }
        hideAttachmentMenu();
        return true;
    }

    private void hideAttachmentMenu() {
        ++pickerRequest;
        checkingCredits = false;
        if (binding != null) binding.creditProgress.setVisibility(View.GONE);
        if (binding == null || binding.layoutAttachments.getVisibility() != View.VISIBLE)
            return;

        binding.creditNotice.setVisibility(View.GONE);
        binding.layoutAttachments.setVisibility(View.GONE);

        binding.btnAttach.setImageResource(R.drawable.crux_paperclip);
        binding.btnAttach.setContentDescription(getString(R.string.crux_attach_file));
    }

    private void hideKeyboard() {
        if (getActivity() == null)
            return;
        View view = getActivity().getCurrentFocus();
        if (view != null) {
            InputMethodManager imm = (InputMethodManager) getActivity().getSystemService(Context.INPUT_METHOD_SERVICE);
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private void setLoadingState(boolean loading) {
        if (binding == null)
            return;
        this.isLoading = loading;
        updateChatTemplates();
        binding.btnSend.setEnabled(!loading && mediaJob == null);
        binding.btnAttach.setEnabled(!loading && mediaJob == null);
    }

    private void scrollToBottom() {
        isUserScrollingUp = false;
        updateJumpButton();
        if (binding != null && adapter.getItemCount() > 0) {
            binding.chatRecyclerView.scrollToPosition(adapter.getItemCount() - 1);
            followLatest(binding.chatRecyclerView, 0);
        }
    }

    // Align the last row after layout but before drawing. Never interrupt manual scrolling.
    private void followLatest(RecyclerView list, int lostSpace) {
        if (isUserScrollingUp || adapter.getItemCount() == 0) return;
        androidx.core.view.OneShotPreDrawListener.add(list, () -> {
            if (binding == null || binding.chatRecyclerView != list || isUserScrollingUp
                    || list.getScrollState() != RecyclerView.SCROLL_STATE_IDLE || adapter.getItemCount() == 0) return;
            View last = list.getLayoutManager().findViewByPosition(adapter.getItemCount() - 1);
            // The keyboard can push an entire short row out of the attached children.
            int excess = last == null ? lostSpace : last.getBottom() + list.getPaddingBottom() - list.getHeight();
            if (excess > 0) list.scrollBy(0, excess);
        });
    }

    private void updateJumpButton() {
        if (binding == null) return;
        binding.btnJumpToLatest.setVisibility(
                isUserScrollingUp && binding.chatRecyclerView.canScrollVertically(1) ? View.VISIBLE : View.GONE);
        binding.btnOlderMessages.setVisibility(sessionManager.getOlderMessagesCursor() != null
                && !savedChatLoading && !historyLoadFailed ? View.VISIBLE : View.GONE);
        binding.btnOlderMessages.setEnabled(!loadingOlderMessages);
        binding.btnOlderMessages.setText(loadingOlderMessages ? R.string.crux_history_loading
                : olderMessagesFailed ? R.string.crux_chat_retry : R.string.crux_chat_older);
    }

    private void updateEmptyState() {
        if (binding == null)
            return;
        boolean empty = adapter.getItemCount() == 0 && !savedChatLoading && !historyLoadFailed;
        binding.layoutEmptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.chatRecyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);

    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("pickerChat", pickerChat);
        state.putInt("pickerCredits", pickerCredits);
        if (pickerChat != null && screenOwner != null && pickerChat.equals(currentChatId)
                && !sessionManager.isTemporary()) {
            state.putString("captureOwner", screenOwner.getUid());
            state.putBoolean("captureSaved", currentChatSaved);
        }
        // A back-stack fragment can be saved before its view has been created.
        if (sessionManager != null && !sessionManager.isTemporary() && currentChatId != null)
            state.putString("composerChat", currentChatId);
    }

    @Override public void onViewStateRestored(@Nullable Bundle state) {
        super.onViewStateRestored(state);
        // Android restores EditText after onViewCreated, even if its conversation was deleted.
        if (previousComposerChat != null && !previousComposerChat.equals(currentChatId)) {
            binding.etMessage.setText("");
            binding.etMessage.clearFocus();
        }
        previousComposerChat = null;
    }

    private void requestDictation() {
        if (dictation == null || !isResumed() || isLoading || sessionManager.isTemporary()) return;
        if (dictation.needsConsent()) {
            var target = dictation;
            prompt(R.string.crux_dictate, R.string.crux_speech_notice, R.string.crux_allow_speech, () -> {
                        if (target != dictation || !isResumed() || sessionManager.isTemporary()) return;
                        target.allowProvider();
                        requestDictation();
                    });
        } else if (dictation.available()) {
            microphoneChat = currentChatId;
            microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO);
        }
    }

    private void startGrantedDictation() {
        if (!microphoneGranted || !isResumed()) return;
        microphoneGranted = false;
        String requested = microphoneChat;
        microphoneChat = null;
        if (requested != null && requested.equals(currentChatId) && dictation != null
                && !sessionManager.isTemporary() && !isLoading && selectedFormat == null
                && binding.etMessage.length() == 0) dictation.start();
    }

    @Override public void onResume() {
        super.onResume();
        startGrantedDictation();
    }

    @Override public void onStart() {
        super.onStart();
        connectivity = requireContext().getSystemService(ConnectivityManager.class);
        if (connectivity == null) return;
        connectionCallback = new ConnectivityManager.NetworkCallback() {
            private void changed() {
                if (connectionCallback != this) return;
                connectionHandler.removeCallbacks(showConnectionState);
                connectionHandler.postDelayed(showConnectionState, CONNECTION_SETTLE_MS);
            }
            @Override public void onAvailable(@NonNull Network network) { changed(); }
            @Override public void onLost(@NonNull Network network) { changed(); }
            @Override public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                changed();
            }
        };
        try {
            connectivity.registerDefaultNetworkCallback(connectionCallback, connectionHandler);
            connectionHandler.postDelayed(showConnectionState, CONNECTION_SETTLE_MS);
        } catch (SecurityException | IllegalStateException unavailable) {
            connectionCallback = null;
        }
    }

    private void updateConnectionNotice() {
        if (binding != null) {
            binding.connectionNotice.setVisibility(offline && binding.chatStatus.getVisibility() != View.VISIBLE
                    ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public void onStop() {
        microphoneGranted = false;
        microphoneChat = null;
        if (dictation != null) dictation.cancel();
        lastExitPress = 0;
        if (binding != null && sessionManager.isTemporary()
                && java.util.Objects.equals(currentChatId, sessionManager.getActiveChatId())) startNewChatInternal();
        if (connectionCallback != null) connectivity.unregisterNetworkCallback(connectionCallback);
        connectionCallback = null;
        connectionHandler.removeCallbacks(showConnectionState);
        connectivity = null;
        super.onStop();
        if (adapter != null) adapter.stopPlayback();
    }

    @Override
    public void onDestroyView() {
        ++pickerRequest;
        checkingCredits = false;
        if (activeSheet != null) activeSheet.dismiss();
        activeSheet = null;
        releaseTemporaryProtection();
        if (dictation != null) dictation.cancel();
        dictation = null;
        sessionManager.clearListener(chatListener);
        adapter.setOnReplyGrowth(null);
        binding.chatRecyclerView.setAdapter(null);
        resetMediaSelections();
        mediaExecutor.shutdownNow();
        mediaExecutor = null;
        loadVersion++;
        mediaVersion++;
        binding = null;
        loadingOlderMessages = false;
        olderMessagesFailed = false;
        super.onDestroyView();
    }
}
