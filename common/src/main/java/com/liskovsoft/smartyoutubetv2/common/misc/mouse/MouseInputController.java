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
 * - LEFT  short  -> DPAD_CENTER (OK), works on menus that ignore touch clicks
 * - LEFT  long   -> MENU
 * - RIGHT short  -> BACK
 * - RIGHT long   -> HOME
 * - MIDDLE       -> MENU
 * - WHEEL up/down -> scroll the content list by exactly one row (PC-web semantics)
 *
 * Design notes (v34.13 rewrite):
 * - NO hover focus-follow. Following the cursor fired requestFocus on every
 *   move, which made Leanback scroll + zoom the card under the pointer and
 *   caused constant jitter / oversensitivity on the Home screen.
 * - Wheel now SCROLLS CONTENT instead of dispatching DPAD_UP/DOWN. Dispatching
 *   DPAD moved the focus highlight and dragged the whole list along with it,
 *   which is exactly the "cursor jumps / over-sensitive / jitter" the user saw.
 *   We now find the vertically-scrollable container under the focus and call
 *   scrollBy(0, +/-oneRow) — the pointer and focus stay put, only content moves,
 *   matching how a mouse wheel scrolls a web page on a PC.
 * - Wheel is handled on a channel of its own: any event carrying a non-zero
 *   AXIS_VSCROLL is treated as a wheel event, independent of the source bits.
 * - Wheel is NOT handed to native volume on the Home screen. That hand-off was
 *   previously keyed on isPlaying(), a global singleton that is true whenever
 *   background playback is active — so on Home the wheel was swallowed. We now
 *   defer to native volume ONLY on the real playback screen.
 * - A physical click may arrive through two streams (button press/release in
 *   generic motion, and ACTION_DOWN/UP in touch); a dedupe window unifies them.
 * - v34.14: a LEFT click defers the OK by CONFIRM_DELAY_MS and re-asserts focus
 *   at the click point right before dispatching. focusAt() at press time starts
 *   an async Leanback focus transition; an immediate DPAD_CENTER was consumed
 *   mid-transition, so the first click only selected and a second click was
 *   needed to confirm. The short delay + re-focus makes ONE click select+confirm.
 */
public class MouseInputController {
    private static final String TAG = "MouseInputController";
    /** One wheel notch = one row. Kept short so distinct notches aren't merged,
     *  but non-zero so a high-res notch (several events) doesn't fire many rows. */
    private static final long WHEEL_THROTTLE_MS = 50L;
    private static final long CLICK_DEDUPE_MS = 200L;

    private final Activity mActivity;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Rect mTmpRect = new Rect();

    private Runnable mLongPressRunnable;
    private Runnable mConfirmRunnable;
    private Button mActiveButton;
    private boolean mPointerDownConsumed;
    private boolean mLongPressFired;
    private long mLastDownTimeMs;
    private long mLastWheelTimeMs;
    private float mLastDownX;
    private float mLastDownY;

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
        if (!isEnabled()) {
            return false;
        }

        int action = event.getActionMasked();

        // Wheel first, on its own channel. Touch screens don't emit VSCROLL, so
        // a non-zero AXIS_VSCROLL is a reliable wheel signal regardless of source.
        float vscroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if (action == MotionEvent.ACTION_SCROLL || MouseInputMapper.normalizeWheel(vscroll) != 0) {
            return handleWheel(vscroll);
        }

        if (!isMouse(event)) {
            return false;
        }

        switch (action) {
            case MotionEvent.ACTION_BUTTON_PRESS:
                handleDown(buttonFromGeneric(event), event.getRawX(), event.getRawY());
                return true;
            case MotionEvent.ACTION_BUTTON_RELEASE:
                handleUp(buttonFromGeneric(event));
                return true;
            // No hover focus-follow on purpose (see class doc) — never consume moves.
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
                handleDown(buttonFromTouch(event), event.getRawX(), event.getRawY());
                return true;
            case MotionEvent.ACTION_UP:
                handleUp(mActiveButton != null ? mActiveButton : Button.LEFT);
                return true;
            case MotionEvent.ACTION_MOVE:
                return true; // consume drag so it doesn't turn into a native click
            case MotionEvent.ACTION_CANCEL:
                cancelLongPress();
                cancelPendingConfirm();
                mPointerDownConsumed = false;
                return true;
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------ clicks

    private void handleDown(Button button, float x, float y) {
        if (button == null) {
            return;
        }
        long now = System.currentTimeMillis();
        // Dedupe: BUTTON_PRESS and ACTION_DOWN for the same physical click.
        if (mPointerDownConsumed && mActiveButton == button && now - mLastDownTimeMs < CLICK_DEDUPE_MS) {
            return;
        }
        // A pending confirm from a previous click is now stale — drop it so a
        // new click can't be confirmed twice, and so a scroll/second click wins.
        cancelPendingConfirm();

        mPointerDownConsumed = true;
        mActiveButton = button;
        mLastDownTimeMs = now;
        mLastDownX = x;
        mLastDownY = y;
        mLongPressFired = false;

        // Set focus at the instant of the press (not on every move): the card
        // under the cursor becomes the target for OK, without hover jitter.
        focusAt(x, y);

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

        Action action = MouseInputMapper.resolveClick(button, false);
        if (action == Action.CONFIRM) {
            // v34.14: defer OK so the focus transition started at press time can
            // settle, then re-focus at the click point and dispatch. One click now
            // selects AND confirms; no second click needed.
            scheduleConfirm();
        } else {
            dispatchAction(action);
        }
    }

    private void scheduleConfirm() {
        cancelPendingConfirm();
        final float x = mLastDownX;
        final float y = mLastDownY;
        mConfirmRunnable = () -> {
            mConfirmRunnable = null;
            // Re-assert focus at the exact click point. If the earlier focusAt()
            // was still in flight, this makes sure OK lands on the right card.
            focusAt(x, y);
            dispatchKey(KeyEvent.KEYCODE_DPAD_CENTER);
        };
        mHandler.postDelayed(mConfirmRunnable, MouseInputMapper.CONFIRM_DELAY_MS);
    }

    private void cancelPendingConfirm() {
        if (mConfirmRunnable != null) {
            mHandler.removeCallbacks(mConfirmRunnable);
            mConfirmRunnable = null;
        }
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

    private boolean handleWheel(float rawDelta) {
        int delta = MouseInputMapper.normalizeWheel(rawDelta);
        if (delta == 0) {
            return false; // dead zone: let native see it
        }
        // Scrolling right after a click means the user is browsing, not confirming.
        cancelPendingConfirm();

        // Defer to native wheel->volume ONLY on the real playback screen.
        // isPlaying() alone is a global singleton that stays true during
        // background playback, which used to swallow the wheel on Home.
        if (isPlaybackScreen() && isActuallyPlaying()) {
            return false;
        }

        long now = System.currentTimeMillis();
        if (now - mLastWheelTimeMs < WHEEL_THROTTLE_MS) {
            return true; // absorb extra events from one high-res notch
        }
        mLastWheelTimeMs = now;

        // PC-web semantics: scroll the content by one row, leave focus/pointer put.
        // NO dispatchKey(DPAD_*) here — that moves the focus highlight and drags the
        // list with it, which is the jitter/oversensitivity the user reported.
        return scrollContentByOneRow(rawDelta);
    }

    /**
     * Scroll the vertically-scrollable container under the current focus by one
     * row, without touching focus. Falls back to DPAD only when no such container
     * exists (e.g. a plain non-RecyclerView screen), so the wheel still does
     * something useful there.
     */
    private boolean scrollContentByOneRow(float rawDelta) {
        View container = findVerticalScrollContainer();
        int rowHeightPx = measureRowHeight(container);
        int pixels = MouseInputMapper.scrollPixelsPerNotch(rawDelta, rowHeightPx);

        Log.d(TAG, "wheel raw=" + rawDelta + " container=" +
                (container == null ? "null" : container.getClass().getSimpleName()) +
                " rowHeight=" + rowHeightPx + " pixels=" + pixels);

        if (container != null && pixels != 0) {
            container.scrollBy(0, pixels);
            return true;
        }

        // No scrollable content (settings/other screens): keep a sane fallback.
        Log.d(TAG, "wheel: no scrollable container, fallback to DPAD");
        return dispatchAction(MouseInputMapper.resolveWheel(rawDelta));
    }

    /** Find the nearest vertically-scrollable ancestor of the focused view, or a
     *  vertical RecyclerView anywhere in the window as a fallback. */
    private View findVerticalScrollContainer() {
        View start = mActivity.getCurrentFocus();

        // Walk up from focus first — this is the list the user is actually looking at.
        View view = start;
        while (view != null) {
            if (view.canScrollVertically(1) || view.canScrollVertically(-1)) {
                return view;
            }
            Object parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }

        // Fallback: scan the decor view for the first vertically-scrollable view.
        View root = mActivity.getWindow() != null ? mActivity.getWindow().getDecorView() : null;
        return findFirstVerticalScrollable(root);
    }

    private View findFirstVerticalScrollable(View view) {
        if (view == null) {
            return null;
        }
        if (view.canScrollVertically(1) || view.canScrollVertically(-1)) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findFirstVerticalScrollable(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Height of one row = height of the first child of the scroll container. */
    private int measureRowHeight(View container) {
        if (container instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) container;
            if (group.getChildCount() > 0) {
                return group.getChildAt(0).getHeight();
            }
        }
        return -1;
    }

    private boolean isPlaybackScreen() {
        try {
            return mActivity.getClass().getName().contains("playback");
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isActuallyPlaying() {
        try {
            return PlaybackPresenter.instance(mActivity).isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ focus

    /** Focus the deepest focusable view under (x, y), once, at click time. */
    private void focusAt(float rawX, float rawY) {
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
                return dispatchKey(KeyEvent.KEYCODE_DPAD_UP);
            case PAGE_DOWN:
                return dispatchKey(KeyEvent.KEYCODE_DPAD_DOWN);
            case CONFIRM:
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
