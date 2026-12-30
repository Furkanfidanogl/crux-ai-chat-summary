package com.furkanfidanoglu.cruxaisummarize.fragment;

import com.furkanfidanoglu.cruxaisummarize.network.AppVerification;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.Navigation;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.databinding.FragmentPlansBinding;
import com.furkanfidanoglu.cruxaisummarize.network.CruxUsage;
import com.furkanfidanoglu.cruxaisummarize.util.managers.BillingManager;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

public class Plans extends Fragment {
    private FragmentPlansBinding binding;
    private BillingManager billingManager;
    private BillingManager.BillingCallback billingCallback;
    private CruxUsage usage;
    private boolean priceReady;
    private boolean billingBusy;
    private boolean checkAccount;
    private int usageRequest;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        if (getActivity() instanceof com.furkanfidanoglu.cruxaisummarize.view.HomeActivity)
            binding = ((com.furkanfidanoglu.cruxaisummarize.view.HomeActivity) requireActivity()).takePreparedPlans();
        if (binding == null) binding = FragmentPlansBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        FragmentPlansBinding screen = binding;
        usage = null;
        priceReady = false;
        billingManager = BillingManager.getInstance(requireContext());
        billingCallback = new BillingManager.BillingCallback() {
            @Override
            public void onPriceLoaded(String price) {
                screen.getRoot().post(() -> {
                    if (binding != screen) return;
                    priceReady = true;
                    screen.tvPrice.setText(getString(R.string.crux_monthly_price, price));
                    renderControls();
                });
            }

            @Override
            public void onPurchaseSuccess() {
                screen.getRoot().post(() -> {
                    if (binding != screen) return;
                    checkAccount = false;
                    finishBilling(R.string.crux_purchase_verified);
                    loadUsage();
                });
            }

            @Override
            public void onError(String reason) {
                screen.getRoot().post(() -> {
                    if (binding != screen) return;
                    switch (reason) {
                        case "OFFER_UNAVAILABLE":
                            priceReady = false;
                            screen.tvPrice.setText(R.string.crux_price_unavailable);
                            finishBilling(0);
                            break;
                        case "PLAY_UNAVAILABLE":
                            priceReady = false;
                            screen.tvPrice.setText(R.string.crux_price_unavailable);
                            finishBilling(billingBusy ? R.string.crux_purchase_unavailable : 0);
                            break;
                        case "PENDING":
                            finishBilling(R.string.crux_purchase_pending);
                            break;
                        case "CHECK_ACCOUNT":
                            checkAccount = true;
                            finishBilling(R.string.crux_restore_account);
                            break;
                        case "NO_PURCHASE":
                            checkAccount = false;
                            finishBilling(R.string.crux_no_purchase);
                            break;
                        case "CANCELED":
                            finishBilling(0);
                            break;
                        default:
                            finishBilling(R.string.crux_purchase_unavailable);
                    }
                });
            }
        };
        screen.btnRestore.setEnabled(false);
        screen.btnUpgrade.setEnabled(false);
        binding.btnClose.setOnClickListener(v -> Navigation.findNavController(v).navigateUp());
        binding.btnUpgrade.setOnClickListener(v -> {
            startBilling();
            billingManager.launchPurchaseFlow(requireActivity());
        });
        binding.btnRestore.setOnClickListener(v -> {
            startBilling();
            billingManager.restorePurchases();
        });
        binding.tvCancel.setOnClickListener(v -> openSubscriptions());
        binding.tvFreeLimit.setText(getString(R.string.crux_daily_credits, 10));
        binding.tvPremiumLimit.setText(highlightCredits(30));
        screen.tvUsage.setEnabled(false);
        screen.tvUsage.setOnClickListener(v -> loadUsage());
        screen.getRoot().post(() -> {
            if (binding != screen) return;
            billingManager.setCallback(billingCallback);
            billingManager.checkSubscriptionStatus();
            loadUsage();
        });
    }

    private void startBilling() {
        billingBusy = true;
        binding.tvBillingStatus.setText(R.string.crux_billing_checking);
        binding.tvBillingStatus.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0);
        binding.tvBillingStatus.setVisibility(View.VISIBLE);
        binding.tvBillingStatus.setBackgroundResource(R.drawable.crux_message_loading);
        binding.tvBillingStatus.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.crux_text));
        binding.billingProgress.setVisibility(android.animation.ValueAnimator.areAnimatorsEnabled()
                ? View.VISIBLE : View.GONE);
        renderControls();
    }

    private void finishBilling(int status) {
        billingBusy = false;
        binding.billingProgress.setVisibility(View.GONE);
        binding.tvBillingStatus.setVisibility(status == 0 ? View.GONE : View.VISIBLE);
        if (status != 0) {
            binding.tvBillingStatus.setText(status);
            boolean error = status == R.string.crux_purchase_unavailable || status == R.string.crux_restore_account;
            boolean pending = status == R.string.crux_purchase_pending;
            binding.tvBillingStatus.setBackgroundResource(error ? R.drawable.crux_message_error
                    : pending ? R.drawable.crux_message_loading : R.drawable.crux_message_status);
            int icon = error ? android.R.drawable.ic_dialog_alert
                    : status == R.string.crux_purchase_verified ? R.drawable.crux_icon_check : 0;
            binding.tvBillingStatus.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
            binding.tvBillingStatus.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                    androidx.core.content.ContextCompat.getColor(requireContext(),
                            error ? R.color.crux_danger : R.color.crux_accent)));
            binding.tvBillingStatus.setCompoundDrawablePadding(
                    getResources().getDimensionPixelSize(R.dimen.crux_status_icon_gap));
            binding.tvBillingStatus.setTextColor(androidx.core.content.ContextCompat.getColor(
                    requireContext(), error ? R.color.crux_danger : R.color.crux_text));
        }
        renderControls();
    }

    private void loadUsage() {
        FragmentPlansBinding screen = binding;
        FirebaseAuth auth = FirebaseAuth.getInstance();
        FirebaseUser account = auth.getCurrentUser();
        int request = ++usageRequest;
        usage = null;
        renderControls();
        screen.usagePanel.setVisibility(account == null ? View.GONE : View.VISIBLE);
        if (account == null) {
            screen.tvUsage.setText(R.string.crux_usage_unavailable);
            return;
        }
        screen.tvUsage.setEnabled(false);
        screen.tvUsage.setText(R.string.crux_billing_checking);
        CruxUsage.load(account).addOnCompleteListener(task -> {
            if (binding != screen || request != usageRequest || account != auth.getCurrentUser()) return;
            screen.tvUsage.setEnabled(true);
            if (task.isSuccessful()) {
                usage = task.getResult();
                screen.tvUsage.setText(getString(R.string.crux_plan_usage,
                        getString(usage.premium ? R.string.label_plan_premium : R.string.label_plan_free),
                        usage.remaining, usage.limit));
                screen.tvFreeLimit.setText(getString(R.string.crux_daily_credits, usage.freeLimit));
                screen.tvPremiumLimit.setText(highlightCredits(usage.premiumLimit));
            } else {
                screen.tvUsage.setText(AppVerification.message(task.getException(), R.string.crux_usage_unavailable));
                screen.tvFreeLimit.setText(getString(R.string.crux_daily_credits, 10));
                screen.tvPremiumLimit.setText(highlightCredits(30));
            }
            renderControls();
        });
    }

    private void renderControls() {
        // Unknown or failed entitlement checks must never advertise a purchase.
        boolean offer = usage != null && !usage.premium && !checkAccount;
        binding.btnUpgrade.setEnabled(offer && !billingBusy && priceReady);
        binding.btnUpgrade.setVisibility(offer ? View.VISIBLE : View.GONE);
        binding.tvPrice.setVisibility(offer ? View.VISIBLE : View.GONE);
        binding.btnRestore.setEnabled(!billingBusy);
    }

    private void openSubscriptions() {
        Uri url = Uri.parse("https://play.google.com/store/account/subscriptions").buildUpon()
                .appendQueryParameter("sku", BillingManager.PRODUCT_ID_MONTHLY)
                .appendQueryParameter("package", requireContext().getPackageName()).build();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, url));
        } catch (ActivityNotFoundException error) {
            finishBilling(R.string.crux_purchase_unavailable);
        }
    }

    @Override
    public void onDestroyView() {
        billingManager.clearCallback(billingCallback);
        billingCallback = null;
        binding = null;
        usage = null;
        priceReady = false;
        billingBusy = false;
        checkAccount = false;
        super.onDestroyView();
    }

    private CharSequence highlightCredits(int credits) {
        var label = new android.text.SpannableString(getString(R.string.crux_daily_credits, credits));
        var digits = java.util.regex.Pattern.compile("\\p{Nd}+").matcher(label);
        if (digits.find()) {
            float size = getResources().getConfiguration().fontScale > 1.25f ? 1.35f : 2.1f;
            label.setSpan(new android.text.style.RelativeSizeSpan(size), digits.start(), digits.end(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            label.setSpan(new android.text.style.ForegroundColorSpan(0xFFFFEBB9), digits.start(), digits.end(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return label;
    }
}
