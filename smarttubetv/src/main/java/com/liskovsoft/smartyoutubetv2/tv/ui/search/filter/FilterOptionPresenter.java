package com.liskovsoft.smartyoutubetv2.tv.ui.search.filter;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Presenter;
import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Renders one chip of the Freshtube v34.18 two-row search filter panel.
 *
 * <p>10-foot UI: large text, clear selected vs unselected contrast, distinct
 * focus zoom. D-pad / Leanback focus only; no mouse behaviour is touched.</p>
 *
 * <p>Row-0 dimension capsules are slightly smaller (20sp) so all 7 fit on one
 * line; the currently expanded dimension is highlighted. Row-1 option chips
 * are 22sp with the current value in white.</p>
 */
public class FilterOptionPresenter extends Presenter {
    private int mSelectedBg;
    private int mSelectedText;
    private int mNormalBg;
    private int mNormalText;
    private int mFocusedBg;
    private int mFocusedText;
    private int mStrokeSelected;
    private int mStrokeFocused;
    private int mStrokeWidthSelected;
    private int mStrokeWidthFocused;
    private int mCornerRadius;
    private int mChipHeight;
    private int mChipPaddingH;
    /** v34.21: explicit D-pad focus links from the fixed filter bar to the results grid. */
    private int mDimensionNextFocusDownId = -1;
    private int mOptionNextFocusDownId = -1;
    private int mOptionNextFocusUpId = -1;

    public void setDimensionNextFocusDownId(int id) {
        mDimensionNextFocusDownId = id;
    }

    public void setOptionNextFocusDownId(int id) {
        mOptionNextFocusDownId = id;
    }

    public void setOptionNextFocusUpId(int id) {
        mOptionNextFocusUpId = id;
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context ctx = parent.getContext();
        // Freshtube v34.29: capsules share the search box's light-grey surface and
        // dark text; expanded/focused states are told apart by border + weight
        // instead of loud teal/white/orange fills.
        mNormalBg = ContextCompat.getColor(ctx, R.color.search_field_background);
        mSelectedBg = mNormalBg;
        mFocusedBg = mNormalBg;
        mNormalText = ContextCompat.getColor(ctx, R.color.search_field_text);
        mSelectedText = mNormalText;
        mFocusedText = mNormalText;
        mStrokeSelected = ContextCompat.getColor(ctx, R.color.search_field_stroke_selected);
        mStrokeFocused = ContextCompat.getColor(ctx, R.color.search_field_stroke_focused);
        float density = ctx.getResources().getDisplayMetrics().density;
        mCornerRadius = (int) (12 * density);
        mStrokeWidthSelected = (int) (2 * density);
        mStrokeWidthFocused = (int) (3 * density);
        // v34.19: compact chips so all 7 dimension capsules + reset fit on one line
        // without crowding the soft keyboard / suggestions / history rows.
        mChipHeight = (int) (40 * density);
        mChipPaddingH = (int) (12 * density);

        TextView view = new TextView(ctx);
        view.setFocusable(true);
        view.setFocusableInTouchMode(false);
        view.setMinHeight(mChipHeight);
        view.setPadding(mChipPaddingH, 0, mChipPaddingH, 0);
        view.setTextSize(18);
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
        view.setFocusable(true);
        view.setPadding(mChipPaddingH, 0, mChipPaddingH, 0);
        // v34.19: one notch smaller so 7 dimension capsules + reset fit on one line.
        view.setTextSize(opt.isDimension ? 16 : (opt.isReset ? 15 : 18));
        // v34.21: dimension capsule down -> results; option chip down -> results, up -> dimension row.
        if (opt.isDimension && mDimensionNextFocusDownId != -1) {
            view.setNextFocusDownId(mDimensionNextFocusDownId);
        } else if (!opt.isDimension && !opt.isReset) {
            if (mOptionNextFocusDownId != -1) {
                view.setNextFocusDownId(mOptionNextFocusDownId);
            }
            if (mOptionNextFocusUpId != -1) {
                view.setNextFocusUpId(mOptionNextFocusUpId);
            }
        }
        applyStyle(view, opt, view.hasFocus());
    }

    private void applyStyle(TextView view, FilterOption opt, boolean focused) {
        // Dimension capsule: highlighted when its dropdown is open; otherwise neutral.
        // Option chip: white when it is the current value; otherwise dark.
        boolean selectedLook = opt.selected;
        int bg = focused ? mFocusedBg : (selectedLook ? mSelectedBg : mNormalBg);
        int fg = focused ? mFocusedText : (selectedLook ? mSelectedText : mNormalText);
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(mCornerRadius);
        drawable.setColor(bg);
        // v34.29: border conveys expanded / D-pad focused state on the shared surface.
        if (focused) {
            drawable.setStroke(mStrokeWidthFocused, mStrokeFocused);
        } else if (selectedLook) {
            drawable.setStroke(mStrokeWidthSelected, mStrokeSelected);
        }
        view.setBackground(drawable);
        view.setTextColor(fg);
        view.setTypeface(null, selectedLook || focused ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
        ((TextView) viewHolder.view).setTag(null);
    }
}
