package com.carlife.mirror.dex;

import android.view.Surface;

/**
 * Root-side mirror producer. It owns a SurfaceControl display bound to layer stack 0 (the phone's main
 * display) and draws the composite into the CarLife encoder surface. Nothing here is a second logical
 * display, so the system launcher, IMEs and dialogs keep working untouched.
 */
interface IMirrorHost {
    /**
     * Start mirroring into [surface]. Returns 0 on success, otherwise an error code:
     * 1 = SurfaceControl unavailable, 2 = display creation rejected, 3 = invalid surface.
     */
    int start(in Surface surface, int width, int height, int density, int rotation);

    /** Geometry changed (head unit negotiated a new size, or the panel rotation changed). */
    void resize(int width, int height, int density, int rotation);

    void stop();

    /** Human readable state for the diagnostic screen. */
    String status();
}
