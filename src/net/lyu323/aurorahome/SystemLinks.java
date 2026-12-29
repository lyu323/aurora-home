package net.lyu323.aurorahome;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

/**
 * 系统桌面独占能力的桥接层。
 *
 * 诚实边界：vivo / OriginOS 的「隐私空间 / 原子隐私系统」「负一屏 / 智能生活」
 * 是系统桌面与厂商 Framework 的私有绑定，第三方 Launcher 无法凭空接入，
 * 也没有公开的 Intent 契约。这里只提供三件能真正做的事：
 *  1. 用标准 RoleManager / HOME 选择器把本 App 设为默认桌面；
 *  2. 临时唤起系统 HOME 选择器，让用户切回系统桌面使用那些私有能力；
 *  3. 打开系统里确实存在的公开设置页（隐私、通知、桌面设置）。
 *
 * 不反射、不调用隐藏 API、不改系统设置、不申请额外权限。
 */
public final class SystemLinks {

    public static final int REQ_ROLE = 2001;

    private SystemLinks() { }

    /** 是否已持有 ROLE_HOME（Android 10+）。低于 10 或查询失败时返回 false，交给 chooser 判断。 */
    public static boolean isDefaultHome(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false;
        try {
            RoleManager rm = c.getSystemService(RoleManager.class);
            return rm != null && rm.isRoleHeld(RoleManager.ROLE_HOME);
        } catch (Throwable ignored) { return false; }
    }

    /** 一键设为默认桌面：优先 RoleManager，其次 HOME 设置页，最后直接弹 HOME 选择器。 */
    public static boolean setAsDefault(Activity a) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager rm = a.getSystemService(RoleManager.class);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    Intent i = rm.createRequestRoleIntent(RoleManager.ROLE_HOME);
                    if (i != null) { a.startActivityForResult(i, REQ_ROLE); return true; }
                }
            }
        } catch (Throwable ignored) { }
        if (startAny(a, new Intent(Settings.ACTION_HOME_SETTINGS))) return true;
        return openHomeChooser(a);
    }

    /** 临时切回其它桌面：弹系统 HOME 选择器，用户选「系统桌面」即可用隐私空间/负一屏。 */
    public static boolean openHomeChooser(Activity a) {
        try {
            a.startActivity(new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Throwable ignored) { return false; }
    }

    /** 打开确实存在的公开设置页；action 不存在则静默失败，不伪造入口。 */
    public static boolean openAction(Activity a, String action) {
        if (action == null || action.isEmpty()) return false;
        try {
            Intent i = new Intent(action);
            if (i.resolveActivity(a.getPackageManager()) == null) return false;
            a.startActivity(i);
            return true;
        } catch (Throwable ignored) { return false; }
    }

    public static boolean openAppDetails(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + a.getPackageName())));
            return true;
        } catch (Throwable ignored) { return false; }
    }

    /** 厂商私有隐私空间常见 Action 逐个探测，命中即打开；都不存在时返回 false 并明确提示。 */
    public static boolean tryPrivacySpace(Activity a) {
        // vivo 官方：首次需经「设置 > 隐私 > 原子隐私系统」验证密码启用，
        // 之后「桌面常驻栏左滑」「桌面双指上滑」等入口才生效。详见 RELEASE_NOTES.md。
        String[] actions = {
                "vivo.intent.action.PRIVACY_SPACE",
                "com.vivo.intent.action.PRIVACY_SPACE",
                "vivo.intent.action.ATOMIC_PRIVACY",
                "com.vivo.intent.action.ATOMIC_PRIVACY",
                "com.vivo.settings.action.ATOMIC_PRIVACY",
                "android.intent.action.SHOW_PRIVACY_SPACE",
                "android.settings.PRIVACY_SPACE_SETTINGS",
                "android.settings.ATOMIC_PRIVACY_SETTINGS",
                "android.settings.PRIVACY_SETTINGS",
        };
        for (String s : actions) if (openAction(a, s)) return true;
        return false;
    }

    /** vivo 官方前置开关：允许更换桌面 / 关闭「点击主屏键锁定系统桌面」。 */
    public static boolean tryVivoDesktopSettings(Activity a) {
        String[] actions = {
                "vivo.intent.action.CHANGE_LAUNCHER_SETTINGS",
                "com.vivo.intent.action.CHANGE_LAUNCHER",
                "vivo.settings.action.ALLOW_CHANGE_LAUNCHER",
                "android.settings.HOME_SETTINGS",
                "android.settings.MANAGE_DEFAULT_APPS_SETTINGS",
        };
        for (String s : actions) if (openAction(a, s)) return true;
        return openAction(a, Settings.ACTION_SETTINGS);
    }

    /** 桌面设置页（负一屏 / 智慧桌面开关所在处）。 */
    public static boolean tryDesktopSettings(Activity a) {
        String[] actions = {
                "vivo.intent.action.DESKTOP_SETTINGS",
                "com.vivo.intent.action.DESKTOP_SETTINGS",
                "android.settings.HOME_SETTINGS",
        };
        for (String s : actions) if (openAction(a, s)) return true;
        return openAction(a, Settings.ACTION_SETTINGS);
    }

    /** 负一屏 / 智能桌面：厂商私有，优先尝试公开 action，失败则给系统桌面入口。 */
    public static boolean tryMinusOne(Activity a) {
        String[] actions = {
                "vivo.intent.action.NEGATIVE_SCREEN",
                "com.vivo.intent.action.SMART_SCENE",
                "android.intent.action.SHOW_ASSISTANT",
        };
        for (String s : actions) if (openAction(a, s)) return true;
        return false;
    }

    private static boolean startAny(Activity a, Intent i) {
        try {
            if (i.resolveActivity(a.getPackageManager()) == null) return false;
            a.startActivity(i);
            return true;
        } catch (Throwable ignored) { return false; }
    }
}
