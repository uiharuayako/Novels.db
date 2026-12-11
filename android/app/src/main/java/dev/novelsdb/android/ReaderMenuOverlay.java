package dev.novelsdb.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;

final class ReaderMenuOverlay {
    interface Host {
        void onExitReader();
        void onStepChapter(int direction);
        void onScrubProgress(float fraction);
        void onCommitProgress(float fraction);
        String previewChapterForFraction(float fraction);
        void onTypographyChanged();
        void onAppearanceChanged();
        void onBrightnessChanged();
        void onToggleNightMode();
        void onToggleInk();
        void onToggleVolumeKeys();
        void onOpenGlobalSettings();
        void onOpenSearch();
        void onToggleBookmark();
        boolean isCurrentPageBookmarked();
        void onShareBook();
        void onOpenToc(ReaderTocSheet sheet);
        void onMenuClosed();
        boolean isInk();
        boolean isVolumePageKeys();
        boolean canGoNextChapterOrBook();
        boolean canGoPrevChapter();
    }

    static final int PANEL_PROGRESS = 0;
    static final int PANEL_BRIGHTNESS = 1;
    static final int PANEL_SETTINGS = 2;

    private final Context context;
    private final ReaderStyle style;
    private final Host host;

    private final FrameLayout root;
    private final View dismissBackdrop;
    private final LinearLayout topWrap;
    private final LinearLayout topBar;
    private final ImageView backButton;
    private final TextView titleView;
    private final ImageView moreButton;
    private final View topDivider;

    private final LinearLayout previewBubble;
    private final TextView previewChapter;
    private final TextView previewPercent;

    private final LinearLayout bottomChrome;
    private final View bottomDivider;
    private final FrameLayout subPanelHolder;

    // Progress sub-panel
    private final LinearLayout progressPanel;
    private final TextView prevChapterBtn;
    private final SeekBar progressSeek;
    private final TextView nextChapterBtn;

    // Brightness sub-panel
    private final LinearLayout brightnessPanel;
    private final ImageView brightLowIcon;
    private final SeekBar brightnessSeek;
    private final ImageView brightHighIcon;
    private final TextView sysBrightLabel;
    private final ReaderIcons.PillSwitch sysBrightSwitch;
    private final TextView eyeCareLabel;
    private final ReaderIcons.PillSwitch eyeCareSwitch;

    // Settings sub-panel
    private final LinearLayout settingsPanel;
    private final TextView fontMinusBtn;
    private final TextView fontSizeLabel;
    private final TextView fontPlusBtn;
    private final TextView fontFamilyBtn;
    private final FrameLayout[] spacingPills = new FrameLayout[4];
    private final ImageView[] spacingIcons = new ImageView[4];
    private final TextView volumePillBtn;
    private final View[] colorSwatches = new View[5];
    private final TextView inkPillBtn;
    private final TextView searchActionBtn;
    private final ImageView searchArrow;
    private final TextView flipActionBtn;
    private final ImageView flipArrow;
    private final TextView globalSettingsBtn;
    private final ImageView globalArrow;

    // Persistent 4-tab bottom bar
    private final LinearLayout bottomTabBar;
    private final LinearLayout[] tabItems = new LinearLayout[4];
    private final ImageView[] tabIcons = new ImageView[4];
    private final TextView[] tabLabels = new TextView[4];

    // Nested sheets
    private final ReaderTocSheet tocSheet;
    private final FrameLayout moreSheetOverlay;
    private final View moreScrim;
    private final LinearLayout moreSheet;
    private final ImageView[] moreActionIcons = new ImageView[5];
    private final TextView[] moreActionLabels = new TextView[5];
    private final View moreGap;
    private final TextView moreCancel;

    private final FrameLayout flipSheetOverlay;
    private final View flipScrim;
    private final LinearLayout flipSheet;
    private final TextView flipTitle;
    private final View flipTitleDivider;
    private final TextView[] flipRowLabels = new TextView[ReaderStyle.FlipMode.values().length];
    private final TextView[] flipRowSubs = new TextView[ReaderStyle.FlipMode.values().length];
    private final TextView[] flipRowChecks = new TextView[ReaderStyle.FlipMode.values().length];
    private final View[] flipRowDividers = new View[ReaderStyle.FlipMode.values().length];
    private final View flipGap;
    private final TextView flipCancel;

    private boolean menuOpen;
    private int activePanel = PANEL_PROGRESS;
    private int topInset;
    private int bottomInset;
    private boolean updatingSeek;

    ReaderMenuOverlay(Context context, ReaderStyle style, Host host, ReaderTocSheet.Listener tocListener) {
        this.context = context;
        this.style = style;
        this.host = host;

        root = new FrameLayout(context);
        root.setVisibility(View.GONE);

        // Transparent backdrop to dismiss menu when tapping the middle reading area
        dismissBackdrop = new View(context);
        dismissBackdrop.setOnClickListener(v -> closeAll());
        root.addView(dismissBackdrop, new FrameLayout.LayoutParams(-1, -1));

        // Top Bar
        topWrap = new LinearLayout(context);
        topWrap.setOrientation(LinearLayout.VERTICAL);
        topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setClickable(true);

        backButton = new ImageView(context);
        backButton.setScaleType(ImageView.ScaleType.CENTER);
        backButton.setContentDescription("退出阅读");
        backButton.setOnClickListener(v -> host.onExitReader());
        topBar.addView(backButton, dp(52), dp(48));

        titleView = new TextView(context);
        titleView.setTextSize(15);
        titleView.setSingleLine();
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        topBar.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1f));

        moreButton = new ImageView(context);
        moreButton.setScaleType(ImageView.ScaleType.CENTER);
        moreButton.setContentDescription("更多选项");
        moreButton.setOnClickListener(v -> openMoreSheet());
        topBar.addView(moreButton, dp(52), dp(48));

        topWrap.addView(topBar, -1, -2);
        topDivider = new View(context);
        topWrap.addView(topDivider, -1, Math.max(1, dp(0.5f)));
        root.addView(topWrap, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Bottom chrome (Sub-panel + 4-tab bar)
        bottomChrome = new LinearLayout(context);
        bottomChrome.setOrientation(LinearLayout.VERTICAL);
        bottomChrome.setClickable(true);

        bottomDivider = new View(context);
        bottomChrome.addView(bottomDivider, -1, Math.max(1, dp(0.5f)));

        subPanelHolder = new FrameLayout(context);
        bottomChrome.addView(subPanelHolder, -1, -2);

        // --- Sub-panel 0: Progress ---
        progressPanel = new LinearLayout(context);
        progressPanel.setOrientation(LinearLayout.HORIZONTAL);
        progressPanel.setGravity(Gravity.CENTER_VERTICAL);
        progressPanel.setPadding(dp(8), dp(8), dp(8), dp(8));

        prevChapterBtn = new TextView(context);
        prevChapterBtn.setText("上一章");
        prevChapterBtn.setTextSize(13.5f);
        prevChapterBtn.setGravity(Gravity.CENTER);
        prevChapterBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        prevChapterBtn.setOnClickListener(v -> host.onStepChapter(-1));
        progressPanel.addView(prevChapterBtn, -2, dp(44));

        progressSeek = new SeekBar(context);
        progressSeek.setMax(1000);
        progressSeek.setPadding(dp(10), 0, dp(10), 0);
        progressSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser || updatingSeek) return;
                float fraction = value / 1000f;
                showPreviewBubble(fraction);
                host.onScrubProgress(fraction);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {
                showPreviewBubble(bar.getProgress() / 1000f);
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                hidePreviewBubble();
                host.onCommitProgress(bar.getProgress() / 1000f);
            }
        });
        progressPanel.addView(progressSeek, new LinearLayout.LayoutParams(0, dp(34), 1f));

        nextChapterBtn = new TextView(context);
        nextChapterBtn.setText("下一章");
        nextChapterBtn.setTextSize(13.5f);
        nextChapterBtn.setGravity(Gravity.CENTER);
        nextChapterBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        nextChapterBtn.setOnClickListener(v -> host.onStepChapter(1));
        progressPanel.addView(nextChapterBtn, -2, dp(44));
        subPanelHolder.addView(progressPanel, -1, dp(60));

        // --- Sub-panel 1: Brightness ---
        brightnessPanel = new LinearLayout(context);
        brightnessPanel.setOrientation(LinearLayout.VERTICAL);
        brightnessPanel.setVisibility(View.GONE);

        LinearLayout brightSliderRow = new LinearLayout(context);
        brightSliderRow.setOrientation(LinearLayout.HORIZONTAL);
        brightSliderRow.setGravity(Gravity.CENTER_VERTICAL);
        brightSliderRow.setPadding(dp(16), dp(14), dp(16), dp(10));
        brightLowIcon = new ImageView(context);
        brightLowIcon.setScaleType(ImageView.ScaleType.CENTER);
        brightSliderRow.addView(brightLowIcon, dp(22), dp(22));
        brightnessSeek = new SeekBar(context);
        brightnessSeek.setMax(95);
        brightnessSeek.setPadding(dp(12), 0, dp(12), 0);
        brightnessSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser || updatingSeek) return;
                style.setBrightness(0.05f + value / 100f);
                sysBrightSwitch.setChecked(false, true);
                host.onBrightnessChanged();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        brightSliderRow.addView(brightnessSeek, new LinearLayout.LayoutParams(0, dp(34), 1f));
        brightHighIcon = new ImageView(context);
        brightHighIcon.setScaleType(ImageView.ScaleType.CENTER);
        brightSliderRow.addView(brightHighIcon, dp(22), dp(22));
        brightnessPanel.addView(brightSliderRow, -1, dp(62));

        LinearLayout brightTogglesRow = new LinearLayout(context);
        brightTogglesRow.setOrientation(LinearLayout.HORIZONTAL);
        brightTogglesRow.setGravity(Gravity.CENTER_VERTICAL);
        brightTogglesRow.setPadding(dp(16), dp(2), dp(16), dp(12));

        LinearLayout sysCol = new LinearLayout(context);
        sysCol.setOrientation(LinearLayout.HORIZONTAL);
        sysCol.setGravity(Gravity.CENTER);
        sysBrightLabel = new TextView(context);
        sysBrightLabel.setText("系统亮度");
        sysBrightLabel.setTextSize(14);
        sysCol.addView(sysBrightLabel);
        sysBrightSwitch = new ReaderIcons.PillSwitch(context);
        LinearLayout.LayoutParams sw1Lp = new LinearLayout.LayoutParams(-2, -2);
        sw1Lp.setMarginStart(dp(10));
        sysCol.addView(sysBrightSwitch, sw1Lp);
        sysBrightSwitch.setOnToggleListener(checked -> {
            style.setSystemBrightness(checked);
            host.onBrightnessChanged();
        });
        brightTogglesRow.addView(sysCol, new LinearLayout.LayoutParams(0, dp(42), 1f));

        LinearLayout eyeCol = new LinearLayout(context);
        eyeCol.setOrientation(LinearLayout.HORIZONTAL);
        eyeCol.setGravity(Gravity.CENTER);
        eyeCareLabel = new TextView(context);
        eyeCareLabel.setText("护眼模式");
        eyeCareLabel.setTextSize(14);
        eyeCol.addView(eyeCareLabel);
        eyeCareSwitch = new ReaderIcons.PillSwitch(context);
        LinearLayout.LayoutParams sw2Lp = new LinearLayout.LayoutParams(-2, -2);
        sw2Lp.setMarginStart(dp(10));
        eyeCol.addView(eyeCareSwitch, sw2Lp);
        eyeCareSwitch.setOnToggleListener(checked -> {
            style.setEyeCare(checked);
            host.onAppearanceChanged();
        });
        brightTogglesRow.addView(eyeCol, new LinearLayout.LayoutParams(0, dp(42), 1f));
        brightnessPanel.addView(brightTogglesRow, -1, dp(52));
        subPanelHolder.addView(brightnessPanel, -1, -2);

        // --- Sub-panel 2: Settings ---
        settingsPanel = new LinearLayout(context);
        settingsPanel.setOrientation(LinearLayout.VERTICAL);
        settingsPanel.setPadding(dp(16), dp(14), dp(16), dp(6));
        settingsPanel.setVisibility(View.GONE);

        // Row 1: A- 20 A+ [系统字体]
        LinearLayout fontRow = new LinearLayout(context);
        fontRow.setOrientation(LinearLayout.HORIZONTAL);
        fontRow.setGravity(Gravity.CENTER_VERTICAL);
        fontMinusBtn = pillLabel("A-", 15);
        fontMinusBtn.setOnClickListener(v -> {
            if (style.stepFontSize(-1)) {
                updateFontLabel();
                host.onTypographyChanged();
            }
        });
        fontRow.addView(fontMinusBtn, dp(58), dp(34));

        fontSizeLabel = new TextView(context);
        fontSizeLabel.setTextSize(14);
        fontSizeLabel.setGravity(Gravity.CENTER);
        fontRow.addView(fontSizeLabel, dp(38), dp(34));

        fontPlusBtn = pillLabel("A+", 15);
        fontPlusBtn.setOnClickListener(v -> {
            if (style.stepFontSize(1)) {
                updateFontLabel();
                host.onTypographyChanged();
            }
        });
        fontRow.addView(fontPlusBtn, dp(58), dp(34));

        fontFamilyBtn = pillLabel("", 13.5f);
        LinearLayout.LayoutParams ffLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        ffLp.setMarginStart(dp(12));
        fontFamilyBtn.setOnClickListener(v -> {
            style.cycleFont();
            updateFontLabel();
            host.onTypographyChanged();
        });
        fontRow.addView(fontFamilyBtn, ffLp);
        settingsPanel.addView(fontRow, -1, dp(36));

        // Row 2: 4 spacing pills + 音量键
        LinearLayout spacingRow = new LinearLayout(context);
        spacingRow.setOrientation(LinearLayout.HORIZONTAL);
        spacingRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams spRowLp = new LinearLayout.LayoutParams(-1, dp(34));
        spRowLp.topMargin = dp(12);
        for (int i = 0; i < 4; i++) {
            final int level = i;
            FrameLayout pill = new FrameLayout(context);
            ImageView icon = new ImageView(context);
            icon.setScaleType(ImageView.ScaleType.CENTER);
            pill.addView(icon, new FrameLayout.LayoutParams(-1, -1));
            pill.setOnClickListener(v -> {
                style.setSpacingIndex(level);
                refreshTheme();
                host.onTypographyChanged();
            });
            spacingPills[i] = pill;
            spacingIcons[i] = icon;
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
            if (i > 0) pLp.setMarginStart(dp(10));
            spacingRow.addView(pill, pLp);
        }
        volumePillBtn = pillLabel("", 12.5f);
        LinearLayout.LayoutParams volLp = new LinearLayout.LayoutParams(dp(78), dp(34));
        volLp.setMarginStart(dp(10));
        volumePillBtn.setOnClickListener(v -> {
            host.onToggleVolumeKeys();
            refreshTheme();
        });
        spacingRow.addView(volumePillBtn, volLp);
        settingsPanel.addView(spacingRow, spRowLp);

        // Row 3: 5 background swatches + 墨水屏
        LinearLayout colorRow = new LinearLayout(context);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams colRowLp = new LinearLayout.LayoutParams(-1, dp(34));
        colRowLp.topMargin = dp(12);
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            View swatch = new View(context);
            swatch.setOnClickListener(v -> {
                style.selectSwatch(idx);
                refreshTheme();
                host.onAppearanceChanged();
            });
            colorSwatches[i] = swatch;
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
            if (i > 0) sLp.setMarginStart(dp(10));
            colorRow.addView(swatch, sLp);
        }
        inkPillBtn = pillLabel("墨水屏", 12.5f);
        LinearLayout.LayoutParams inkLp = new LinearLayout.LayoutParams(dp(78), dp(34));
        inkLp.setMarginStart(dp(10));
        inkPillBtn.setOnClickListener(v -> {
            host.onToggleInk();
            refreshTheme();
        });
        colorRow.addView(inkPillBtn, inkLp);
        settingsPanel.addView(colorRow, colRowLp);

        // Row 4: 全文搜索 ▸ | 左右覆盖 ▸ | 更多设置 ▸
        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actRowLp = new LinearLayout.LayoutParams(-1, dp(42));
        actRowLp.topMargin = dp(6);

        searchActionBtn = new TextView(context);
        searchArrow = new ImageView(context);
        actionRow.addView(triangleAction(searchActionBtn, searchArrow, "全文搜索", () -> {
            closeAll();
            host.onOpenSearch();
        }), new LinearLayout.LayoutParams(0, -1, 1f));

        flipActionBtn = new TextView(context);
        flipArrow = new ImageView(context);
        actionRow.addView(triangleAction(flipActionBtn, flipArrow, style.flipMode().label, this::openFlipSheet),
            new LinearLayout.LayoutParams(0, -1, 1f));

        globalSettingsBtn = new TextView(context);
        globalArrow = new ImageView(context);
        actionRow.addView(triangleAction(globalSettingsBtn, globalArrow, "更多设置", () -> {
            closeAll();
            host.onOpenGlobalSettings();
        }), new LinearLayout.LayoutParams(0, -1, 1f));

        settingsPanel.addView(actionRow, actRowLp);
        subPanelHolder.addView(settingsPanel, -1, -2);

        // Persistent 4-tab bottom bar (目录, 亮度, 夜间/日间, 设置)
        bottomTabBar = new LinearLayout(context);
        bottomTabBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomTabBar.setGravity(Gravity.CENTER_VERTICAL);
        String[] tabNames = {"目录", "亮度", "夜间", "设置"};
        for (int i = 0; i < 4; i++) {
            final int tabIdx = i;
            LinearLayout col = new LinearLayout(context);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            col.setClickable(true);
            ImageView icon = new ImageView(context);
            icon.setScaleType(ImageView.ScaleType.CENTER);
            col.addView(icon, dp(24), dp(24));
            TextView label = new TextView(context);
            label.setText(tabNames[i]);
            label.setTextSize(10.5f);
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-2, -2);
            lLp.topMargin = dp(2);
            col.addView(label, lLp);
            col.setOnClickListener(v -> onBottomTabClicked(tabIdx));
            tabItems[i] = col;
            tabIcons[i] = icon;
            tabLabels[i] = label;
            bottomTabBar.addView(col, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        bottomChrome.addView(bottomTabBar, -1, dp(54));
        root.addView(bottomChrome, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // Floating progress preview bubble above bottomChrome
        previewBubble = new LinearLayout(context);
        previewBubble.setOrientation(LinearLayout.VERTICAL);
        previewBubble.setGravity(Gravity.CENTER);
        previewBubble.setPadding(dp(18), dp(10), dp(18), dp(10));
        previewBubble.setVisibility(View.GONE);
        previewChapter = new TextView(context);
        previewChapter.setTextSize(13.5f);
        previewChapter.setSingleLine();
        previewChapter.setEllipsize(TextUtils.TruncateAt.END);
        previewPercent = new TextView(context);
        previewPercent.setTextSize(12);
        previewPercent.setPadding(0, dp(2), 0, 0);
        previewBubble.addView(previewChapter, -2, -2);
        previewBubble.addView(previewPercent, -2, -2);
        FrameLayout.LayoutParams bubbleLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bubbleLp.bottomMargin = dp(132);
        bubbleLp.leftMargin = dp(28);
        bubbleLp.rightMargin = dp(28);
        root.addView(previewBubble, bubbleLp);

        // TOC Bottom Sheet (mounted right above the 4-tab bottom bar)
        tocSheet = new ReaderTocSheet(context, style, host.isInk(), new ReaderTocSheet.Listener() {
            @Override public void onSelectChapter(ReaderText.Position position) {
                tocListener.onSelectChapter(position);
            }
            @Override public void onSelectFolderBook(int index) {
                tocListener.onSelectFolderBook(index);
            }
            @Override public void onSelectBookmark(ReaderStyle.Bookmark bookmark) {
                tocListener.onSelectBookmark(bookmark);
            }
            @Override public void onAddCurrentBookmark() {
                tocListener.onAddCurrentBookmark();
            }
            @Override public void onDeleteBookmark(ReaderStyle.Bookmark bookmark) {
                tocListener.onDeleteBookmark(bookmark);
            }
            @Override public void onRequestFolderEntries() {
                tocListener.onRequestFolderEntries();
            }
            @Override public void onDismissed() {
                refreshBottomTabs();
                tocListener.onDismissed();
            }
        });
        FrameLayout.LayoutParams tocLp = new FrameLayout.LayoutParams(-1, -1);
        tocLp.bottomMargin = dp(54);
        root.addView(tocSheet.view(), tocLp);

        // More Action Sheet (screen_08_more)
        moreSheetOverlay = new FrameLayout(context);
        moreSheetOverlay.setVisibility(View.GONE);
        moreScrim = new View(context);
        moreScrim.setOnClickListener(v -> dismissMoreSheet());
        moreSheetOverlay.addView(moreScrim, new FrameLayout.LayoutParams(-1, -1));

        moreSheet = new LinearLayout(context);
        moreSheet.setOrientation(LinearLayout.VERTICAL);
        moreSheet.setClickable(true);
        LinearLayout moreIconsRow = new LinearLayout(context);
        moreIconsRow.setOrientation(LinearLayout.HORIZONTAL);
        moreIconsRow.setPadding(dp(12), dp(22), dp(12), dp(18));
        String[] moreTitles = {"全文搜索", "添加书签", "分享此书", "同级书目", "全局设置"};
        Runnable[] moreActions = {
            () -> { dismissMoreSheet(); closeAll(); host.onOpenSearch(); },
            () -> { dismissMoreSheet(); host.onToggleBookmark(); },
            () -> { dismissMoreSheet(); closeAll(); host.onShareBook(); },
            () -> { dismissMoreSheet(); openTocTab(ReaderTocSheet.TAB_BOOKS); },
            () -> { dismissMoreSheet(); closeAll(); host.onOpenGlobalSettings(); }
        };
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout col = new LinearLayout(context);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setClickable(true);
            col.setOnClickListener(v -> moreActions[idx].run());
            ImageView circle = new ImageView(context);
            circle.setScaleType(ImageView.ScaleType.CENTER);
            col.addView(circle, dp(48), dp(48));
            TextView lbl = new TextView(context);
            lbl.setText(moreTitles[i]);
            lbl.setTextSize(11.5f);
            lbl.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-2, -2);
            lLp.topMargin = dp(7);
            col.addView(lbl, lLp);
            moreActionIcons[i] = circle;
            moreActionLabels[i] = lbl;
            moreIconsRow.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        moreSheet.addView(moreIconsRow, -1, -2);
        moreGap = new View(context);
        moreSheet.addView(moreGap, -1, dp(8));
        moreCancel = new TextView(context);
        moreCancel.setText("取消");
        moreCancel.setTextSize(15);
        moreCancel.setGravity(Gravity.CENTER);
        moreCancel.setOnClickListener(v -> dismissMoreSheet());
        moreSheet.addView(moreCancel, -1, dp(52));
        moreSheetOverlay.addView(moreSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(moreSheetOverlay, new FrameLayout.LayoutParams(-1, -1));

        // Flip Mode Picker Sheet
        flipSheetOverlay = new FrameLayout(context);
        flipSheetOverlay.setVisibility(View.GONE);
        flipScrim = new View(context);
        flipScrim.setOnClickListener(v -> dismissFlipSheet());
        flipSheetOverlay.addView(flipScrim, new FrameLayout.LayoutParams(-1, -1));

        flipSheet = new LinearLayout(context);
        flipSheet.setOrientation(LinearLayout.VERTICAL);
        flipSheet.setClickable(true);
        flipTitle = new TextView(context);
        flipTitle.setText("翻页动画");
        flipTitle.setTextSize(16);
        flipTitle.setTypeface(Typeface.DEFAULT_BOLD);
        flipTitle.setPadding(dp(18), dp(16), dp(18), dp(12));
        flipSheet.addView(flipTitle, -1, -2);
        flipTitleDivider = new View(context);
        flipSheet.addView(flipTitleDivider, -1, Math.max(1, dp(0.5f)));

        ReaderStyle.FlipMode[] modes = ReaderStyle.FlipMode.values();
        String[] modeDescs = {
            "上页平移覆盖下页，带柔和页边阴影",
            "拟真纸张折角卷曲效果",
            "左右双页同步平滑移动",
            "上下垂直滑动翻页",
            "零延迟切换，适合墨水屏"
        };
        for (int i = 0; i < modes.length; i++) {
            final ReaderStyle.FlipMode mode = modes[i];
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(18), dp(12), dp(18), dp(12));
            row.setOnClickListener(v -> {
                style.setFlipMode(mode);
                dismissFlipSheet();
                refreshTheme();
            });
            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView lbl = new TextView(context);
            lbl.setText(mode.label);
            lbl.setTextSize(15);
            TextView sub = new TextView(context);
            sub.setText(modeDescs[i]);
            sub.setTextSize(12);
            sub.setPadding(0, dp(2), 0, 0);
            textCol.addView(lbl, -1, -2);
            textCol.addView(sub, -1, -2);
            row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView check = new TextView(context);
            check.setText("✓");
            check.setTextSize(16);
            check.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(check, -2, -2);

            flipRowLabels[i] = lbl;
            flipRowSubs[i] = sub;
            flipRowChecks[i] = check;
            flipSheet.addView(row, -1, -2);

            View div = new View(context);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
            dLp.setMargins(dp(18), 0, dp(18), 0);
            flipRowDividers[i] = div;
            flipSheet.addView(div, dLp);
        }
        flipGap = new View(context);
        flipSheet.addView(flipGap, -1, dp(8));
        flipCancel = new TextView(context);
        flipCancel.setText("取消");
        flipCancel.setTextSize(15);
        flipCancel.setGravity(Gravity.CENTER);
        flipCancel.setOnClickListener(v -> dismissFlipSheet());
        flipSheet.addView(flipCancel, -1, dp(52));
        flipSheetOverlay.addView(flipSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(flipSheetOverlay, new FrameLayout.LayoutParams(-1, -1));

        refreshTheme();
    }

    View view() { return root; }
    ReaderTocSheet tocSheet() { return tocSheet; }
    boolean isOpen() { return menuOpen; }
    boolean isTocOpen() { return tocSheet.isShowing(); }
    boolean isMoreOpen() { return moreSheetOverlay.getVisibility() == View.VISIBLE; }
    boolean isFlipOpen() { return flipSheetOverlay.getVisibility() == View.VISIBLE; }

    void setSystemInsets(int topPx, int bottomPx) {
        topInset = Math.max(0, topPx);
        bottomInset = Math.max(0, bottomPx);
        topBar.setPadding(0, topInset, 0, 0);
        bottomChrome.setPadding(0, 0, 0, bottomInset);

        FrameLayout.LayoutParams tocLp = (FrameLayout.LayoutParams) tocSheet.view().getLayoutParams();
        int targetTocBottom = dp(54) + bottomInset;
        if (tocLp.bottomMargin != targetTocBottom) {
            tocLp.bottomMargin = targetTocBottom;
            tocSheet.view().setLayoutParams(tocLp);
        }

        FrameLayout.LayoutParams bubbleLp = (FrameLayout.LayoutParams) previewBubble.getLayoutParams();
        bubbleLp.bottomMargin = dp(132) + bottomInset;
        previewBubble.setLayoutParams(bubbleLp);

        moreCancel.setPadding(0, 0, 0, bottomInset);
        moreCancel.getLayoutParams().height = dp(52) + bottomInset;
        moreCancel.requestLayout();
        flipCancel.setPadding(0, 0, 0, bottomInset);
        flipCancel.getLayoutParams().height = dp(52) + bottomInset;
        flipCancel.requestLayout();
    }

    void open(String bookTitle, float progressFraction) {
        topWrap.animate().cancel();
        bottomChrome.animate().setListener(null).cancel();
        titleView.setText(bookTitle == null ? "" : bookTitle);
        activePanel = PANEL_PROGRESS;
        applyActivePanel();
        syncControls(progressFraction);
        refreshTheme();
        menuOpen = true;
        root.setVisibility(View.VISIBLE);
        if (host.isInk()) {
            topWrap.setAlpha(1f);
            bottomChrome.setAlpha(1f);
            topWrap.setTranslationY(0f);
            bottomChrome.setTranslationY(0f);
            return;
        }
        topWrap.setAlpha(0f);
        bottomChrome.setAlpha(0f);
        topWrap.post(() -> {
            topWrap.setTranslationY(-Math.max(dp(64), topWrap.getHeight()));
            topWrap.setAlpha(1f);
            topWrap.animate().translationY(0f).setDuration(190).setInterpolator(new DecelerateInterpolator()).start();
        });
        bottomChrome.post(() -> {
            bottomChrome.setTranslationY(Math.max(dp(120), bottomChrome.getHeight()));
            bottomChrome.setAlpha(1f);
            bottomChrome.animate().translationY(0f).setDuration(200).setInterpolator(new DecelerateInterpolator()).start();
        });
    }

    void openTocTab(int tab) {
        if (!menuOpen) open(titleView.getText().toString(), progressSeek.getProgress() / 1000f);
        host.onOpenToc(tocSheet);
        tocSheet.switchToTab(tab);
        refreshBottomTabs();
    }

    boolean handleBack() {
        if (isFlipOpen()) { dismissFlipSheet(); return true; }
        if (isMoreOpen()) { dismissMoreSheet(); return true; }
        if (tocSheet.isShowing()) { tocSheet.dismiss(); return true; }
        if (menuOpen) { closeAll(); return true; }
        return false;
    }

    void closeAll() {
        if (!menuOpen && !tocSheet.isShowing() && !isMoreOpen() && !isFlipOpen()) return;
        topWrap.animate().cancel();
        bottomChrome.animate().setListener(null).cancel();
        menuOpen = false;
        hidePreviewBubble();
        if (tocSheet.isShowing()) tocSheet.dismiss();
        moreSheetOverlay.setVisibility(View.GONE);
        flipSheetOverlay.setVisibility(View.GONE);
        host.onMenuClosed();
        if (host.isInk()) {
            root.setVisibility(View.GONE);
            return;
        }
        topWrap.animate().translationY(-Math.max(dp(64), topWrap.getHeight())).setDuration(160).start();
        bottomChrome.animate().translationY(Math.max(dp(140), bottomChrome.getHeight()))
            .setDuration(170)
            .setListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    bottomChrome.animate().setListener(null);
                    if (!menuOpen) root.setVisibility(View.GONE);
                }
            }).start();
    }

    void syncControls(float progressFraction) {
        updatingSeek = true;
        progressSeek.setProgress(Math.max(0, Math.min(1000, Math.round(progressFraction * 1000f))));
        brightnessSeek.setProgress(Math.max(0, Math.min(95, Math.round((style.brightness() - 0.05f) * 100f))));
        updatingSeek = false;

        sysBrightSwitch.setChecked(style.systemBrightness(), false);
        eyeCareSwitch.setChecked(style.eyeCare(), false);
        updateFontLabel();

        boolean ink = host.isInk();
        boolean canPrev = host.canGoPrevChapter();
        boolean canNext = host.canGoNextChapterOrBook();
        prevChapterBtn.setEnabled(canPrev);
        prevChapterBtn.setTextColor(canPrev ? style.chromeText(ink) : style.chromeMuted(ink));
        nextChapterBtn.setEnabled(canNext);
        nextChapterBtn.setTextColor(canNext ? style.chromeText(ink) : style.chromeMuted(ink));
    }

    void refreshTheme() {
        boolean ink = host.isInk();
        int chromeBg = style.chromeBg(ink);
        int pillBg = style.pillBg(ink);
        int text = style.chromeText(ink);
        int muted = style.chromeMuted(ink);
        int divider = style.divider(ink);
        int activeBorder = style.activeBorder(ink);

        topBar.setBackgroundColor(chromeBg);
        topDivider.setBackgroundColor(divider);
        backButton.setImageDrawable(ReaderIcons.backChevron(context, text));
        titleView.setTextColor(text);
        moreButton.setImageDrawable(ReaderIcons.moreVertical(context, text));

        bottomChrome.setBackgroundColor(chromeBg);
        bottomDivider.setBackgroundColor(divider);

        // Progress panel
        prevChapterBtn.setTextColor(host.canGoPrevChapter() ? text : muted);
        nextChapterBtn.setTextColor(host.canGoNextChapterOrBook() ? text : muted);
        ReaderIcons.styleSeekBar(progressSeek, pillBg, style.seekFilled(ink),
            style.seekThumb(ink), divider, dp(6), dp(20));

        // Preview bubble
        previewBubble.setBackground(ReaderIcons.pillDrawable(chromeBg, dp(16), Math.max(1, dp(0.8f)), divider));
        previewChapter.setTextColor(text);
        previewPercent.setTextColor(muted);

        // Brightness panel
        brightLowIcon.setImageDrawable(ReaderIcons.brightnessEnd(context, muted, false));
        brightHighIcon.setImageDrawable(ReaderIcons.brightnessEnd(context, text, true));
        ReaderIcons.styleSeekBar(brightnessSeek, pillBg, style.seekFilled(ink),
            style.seekThumb(ink), divider, dp(6), dp(20));
        sysBrightLabel.setTextColor(text);
        eyeCareLabel.setTextColor(text);
        sysBrightSwitch.setColors(style.switchOn(ink), style.switchOff(ink), 0xFFFFFFFF);
        eyeCareSwitch.setColors(style.switchOn(ink), style.switchOff(ink), 0xFFFFFFFF);

        // Settings panel
        fontMinusBtn.setBackground(ReaderIcons.pillDrawable(pillBg, dp(17), 0, 0));
        fontMinusBtn.setTextColor(text);
        fontSizeLabel.setTextColor(text);
        fontPlusBtn.setBackground(ReaderIcons.pillDrawable(pillBg, dp(17), 0, 0));
        fontPlusBtn.setTextColor(text);
        fontFamilyBtn.setBackground(ReaderIcons.pillDrawable(pillBg, dp(17), 0, 0));
        fontFamilyBtn.setTextColor(text);
        updateFontLabel();

        for (int i = 0; i < 4; i++) {
            boolean active = i == style.spacingIndex();
            spacingPills[i].setBackground(ReaderIcons.pillDrawable(
                pillBg, dp(17), active ? Math.max(2, dp(1.3f)) : 0, activeBorder));
            spacingIcons[i].setImageDrawable(ReaderIcons.spacing(context, i, text));
        }

        boolean volOn = host.isVolumePageKeys();
        volumePillBtn.setText(volOn ? "音量键:开" : "音量键:关");
        volumePillBtn.setBackground(ReaderIcons.pillDrawable(
            pillBg, dp(17), volOn ? Math.max(2, dp(1.3f)) : 0, activeBorder));
        volumePillBtn.setTextColor(text);

        int activeThemeIdx = style.themeIndex();
        for (int i = 0; i < 5; i++) {
            boolean active = !ink && i == activeThemeIdx;
            int strokeColor = active ? activeBorder : divider;
            colorSwatches[i].setBackground(ReaderIcons.pillDrawable(
                ReaderStyle.THEMES[i].swatch(), dp(17),
                active ? Math.max(2, dp(1.6f)) : Math.max(1, dp(0.7f)), strokeColor));
        }

        inkPillBtn.setBackground(ReaderIcons.pillDrawable(
            pillBg, dp(17), ink ? Math.max(2, dp(1.6f)) : 0, activeBorder));
        inkPillBtn.setTextColor(text);

        searchActionBtn.setTextColor(text);
        searchArrow.setImageDrawable(ReaderIcons.smallTriangleRight(context, text));
        flipActionBtn.setText(style.flipMode().label);
        flipActionBtn.setTextColor(text);
        flipArrow.setImageDrawable(ReaderIcons.smallTriangleRight(context, text));
        globalSettingsBtn.setTextColor(text);
        globalArrow.setImageDrawable(ReaderIcons.smallTriangleRight(context, text));

        refreshBottomTabs();
        tocSheet.updateTheme(style, ink);
        refreshMoreSheetTheme();
        refreshFlipSheetTheme();
    }

    private void refreshBottomTabs() {
        boolean ink = host.isInk();
        boolean tocActive = tocSheet.isShowing();
        boolean brightActive = !tocActive && activePanel == PANEL_BRIGHTNESS;
        boolean setActive = !tocActive && activePanel == PANEL_SETTINGS;
        boolean isNight = style.isNightMode();
        int text = style.chromeText(ink);

        tabIcons[0].setImageDrawable(ReaderIcons.toc(context, text, tocActive));
        tabLabels[0].setTypeface(tocActive ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tabLabels[0].setTextColor(text);

        tabIcons[1].setImageDrawable(ReaderIcons.brightness(context, text, brightActive));
        tabLabels[1].setTypeface(brightActive ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tabLabels[1].setTextColor(text);

        tabIcons[2].setImageDrawable(ReaderIcons.nightMode(context, text, isNight));
        tabLabels[2].setText(isNight ? "日间" : "夜间");
        tabLabels[2].setTypeface(Typeface.DEFAULT);
        tabLabels[2].setTextColor(text);

        tabIcons[3].setImageDrawable(ReaderIcons.settings(context, text, setActive));
        tabLabels[3].setTypeface(setActive ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tabLabels[3].setTextColor(text);
    }

    private void onBottomTabClicked(int tabIdx) {
        switch (tabIdx) {
            case 0 -> {
                if (tocSheet.isShowing()) {
                    tocSheet.dismiss();
                } else {
                    host.onOpenToc(tocSheet);
                }
                refreshBottomTabs();
            }
            case 1 -> {
                if (tocSheet.isShowing()) tocSheet.dismiss();
                activePanel = activePanel == PANEL_BRIGHTNESS ? PANEL_PROGRESS : PANEL_BRIGHTNESS;
                applyActivePanel();
                refreshBottomTabs();
            }
            case 2 -> {
                style.toggleNightMode();
                refreshTheme();
                host.onToggleNightMode();
            }
            case 3 -> {
                if (tocSheet.isShowing()) tocSheet.dismiss();
                activePanel = activePanel == PANEL_SETTINGS ? PANEL_PROGRESS : PANEL_SETTINGS;
                applyActivePanel();
                refreshBottomTabs();
            }
            default -> { }
        }
    }

    private void applyActivePanel() {
        progressPanel.setVisibility(activePanel == PANEL_PROGRESS ? View.VISIBLE : View.GONE);
        brightnessPanel.setVisibility(activePanel == PANEL_BRIGHTNESS ? View.VISIBLE : View.GONE);
        settingsPanel.setVisibility(activePanel == PANEL_SETTINGS ? View.VISIBLE : View.GONE);
    }

    private void updateFontLabel() {
        fontSizeLabel.setText(String.valueOf(style.fontSize()));
        fontFamilyBtn.setText(style.fontChoice().label);
    }

    private void showPreviewBubble(float fraction) {
        String chapter = host.previewChapterForFraction(fraction);
        previewChapter.setText(chapter.isEmpty() ? "阅读进度" : chapter);
        previewPercent.setText(String.format(java.util.Locale.US, "%.2f%%", fraction * 100f));
        previewBubble.setVisibility(View.VISIBLE);
    }

    private void hidePreviewBubble() {
        previewBubble.setVisibility(View.GONE);
    }

    private void openMoreSheet() {
        if (tocSheet.isShowing()) tocSheet.dismiss();
        refreshMoreSheetTheme();
        moreSheetOverlay.setVisibility(View.VISIBLE);
        if (!host.isInk()) {
            moreScrim.setAlpha(0f);
            moreScrim.animate().alpha(1f).setDuration(180).start();
            moreSheet.post(() -> {
                moreSheet.setTranslationY(Math.max(dp(240), moreSheet.getHeight()));
                moreSheet.animate().translationY(0f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).start();
            });
        }
    }

    private void dismissMoreSheet() {
        moreSheetOverlay.setVisibility(View.GONE);
    }

    private void refreshMoreSheetTheme() {
        boolean ink = host.isInk();
        int bg = style.chromeBg(ink);
        int pill = style.pillBg(ink);
        int text = style.chromeText(ink);
        boolean bookmarked = host.isCurrentPageBookmarked();

        moreScrim.setBackgroundColor(style.scrim(ink));
        moreSheet.setBackground(ReaderIcons.topRoundedSheetDrawable(bg, dp(18)));
        moreActionIcons[0].setImageDrawable(ReaderIcons.search(context, text));
        moreActionIcons[1].setImageDrawable(ReaderIcons.bookmark(context, text, bookmarked));
        moreActionIcons[2].setImageDrawable(ReaderIcons.share(context, text));
        moreActionIcons[3].setImageDrawable(ReaderIcons.folder(context, text));
        moreActionIcons[4].setImageDrawable(ReaderIcons.sliders(context, text));
        moreActionLabels[1].setText(bookmarked ? "移除书签" : "添加书签");

        for (int i = 0; i < 5; i++) {
            moreActionIcons[i].setBackground(ReaderIcons.pillDrawable(pill, dp(24), 0, 0));
            moreActionLabels[i].setTextColor(text);
        }
        moreGap.setBackgroundColor(style.sheetGap(ink));
        moreCancel.setTextColor(text);
    }

    private void openFlipSheet() {
        refreshFlipSheetTheme();
        flipSheetOverlay.setVisibility(View.VISIBLE);
        if (!host.isInk()) {
            flipScrim.setAlpha(0f);
            flipScrim.animate().alpha(1f).setDuration(180).start();
            flipSheet.post(() -> {
                flipSheet.setTranslationY(Math.max(dp(360), flipSheet.getHeight()));
                flipSheet.animate().translationY(0f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).start();
            });
        }
    }

    private void dismissFlipSheet() {
        flipSheetOverlay.setVisibility(View.GONE);
    }

    private void refreshFlipSheetTheme() {
        boolean ink = host.isInk();
        int bg = style.chromeBg(ink);
        int text = style.chromeText(ink);
        int muted = style.chromeMuted(ink);
        int divider = style.divider(ink);

        flipScrim.setBackgroundColor(style.scrim(ink));
        flipSheet.setBackground(ReaderIcons.topRoundedSheetDrawable(bg, dp(18)));
        flipTitle.setTextColor(text);
        flipTitleDivider.setBackgroundColor(divider);

        ReaderStyle.FlipMode[] modes = ReaderStyle.FlipMode.values();
        for (int i = 0; i < modes.length; i++) {
            boolean selected = modes[i] == style.flipMode();
            flipRowLabels[i].setTextColor(text);
            flipRowLabels[i].setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            flipRowSubs[i].setTextColor(muted);
            flipRowChecks[i].setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
            flipRowChecks[i].setTextColor(ink ? text : 0xFF3C7EF4);
            flipRowDividers[i].setBackgroundColor(divider);
        }
        flipGap.setBackgroundColor(style.sheetGap(ink));
        flipCancel.setTextColor(text);
    }

    private TextView pillLabel(String label, float textSizeSp) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(textSizeSp);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine();
        return tv;
    }

    private LinearLayout triangleAction(TextView labelView, ImageView arrowView, String label, Runnable onClick) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setOnClickListener(v -> onClick.run());
        labelView.setText(label);
        labelView.setTextSize(13);
        labelView.setSingleLine();
        box.addView(labelView, -2, -2);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(dp(8), dp(10));
        aLp.setMarginStart(dp(4));
        box.addView(arrowView, aLp);
        return box;
    }

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
