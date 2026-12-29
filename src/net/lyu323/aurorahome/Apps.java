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
        private final ResolveInfo ri;

        Entry(ResolveInfo ri, PackageManager pm) {
            this.ri = ri;
            this.pkg = ri.activityInfo.packageName;
            this.comp = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name).flattenToString();
            CharSequence l = ri.loadLabel(pm);
            this.label = (l == null || l.length() == 0) ? pkg : l.toString();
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

    public static Entry find(List<Entry> all, String comp) {
        if (comp == null) return null;
        for (Entry e : all) if (e.comp.equals(comp)) return e;
        return null;
    }

    public static void launch(Context c, Entry e) {
        if (e == null) return;
        try {
            ComponentName cn = ComponentName.unflattenFromString(e.comp);
            Intent i = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable ignored) { }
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
