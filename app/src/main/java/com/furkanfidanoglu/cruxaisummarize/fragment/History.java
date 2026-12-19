package com.furkanfidanoglu.cruxaisummarize.fragment;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.adapter.HistoryAdapter;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.databinding.FragmentHistoryBinding;
import com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager; // 🔥 BU IMPORT EKLENDİ
import com.google.firebase.auth.FirebaseAuth;

import java.util.ArrayList;
import java.util.List;

public class History extends Fragment {

    private FragmentHistoryBinding binding;
    private HistoryAdapter adapter;
    private com.google.firebase.auth.FirebaseUser owner;
    private com.google.firebase.firestore.DocumentSnapshot pageCursor;
    private int pageRequest;
    private boolean pageLoading;
    private boolean deleting;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = FragmentHistoryBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        owner = FirebaseAuth.getInstance().getCurrentUser();
        pageCursor = null;
        pageLoading = false;
        deleting = false;
        binding.historyStatus.setOnClickListener(v -> loadHistoryFromFirebase());

        binding.startFromHistory.setOnClickListener(v -> {
            v.setEnabled(false);
            CruxNotice.makeText(requireContext(), R.string.new_chat, android.widget.Toast.LENGTH_SHORT).show();
            SessionManager.getInstance().setActiveChatId(null);
            Navigation.findNavController(v).navigate(R.id.action_nav_history_to_nav_text);
        });
        setupRecyclerView();
        SessionManager.getInstance().observeSaved(savedReply);
        binding.btnDeleteAll.setVisibility(View.GONE);

        binding.btnDeleteAll.setOnClickListener(v -> showDeleteAllConfirmationDialog());

        com.google.android.gms.tasks.Task<Void> clearing = FirebaseDBManager.getInstance().pendingClear(owner);
        if (clearing == null) loadHistoryFromFirebase();
        else {
            deleting = true;
            updateEmptyState(true);
            FragmentHistoryBinding screen = binding;
            clearing.addOnCompleteListener(done -> {
                if (binding != screen || !currentAccount()) return;
                deleting = false;
                if (!done.isSuccessful()) reconcileAfterFailure();
                else loadHistoryFromFirebase();
            });
        }
    }

    private void reconcileAfterFailure() {
        deleting = false;
        pageCursor = null;
        adapter.setList(new ArrayList<>());
        CruxNotice.makeText(requireContext(), R.string.error_unknown, Toast.LENGTH_SHORT).show();
        loadHistoryFromFirebase();
    }

    private final java.util.function.BiConsumer<String, MessageModel> savedReply = (id, reply) -> {
        if (binding == null || !currentAccount()) return;
        adapter.showSaved(FirebaseDBManager.historyPreview(id, reply));
        updateEmptyState(false);
    };

    private void setupRecyclerView() {
        adapter = new HistoryAdapter(
                item -> {
                    if (deleting || !currentAccount()) return;
                    Bundle bundle = new Bundle();
                    bundle.putString("chatId", item.getId());
                    Navigation.findNavController(requireView()).navigate(R.id.action_nav_history_to_nav_text, bundle);
                },
                item -> showSingleDeleteDialog(item) // Uzun basınca sil
        );

        binding.rvHistory.setLayoutManager(new LinearLayoutManager(getContext()));
        binding.rvHistory.setAdapter(adapter);
        binding.rvHistory.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull androidx.recyclerview.widget.RecyclerView list, int dx, int dy) {
                if (dy > 0 && !list.canScrollVertically(1) && pageCursor != null) loadHistoryFromFirebase();
            }
        });
    }

    private android.app.Dialog deleteDialog;

    private void showSingleDeleteDialog(MessageModel item) {
        confirmDeletion(item);
    }

    private void confirmDeletion(@androidx.annotation.Nullable MessageModel item) {
        if (binding == null || deleting || !currentAccount() || deleteDialog != null) return;
        boolean all = item == null;
        var dialog = new android.app.Dialog(requireContext());
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.crux_delete_chat);
        var window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        var metrics = getResources().getDisplayMetrics();
        int width = binding.getRoot().getWidth();
        if (width <= 0) width = metrics.widthPixels;
        window.setLayout(Math.min(Math.round(382 * metrics.density), width - Math.round(44 * metrics.density)),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        window.setDimAmount(all ? .52f : .40f);
        android.widget.TextView title = dialog.findViewById(R.id.deleteTitle);
        android.widget.TextView message = dialog.findViewById(R.id.deleteMessage);
        android.widget.Button cancel = dialog.findViewById(android.R.id.button2);
        android.widget.Button confirm = dialog.findViewById(android.R.id.button1);
        title.setText(all ? R.string.dialog_delete_all_title : R.string.dialog_delete_chat_title);
        androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
        dialog.setTitle(title.getText());
        message.setText(all ? R.string.dialog_delete_all_msg : R.string.dialog_delete_chat_msg);
        confirm.setText(all ? R.string.action_delete_all : R.string.action_delete);
        android.widget.LinearLayout actions = dialog.findViewById(R.id.deleteActions);
        int available = width - Math.round(92 * metrics.density);
        float needed = Math.max(confirm.getPaint().measureText(confirm.getText().toString()),
                cancel.getPaint().measureText(cancel.getText().toString()));
        if (needed * 2 + 48 * metrics.density > Math.min(available, 334 * metrics.density)) {
            actions.setOrientation(android.widget.LinearLayout.VERTICAL);
            for (android.widget.Button button : new android.widget.Button[]{cancel, confirm}) {
                var params = new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                if (button == confirm) params.topMargin = Math.round(8 * metrics.density);
                button.setLayoutParams(params);
            }
        }
        if (all) {
            android.widget.ImageView icon = dialog.findViewById(R.id.deleteArt);
            icon.setImageResource(R.drawable.crux_delete_stack);
        }
        cancel.setOnClickListener(v -> dialog.cancel());
        confirm.setOnClickListener(v -> {
            if (deleteDialog != dialog || !isResumed()) return;
            dialog.dismiss();
            if (all) performDeleteAll();
            else performSingleDelete(item);
        });
        dialog.setOnDismissListener(d -> { if (deleteDialog == dialog) deleteDialog = null; });
        deleteDialog = dialog;
        dialog.show();
        cancel.setFocusableInTouchMode(true);
        cancel.requestFocus();
        cancel.setOnFocusChangeListener((v, focused) -> {
            if (!focused) v.setFocusableInTouchMode(false);
        });
    }

    private void performSingleDelete(MessageModel item) {
        if (binding == null || !currentAccount() || deleting) return;
        deleting = true;
        pageRequest++;
        pageLoading = false;
        binding.historyProgress.setVisibility(View.GONE);
        SessionManager session = SessionManager.getInstance();
        session.abandon(item.getId());
        // Back can restore the composer while Firestore is still deleting the messages.
        if (item.getId().equals(session.getActiveChatId())) session.setActiveChatId(null);
        FragmentHistoryBinding screen = binding;
        CruxNotice.makeText(requireContext(), R.string.crux_deleting_chat, Toast.LENGTH_SHORT).show();
        adapter.removeItem(item);
        if (adapter.getItemCount() == 0) updateEmptyState(pageCursor == null);
        FirebaseDBManager.getInstance().deleteChat(item.getId(), new FirebaseDBManager.DeleteCallback() {
            @Override
            public void onSuccess() {
                if (!currentAccount()) return;
                String activeChatId = SessionManager.getInstance().getActiveChatId();
                if (activeChatId != null && activeChatId.equals(item.getId())) {
                    SessionManager.getInstance().setActiveChatId(null);
                }
                if (binding != screen) return;

                deleting = false;
                CruxNotice.makeText(getContext(), getString(R.string.msg_chat_deleted), Toast.LENGTH_SHORT).show();

                if (adapter.getItemCount() == 0) {
                    if (pageCursor == null) updateEmptyState(true);
                    else loadHistoryFromFirebase();
                }
            }

            @Override
            public void onError(String error) {
                if (binding != screen || !currentAccount()) return;
                reconcileAfterFailure();
            }
        });
    }

    private void showDeleteAllConfirmationDialog() {
        confirmDeletion(null);
    }

    private void performDeleteAll() {
        if (binding == null || !currentAccount() || deleting) return;
        deleting = true;
        pageRequest++;
        pageLoading = false;
        binding.historyProgress.setVisibility(View.GONE);
        SessionManager.getInstance().clearSession();
        FragmentHistoryBinding screen = binding;
        CruxNotice.makeText(getContext(), getString(R.string.msg_deleting_all), Toast.LENGTH_SHORT).show();

        com.google.firebase.firestore.DocumentSnapshot previousCursor = pageCursor;
        pageCursor = null;
        screen.historyStatus.setVisibility(View.GONE);
        List<MessageModel> previous = adapter.takeAll();
        updateEmptyState(true);
        FirebaseDBManager.getInstance().deleteAllHistory(new FirebaseDBManager.DeleteCallback() {
            @Override public void onNotStarted() {
                if (binding != screen || !currentAccount()) return;
                deleting = false;
                pageCursor = previousCursor;
                adapter.appendPage(previous);
                updateEmptyState(adapter.getItemCount() == 0);
                CruxNotice.makeText(requireContext(), R.string.error_unknown, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onSuccess() {
                if (binding != screen || !currentAccount()) return;

                deleting = false;
                updateEmptyState(adapter.getItemCount() == 0);
            }

            @Override
            public void onError(String error) {
                if (binding != screen || !currentAccount()) return;
                reconcileAfterFailure();
            }
        });
    }

    private void loadHistoryFromFirebase() {
        if (binding == null || pageLoading || deleting) return;
        FragmentHistoryBinding screen = binding;
        if (owner == null) {
            updateEmptyState(true);
            return;
        }
        pageLoading = true;
        int request = ++pageRequest;
        boolean hasRows = adapter.getItemCount() > 0;
        screen.historyStatus.setEnabled(false);
        screen.historyStatus.setVisibility(hasRows ? View.GONE : View.VISIBLE);
        screen.historyStatus.setText(R.string.crux_history_loading);
        screen.historyProgress.setVisibility(android.animation.ValueAnimator.areAnimatorsEnabled()
                ? View.VISIBLE : View.GONE);
        screen.layoutEmptyHistory.setVisibility(View.GONE);

        FirebaseDBManager.getInstance().getUserChats(pageCursor, new FirebaseDBManager.ChatListCallback() {
            @Override public void onSuccess(List<MessageModel> chats,
                    com.google.firebase.firestore.DocumentSnapshot next) {
                if (binding != screen || request != pageRequest || !currentAccount()) return;
                pageLoading = false;
                screen.historyProgress.setVisibility(View.GONE);
                pageCursor = next;
                screen.historyStatus.setVisibility(View.GONE);
                adapter.appendPage(chats);
                updateEmptyState(adapter.getItemCount() == 0 && next == null);
                if (next != null && !screen.rvHistory.canScrollVertically(1)) {
                    screen.rvHistory.post(() -> {
                        if (binding == screen && !screen.rvHistory.canScrollVertically(1)) loadHistoryFromFirebase();
                    });
                }
            }

            @Override public void onError(String error) {
                if (binding != screen || request != pageRequest || !currentAccount()) return;
                pageLoading = false;
                screen.historyProgress.setVisibility(View.GONE);
                screen.historyStatus.setEnabled(true);
                screen.historyStatus.setVisibility(View.VISIBLE);
                screen.historyStatus.setText(R.string.crux_history_list_load_failed);
                if (adapter.getItemCount() == 0) {
                    screen.layoutEmptyHistory.setVisibility(View.VISIBLE);
                    screen.emptyHistoryTitle.setText(R.string.new_chat);
                    screen.emptyHistoryDescription.setVisibility(View.GONE);
                }
            }
        });
    }

    private boolean currentAccount() {
        com.google.firebase.auth.FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        return owner != null && owner == user;
    }

    private void updateEmptyState(boolean isEmpty) {
        if (isEmpty) {
            binding.emptyHistoryTitle.setText(R.string.history_empty_title);
            binding.emptyHistoryDescription.setVisibility(View.VISIBLE);
            binding.layoutEmptyHistory.setVisibility(View.VISIBLE); // Boş resmi göster
            binding.rvHistory.setVisibility(View.GONE);             // Listeyi gizle

            binding.btnDeleteAll.setVisibility(View.GONE);

        } else {
            // Liste DOLU ise:
            binding.layoutEmptyHistory.setVisibility(View.GONE);    // Boş resmi gizle
            binding.rvHistory.setVisibility(View.VISIBLE);          // Listeyi göster

            binding.btnDeleteAll.setVisibility(adapter.getItemCount() > 0 ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public void onDestroyView() {
        SessionManager.getInstance().stopObservingSaved(savedReply);
        if (deleteDialog != null) deleteDialog.dismiss();
        deleteDialog = null;
        pageRequest++;
        binding.rvHistory.setAdapter(null);
        binding = null;
        super.onDestroyView();
    }
}
