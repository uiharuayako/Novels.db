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
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

final class ReaderMenuOverlay {
    interface Host {
        void onExitReader();
        void onStepChapter(int direction);
        void onCommitProgress(float fraction);
        String previewChapterForFraction(float fraction);
        void onTypographyChanged();
        void onTextFormatChanged();
        void onReaderChromeChanged();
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
    private final View topShadow;

    private final LinearLayout previewBubble;
    private final TextView previewChapter;
    private final TextView previewPercent;

    private final LinearLayout bottomChrome;
    private final View bottomShadow;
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
    private final TextView moreSpacingBtn;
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

    private static final ReaderStyle.FlipMode[] FLIP_DISPLAY_ORDER = {
        ReaderStyle.FlipMode.SIMULATION,
        ReaderStyle.FlipMode.COVER,
        ReaderStyle.FlipMode.SCROLL,
        ReaderStyle.FlipMode.NONE,
        ReaderStyle.FlipMode.SLIDE
    };

    private final FrameLayout flipSheetOverlay;
    private final View flipScrim;
    private final LinearLayout flipSheet;
    private final ImageView flipCloseBtn;
    private final TextView flipTitle;
    private final View flipTitleDivider;
    private final FrameLayout[] flipCardFrames = new FrameLayout[FLIP_DISPLAY_ORDER.length];
    private final ImageView[] flipCardPreviews = new ImageView[FLIP_DISPLAY_ORDER.length];
    private final TextView[] flipCardLabels = new TextView[FLIP_DISPLAY_ORDER.length];

    // Spacing & Auto-format Sheet (排版与间距)
    private final FrameLayout spacingSheetOverlay;
    private final View spacingScrim;
    private final LinearLayout spacingSheet;
    private final ImageView spacingCloseBtn;
    private final TextView spacingTitle;
    private final TextView spacingResetBtn;
    private final View spacingTitleDivider;
    private final TextView autoFormatTitle;
    private final TextView autoFormatSub;
    private final ReaderIcons.PillSwitch autoFormatSwitch;
    private final TextView indentTitle;
    private final LinearLayout indentSegment;
    private final TextView[] indentPills = new TextView[3];
    private final View spacingFormatDivider;
    private final TextView[] sliderLabels = new TextView[5];
    private final SeekBar[] spacingSliders = new SeekBar[5];
    private final TextView[] sliderValues = new TextView[5];

    // In-reader Settings Sheet (阅读设置)
    private final FrameLayout readerSettingsOverlay;
    private final View readerSettingsScrim;
    private final LinearLayout readerSettingsSheet;
    private final ImageView readerSettingsCloseBtn;
    private final TextView readerSettingsTitle;
    private final View readerSettingsDivider;
    private final TextView[] settingRowLabels = new TextView[5];
    private final ReaderIcons.PillSwitch[] settingRowSwitches = new ReaderIcons.PillSwitch[5];
    private final View[] settingRowDividers = new View[5];
    private final LinearLayout globalAppSettingsRow;
    private final TextView globalAppSettingsLabel;
    private final ImageView globalAppSettingsArrow;

    private boolean menuOpen;
    private int activePanel = PANEL_PROGRESS;
    private boolean updatingSeek;
    private long lastSliderDispatchMs;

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
        topShadow = new View(context);
        topWrap.addView(topShadow, -1, dp(6));
        root.addView(topWrap, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Bottom chrome (Sub-panel + 4-tab bar)
        bottomChrome = new LinearLayout(context);
        bottomChrome.setOrientation(LinearLayout.VERTICAL);
        bottomChrome.setClickable(true);

        bottomShadow = new View(context);
        bottomChrome.addView(bottomShadow, -1, dp(6));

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
        sysCol.setOnClickListener(v -> sysBrightSwitch.performClick());
        brightTogglesRow.addView(sysCol, new LinearLayout.LayoutParams(0, dp(48), 1f));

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
        eyeCol.setOnClickListener(v -> eyeCareSwitch.performClick());
        brightTogglesRow.addView(eyeCol, new LinearLayout.LayoutParams(0, dp(48), 1f));
        brightnessPanel.addView(brightTogglesRow, -1, dp(56));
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
        moreSpacingBtn = pillLabel("更多间距", 12.5f);
        LinearLayout.LayoutParams spMoreLp = new LinearLayout.LayoutParams(dp(82), dp(34));
        spMoreLp.setMarginStart(dp(10));
        moreSpacingBtn.setOnClickListener(v -> openSpacingSheet());
        spacingRow.addView(moreSpacingBtn, spMoreLp);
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
        actionRow.addView(triangleAction(globalSettingsBtn, globalArrow, "更多设置", this::openReaderSettingsSheet),
            new LinearLayout.LayoutParams(0, -1, 1f));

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

        // Flip Mode Picker Sheet (iReader horizontal illustration cards)
        flipSheetOverlay = new FrameLayout(context);
        flipSheetOverlay.setVisibility(View.GONE);
        flipScrim = new View(context);
        flipScrim.setOnClickListener(v -> dismissFlipSheet());
        flipSheetOverlay.addView(flipScrim, new FrameLayout.LayoutParams(-1, -1));

        flipSheet = new LinearLayout(context);
        flipSheet.setOrientation(LinearLayout.VERTICAL);
        flipSheet.setClickable(true);

        LinearLayout flipHeader = new LinearLayout(context);
        flipHeader.setOrientation(LinearLayout.HORIZONTAL);
        flipHeader.setGravity(Gravity.CENTER_VERTICAL);
        flipHeader.setPadding(dp(8), dp(6), dp(12), dp(6));
        flipCloseBtn = new ImageView(context);
        flipCloseBtn.setScaleType(ImageView.ScaleType.CENTER);
        flipCloseBtn.setContentDescription("收起");
        flipCloseBtn.setOnClickListener(v -> dismissFlipSheet());
        flipHeader.addView(flipCloseBtn, dp(42), dp(42));
        flipTitle = new TextView(context);
        flipTitle.setText("选择翻页方式");
        flipTitle.setTextSize(15.5f);
        flipTitle.setTypeface(Typeface.DEFAULT_BOLD);
        flipTitle.setGravity(Gravity.CENTER);
        flipHeader.addView(flipTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        flipHeader.addView(new View(context), dp(42), dp(42));
        flipSheet.addView(flipHeader, -1, -2);

        flipTitleDivider = new View(context);
        flipSheet.addView(flipTitleDivider, -1, Math.max(1, dp(0.5f)));

        HorizontalScrollView flipScroller = new HorizontalScrollView(context);
        flipScroller.setHorizontalScrollBarEnabled(false);
        LinearLayout flipCardsRow = new LinearLayout(context);
        flipCardsRow.setOrientation(LinearLayout.HORIZONTAL);
        flipCardsRow.setPadding(dp(16), dp(20), dp(16), dp(24));
        for (int i = 0; i < FLIP_DISPLAY_ORDER.length; i++) {
            final ReaderStyle.FlipMode mode = FLIP_DISPLAY_ORDER[i];
            LinearLayout cardCol = new LinearLayout(context);
            cardCol.setOrientation(LinearLayout.VERTICAL);
            cardCol.setGravity(Gravity.CENTER_HORIZONTAL);
            cardCol.setOnClickListener(v -> {
                style.setFlipMode(mode);
                refreshTheme();
            });
            FrameLayout cardFrame = new FrameLayout(context);
            ImageView preview = new ImageView(context);
            preview.setScaleType(ImageView.ScaleType.CENTER);
            cardFrame.addView(preview, new FrameLayout.LayoutParams(-1, -1));
            cardCol.addView(cardFrame, dp(72), dp(92));

            TextView label = new TextView(context);
            label.setText(mode.label);
            label.setTextSize(12);
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(-2, -2);
            lblLp.topMargin = dp(8);
            cardCol.addView(label, lblLp);

            flipCardFrames[i] = cardFrame;
            flipCardPreviews[i] = preview;
            flipCardLabels[i] = label;

            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) colLp.setMarginStart(dp(14));
            flipCardsRow.addView(cardCol, colLp);
        }
        flipScroller.addView(flipCardsRow, -2, -2);
        flipSheet.addView(flipScroller, -1, -2);
        flipSheetOverlay.addView(flipSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(flipSheetOverlay, new FrameLayout.LayoutParams(-1, -1));

        // Spacing & Auto-format Sheet (排版与间距)
        spacingSheetOverlay = new FrameLayout(context);
        spacingSheetOverlay.setVisibility(View.GONE);
        spacingScrim = new View(context);
        spacingScrim.setOnClickListener(v -> dismissSpacingSheet());
        spacingSheetOverlay.addView(spacingScrim, new FrameLayout.LayoutParams(-1, -1));

        spacingSheet = new LinearLayout(context);
        spacingSheet.setOrientation(LinearLayout.VERTICAL);
        spacingSheet.setClickable(true);

        LinearLayout spHeader = new LinearLayout(context);
        spHeader.setOrientation(LinearLayout.HORIZONTAL);
        spHeader.setGravity(Gravity.CENTER_VERTICAL);
        spHeader.setPadding(dp(8), dp(6), dp(14), dp(6));
        spacingCloseBtn = new ImageView(context);
        spacingCloseBtn.setScaleType(ImageView.ScaleType.CENTER);
        spacingCloseBtn.setContentDescription("收起");
        spacingCloseBtn.setOnClickListener(v -> dismissSpacingSheet());
        spHeader.addView(spacingCloseBtn, dp(42), dp(42));
        spacingTitle = new TextView(context);
        spacingTitle.setText("排版与间距");
        spacingTitle.setTextSize(15.5f);
        spacingTitle.setTypeface(Typeface.DEFAULT_BOLD);
        spacingTitle.setGravity(Gravity.CENTER);
        spHeader.addView(spacingTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        spacingResetBtn = new TextView(context);
        spacingResetBtn.setText("还原默认");
        spacingResetBtn.setTextSize(13.5f);
        spacingResetBtn.setPadding(dp(8), dp(8), dp(4), dp(8));
        spacingResetBtn.setOnClickListener(v -> {
            style.resetSpacingDefaults();
            syncSpacingSheetValues();
            refreshTheme();
            host.onTextFormatChanged();
        });
        spHeader.addView(spacingResetBtn, -2, -2);
        spacingSheet.addView(spHeader, -1, -2);

        spacingTitleDivider = new View(context);
        spacingSheet.addView(spacingTitleDivider, -1, Math.max(1, dp(0.5f)));

        LinearLayout spBody = new LinearLayout(context);
        spBody.setOrientation(LinearLayout.VERTICAL);
        spBody.setPadding(dp(18), dp(12), dp(18), dp(14));

        // Auto-format switch row
        LinearLayout autoRow = new LinearLayout(context);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.setPadding(0, dp(4), 0, dp(8));
        LinearLayout autoText = new LinearLayout(context);
        autoText.setOrientation(LinearLayout.VERTICAL);
        autoFormatTitle = new TextView(context);
        autoFormatTitle.setText("自动排版");
        autoFormatTitle.setTextSize(14.5f);
        autoFormatSub = new TextView(context);
        autoFormatSub.setText("清理多余空行、两端对齐与智能缩进");
        autoFormatSub.setTextSize(11.5f);
        autoText.addView(autoFormatTitle, -1, -2);
        autoText.addView(autoFormatSub, -1, -2);
        autoRow.addView(autoText, new LinearLayout.LayoutParams(0, -2, 1f));
        autoFormatSwitch = new ReaderIcons.PillSwitch(context);
        autoFormatSwitch.setOnToggleListener(checked -> {
            style.setAutoFormat(checked);
            host.onTextFormatChanged();
        });
        autoRow.addView(autoFormatSwitch, -2, -2);
        autoRow.setMinimumHeight(dp(48));
        autoRow.setOnClickListener(v -> autoFormatSwitch.performClick());
        spBody.addView(autoRow, -1, -2);

        // First-line indent 3-segment selector
        LinearLayout indentRow = new LinearLayout(context);
        indentRow.setOrientation(LinearLayout.HORIZONTAL);
        indentRow.setGravity(Gravity.CENTER_VERTICAL);
        indentRow.setPadding(0, dp(4), 0, dp(10));
        indentTitle = new TextView(context);
        indentTitle.setText("首行缩进");
        indentTitle.setTextSize(14.5f);
        indentRow.addView(indentTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        indentSegment = new LinearLayout(context);
        indentSegment.setOrientation(LinearLayout.HORIZONTAL);
        indentSegment.setPadding(dp(3), dp(3), dp(3), dp(3));
        ReaderStyle.IndentMode[] indentModes = ReaderStyle.IndentMode.values();
        for (int i = 0; i < 3; i++) {
            final ReaderStyle.IndentMode mode = indentModes[i];
            TextView pill = new TextView(context);
            pill.setText(mode.label);
            pill.setTextSize(12.5f);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(12), dp(5), dp(12), dp(5));
            pill.setOnClickListener(v -> {
                if (style.indentMode() != mode) {
                    style.setIndentMode(mode);
                    refreshSpacingSheetTheme();
                    host.onTextFormatChanged();
                }
            });
            indentPills[i] = pill;
            indentSegment.addView(pill, -2, -2);
        }
        indentRow.addView(indentSegment, -2, -2);
        spBody.addView(indentRow, -1, -2);

        spacingFormatDivider = new View(context);
        LinearLayout.LayoutParams sfDivLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
        sfDivLp.bottomMargin = dp(8);
        spBody.addView(spacingFormatDivider, sfDivLp);

        String[] sliderNames = {"行间距", "段间距", "上间距", "下间距", "左右间距"};
        int[] sliderMax = {115, 32, 44, 44, 36};
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            TextView lbl = new TextView(context);
            lbl.setText(sliderNames[i]);
            lbl.setTextSize(13.5f);
            row.addView(lbl, dp(64), -2);

            SeekBar sb = new SeekBar(context);
            sb.setMax(sliderMax[i]);
            sb.setPadding(dp(8), 0, dp(8), 0);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser || updatingSeek) return;
                    applySpacingSliderValue(idx, progress);
                    updateSpacingSliderLabel(idx);
                    refreshTheme();
                    long now = System.currentTimeMillis();
                    if (now - lastSliderDispatchMs >= 120L) {
                        lastSliderDispatchMs = now;
                        host.onTypographyChanged();
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    applySpacingSliderValue(idx, bar.getProgress());
                    updateSpacingSliderLabel(idx);
                    refreshTheme();
                    host.onTypographyChanged();
                }
            });
            row.addView(sb, new LinearLayout.LayoutParams(0, dp(32), 1f));

            TextView val = new TextView(context);
            val.setTextSize(12);
            val.setGravity(Gravity.END);
            row.addView(val, dp(48), -2);

            sliderLabels[i] = lbl;
            spacingSliders[i] = sb;
            sliderValues[i] = val;
            spBody.addView(row, -1, -2);
        }
        spacingSheet.addView(spBody, -1, -2);
        spacingSheetOverlay.addView(spacingSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(spacingSheetOverlay, new FrameLayout.LayoutParams(-1, -1));

        // In-Reader Settings Sheet (阅读设置)
        readerSettingsOverlay = new FrameLayout(context);
        readerSettingsOverlay.setVisibility(View.GONE);
        readerSettingsScrim = new View(context);
        readerSettingsScrim.setOnClickListener(v -> dismissReaderSettingsSheet());
        readerSettingsOverlay.addView(readerSettingsScrim, new FrameLayout.LayoutParams(-1, -1));

        readerSettingsSheet = new LinearLayout(context);
        readerSettingsSheet.setOrientation(LinearLayout.VERTICAL);
        readerSettingsSheet.setClickable(true);

        LinearLayout rsHeader = new LinearLayout(context);
        rsHeader.setOrientation(LinearLayout.HORIZONTAL);
        rsHeader.setGravity(Gravity.CENTER_VERTICAL);
        rsHeader.setPadding(dp(8), dp(6), dp(12), dp(6));
        readerSettingsCloseBtn = new ImageView(context);
        readerSettingsCloseBtn.setScaleType(ImageView.ScaleType.CENTER);
        readerSettingsCloseBtn.setContentDescription("收起");
        readerSettingsCloseBtn.setOnClickListener(v -> dismissReaderSettingsSheet());
        rsHeader.addView(readerSettingsCloseBtn, dp(42), dp(42));
        readerSettingsTitle = new TextView(context);
        readerSettingsTitle.setText("阅读设置");
        readerSettingsTitle.setTextSize(15.5f);
        readerSettingsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        readerSettingsTitle.setGravity(Gravity.CENTER);
        rsHeader.addView(readerSettingsTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        rsHeader.addView(new View(context), dp(42), dp(42));
        readerSettingsSheet.addView(rsHeader, -1, -2);

        readerSettingsDivider = new View(context);
        readerSettingsSheet.addView(readerSettingsDivider, -1, Math.max(1, dp(0.5f)));

        String[] settingNames = {
            "音量键翻页",
            "点击屏幕左侧进入下一页",
            "墨水屏模式 · 高对比灰阶",
            "显示顶部信息区",
            "显示底部信息区"
        };
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(18), dp(12), dp(18), dp(12));
            TextView lbl = new TextView(context);
            lbl.setText(settingNames[i]);
            lbl.setTextSize(14.5f);
            row.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1f));
            ReaderIcons.PillSwitch sw = new ReaderIcons.PillSwitch(context);
            sw.setOnToggleListener(checked -> {
                switch (idx) {
                    case 0 -> { host.onToggleVolumeKeys(); refreshTheme(); }
                    case 1 -> style.setLeftTapNext(checked);
                    case 2 -> { host.onToggleInk(); refreshTheme(); }
                    case 3 -> { style.setShowTopBar(checked); host.onReaderChromeChanged(); }
                    case 4 -> { style.setShowBottomBar(checked); host.onReaderChromeChanged(); }
                    default -> { }
                }
            });
            row.addView(sw, -2, -2);
            row.setMinimumHeight(dp(48));
            row.setOnClickListener(v -> sw.performClick());
            settingRowLabels[i] = lbl;
            settingRowSwitches[i] = sw;
            readerSettingsSheet.addView(row, -1, -2);

            View div = new View(context);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
            dLp.setMargins(dp(18), 0, dp(18), 0);
            settingRowDividers[i] = div;
            readerSettingsSheet.addView(div, dLp);
        }

        globalAppSettingsRow = new LinearLayout(context);
        globalAppSettingsRow.setOrientation(LinearLayout.HORIZONTAL);
        globalAppSettingsRow.setGravity(Gravity.CENTER_VERTICAL);
        globalAppSettingsRow.setPadding(dp(18), dp(14), dp(18), dp(18));
        globalAppSettingsRow.setOnClickListener(v -> {
            dismissReaderSettingsSheet();
            closeAll();
            host.onOpenGlobalSettings();
        });
        globalAppSettingsLabel = new TextView(context);
        globalAppSettingsLabel.setText("应用与实例设置");
        globalAppSettingsLabel.setTextSize(14.5f);
        globalAppSettingsRow.addView(globalAppSettingsLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        globalAppSettingsArrow = new ImageView(context);
        globalAppSettingsRow.addView(globalAppSettingsArrow, dp(14), dp(14));
        readerSettingsSheet.addView(globalAppSettingsRow, -1, -2);

        readerSettingsOverlay.addView(readerSettingsSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(readerSettingsOverlay, new FrameLayout.LayoutParams(-1, -1));

        refreshTheme();
    }

    View view() { return root; }
    ReaderTocSheet tocSheet() { return tocSheet; }
    boolean isOpen() { return menuOpen; }
    boolean isTocOpen() { return tocSheet.isShowing(); }
    boolean isMoreOpen() { return moreSheetOverlay.getVisibility() == View.VISIBLE; }
    boolean isFlipOpen() { return flipSheetOverlay.getVisibility() == View.VISIBLE; }
    boolean isSpacingOpen() { return spacingSheetOverlay.getVisibility() == View.VISIBLE; }
    boolean isReaderSettingsOpen() { return readerSettingsOverlay.getVisibility() == View.VISIBLE; }

    void setSystemInsets(int topPx, int bottomPx) {
        int topInset = Math.max(0, topPx);
        int bottomInset = Math.max(0, bottomPx);
        topBar.setPadding(0, topInset, 0, 0);
        bottomChrome.setPadding(0, 0, 0, bottomInset);

        tocSheet.setTopInset(topInset);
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
        flipSheet.setPadding(0, 0, 0, bottomInset);
        spacingSheet.setPadding(0, 0, 0, bottomInset);
        readerSettingsSheet.setPadding(0, 0, 0, bottomInset);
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
            if (!menuOpen) return;
            topWrap.setTranslationY(-Math.max(dp(64), topWrap.getHeight()));
            topWrap.setAlpha(1f);
            topWrap.animate().translationY(0f).setDuration(190).setInterpolator(new DecelerateInterpolator()).start();
        });
        bottomChrome.post(() -> {
            if (!menuOpen) return;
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
        if (isSpacingOpen()) { dismissSpacingSheet(); return true; }
        if (isReaderSettingsOpen()) { dismissReaderSettingsSheet(); return true; }
        if (isFlipOpen()) { dismissFlipSheet(); return true; }
        if (isMoreOpen()) { dismissMoreSheet(); return true; }
        if (tocSheet.isShowing()) { tocSheet.dismiss(); return true; }
        if (menuOpen) { closeAll(); return true; }
        return false;
    }

    void closeAll() {
        if (!menuOpen && !tocSheet.isShowing() && !isMoreOpen() && !isFlipOpen()
                && !isSpacingOpen() && !isReaderSettingsOpen()) return;
        topWrap.animate().cancel();
        bottomChrome.animate().setListener(null).cancel();
        menuOpen = false;
        hidePreviewBubble();
        if (tocSheet.isShowing()) tocSheet.dismiss();
        moreSheetOverlay.setVisibility(View.GONE);
        flipSheetOverlay.setVisibility(View.GONE);
        spacingSheetOverlay.setVisibility(View.GONE);
        readerSettingsOverlay.setVisibility(View.GONE);
        moreScrim.animate().cancel();
        moreSheet.animate().cancel();
        flipScrim.animate().cancel();
        flipSheet.animate().cancel();
        spacingScrim.animate().cancel();
        spacingSheet.animate().cancel();
        readerSettingsScrim.animate().cancel();
        readerSettingsSheet.animate().cancel();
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
        topShadow.setVisibility(ink ? View.GONE : View.VISIBLE);
        topShadow.setBackground(ReaderIcons.topShadow(style.isDark(ink)));
        backButton.setImageDrawable(ReaderIcons.backChevron(context, text));
        titleView.setTextColor(text);
        moreButton.setImageDrawable(ReaderIcons.moreVertical(context, text));

        bottomChrome.setBackgroundColor(chromeBg);
        bottomShadow.setVisibility(ink ? View.GONE : View.VISIBLE);
        bottomShadow.setBackground(ReaderIcons.bottomShadow(style.isDark(ink)));
        bottomDivider.setBackgroundColor(divider);

        // Progress panel
        prevChapterBtn.setTextColor(host.canGoPrevChapter() ? text : muted);
        nextChapterBtn.setTextColor(host.canGoNextChapterOrBook() ? text : muted);
        ReaderIcons.styleSeekBar(progressSeek, pillBg, style.seekFilled(ink),
            style.seekThumb(ink), divider, dp(8), dp(20));

        // Preview bubble
        previewBubble.setBackground(ReaderIcons.pillDrawable(chromeBg, dp(16), Math.max(1, dp(0.8f)), divider));
        previewChapter.setTextColor(text);
        previewPercent.setTextColor(muted);

        // Brightness panel
        brightLowIcon.setImageDrawable(ReaderIcons.brightnessEnd(context, muted, false));
        brightHighIcon.setImageDrawable(ReaderIcons.brightnessEnd(context, text, true));
        ReaderIcons.styleSeekBar(brightnessSeek, pillBg, style.seekFilled(ink),
            style.seekThumb(ink), divider, dp(8), dp(20));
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

        boolean customSpacing = style.spacingIndex() < 0;
        moreSpacingBtn.setBackground(ReaderIcons.pillDrawable(
            pillBg, dp(17), customSpacing ? Math.max(2, dp(1.3f)) : 0, activeBorder));
        moreSpacingBtn.setTextColor(text);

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
        refreshSpacingSheetTheme();
        refreshReaderSettingsTheme();
    }

    private void refreshBottomTabs() {
        boolean ink = host.isInk();
        boolean tocActive = tocSheet.isShowing();
        boolean brightActive = !tocActive && activePanel == PANEL_BRIGHTNESS;
        boolean setActive = !tocActive && activePanel == PANEL_SETTINGS;
        boolean isNight = style.isNightMode();
        int chromeBg = style.chromeBg(ink);
        int text = style.chromeText(ink);

        tabIcons[0].setImageDrawable(ReaderIcons.toc(context, text, chromeBg, tocActive));
        tabLabels[0].setTypeface(tocActive ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tabLabels[0].setTextColor(text);

        tabIcons[1].setImageDrawable(ReaderIcons.brightness(context, text, brightActive));
        tabLabels[1].setTypeface(brightActive ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tabLabels[1].setTextColor(text);

        tabIcons[2].setImageDrawable(ReaderIcons.nightMode(context, text, isNight));
        tabLabels[2].setText(isNight ? "日间" : "夜间");
        tabLabels[2].setTypeface(Typeface.DEFAULT);
        tabLabels[2].setTextColor(text);

        tabIcons[3].setImageDrawable(ReaderIcons.settings(context, text, chromeBg, setActive));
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
            moreScrim.animate().cancel();
            moreSheet.animate().cancel();
            moreScrim.setAlpha(0f);
            moreScrim.animate().alpha(1f).setDuration(180).start();
            moreSheet.post(() -> {
                if (!isMoreOpen()) return;
                moreSheet.setTranslationY(Math.max(dp(240), moreSheet.getHeight()));
                moreSheet.animate().translationY(0f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).start();
            });
        }
    }

    private void dismissMoreSheet() {
        moreScrim.animate().cancel();
        moreSheet.animate().cancel();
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
            flipScrim.animate().cancel();
            flipSheet.animate().cancel();
            flipScrim.setAlpha(0f);
            flipScrim.animate().alpha(1f).setDuration(180).start();
            flipSheet.post(() -> {
                if (!isFlipOpen()) return;
                flipSheet.setTranslationY(Math.max(dp(220), flipSheet.getHeight()));
                flipSheet.animate().translationY(0f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).start();
            });
        }
    }

    private void dismissFlipSheet() {
        flipScrim.animate().cancel();
        flipSheet.animate().cancel();
        flipSheetOverlay.setVisibility(View.GONE);
    }

    private void refreshFlipSheetTheme() {
        boolean ink = host.isInk();
        int bg = style.chromeBg(ink);
        int pill = style.pillBg(ink);
        int text = style.chromeText(ink);
        int muted = style.chromeMuted(ink);
        int divider = style.divider(ink);
        int activeBorder = style.activeBorder(ink);

        flipScrim.setBackgroundColor(style.scrim(ink));
        flipSheet.setBackground(ReaderIcons.topRoundedSheetDrawable(bg, dp(18)));
        flipCloseBtn.setImageDrawable(ReaderIcons.chevronDown(context, text));
        flipTitle.setTextColor(text);
        flipTitleDivider.setBackgroundColor(divider);

        for (int i = 0; i < FLIP_DISPLAY_ORDER.length; i++) {
            ReaderStyle.FlipMode mode = FLIP_DISPLAY_ORDER[i];
            boolean selected = mode == style.flipMode();
            flipCardFrames[i].setBackground(ReaderIcons.pillDrawable(
                pill, dp(10), selected ? Math.max(2, dp(1.8f)) : Math.max(1, dp(0.8f)),
                selected ? activeBorder : divider));
            flipCardPreviews[i].setImageDrawable(ReaderIcons.flipModePreview(
                context, mode, text, muted, style.pageBg(ink), pill));
            flipCardLabels[i].setTextColor(selected ? text : muted);
            flipCardLabels[i].setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void openSpacingSheet() {
        syncSpacingSheetValues();
        refreshSpacingSheetTheme();
        spacingSheetOverlay.setVisibility(View.VISIBLE);
        if (!host.isInk()) {
            spacingScrim.animate().cancel();
            spacingSheet.animate().cancel();
            spacingScrim.setAlpha(0f);
            spacingScrim.animate().alpha(1f).setDuration(180).start();
            spacingSheet.post(() -> {
                if (!isSpacingOpen()) return;
                spacingSheet.setTranslationY(Math.max(dp(340), spacingSheet.getHeight()));
                spacingSheet.animate().translationY(0f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).start();
            });
        }
    }

    private void dismissSpacingSheet() {
        spacingScrim.animate().cancel();
        spacingSheet.animate().cancel();
        spacingSheetOverlay.setVisibility(View.GONE);
    }

    private void syncSpacingSheetValues() {
        updatingSeek = true;
        autoFormatSwitch.setChecked(style.autoFormat(), false);
        spacingSliders[0].setProgress(Math.round((style.lineSpacingMult() - ReaderStyle.MIN_LINE_MULT) * 100f));
        spacingSliders[1].setProgress(Math.round(style.paragraphSpacingDp()));
        spacingSliders[2].setProgress(style.topMarginDp());
        spacingSliders[3].setProgress(style.bottomMarginDp());
        spacingSliders[4].setProgress(style.horizontalMarginDp() - ReaderStyle.MIN_HMARGIN_DP);
        updatingSeek = false;
        for (int i = 0; i < 5; i++) updateSpacingSliderLabel(i);
    }

    private void applySpacingSliderValue(int idx, int progress) {
        switch (idx) {
            case 0 -> style.setLineSpacingMult(ReaderStyle.MIN_LINE_MULT + progress / 100f);
            case 1 -> style.setParagraphSpacingDp(progress);
            case 2 -> style.setTopMarginDp(progress);
            case 3 -> style.setBottomMarginDp(progress);
            case 4 -> style.setHorizontalMarginDp(ReaderStyle.MIN_HMARGIN_DP + progress);
            default -> { }
        }
    }

    private void updateSpacingSliderLabel(int idx) {
        String text = switch (idx) {
            case 0 -> String.format(Locale.US, "%.2fx", style.lineSpacingMult());
            case 1 -> Math.round(style.paragraphSpacingDp()) + "dp";
            case 2 -> style.topMarginDp() + "dp";
            case 3 -> style.bottomMarginDp() + "dp";
            case 4 -> style.horizontalMarginDp() + "dp";
            default -> "";
        };
        sliderValues[idx].setText(text);
    }

    private void refreshSpacingSheetTheme() {
        boolean ink = host.isInk();
        int bg = style.chromeBg(ink);
        int pill = style.pillBg(ink);
        int text = style.chromeText(ink);
        int muted = style.chromeMuted(ink);
        int divider = style.divider(ink);

        spacingScrim.setBackgroundColor(style.scrim(ink));
        spacingSheet.setBackground(ReaderIcons.topRoundedSheetDrawable(bg, dp(18)));
        spacingCloseBtn.setImageDrawable(ReaderIcons.chevronDown(context, text));
        spacingTitle.setTextColor(text);
        spacingResetBtn.setTextColor(ink ? text : (style.isDark(ink) ? muted : 0xFFD95C4B));
        spacingTitleDivider.setBackgroundColor(divider);

        autoFormatTitle.setTextColor(text);
        autoFormatSub.setTextColor(muted);
        autoFormatSwitch.setColors(style.switchOn(ink), style.switchOff(ink), 0xFFFFFFFF);

        indentTitle.setTextColor(text);
        indentSegment.setBackground(ReaderIcons.pillDrawable(pill, dp(16), 0, 0));
        ReaderStyle.IndentMode[] modes = ReaderStyle.IndentMode.values();
        for (int i = 0; i < 3; i++) {
            boolean selected = style.indentMode() == modes[i];
            if (selected) {
                indentPills[i].setBackground(ReaderIcons.pillDrawable(style.activePillBg(ink), dp(14), 0, 0));
                indentPills[i].setTextColor(style.activePillText(ink));
                indentPills[i].setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                indentPills[i].setBackground(null);
                indentPills[i].setTextColor(muted);
                indentPills[i].setTypeface(Typeface.DEFAULT);
            }
        }

        spacingFormatDivider.setBackgroundColor(divider);
        for (int i = 0; i < 5; i++) {
            sliderLabels[i].setTextColor(text);
            sliderValues[i].setTextColor(muted);
            ReaderIcons.styleSeekBar(spacingSliders[i], pill, style.seekFilled(ink),
                style.seekThumb(ink), divider, dp(6), dp(18));
        }
    }

    private void openReaderSettingsSheet() {
        syncReaderSettingsValues();
        refreshReaderSettingsTheme();
        readerSettingsOverlay.setVisibility(View.VISIBLE);
        if (!host.isInk()) {
            readerSettingsScrim.animate().cancel();
            readerSettingsSheet.animate().cancel();
            readerSettingsScrim.setAlpha(0f);
            readerSettingsScrim.animate().alpha(1f).setDuration(180).start();
            readerSettingsSheet.post(() -> {
                if (!isReaderSettingsOpen()) return;
                readerSettingsSheet.setTranslationY(Math.max(dp(340), readerSettingsSheet.getHeight()));
                readerSettingsSheet.animate().translationY(0f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).start();
            });
        }
    }

    private void dismissReaderSettingsSheet() {
        readerSettingsScrim.animate().cancel();
        readerSettingsSheet.animate().cancel();
        readerSettingsOverlay.setVisibility(View.GONE);
    }

    private void syncReaderSettingsValues() {
        settingRowSwitches[0].setChecked(host.isVolumePageKeys(), false);
        settingRowSwitches[1].setChecked(style.leftTapNext(), false);
        settingRowSwitches[2].setChecked(host.isInk(), false);
        settingRowSwitches[3].setChecked(style.showTopBar(), false);
        settingRowSwitches[4].setChecked(style.showBottomBar(), false);
    }

    private void refreshReaderSettingsTheme() {
        boolean ink = host.isInk();
        int bg = style.chromeBg(ink);
        int text = style.chromeText(ink);
        int muted = style.chromeMuted(ink);
        int divider = style.divider(ink);

        readerSettingsScrim.setBackgroundColor(style.scrim(ink));
        readerSettingsSheet.setBackground(ReaderIcons.topRoundedSheetDrawable(bg, dp(18)));
        readerSettingsCloseBtn.setImageDrawable(ReaderIcons.chevronDown(context, text));
        readerSettingsTitle.setTextColor(text);
        readerSettingsDivider.setBackgroundColor(divider);

        for (int i = 0; i < 5; i++) {
            settingRowLabels[i].setTextColor(text);
            settingRowSwitches[i].setColors(style.switchOn(ink), style.switchOff(ink), 0xFFFFFFFF);
            settingRowDividers[i].setBackgroundColor(divider);
        }
        syncReaderSettingsValues();
        globalAppSettingsLabel.setTextColor(text);
        globalAppSettingsArrow.setImageDrawable(ReaderIcons.chevronRight(context, muted));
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
