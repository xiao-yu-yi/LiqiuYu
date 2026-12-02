package io.liuqiuyu.app;

import android.app.Activity;
import android.view.View;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;

/** Main settings pages share an Activity, so their back transition follows the gesture here. */
final class ThemeBack {
    static void install(Activity activity, boolean enabled, Runnable navigateBack) {
        var dispatcher = activity.getOnBackInvokedDispatcher();
        if (!enabled) {
            dispatcher.registerOnBackInvokedCallback(0, navigateBack::run);
            return;
        }
        dispatcher.registerOnBackInvokedCallback(0, new OnBackAnimationCallback() {
            final View content = activity.findViewById(android.R.id.content);
            private void progress(float fraction) {
                float scale = 1f - .06f * fraction;
                content.setScaleX(scale);
                content.setScaleY(scale);
            }
            @Override public void onBackProgressed(BackEvent event) { progress(event.getProgress()); }
            @Override public void onBackCancelled() { progress(0); }
            @Override public void onBackInvoked() { progress(0); navigateBack.run(); }
        });
    }
}