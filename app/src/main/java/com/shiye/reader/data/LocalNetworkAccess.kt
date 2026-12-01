package com.shiye.reader.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * 局域网访问权限。
 *
 * Android 17（API 37）起，「本地网络保护」对那些 targetSdk ≥ 37 的应用强制执行：
 * 访问 192.168.x.x / 10.x 这类内网地址（TCP 建连、UDP 收发都算）需要
 * `ACCESS_LOCAL_NETWORK` 运行时权限，否则连接会在网络栈里直接被掐断 ——
 * 表现是超时，既没有有意义的异常，也没有系统弹窗，很容易被误判成「网络不通」。
 * 浏览器自己适配了这个权限，所以同一个地址用 Chrome 能下、用本应用不能。
 *
 * targetSdk ≤ 36 时该权限随 INTERNET 隐式授予，也不要在低版本系统上请求：
 * 那里根本不存在这个权限，请求会被直接判为拒绝。
 */
object LocalNetworkAccess {

    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    /** 只有 Android 17+ 才需要显式申请 */
    val required: Boolean get() = Build.VERSION.SDK_INT >= 37

    fun granted(context: Context): Boolean =
        !required || context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** 用户拒绝后引导去系统设置：权限名在设置里显示为「附近的设备」 */
    const val DENIED_HINT =
        "拾页还没有「附近的设备」权限，系统拦截了局域网连接。请到 设置 → 应用 → 拾页 → 权限 中允许后再试。"
}
