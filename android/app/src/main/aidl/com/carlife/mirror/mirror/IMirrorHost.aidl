// 主进程 <-> root 宿主（app_process）的私有契约。
// 只有本应用 UID 能调用；坐标一律是「内容帧」坐标系（车机看到的画面），旋转对齐在宿主内部完成。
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

    /** 完整按键（DOWN + UP）打到主屏 display 0。 */
    void sendKey(int keycode);
}
