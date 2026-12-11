package dev.novelsdb.android;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.SeekBar;

final class ReaderIcons {
    private ReaderIcons() {}

    private static float dp(Context context, float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }

    private static int dpInt(Context context, float value) {
        return Math.round(dp(context, value));
    }

    private abstract static class BaseIcon extends Drawable {
        final float dp;
        final int width;
        final int height;
        final int color;
        final Paint stroke;
        final Paint fill;

        BaseIcon(Context context, float widthDp, float heightDp, int color) {
            this.dp = context.getResources().getDisplayMetrics().density;
            this.width = Math.round(widthDp * dp);
            this.height = Math.round(heightDp * dp);
            this.color = color;
            stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.65f * dp);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setColor(color);
            fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(color);
        }

        @Override public int getIntrinsicWidth() { return width; }
        @Override public int getIntrinsicHeight() { return height; }
        @Override public void setAlpha(int alpha) {
            stroke.setAlpha(alpha);
            fill.setAlpha(alpha);
        }
        @Override public void setColorFilter(ColorFilter filter) {
            stroke.setColorFilter(filter);
            fill.setColorFilter(filter);
        }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static Drawable backChevron(Context context, int color) {
        return new BaseIcon(context, 22, 22, color) {
            private final Path path = new Path();

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float s = Math.min(b.width(), b.height()) / 22f;
                path.reset();
                path.moveTo(cx + 3.5f * s, cy - 6.5f * s);
                path.lineTo(cx - 3.5f * s, cy);
                path.lineTo(cx + 3.5f * s, cy + 6.5f * s);
                stroke.setStrokeWidth(1.85f * dp);
                canvas.drawPath(path, stroke);
            }
        };
    }

    static Drawable chevronRight(Context context, int color) {
        return new BaseIcon(context, 14, 14, color) {
            private final Path path = new Path();

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float s = Math.min(b.width(), b.height()) / 14f;
                path.reset();
                path.moveTo(cx - 2.2f * s, cy - 4.2f * s);
                path.lineTo(cx + 2.4f * s, cy);
                path.lineTo(cx - 2.2f * s, cy + 4.2f * s);
                stroke.setStrokeWidth(1.5f * dp);
                canvas.drawPath(path, stroke);
            }
        };
    }

    static Drawable smallTriangleRight(Context context, int color) {
        return new BaseIcon(context, 8, 10, color) {
            private final Path path = new Path();

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float s = Math.min(b.width() / 8f, b.height() / 10f);
                path.reset();
                path.moveTo(cx - 2f * s, cy - 3.2f * s);
                path.lineTo(cx + 2.4f * s, cy);
                path.lineTo(cx - 2f * s, cy + 3.2f * s);
                path.close();
                canvas.drawPath(path, fill);
            }
        };
    }

    static Drawable moreVertical(Context context, int color) {
        return new BaseIcon(context, 22, 22, color) {
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float r = 1.45f * dp;
                float gap = 5.5f * dp;
                canvas.drawCircle(cx, cy - gap, r, fill);
                canvas.drawCircle(cx, cy, r, fill);
                canvas.drawCircle(cx, cy + gap, r, fill);
            }
        };
    }

    static Drawable toc(Context context, int color, boolean filled) {
        return new BaseIcon(context, 22, 22, color) {
            private final RectF rect = new RectF();
            private final Paint cutout = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float w = 14.5f * dp;
                float h = 16.5f * dp;
                rect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
                float r = 2.6f * dp;
                if (filled) {
                    canvas.drawRoundRect(rect, r, r, fill);
                    cutout.setColor(Color.WHITE);
                    cutout.setStyle(Paint.Style.STROKE);
                    cutout.setStrokeWidth(1.6f * dp);
                    cutout.setStrokeCap(Paint.Cap.ROUND);
                    for (int i = -1; i <= 1; i++) {
                        float y = cy + i * 3.6f * dp;
                        canvas.drawCircle(cx - 3.6f * dp, y, 0.85f * dp, cutout);
                        canvas.drawLine(cx - 1.1f * dp, y, cx + 3.8f * dp, y, cutout);
                    }
                } else {
                    canvas.drawRoundRect(rect, r, r, stroke);
                    for (int i = -1; i <= 1; i++) {
                        float y = cy + i * 3.6f * dp;
                        canvas.drawCircle(cx - 3.6f * dp, y, 0.85f * dp, fill);
                        canvas.drawLine(cx - 1.1f * dp, y, cx + 3.8f * dp, y, stroke);
                    }
                }
            }
        };
    }

    static Drawable brightness(Context context, int color, boolean filled) {
        return new BaseIcon(context, 22, 22, color) {
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float r = 4.6f * dp;
                if (filled) {
                    canvas.drawCircle(cx, cy, r, fill);
                } else {
                    canvas.drawCircle(cx, cy, r, stroke);
                }
                float inner = 6.9f * dp;
                float outer = 9.0f * dp;
                for (int i = 0; i < 8; i++) {
                    double angle = i * Math.PI / 4.0;
                    float cos = (float) Math.cos(angle);
                    float sin = (float) Math.sin(angle);
                    canvas.drawLine(cx + inner * cos, cy + inner * sin,
                        cx + outer * cos, cy + outer * sin, stroke);
                }
            }
        };
    }

    static Drawable nightMode(Context context, int color, boolean isNight) {
        if (isNight) return brightness(context, color, true);
        return new BaseIcon(context, 22, 22, color) {
            private final Path moon = new Path();
            private final Path outerPath = new Path();
            private final Path innerPath = new Path();

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                outerPath.reset();
                innerPath.reset();
                outerPath.addCircle(cx, cy, 8.3f * dp, Path.Direction.CW);
                innerPath.addCircle(cx + 3.5f * dp, cy - 2.3f * dp, 7.3f * dp, Path.Direction.CW);
                moon.op(outerPath, innerPath, Path.Op.DIFFERENCE);
                canvas.drawPath(moon, stroke);
            }
        };
    }

    static Drawable settings(Context context, int color, boolean filled) {
        return new BaseIcon(context, 22, 22, color) {
            private final Path hex = new Path();
            private final Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float r = 8.2f * dp;
                hex.reset();
                for (int i = 0; i < 6; i++) {
                    double a = Math.PI / 6.0 + i * Math.PI / 3.0;
                    float x = cx + r * (float) Math.cos(a);
                    float y = cy + r * (float) Math.sin(a);
                    if (i == 0) hex.moveTo(x, y);
                    else hex.lineTo(x, y);
                }
                hex.close();
                if (filled) {
                    canvas.drawPath(hex, fill);
                    hole.setColor(Color.WHITE);
                    hole.setStyle(Paint.Style.STROKE);
                    hole.setStrokeWidth(1.8f * dp);
                    canvas.drawCircle(cx, cy, 2.8f * dp, hole);
                } else {
                    canvas.drawPath(hex, stroke);
                    canvas.drawCircle(cx, cy, 2.8f * dp, stroke);
                }
            }
        };
    }

    static Drawable spacing(Context context, int level, int color) {
        return new BaseIcon(context, 22, 16, color) {
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                int lines = 5 - Math.max(0, Math.min(3, level));
                float gap = lines >= 4 ? 2.5f * dp : lines == 3 ? 3.4f * dp : 4.6f * dp;
                float halfW = 7.5f * dp;
                float total = (lines - 1) * gap;
                float startY = cy - total / 2f;
                stroke.setStrokeWidth(1.35f * dp);
                for (int i = 0; i < lines; i++) {
                    float y = startY + i * gap;
                    canvas.drawLine(cx - halfW, y, cx + halfW, y, stroke);
                }
            }
        };
    }

    static Drawable brightnessEnd(Context context, int color, boolean high) {
        return new BaseIcon(context, 16, 16, color) {
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                stroke.setStrokeWidth(1.3f * dp);
                float r = high ? 3.2f * dp : 2.6f * dp;
                canvas.drawCircle(cx, cy, r, stroke);
                float inner = r + 1.5f * dp;
                float outer = r + (high ? 3.2f : 2.3f) * dp;
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4.0;
                    canvas.drawLine(cx + inner * (float) Math.cos(a), cy + inner * (float) Math.sin(a),
                        cx + outer * (float) Math.cos(a), cy + outer * (float) Math.sin(a), stroke);
                }
            }
        };
    }

    static Drawable search(Context context, int color) {
        return new BaseIcon(context, 22, 22, color) {
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX() - 1.2f * dp;
                float cy = b.exactCenterY() - 1.2f * dp;
                float r = 5.6f * dp;
                canvas.drawCircle(cx, cy, r, stroke);
                canvas.drawLine(cx + r * 0.72f, cy + r * 0.72f,
                    cx + r * 1.45f, cy + r * 1.45f, stroke);
            }
        };
    }

    static Drawable bookmark(Context context, int color, boolean filled) {
        return new BaseIcon(context, 22, 22, color) {
            private final Path path = new Path();

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float hw = 5.4f * dp;
                float hh = 7.4f * dp;
                path.reset();
                path.moveTo(cx - hw, cy - hh);
                path.lineTo(cx + hw, cy - hh);
                path.lineTo(cx + hw, cy + hh);
                path.lineTo(cx, cy + hh - 3.6f * dp);
                path.lineTo(cx - hw, cy + hh);
                path.close();
                canvas.drawPath(path, filled ? fill : stroke);
            }
        };
    }

    static Drawable share(Context context, int color) {
        return new BaseIcon(context, 22, 22, color) {
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float r = 2.1f * dp;
                float lx = cx - 5.2f * dp;
                float rx = cx + 4.8f * dp;
                float ty = cy - 5.2f * dp;
                float by = cy + 5.2f * dp;
                canvas.drawLine(lx + r * 0.7f, cy - r * 0.4f, rx - r * 0.7f, ty + r * 0.4f, stroke);
                canvas.drawLine(lx + r * 0.7f, cy + r * 0.4f, rx - r * 0.7f, by - r * 0.4f, stroke);
                canvas.drawCircle(lx, cy, r, stroke);
                canvas.drawCircle(rx, ty, r, stroke);
                canvas.drawCircle(rx, by, r, stroke);
            }
        };
    }

    static Drawable folder(Context context, int color) {
        return new BaseIcon(context, 22, 22, color) {
            private final Path path = new Path();

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float hw = 7.5f * dp;
                float hh = 5.8f * dp;
                path.reset();
                path.moveTo(cx - hw, cy - hh);
                path.lineTo(cx - 1.5f * dp, cy - hh);
                path.lineTo(cx + 0.5f * dp, cy - hh + 2.2f * dp);
                path.lineTo(cx + hw, cy - hh + 2.2f * dp);
                path.lineTo(cx + hw, cy + hh);
                path.lineTo(cx - hw, cy + hh);
                path.close();
                canvas.drawPath(path, stroke);
            }
        };
    }

    static Drawable sliders(Context context, int color) {
        return new BaseIcon(context, 22, 22, color) {
            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float hw = 7.5f * dp;
                float[] ys = {cy - 4.5f * dp, cy, cy + 4.5f * dp};
                float[] xs = {cx - 2.6f * dp, cx + 2.6f * dp, cx - 1.0f * dp};
                for (int i = 0; i < 3; i++) {
                    canvas.drawLine(cx - hw, ys[i], cx + hw, ys[i], stroke);
                    canvas.drawCircle(xs[i], ys[i], 1.7f * dp, fill);
                }
            }
        };
    }

    static Drawable fastScrollThumb(Context context, int bg, int fg) {
        return new Drawable() {
            private final float dp = context.getResources().getDisplayMetrics().density;
            private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rect = new RectF();
            private final Path arrow = new Path();

            {
                bgPaint.setStyle(Paint.Style.FILL);
                bgPaint.setColor(bg);
                fgPaint.setStyle(Paint.Style.FILL);
                fgPaint.setColor(fg);
                fgPaint.setStrokeCap(Paint.Cap.ROUND);
                fgPaint.setStrokeWidth(1.2f * dp);
            }

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                rect.set(b.left, b.top, b.right, b.bottom);
                float r = Math.min(b.width(), b.height()) / 2f;
                canvas.drawRoundRect(rect, r, r, bgPaint);
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                // Up triangle
                arrow.reset();
                arrow.moveTo(cx, cy - 11 * dp);
                arrow.lineTo(cx - 2.8f * dp, cy - 7 * dp);
                arrow.lineTo(cx + 2.8f * dp, cy - 7 * dp);
                arrow.close();
                canvas.drawPath(arrow, fgPaint);
                // Center grip lines
                for (int i = -1; i <= 1; i++) {
                    float y = cy + i * 2.5f * dp;
                    canvas.drawLine(cx - 3.2f * dp, y, cx + 3.2f * dp, y, fgPaint);
                }
                // Down triangle
                arrow.reset();
                arrow.moveTo(cx, cy + 11 * dp);
                arrow.lineTo(cx - 2.8f * dp, cy + 7 * dp);
                arrow.lineTo(cx + 2.8f * dp, cy + 7 * dp);
                arrow.close();
                canvas.drawPath(arrow, fgPaint);
            }

            @Override public int getIntrinsicWidth() { return Math.round(16 * dp); }
            @Override public int getIntrinsicHeight() { return Math.round(40 * dp); }
            @Override public void setAlpha(int alpha) { bgPaint.setAlpha(alpha); fgPaint.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) {
                bgPaint.setColorFilter(cf);
                fgPaint.setColorFilter(cf);
            }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    static Drawable chevronDown(Context context, int color) {
        return new BaseIcon(context, 20, 20, color) {
            private final Path path = new Path();

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float s = Math.min(b.width(), b.height()) / 20f;
                path.reset();
                path.moveTo(cx - 5.5f * s, cy - 2.2f * s);
                path.lineTo(cx, cy + 3.2f * s);
                path.lineTo(cx + 5.5f * s, cy - 2.2f * s);
                stroke.setStrokeWidth(1.75f * dp);
                canvas.drawPath(path, stroke);
            }
        };
    }

    static Drawable flipModePreview(Context context, ReaderStyle.FlipMode mode,
                                    int fg, int muted, int paperBg, int cardBg) {
        return new BaseIcon(context, 56, 72, fg) {
            private final RectF card = new RectF();
            private final RectF line = new RectF();
            private final Path path = new Path();
            private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint mutedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                cardPaint.setStyle(Paint.Style.FILL);
                mutedPaint.setStyle(Paint.Style.FILL);
                mutedPaint.setColor(muted);
                mutedPaint.setAlpha(95);
            }

            private void drawLines(Canvas canvas, float left, float top, float width, int count, float gap) {
                float h = 2.6f * dp;
                for (int i = 0; i < count; i++) {
                    float w = i == count - 1 ? width * 0.65f : width;
                    line.set(left, top + i * gap, left + w, top + i * gap + h);
                    canvas.drawRoundRect(line, h / 2f, h / 2f, mutedPaint);
                }
            }

            private void drawLeftArrow(Canvas canvas, float cx, float cy) {
                stroke.setColor(muted);
                stroke.setStrokeWidth(1.3f * dp);
                canvas.drawLine(cx - 5f * dp, cy, cx + 5f * dp, cy, stroke);
                path.reset();
                path.moveTo(cx - 1.5f * dp, cy - 3f * dp);
                path.lineTo(cx - 5f * dp, cy);
                path.lineTo(cx - 1.5f * dp, cy + 3f * dp);
                canvas.drawPath(path, stroke);
            }

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                float l = b.left + 4f * dp;
                float t = b.top + 4f * dp;
                float r = b.right - 4f * dp;
                float bt = b.bottom - 4f * dp;
                float rad = 4f * dp;

                cardPaint.setColor(paperBg);
                card.set(l, t, r, bt);
                canvas.drawRoundRect(card, rad, rad, cardPaint);

                switch (mode) {
                    case SIMULATION -> {
                        drawLines(canvas, l + 6f * dp, t + 9f * dp, (r - l) - 12f * dp, 4, 6.2f * dp);
                        // Curled bottom-right corner
                        float fold = 15f * dp;
                        path.reset();
                        path.moveTo(r - fold, bt);
                        path.lineTo(r, bt - fold);
                        path.lineTo(r, bt);
                        path.close();
                        cardPaint.setColor(cardBg);
                        canvas.drawPath(path, cardPaint);

                        path.reset();
                        path.moveTo(r - fold, bt);
                        path.quadTo(r - fold * 0.7f, bt - fold * 0.7f, r, bt - fold);
                        path.lineTo(r - fold, bt - fold);
                        path.close();
                        mutedPaint.setAlpha(60);
                        canvas.drawPath(path, mutedPaint);
                        mutedPaint.setAlpha(95);
                        drawLeftArrow(canvas, l + 13f * dp, bt - 9f * dp);
                    }
                    case COVER -> {
                        // Underlying shadow strip on right
                        cardPaint.setColor(muted);
                        cardPaint.setAlpha(36);
                        card.set(r - 9f * dp, t, r, bt);
                        canvas.drawRoundRect(card, rad, rad, cardPaint);
                        // Overlapping front page
                        cardPaint.setColor(paperBg);
                        cardPaint.setAlpha(255);
                        card.set(l, t, r - 6f * dp, bt);
                        canvas.drawRoundRect(card, rad, rad, cardPaint);
                        stroke.setColor(muted);
                        stroke.setAlpha(90);
                        stroke.setStrokeWidth(1f * dp);
                        canvas.drawLine(r - 6f * dp, t + 2f * dp, r - 6f * dp, bt - 2f * dp, stroke);
                        stroke.setAlpha(255);
                        drawLines(canvas, l + 6f * dp, t + 9f * dp, (r - l) - 18f * dp, 4, 6.2f * dp);
                        drawLeftArrow(canvas, l + 13f * dp, bt - 9f * dp);
                    }
                    case SCROLL -> {
                        float midY = (t + bt) * 0.5f;
                        drawLines(canvas, l + 6f * dp, t + 7f * dp, (r - l) - 12f * dp, 2, 5.5f * dp);
                        drawLines(canvas, l + 6f * dp, midY + 9f * dp, (r - l) - 12f * dp, 2, 5.5f * dp);
                        stroke.setColor(muted);
                        stroke.setStrokeWidth(1.25f * dp);
                        float ax = l + 11f * dp;
                        canvas.drawLine(ax, midY - 12f * dp, ax, midY + 12f * dp, stroke);
                        path.reset();
                        path.moveTo(ax - 3f * dp, midY - 8.5f * dp);
                        path.lineTo(ax, midY - 12f * dp);
                        path.lineTo(ax + 3f * dp, midY - 8.5f * dp);
                        path.moveTo(ax - 3f * dp, midY + 8.5f * dp);
                        path.lineTo(ax, midY + 12f * dp);
                        path.lineTo(ax + 3f * dp, midY + 8.5f * dp);
                        canvas.drawPath(path, stroke);
                    }
                    case NONE -> {
                        drawLines(canvas, l + 6f * dp, t + 11f * dp, (r - l) - 12f * dp, 6, 7.2f * dp);
                    }
                    case SLIDE -> {
                        float midX = (l + r) * 0.5f;
                        drawLines(canvas, l + 4f * dp, t + 9f * dp, midX - l - 7f * dp, 4, 6.2f * dp);
                        drawLines(canvas, midX + 3f * dp, t + 9f * dp, r - midX - 7f * dp, 4, 6.2f * dp);
                        stroke.setColor(muted);
                        stroke.setAlpha(80);
                        stroke.setStrokeWidth(1f * dp);
                        canvas.drawLine(midX, t + 4f * dp, midX, bt - 15f * dp, stroke);
                        stroke.setAlpha(255);
                        drawLeftArrow(canvas, midX, bt - 9f * dp);
                    }
                }
            }
        };
    }

    static GradientDrawable topShadow(boolean dark) {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {dark ? 0x44000000 : 0x1A000000, 0x00000000});
    }

    static GradientDrawable bottomShadow(boolean dark) {
        return new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
            new int[] {dark ? 0x44000000 : 0x1A000000, 0x00000000});
    }

    static GradientDrawable pillDrawable(int bgColor, int radiusPx, int strokeWidthPx, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) d.setStroke(strokeWidthPx, strokeColor);
        return d;
    }

    static GradientDrawable topRoundedSheetDrawable(int bgColor, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadii(new float[] {radiusPx, radiusPx, radiusPx, radiusPx, 0, 0, 0, 0});
        return d;
    }

    static void styleSeekBar(SeekBar bar, int trackColor, int fillColor, int thumbColor,
                             int thumbBorderColor, int trackHeightPx, int thumbSizePx) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(trackColor);
        bg.setCornerRadius(trackHeightPx / 2f);
        bg.setSize(-1, trackHeightPx);

        GradientDrawable fillShape = new GradientDrawable();
        fillShape.setColor(fillColor);
        fillShape.setCornerRadius(trackHeightPx / 2f);
        fillShape.setSize(-1, trackHeightPx);
        ClipDrawable progress = new ClipDrawable(fillShape, Gravity.START, ClipDrawable.HORIZONTAL);

        LayerDrawable layers = new LayerDrawable(new Drawable[] {bg, progress});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        layers.setLayerGravity(0, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        layers.setLayerGravity(1, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        layers.setLayerHeight(0, trackHeightPx);
        layers.setLayerHeight(1, trackHeightPx);
        bar.setProgressDrawable(layers);

        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(thumbColor);
        thumb.setSize(thumbSizePx, thumbSizePx);
        thumb.setStroke(Math.max(1, thumbSizePx / 12), thumbBorderColor);
        bar.setThumb(thumb);
        bar.setThumbOffset(thumbSizePx / 2);
        bar.setSplitTrack(false);
    }

    static final class PillSwitch extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private boolean checked;
        private float position;
        private int onColor = 0xFF3C7EF4;
        private int offColor = 0xFFCACBCC;
        private int thumbColor = Color.WHITE;
        private ValueAnimator animator;
        private OnToggleListener listener;

        interface OnToggleListener {
            void onToggle(boolean checked);
        }

        PillSwitch(Context context) {
            super(context);
            setClickable(true);
            setFocusable(true);
            thumbPaint.setColor(thumbColor);
            setOnClickListener(v -> {
                setChecked(!checked, true);
                if (listener != null) listener.onToggle(checked);
            });
        }

        void setOnToggleListener(OnToggleListener listener) {
            this.listener = listener;
        }

        void setColors(int onColor, int offColor, int thumbColor) {
            this.onColor = onColor;
            this.offColor = offColor;
            this.thumbColor = thumbColor;
            thumbPaint.setColor(thumbColor);
            invalidate();
        }

        boolean isChecked() { return checked; }

        void setChecked(boolean value, boolean animate) {
            if (checked == value && (!animate || position == (value ? 1f : 0f))) return;
            checked = value;
            if (animator != null) animator.cancel();
            float target = value ? 1f : 0f;
            if (!animate) {
                position = target;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(position, target);
            animator.setDuration(160);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                position = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override public boolean performClick() {
            return super.performClick();
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(dpInt(getContext(), 44), dpInt(getContext(), 24));
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = h / 2f;
            trackRect.set(0, 0, w, h);
            trackPaint.setColor(blend(offColor, onColor, position));
            canvas.drawRoundRect(trackRect, r, r, trackPaint);

            float pad = dp(getContext(), 2.2f);
            float thumbR = (h - pad * 2f) / 2f;
            float cx = pad + thumbR + (w - (pad + thumbR) * 2f) * position;
            canvas.drawCircle(cx, h / 2f, thumbR, thumbPaint);
        }

        private static int blend(int c1, int c2, float t) {
            int a = Math.round(Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * t);
            int r = Math.round(Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t);
            int g = Math.round(Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t);
            int b = Math.round(Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t);
            return Color.argb(a, r, g, b);
        }
    }
}
