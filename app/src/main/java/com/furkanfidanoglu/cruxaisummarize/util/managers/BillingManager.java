package com.furkanfidanoglu.cruxaisummarize.util.managers;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.PurchasesUpdatedListener;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.functions.FirebaseFunctions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class BillingManager implements PurchasesUpdatedListener {
    public static final String PRODUCT_ID_MONTHLY = "premium_monthly";

    private static BillingManager instance;
    private final BillingClient billingClient;
    private final Handler main = new Handler(Looper.getMainLooper());
    private BillingCallback callback;
    private ProductDetails product;
    private ProductDetails.SubscriptionOfferDetails offer;
    private boolean connecting;
    private boolean restorePending;
    private boolean interactiveRestore;
    private FirebaseUser purchaseOwner;

    public interface BillingCallback {
        void onPriceLoaded(String priceText);
        void onPurchaseSuccess();
        void onError(String reason);
    }

    private BillingManager(Context context) {
        billingClient = BillingClient.newBuilder(context)
                .setListener(this)
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .build();
    }

    public static synchronized BillingManager getInstance(Context context) {
        if (instance == null) instance = new BillingManager(context.getApplicationContext());
        return instance;
    }

    public void setCallback(BillingCallback listener) {
        callback = listener;
        connect();
    }

    public void clearCallback(BillingCallback listener) {
        if (callback == listener) callback = null;
    }

    private void connect() {
        if ("demo-crux-p02".equals(com.google.firebase.FirebaseApp.getInstance().getOptions().getProjectId())) {
            report("PLAY_UNAVAILABLE");
            return;
        }
        if (billingClient.isReady()) {
            onReady();
            return;
        }
        if (connecting) return;
        connecting = true;
        billingClient.startConnection(new BillingClientStateListener() {
            @Override
            public void onBillingSetupFinished(BillingResult result) {
                main.post(() -> {
                    connecting = false;
                    if (result.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                        onReady();
                    } else {
                        restorePending = false;
                        interactiveRestore = false;
                        report("PLAY_UNAVAILABLE");
                    }
                });
            }

            @Override
            public void onBillingServiceDisconnected() {
                main.post(() -> {
                    connecting = false;
                    product = null;
                    offer = null;
                    report("PLAY_UNAVAILABLE");
                });
            }
        });
    }

    private void onReady() {
        if (callback != null) loadOffer();
        if (restorePending) {
            boolean notify = interactiveRestore;
            restorePending = false;
            interactiveRestore = false;
            loadPurchases(notify);
        }
    }

    private void loadOffer() {
        BillingCallback listener = callback;
        QueryProductDetailsParams.Product item = QueryProductDetailsParams.Product.newBuilder()
                .setProductId(PRODUCT_ID_MONTHLY).setProductType(BillingClient.ProductType.SUBS).build();
        billingClient.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder()
                .setProductList(Collections.singletonList(item)).build(), (result, details) -> main.post(() -> {
            if (listener != callback) return;
            product = null;
            offer = null;
            if (result.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                for (ProductDetails candidate : details.getProductDetailsList()) {
                    if (!PRODUCT_ID_MONTHLY.equals(candidate.getProductId())
                            || candidate.getSubscriptionOfferDetails() == null) continue;
                    for (ProductDetails.SubscriptionOfferDetails option : candidate.getSubscriptionOfferDetails()) {
                        List<ProductDetails.PricingPhase> phases = option.getPricingPhases().getPricingPhaseList();
                        if (option.getOfferId() != null || option.getOfferToken().isEmpty() || phases.size() != 1) continue;
                        ProductDetails.PricingPhase phase = phases.get(0);
                        if (!"P1M".equals(phase.getBillingPeriod())
                                || phase.getRecurrenceMode() != ProductDetails.RecurrenceMode.INFINITE_RECURRING) continue;
                        product = candidate;
                        offer = option;
                        if (listener != null) listener.onPriceLoaded(phase.getFormattedPrice());
                        return;
                    }
                }
            }
            report("OFFER_UNAVAILABLE");
        }));
    }

    public void launchPurchaseFlow(Activity activity) {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null || !billingClient.isReady() || product == null || offer == null) {
            report("OFFER_UNAVAILABLE");
            return;
        }
        BillingFlowParams.ProductDetailsParams params = BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(product).setOfferToken(offer.getOfferToken()).build();
        purchaseOwner = user;
        BillingResult result = billingClient.launchBillingFlow(activity, BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(Collections.singletonList(params))
                .setObfuscatedAccountId(accountId(user.getUid())).build());
        if (result.getResponseCode() != BillingClient.BillingResponseCode.OK) {
            purchaseOwner = null;
            report("UNAVAILABLE");
        }
    }

    private static String accountId(String uid) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(uid.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte value : bytes) result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Override
    public void onPurchasesUpdated(BillingResult result, List<Purchase> purchases) {
        main.post(() -> handlePurchasesUpdated(result, purchases));
    }

    private void handlePurchasesUpdated(BillingResult result, List<Purchase> purchases) {
        FirebaseUser owner = purchaseOwner;
        purchaseOwner = null;
        if (owner == null) {
            if (result.getResponseCode() == BillingClient.BillingResponseCode.OK) checkSubscriptionStatus();
            return;
        }
        if (owner != FirebaseAuth.getInstance().getCurrentUser()) return;
        if (result.getResponseCode() == BillingClient.BillingResponseCode.OK && purchases != null) {
            verifyPurchases(owner, purchases, true);
        } else if (result.getResponseCode() == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
            restorePurchases();
        } else {
            report(result.getResponseCode() == BillingClient.BillingResponseCode.USER_CANCELED
                    ? "CANCELED" : "UNAVAILABLE");
        }
    }

    public void restorePurchases() {
        restorePending = true;
        interactiveRestore = true;
        connect();
    }

    public void checkSubscriptionStatus() {
        if (FirebaseAuth.getInstance().getCurrentUser() == null) return;
        restorePending = true;
        connect();
    }

    private void loadPurchases(boolean interactive) {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) return;
        billingClient.queryPurchasesAsync(QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.SUBS).build(), (result, purchases) -> main.post(() -> {
            if (user != FirebaseAuth.getInstance().getCurrentUser()) return;
            if (result.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                verifyPurchases(user, purchases, interactive);
            } else if (interactive) {
                report("UNAVAILABLE");
            }
        }));
    }

    private void verifyPurchases(FirebaseUser owner, List<Purchase> purchases, boolean interactive) {
        for (Purchase purchase : purchases) {
            if (!purchase.getProducts().contains(PRODUCT_ID_MONTHLY)) continue;
            if (purchase.getPurchaseState() == Purchase.PurchaseState.PENDING) {
                if (interactive) report("PENDING");
                continue;
            }
            if (purchase.getPurchaseState() != Purchase.PurchaseState.PURCHASED) continue;
            FirebaseFunctions.getInstance().getHttpsCallable("verifyCruxSubscription")
                    .call(Collections.singletonMap("purchaseToken", purchase.getPurchaseToken()))
                    .addOnSuccessListener(result -> {
                        if (owner != FirebaseAuth.getInstance().getCurrentUser()) return;
                        if (result.getData() instanceof Map) {
                            Map<?, ?> data = (Map<?, ?>) result.getData();
                            if (Boolean.TRUE.equals(data.get("pending"))) {
                                if (interactive) report("PENDING");
                            } else if ("premium".equals(data.get("state"))) {
                                if (callback != null) callback.onPurchaseSuccess();
                            } else if (interactive) report("NO_PURCHASE");
                        }
                    })
                    .addOnFailureListener(error -> {
                        if (owner != FirebaseAuth.getInstance().getCurrentUser()) return;
                        if ("PLAY_ACCOUNT_LINK_REQUIRED".equals(error.getMessage())
                                || "PLAY_ACCOUNT_MISMATCH".equals(error.getMessage())) {
                            report("CHECK_ACCOUNT");
                        } else if (interactive) report("VERIFY_FAILED");
                    });
            return;
        }
        if (interactive && purchases.stream().noneMatch(p -> p.getProducts().contains(PRODUCT_ID_MONTHLY)
                && p.getPurchaseState() == Purchase.PurchaseState.PENDING)) report("NO_PURCHASE");
    }

    private void report(String reason) {
        if (callback != null) callback.onError(reason);
    }
}
