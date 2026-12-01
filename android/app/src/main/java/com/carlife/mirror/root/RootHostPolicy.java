package com.carlife.mirror.root;

/**
 * 主屏镜像 root 宿主的启动规则（纯规则，无 Android 依赖，可在 JVM 上单测）。
 *
 * 三处硬编码字符串必须与 [ENTRY]、[METHOD]、[AUTHORITY_SUFFIX] 保持一致，
 * 否则 root 激活会静默失败（宿主起来了但交不出 binder）：
 * `MirrorHostMain.main`、`MirrorHostProvider.call`、`ksu-module/common.sh`。
 */
public final class RootHostPolicy {
    /** app_process 的入口类（全限定名，改包名必须同步改这里）。 */
    public static final String ENTRY = "com.carlife.mirror.mirror.MirrorHostMain";
    /** ContentProvider.call 的方法名。 */
    public static final String METHOD = "mirror_host";
    /** provider authority = 包名 + 该后缀（manifest 里同值）。 */
    public static final String AUTHORITY_SUFFIX = ".mirrorhost";
    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_CLIENT = "client";
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_ACCEPTED = "accepted";

    public static final String LOG = "/data/local/tmp/carlife-mirror-host.log";
    /** su 路径单独一份日志，root 启动不会覆盖 shell 启动的日志。 */
    public static final String ROOT_LOG = "/data/adb/carlife-mirror-host.log";
    public static final int SHELL_UID = 2000;

    /**
     * cgroup 逃逸：把宿主挪进 cgroup2 的 uid_0 子树，避免跟着应用一起被冻结。
     * 不改写 /proc/mounts 里第一条 cgroup2 之外的东西。
     */
    private static final String CGROUP_ESCAPE =
        "while read -r _ m t _; do [ \"$t\" = cgroup2 ] && { mkdir -p \"$m/uid_0/carlife\" 2>/dev/null && echo $$ > \"$m/uid_0/carlife/cgroup.procs\" 2>/dev/null; break; }; done < /proc/mounts";

    private RootHostPolicy() { }

    private static String command(String apkPath, String packageName, int appPid, String log) {
        ManualAccessPolicy.requireApkPath(apkPath);
        ManualAccessPolicy.requirePackage(packageName);
        if (appPid <= 1) throw new IllegalArgumentException("应用 PID 非法");
        return "rm -f " + log + "; CLASSPATH='" + apkPath + "' /system/bin/setsid /system/bin/nohup /system/bin/app_process / "
            + ENTRY + " --package " + packageName + " --pid " + appPid + " </dev/null >" + log + " 2>&1 &";
    }

    /** shell（uid 2000，无线调试/adb）启动。 */
    public static String startCommand(String apkPath, String packageName, int appPid) {
        return command(apkPath, packageName, appPid, LOG);
    }

    /** root（su）启动：带 cgroup 逃逸。 */
    public static String rootStartCommand(String apkPath, String packageName, int appPid) {
        return CGROUP_ESCAPE + "; mkdir -p /data/adb 2>/dev/null || true; "
            + command(apkPath, packageName, appPid, ROOT_LOG);
    }

    public static final class Args {
        public final String packageName;
        public final int appPid;

        Args(String packageName, int appPid) {
            this.packageName = packageName;
            this.appPid = appPid;
        }

        public static Args parse(String[] args) {
            String pkg = null;
            int pid = 0;
            for (int n = 0; n < args.length; n++) {
                if ("--package".equals(args[n]) && n + 1 < args.length && pkg == null) {
                    pkg = args[++n];
                } else if ("--pid".equals(args[n]) && n + 1 < args.length && pid == 0) {
                    pid = Integer.parseInt(args[++n]);
                } else {
                    throw new IllegalArgumentException("未知参数: " + args[n]);
                }
            }
            ManualAccessPolicy.requirePackage(pkg);
            if (pid <= 1) throw new IllegalArgumentException("缺少 --pid");
            return new Args(pkg, pid);
        }
    }
}
