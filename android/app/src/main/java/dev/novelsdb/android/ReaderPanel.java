package dev.novelsdb.android;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

final class ReaderPanel {
    private final Dialog dialog;
    private final TextView status;
    private final ListView list;
    private final SearchAdapter adapter = new SearchAdapter();
    private final ReaderStyle style;
    private final boolean ink;
    private final float dp;
    private Future<?> work;
    private int request;
    private IntConsumer choose;

    ReaderPanel(Context context, ReaderStyle style, boolean ink, String title, Consumer<ReaderPanel> closed) {
        this.style = style;
        this.ink = ink;
        this.dp = context.getResources().getDisplayMetrics().density;

        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(ReaderIcons.topRoundedSheetDrawable(style.chromeBg(ink), dp(18)));

        // Top drag handle
        FrameLayout handleWrap = new FrameLayout(context);
        View handle = new View(context);
        handle.setBackground(ReaderIcons.pillDrawable(
            ink ? 0xFF888888 : (style.isDark(ink) ? 0xFF454549 : 0xFFDCDCDC), dp(2), 0, 0));
        FrameLayout.LayoutParams handleLp = new FrameLayout.LayoutParams(dp(32), dp(3.5f));
        handleLp.gravity = Gravity.CENTER;
        handleWrap.addView(handle, handleLp);
        sheet.addView(handleWrap, -1, dp(22));

        // Title bar
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), 0, dp(16), dp(8));
        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(17);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextColor(style.chromeText(ink));
        header.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView close = new TextView(context);
        close.setText("关闭");
        close.setTextSize(14);
        close.setTextColor(style.chromeMuted(ink));
        close.setPadding(dp(12), dp(6), 0, dp(6));
        close.setOnClickListener(v -> dismiss());
        header.addView(close, new LinearLayout.LayoutParams(-2, -2));
        sheet.addView(header, -1, -2);

        status = new TextView(context);
        status.setTextSize(13);
        status.setTextColor(style.chromeMuted(ink));
        status.setPadding(dp(16), dp(4), dp(16), dp(8));
        sheet.addView(status, -1, -2);

        View divider = new View(context);
        divider.setBackgroundColor(style.divider(ink));
        sheet.addView(divider, -1, Math.max(1, dp(0.5f)));

        list = new ListView(context);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setClipToPadding(false);
        if (Build.VERSION.SDK_INT >= 30) {
            list.setOnApplyWindowInsetsListener((view, insets) -> {
                int bottom = insets.getInsets(WindowInsets.Type.navigationBars() | WindowInsets.Type.ime()).bottom;
                view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(), bottom);
                return insets;
            });
        }
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, index, id) -> {
            if (choose != null) choose.accept(index);
        });
        sheet.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            int height = Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.78f);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, height);
            window.setDimAmount(ink ? 0.3f : 0.45f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnDismissListener(ignored -> {
            resetRequest();
            closed.accept(this);
        });
    }

    void addSearch(Consumer<String> submit) {
        Context context = status.getContext();
        ViewGroup body = (ViewGroup) status.getParent();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, dp(42));
        rowLp.setMargins(dp(16), dp(2), dp(16), dp(6));

        EditText input = new EditText(context);
        input.setHint("输入要查找的文字");
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setTextColor(style.chromeText(ink));
        input.setHintTextColor(style.chromeMuted(ink));
        input.setBackground(ReaderIcons.pillDrawable(style.pillBg(ink), dp(21), 0, 0));
        input.setPadding(dp(16), 0, dp(16), 0);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        row.addView(input, new LinearLayout.LayoutParams(0, -1, 1f));

        TextView find = new TextView(context);
        find.setText("查找");
        find.setTextSize(14);
        find.setGravity(Gravity.CENTER);
        find.setTextColor(style.activePillText(ink));
        find.setBackground(ReaderIcons.pillDrawable(style.activePillBg(ink), dp(20), 0, 0));
        find.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout.LayoutParams findLp = new LinearLayout.LayoutParams(-2, dp(38));
        findLp.setMarginStart(dp(8));
        row.addView(find, findLp);

        body.addView(row, 2, rowLp);

        Runnable run = () -> {
            InputMethodManager imm = context.getSystemService(InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            submit.accept(input.getText().toString().trim());
        };
        find.setOnClickListener(ignored -> run.run());
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            run.run();
            return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                resetRequest();
                clearRows();
                setStatus(s.toString().trim().isEmpty() ? "输入要查找的文字。" : "按查找搜索全书。");
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        input.requestFocus();
    }

    void show() { dialog.show(); }
    void dismiss() { dialog.dismiss(); }
    boolean isShowing() { return dialog.isShowing(); }

    int resetRequest() {
        if (work != null) work.cancel(true);
        work = null;
        return ++request;
    }

    boolean accepts(int version) { return isShowing() && request == version; }
    void track(Future<?> future) { work = future; }

    void setStatus(String value) {
        status.setText(value);
        status.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    void clearRows() {
        choose = null;
        adapter.setLabels(Collections.emptyList());
    }

    void setRows(List<String> labels, IntConsumer choose) {
        this.choose = choose;
        adapter.setLabels(labels);
    }

    private int dp(float value) {
        return Math.round(value * dp);
    }

    private final class SearchAdapter extends BaseAdapter {
        private List<String> labels = Collections.emptyList();

        void setLabels(List<String> labels) {
            this.labels = labels == null ? Collections.emptyList() : labels;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return labels.size(); }
        @Override public String getItem(int position) { return labels.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            TextView text;
            View divider;
            if (convertView == null) {
                row = new LinearLayout(parent.getContext());
                row.setOrientation(LinearLayout.VERTICAL);
                text = new TextView(parent.getContext());
                text.setTextSize(14);
                text.setMaxLines(2);
                text.setEllipsize(TextUtils.TruncateAt.END);
                text.setPadding(dp(16), dp(13), dp(16), dp(13));
                row.addView(text, -1, -2);
                divider = new View(parent.getContext());
                LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
                divLp.setMargins(dp(16), 0, dp(16), 0);
                row.addView(divider, divLp);
                row.setTag(new View[] {text, divider});
            } else {
                row = (LinearLayout) convertView;
                View[] refs = (View[]) row.getTag();
                text = (TextView) refs[0];
                divider = refs[1];
            }
            text.setText(labels.get(position));
            text.setTextColor(style.chromeText(ink));
            divider.setBackgroundColor(style.divider(ink));
            return row;
        }
    }
}
