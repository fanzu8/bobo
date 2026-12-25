package com.bobo.app;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Compact dropdown-style field: a small caption above a large current value with
 * a "▾" affordance. Clicking is handled by the caller (usually opens a list dialog).
 */
public class DropdownField extends LinearLayout {

    private final TextView labelView;
    private final TextView valueView;
    private final LinearLayout valueRow;
    private boolean compact = false;

    public DropdownField(Context context, String label, int accent) {
        super(context);
        setOrientation(VERTICAL);
        setPadding(Ui.dp(context, 14), Ui.dp(context, 9), Ui.dp(context, 12), Ui.dp(context, 10));
        setBackground(Ui.selector(context, Ui.SURFACE_2, Ui.SURFACE_3, 14, Ui.STROKE, 1f));
        setClickable(true);
        setFocusable(true);

        labelView = Ui.textView(context, label, 11, Ui.DIM, false);
        addView(labelView, Ui.lp(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        valueRow = new LinearLayout(context);
        valueRow.setOrientation(HORIZONTAL);
        valueRow.setGravity(Gravity.CENTER_VERTICAL);

        valueView = Ui.textView(context, "", 16, accent, true);
        valueView.setSingleLine(true);
        valueView.setEllipsize(TextUtils.TruncateAt.END);
        valueRow.addView(valueView, Ui.lpWeight(1f, LayoutParams.WRAP_CONTENT));

        TextView arrow = Ui.textView(context, "▾", 14, Ui.MUTED, true);
        arrow.setPadding(Ui.dp(context, 6), 0, 0, 0);
        valueRow.addView(arrow, Ui.lp(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        addView(valueRow, Ui.lp(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, Ui.dp(context, 4), 0, 0));
    }

    /** Compact mode (LOOP top controls): smaller vertical padding, caption and value font. */
    public void setCompact(boolean compact) {
        if (this.compact == compact) {
            return;
        }
        this.compact = compact;
        Context c = getContext();
        if (compact) {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 10), Ui.dp(c, 5));
            labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        } else {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 9), Ui.dp(c, 12), Ui.dp(c, 10));
            labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        }
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) valueRow.getLayoutParams();
        lp.topMargin = Ui.dp(c, compact ? 1 : 4);
        valueRow.setLayoutParams(lp);
        fitValueText();
    }

    public void setLabel(String label) {
        labelView.setText(label);
        updateContentDescription();
    }

    public void setValue(String value) {
        valueView.setText(value);
        fitValueText();
        valueView.post(this::fitValueText);
        updateContentDescription();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fitValueText();
    }

    /**
     * Shrinks long values (e.g. English "Auto · Triangle") down to 10 sp so the
     * whole value stays readable in the narrow two-column field.
     */
    private void fitValueText() {
        float maxSp = compact ? 15f : 16f;
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, maxSp);
        int avail = valueView.getWidth();
        if (avail <= 0) {
            return;
        }
        String text = valueView.getText().toString();
        float sizeSp = maxSp;
        float textWidth;
        do {
            valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
            textWidth = valueView.getPaint().measureText(text);
            if (textWidth <= avail || sizeSp <= 10f) {
                break;
            }
            sizeSp -= 0.5f;
        } while (true);
        valueView.setEllipsize(textWidth > avail ? TextUtils.TruncateAt.END : null);
    }

    public String getValue() {
        return valueView.getText().toString();
    }

    private void updateContentDescription() {
        setContentDescription(getContext().getString(R.string.dropdown_desc_format,
                labelView.getText(), valueView.getText()));
    }
}
