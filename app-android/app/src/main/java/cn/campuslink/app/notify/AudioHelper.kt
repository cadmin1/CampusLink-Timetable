package cn.campuslink.app.notify

import android.content.Context
import android.media.AudioManager
import android.app.NotificationManager

/**
 * 铃声模式控制。
 *
 * ## 为什么上课前要静音
 *
 * 课堂上响铃的手机是所有人的灾难，而"记得手动静音"这件事本身就会忘 ——
 * 尤其刚上课那几分钟正是最忙的时候。
 *
 * ## 为什么下课**不**自动恢复
 *
 * 下课时间未必准（老师拖堂、提前走都很常见），自动恢复铃声会在不该响的
 * 时候响起来。所以只在上课前调成振动，然后由通知告诉用户"已静音，
 * 下课后记得恢复" —— 参考 WakeUp 课程表的做法。
 *
 * ## 权限
 *
 * 改铃声模式需要 `ACCESS_NOTIFICATION_POLICY`（免打扰权限），
 * 这是一个用户必须在系统设置里手动授予的特殊权限，所以
 * [hasPolicyAccess] 先探一下，没有就返回 false 让上层提示用户。
 */
object AudioHelper {

    /**
     * 把手机调成振动。返回是否真的调了（没权限则 false）。
     *
     * ## 为什么改完还要再读一次
     *
     * `ringerMode = ...` 这个 setter **不报错也不生效**的情况很常见：
     * 免打扰开着、正处于通话、或者 ROM 的省电策略正在接管铃声。
     * 只看"没抛异常"就认为成功，会让通知里写"已为你静音"而手机其实
     * 还在响 —— 用户第二天在课堂上被闹钟炸了才发现。
     *
     * 所以改完读回来核对，只有真的变了才返回 true。
     */
    fun muteForClass(context: Context): Boolean {
        if (!hasPolicyAccess(context)) return false
        val am = context.getSystemService(AudioManager::class.java) ?: return false
        // 已经是振动或静音就不动 —— 那说明用户本来就设好了，
        // 覆盖掉反而丢了他的选择
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return true

        runCatching { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE }
        // 核对：真的切过去了才算数。getter 在某些 ROM/通话态下也会抛，
        // 这里必须吞掉，否则整轮上课提醒检查会跟着失败。
        return runCatching { am.ringerMode != AudioManager.RINGER_MODE_NORMAL }
            .getOrDefault(false)
    }

    /**
     * 手机现在是不是"整机静音/振动"。
     *
     * ## 为什么这个状态必须显示出来
     *
     * 手机处于静音模式时，**所有**通知都不会响 —— 这不是 App 能控制的。
     * 但用户看到"上课提醒没声音"，第一反应一定是"这 App 坏了"，
     * 于是反复检查通知权限、重装、来问开发者。
     *
     * 把"你的手机现在是静音"直接摆在自检里，一句话就省掉了整条排查链。
     */
    fun isPhoneSilent(context: Context): Boolean =
        currentRingerMode(context) != AudioManager.RINGER_MODE_NORMAL

    /**
     * 当前铃声模式，用于界面显示"现在会不会被静音"。
     *
     * 免打扰权限、ROM 省电策略都可能让静音失效，用户在开关上看到
     * "已开启"却在课堂上被铃声吓一跳 —— 把实际状态摊开比只给一个
     * 开关诚实得多。
     */
    fun currentRingerMode(context: Context): Int =
        context.getSystemService(AudioManager::class.java)?.ringerMode
            ?: AudioManager.RINGER_MODE_NORMAL

    /** 是否已授予"免打扰"权限（改铃声模式的前提） */
    fun hasPolicyAccess(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)
            ?.isNotificationPolicyAccessGranted == true
}
