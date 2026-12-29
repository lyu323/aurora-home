package net.lyu323.aurorahome;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Aurora Home（极光桌面）主界面。
 *
 * 纯 Java + framework View：HOME 桌面、上滑应用抽屉、长按/按钮进入 DIY 面板。
 * 性能要点：应用列表只枚举一次、图标异步加载 + LruCache、GridView 复用 convertView、
 * 时钟每秒只改两个 TextView、背景是静态 GradientDrawable（无逐帧 Canvas 重绘）。
 * 安全边界：零联网、无后台服务、无开机自启、无 shell/root/反射、不改系统设置，
 * 卸载与默认桌面都交给系统标准界面；所有 DIY 偏好仅存本机 SharedPreferences。
 */
public class MainActivity extends Activity {

    private static final int REQ_WALL = 1001;

    private Prefs p;
    private float dens;
    private int screenW;

    private FrameLayout root;
    private ImageView wall;
    private View dim;
    private LinearLayout homeLayer;
    private LinearLayout clockCard;
    private TextView clockText;
    private TextView dateText;
    private GridView pinnedGrid;
    private LinearLayout dockRow;
    private LinearLayout dockCard;
    private TextView hintText;
    private TextView drawerTitle;
    private TextView defaultStateText;

    private LinearLayout drawer;
    private GridView drawerGrid;
    private EditText searchBox;
    private ScrollView diy;
    private ScrollView diyScroll;

    private final List<View> glassCards = new ArrayList<>();
    private final List<TextView> primaryTexts = new ArrayList<>();
    private final List<TextView> subTexts = new ArrayList<>();

    private List<Apps.Entry> apps = new ArrayList<>();
    private List<Apps.Entry> visibleApps = new ArrayList<>();
    private List<Apps.Entry> pinnedApps = new ArrayList<>();
    private List<Apps.Entry> dockApps = new ArrayList<>();
    private List<Apps.Entry> drawerApps = new ArrayList<>();
    private AppAdapter pinnedAdapter;
    private AppAdapter drawerAdapter;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private GestureDetector detector;
    private float downX, downY;
    private boolean feedDetector;
    private boolean receiverOn = false;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateClock();
            ui.postDelayed(this, 1000L);
        }
    };

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { reloadApps(); }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        p = Prefs.of(this);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        dens = dm.density;
        screenW = dm.widthPixels;

        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        root = new FrameLayout(this);
        wall = new ImageView(this);
        wall.setScaleType(ImageView.ScaleType.CENTER_CROP);
        dim = new View(this);
        root.addView(wall, new FrameLayout.LayoutParams(-1, -1));
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));

        homeLayer = buildHome();
        drawer = buildDrawer();
        diy = buildDiy();
        root.addView(homeLayer, new FrameLayout.LayoutParams(-1, -1));
        root.addView(drawer, new FrameLayout.LayoutParams(-1, -1));
        root.addView(diy, new FrameLayout.LayoutParams(-1, -1));
        drawer.setVisibility(View.GONE);
        diy.setVisibility(View.GONE);
        setContentView(root);

        detector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public void onLongPress(MotionEvent e) {
                if (drawer.getVisibility() != View.VISIBLE && diy.getVisibility() != View.VISIBLE)
                    openDiy();
            }
        });

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addDataScheme("package");
        try { registerReceiver(packageReceiver, f); receiverOn = true; } catch (Throwable ignored) { }

        reloadApps();
        applyAll();
        updateClock();
        if (!SystemLinks.isDefaultHome(this))
            Toast.makeText(this, R.string.sys_state_not_default, Toast.LENGTH_LONG).show();
    }

    // ---------- UI 构建 ----------

    private int dp(float v) { return (int) (v * dens + 0.5f); }

    private int statusBar() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private LinearLayout glassCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        glassCards.add(c);
        return c;
    }

    private LinearLayout buildHome() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(14), statusBar() + dp(10), dp(14), dp(12));

        clockCard = glassCard();
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        clockText = new TextView(this);
        clockText.setTextSize(42f);
        clockText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        clockText.setIncludeFontPadding(false);
        dateText = new TextView(this);
        dateText.setTextSize(12f);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(clockText);
        texts.addView(dateText, new LinearLayout.LayoutParams(-1, -2));
        top.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView custom = button(getString(R.string.menu_theme), new View.OnClickListener() {
            @Override public void onClick(View x) { openDiy(); }
        });
        top.addView(custom, new LinearLayout.LayoutParams(-2, -2));
        clockCard.addView(top, new LinearLayout.LayoutParams(-1, -2));
        primaryTexts.add(clockText);
        subTexts.add(dateText);
        v.addView(clockCard, new LinearLayout.LayoutParams(-1, -2));

        pinnedGrid = new GridView(this);
        pinnedGrid.setNumColumns(p.cols());
        pinnedGrid.setVerticalSpacing(dp(8));
        pinnedGrid.setHorizontalSpacing(dp(4));
        pinnedGrid.setSelector(android.R.color.transparent);
        pinnedGrid.setClipToPadding(false);
        pinnedGrid.setPadding(0, dp(14), 0, dp(8));
        pinnedAdapter = new AppAdapter(new ListSource() {
            @Override public List<Apps.Entry> get() { return pinnedApps; }
        });
        pinnedGrid.setAdapter(pinnedAdapter);
        v.addView(pinnedGrid, new LinearLayout.LayoutParams(-1, 0, 1f));

        hintText = new TextView(this);
        hintText.setText(R.string.home_hint);
        hintText.setTextSize(10f);
        hintText.setGravity(Gravity.CENTER);
        hintText.setIncludeFontPadding(false);
        v.addView(hintText, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(hintText);

        dockCard = glassCard();
        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER);
        dockCard.addView(dockRow, new LinearLayout.LayoutParams(-1, -2));
        v.addView(dockCard, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }

    private LinearLayout buildDrawer() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(14), statusBar() + dp(10), dp(14), dp(12));
        v.setBackgroundColor(0x26031010);

        LinearLayout card = glassCard();
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(R.string.drawer_title);
        title.setTextSize(15f);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        drawerTitle = title;
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        primaryTexts.add(title);
        bar.addView(button(getString(R.string.menu_theme), new View.OnClickListener() {
            @Override public void onClick(View x) { openDiy(); }
        }), new LinearLayout.LayoutParams(-2, -2));
        TextView close = button("✕", new View.OnClickListener() {
            @Override public void onClick(View x) { closeOverlays(); }
        });
        bar.addView(close, new LinearLayout.LayoutParams(-2, -2));
        card.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        searchBox = new EditText(this);
        searchBox.setHint(R.string.search_hint);
        searchBox.setSingleLine(true);
        searchBox.setTextSize(13f);
        searchBox.setBackground(Theme.glass(20, 12, Theme.ACCENTS[p.accent()], p.darkText(), dens));
        searchBox.setPadding(dp(10), dp(8), dp(10), dp(8));
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { filterDrawer(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        searchBox.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent ev) {
                if (!drawerApps.isEmpty()) Apps.launch(MainActivity.this, drawerApps.get(0));
                return true;
            }
        });
        card.addView(searchBox, new LinearLayout.LayoutParams(-1, -2));
        v.addView(card, new LinearLayout.LayoutParams(-1, -2));

        drawerGrid = new GridView(this);
        drawerGrid.setNumColumns(4);
        drawerGrid.setVerticalSpacing(dp(10));
        drawerGrid.setHorizontalSpacing(dp(4));
        drawerGrid.setSelector(android.R.color.transparent);
        drawerGrid.setPadding(0, dp(12), 0, dp(10));
        drawerAdapter = new AppAdapter(new ListSource() {
            @Override public List<Apps.Entry> get() { return drawerApps; }
        });
        drawerGrid.setAdapter(drawerAdapter);
        v.addView(drawerGrid, new LinearLayout.LayoutParams(-1, 0, 1f));
        return v;
    }

    private ScrollView buildDiy() {
        diyScroll = new ScrollView(this);
        diyScroll.setBackgroundColor(0x33031010);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(14), statusBar() + dp(10), dp(14), dp(24));
        diyScroll.addView(v, new ScrollView.LayoutParams(-1, -2));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(R.string.diy_title);
        title.setTextSize(20f);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        primaryTexts.add(title);
        head.addView(button("✕", new View.OnClickListener() {
            @Override public void onClick(View x) { closeOverlays(); }
        }), new LinearLayout.LayoutParams(-2, -2));
        v.addView(head, new LinearLayout.LayoutParams(-1, -2));

        // 主题与强调色
        LinearLayout c1 = card(v, getString(R.string.diy_theme));
        c1.addView(swatches(Theme.GRADIENTS.length, new Swatch() {
            @Override public int color(int i) { return Theme.GRADIENTS[i][2]; }
            @Override public boolean selected(int i) { return p.theme() == i; }
            @Override public void pick(int i) { p.theme(i); }
            @Override public String name(int i) { return Theme.THEME_NAMES[i]; }
        }), new LinearLayout.LayoutParams(-1, -2));
        addLabel(c1, getString(R.string.diy_accent));
        c1.addView(swatches(Theme.ACCENTS.length, new Swatch() {
            @Override public int color(int i) { return Theme.ACCENTS[i]; }
            @Override public boolean selected(int i) { return p.accent() == i; }
            @Override public void pick(int i) { p.accent(i); }
            @Override public String name(int i) { return Theme.ACCENT_NAMES[i]; }
        }), new LinearLayout.LayoutParams(-1, -2));

        // 壁纸
        LinearLayout c2 = card(v, getString(R.string.diy_wallpaper));
        c2.addView(button(getString(R.string.diy_wallpaper), new View.OnClickListener() {
            @Override public void onClick(View x) {
                try {
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQ_WALL);
                } catch (Throwable ignored) { }
            }
        }), new LinearLayout.LayoutParams(-1, -2));
        c2.addView(button(getString(R.string.diy_wallpaper_clear), new View.OnClickListener() {
            @Override public void onClick(View x) { p.wall(""); applyAll(); }
        }), new LinearLayout.LayoutParams(-1, -2));

        // 观感滑杆
        LinearLayout c3 = card(v, getString(R.string.diy_glass));
        addSeek(c3, getString(R.string.diy_glass), 10, 90, new SeekTarget() {
            @Override public int value() { return p.glass(); }
            @Override public void set(int v) { p.glass(v); }
            @Override public void changed() { updateGlass(); }
            @Override public boolean live() { return true; }
        });
        addSeek(c3, getString(R.string.diy_corner), 8, 36, new SeekTarget() {
            @Override public int value() { return p.corner(); }
            @Override public void set(int v) { p.corner(v); }
            @Override public void changed() { updateGlass(); }
            @Override public boolean live() { return true; }
        });
        addSeek(c3, getString(R.string.diy_icon), 36, 72, new SeekTarget() {
            @Override public int value() { return p.icon(); }
            @Override public void set(int v) { p.icon(v); }
            @Override public void changed() { refreshApps(); }
            @Override public boolean live() { return false; }
        });
        addSeek(c3, getString(R.string.diy_dim), 0, 70, new SeekTarget() {
            @Override public int value() { return p.dim(); }
            @Override public void set(int v) { p.dim(v); }
            @Override public void changed() { applyDimBlur(); }
            @Override public boolean live() { return true; }
        });
        addSeek(c3, getString(R.string.diy_blur), 0, 24, new SeekTarget() {
            @Override public int value() { return p.blur(); }
            @Override public void set(int v) { p.blur(v); }
            @Override public void changed() { applyDimBlur(); }
            @Override public boolean live() { return true; }
        });

        // 布局与动效
        LinearLayout c4 = card(v, getString(R.string.diy_cols));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int n = 3; n <= 6; n++) {
            final int cols = n;
            TextView b = button(n + " 列", new View.OnClickListener() {
                @Override public void onClick(View x) { p.cols(cols); pinnedGrid.setNumColumns(cols); refreshApps(); }
            });
            row.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        c4.addView(row, new LinearLayout.LayoutParams(-1, -2));
        addToggle(c4, getString(R.string.diy_text), new ToggleTarget() {
            @Override public boolean value() { return p.darkText(); }
            @Override public void set(boolean v) { p.darkText(v); }
            @Override public void changed() { applyAll(); }
        }, getString(R.string.dark), getString(R.string.light));
        addToggle(c4, getString(R.string.diy_anim), new ToggleTarget() {
            @Override public boolean value() { return p.anim(); }
            @Override public void set(boolean v) { p.anim(v); }
            @Override public void changed() { }
        }, getString(R.string.on), getString(R.string.off));

        // 应用与系统
        LinearLayout c5 = card(v, getString(R.string.diy_pinned));
        c5.addView(button(getString(R.string.diy_pinned), new View.OnClickListener() {
            @Override public void onClick(View x) { pickApps(0); }
        }), new LinearLayout.LayoutParams(-1, -2));
        c5.addView(button(getString(R.string.diy_dock), new View.OnClickListener() {
            @Override public void onClick(View x) { pickApps(1); }
        }), new LinearLayout.LayoutParams(-1, -2));
        c5.addView(button(getString(R.string.diy_hidden), new View.OnClickListener() {
            @Override public void onClick(View x) { pickApps(2); }
        }), new LinearLayout.LayoutParams(-1, -2));
        c5.addView(button(getString(R.string.diy_default), new View.OnClickListener() {
            @Override public void onClick(View x) {
                if (!SystemLinks.setAsDefault(MainActivity.this))
                    Toast.makeText(MainActivity.this, R.string.default_tip, Toast.LENGTH_LONG).show();
            }
        }), new LinearLayout.LayoutParams(-1, -2));
        c5.addView(button(getString(R.string.diy_reset), new View.OnClickListener() {
            @Override public void onClick(View x) { p.reset(); applyAll(); }
        }), new LinearLayout.LayoutParams(-1, -2));
        // 系统桌面独占能力：隐私空间 / 负一屏无法由第三方桌面实现，给可真正执行的入口
        LinearLayout c6 = card(v, getString(R.string.sys_title));
        defaultStateText = new TextView(this);
        defaultStateText.setTextSize(10f);
        c6.addView(defaultStateText, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(defaultStateText);
        c6.addView(button(getString(R.string.sys_set_default), new View.OnClickListener() {
            @Override public void onClick(View x) {
                if (!SystemLinks.setAsDefault(MainActivity.this))
                    Toast.makeText(MainActivity.this, R.string.default_tip, Toast.LENGTH_LONG).show();
            }
        }), new LinearLayout.LayoutParams(-1, -2));
        c6.addView(button(getString(R.string.sys_back_to_system), new View.OnClickListener() {
            @Override public void onClick(View x) {
                if (!SystemLinks.openHomeChooser(MainActivity.this))
                    Toast.makeText(MainActivity.this, R.string.sys_no_action, Toast.LENGTH_SHORT).show();
            }
        }), new LinearLayout.LayoutParams(-1, -2));
        c6.addView(button(getString(R.string.sys_privacy), new View.OnClickListener() {
            @Override public void onClick(View x) {
                if (!SystemLinks.tryPrivacySpace(MainActivity.this))
                    Toast.makeText(MainActivity.this, R.string.sys_privacy_hint, Toast.LENGTH_LONG).show();
            }
        }), new LinearLayout.LayoutParams(-1, -2));
        c6.addView(button(getString(R.string.sys_minus_one), new View.OnClickListener() {
            @Override public void onClick(View x) {
                if (!SystemLinks.tryMinusOne(MainActivity.this))
                    Toast.makeText(MainActivity.this, R.string.sys_minus_hint, Toast.LENGTH_LONG).show();
            }
        }), new LinearLayout.LayoutParams(-1, -2));
        c6.addView(button(getString(R.string.sys_privacy_settings), new View.OnClickListener() {
            @Override public void onClick(View x) {
                if (!SystemLinks.openAction(MainActivity.this, "android.settings.PRIVACY_SETTINGS"))
                    SystemLinks.openAppDetails(MainActivity.this);
            }
        }), new LinearLayout.LayoutParams(-1, -2));
        TextView sysHint = new TextView(this);
        sysHint.setText(R.string.sys_hint);
        sysHint.setTextSize(10f);
        sysHint.setPadding(0, dp(8), 0, 0);
        c6.addView(sysHint, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(sysHint);

        TextView about = new TextView(this);
        about.setText(R.string.diy_about);
        about.setTextSize(10f);
        about.setPadding(0, dp(8), 0, 0);
        c5.addView(about, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(about);
        return diyScroll;
    }

    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout c = glassCard();
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(12f);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        c.addView(t, new LinearLayout.LayoutParams(-1, -2));
        primaryTexts.add(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        parent.addView(c, lp);
        return c;
    }

    private void addLabel(LinearLayout c, String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11f);
        t.setPadding(0, dp(10), 0, 0);
        c.addView(t, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(t);
    }

    private TextView button(String text, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(11f);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(7), dp(10), dp(7));
        b.setBackground(Theme.glass(22, 12, Theme.ACCENTS[p.accent()], p.darkText(), dens));
        b.setOnClickListener(l);
        b.setClickable(true);
        glassCards.add(b); // 按钮也跟随玻璃参数刷新
        return b;
    }

    private interface Swatch {
        int color(int i);
        boolean selected(int i);
        void pick(int i);
        String name(int i);
    }

    private HorizontalScrollView swatches(int count, final Swatch s) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final View[] dots = new View[count];
        final int[] colors = new int[count];
        for (int i = 0; i < count; i++) {
            final int idx = i;
            colors[i] = s.color(i);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(dp(6), dp(4), dp(6), dp(4));
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(colors[i]);
            if (s.selected(i)) g.setStroke(dp(2), 0xFFFFFFFF);
            dot.setBackground(g);
            dots[i] = dot;
            item.addView(dot, new LinearLayout.LayoutParams(dp(34), dp(34)));
            TextView n = new TextView(this);
            n.setText(s.name(i));
            n.setTextSize(9f);
            n.setGravity(Gravity.CENTER);
            n.setSingleLine(true);
            item.addView(n, new LinearLayout.LayoutParams(-2, -2));
            subTexts.add(n);
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) {
                    s.pick(idx);
                    for (int j = 0; j < dots.length; j++) {
                        GradientDrawable d = new GradientDrawable();
                        d.setShape(GradientDrawable.OVAL);
                        d.setColor(colors[j]);
                        if (s.selected(j)) d.setStroke(dp(2), 0xFFFFFFFF);
                        dots[j].setBackground(d);
                    }
                    applyAll();
                }
            });
            item.setClickable(true);
            row.addView(item);
        }
        hs.addView(row);
        return hs;
    }

    private interface SeekTarget {
        int value();
        void set(int v);
        void changed();
        boolean live();
    }

    private void addSeek(LinearLayout c, final String label, int min, int max, final SeekTarget t) {
        TextView tv = new TextView(this);
        tv.setText(label + " · " + t.value());
        tv.setTextSize(11f);
        c.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(tv);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(t.value() - min);
        sb.setTag(Integer.valueOf(min));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean fromUser) {
                int m = ((Integer) s.getTag());
                t.set(v + m);
                tv.setText(label + " · " + t.value());
                if (t.live()) t.changed();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { t.changed(); }
        });
        c.addView(sb, new LinearLayout.LayoutParams(-1, -2));
    }

    private interface ToggleTarget {
        boolean value();
        void set(boolean v);
        void changed();
    }

    private void addToggle(LinearLayout c, String label, final ToggleTarget t, String on, String off) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11f);
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
        subTexts.add(tv);
        Switch sw = new Switch(this);
        sw.setChecked(t.value());
        sw.setText(t.value() ? on : off);
        sw.setTextSize(10f);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean v) {
                t.set(v);
                t.changed();
            }
        });
        row.addView(sw, new LinearLayout.LayoutParams(-2, -2));
        c.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    // ---------- 数据 ----------

    private interface ListSource { List<Apps.Entry> get(); }

    private final class AppAdapter extends BaseAdapter {
        private final ListSource src;

        AppAdapter(ListSource s) { src = s; }

        @Override public int getCount() { return src.get().size(); }
        @Override public Object getItem(int pos) { return src.get().get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View cv, ViewGroup parent) {
            LinearLayout item;
            ImageView icon;
            TextView label;
            if (cv instanceof LinearLayout && cv.getTag() instanceof Holder) {
                item = (LinearLayout) cv;
                Holder h = (Holder) cv.getTag();
                icon = h.icon;
                label = h.label;
            } else {
                item = new LinearLayout(MainActivity.this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setGravity(Gravity.CENTER_HORIZONTAL);
                item.setPadding(dp(4), dp(6), dp(4), dp(4));
                icon = new ImageView(MainActivity.this);
                label = new TextView(MainActivity.this);
                label.setGravity(Gravity.CENTER);
                label.setSingleLine(true);
                label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                label.setTextSize(10f);
                label.setIncludeFontPadding(false);
                item.addView(icon);
                item.addView(label, new LinearLayout.LayoutParams(-1, -2));
                item.setTag(new Holder(icon, label));
            }
            final Apps.Entry e = src.get().get(pos);
            int size = dp(p.icon());
            icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Apps.icon(MainActivity.this, e, icon);
            label.setText(e.label);
            label.setTextColor(Theme.text(p.darkText()));
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) { Apps.launch(MainActivity.this, e); }
            });
            item.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View x) { showMenu(x, e); return true; }
            });
            return item;
        }
    }

    private static final class Holder {
        final ImageView icon;
        final TextView label;
        Holder(ImageView i, TextView l) { icon = i; label = l; }
    }

    private void reloadApps() {
        new Thread(new Runnable() {
            @Override public void run() {
                final List<Apps.Entry> r = Apps.load(MainActivity.this);
                ui.post(new Runnable() {
                    @Override public void run() {
                        apps = r;
                        if (!p.hasPinned()) p.pinned(Prefs.defaultApps(apps, 8));
                        if (!p.hasDock()) p.dock(Prefs.defaultApps(apps, 5));
                        refreshApps();
                    }
                });
            }
        }, "aurora-apps").start();
    }

    private void refreshApps() {
        List<String> hidden = p.hidden();
        visibleApps = new ArrayList<>();
        for (Apps.Entry e : apps) {
            if (e.pkg.equals(getPackageName())) continue;
            if (!hidden.contains(e.comp)) visibleApps.add(e);
        }
        pinnedApps = resolve(p.pinned());
        dockApps = resolve(p.dock());
        if (pinnedAdapter != null) pinnedAdapter.notifyDataSetChanged();
        rebuildDock();
        filterDrawer();
    }

    private List<Apps.Entry> resolve(List<String> comps) {
        List<Apps.Entry> out = new ArrayList<>();
        for (String c : comps) {
            Apps.Entry e = Apps.find(apps, c);
            if (e != null && !e.pkg.equals(getPackageName())) out.add(e);
        }
        return out;
    }

    private void filterDrawer() {
        String q = searchBox == null ? "" : searchBox.getText().toString().trim().toLowerCase(Locale.ROOT);
        drawerApps = new ArrayList<>();
        for (Apps.Entry e : visibleApps) {
            if (q.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(q)
                    || e.pkg.toLowerCase(Locale.ROOT).contains(q)) drawerApps.add(e);
        }
        if (drawerAdapter != null) drawerAdapter.notifyDataSetChanged();
        if (drawerTitle != null)
            drawerTitle.setText(getString(R.string.drawer_title) + " · " + drawerApps.size());
    }

    private void rebuildDock() {
        if (dockRow == null) return;
        dockRow.removeAllViews();
        int size = dp(p.icon() - 8);
        for (final Apps.Entry e : dockApps) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(dp(4), dp(4), dp(4), dp(2));
            ImageView icon = new ImageView(this);
            icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            Apps.icon(this, e, icon);
            TextView label = new TextView(this);
            label.setText(e.label);
            label.setTextSize(9f);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER);
            label.setTextColor(Theme.text(p.darkText()));
            item.addView(icon);
            item.addView(label, new LinearLayout.LayoutParams(-1, -2));
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) { Apps.launch(MainActivity.this, e); }
            });
            item.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View x) { showMenu(x, e); return true; }
            });
            dockRow.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        if (dockApps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.home_hint);
            empty.setTextSize(10f);
            empty.setTextColor(Theme.sub(p.darkText()));
            empty.setGravity(Gravity.CENTER);
            dockRow.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void showMenu(final View anchor, final Apps.Entry e) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, R.string.menu_open);
        m.getMenu().add(0, 2, 1, p.pinned().contains(e.comp) ? R.string.menu_unpin : R.string.menu_pin);
        m.getMenu().add(0, 3, 2, R.string.menu_dock);
        m.getMenu().add(0, 4, 3, R.string.menu_hide);
        m.getMenu().add(0, 5, 4, R.string.menu_info);
        m.getMenu().add(0, 6, 5, R.string.menu_uninstall);
        m.getMenu().add(0, 7, 6, R.string.sys_set_default);
        m.getMenu().add(0, 8, 7, R.string.sys_back_to_system);
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem item) {
                switch (item.getItemId()) {
                    case 1: Apps.launch(MainActivity.this, e); break;
                    case 2: {
                        List<String> l = p.pinned();
                        if (l.contains(e.comp)) l.remove(e.comp); else l.add(e.comp);
                        p.pinned(l); refreshApps(); break;
                    }
                    case 3: {
                        List<String> l = p.dock();
                        l.remove(e.comp);
                        l.add(0, e.comp);
                        while (l.size() > 5) l.remove(l.size() - 1);
                        p.dock(l); refreshApps(); break;
                    }
                    case 4: {
                        List<String> l = p.hidden();
                        if (!l.contains(e.comp)) l.add(e.comp);
                        p.hidden(l); refreshApps(); break;
                    }
                    case 5: Apps.info(MainActivity.this, e); break;
                    case 6: Apps.uninstall(MainActivity.this, e); break;
                    case 7: SystemLinks.setAsDefault(MainActivity.this); break;
                    case 8: SystemLinks.openHomeChooser(MainActivity.this); break;
                    default: break;
                }
                return true;
            }
        });
        m.show();
    }

    /** 0=主屏 1=Dock 2=隐藏应用 */
    private void pickApps(final int kind) {
        final List<Apps.Entry> all = new ArrayList<>(apps);
        final List<String> cur = kind == 0 ? p.pinned() : (kind == 1 ? p.dock() : p.hidden());
        CharSequence[] names = new CharSequence[all.size()];
        boolean[] checked = new boolean[all.size()];
        for (int i = 0; i < all.size(); i++) {
            names[i] = all.get(i).label;
            checked[i] = cur.contains(all.get(i).comp);
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.select_apps)
                .setMultiChoiceItems(names, checked, new android.content.DialogInterface.OnMultiChoiceClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which, boolean isChecked) {
                        checked[which] = isChecked;
                    }
                })
                .setPositiveButton(R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        List<String> out = new ArrayList<>();
                        for (int i = 0; i < all.size(); i++) if (checked[i]) out.add(all.get(i).comp);
                        if (kind == 1) while (out.size() > 5) out.remove(out.size() - 1);
                        if (kind == 0) p.pinned(out);
                        else if (kind == 1) p.dock(out);
                        else p.hidden(out);
                        refreshApps();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---------- 观感应用 ----------

    private void updateDefaultState() {
        if (defaultStateText == null) return;
        boolean held = SystemLinks.isDefaultHome(this);
        defaultStateText.setText(held ? R.string.sys_state_default : R.string.sys_state_not_default);
    }

    private void applyAll() {
        applyWallpaper();
        applyDimBlur();
        updateGlass();
        updateTextColors();
        pinnedGrid.setNumColumns(p.cols());
        refreshApps();
        updateDefaultState();
    }

    private void updateGlass() {
        int accent = Theme.ACCENTS[p.accent()];
        for (View v : glassCards) {
            boolean btn = v instanceof TextView && !(v instanceof EditText);
            int a = btn ? Math.min(90, p.glass() + 6) : p.glass();
            int corner = btn ? Math.min(p.corner(), 16) : p.corner();
            v.setBackground(Theme.glass(a, corner, accent, p.darkText(), dens));
        }
        if (searchBox != null)
            searchBox.setBackground(Theme.glass(Math.min(60, p.glass() + 10), 12, accent, p.darkText(), dens));
    }

    private void updateTextColors() {
        int fg = Theme.text(p.darkText());
        int sub = Theme.sub(p.darkText());
        for (TextView t : primaryTexts) t.setTextColor(fg);
        for (TextView t : subTexts) t.setTextColor(sub);
        // Dock 条目每次重建，不进长期持有的 subTexts，避免反复开关设置时引用累积
        if (dockRow != null) {
            for (int i = 0; i < dockRow.getChildCount(); i++) {
                View c = dockRow.getChildAt(i);
                if (c instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) c;
                    for (int j = 0; j < g.getChildCount(); j++) {
                        View x = g.getChildAt(j);
                        if (x instanceof TextView) ((TextView) x).setTextColor(fg);
                    }
                } else if (c instanceof TextView) {
                    ((TextView) c).setTextColor(sub);
                }
            }
        }
    }

    private void applyDimBlur() {
        int alpha = (int) (255 * (p.dim() / 100f));
        dim.setBackgroundColor(Color.argb(alpha, 3, 10, 16));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                wall.setRenderEffect(p.blur() > 0
                        ? RenderEffect.createBlurEffect(p.blur(), p.blur(), Shader.TileMode.CLAMP)
                        : null);
            } catch (Throwable ignored) { }
        }
    }

    private void applyWallpaper() {
        final String uri = p.wall();
        if (uri.isEmpty()) {
            wall.setImageDrawable(Theme.gradient(p.theme()));
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    InputStream in = getContentResolver().openInputStream(Uri.parse(uri));
                    if (in != null) { BitmapFactory.decodeStream(in, null, o); in.close(); }
                    int sample = 1;
                    while (o.outWidth / sample > screenW * 2) sample *= 2;
                    BitmapFactory.Options o2 = new BitmapFactory.Options();
                    o2.inSampleSize = sample;
                    o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    InputStream in2 = getContentResolver().openInputStream(Uri.parse(uri));
                    if (in2 == null) throw new java.io.IOException("no stream");
                    final Bitmap b = BitmapFactory.decodeStream(in2, null, o2);
                    in2.close();
                    if (b == null) throw new java.io.IOException("decode failed");
                    ui.post(new Runnable() {
                        @Override public void run() { wall.setImageBitmap(b); }
                    });
                } catch (Throwable t) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            p.wall("");
                            wall.setImageDrawable(Theme.gradient(p.theme()));
                            Toast.makeText(MainActivity.this, R.string.wallpaper_fail, Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }, "aurora-wall").start();
    }

    private void updateClock() {
        if (clockText == null) return;
        Date now = new Date();
        clockText.setText(new SimpleDateFormat("HH:mm", Locale.CHINA).format(now));
        dateText.setText(new SimpleDateFormat("M月d日  EEEE", Locale.CHINA).format(now));
    }

    // ---------- 交互 ----------

    private void openDrawer() {
        closeOverlays();
        // 关键：抽屉与自定义面板是全屏透明层，若不隐藏主屏，时钟/日期/图标/提示文字
        // 会一起透上来造成整屏字叠字。下层只保留壁纸 + 暗化，玻璃卡正好露出壁纸。
        homeLayer.setVisibility(View.GONE);
        drawer.setVisibility(View.VISIBLE);
        if (p.anim()) {
            drawer.setAlpha(0f);
            drawer.setTranslationY(dp(60));
            drawer.animate().alpha(1f).translationY(0f).setDuration(220).start();
        }
        filterDrawer();
    }

    private void openDiy() {
        closeOverlays();
        homeLayer.setVisibility(View.GONE);
        diy.setVisibility(View.VISIBLE);
        if (p.anim()) {
            diy.setAlpha(0f);
            diy.setTranslationY(dp(40));
            diy.animate().alpha(1f).translationY(0f).setDuration(200).start();
        }
    }

    private void closeOverlays() {
        if (drawer != null && drawer.getVisibility() == View.VISIBLE) {
            drawer.animate().cancel();
            drawer.setVisibility(View.GONE);
        }
        if (diy != null && diy.getVisibility() == View.VISIBLE) {
            diy.animate().cancel();
            diy.setVisibility(View.GONE);
        }
        if (homeLayer != null) homeLayer.setVisibility(View.VISIBLE);
        updateDefaultState();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        float rx = ev.getRawX(), ry = ev.getRawY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = rx;
                downY = ry;
                feedDetector = !hitInteractive(root, rx, ry);
                break;
            case MotionEvent.ACTION_UP: {
                float dx = rx - downX, dy = ry - downY;
                if (Math.abs(dy) > dp(80) && Math.abs(dy) > Math.abs(dx) * 1.2f) {
                    if (dy < 0 && drawer.getVisibility() != View.VISIBLE
                            && diy.getVisibility() != View.VISIBLE) openDrawer();
                    else if (dy > 0) closeOverlays();
                }
                break;
            }
            default: break;
        }
        if (feedDetector) detector.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    private static boolean hitInteractive(View v, float rx, float ry) {
        Rect r = new Rect();
        if (v.getVisibility() != View.VISIBLE || !v.getGlobalVisibleRect(r)) return false;
        if (!r.contains((int) rx, (int) ry)) return false;
        if (v.isClickable() || v.isLongClickable() || v instanceof EditText
                || v instanceof SeekBar || v instanceof Switch || v instanceof AbsListView
                || v instanceof HorizontalScrollView || v instanceof ScrollView) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--)
                if (hitInteractive(g.getChildAt(i), rx, ry)) return true;
        }
        return false;
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); closeOverlays(); }

    @Override public void onBackPressed() {
        if (drawer.getVisibility() == View.VISIBLE || diy.getVisibility() == View.VISIBLE) {
            closeOverlays();
            return;
        }
        // HOME 桌面不退出，交回系统
    }

    @Override protected void onResume() {
        super.onResume();
        updateDefaultState();
        updateClock();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 1000L);
    }

    @Override protected void onPause() {
        ui.removeCallbacks(tick);
        super.onPause();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        screenW = getResources().getDisplayMetrics().widthPixels;
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == SystemLinks.REQ_ROLE) {
            updateDefaultState();
            Toast.makeText(this, SystemLinks.isDefaultHome(this)
                    ? R.string.sys_state_default : R.string.sys_state_not_default, Toast.LENGTH_SHORT).show();
            return;
        }
        if (req == REQ_WALL && res == RESULT_OK && data != null && data.getData() != null) {
            try {
                getContentResolver().takePersistableUriPermission(data.getData(),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
                p.wall(data.getData().toString());
                applyWallpaper();
                Toast.makeText(this, R.string.wallpaper_ok, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, R.string.wallpaper_fail, Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override protected void onDestroy() {
        if (receiverOn) { try { unregisterReceiver(packageReceiver); } catch (Throwable ignored) { } }
        ui.removeCallbacks(tick);
        super.onDestroy();
    }
}
