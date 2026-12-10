package dev.novelsdb.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextClock;

final class ReaderStatusBar extends FrameLayout {
    private final TextClock clock;
    private final Indicators icons;
    private final ConnectivityManager connectivity;
    private final ConnectivityManager.NetworkCallback network = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network active, NetworkCapabilities capabilities) {
            post(ReaderStatusBar.this::updateNetwork);
        }

        @Override public void onLost(Network active) {
            post(ReaderStatusBar.this::updateNetwork);
        }
    };
    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
            icons.level = level >= 0 && scale > 0 ? Math.round(100f * level / scale) : -1;
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            icons.charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || (status == BatteryManager.BATTERY_STATUS_FULL
                    && intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0);
            icons.update();
        }
    };

    ReaderStatusBar(Context context) {
        super(context);
        connectivity = context.getSystemService(ConnectivityManager.class);
        setSideClearance(0, 0);
        clock = new TextClock(context);
        clock.setTextSize(12);
        addView(clock, new LayoutParams(-2, -2, Gravity.LEFT | Gravity.CENTER_VERTICAL));
        icons = new Indicators(context);
        addView(icons, new LayoutParams(dp(84), dp(16), Gravity.RIGHT | Gravity.CENTER_VERTICAL));
    }

    int height() {
        return Math.max(dp(26), Math.round(clock.getTextSize()) + dp(8));
    }

    void setSideClearance(int left, int right) {
        setPadding(dp(18) + left, 0, dp(18) + right, 0);
    }

    void setColors(int background, int foreground) {
        setBackgroundColor(background);
        clock.setTextColor(foreground);
        icons.paint.setColor(foreground);
        icons.invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getContext().registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        connectivity.registerDefaultNetworkCallback(network);
        updateNetwork();
    }

    @Override protected void onDetachedFromWindow() {
        connectivity.unregisterNetworkCallback(network);
        getContext().unregisterReceiver(battery);
        super.onDetachedFromWindow();
    }

    private void updateNetwork() {
        NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(connectivity.getActiveNetwork());
        icons.wifi = capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        icons.mobile = capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
        icons.update();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private final class Indicators extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path bolt = new Path();
        private int level = -1;
        private boolean charging;
        private boolean wifi;
        private boolean mobile;

        Indicators(Context context) {
            super(context);
            paint.setTextSize(11);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            bolt.moveTo(5, 1);
            bolt.lineTo(0, 8);
            bolt.lineTo(3, 8);
            bolt.lineTo(2, 14);
            bolt.lineTo(8, 6);
            bolt.lineTo(4, 6);
            bolt.close();
        }

        void update() {
            String connection = wifi ? "Wi-Fi，" : mobile ? "移动网络，" : "";
            setContentDescription(connection + (level < 0 ? "电量未知" : "电量 " + level + "%")
                + (charging ? "，正在充电" : ""));
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float scale = getResources().getDisplayMetrics().density;
            canvas.save();
            canvas.translate(getWidth(), getHeight() / 2f - 8 * scale);
            canvas.scale(scale, scale);
            float right = 0;
            if (charging) {
                canvas.translate(-8, 0);
                canvas.drawPath(bolt, paint);
                canvas.translate(8, 0);
                right -= 12;
            }
            if (level >= 0) {
                String percent = level + "%";
                right -= paint.measureText(percent);
                canvas.drawText(percent, right, 12, paint);
                right -= 4;
            }

            canvas.drawRoundRect(right - 2, 6, right, 10, 0.6f, 0.6f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.15f);
            canvas.drawRoundRect(right - 18, 3, right - 2, 13, 2, 2, paint);
            paint.setStyle(Paint.Style.FILL);
            if (level > 0) canvas.drawRect(right - 16, 5, right - 16 + 12 * level / 100f, 11, paint);
            right -= 24;
            if (wifi) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.35f);
                for (int radius = 4; radius <= 10; radius += 3) {
                    float center = right - 8;
                    canvas.drawArc(center - radius, 14 - radius, center + radius, 14 + radius,
                        225, 90, false, paint);
                }
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(right - 8, 13, 1, paint);
            } else if (mobile) {
                for (int bar = 0; bar < 4; bar++) {
                    float left = right - 15 + bar * 4;
                    canvas.drawRoundRect(left, 10 - bar * 2, left + 2.5f, 13, 0.5f, 0.5f, paint);
                }
            }
            canvas.restore();
        }
    }
}
