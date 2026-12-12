package dev.novelsdb.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.BatteryManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextClock;
import android.widget.TextView;

final class ReaderStatusBar extends LinearLayout {
    private final TextView leftTitle;
    private final TextView rightTitle;
    private final Space titleGap;
    private final LinearLayout footer;
    private final TextClock clock;
    private final BatteryView batteryView;
    private final TextView progress;
    private int topInset;
    private int bottomInset;
    private int clearanceLeft;
    private int clearanceRight;

    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || (status == BatteryManager.BATTERY_STATUS_FULL
                    && intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0);
            float fraction = level >= 0 && scale > 0 ? Math.max(0f, Math.min(1f, (float) level / scale)) : -1f;
            int percent = fraction >= 0f ? Math.round(100f * fraction) : -1;
            batteryView.setBattery(fraction, charging);
            batteryView.setContentDescription(percent < 0 ? "电量未知"
                : "电量 " + percent + "%" + (charging ? "，正在充电" : ""));
        }
    };

    ReaderStatusBar(Context context) {
        super(context);
        setGravity(Gravity.CENTER_VERTICAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        leftTitle = label(Gravity.START, TextUtils.TruncateAt.END);
        rightTitle = label(Gravity.END, TextUtils.TruncateAt.MIDDLE);
        titleGap = new Space(context);
        addView(leftTitle, new LayoutParams(0, -2, 2f));
        addView(titleGap, new LayoutParams(dp(12), 1));
        addView(rightTitle, new LayoutParams(0, -2, 1f));
        setTitleClearance(0, 0, 0);

        footer = new LinearLayout(context);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        applyFooterPadding();

        progress = label(Gravity.START, TextUtils.TruncateAt.END);
        LayoutParams progressLayout = new LayoutParams(0, -2, 1f);
        progressLayout.setMarginEnd(dp(12));
        footer.addView(progress, progressLayout);

        clock = new TextClock(context);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("HH:mm");
        clock.setTextSize(11.5f);
        clock.setSingleLine();
        footer.addView(clock, new LayoutParams(-2, -2));

        batteryView = new BatteryView(context);
        LayoutParams batteryLayout = new LayoutParams(dp(20), dp(11));
        batteryLayout.setMarginStart(dp(6));
        footer.addView(batteryView, batteryLayout);
    }

    private TextView label(int gravity, TextUtils.TruncateAt ellipsis) {
        TextView label = new TextView(getContext());
        label.setTextSize(11.5f);
        label.setSingleLine();
        label.setEllipsize(ellipsis);
        label.setGravity(gravity);
        return label;
    }

    LinearLayout footer() { return footer; }

    int height() { return Math.max(dp(26), Math.round(clock.getTextSize()) + dp(10)); }

    int totalHeight() { return topInset + height(); }

    int footerTotalHeight() { return bottomInset + height(); }

    void setSystemInsets(int topPx, int bottomPx) {
        int clampedTop = Math.max(0, topPx);
        int clampedBottom = Math.max(0, bottomPx);
        if (topInset != clampedTop) {
            topInset = clampedTop;
            applyHeaderPadding();
        }
        if (bottomInset != clampedBottom) {
            bottomInset = clampedBottom;
            applyFooterPadding();
        }
    }

    void setTitleClearance(int left, int right, int gap) {
        clearanceLeft = left;
        clearanceRight = right;
        applyHeaderPadding();
        LayoutParams layout = (LayoutParams) titleGap.getLayoutParams();
        int width = Math.max(dp(12), gap);
        if (layout.width != width) {
            layout.width = width;
            titleGap.setLayoutParams(layout);
        }
    }

    private void applyHeaderPadding() {
        setPadding(dp(22) + clearanceLeft, topInset, dp(22) + clearanceRight, 0);
    }

    private void applyFooterPadding() {
        footer.setPadding(dp(22), 0, dp(22), bottomInset);
    }

    void setReadingInfo(String left, String right, String position) {
        if (!TextUtils.equals(leftTitle.getText(), left)) leftTitle.setText(left);
        if (!TextUtils.equals(rightTitle.getText(), right)) rightTitle.setText(right);
        if (!TextUtils.equals(progress.getText(), position)) progress.setText(position);
    }

    void setColors(int background, int foreground, boolean ink) {
        setBackgroundColor(background);
        footer.setBackgroundColor(background);
        leftTitle.setTextColor(foreground);
        rightTitle.setTextColor(foreground);
        clock.setTextColor(foreground);
        progress.setTextColor(foreground);
        batteryView.setColor(foreground, background, ink);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getContext().registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    @Override protected void onDetachedFromWindow() {
        getContext().unregisterReceiver(battery);
        super.onDetachedFromWindow();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class BatteryView extends View {
        private final float dp;
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint boltPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint boltStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF body = new RectF();
        private final RectF fill = new RectF();
        private final RectF cap = new RectF();
        private final Path bolt = new Path();
        private float level = -1f;
        private boolean charging;

        BatteryView(Context context) {
            super(context);
            dp = context.getResources().getDisplayMetrics().density;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(1.1f * dp);
            fillPaint.setStyle(Paint.Style.FILL);
            boltPaint.setStyle(Paint.Style.FILL);
            boltStrokePaint.setStyle(Paint.Style.STROKE);
            boltStrokePaint.setStrokeWidth(1.4f * dp);
            boltStrokePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setColor(int fg, int bg, boolean ink) {
            borderPaint.setColor(fg);
            fillPaint.setColor(fg);
            boltPaint.setColor(ink ? fg : 0xFF4CAF50);
            boltStrokePaint.setColor(ink ? bg : 0);
            invalidate();
        }

        void setBattery(float fraction, boolean charging) {
            this.level = fraction;
            this.charging = charging;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float bw = w - 2.6f * dp;
            float bh = 10.2f * dp;
            float top = (h - bh) / 2f;
            float r = 2.0f * dp;

            body.set(0.6f * dp, top, bw, top + bh);
            canvas.drawRoundRect(body, r, r, borderPaint);

            // Terminal nub on right
            float nubH = 4.0f * dp;
            cap.set(bw + 0.6f * dp, (h - nubH) / 2f, bw + 2.0f * dp, (h + nubH) / 2f);
            canvas.drawRoundRect(cap, 0.8f * dp, 0.8f * dp, fillPaint);

            if (level >= 0f) {
                float pad = 1.8f * dp;
                float innerMaxW = Math.max(0f, body.width() - pad * 2f);
                float fillW = Math.max(1.5f * dp, innerMaxW * level);
                fill.set(body.left + pad, body.top + pad, body.left + pad + fillW, body.bottom - pad);
                canvas.drawRoundRect(fill, 0.9f * dp, 0.9f * dp, fillPaint);
            }

            if (charging) {
                float cx = body.centerX();
                float cy = body.centerY();
                bolt.reset();
                bolt.moveTo(cx + 0.8f * dp, cy - 3.6f * dp);
                bolt.lineTo(cx - 2.2f * dp, cy + 0.4f * dp);
                bolt.lineTo(cx - 0.1f * dp, cy + 0.4f * dp);
                bolt.lineTo(cx - 0.8f * dp, cy + 3.6f * dp);
                bolt.lineTo(cx + 2.2f * dp, cy - 0.4f * dp);
                bolt.lineTo(cx + 0.1f * dp, cy - 0.4f * dp);
                bolt.close();
                if (boltStrokePaint.getColor() != 0) canvas.drawPath(bolt, boltStrokePaint);
                canvas.drawPath(bolt, boltPaint);
            }
        }
    }
}
