package app.demusic;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.animation.PathInterpolator;

import java.util.WeakHashMap;

/** Open/close animation of the floating windows: grow from the edge the window is anchored to. */
public final class MenuFx {
    private static final float BLUR_CLOSE_MAX = 14f;
    private static final float BLUR_FAB_CLOSE = 8f;
    private static final float BLUR_FAB_OPEN = 10f;
    private static final float BLUR_OPEN_MAX = 20f;
    private static final float BLUR_STEP = 4f;
    private static final PathInterpolator OPEN_EASE = new PathInterpolator(0.2f, 1.25f, 0.35f, 1f);
    private static final PathInterpolator CLOSE_EASE = new PathInterpolator(0.4f, 0f, 1f, 1f);
    private static final WeakHashMap<View, ValueAnimator> BLUR_ANIMS = new WeakHashMap<>();
    private static final WeakHashMap<View, Runnable> PENDING_OPEN = new WeakHashMap<>();
    private static final WeakHashMap<View, Float> APPLIED_BLUR = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> FROM_BOTTOM = new WeakHashMap<>();

    private MenuFx() {
    }

    /** Remember the anchor edge for the next openMenu(view, fab). */
    static void anchor(View view, boolean fromBottom) {
        FROM_BOTTOM.put(view, fromBottom);
    }

    static void applyBlur(View view, float f) {
        if (view == null || Build.VERSION.SDK_INT < 31) return;
        if (f < 0.5f) {
            view.setRenderEffect(null);
        } else {
            view.setRenderEffect(RenderEffect.createBlurEffect(0.35f * f, f, Shader.TileMode.DECAL));
        }
    }

    private static void applyBlurQ(View view, float f) {
        float r = Math.round(f / BLUR_STEP) * BLUR_STEP;
        Float applied = APPLIED_BLUR.get(view);
        if (applied == null || applied != r) {
            APPLIED_BLUR.put(view, r);
            applyBlur(view, r);
        }
    }

    private static void cancelPendingOpen(View view) {
        Runnable r = PENDING_OPEN.remove(view);
        if (r != null) view.removeCallbacks(r);
    }

    public static void closeMenu(final View view, View fab) {
        if (view == null) return;
        view.setClickable(false);
        view.setFocusable(false);
        cancelPendingOpen(view);
        boolean wasVisible = view.getVisibility() == View.VISIBLE;
        view.animate().cancel();
        if (!wasVisible) {
            resetClosed(view);
        } else {
            boolean fromBottom = Boolean.TRUE.equals(FROM_BOTTOM.get(view));
            view.setPivotX(view.getWidth() / 2f);
            view.setPivotY(fromBottom ? view.getHeight() : 0f);
            float out = (fromBottom ? 1 : -1) * view.getResources().getDisplayMetrics().density * 24f;
            view.animate().scaleX(0.92f).scaleY(0.92f).alpha(0f).translationY(out).setDuration(200L).setInterpolator(CLOSE_EASE).withEndAction(() -> resetClosed(view)).start();
        }
        if (fab != null) {
            motionBlur(fab, BLUR_FAB_CLOSE, 0f, 140L, 0L);
            fab.animate().cancel();
            fab.animate().rotation(0f).setDuration(180L).start();
        }
    }

    private static void resetClosed(View view) {
        view.setVisibility(View.GONE);
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.setAlpha(1f);
        view.setTranslationY(0f);
        applyBlur(view, 0f);
    }

    private static void startOpen(View view, View fab, boolean fromBottom) {
        PENDING_OPEN.remove(view);
        if (view.getVisibility() != View.VISIBLE) return;
        view.setPivotX(view.getWidth() / 2f);
        view.setPivotY(fromBottom ? view.getHeight() : 0f);
        view.setScaleX(0.9f);
        view.setScaleY(0.9f);
        view.setTranslationY((fromBottom ? 1 : -1) * view.getResources().getDisplayMetrics().density * 28f);
        view.animate().scaleX(1f).scaleY(1f).alpha(1f).translationY(0f).setDuration(280L).setInterpolator(OPEN_EASE).start();
        if (fab != null) {
            motionBlur(fab, BLUR_FAB_OPEN, 0f, 160L, 0L);
            fab.animate().cancel();
            fab.animate().alpha(1f).rotation(90f).setDuration(240L).start();
        }
    }

    static void motionBlur(final View view, float from, float to, long dur, long delay) {
        if (view == null) return;
        ValueAnimator old = BLUR_ANIMS.remove(view);
        if (old != null) old.cancel();
        if (Build.VERSION.SDK_INT < 31) return;
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        applyBlurQ(view, from);
        ValueAnimator a = ValueAnimator.ofFloat(from, to);
        a.setDuration(dur);
        a.setStartDelay(delay);
        a.addUpdateListener(animator -> {
            Object v = animator.getAnimatedValue();
            if (v instanceof Float) applyBlurQ(view, (Float) v);
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animator) {
                if (BLUR_ANIMS.get(view) == animator) BLUR_ANIMS.remove(view);
                if (!BLUR_ANIMS.containsKey(view)) {
                    applyBlur(view, 0f);
                    APPLIED_BLUR.remove(view);
                }
                view.post(() -> {
                    if (!BLUR_ANIMS.containsKey(view)) view.setLayerType(View.LAYER_TYPE_NONE, null);
                });
            }
        });
        BLUR_ANIMS.put(view, a);
        a.start();
    }

    public static void openMenu(final View view, final View fab) {
        if (view == null) return;
        cancelPendingOpen(view);
        view.animate().cancel();
        final boolean fromBottom = Boolean.TRUE.equals(FROM_BOTTOM.get(view));
        view.setAlpha(0f);
        view.setClickable(true);
        view.setFocusable(false);
        view.setVisibility(View.VISIBLE);
        Runnable r = () -> {
            if (view.getWidth() == 0 || view.getHeight() == 0) {
                // not laid out yet (first open): wait one more frame so the pivot is right
                Runnable again = () -> startOpen(view, fab, fromBottom);
                PENDING_OPEN.put(view, again);
                view.post(again);
                return;
            }
            startOpen(view, fab, fromBottom);
        };
        PENDING_OPEN.put(view, r);
        view.post(r);
    }
}
