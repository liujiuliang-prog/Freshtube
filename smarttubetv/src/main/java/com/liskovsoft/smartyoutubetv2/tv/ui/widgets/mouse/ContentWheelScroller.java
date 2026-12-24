package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.mouse;

import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

import androidx.leanback.widget.BaseGridView;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.misc.mouse.WheelScrollMapper;

/**
 * Freshtube: enable the mouse wheel on the video-cover (content) grids only.
 *
 * <p>SmartTube already handles left click = OK, right click = Back, the left
 * sidebar wheel and playback wheel = volume. The one missing piece is the wheel
 * over the content grids (subscriptions / categories / channel uploads / Shorts),
 * where an unconsumed ACTION_SCROLL bubbles up to MotherActivity's Slidr 18%
 * edge panel and triggers a BACK. This class fixes exactly that, and nothing else.</p>
 *
 * <p>Design notes (learned from earlier failed attempts):</p>
 * <ul>
 *   <li>We move the FOCUS with {@code setSelectedPositionSmooth} — the same path a
 *       remote key uses. We never inject {@code dispatchKeyEvent} (that disturbed
 *       click focus and caused "single click plays"), and never call raw
 *       {@code scrollBy} (Leanback's FOCUS_SCROLL_ALIGNED bounces it back).</li>
 *   <li>We hook {@code setOnGenericMotionListener} on ONLY the content grids
 *       passed to {@link #attach}. Hover, button presses and drags fall through
 *       untouched, so single/double click and the sidebar/playback wheels keep
 *       their original behaviour.</li>
 *   <li>Every wheel event we recognize is consumed (return true), so it can never
 *       bubble to Slidr and become a BACK.</li>
 * </ul>
 */
public final class ContentWheelScroller {
    private static final String TAG = "ContentWheelScroller";
    private static final boolean DEBUG = true;

    private ContentWheelScroller() {
    }

    /**
     * Attach the wheel-to-focus handler to a content-area grid. No-op if null.
     * Safe to call more than once on the same grid (replaces the listener).
     *
     * @param grid a content grid (VerticalGridView / BaseGridView)
     */
    public static void attach(BaseGridView grid) {
        if (grid == null) {
            if (DEBUG) Log.d(TAG, "attach: null grid, skip");
            return;
        }

        final long[] lastNotchMs = {0L};
        final String label = grid.getClass().getSimpleName() + "@" + Integer.toHexString(grid.hashCode());

        grid.setOnGenericMotionListener((v, event) -> {
            if (event == null || event.getAction() != MotionEvent.ACTION_SCROLL) {
                return false; // hover / button / drag: stay native
            }

            // Only pointer devices (mouse / trackpad). Gamepad triggers etc. stay native.
            if ((event.getSource() & InputDevice.SOURCE_CLASS_POINTER) == 0) {
                return false;
            }

            float vscroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            int dir = WheelScrollMapper.direction(vscroll);
            if (dir == 0) {
                return false; // dead zone: let native decide
            }

            long now = System.currentTimeMillis();
            boolean handle = WheelScrollMapper.shouldHandle(now, lastNotchMs[0], WheelScrollMapper.DEFAULT_THROTTLE_MS);
            if (!handle) {
                // Extra event from the same physical notch: absorb so it never bubbles.
                if (DEBUG) Log.d(TAG, "%s wheel THROTTLED dir=%d vscroll=%.2f", label, dir, vscroll);
                return true;
            }
            lastNotchMs[0] = now;

            int current = grid.getSelectedPosition();
            int max = itemCount(grid) - 1;
            // One notch = one ROW (same column, next/previous row), exactly what
            // the remote's DPAD_UP/DOWN does. Use Leanback's own focusSearch so
            // column count, row spans and boundaries are all handled by the
            // framework instead of guessing position +/- 1.
            int next = nextRowPosition(grid, current, dir, max);

            if (DEBUG) {
                Log.d(TAG, "%s wheel dir=%d vscroll=%.2f x=%.0f y=%.0f focus %d->%d (max=%d)",
                        label, dir, vscroll, event.getX(), event.getY(), current, next, max);
            }

            if (next < 0 || next == current) {
                // No next row (boundary / not laid out yet): consume only.
                return true;
            }

            grid.setSelectedPositionSmooth(next);
            return true; // consume: no pixel scroll, no bubbling to Slidr
        });

        if (DEBUG) Log.d(TAG, "attach: hooked %s", label);
    }

    /** Detach the handler from a grid (best effort, for view recycling). */
    public static void detach(BaseGridView grid) {
        if (grid == null) {
            return;
        }
        grid.setOnGenericMotionListener(null);
        if (DEBUG) Log.d(TAG, "detach: unhooked %s", grid.getClass().getSimpleName());
    }

    private static int itemCount(BaseGridView grid) {
        RecyclerView.Adapter<?> adapter = grid.getAdapter();
        return adapter == null ? 0 : adapter.getItemCount();
    }

    /** BaseGridView is a RecyclerView; findViewByPosition lives on the LayoutManager. */
    private static View findViewByPosition(BaseGridView grid, int position) {
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        return lm == null ? null : lm.findViewByPosition(position);
    }

    /**
     * Resolve the position of the same-column item one row up/down.
     *
     * <p>Primary path: Leanback's own {@code focusSearch(selectedView, FOCUS_DOWN/UP)}
     * — this is the exact code the remote's DPAD_UP/DOWN uses, so it knows the
     * real column count, handles row spans and refuses to cross boundaries.</p>
     *
     * <p>Fallback: if the next row isn't laid out yet (focusSearch returns null or
     * a non-grid view), step by the grid's column count. If even that can't be
     * determined, return -1 and the caller simply consumes the event.</p>
     *
     * @return target adapter position, or -1 if there is no valid next row
     */
    private static int nextRowPosition(BaseGridView grid, int current, int dir, int max) {
        if (current < 0 || max <= 0) {
            return -1;
        }

        int searchDir = dir > 0 ? View.FOCUS_DOWN : View.FOCUS_UP;
        View selected = findViewByPosition(grid, current);
        View target = selected != null ? grid.focusSearch(selected, searchDir) : null;

        if (target != null && target != selected && grid.indexOfChild(target) >= 0) {
            int pos = grid.getChildAdapterPosition(target);
            if (pos != RecyclerView.NO_POSITION) {
                return WheelScrollMapper.clampPosition(pos, max);
            }
        }

        // Fallback: when the next row isn't laid out yet, step by the number of
        // items sharing the selected item's top edge (i.e. the visible columns).
        int columns = visibleColumnCount(grid, current);
        if (columns > 0) {
            int stepped = current + dir * columns;
            if (stepped >= 0 && stepped <= max) {
                return stepped;
            }
        }
        return -1;
    }

    /**
     * Infer column count from already-laid-out children: count the items whose
     * top edge matches the selected item's top edge. Avoids touching Leanback's
     * package-private GridLayoutManager. Returns 0 when it can't be determined.
     */
    private static int visibleColumnCount(BaseGridView grid, int current) {
        View anchor = findViewByPosition(grid, current);
        if (anchor == null) {
            return 0;
        }
        int anchorTop = anchor.getTop();
        int count = 0;
        for (int i = 0; i < grid.getChildCount(); i++) {
            View child = grid.getChildAt(i);
            if (child != null && Math.abs(child.getTop() - anchorTop) < 4) {
                count++;
            }
        }
        return count;
    }
}
