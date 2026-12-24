package com.liskovsoft.smartyoutubetv2.tv.ui.search.filter;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Presenter;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Renders one chip of the flat 6-dimension search filter panel.
 *
 * <p>10-foot UI: large text (22sp), generous padding, clear selected vs unselected
 * contrast, and a distinct focus zoom. Label chips are non-focusable dimension
 * names ("UP主订阅", "时间", ...). Focus/selection rely on Leanback D-pad, so no
 * mouse behaviour is touched.</p>
 */
public class FilterOptionPresenter extends Presenter {
    private int mLabelColor;
    private int mSelectedBg;
    private int mSelectedText;
    private int mNormalBg;
    private int mNormalText;
    private int mFocusedBg;
    private int mFocusedText;
    private int mCornerRadius;
    private int mChipHeight;
    private int mChipPaddingH;

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context ctx = parent.getContext();
        mLabelColor = ContextCompat.getColor(ctx, R.color.card_default_text);
        mSelectedBg = ContextCompat.getColor(ctx, R.color.card_selected_background_white);
        mSelectedText = ContextCompat.getColor(ctx, R.color.card_selected_text_grey);
        mNormalBg = ContextCompat.getColor(ctx, R.color.card_default_background_dark);
        mNormalText = ContextCompat.getColor(ctx, R.color.card_default_text);
        mFocusedBg = ContextCompat.getColor(ctx, R.color.card_selected_background_yellow);
        mFocusedText = ContextCompat.getColor(ctx, R.color.card_selected_text_black);
        mCornerRadius = (int) (16 * ctx.getResources().getDisplayMetrics().density);
        mChipHeight = (int) (48 * ctx.getResources().getDisplayMetrics().density);
        mChipPaddingH = (int) (20 * ctx.getResources().getDisplayMetrics().density);

        TextView view = new TextView(ctx);
        view.setFocusable(true);
        view.setFocusableInTouchMode(false);
        view.setMinHeight(mChipHeight);
        view.setPadding(mChipPaddingH, 0, mChipPaddingH, 0);
        view.setTextSize(22);
        view.setSingleLine(true);
        view.setGravity(android.view.Gravity.CENTER);

        view.setOnFocusChangeListener((v, focused) -> {
            Object tag = v.getTag();
            if (tag instanceof FilterOption) {
                applyStyle((TextView) v, (FilterOption) tag, focused);
            }
            if (focused) {
                v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(150).start();
            } else {
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start();
            }
        });

        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(ViewHolder viewHolder, Object item) {
        TextView view = (TextView) viewHolder.view;
        if (!(item instanceof FilterOption)) {
            return;
        }
        FilterOption opt = (FilterOption) item;
        view.setTag(opt);
        view.setText(opt.label);
        if (opt.isLabel) {
            view.setFocusable(false);
            view.setTextColor(mLabelColor);
            view.setBackground(null);
            view.setPadding(0, 0, mChipPaddingH, 0);
        } else {
            view.setFocusable(true);
            view.setPadding(mChipPaddingH, 0, mChipPaddingH, 0);
            // v34.15/34.17: summary info pills and reset are lighter/smaller than filter chips.
            view.setTextSize(opt.isReset || opt.isSummary ? 18 : 22);
            applyStyle(view, opt, view.hasFocus());
        }
    }

    private void applyStyle(TextView view, FilterOption opt, boolean focused) {
        if (opt.isLabel) {
            return;
        }
        // v34.17: the 7 collapsed summary chips are neutral info pills (never
        // rendered as "selected" white), so the collapsed bar stays light.
        boolean selectedLook = opt.selected && !opt.isSummary;
        int bg = focused ? mFocusedBg : (selectedLook ? mSelectedBg : mNormalBg);
        int fg = focused ? mFocusedText : (selectedLook ? mSelectedText : mNormalText);
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(mCornerRadius);
        drawable.setColor(bg);
        view.setBackground(drawable);
        view.setTextColor(fg);
        view.setTypeface(null, selectedLook || focused ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
        ((TextView) viewHolder.view).setTag(null);
    }
}
