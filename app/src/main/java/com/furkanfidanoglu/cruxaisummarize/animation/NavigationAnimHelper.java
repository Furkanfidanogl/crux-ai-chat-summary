package com.furkanfidanoglu.cruxaisummarize.animation;

import android.view.View;
import androidx.navigation.NavController;
import androidx.navigation.NavOptions;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.google.android.material.bottomnavigation.BottomNavigationView;

public class NavigationAnimHelper {

    private static int getTabIndex(int menuItemId) {
        if (menuItemId == R.id.nav_history) return 0;
        if (menuItemId == R.id.nav_text) return 1;
        if (menuItemId == R.id.nav_profile) return 2;
        return 1;
    }

    public static void setupWithAnimations(BottomNavigationView bottomNav, NavController navController) {

        bottomNav.setOnItemSelectedListener(item -> {
            if (navController.getCurrentDestination() == null) return false;
            int currentId = navController.getCurrentDestination().getId();
            if (item.getItemId() == currentId) {
                return true;
            }

            NavOptions.Builder navBuilder = new NavOptions.Builder()
                    .setLaunchSingleTop(true)
                    .setRestoreState(true)
                    .setPopUpTo(navController.getGraph().getStartDestinationId(), false, true);

            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                boolean rtl = bottomNav.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                boolean towardEnd = getTabIndex(item.getItemId()) > getTabIndex(currentId);
                boolean fromRight = towardEnd != rtl;
                navBuilder.setEnterAnim(fromRight ? R.anim.slide_in_right : R.anim.slide_in_left)
                        .setExitAnim(fromRight ? R.anim.slide_out_left : R.anim.slide_out_right)
                        .setPopEnterAnim(fromRight ? R.anim.slide_in_left : R.anim.slide_in_right)
                        .setPopExitAnim(fromRight ? R.anim.slide_out_right : R.anim.slide_out_left);
            }

            navController.navigate(item.getItemId(), null, navBuilder.build());

            return true;
        });

        navController.addOnDestinationChangedListener((controller, destination, arguments) -> {
            if (destination.getId() == R.id.plans) {
                bottomNav.setVisibility(View.GONE);
            } else {
                bottomNav.setVisibility(View.VISIBLE);

                android.view.MenuItem item = bottomNav.getMenu().findItem(destination.getId());
                if (item != null && !item.isChecked()) item.setChecked(true);
            }
        });
    }
}