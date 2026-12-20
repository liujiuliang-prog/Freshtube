package com.liskovsoft.smartyoutubetv2.common.misc.mouse;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;

import static com.liskovsoft.smartyoutubetv2.common.misc.mouse.MouseInputMapper.Action;
import static com.liskovsoft.smartyoutubetv2.common.misc.mouse.MouseInputMapper.Button;

/**
 * Freshtube mouse input controller. Turns a real mouse into a full remote
 * replacement (except power on/off):
 *
 * - hover move   -> focus follows the cursor (Leanback is focus-driven)
 * - LEFT  short  -> DPAD_CENTER (OK), works on menus that ignore touch clicks
 * - LEFT  long   -> MENU
 * - RIGHT short  -> BACK
 * - RIGHT long   -> HOME
 * - MIDDLE       -> MENU
 * - WHEEL        -> DPAD_UP / DPAD_DOWN (during playback: volume, native logic wins)
 *
 * Design notes:
 * - Android TV boxes report mouse clicks through TWO event streams that may
 *   both fire for one physical click: BUTTON_PRESS/RELEASE in generic motion,
 *   and ACTION_DOWN/UP in touch. A dedupe window treats them as one click.
 * - Wheel is listened on ACTION_SCROLL and ACTION_MOVE (AXIS_VSCROLL), because
 *   many boxes never emit ACTION_SCROLL. Source check is relaxed to the pointer
 *   class so non-SOURCE_MOUSE wheels still work.
 * - Hover-focus is suppressed briefly after a wheel/DPAD action so scrolling
 *   does not get yanked back by a stationary cursor.
 */
public class MouseInputController {
    private static final String TAG = "MouseInputController";
    private static final long WHEEL_THROTTLE_MS = 90L;
    private static final long HOVER_THROTTLE_MS = 40L;
    private static final long FOCUS_SUPPRESS_MS = 400L;
    private static final long CLICK_DEDUPE_MS = 200L;

    private final Activity mActivity;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Rect mTmpRect = new Rect();

    private Runnable mLongPressRunnable;
    private Button mActiveButton;
    private boolean mPointerDownConsumed;
    private boolean mLongPressFired;
    private long mLastDownTimeMs;
    private long mLastWheelTimeMs;
    private long mLastHoverTimeMs;
    private long mLastFocusMoveTimeMs;

    public MouseInputController(Activity activity) {
        mActivity = activity;
    }

    /** Reads the setting live so toggling it in settings takes effect immediately. */
    private boolean isEnabled() {
        return GeneralData.instance(mActivity).isMouseInputEnabled();
    }

    /**
     * Feed from {@code Activity.dispatchGenericMotionEvent}.
     * @return true if the event was consumed.
     */
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (!isEnabled() || !isMouse(event)) {
            return false;
        }

        int action = event.getActionMasked();

        switch (action) {
            case MotionEvent.ACTION_SCROLL:
                return handleWheel(event, event.getAxisValue(MotionEvent.AXIS_VSCROLL));
            case MotionEvent.ACTION_MOVE:
                // Some boxes report the wheel as a MOVE with AXIS_VSCROLL instead of SCROLL.
                float vscroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (MouseInputMapper.normalizeWheel(vscroll) != 0) {
                    return handleWheel(event, vscroll);
                }
                // Others deliver plain pointer motion (no button) as MOVE, not HOVER_MOVE.
                if (event.getButtonState() == 0) {
                    handleHover(event.getRawX(), event.getRawY());
                }
                return false;
            case MotionEvent.ACTION_HOVER_MOVE:
                handleHover(event.getRawX(), event.getRawY());
                return false; // never consume hover: tooltips / native still need it
            case MotionEvent.ACTION_BUTTON_PRESS:
                handleDown(buttonFromGeneric(event));
                return true;
            case MotionEvent.ACTION_BUTTON_RELEASE:
                handleUp(buttonFromGeneric(event));
                return true;
            default:
                return false;
        }
    }

    /**
     * Feed from {@code Activity.dispatchTouchEvent}. Mouse clicks also arrive here
     * on most devices; we consume them and drive the same state machine so the
     * native touch click (which Leanback menus ignore) never double-fires.
     * @return true if the event was consumed.
     */
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || !isMouse(event)) {
            return false;
        }

        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                handleDown(buttonFromTouch(event));
                return true;
            case MotionEvent.ACTION_UP:
                handleUp(mActiveButton != null ? mActiveButton : Button.LEFT);
                return true;
            case MotionEvent.ACTION_MOVE:
                return true; // consume drag so it doesn't turn into a native click
            case MotionEvent.ACTION_CANCEL:
                cancelLongPress();
                mPointerDownConsumed = false;
                return true;
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------ clicks

    private void handleDown(Button button) {
        if (button == null) {
            return;
        }
        long now = System.currentTimeMillis();
        // Dedupe: BUTTON_PRESS and ACTION_DOWN for the same physical click.
        if (mPointerDownConsumed && mActiveButton == button && now - mLastDownTimeMs < CLICK_DEDUPE_MS) {
            return;
        }
        mPointerDownConsumed = true;
        mActiveButton = button;
        mLastDownTimeMs = now;
        mLongPressFired = false;
        if (MouseInputMapper.isLongPressCapable(button)) {
            startLongPress(button);
        }
    }

    private void handleUp(Button button) {
        if (button == null || !mPointerDownConsumed || mActiveButton != button) {
            return;
        }
        cancelLongPress();
        mPointerDownConsumed = false;
        if (mLongPressFired) {
            mLongPressFired = false; // long press already dispatched its action
            return;
        }
        dispatchAction(MouseInputMapper.resolveClick(button, false));
    }

    private void startLongPress(Button button) {
        cancelLongPress();
        mLongPressRunnable = () -> {
            mLongPressRunnable = null;
            mLongPressFired = true;
            dispatchAction(MouseInputMapper.resolveClick(button, true));
        };
        mHandler.postDelayed(mLongPressRunnable, MouseInputMapper.LONG_PRESS_TIMEOUT_MS);
    }

    private void cancelLongPress() {
        if (mLongPressRunnable != null) {
            mHandler.removeCallbacks(mLongPressRunnable);
            mLongPressRunnable = null;
        }
    }

    // ------------------------------------------------------------------ wheel

    private boolean handleWheel(MotionEvent event, float rawDelta) {
        // Inverted-axis devices: some boxes swap the VScroll sign. The user can
        // still move focus with hover+click; default convention kept here.
        int delta = MouseInputMapper.normalizeWheel(rawDelta);
        if (delta == 0) {
            return true;
        }

        // Preserve existing wheel->volume behaviour during playback.
        if (PlaybackPresenter.instance(mActivity).isPlaying()) {
            return false;
        }

        long now = System.currentTimeMillis();
        if (now - mLastWheelTimeMs < WHEEL_THROTTLE_MS) {
            return true;
        }
        mLastWheelTimeMs = now;

        Action action = MouseInputMapper.resolveWheel(delta);
        return dispatchAction(action);
    }

    // ------------------------------------------------------------------ hover

    private void handleHover(float rawX, float rawY) {
        long now = System.currentTimeMillis();
        if (now - mLastFocusMoveTimeMs < FOCUS_SUPPRESS_MS) {
            return; // a wheel/DPAD action just moved focus; don't yank it back
        }
        if (now - mLastHoverTimeMs < HOVER_THROTTLE_MS) {
            return;
        }
        mLastHoverTimeMs = now;

        View root = mActivity.getWindow() != null ? mActivity.getWindow().getDecorView() : null;
        if (root == null) {
            return;
        }
        View target = findFocusableViewAt(root, rawX, rawY);
        if (target != null && !target.hasFocus()) {
            target.requestFocus(View.FOCUS_FORWARD);
        }
    }

    /** Recursively find the deepest focusable view whose bounds contain (x, y). */
    private View findFocusableViewAt(View view, float x, float y) {
        if (view.getVisibility() != View.VISIBLE) {
            return null;
        }
        view.getGlobalVisibleRect(mTmpRect);
        boolean inside = mTmpRect.contains((int) x, (int) y);

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                View found = findFocusableViewAt(child, x, y);
                if (found != null) {
                    return found;
                }
            }
        }
        return inside && view.isFocusable() && view.isEnabled() ? view : null;
    }

    // ------------------------------------------------------------------ dispatch

    /** Turn a semantic action into the existing key/event chain. */
    private boolean dispatchAction(Action action) {
        switch (action) {
            case BACK:
                return dispatchKey(KeyEvent.KEYCODE_BACK);
            case MENU:
                return dispatchKey(KeyEvent.KEYCODE_MENU);
            case PAGE_UP:
                mLastFocusMoveTimeMs = System.currentTimeMillis();
                return dispatchKey(KeyEvent.KEYCODE_DPAD_UP);
            case PAGE_DOWN:
                mLastFocusMoveTimeMs = System.currentTimeMillis();
                return dispatchKey(KeyEvent.KEYCODE_DPAD_DOWN);
            case CONFIRM:
                mLastFocusMoveTimeMs = System.currentTimeMillis();
                return dispatchKey(KeyEvent.KEYCODE_DPAD_CENTER);
            case HOME:
                goHome();
                return true;
            case NONE:
            default:
                return false;
        }
    }

    private boolean dispatchKey(int keyCode) {
        try {
            mActivity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            mActivity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
            return true;
        } catch (Exception e) {
            Log.e(TAG, "dispatchKey failed: " + e.getMessage());
            return false;
        }
    }

    private void goHome() {
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_HOME);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            mActivity.startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "goHome failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static Button buttonFromGeneric(MotionEvent event) {
        int button = event.getActionButton();
        if (button == MotionEvent.BUTTON_SECONDARY) {
            return Button.RIGHT;
        }
        if (button == MotionEvent.BUTTON_TERTIARY) {
            return Button.MIDDLE;
        }
        if (button == MotionEvent.BUTTON_PRIMARY) {
            return Button.LEFT;
        }
        return null;
    }

    private static Button buttonFromTouch(MotionEvent event) {
        int state = event.getButtonState();
        if ((state & MotionEvent.BUTTON_SECONDARY) != 0) {
            return Button.RIGHT;
        }
        if ((state & MotionEvent.BUTTON_TERTIARY) != 0) {
            return Button.MIDDLE;
        }
        return Button.LEFT;
    }

    /** API 17 compatible: no MotionEvent.isFromSource (API 26+). */
    private static boolean isMouse(MotionEvent event) {
        int source = event.getSource();
        if ((source & InputDevice.SOURCE_MOUSE) != 0) {
            return true;
        }
        // Relaxed: many TV boxes report a pointer device without the MOUSE bit.
        // Treat it as mouse only when it is definitely not a touch screen.
        return (source & InputDevice.SOURCE_CLASS_POINTER) != 0 &&
                (source & InputDevice.SOURCE_TOUCHSCREEN) == 0;
    }
}
