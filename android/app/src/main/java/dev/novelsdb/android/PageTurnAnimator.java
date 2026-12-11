package dev.novelsdb.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

final class PageTurnAnimator {
    interface Host {
        boolean canTurn(int direction);
        CharSequence adjacentContent(int direction);
        void commitTurn(int direction);
        ReaderStyle.FlipMode flipMode();
        boolean isInk();
        boolean isDark();
        int paperColor();
    }

    private static final Interpolator DECEL = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private final FrameLayout container;
    private final TextView current;
    private final TextView adjacent;
    private final View dimOverlay;
    private final View edgeShadow;
    private final CurlView curlView;
    private final Host host;
    private final float dp;

    private final GradientDrawable rightEdgeShadow;
    private final GradientDrawable bottomEdgeShadow;

    private int activeDirection;
    private ReaderStyle.FlipMode activeMode = ReaderStyle.FlipMode.COVER;
    private float lastOffset;
    private float lastTouchX;
    private float lastTouchY;
    private float startTouchY;
    private ValueAnimator animator;

    PageTurnAnimator(FrameLayout container, TextView current, TextView adjacent, Host host) {
        this.container = container;
        this.current = current;
        this.adjacent = adjacent;
        this.host = host;
        Context context = container.getContext();
        this.dp = context.getResources().getDisplayMetrics().density;

        dimOverlay = new View(context);
        dimOverlay.setBackgroundColor(Color.BLACK);
        dimOverlay.setAlpha(0f);
        dimOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dimOverlay.setVisibility(View.INVISIBLE);

        rightEdgeShadow = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] {0x38000000, 0x1A000000, 0x06000000, 0x00000000});
        bottomEdgeShadow = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {0x32000000, 0x14000000, 0x00000000});

        edgeShadow = new View(context);
        edgeShadow.setBackground(rightEdgeShadow);
        edgeShadow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        edgeShadow.setVisibility(View.INVISIBLE);

        curlView = new CurlView(context);
        curlView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        curlView.setVisibility(View.GONE);

        container.addView(dimOverlay, new FrameLayout.LayoutParams(-1, -1));
        container.addView(edgeShadow, new FrameLayout.LayoutParams(Math.round(24 * dp), -1));
        container.addView(curlView, new FrameLayout.LayoutParams(-1, -1));
    }

    int activeDirection() { return activeDirection; }

    void updateDrag(float dx, float dy, float touchX, float touchY, float startY) {
        ReaderStyle.FlipMode mode = host.isInk() ? ReaderStyle.FlipMode.NONE : host.flipMode();
        if (mode == ReaderStyle.FlipMode.NONE) {
            resetVisuals();
            return;
        }
        float delta = mode == ReaderStyle.FlipMode.SCROLL ? dy : dx;
        if (delta == 0f) {
            resetVisuals();
            return;
        }
        int direction = delta < 0f ? 1 : -1;
        if (!prepare(direction, mode, startY)) {
            resetVisuals();
            return;
        }
        int extent = mode == ReaderStyle.FlipMode.SCROLL ? container.getHeight() : container.getWidth();
        if (extent <= 0) return;
        float clamped = Math.max(-extent, Math.min(extent, delta));
        lastOffset = clamped;
        lastTouchX = touchX;
        lastTouchY = touchY;
        applyFrame(clamped, touchX, touchY);
    }

    void endDrag(boolean commit, float releaseSpeedPxPerSec) {
        int direction = activeDirection;
        if (direction == 0) return;
        ReaderStyle.FlipMode mode = activeMode;
        if (mode == ReaderStyle.FlipMode.NONE || host.isInk()) {
            resetVisuals();
            if (commit) host.commitTurn(direction);
            return;
        }
        int w = container.getWidth();
        int h = container.getHeight();
        int extent = mode == ReaderStyle.FlipMode.SCROLL ? h : w;
        if (extent <= 0) {
            resetVisuals();
            if (commit) host.commitTurn(direction);
            return;
        }

        if (mode == ReaderStyle.FlipMode.SIMULATION) {
            animateSimulationSettle(direction, commit, releaseSpeedPxPerSec);
            return;
        }

        float start = lastOffset;
        float end = commit ? -direction * extent : 0f;
        float distance = Math.abs(end - start);
        if (distance < 1f) {
            resetVisuals();
            if (commit) host.commitTurn(direction);
            return;
        }
        float speedFactor = commit ? Math.max(0f, Math.min(1f, releaseSpeedPxPerSec / (2500f * dp))) : 0f;
        long duration = Math.max(105L, Math.round((115f + 165f * distance / extent) / (1f + 0.55f * speedFactor)));
        startAnimator(start, end, duration, value -> applyFrame(value, lastTouchX, lastTouchY), () -> {
            resetVisuals();
            if (commit) host.commitTurn(direction);
        });
    }

    void animateTapTurn(int direction) {
        ReaderStyle.FlipMode mode = host.isInk() ? ReaderStyle.FlipMode.NONE : host.flipMode();
        if (mode == ReaderStyle.FlipMode.NONE || !prepare(direction, mode, container.getHeight() * 0.78f)) {
            resetVisuals();
            host.commitTurn(direction);
            return;
        }
        int w = container.getWidth();
        int h = container.getHeight();
        if (mode == ReaderStyle.FlipMode.SIMULATION) {
            lastTouchX = direction > 0 ? w - 2f * dp : -w * 0.85f;
            lastTouchY = h * 0.78f;
            lastOffset = direction > 0 ? -2f * dp : 0f;
            animateSimulationSettle(direction, true, 0f);
            return;
        }
        lastOffset = 0f;
        applyFrame(0f, 0f, 0f);
        endDrag(true, 0f);
    }

    void finishMotion() {
        if (animator != null) animator.end();
        resetVisuals();
    }

    void release() {
        ValueAnimator running = animator;
        animator = null;
        if (running != null) running.cancel();
        resetVisuals();
        curlView.recycleBitmaps();
    }

    private boolean prepare(int direction, ReaderStyle.FlipMode mode, float startY) {
        if (!host.canTurn(direction)) return false;
        if (activeDirection == direction && activeMode == mode) return true;
        activeDirection = direction;
        activeMode = mode;
        startTouchY = startY;
        adjacent.setText(host.adjacentContent(direction));

        if (mode == ReaderStyle.FlipMode.SIMULATION) {
            int w = container.getWidth();
            int h = container.getHeight();
            if (w <= 0 || h <= 0) return false;
            adjacent.setVisibility(View.VISIBLE);
            adjacent.setTranslationX(0f);
            adjacent.setTranslationY(0f);
            adjacent.setTranslationZ(0f);
            current.setTranslationX(0f);
            current.setTranslationY(0f);
            current.setTranslationZ(0f);
            dimOverlay.setVisibility(View.INVISIBLE);
            edgeShadow.setVisibility(View.INVISIBLE);
            curlView.prepareBitmaps(direction > 0 ? current : adjacent,
                direction > 0 ? adjacent : current,
                host.paperColor(), host.isDark());
            curlView.setVisibility(View.VISIBLE);
            curlView.setTranslationZ(6f * dp);
            return true;
        }

        curlView.setVisibility(View.GONE);
        adjacent.setVisibility(View.VISIBLE);
        boolean horizontalShadow = mode != ReaderStyle.FlipMode.SCROLL;
        FrameLayout.LayoutParams shadowLp = (FrameLayout.LayoutParams) edgeShadow.getLayoutParams();
        int targetW = horizontalShadow ? Math.round(24 * dp) : -1;
        int targetH = horizontalShadow ? -1 : Math.round(16 * dp);
        if (shadowLp.width != targetW || shadowLp.height != targetH) {
            shadowLp.width = targetW;
            shadowLp.height = targetH;
            edgeShadow.setLayoutParams(shadowLp);
        }
        edgeShadow.setBackground(horizontalShadow ? rightEdgeShadow : bottomEdgeShadow);

        if (mode == ReaderStyle.FlipMode.COVER) {
            if (direction > 0) {
                adjacent.setTranslationZ(0f);
                dimOverlay.setTranslationZ(0.5f * dp);
                current.setTranslationZ(2f * dp);
                edgeShadow.setTranslationZ(3f * dp);
            } else {
                current.setTranslationZ(0f);
                dimOverlay.setTranslationZ(0.5f * dp);
                adjacent.setTranslationZ(2f * dp);
                edgeShadow.setTranslationZ(3f * dp);
            }
        } else {
            // SLIDE or SCROLL: continuous dual-page glide
            current.setTranslationZ(0f);
            adjacent.setTranslationZ(0f);
            dimOverlay.setVisibility(View.INVISIBLE);
            edgeShadow.setTranslationZ(2f * dp);
        }
        return true;
    }

    private void applyFrame(float offset, float touchX, float touchY) {
        int w = container.getWidth();
        int h = container.getHeight();
        if (w <= 0 || h <= 0 || activeDirection == 0) return;
        boolean forward = activeDirection > 0;

        switch (activeMode) {
            case COVER -> {
                current.setTranslationX(forward ? offset : 0f);
                adjacent.setTranslationX(forward ? 0f : offset - w);
                float edgeX = forward ? w + offset : offset;
                edgeShadow.setTranslationX(edgeX);
                edgeShadow.setTranslationY(0f);
                float fraction = Math.min(1f, Math.abs(offset) / w);
                float shadowAlpha = Math.min(1f, Math.min(fraction * 8f, (1f - fraction) * 8f));
                edgeShadow.setAlpha(shadowAlpha);
                edgeShadow.setVisibility(offset == 0f ? View.INVISIBLE : View.VISIBLE);
                if (!host.isDark() && offset != 0f) {
                    dimOverlay.setVisibility(View.VISIBLE);
                    dimOverlay.setAlpha(0.11f * (1f - fraction));
                } else {
                    dimOverlay.setVisibility(View.INVISIBLE);
                }
            }
            case SLIDE -> {
                current.setTranslationX(offset);
                adjacent.setTranslationX(forward ? w + offset : offset - w);
                edgeShadow.setTranslationX(forward ? w + offset : offset);
                edgeShadow.setTranslationY(0f);
                edgeShadow.setAlpha(offset == 0f ? 0f : 0.7f);
                edgeShadow.setVisibility(offset == 0f ? View.INVISIBLE : View.VISIBLE);
                dimOverlay.setVisibility(View.INVISIBLE);
            }
            case SCROLL -> {
                current.setTranslationX(0f);
                adjacent.setTranslationX(0f);
                current.setTranslationY(offset);
                adjacent.setTranslationY(forward ? h + offset : offset - h);
                float edgeY = forward ? h + offset : offset;
                edgeShadow.setTranslationX(0f);
                edgeShadow.setTranslationY(edgeY);
                float fraction = Math.min(1f, Math.abs(offset) / h);
                edgeShadow.setAlpha(Math.min(1f, Math.min(fraction * 6f, (1f - fraction) * 6f)) * 0.65f);
                edgeShadow.setVisibility(offset == 0f ? View.INVISIBLE : View.VISIBLE);
                dimOverlay.setVisibility(View.INVISIBLE);
            }
            case SIMULATION -> {
                float cornerY = startTouchY >= h * 0.45f ? h : 0f;
                float mappedX;
                if (forward) {
                    mappedX = Math.max(-w * 0.85f, Math.min(w - 2f * dp, w + offset));
                } else {
                    float progress = Math.max(0f, Math.min(1f, offset / w));
                    mappedX = -w * 0.85f + progress * (w * 1.85f);
                }
                curlView.updateTouch(mappedX, touchY, cornerY);
            }
            case NONE -> { }
        }
    }

    private void animateSimulationSettle(int direction, boolean commit, float releaseSpeed) {
        int w = container.getWidth();
        int h = container.getHeight();
        boolean forward = direction > 0;
        float cornerY = startTouchY >= h * 0.45f ? h : 0f;

        float startX;
        if (forward) {
            startX = Math.max(-w * 0.85f, Math.min(w - 2f * dp, w + lastOffset));
        } else {
            float progress = Math.max(0f, Math.min(1f, lastOffset / w));
            startX = -w * 0.85f + progress * (w * 1.85f);
        }
        float endX = forward ? (commit ? -w * 0.90f : w - 1f) : (commit ? w - 1f : -w * 0.90f);
        float startY = lastTouchY > 0 ? lastTouchY : h * 0.78f;
        float endY = cornerY > 0f ? h * 0.92f : h * 0.08f;

        float distance = Math.abs(endX - startX);
        if (distance < 1f) {
            resetVisuals();
            if (commit) host.commitTurn(direction);
            return;
        }
        float speedFactor = commit ? Math.max(0f, Math.min(1f, releaseSpeed / (2500f * dp))) : 0f;
        long duration = Math.max(150L, Math.round((190f + 160f * Math.min(1f, distance / (w * 1.5f)))
            / (1f + 0.45f * speedFactor)));
        startAnimator(0f, 1f, duration, t -> {
            float curX = startX + (endX - startX) * t;
            float baseY = startY + (endY - startY) * t;
            float arcLift = (float) Math.sin(t * Math.PI) * h * 0.08f;
            float curY = cornerY > 0f ? baseY - arcLift : baseY + arcLift;
            curlView.updateTouch(curX, curY, cornerY);
        }, () -> {
            resetVisuals();
            if (commit) host.commitTurn(direction);
        });
    }

    private void startAnimator(float from, float to, long duration, FloatConsumer onFrame, Runnable onDone) {
        if (animator != null) animator.cancel();
        ValueAnimator next = ValueAnimator.ofFloat(from, to);
        animator = next;
        next.setDuration(duration);
        next.setInterpolator(DECEL);
        next.addUpdateListener(anim -> {
            if (animator == next) onFrame.accept((float) anim.getAnimatedValue());
        });
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator anim) {
                if (animator != next) return;
                animator = null;
                onDone.run();
            }
        });
        next.start();
    }

    private void resetVisuals() {
        activeDirection = 0;
        lastOffset = 0f;
        current.setTranslationX(0f);
        current.setTranslationY(0f);
        current.setTranslationZ(0f);
        adjacent.setTranslationX(0f);
        adjacent.setTranslationY(0f);
        adjacent.setTranslationZ(0f);
        adjacent.setVisibility(View.INVISIBLE);
        dimOverlay.setAlpha(0f);
        dimOverlay.setVisibility(View.INVISIBLE);
        edgeShadow.setTranslationX(0f);
        edgeShadow.setTranslationY(0f);
        edgeShadow.setAlpha(1f);
        edgeShadow.setVisibility(View.INVISIBLE);
        curlView.setVisibility(View.GONE);
    }

    @FunctionalInterface
    private interface FloatConsumer {
        void accept(float value);
    }

    private static final class CurlView extends View {
        private final float dp;
        private final Path foldPath = new Path();
        private final Path frontAndBackPath = new Path();
        private final Matrix backMatrix = new Matrix();
        private final float[] matrixValues = new float[9];
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint backTintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix shadowMatrix = new Matrix();
        private final LinearGradient castLightGrad;
        private final LinearGradient castDarkGrad;
        private final LinearGradient foldLightGrad;
        private final LinearGradient foldDarkGrad;
        private final PointF touch = new PointF();
        private final PointF corner = new PointF();
        private final PointF bezStart1 = new PointF();
        private final PointF bezCtrl1 = new PointF();
        private final PointF bezVertex1 = new PointF();
        private final PointF bezEnd1 = new PointF();
        private final PointF bezStart2 = new PointF();
        private final PointF bezCtrl2 = new PointF();
        private final PointF bezVertex2 = new PointF();
        private final PointF bezEnd2 = new PointF();

        private Bitmap frontBitmap;
        private Bitmap backBitmap;
        private Canvas frontCanvas;
        private Canvas backCanvas;
        private int paperColor = 0xFFF6F5F3;
        private boolean dark;
        private boolean ready;

        CurlView(Context context) {
            super(context);
            dp = context.getResources().getDisplayMetrics().density;
            float[] stops1 = {0f, 0.45f, 1f};
            float[] stops2 = {0f, 0.4f, 1f};
            castLightGrad = new LinearGradient(0f, 0f, 1f, 0f,
                new int[] {0x36000000, 0x10000000, 0x00000000}, stops1, Shader.TileMode.CLAMP);
            castDarkGrad = new LinearGradient(0f, 0f, 1f, 0f,
                new int[] {0x66000000, 0x22000000, 0x00000000}, stops1, Shader.TileMode.CLAMP);
            foldLightGrad = new LinearGradient(0f, 0f, 1f, 0f,
                new int[] {0x26000000, 0x08000000, 0x00000000}, stops2, Shader.TileMode.CLAMP);
            foldDarkGrad = new LinearGradient(0f, 0f, 1f, 0f,
                new int[] {0x55000000, 0x18000000, 0x00000000}, stops2, Shader.TileMode.CLAMP);
        }

        void prepareBitmaps(View frontView, View backView, int paperColor, boolean dark) {
            this.paperColor = paperColor;
            this.dark = dark;
            int w = frontView.getWidth();
            int h = frontView.getHeight();
            if (w <= 0 || h <= 0) {
                ready = false;
                return;
            }
            if (frontBitmap == null || frontBitmap.getWidth() != w || frontBitmap.getHeight() != h) {
                recycleBitmaps();
                frontBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                backBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                frontCanvas = new Canvas(frontBitmap);
                backCanvas = new Canvas(backBitmap);
            }
            frontBitmap.eraseColor(paperColor);
            backBitmap.eraseColor(paperColor);
            frontView.draw(frontCanvas);
            backView.draw(backCanvas);
            ready = true;
        }

        void updateTouch(float tx, float ty, float cornerY) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            corner.set(w, cornerY);
            float safeY = Math.max(h * 0.04f, Math.min(h * 0.96f, ty));
            float minGap = 24f * dp;
            if (Math.abs(safeY - corner.y) < minGap) {
                safeY = corner.y > 0f ? corner.y - minGap : minGap;
            }
            float safeX = Math.min(w - 1.5f * dp, tx);
            touch.set(safeX, safeY);
            computeGeometry();
            invalidate();
        }

        private void computeGeometry() {
            int w = getWidth();
            float midX = (touch.x + corner.x) * 0.5f;
            float midY = (touch.y + corner.y) * 0.5f;
            float dx = corner.x - midX;
            float dy = corner.y - midY;
            if (Math.abs(dx) < 0.5f) dx = 0.5f;
            if (Math.abs(dy) < 0.5f) dy = corner.y > 0f ? 0.5f : -0.5f;

            bezCtrl1.x = midX - (dy * dy) / dx;
            bezCtrl1.y = corner.y;
            bezCtrl2.x = corner.x;
            bezCtrl2.y = midY - (dx * dx) / dy;

            bezStart1.x = bezCtrl1.x - (corner.x - bezCtrl1.x) * 0.5f;

            // Clamp touch to book spine boundary so the curled corner does not invert near center.
            if (w > 0 && touch.x > 0f && bezStart1.x < 0f) {
                float w0 = w - bezStart1.x;
                float w1 = Math.abs(w - touch.x);
                float w2 = Math.abs(corner.y - touch.y);
                float w3 = Math.max(0.001f, w0 - w1);
                float w4 = (w * w1) / w0;
                touch.x = Math.min(w - 1.5f * dp, w - w4);
                float h1 = (float) Math.hypot(w1, w2);
                if (h1 > 0.5f) {
                    float w5 = Math.max(0f, (w * h1) / w0 - w4);
                    float yDelta = (float) Math.sqrt(Math.max(0f, w5 * w5 + 2f * w4 * w5));
                    // Keep same vertical side relative to corner.
                    float safeDelta = (w2 * w4) / Math.max(0.001f, w1);
                    touch.y = corner.y > 0f
                        ? Math.max(getHeight() * 0.04f, corner.y - safeDelta)
                        : Math.min(getHeight() * 0.96f, safeDelta);
                }
                midX = (touch.x + corner.x) * 0.5f;
                midY = (touch.y + corner.y) * 0.5f;
                dx = corner.x - midX;
                dy = corner.y - midY;
                if (Math.abs(dx) < 0.5f) dx = 0.5f;
                if (Math.abs(dy) < 0.5f) dy = corner.y > 0f ? 0.5f : -0.5f;
                bezCtrl1.x = midX - (dy * dy) / dx;
                bezCtrl2.y = midY - (dx * dx) / dy;
                bezStart1.x = Math.max(0f, bezCtrl1.x - (corner.x - bezCtrl1.x) * 0.5f);
            }

            bezStart1.y = corner.y;
            bezStart2.x = corner.x;
            bezStart2.y = bezCtrl2.y - (corner.y - bezCtrl2.y) * 0.5f;

            intersect(touch, bezCtrl1, bezStart1, bezStart2, bezEnd1);
            intersect(touch, bezCtrl2, bezStart1, bezStart2, bezEnd2);

            bezVertex1.x = (bezStart1.x + 2f * bezCtrl1.x + bezEnd1.x) * 0.25f;
            bezVertex1.y = (bezStart1.y + 2f * bezCtrl1.y + bezEnd1.y) * 0.25f;
            bezVertex2.x = (bezStart2.x + 2f * bezCtrl2.x + bezEnd2.x) * 0.25f;
            bezVertex2.y = (bezStart2.y + 2f * bezCtrl2.y + bezEnd2.y) * 0.25f;
        }

        private static void intersect(PointF p1, PointF p2, PointF p3, PointF p4, PointF out) {
            float denom = (p1.x - p2.x) * (p3.y - p4.y) - (p1.y - p2.y) * (p3.x - p4.x);
            if (Math.abs(denom) < 0.001f) {
                out.set(p2);
                return;
            }
            float a = p1.x * p2.y - p1.y * p2.x;
            float b = p3.x * p4.y - p3.y * p4.x;
            out.x = (a * (p3.x - p4.x) - (p1.x - p2.x) * b) / denom;
            out.y = (a * (p3.y - p4.y) - (p1.y - p2.y) * b) / denom;
        }

        @Override protected void onDraw(Canvas canvas) {
            if (!ready || frontBitmap == null || backBitmap == null) return;
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (touch.x <= -w * 0.88f) {
                canvas.drawBitmap(backBitmap, 0f, 0f, null);
                return;
            }

            // Build curl boundary path enclosing the folded corner (backBitmap + curled back)
            foldPath.reset();
            foldPath.moveTo(bezStart2.x, bezStart2.y);
            foldPath.quadTo(bezCtrl2.x, bezCtrl2.y, bezEnd2.x, bezEnd2.y);
            foldPath.lineTo(touch.x, touch.y);
            foldPath.lineTo(bezEnd1.x, bezEnd1.y);
            foldPath.quadTo(bezCtrl1.x, bezCtrl1.y, bezStart1.x, bezStart1.y);
            foldPath.lineTo(corner.x, corner.y);
            foldPath.close();

            // 1. Draw uncurled front page outside foldPath
            canvas.save();
            canvas.clipOutPath(foldPath);
            canvas.drawBitmap(frontBitmap, 0f, 0f, null);
            canvas.restore();

            // 2. Build path for the curled-back triangle & revealed under-page
            frontAndBackPath.reset();
            frontAndBackPath.moveTo(bezVertex1.x, bezVertex1.y);
            frontAndBackPath.lineTo(bezVertex2.x, bezVertex2.y);
            frontAndBackPath.lineTo(bezStart2.x, bezStart2.y);
            frontAndBackPath.lineTo(corner.x, corner.y);
            frontAndBackPath.lineTo(bezStart1.x, bezStart1.y);
            frontAndBackPath.close();

            // Draw revealed next page clipped to the exposed region inside foldPath
            canvas.save();
            canvas.clipPath(foldPath);
            canvas.clipPath(frontAndBackPath);
            canvas.drawBitmap(backBitmap, 0f, 0f, null);
            // Smooth linear gradient shadow cast onto the revealed page near the curl crease
            float vx = bezVertex2.x - bezVertex1.x;
            float vy = bezVertex2.y - bezVertex1.y;
            float vLen = (float) Math.hypot(vx, vy);
            if (vLen > 1f) {
                float nx = vy / vLen;
                float ny = -vx / vLen;
                if (nx * (corner.x - bezVertex1.x) + ny * (corner.y - bezVertex1.y) < 0f) {
                    nx = -nx;
                    ny = -ny;
                }
                float shadowDist = 28f * dp;
                float mx = (bezVertex1.x + bezVertex2.x) * 0.5f;
                float my = (bezVertex1.y + bezVertex2.y) * 0.5f;
                float angleDeg = (float) Math.toDegrees(Math.atan2(ny, nx));
                LinearGradient grad = dark ? castDarkGrad : castLightGrad;
                shadowMatrix.reset();
                shadowMatrix.setScale(shadowDist, 1f);
                shadowMatrix.postRotate(angleDeg);
                shadowMatrix.postTranslate(mx - nx * 2f * dp, my - ny * 2f * dp);
                grad.setLocalMatrix(shadowMatrix);
                shadowPaint.setStyle(Paint.Style.FILL);
                shadowPaint.setShader(grad);
                canvas.drawRect(0f, 0f, w, h, shadowPaint);
                shadowPaint.setShader(null);
            }
            canvas.restore();

            // 3. Draw curled back side of the page (flipped across the fold axis)
            canvas.save();
            canvas.clipPath(foldPath);
            canvas.clipOutPath(frontAndBackPath);

            float dx = corner.x - bezCtrl1.x;
            float dy = corner.y - bezCtrl2.y;
            float hyp = (float) Math.hypot(dx, dy);
            if (hyp > 1f) {
                float ux = dx / hyp;
                float uy = -dy / hyp;
                float r00 = ux * ux - uy * uy;
                float r01 = 2f * ux * uy;
                matrixValues[0] = r00;
                matrixValues[1] = r01;
                matrixValues[2] = 0f;
                matrixValues[3] = r01;
                matrixValues[4] = -r00;
                matrixValues[5] = 0f;
                matrixValues[6] = 0f;
                matrixValues[7] = 0f;
                matrixValues[8] = 1f;
                backMatrix.setValues(matrixValues);
                backMatrix.preTranslate(-bezCtrl1.x, -bezCtrl1.y);
                backMatrix.postTranslate(bezCtrl1.x, bezCtrl1.y);

                bitmapPaint.setAlpha(dark ? 65 : 52);
                canvas.drawColor(paperColor);
                canvas.drawBitmap(frontBitmap, backMatrix, bitmapPaint);
                backTintPaint.setColor(paperColor);
                backTintPaint.setAlpha(dark ? 190 : 175);
                canvas.drawRect(0f, 0f, w, h, backTintPaint);

                // Soft paper-curvature gradient shading along the curled back face
                if (vLen > 1f) {
                    float nx = vy / vLen;
                    float ny = -vx / vLen;
                    if (nx * (touch.x - bezVertex1.x) + ny * (touch.y - bezVertex1.y) < 0f) {
                        nx = -nx;
                        ny = -ny;
                    }
                    float mx = (bezVertex1.x + bezVertex2.x) * 0.5f;
                    float my = (bezVertex1.y + bezVertex2.y) * 0.5f;
                    float angleDeg = (float) Math.toDegrees(Math.atan2(ny, nx));
                    LinearGradient grad = dark ? foldDarkGrad : foldLightGrad;
                    shadowMatrix.reset();
                    shadowMatrix.setScale(24f * dp, 1f);
                    shadowMatrix.postRotate(angleDeg);
                    shadowMatrix.postTranslate(mx, my);
                    grad.setLocalMatrix(shadowMatrix);
                    shadowPaint.setStyle(Paint.Style.FILL);
                    shadowPaint.setShader(grad);
                    canvas.drawRect(0f, 0f, w, h, shadowPaint);
                    shadowPaint.setShader(null);
                }
            }
            canvas.restore();
        }

        void recycleBitmaps() {
            ready = false;
            if (frontBitmap != null) {
                frontBitmap.recycle();
                frontBitmap = null;
            }
            if (backBitmap != null) {
                backBitmap.recycle();
                backBitmap = null;
            }
            frontCanvas = null;
            backCanvas = null;
        }
    }
}
