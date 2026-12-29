package net.lyu323.aurorahome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.app.ActivityOptions;
import android.graphics.Rect;
import android.view.View;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 应用列表：一次性枚举 LAUNCHER Activity，图标异步加载并缓存。
 * 只读 PackageManager，不改系统状态；卸载走系统标准 ACTION_DELETE 界面。
 * v1.1.0：去掉 FLAG_ACTIVITY_RESET_TASK_IF_NEEDED —— 它会把目标 Activity 迁移到别的
 * task 并重置 launcher task，配合 clearTaskOnLaunch 会让按 Home 时回到系统桌面。
 */
public final class Apps {

    public static final class Entry {
        public final String label;
        public final String pkg;
        public final String comp;
        public final long installed;
        private final ResolveInfo ri;

        /** 桌面文件夹是虚拟条目，不对应任何已安装的 Activity。 */
        private Entry(String id, String name) {
            this.ri = null;
            this.pkg = "";
            this.comp = "folder:" + id;
            this.label = name;
            this.installed = 0;
        }

        Entry(ResolveInfo ri, PackageManager pm) {
            this.ri = ri;
            this.pkg = ri.activityInfo.packageName;
            this.comp = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name).flattenToString();
            CharSequence l = ri.loadLabel(pm);
            this.label = (l == null || l.length() == 0) ? pkg : l.toString();
            long t = 0;
            try { t = pm.getPackageInfo(pkg, 0).firstInstallTime; } catch (Throwable ignored) { }
            this.installed = t;
        }
    }

    private static final LruCache<String, Drawable> ICONS = new LruCache<>(160);
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Apps() { }

    public static List<Entry> load(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> rs = pm.queryIntentActivities(i, 0);
        List<Entry> out = new ArrayList<>();
        for (ResolveInfo r : rs) {
            if (r == null || r.activityInfo == null || !r.activityInfo.enabled) continue;
            out.add(new Entry(r, pm));
        }
        Collections.sort(out, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                int x = a.label.compareToIgnoreCase(b.label);
                return x != 0 ? x : a.comp.compareTo(b.comp);
            }
        });
        return out;
    }

    /** 异步图标：tag 校验防止 GridView 复用时错图；缓存命中直接同步设置。 */
    public static void icon(final Context c, final Entry e, ImageView v) {
        if (e == null) { v.setImageDrawable(null); return; }
        if (e.ri == null) { v.setImageDrawable(null); return; }
        v.setTag(e.comp);
        Drawable cached = ICONS.get(e.comp);
        if (cached != null) { v.setImageDrawable(cached); return; }
        v.setImageDrawable(null);
        final ImageView ref = v;
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    final Drawable d = e.ri.loadIcon(c.getPackageManager());
                    if (d == null) return;
                    ICONS.put(e.comp, d);
                    MAIN.post(new Runnable() {
                        @Override public void run() {
                            if (e.comp.equals(ref.getTag())) ref.setImageDrawable(d);
                        }
                    });
                } catch (Throwable ignored) { }
            }
        });
    }

    public static Entry folder(String id, String name) { return new Entry(id, name); }

    public static boolean isFolder(Entry e) {
        return e != null && e.comp != null && e.comp.startsWith("folder:");
    }

    public static String folderId(Entry e) {
        return isFolder(e) ? e.comp.substring("folder:".length()) : null;
    }

    public static Entry find(List<Entry> all, String comp) {
        if (comp == null) return null;
        for (Entry e : all) if (e.comp.equals(comp)) return e;
        return null;
    }

    public static void launch(Context c, Entry e) { launch(c, e, null); }

    /**
     * 从图标位置放大展开目标应用窗口：系统内置 ActivityOptions.makeScaleUpAnimation，
     * 由系统窗口管理器在 GPU 合成层播放，不占本 App 主线程、不卡顿。
     * 失败时回退普通 startActivity，不影响可用性。
     */
    public static void launch(Context c, Entry e, View source) {
        if (e == null) return;
        try {
            ComponentName cn = ComponentName.unflattenFromString(e.comp);
            Intent i = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (source != null && c instanceof android.app.Activity) {
                Rect r = new Rect();
                source.getGlobalVisibleRect(r);
                if (r.width() > 0 && r.height() > 0) {
                    c.startActivity(i, ActivityOptions.makeScaleUpAnimation(
                            source, r.left, r.top, r.width(), r.height()).toBundle());
                    return;
                }
            }
            c.startActivity(i);
        } catch (Throwable ignored) {
            try {
                ComponentName cn = ComponentName.unflattenFromString(e.comp);
                c.startActivity(new Intent(Intent.ACTION_MAIN).setComponent(cn)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored2) { }
        }
    }

    public static void info(Context c, Entry e) {
        if (e == null) return;
        try {
            c.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + e.pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) { }
    }

    /** 卸载交给系统确认界面，App 自己不删除任何包。 */
    public static void uninstall(Context c, Entry e) {
        if (e == null) return;
        try {
            c.startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + e.pkg))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) { }
    }
}
