package com.carlife.mirror.dex;

import android.view.Surface;

/**
 * Root-side mirror producer. It owns a SurfaceControl display whose layer stack is 0 - the phone's main
 * display - and draws that composite into the CarLife encoder surface. Nothing here creates a second
 * logical display, so the system launcher, IMEs, dialogs and permission prompts keep working untouched.
 *
 * The same binder also injects input: running as uid 0 it may call InputManager.injectInputEvent for
 * display 0 directly, which survives background restrictions far better than a UiAutomation client.
 */
interface IMirrorHost {
    /**
     * Start mirroring into [surface]. Returns 0 on success, otherwise:
     * 1 = SurfaceControl unavailable, 2 = display creation rejected, 3 = invalid surface.
     */
    int start(in Surface surface, int width, int height, int density, int rotation);

    /** Geometry changed (head unit negotiated a new size, or the panel rotation changed). */
    void resize(int width, int height, int density, int rotation);

    void stop();

    /** Human readable state for the diagnostic screen. */
    String status();

    /** Multi-touch in logical (head unit) coordinates; the host maps them onto the panel. */
    void injectTouch(int action, int actionIndex, in int[] ids, in float[] xs, in float[] ys);

    /** KeyEvent action + Android keycode, injected into display 0. */
    void injectKey(int action, int keycode);
}
