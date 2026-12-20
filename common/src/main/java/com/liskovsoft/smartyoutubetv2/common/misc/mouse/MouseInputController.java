package com.liskovsoft.smartyoutubetv2.common.misc.mouse;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;

import static com.liskovsoft.smartyoutubetv2.common.misc.mouse.MouseInputMapper.Action;
import static com.liskovsoft.smartyoutubetv2.common.misc.mouse.MouseInputMapper.Button;

/**
 * Freshtube mouse input controller. Collects real mouse {@link MotionEvent}s and
 * turns them into the existing TV key chain. See {@link MouseInputMapper} for the
 * mapping table (kept pure-JVM and unit-tested).
 *
 * Safety rules:
 * - Only reacts to SOURCE_MOUSE devices, never to remote controls or touch screens.
 * - While playback is active, wheel is left untouched (existing volume control wins).
 * - Left short press is passed through so Leanback's native click still confirms.
 */
public class MouseInputController {
    private static final String TAG = "MouseInputController";
    private static final long WHEEL_THROTTLE_MS = 120L;

    private final Activity mActivity;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Runnable mLongPressRunnable;
    private Button mPendingButton;
    private boolean mLongPressFired;
    private long mLastWheelTimeMs;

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
                return handleWheel(event);
            case MotionEvent.ACTION_BUTTON_PRESS:
                return handleButtonPress(event);
            case MotionEvent.ACTION_BUTTON_RELEASE:
                return handleButtonRelease(event);
            default:
                return false;
        }
    }

    /**
     * Feed from {@code Activity.dispatchTouchEvent}. Only used to swallow the
     * click that would otherwise follow a left-button long press (menu).
     * @return true if the event was consumed.
     */
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || !isMouse(event)) {
            return false;
        }

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (mLongPressFired) {
                mLongPressFired = false;
                return true; // prevent the pending confirm click
            }
        }
        return false;
    }

    private boolean handleWheel(MotionEvent event) {
        // Preserve existing wheel->volume behaviour during playback.
        if (PlaybackPresenter.instance(mActivity).isPlaying()) {
            return false;
        }

        long now = System.currentTimeMillis();
        if (now - mLastWheelTimeMs < WHEEL_THROTTLE_MS) {
            return true; // throttle high-res wheels
        }
        mLastWheelTimeMs = now;

        Action action = MouseInputMapper.resolveWheel(event.getAxisValue(MotionEvent.AXIS_VSCROLL));
        return dispatchAction(action);
    }

    private boolean handleButtonPress(MotionEvent event) {
        int button = event.getActionButton();

        if (button == MotionEvent.BUTTON_PRIMARY) {
            startLongPress(Button.LEFT);
            return false; // let touch handle the short press (native confirm)
        } else if (button == MotionEvent.BUTTON_SECONDARY) {
            startLongPress(Button.RIGHT);
            return true;
        } else if (button == MotionEvent.BUTTON_TERTIARY) {
            dispatchAction(MouseInputMapper.resolveClick(Button.MIDDLE, false));
            return true;
        }
        return false;
    }

    private boolean handleButtonRelease(MotionEvent event) {
        int button = event.getActionButton();

        if (button == MotionEvent.BUTTON_PRIMARY) {
            // Keep mLongPressFired so touch UP can swallow the click; cancel timer only.
            cancelLongPress();
            return false;
        } else if (button == MotionEvent.BUTTON_SECONDARY) {
            if (mLongPressRunnable != null && !mLongPressFired) {
                cancelLongPress();
                dispatchAction(MouseInputMapper.resolveClick(Button.RIGHT, false)); // BACK
            } else {
                mLongPressFired = false;
            }
            return true;
        } else if (button == MotionEvent.BUTTON_TERTIARY) {
            return true;
        }
        return false;
    }

    private void startLongPress(Button button) {
        cancelLongPress();
        mPendingButton = button;
        mLongPressFired = false;
        mLongPressRunnable = () -> {
            mLongPressRunnable = null;
            mLongPressFired = true;
            dispatchAction(MouseInputMapper.resolveClick(mPendingButton, true));
        };
        mHandler.postDelayed(mLongPressRunnable, MouseInputMapper.LONG_PRESS_TIMEOUT_MS);
    }

    private void cancelLongPress() {
        if (mLongPressRunnable != null) {
            mHandler.removeCallbacks(mLongPressRunnable);
            mLongPressRunnable = null;
        }
    }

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
            case HOME:
                goHome();
                return true;
            case CONFIRM:
            case NONE:
            default:
                return false; // native handling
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

    /** API 17 compatible: no MotionEvent.isFromSource (API 26+). */
    private static boolean isMouse(MotionEvent event) {
        int source = event.getSource();
        if ((source & InputDevice.SOURCE_MOUSE) != 0) {
            return true;
        }
        // Some TV boxes report a pointer device without the MOUSE bit.
        // Treat it as mouse only when it is definitely not a touch screen.
        return (source & InputDevice.SOURCE_CLASS_POINTER) != 0 &&
                (source & InputDevice.SOURCE_TOUCHSCREEN) == 0;
    }
}
