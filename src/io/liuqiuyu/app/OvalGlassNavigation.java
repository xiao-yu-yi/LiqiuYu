package io.liuqiuyu.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.IntConsumer;

final class OvalGlassNavigation extends FrameLayout {
    private static final String[] LABELS = {"模块", "原子岛", "玻璃", "通知", "设置"};
    private static final String[] DESCRIPTIONS = {"模块", "原子岛", "系统液态玻璃", "通知中心", "设置"};
    private final int inactiveColor, activeColor;
    private final boolean dark, blur, floating;

    private final ScrollView source;
    private final int backgroundColor;
    private final int selected;
    private final LinearLayout row;
    private final TextView[] labels = new TextView[LABELS.length];
    private final Glyph[] glyphs = new Glyph[LABELS.length];
    private final GestureDetector gestures;
    private final RenderNode scene = new RenderNode("Navigation backdrop");
    private final RenderNode glass = new RenderNode("Navigation refraction");
    private final DockRefraction refraction;
    private final RectF shell = new RectF();
    private final RectF lens = new RectF();
    private final RectF lastShell = new RectF(), lastLens = new RectF();
    private float lastLift = Float.NaN;
    private final Path shellMask = new Path();
    private final Path lensMask = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] dockLocation = new int[2];
    private final int[] sourceLocation = new int[2];
    private final int[] contentLocation = new int[2];
    private Shader shellCoat, shellEdge;
    private ValueAnimator motion;
    private float lensX, lift;
    private int highlighted;
    private boolean captured, dragging;

    OvalGlassNavigation(Context context, ScrollView source, int backgroundColor,
                        boolean dark, boolean floating, boolean blur, int selected, IntConsumer openTab) {
        super(context);
        this.floating = floating;
        this.blur = blur;
        this.source = source;
        this.backgroundColor = backgroundColor;
        this.selected = selected;
        this.dark = dark;
        inactiveColor = dark ? 0xFFD3DAE5 : 0xFF293342;
        activeColor = dark ? 0xFF9AC9FF : 0xFF075FBC;
        refraction = floating && blur && Build.VERSION.SDK_INT >= 33
                ? new DockRefraction(getResources().getDisplayMetrics().density, dark) : null;
        setWillNotDraw(false);
        setElevation(floating ? dp(5) : 0);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                if (shell.isEmpty()) return;
                outline.setRoundRect(Math.round(shell.left), Math.round(shell.top),
                        Math.round(shell.right), Math.round(shell.bottom), shell.height() / 2f);
                outline.setAlpha(dark ? 0.38f : 0.20f);
            }
        });
        scene.setRenderEffect(RenderEffect.createBlurEffect(dp(3.5f), dp(3.5f), Shader.TileMode.CLAMP));

        row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER);
        row.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        row.setBaselineAligned(false);
        LayoutParams rowParams = new LayoutParams(0, dp(62), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        rowParams.bottomMargin = (dp(66) + dp(2) - rowParams.height) / 2;
        addView(row, rowParams);
        for (int i = 0; i < LABELS.length; i++) {
            final int index = i;
            LinearLayout tab = new LinearLayout(context);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setContentDescription(DESCRIPTIONS[i]);
            tab.setFocusable(true);
            tab.setOnClickListener(view -> openTab.accept(index));
            glyphs[i] = new Glyph(context, i);
            glyphs[i].setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            tab.addView(glyphs[i], new LinearLayout.LayoutParams(dp(24), dp(24)));
            labels[i] = new TextView(context);
            labels[i].setText(LABELS[i]);
            labels[i].setTextSize(11);
            labels[i].setGravity(Gravity.CENTER);
            labels[i].setMaxLines(1);
            labels[i].setIncludeFontPadding(false);
            labels[i].setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            labels[i].setShadowLayer(dp(2), 0, 0, dark ? 0xB0000000 : 0xBFFFFFFF);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
            labelParams.topMargin = dp(4);
            tab.addView(labels[i], labelParams);
            row.addView(tab, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        highlight(selected);
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public void onLongPress(MotionEvent event) {
                if (!isAttachedToWindow()) return;
                captured = dragging = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                OvalGlassNavigation.super.dispatchTouchEvent(cancel);
                cancel.recycle();
                getParent().requestDisallowInterceptTouchEvent(true);
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                moveLens(event.getX());
                animateLens(lensX, 1f, false, null);
            }
        });
    }

    void showScopeCount(int count) {
        LinearLayout tab = (LinearLayout) row.getChildAt(0);
        FrameLayout holder = new FrameLayout(getContext());
        tab.removeView(glyphs[0]);
        holder.addView(glyphs[0], new LayoutParams(dp(24), dp(24), Gravity.CENTER));
        TextView badge = new TextView(getContext());
        badge.setText(String.valueOf(count));
        badge.setTextSize(9);
        badge.setGravity(Gravity.CENTER);
        badge.setIncludeFontPadding(false);
        badge.setPadding(dp(3), 0, dp(3), 0);
        badge.setMinWidth(dp(14));
        badge.setTextColor(Color.WHITE);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(activeColor | 0xff000000);
        bg.setCornerRadius(dp(7));
        badge.setBackground(bg);
        holder.addView(badge, new LayoutParams(-2, dp(14), Gravity.TOP | Gravity.END));
        tab.addView(holder, 0, new LinearLayout.LayoutParams(dp(48), dp(24)));
        tab.setContentDescription("模块，作用域应用 " + count + " 个");
    }

    private int dp(float amount) {
        return Math.round(amount * getResources().getDisplayMetrics().density);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        row.getLayoutParams().width = Math.max(0, MeasureSpec.getSize(widthSpec) - dp(10));
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        if (!floating) return;
        shell.set(dp(1), height - dp(66), width - dp(1), height - dp(2));
        float radius = shell.height() / 2f;
        shellMask.rewind();
        shellMask.addRoundRect(shell, radius, radius, Path.Direction.CW);
        shellCoat = new LinearGradient(0, shell.top, 0, shell.bottom,
                dark ? new int[]{0x601A1C24, 0x40161A24} : new int[]{0x50FFFFFF, 0x2AF4FAFF},
                null, Shader.TileMode.CLAMP);
        shellEdge = new LinearGradient(0, shell.top, 0, shell.bottom,
                dark ? new int[]{0x60FFFFFF, 0x32FFFFFF, 0x18FFFFFF, 0x65FFFFFF}
                        : new int[]{0xF0FFFFFF, 0xAAFFFFFF, 0x358F9CAF, 0xB0FFFFFF},
                new float[]{0f, 0.12f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        invalidateOutline();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (!captured && motion == null) lensX = tabCenter(selected);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int padding = dp(26);
        if (!floating) {
            canvas.drawColor(backgroundColor);
            if (blur && canvas.isHardwareAccelerated() && recordBackdrop(padding)) {
                canvas.save();
                canvas.translate(-padding, -padding);
                canvas.drawRenderNode(scene);
                canvas.restore();
                canvas.drawColor((backgroundColor & 0x00ffffff) | 0xc0000000);
            }
            return;
        }
        if (shell.isEmpty() || row.getWidth() == 0) return;
        boolean hasScene = blur && canvas.isHardwareAccelerated() && recordBackdrop(padding);
        if (!blur) { paint.setColor(backgroundColor); canvas.drawPath(shellMask,paint); }
        float centerY = shell.centerY();
        float halfWidth = row.getWidth() / (2f * LABELS.length) * (1f + 0.24f * lift);
        float halfHeight = shell.height() / 2f - dp(4) * (1f - lift);
        lens.set(lensX - halfWidth, centerY - halfHeight, lensX + halfWidth, centerY + halfHeight);
        float radius = Math.min(lens.width(), lens.height()) / 2f;
        lensMask.rewind();
        lensMask.addRoundRect(lens, radius, radius, Path.Direction.CW);
        if (hasScene && refraction != null) {
            drawRefraction(canvas, padding);
        } else {
            drawBlurredGlass(canvas, padding, hasScene);
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(Color.WHITE);
        paint.setShader(shellEdge);
        canvas.save();
        if (lift > 0f) canvas.clipOutPath(lensMask);
        canvas.drawPath(shellMask, paint);
        canvas.restore();
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawRefraction(Canvas canvas, int padding) {
        glass.setPosition(-padding, -padding, getWidth() + padding, getHeight() + padding);
        if (!glass.hasDisplayList()) {
            Canvas recording = glass.beginRecording();
            try {
                recording.drawRenderNode(scene);
            } finally {
                glass.endRecording();
            }
        }
        if (!shell.equals(lastShell) || !lens.equals(lastLens) || lift != lastLift) {
            glass.setRenderEffect(refraction.effect(shell, lens, padding, lift));
            lastShell.set(shell);
            lastLens.set(lens);
            lastLift = lift;
        }
        canvas.drawRenderNode(glass);
    }

    private void drawBlurredGlass(Canvas canvas, int padding, boolean hasScene) {
        canvas.save();
        canvas.clipPath(shellMask);
        if (hasScene) {
            canvas.save();
            canvas.translate(-padding, -padding);
            canvas.drawRenderNode(scene);
            canvas.restore();
        }
        paint.setColor(Color.WHITE);
        paint.setShader(shellCoat);
        canvas.drawRect(shell, paint);
        paint.setShader(null);
        canvas.restore();

        canvas.save();
        if (lift <= 0f) canvas.clipPath(shellMask);
        paint.setColor(dark ? 0x40B4C9E6 : 0x407DABD9);
        canvas.drawPath(lensMask, paint);
        canvas.restore();
    }

    private boolean recordBackdrop(int padding) {
        View content = source.getChildAt(0);
        if (content == null || !content.isLaidOut()) return false;
        if (scene.setPosition(0, 0, getWidth() + 2 * padding, getHeight() + 2 * padding)) {
            glass.discardDisplayList();
        }
        Canvas capture = scene.beginRecording();
        try {
            capture.drawColor(backgroundColor);
            capture.translate(padding, padding);
            getLocationInWindow(dockLocation);
            source.getLocationInWindow(sourceLocation);
            content.getLocationInWindow(contentLocation);
            int left = sourceLocation[0] - dockLocation[0];
            int top = sourceLocation[1] - dockLocation[1];
            capture.clipRect(left, top, left + source.getWidth(), top + source.getHeight());
            capture.translate(contentLocation[0] - dockLocation[0], contentLocation[1] - dockLocation[1]);
            content.draw(capture);
        } finally {
            scene.endRecording();
        }
        return true;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (!floating) return super.dispatchTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            float radius = shell.height() / 2f;
            float capCenter = Math.max(shell.left + radius, Math.min(shell.right - radius, event.getX()));
            float dx = event.getX() - capCenter;
            float dy = event.getY() - shell.centerY();
            if (shell.isEmpty() || dx * dx + dy * dy > radius * radius || event.getX() < row.getLeft()
                    || event.getX() >= row.getRight() || event.getY() < row.getTop()
                    || event.getY() >= row.getBottom()) return false;
            stopMotion();
            captured = dragging = false;
            lensX = tabCenter(selected);
            lift = 0f;
            highlight(selected);
            invalidate();
        }
        gestures.onTouchEvent(event);
        if (!captured) return super.dispatchTouchEvent(event);

        if (dragging && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
            moveLens(event.getX());
        }
        if (dragging && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN)) {
            dragging = false;
            getParent().requestDisallowInterceptTouchEvent(false);
            boolean releasedOverDock = action == MotionEvent.ACTION_UP && event.getX() >= 0
                    && event.getX() <= getWidth() && event.getY() >= 0 && event.getY() <= getHeight();
            int target = releasedOverDock ? highlighted : selected;
            highlight(target);
            animateLens(tabCenter(target), 0f, true, target == selected ? null : () -> row.getChildAt(target).performClick());
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) captured = false;
        return true;
    }

    private float tabCenter(int index) {
        View tab = row.getChildAt(index);
        return row.getLeft() + tab.getLeft() + tab.getWidth() / 2f;
    }

    private void moveLens(float x) {
        lensX = Math.max(tabCenter(0), Math.min(tabCenter(LABELS.length - 1), x));
        int nearest = 0;
        for (int i = 1; i < LABELS.length; i++) {
            if (Math.abs(tabCenter(i) - lensX) < Math.abs(tabCenter(nearest) - lensX)) nearest = i;
        }
        if (nearest != highlighted) highlight(nearest);
        invalidate();
    }

    private void highlight(int index) {
        highlighted = index;
        for (int i = 0; i < LABELS.length; i++) {
            boolean active = i == index;
            row.getChildAt(i).setSelected(active);
            labels[i].setTextColor(active ? activeColor : inactiveColor);
            labels[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            glyphs[i].invalidate();
        }
    }

    private void animateLens(float targetX, float targetLift, boolean settle, Runnable onEnd) {
        stopMotion();
        float startX = lensX, startLift = lift;
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        motion = animator;
        animator.setDuration(settle ? 210 : 170);
        animator.setInterpolator(new DecelerateInterpolator(1.6f));
        animator.addUpdateListener(animation -> {
            float fraction = (float) animation.getAnimatedValue();
            if (settle) lensX = startX + (targetX - startX) * fraction;
            lift = startLift + (targetLift - startLift) * fraction;
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (motion != animation) return;
                motion = null;
                if (onEnd != null && isAttachedToWindow()) onEnd.run();
            }
        });
        animator.start();
    }

    private void stopMotion() {
        ValueAnimator previous = motion;
        motion = null;
        if (previous != null) previous.cancel();
    }

    @Override protected void onDetachedFromWindow() {
        stopMotion();
        glass.discardDisplayList();
        scene.discardDisplayList();
        super.onDetachedFromWindow();
    }

    private final class Glyph extends View {
        private final int index;
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path symbol = new Path();

        Glyph(Context context, int index) {
            super(context);
            this.index = index;
            ink.setStrokeWidth(1.85f);
            ink.setStrokeCap(Paint.Cap.ROUND);
            ink.setStrokeJoin(Paint.Join.ROUND);
            ink.setStyle(Paint.Style.STROKE);
            ink.setShadowLayer(1.2f, 0, 0, dark ? 0xB0000000 : 0xBFFFFFFF);
            switch (index) {
                case 0: // House with a rounded roof and inset door.
                    symbol.moveTo(3, 10.3f);
                    symbol.lineTo(10.7f, 3.8f);
                    symbol.quadTo(12, 2.7f, 13.3f, 3.8f);
                    symbol.lineTo(21, 10.3f);
                    symbol.lineTo(20, 10.3f);
                    symbol.lineTo(20, 18.4f);
                    symbol.quadTo(20, 20.5f, 17.9f, 20.5f);
                    symbol.lineTo(6.1f, 20.5f);
                    symbol.quadTo(4, 20.5f, 4, 18.4f);
                    symbol.lineTo(4, 10.3f);
                    symbol.close();
                    symbol.moveTo(9.5f, 20.5f);
                    symbol.lineTo(9.5f, 15.5f);
                    symbol.quadTo(9.5f, 14, 11, 14);
                    symbol.lineTo(13, 14);
                    symbol.quadTo(14.5f, 14, 14.5f, 15.5f);
                    symbol.lineTo(14.5f, 20.5f);
                    break;
                case 1: // Capsule with a camera and a pulse.
                    symbol.addRoundRect(2.5f, 6.5f, 21.5f, 17.5f, 5.5f, 5.5f, Path.Direction.CW);
                    symbol.addCircle(7.5f, 12, 1.25f, Path.Direction.CW);
                    symbol.moveTo(12, 12);
                    symbol.lineTo(13.5f, 12);
                    symbol.lineTo(15, 9.8f);
                    symbol.lineTo(16.5f, 14.2f);
                    symbol.lineTo(18, 12);
                    break;
                case 2: // Two offset glass panes.
                    symbol.addRoundRect(3.5f, 3.5f, 16.5f, 16.5f, 3.7f, 3.7f, Path.Direction.CW);
                    symbol.moveTo(20.5f, 9);
                    symbol.lineTo(20.5f, 16.8f);
                    symbol.quadTo(20.5f, 20.5f, 16.8f, 20.5f);
                    symbol.lineTo(9, 20.5f);
                    symbol.moveTo(7.3f, 10);
                    symbol.lineTo(10.2f, 7.1f);
                    break;
                case 3: // Bell with a separate clapper.
                    symbol.moveTo(6, 10);
                    symbol.cubicTo(6, 2.3f, 18, 2.3f, 18, 10);
                    symbol.cubicTo(18, 13, 18.6f, 14, 20, 16);
                    symbol.quadTo(20.8f, 17.5f, 19, 17.5f);
                    symbol.lineTo(5, 17.5f);
                    symbol.quadTo(3.2f, 17.5f, 4, 16);
                    symbol.cubicTo(5.4f, 14, 6, 13, 6, 10);
                    symbol.close();
                    symbol.moveTo(9.9f, 20);
                    symbol.quadTo(12, 22.5f, 14.1f, 20);
                    break;
                case 4: // Settings gear.
                    for (int i = 0; i < 32; i++) {
                        double angle = Math.PI * i / 16;
                        float radius = i % 4 < 2 ? 9f : 7f;
                        float x = 12 + radius * (float)Math.cos(angle), y = 12 + radius * (float)Math.sin(angle);
                        if (i == 0) symbol.moveTo(x,y); else symbol.lineTo(x,y);
                    }
                    symbol.close();
                    symbol.addCircle(12,12,3,Path.Direction.CW);
                    break;
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.scale(getWidth() / 24f, getHeight() / 24f);
            ink.setColor(index == highlighted ? activeColor : inactiveColor);
            canvas.drawPath(symbol, ink);
            if (index == 4) canvas.drawPoint(12, 7.8f, ink);
            canvas.restore();
        }
    }
}