// 主进程 <-> root 宿主（app_process）的私有契约。
// 只有本应用 UID 能调用；坐标一律是「内容帧」坐标系（车机看到的画面），旋转与黑边对齐在宿主内部完成。
package com.carlife.mirror.mirror;

import android.view.Surface;

interface IMirrorHost {
    /** 宿主动线：sdk/uid/pid、授权状态、镜像与触摸设备状态。 */
    String status();
    String lastError();

    /**
     * 把主屏合成层镜像进 [surface]（H.264 编码器的输入面）。
     * 返回 >= 0 的镜像 id；< 0 = 失败（原因在 lastError()）。
     * [lifetime] 由应用持有，应用进程死亡时宿主自动释放镜像。
     */
    int createMirror(in Surface surface, IBinder lifetime, int width, int height);

    /** 幂等释放；成功返回即表示 Surface 侧已无生产者。 */
    void releaseMirror(int id);

    /** 多指触点，坐标在内容帧内（0..width-1, 0..height-1）。 */
    void injectTouch(int action, int actionIndex, in int[] pointerIds, in float[] xs, in float[] ys);

    /** 无障碍焦点框点击回退：坐标是当前逻辑屏幕坐标（0..screenW-1, 0..screenH-1）。 */
    void injectLogicalTap(float x, float y, int screenW, int screenH);

    /** 完整按键（DOWN + UP）打到主屏 display 0。 */
    void sendKey(int keycode);

    /** 改主屏分辨率/密度/横屏/防休眠（由 uid 0 宿主执行，不依赖 App 自身 su 权限）。 */
    boolean applyDisplay(int outW, int outH, int density, int userRotation, boolean keepAwake, String pkg);

    /** 断开后还原分辨率/密度/自动旋转。 */
    boolean restoreDisplay();

    /** 唤醒主屏（KEYCODE_WAKEUP）。 */
    void wakeDisplay();

    /** 新宿主上线时通知被取代的旧宿主自我清理并退出，避免残留重复进程。 */
    oneway void shutdown();
}
