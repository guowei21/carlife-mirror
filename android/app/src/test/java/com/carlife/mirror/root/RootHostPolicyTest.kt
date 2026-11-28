package com.carlife.mirror.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 宿主启动命令与参数解析：三处硬编码常量的守门测试。 */
class RootHostPolicyTest {
    @Test fun entryIsFullClassName() {
        assertEquals("com.carlife.mirror.mirror.MirrorHostMain", RootHostPolicy.ENTRY)
    }

    @Test fun authoritySuffixIsProviderSuffix() {
        assertEquals(".mirrorhost", RootHostPolicy.AUTHORITY_SUFFIX)
    }

    @Test fun startCommandRunsMirrorHostMain() {
        val cmd = RootHostPolicy.startCommand("/data/app/base.apk", "com.carlife.mirror", 1234)
        assertTrue(cmd.contains("com.carlife.mirror.mirror.MirrorHostMain"))
        assertTrue(cmd.contains("--package com.carlife.mirror"))
        assertTrue(cmd.contains("--pid 1234"))
        assertTrue(cmd.contains("app_process"))
    }

    @Test fun rootCommandEscapesCgroup() {
        val cmd = RootHostPolicy.rootStartCommand("/data/app/base.apk", "com.carlife.mirror", 99)
        assertTrue(cmd.contains("cgroup.procs"))
        assertTrue(cmd.contains("/data/adb/carlife-mirror-host.log"))
    }

    @Test fun argsParsePackageAndPid() {
        val args = RootHostPolicy.Args.parse(arrayOf("--package", "com.carlife.mirror", "--pid", "777"))
        assertEquals("com.carlife.mirror", args.packageName)
        assertEquals(777, args.appPid)
    }

    @Test(expected = IllegalArgumentException::class)
    fun argsRejectMissingPid() {
        RootHostPolicy.Args.parse(arrayOf("--package", "com.carlife.mirror"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun argsRejectUnknownFlag() {
        RootHostPolicy.Args.parse(arrayOf("--package", "com.carlife.mirror", "--pid", "5", "--nope"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun startCommandRejectsNonApkPath() {
        RootHostPolicy.startCommand("/data/local/tmp/evil.sh", "com.carlife.mirror", 10)
    }
}