package com.operit.powerfix;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Shared native view styles for the wide and split-screen layouts. */
final class PowerFixUi {
    private final Activity activity;
    final int page, surface, ink, secondary, primary, onPrimary, tonal, line, success, danger;
    final boolean compact;

    PowerFixUi(Activity activity) {
        this.activity = activity;
        page = activity.getColor(R.color.page);
        surface = activity.getColor(R.color.surface);
        ink = activity.getColor(R.color.ink);
        secondary = activity.getColor(R.color.secondary);
        primary = activity.getColor(R.color.primary);
        onPrimary = activity.getColor(R.color.on_primary);
        tonal = activity.getColor(R.color.tonal);
        line = activity.getColor(R.color.line);
        success = activity.getColor(R.color.success);
        danger = activity.getColor(R.color.danger);
        Configuration config = activity.getResources().getConfiguration();
        compact = config.screenHeightDp < 490;
        if (Build.VERSION.SDK_INT >= 27 && (config.uiMode & Configuration.UI_MODE_NIGHT_MASK)
                != Configuration.UI_MODE_NIGHT_YES) {
            activity.getWindow().setNavigationBarColor(page);
            View decor = activity.getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    LinearLayout.LayoutParams params(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = dp(top);
        return lp;
    }

    void stretch(View child) {
        child.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
    }

    LinearLayout column(LinearLayout parent, int top) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        if (parent != null) {
            parent.addView(layout, params(top));
        }
        return layout;
    }

    LinearLayout row(LinearLayout parent, int top) {
        LinearLayout layout = column(parent, top);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    LinearLayout panel(LinearLayout parent, int top) {
        LinearLayout layout = column(parent, top);
        int pad = dp(compact ? 14 : 20);
        layout.setPadding(pad, dp(compact ? 10 : 16), pad, dp(compact ? 12 : 18));
        layout.setBackground(round(surface, 20));
        return layout;
    }

    GradientDrawable round(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(radius));
        background.setColor(color);
        return background;
    }

    void divider(LinearLayout parent, int gap) {
        LinearLayout.LayoutParams lp = params(gap);
        lp.height = Math.max(1, dp(1));
        lp.bottomMargin = dp(gap);
        View rule = new View(activity);
        rule.setBackgroundColor(line);
        parent.addView(rule, lp);
    }

    TextView text(LinearLayout parent, String label, int size, int color, int top) {
        TextView text = new TextView(activity);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(dp(3), 1);
        text.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        parent.addView(text, params(top));
        return text;
    }

    TextView title(LinearLayout parent, String label, int size, int top) {
        TextView title = text(parent, label, size, ink, top);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) {
            title.setAccessibilityHeading(true);
        }
        return title;
    }

    TextView body(LinearLayout parent, String label, int top) {
        return text(parent, label, 14, secondary, top);
    }

    void section(LinearLayout parent, String label) {
        LinearLayout row = row(parent, 0);
        View accent = new View(activity);
        accent.setBackground(round(primary, 3));
        LinearLayout.LayoutParams mark = new LinearLayout.LayoutParams(dp(4), dp(17));
        mark.setMarginEnd(dp(9));
        row.addView(accent, mark);
        TextView heading = title(row, label, 17, 0);
        heading.setTextColor(primary);
        row.setPadding(0, dp(2), 0, dp(8));
    }

    TextView feedback(LinearLayout parent) {
        TextView result = body(parent, "", 10);
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        result.setVisibility(View.GONE);
        return result;
    }

    void show(TextView view, String message, int color) {
        view.setTextColor(color);
        view.setText(message);
        view.setVisibility(message == null || message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    void step(LinearLayout parent, int index, String label, String detail) {
        LinearLayout row = row(parent, index == 1 ? 2 : 18);
        row.setGravity(Gravity.TOP);
        TextView number = text(row, Integer.toString(index), 14, primary, 0);
        number.setGravity(Gravity.CENTER);
        number.setTypeface(Typeface.DEFAULT_BOLD);
        number.setBackground(round(tonal, 32));
        int diameter = Math.max(dp(26), number.getLineHeight() + dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(diameter, diameter);
        lp.setMarginEnd(dp(12));
        number.setLayoutParams(lp);
        LinearLayout copy = column(row, 0);
        stretch(copy);
        title(copy, label, 16, 2);
        if (detail != null) {
            body(copy, detail, 5);
        }
    }

    private Button button(LinearLayout parent, String label, boolean filled, int top, Runnable action) {
        Button button = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(filled ? 16 : 15);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(filled ? onPrimary : primary);
        button.setMinHeight(dp(filled ? 52 : 48));
        button.setMinimumHeight(dp(filled ? 52 : 48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(12), dp(9), dp(12), dp(9));
        button.setGravity(filled ? Gravity.CENTER : Gravity.START | Gravity.CENTER_VERTICAL);
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        if (filled) button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x32FFFFFF),
                round(primary,14),round(Color.WHITE,14)));
        else secondaryStyle(button,false);
        button.setOnClickListener(v -> action.run());
        parent.addView(button, params(top));
        return button;
    }

    void secondaryStyle(Button button, boolean complete) {
        GradientDrawable shape=round(complete ? Color.TRANSPARENT : tonal,12);
        if (!complete) shape.setStroke(Math.max(1,dp(1)), (primary & 0xffffff) | 0x44000000);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf((primary & 0xffffff) | 0x30000000),
                shape,round(Color.WHITE,12)));
        button.setTextColor(complete ? secondary : primary);
        button.setCompoundDrawablePadding(dp(8));
    }

    void permissionButton(Button button,String name,Boolean granted) {
        boolean done=Boolean.TRUE.equals(granted);
        button.setText(name+(done ? "  ✓ 已允许" : granted==null ? "  · 去核对" : "  · 去授权"));
        secondaryStyle(button,done);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(0,0,done ? 0 : R.drawable.ic_external,0);
    }

    Button primary(LinearLayout parent, String label, Runnable action) {
        return button(parent, label, true, 12, action);
    }

    Button link(LinearLayout parent, String label, Runnable action) {
        return button(parent, label, false, 6, action);
    }

    void external(LinearLayout parent, String label, Runnable action) {
        Button link = link(parent, label, action);
        link.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_external, 0);
    }

    LinearLayout disclosure(LinearLayout parent, String label, boolean open) {
        return disclosure(parent, label, open, null);
    }

    LinearLayout disclosure(LinearLayout parent, String label, boolean open, Runnable onOpen) {
        Button button = link(parent, label, () -> {});
        button.setTextColor(ink);
        button.setTextSize(16);
        LinearLayout content = column(parent, 0);
        content.setPadding(0, 0, 0, dp(10));
        Runnable sync = () -> {
            boolean expanded = content.getVisibility() == View.VISIBLE;
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0,
                    expanded ? R.drawable.ic_collapse : R.drawable.ic_expand, 0);
            button.setContentDescription(label + (expanded ? "，已展开" : "，已收起"));
        };
        content.setVisibility(open ? View.VISIBLE : View.GONE);
        sync.run();
        button.setOnClickListener(v -> {
            content.setVisibility(content.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            sync.run();
            if (onOpen != null && content.getVisibility() == View.VISIBLE) {
                onOpen.run();
            }
        });
        return content;
    }

    Switch toggle(LinearLayout parent, String label, boolean checked) {
        Switch toggle = new Switch(activity);
        toggle.setText(label);
        toggle.setTextColor(ink);
        toggle.setTextSize(17);
        toggle.setTypeface(Typeface.DEFAULT_BOLD);
        toggle.setSwitchPadding(dp(12));
        toggle.setMinHeight(dp(48));
        toggle.setChecked(checked);
        parent.addView(toggle, params(0));
        return toggle;
    }

    EditText digits(LinearLayout parent, String hint, int length) {
        EditText field = new EditText(activity);
        field.setHint(hint);
        field.setHintTextColor(secondary);
        field.setTextSize(length == 6 ? 24 : 16);
        field.setTextColor(ink);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= 26) {
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(length)});
        field.setGravity(Gravity.CENTER);
        if (length == 6) {
            field.setTypeface(Typeface.MONOSPACE);
            field.setLetterSpacing(0.20f);
            field.setContentDescription("六位配对码");
        }
        field.setMinHeight(dp(length == 6 ? 58 : 48));
        field.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable focus = round(surface, 12);
        focus.setStroke(dp(2), primary);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focus);
        states.addState(new int[]{}, round(page, 12));
        field.setBackgroundTintList(null);
        field.setBackground(states);
        parent.addView(field, params(8));
        return field;
    }
}
