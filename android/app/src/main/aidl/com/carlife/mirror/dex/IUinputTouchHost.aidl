package com.carlife.mirror.dex;

/**
 * Root-side /dev/uinput touchscreen host. One device per logical display, so touches injected here are
 * indistinguishable from a real panel and survive background restrictions and screen-off.
 */
interface IUinputTouchHost {
    /** Open (or reuse) a virtual touchscreen for [displayId] covering [width] x [height]. */
    int open(int displayId, int width, int height);

    /** Raw uinput events for the slot opened above. */
    void inject(int handle, in int[] events);

    void close(int handle);

    boolean ready();
}
