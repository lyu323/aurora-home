package net.lyu323.aurorahome;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 全部 DIY 偏好只保存在本机 SharedPreferences，不上传、不联网。 */
public final class Prefs {
    private static final String P = "aurora_home";
    private static final String K_THEME = "theme";
    private static final String K_ACCENT = "accent";
    private static final String K_GLASS = "glass";
    private static final String K_CORNER = "corner";
    private static final String K_ICON = "icon";
    private static final String K_DIM = "dim";
    private static final String K_BLUR = "blur";
    private static final String K_COLS = "cols";
    private static final String K_DARK_TEXT = "dark_text";
    private static final String K_ANIM = "anim";
    private static final String K_WALL = "wall";
    private static final String K_PINNED = "pinned";
    private static final String K_DOCK = "dock";
    private static final String K_HIDDEN = "hidden";
    private static final String K_LEFT = "left_screen";
    private static final String K_LEFT_APPS = "left_apps";
    private static final String K_GESTURE = "gesture";
    private static final String K_SWIPE_PAGES = "swipe_pages";
    private static final String K_SORT = "sort";
    private static final String K_APP_ANIM = "app_anim";
    private static final String K_FOLDERS = "folders";

    private final SharedPreferences sp;

    private Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences(P, Context.MODE_PRIVATE);
    }

    public static Prefs of(Context c) { return new Prefs(c); }

    public int theme() { return clamp(sp.getInt(K_THEME, 0), 0, Theme.GRADIENTS.length - 1); }
    public int accent() { return clamp(sp.getInt(K_ACCENT, 0), 0, Theme.ACCENTS.length - 1); }
    public int glass() { return clamp(sp.getInt(K_GLASS, 38), 10, 90); }
    public int corner() { return clamp(sp.getInt(K_CORNER, 22), 8, 36); }
    public int icon() { return clamp(sp.getInt(K_ICON, 52), 36, 72); }
    public int dim() { return clamp(sp.getInt(K_DIM, 18), 0, 70); }
    public int blur() { return clamp(sp.getInt(K_BLUR, 0), 0, 24); }
    public int cols() { return clamp(sp.getInt(K_COLS, 4), 3, 6); }
    public boolean darkText() { return sp.getBoolean(K_DARK_TEXT, false); }
    public boolean anim() { return sp.getBoolean(K_ANIM, true); }
    public String wall() { return sp.getString(K_WALL, ""); }
    public boolean leftScreen() { return sp.getBoolean(K_LEFT, true); }
    public List<String> leftApps() { return list(sp.getString(K_LEFT_APPS, "")); }
    /** 0=上划开抽屉 1=左右滑切抽屉 2=两者 */
    public int gesture() { return clamp(sp.getInt(K_GESTURE, 0), 0, 2); }
    public boolean swipePages() { return sp.getBoolean(K_SWIPE_PAGES, true); }
    /** 0=按名称 1=按最近安装 */
    public int sort() { return clamp(sp.getInt(K_SORT, 0), 0, 1); }
    public boolean appAnim() { return sp.getBoolean(K_APP_ANIM, true); }

    public void theme(int v) { sp.edit().putInt(K_THEME, clamp(v, 0, Theme.GRADIENTS.length - 1)).apply(); }
    public void accent(int v) { sp.edit().putInt(K_ACCENT, clamp(v, 0, Theme.ACCENTS.length - 1)).apply(); }
    public void glass(int v) { sp.edit().putInt(K_GLASS, clamp(v, 10, 90)).apply(); }
    public void corner(int v) { sp.edit().putInt(K_CORNER, clamp(v, 8, 36)).apply(); }
    public void icon(int v) { sp.edit().putInt(K_ICON, clamp(v, 36, 72)).apply(); }
    public void dim(int v) { sp.edit().putInt(K_DIM, clamp(v, 0, 70)).apply(); }
    public void blur(int v) { sp.edit().putInt(K_BLUR, clamp(v, 0, 24)).apply(); }
    public void cols(int v) { sp.edit().putInt(K_COLS, clamp(v, 3, 6)).apply(); }
    public void darkText(boolean v) { sp.edit().putBoolean(K_DARK_TEXT, v).apply(); }
    public void anim(boolean v) { sp.edit().putBoolean(K_ANIM, v).apply(); }
    public void wall(String v) { sp.edit().putString(K_WALL, v == null ? "" : v).apply(); }
    public void leftScreen(boolean v) { sp.edit().putBoolean(K_LEFT, v).apply(); }
    public void leftApps(List<String> v) { sp.edit().putString(K_LEFT_APPS, join(v)).apply(); }
    public void gesture(int v) { sp.edit().putInt(K_GESTURE, clamp(v, 0, 2)).apply(); }
    public void swipePages(boolean v) { sp.edit().putBoolean(K_SWIPE_PAGES, v).apply(); }
    public void sort(int v) { sp.edit().putInt(K_SORT, clamp(v, 0, 1)).apply(); }
    public void appAnim(boolean v) { sp.edit().putBoolean(K_APP_ANIM, v).apply(); }

    /** null 表示"从未设置过"，主界面据此自动填入默认常用应用。 */
    private String raw(String k) { return sp.contains(k) ? sp.getString(k, "") : null; }

    public boolean hasPinned() { return sp.contains(K_PINNED); }
    public boolean hasDock() { return sp.contains(K_DOCK); }

    public List<String> pinned() { return list(raw(K_PINNED)); }
    public List<String> dock() { return list(raw(K_DOCK)); }
    public List<String> hidden() { return list(raw(K_HIDDEN)); }

    public void pinned(List<String> v) { sp.edit().putString(K_PINNED, join(v)).apply(); }
    public void dock(List<String> v) { sp.edit().putString(K_DOCK, join(v)).apply(); }
    public void hidden(List<String> v) { sp.edit().putString(K_HIDDEN, join(v)).apply(); }

    // ---------- 桌面文件夹（虚拟条目，只存本机偏好） ----------
    // 编码：id~名称~comp1,comp2;id~名称~...   （ComponentName 不含 ~ ; ,）

    /** 返回长度为 3 的数组：{id, 名称, 逗号分隔的成员 comp}。 */
    public List<String[]> folders() {
        List<String[]> out = new ArrayList<>();
        String s = sp.getString(K_FOLDERS, "");
        if (s == null || s.isEmpty()) return out;
        for (String rec : s.split(";")) {
            if (rec.isEmpty()) continue;
            String[] f = rec.split("~", 3);
            if (f.length == 3) out.add(f);
        }
        return out;
    }

    public String[] folder(String id) {
        for (String[] f : folders()) if (f[0].equals(id)) return f;
        return null;
    }

    public List<String> folderComps(String id) {
        List<String> out = new ArrayList<>();
        String[] f = folder(id);
        if (f == null || f[2].isEmpty()) return out;
        for (String c : f[2].split(",")) if (!c.isEmpty()) out.add(c);
        return out;
    }

    public void putFolder(String id, String name, List<String> comps) {
        List<String[]> all = folders();
        boolean found = false;
        StringBuilder b = new StringBuilder();
        StringBuilder csv = new StringBuilder();
        for (String c : comps) {
            if (c == null || c.isEmpty()) continue;
            if (csv.length() > 0) csv.append(',');
            csv.append(c);
        }
        for (String[] f : all) {
            if (f[0].equals(id)) {
                found = true;
                b.append(id).append('~').append(name).append('~').append(csv);
            } else b.append(f[0]).append('~').append(f[1]).append('~').append(f[2]);
            b.append(';');
        }
        if (!found) b.append(id).append('~').append(name).append('~').append(csv).append(';');
        sp.edit().putString(K_FOLDERS, b.toString()).apply();
    }

    public void removeFolder(String id) {
        List<String[]> all = folders();
        StringBuilder b = new StringBuilder();
        for (String[] f : all) {
            if (f[0].equals(id)) continue;
            b.append(f[0]).append('~').append(f[1]).append('~').append(f[2]).append(';');
        }
        sp.edit().putString(K_FOLDERS, b.toString()).apply();
        List<String> pin = pinned();
        pin.remove("folder:" + id);
        pinned(pin);
        List<String> dk = dock();
        dk.remove("folder:" + id);
        dock(dk);
    }

    public String newFolderId() {
        String id;
        int n = 1;
        do { id = "f" + (n++); } while (folder(id) != null);
        return id;
    }

    public void reset() { sp.edit().clear().apply(); }

    private static List<String> list(String s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        for (String x : s.split("\\|")) if (!x.isEmpty()) out.add(x);
        return out;
    }

    private static String join(List<String> v) {
        StringBuilder b = new StringBuilder();
        for (String s : v) {
            if (s == null || s.isEmpty()) continue;
            if (b.length() > 0) b.append('|');
            b.append(s);
        }
        return b.toString();
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

    /** 常用应用候选：按包名关键字挑出默认的主屏与 Dock。 */
    public static List<String> defaultApps(List<Apps.Entry> apps, int max) {
        String[] keys = {"dialer", "incallui", "phone", "contacts", "mms", "sms", "message",
                "camera", "browser", "chrome", "gallery", "album", "settings", "wechat", "qq"};
        List<String> out = new ArrayList<>();
        for (String k : keys) {
            for (Apps.Entry e : apps) {
                if (e.pkg.toLowerCase().contains(k) && !out.contains(e.comp) && !e.pkg.equals("net.lyu323.aurorahome")) {
                    out.add(e.comp);
                    break;
                }
            }
            if (out.size() >= max) break;
        }
        for (Apps.Entry e : apps) {
            if (out.size() >= max) break;
            if (!out.contains(e.comp) && !e.pkg.equals("net.lyu323.aurorahome")) out.add(e.comp);
        }
        return out;
    }

    public static List<String> asList(String... v) { return new ArrayList<>(Arrays.asList(v)); }
}
