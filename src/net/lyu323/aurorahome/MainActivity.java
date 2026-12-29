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
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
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
    private Pager pinnedPager;
    private LinearLayout pageDots;
    private LinearLayout dockRow;
    private LinearLayout dockCard;
    private TextView hintText;
    private TextView drawerTitle;
    private TextView defaultStateText;

    private LinearLayout drawer;
    private Pager drawerPager;
    private LinearLayout drawerDots;
    private EditText searchBox;
    private ScrollView diy;
    private ScrollView diyScroll;

    private final List<View> glassCards = new ArrayList<>();
    private final List<View> leftCards = new ArrayList<>();
    private final List<TextView> leftPrimaries = new ArrayList<>();
    private final List<TextView> leftSubs = new ArrayList<>();
    private final List<TextView> primaryTexts = new ArrayList<>();
    private final List<TextView> subTexts = new ArrayList<>();

    private List<Apps.Entry> apps = new ArrayList<>();
    private List<Apps.Entry> visibleApps = new ArrayList<>();
    private List<Apps.Entry> pinnedApps = new ArrayList<>();
    private List<Apps.Entry> dockApps = new ArrayList<>();
    private List<Apps.Entry> drawerApps = new ArrayList<>();
    private final List<AppAdapter> pinnedAdapters = new ArrayList<>();
    private final List<AppAdapter> drawerAdapters = new ArrayList<>();
    private final List<List<Apps.Entry>> pinnedChunks = new ArrayList<>();
    private final List<List<Apps.Entry>> drawerChunks = new ArrayList<>();

    private final Handler ui = new Handler(Looper.getMainLooper());
    private GestureDetector detector;
    private float downX, downY;
    private boolean feedDetector;
    private float twoFingerStartY;
    private boolean twoFingerDown;
    private boolean twoFingerDone;
    private boolean startInPager;
    private boolean startInScroll;
    private boolean everResumed;
    private boolean horizontalTransition;
    private boolean dragActive;
    private float dragStartY;
    private float drawerDragFrom;
    private int dragHeight;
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
                    showHomeMenu();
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
        if (!SystemLinks.isDefaultHome(this)) showVivoFixDialog();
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

        pinnedPager = new Pager(this);
        pinnedPager.pageWidth(screenW - dp(28));
        pinnedPager.startPage(p.leftScreen() ? 1 : 0);
        v.addView(pinnedPager, new LinearLayout.LayoutParams(-1, 0, 1f));

        pageDots = dotsRow();
        v.addView(pageDots, new LinearLayout.LayoutParams(-1, -2));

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
        dockCard.setOnTouchListener(new View.OnTouchListener() {
            float sx;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) sx = e.getX();
                else if (e.getActionMasked() == MotionEvent.ACTION_UP && sx - e.getX() > dp(90)) {
                    handlePrivacyGesture();
                    return true;
                }
                return false;
            }
        });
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
                if (!drawerApps.isEmpty())
                    launchEntry(drawerApps.get(0), v);
                return true;
            }
        });
        card.addView(searchBox, new LinearLayout.LayoutParams(-1, -2));
        v.addView(card, new LinearLayout.LayoutParams(-1, -2));

        drawerPager = new Pager(this);
        drawerPager.pageWidth(screenW - dp(28));
        v.addView(drawerPager, new LinearLayout.LayoutParams(-1, 0, 1f));
        drawerDots = dotsRow();
        v.addView(drawerDots, new LinearLayout.LayoutParams(-1, -2));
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
            @Override public void onClick(View x) { pickWallpaper(); }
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
                @Override public void onClick(View x) { p.cols(cols); refreshApps(); }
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

        // 交互与手势（v1.3.0）
        LinearLayout cg = card(v, getString(R.string.gesture_title));
        TextView gLb = new TextView(this);
        gLb.setText(R.string.gesture_drawer);
        gLb.setTextSize(11f);
        cg.addView(gLb, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(gLb);
        LinearLayout gRow = new LinearLayout(this);
        gRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] gNames = {getString(R.string.gesture_up), getString(R.string.gesture_lr), getString(R.string.gesture_both)};
        for (int m = 0; m < 3; m++) {
            final int mode = m;
            gRow.addView(button(gNames[m], new View.OnClickListener() {
                @Override public void onClick(View x) {
                    p.gesture(mode);
                    Toast.makeText(MainActivity.this, gNames[mode], Toast.LENGTH_SHORT).show();
                }
            }), new LinearLayout.LayoutParams(0, -2, 1f));
        }
        cg.addView(gRow, new LinearLayout.LayoutParams(-1, -2));
        addToggle(cg, getString(R.string.gesture_pages), new ToggleTarget() {
            @Override public boolean value() { return p.swipePages(); }
            @Override public void set(boolean v) { p.swipePages(v); }
            @Override public void changed() { rebuildPinnedPages(); rebuildDrawerPages(); }
        }, getString(R.string.on), getString(R.string.off));
        addToggle(cg, getString(R.string.gesture_app_anim), new ToggleTarget() {
            @Override public boolean value() { return p.appAnim(); }
            @Override public void set(boolean v) { p.appAnim(v); }
            @Override public void changed() { }
        }, getString(R.string.on), getString(R.string.off));
        TextView sLb = new TextView(this);
        sLb.setText(R.string.sort_title);
        sLb.setTextSize(11f);
        cg.addView(sLb, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(sLb);
        LinearLayout sRow = new LinearLayout(this);
        sRow.setOrientation(LinearLayout.HORIZONTAL);
        sRow.addView(button(getString(R.string.sort_name), new View.OnClickListener() {
            @Override public void onClick(View x) { p.sort(0); refreshApps(); }
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        sRow.addView(button(getString(R.string.sort_recent), new View.OnClickListener() {
            @Override public void onClick(View x) { p.sort(1); refreshApps(); }
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        cg.addView(sRow, new LinearLayout.LayoutParams(-1, -2));
        TextView gh = new TextView(this);
        gh.setText(R.string.gesture_hint);
        gh.setTextSize(10f);
        gh.setLineSpacing(dp(3), 1f);
        cg.addView(gh, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(gh);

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
        // vivo / iQOO 专属：官方要求先开「允许更换桌面」并关「点击主屏键锁定系统桌面」
        LinearLayout cf = card(v, getString(R.string.vivo_fix_title));
        cf.addView(button(getString(R.string.vivo_fix_step1), new View.OnClickListener() {
            @Override public void onClick(View x) { SystemLinks.tryVivoDesktopSettings(MainActivity.this); }
        }), new LinearLayout.LayoutParams(-1, -2));
        cf.addView(button(getString(R.string.vivo_fix_go), new View.OnClickListener() {
            @Override public void onClick(View x) { showVivoFixDialog(); }
        }), new LinearLayout.LayoutParams(-1, -2));
        TextView fh = new TextView(this);
        fh.setText(R.string.vivo_fix_hint);
        fh.setTextSize(10f);
        cf.addView(fh, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(fh);

        // 左屏 / 负一屏
        LinearLayout cl = card(v, getString(R.string.left_title));
        addToggle(cl, getString(R.string.left_toggle), new ToggleTarget() {
            @Override public boolean value() { return p.leftScreen(); }
            @Override public void set(boolean v) { p.leftScreen(v); }
            @Override public void changed() { rebuildPinnedPages(); }
        }, getString(R.string.on), getString(R.string.off));
        cl.addView(button(getString(R.string.left_custom), new View.OnClickListener() {
            @Override public void onClick(View x) { pickApps(3); }
        }), new LinearLayout.LayoutParams(-1, -2));
        cl.addView(button(getString(R.string.vivo_desktop_settings), new View.OnClickListener() {
            @Override public void onClick(View x) { SystemLinks.tryDesktopSettings(MainActivity.this); }
        }), new LinearLayout.LayoutParams(-1, -2));
        TextView lh2 = new TextView(this);
        lh2.setText(R.string.left_hint);
        lh2.setTextSize(10f);
        cl.addView(lh2, new LinearLayout.LayoutParams(-1, -2));
        subTexts.add(lh2);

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
            if (Apps.isFolder(e)) {
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(Theme.withAlpha(Theme.ACCENTS[p.accent()], 70));
                gd.setCornerRadius(p.corner() * 0.7f * dens);
                gd.setStroke(Math.max(1, dp(1)), Theme.withAlpha(Theme.ACCENTS[p.accent()], 190));
                icon.setImageDrawable(gd);
                icon.setPadding(dp(8), dp(8), dp(8), dp(8));
            } else icon.setPadding(0, 0, 0, 0);
            label.setText(e.label);
            label.setTextColor(Theme.text(p.darkText()));
            item.setClickable(true);
            item.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View v, MotionEvent ev) {
                    if (!p.anim()) return false;
                    if (ev.getActionMasked() == MotionEvent.ACTION_DOWN)
                        v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start();
                    else if (ev.getActionMasked() == MotionEvent.ACTION_UP
                            || ev.getActionMasked() == MotionEvent.ACTION_CANCEL)
                        v.animate().scaleX(1f).scaleY(1f).setDuration(140)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f)).start();
                    return false;
                }
            });
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) {
                    launchEntry(e, x);
                }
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
        if (p.sort() == 1) {
            Collections.sort(visibleApps, new Comparator<Apps.Entry>() {
                @Override public int compare(Apps.Entry a, Apps.Entry b) {
                    return a.installed == b.installed ? a.label.compareToIgnoreCase(b.label)
                            : (a.installed > b.installed ? -1 : 1);
                }
            });
        }
        pinnedApps = resolve(p.pinned());
        dockApps = resolve(p.dock());
        rebuildDock();
        rebuildPinnedPages();
        filterDrawer();
    }

    private List<Apps.Entry> resolve(List<String> comps) {
        List<Apps.Entry> out = new ArrayList<>();
        for (String c : comps) {
            if (c != null && c.startsWith("folder:")) {
                String[] f = p.folder(c.substring("folder:".length()));
                if (f != null) out.add(Apps.folder(f[0], f[1]));
                continue;
            }
            Apps.Entry e = Apps.find(apps, c);
            if (e != null && !e.pkg.equals(getPackageName())) out.add(e);
        }
        return out;
    }

    /** 统一启动入口：虚拟文件夹弹面板，真实应用走系统缩放展开动画。 */
    private void launchEntry(Apps.Entry e, View source) {
        if (e == null) return;
        if (Apps.isFolder(e)) { openFolder(Apps.folderId(e)); return; }
        Apps.launch(this, e, p.appAnim() ? source : null);
    }

    private void filterDrawer() {
        String q = searchBox == null ? "" : searchBox.getText().toString().trim().toLowerCase(Locale.ROOT);
        drawerApps = new ArrayList<>();
        for (Apps.Entry e : visibleApps) {
            if (q.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(q)
                    || e.pkg.toLowerCase(Locale.ROOT).contains(q)) drawerApps.add(e);
        }
        rebuildDrawerPages();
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
                @Override public void onClick(View x) { launchEntry(e, x); }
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
        m.getMenu().add(0, 9, 8, R.string.batch_title);
        m.getMenu().add(0, 10, 9, Apps.isFolder(e) ? R.string.folder_dissolve : R.string.folder_create);
        if (!Apps.isFolder(e)) {
            m.getMenu().add(0, 11, 10, R.string.page_prev);
            m.getMenu().add(0, 12, 11, R.string.page_next);
        }
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem item) {
                switch (item.getItemId()) {
                    case 1: launchEntry(e, anchor); break;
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
                    case 5: if (!Apps.isFolder(e)) Apps.info(MainActivity.this, e); break;
                    case 6: if (!Apps.isFolder(e)) Apps.uninstall(MainActivity.this, e); break;
                    case 7: SystemLinks.setAsDefault(MainActivity.this); break;
                    case 8: SystemLinks.openHomeChooser(MainActivity.this); break;
                    case 9: showBatchPicker(); break;
                    case 10:
                        if (Apps.isFolder(e)) { p.removeFolder(Apps.folderId(e)); refreshApps(); }
                        else createFolderWith(new ArrayList<>(java.util.Collections.singletonList(e.comp)));
                        break;
                    case 11: movePage(e, -1); break;
                    case 12: movePage(e, 1); break;
                    default: break;
                }
                return true;
            }
        });
        m.show();
    }

    private void pickWallpaper() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQ_WALL);
        } catch (Throwable ignored) { }
    }

    // ---------- 分页 / 左屏 / 系统修复 ----------

    /** 左屏卡：单独登记，重建时清空，避免滑杆反复刷新导致引用无限累积。 */
    private LinearLayout leftCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(12), dp(10), dp(12), dp(10));
        leftCards.add(c);
        return c;
    }

    private LinearLayout dotsRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER);
        r.setPadding(0, dp(4), 0, dp(4));
        return r;
    }

    /** 复用圆点 View：切页时只改颜色/大小，不 removeAllViews + new，避免 GC 卡顿。 */
    private void updateDots(LinearLayout row, final Pager pager, int count, int current) {
        if (row == null) return;
        if (row.getChildCount() != count) {
            row.removeAllViews();
            int accent = Theme.ACCENTS[p.accent()];
            for (int i = 0; i < count; i++) {
                final int idx = i;
                View d = new View(this);
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(Theme.withAlpha(accent, 90));
                d.setBackground(g);
                int s = dp(5);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
                lp.leftMargin = dp(4);
                lp.rightMargin = dp(4);
                d.setClickable(true);
                d.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View x) { pager.goTo(idx, true); }
                });
                row.addView(d, lp);
            }
        }
        int accent = Theme.ACCENTS[p.accent()];
        for (int i = 0; i < row.getChildCount(); i++) {
            View d = row.getChildAt(i);
            boolean on = i == current;
            GradientDrawable g = (GradientDrawable) d.getBackground();
            g.setColor(on ? accent : Theme.withAlpha(accent, 90));
            int s = on ? dp(7) : dp(5);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) d.getLayoutParams();
            if (lp.width != s) { lp.width = s; lp.height = s; d.setLayoutParams(lp); }
        }
    }

    private View emptyPage(String text) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(20), dp(20), dp(20), dp(20));
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13f);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(Theme.text(p.darkText()));
        v.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }

    private static <T> List<List<T>> chunks(List<T> src, int n) {
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < src.size(); i += n)
            out.add(new ArrayList<T>(src.subList(i, Math.min(src.size(), i + n))));
        return out;
    }

    private GridView makeGrid(int cols, final List<Apps.Entry> data) {
        GridView g = new GridView(this);
        g.setNumColumns(cols);
        g.setVerticalSpacing(dp(8));
        g.setHorizontalSpacing(dp(4));
        g.setSelector(android.R.color.transparent);
        g.setClipToPadding(false);
        g.setPadding(0, dp(12), 0, dp(6));
        g.setAdapter(new AppAdapter(new ListSource() {
            @Override public List<Apps.Entry> get() { return data; }
        }));
        return g;
    }

    private void rebuildPinnedPages() {
        if (pinnedPager == null) return;
        pinnedChunks.clear();
        pinnedAdapters.clear();
        int per = Math.max(1, p.cols() * 4);
        List<View> pages = new ArrayList<>();
        if (p.leftScreen()) pages.add(buildLeftScreen());
        List<List<Apps.Entry>> cs = chunks(pinnedApps, per);
        if (cs.isEmpty()) cs.add(new ArrayList<Apps.Entry>());
        for (List<Apps.Entry> c : cs) {
            pinnedChunks.add(c);
            GridView g = makeGrid(p.cols(), c);
            pinnedAdapters.add((AppAdapter) g.getAdapter());
            pages.add(g);
        }
        pinnedPager.setSwipeEnabled(p.swipePages());
        pinnedPager.setAnimatePages(p.anim());
        if (p.leftScreen()) pinnedPager.startPage(1);
        pinnedPager.setOnPageChanged(new Pager.OnPageChanged() {
            @Override public void onPage(int i) { updateDots(pageDots, pinnedPager, pinnedPager.pageCount(), i); }
        });
        pinnedPager.setOnEdge(new Pager.OnEdge() {
            @Override public void onEdge(int dir) {
                int mode = p.gesture();
                if (dir < 0 && (mode == 1 || mode == 2)
                        && drawer.getVisibility() != View.VISIBLE
                        && diy.getVisibility() != View.VISIBLE) openDrawer(true);
            }
        });
        pinnedPager.setPages(pages.toArray(new View[0]));
        updateDots(pageDots, pinnedPager, pages.size(), p.leftScreen() ? 1 : 0);
    }

    private void rebuildDrawerPages() {
        if (drawerPager == null) return;
        drawerChunks.clear();
        drawerAdapters.clear();
        List<List<Apps.Entry>> cs = chunks(drawerApps, 20);
        List<View> pages = new ArrayList<>();
        if (cs.isEmpty()) {
            pages.add(emptyPage(getString(R.string.drawer_empty)));
        } else {
            for (List<Apps.Entry> c : cs) {
                drawerChunks.add(c);
                GridView g = makeGrid(4, c);
                drawerAdapters.add((AppAdapter) g.getAdapter());
                pages.add(g);
            }
        }
        drawerPager.setSwipeEnabled(p.swipePages());
        drawerPager.setAnimatePages(p.anim());
        drawerPager.resetTo(0);
        drawerPager.setOnPageChanged(new Pager.OnPageChanged() {
            @Override public void onPage(int i) { updateDots(drawerDots, drawerPager, drawerPager.pageCount(), i); }
        });
        drawerPager.setOnEdge(new Pager.OnEdge() {
            @Override public void onEdge(int dir) {
                if (dir > 0 && (p.gesture() == 1 || p.gesture() == 2)) {
                    horizontalTransition = true;
                    closeOverlays();
                }
            }
        });
        drawerPager.setPages(pages.toArray(new View[0]));
        updateDots(drawerDots, drawerPager, pages.size(), 0);
    }

    /** Aurora 自带左屏（仿负一屏）：搜索、日期、快捷应用、系统入口。非系统智慧桌面。 */
    /** 现代极简左屏：大标题层次、胶囊搜索、圆角图标底、分区细线、横滑 chip。 */
    private View buildLeftScreen() {
        leftCards.clear();
        leftPrimaries.clear();
        leftSubs.clear();
        ScrollView sv = new ScrollView(this);
        GradientDrawable scrim = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x08031010, 0x33031010});
        sv.setBackground(scrim);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(10), dp(6), dp(10), dp(20));
        sv.addView(v, new ScrollView.LayoutParams(-1, -2));

        // 顶部：小标签 + 问候大标题 + 日期细字
        TextView tag = new TextView(this);
        tag.setText(R.string.left_tag);
        tag.setTextSize(9f);
        tag.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tag.setLetterSpacing(0.18f);
        tag.setTextColor(Theme.ACCENTS[p.accent()]);
        v.addView(tag, new LinearLayout.LayoutParams(-1, -2));
        TextView greet = new TextView(this);
        greet.setText(greeting());
        greet.setTextSize(28f);
        greet.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        greet.setIncludeFontPadding(false);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
        gl.topMargin = dp(4);
        v.addView(greet, gl);
        leftPrimaries.add(greet);
        TextView dateLine = new TextView(this);
        dateLine.setText(new SimpleDateFormat("M月d日  EEEE  ·  HH:mm", Locale.CHINA).format(new Date()));
        dateLine.setTextSize(11f);
        dateLine.setLetterSpacing(0.04f);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
        dl.topMargin = dp(2);
        v.addView(dateLine, dl);
        leftSubs.add(dateLine);

        // 胶囊搜索条
        TextView search = new TextView(this);
        search.setText(R.string.left_search);
        search.setTextSize(12f);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setPadding(dp(16), dp(11), dp(16), dp(11));
        search.setBackground(Theme.glass(Math.min(70, p.glass() + 8), 999,
                Theme.ACCENTS[p.accent()], p.darkText(), dens));
        search.setTextColor(Theme.sub(p.darkText()));
        search.setClickable(true);
        search.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View x) { openDrawer(); if (searchBox != null) searchBox.requestFocus(); }
        });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = dp(16);
        v.addView(search, sl);

        // 快捷应用
        LinearLayout quick = leftCard();
        quick.addView(sectionTitle(getString(R.string.left_quick)), new LinearLayout.LayoutParams(-1, -2));
        List<String> chosen = p.leftApps();
        List<Apps.Entry> qe = new ArrayList<>();
        for (String c : chosen) { Apps.Entry e = Apps.find(apps, c); if (e != null) qe.add(e); }
        if (qe.isEmpty()) qe.addAll(visibleApps.subList(0, Math.min(10, visibleApps.size())));
        while (qe.size() > 10) qe.remove(qe.size() - 1);
        List<List<Apps.Entry>> rows = chunks(qe, 5);
        if (rows.isEmpty()) rows.add(new ArrayList<Apps.Entry>());
        for (List<Apps.Entry> row : rows) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (final Apps.Entry e : row) {
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setGravity(Gravity.CENTER_HORIZONTAL);
                item.setPadding(dp(2), dp(8), dp(2), dp(4));
                ImageView ic = new ImageView(this);
                int s = dp(p.icon() - 10);
                ic.setLayoutParams(new LinearLayout.LayoutParams(s, s));
                ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int pad = dp(5);
                ic.setPadding(pad, pad, pad, pad);
                GradientDrawable ib = new GradientDrawable();
                ib.setColor(Theme.withAlpha(Theme.ACCENTS[p.accent()], 34));
                ib.setCornerRadius(p.corner() * 0.55f * dens);
                ic.setBackground(ib);
                Apps.icon(this, e, ic);
                if (Apps.isFolder(e)) {
                    GradientDrawable gd = new GradientDrawable();
                    gd.setColor(Theme.withAlpha(Theme.ACCENTS[p.accent()], 70));
                    gd.setCornerRadius(p.corner() * 0.7f * dens);
                    ic.setImageDrawable(gd);
                }
                TextView lb = new TextView(this);
                lb.setText(e.label);
                lb.setTextSize(9f);
                lb.setSingleLine(true);
                lb.setEllipsize(android.text.TextUtils.TruncateAt.END);
                lb.setGravity(Gravity.CENTER);
                lb.setTextColor(Theme.sub(p.darkText()));
                leftSubs.add(lb);
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
                ll.topMargin = dp(5);
                item.addView(ic);
                item.addView(lb, ll);
                item.setClickable(true);
                item.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View x) { launchEntry(e, x); }
                });
                r.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            quick.addView(r, new LinearLayout.LayoutParams(-1, -2));
        }
        quick.addView(chip(getString(R.string.left_custom), new View.OnClickListener() {
            @Override public void onClick(View x) { pickApps(3); }
        }), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams ql = new LinearLayout.LayoutParams(-1, -2);
        ql.topMargin = dp(14);
        v.addView(quick, ql);

        // 系统入口：横滑 chip 行，缩短纵向长度
        LinearLayout sys = leftCard();
        sys.addView(sectionTitle(getString(R.string.left_system)), new LinearLayout.LayoutParams(-1, -2));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(chip(getString(R.string.sys_privacy), new View.OnClickListener() {
            @Override public void onClick(View x) { handlePrivacyGesture(); }
        }));
        chips.addView(chip(getString(R.string.sys_back_to_system), new View.OnClickListener() {
            @Override public void onClick(View x) { SystemLinks.openHomeChooser(MainActivity.this); }
        }));
        chips.addView(chip(getString(R.string.vivo_desktop_settings), new View.OnClickListener() {
            @Override public void onClick(View x) { SystemLinks.tryDesktopSettings(MainActivity.this); }
        }));
        hs.addView(chips, new HorizontalScrollView.LayoutParams(-2, -2));
        sys.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        TextView lh = new TextView(this);
        lh.setText(R.string.left_hint);
        lh.setTextSize(10f);
        lh.setLineSpacing(dp(3), 1f);
        lh.setAlpha(0.78f);
        LinearLayout.LayoutParams lhp = new LinearLayout.LayoutParams(-1, -2);
        lhp.topMargin = dp(10);
        sys.addView(lh, lhp);
        leftSubs.add(lh);
        LinearLayout.LayoutParams yl = new LinearLayout.LayoutParams(-1, -2);
        yl.topMargin = dp(14);
        v.addView(sys, yl);
        return sv;
    }

    private String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return getString(h < 6 ? R.string.greet_night : (h < 12 ? R.string.greet_morning
                : (h < 18 ? R.string.greet_afternoon : R.string.greet_evening)));
    }

    private View sectionTitle(String text) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11f);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setLetterSpacing(0.08f);
        r.addView(t, new LinearLayout.LayoutParams(-2, -2));
        leftPrimaries.add(t);
        View line = new View(this);
        line.setBackgroundColor(Theme.withAlpha(Theme.ACCENTS[p.accent()], 70));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Math.max(1, dp(1)));
        lp.leftMargin = dp(10);
        r.addView(line, lp);
        return r;
    }

    private TextView chip(String text, View.OnClickListener l) {
        TextView c = new TextView(this);
        c.setText(text);
        c.setTextSize(10f);
        c.setGravity(Gravity.CENTER);
        c.setSingleLine(true);
        c.setPadding(dp(13), dp(8), dp(13), dp(8));
        c.setBackground(Theme.glass(Math.min(70, p.glass() + 10), 999,
                Theme.ACCENTS[p.accent()], p.darkText(), dens));
        c.setTextColor(Theme.text(p.darkText()));
        c.setClickable(true);
        c.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        lp.topMargin = dp(9);
        c.setLayoutParams(lp);
        return c;
    }

    /** vivo 官方前置步骤：不照做的话，按 Home / 划出最近任务会被系统拉回系统桌面。 */
    private void showVivoFixDialog() {
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.vivo_fix_title)
                .setMessage(R.string.vivo_fix_steps)
                .setPositiveButton(R.string.vivo_fix_go, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        SystemLinks.tryVivoDesktopSettings(MainActivity.this);
                    }
                })
                .setNeutralButton(R.string.sys_set_default, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        SystemLinks.setAsDefault(MainActivity.this);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---------- 桌面文件夹 / 批量选择 / 跨页移动 ----------

    private void openFolder(final String id) {
        final String[] f = p.folder(id);
        if (f == null) return;
        final List<Apps.Entry> members = resolve(p.folderComps(id));
        CharSequence[] names = new CharSequence[members.size()];
        for (int i = 0; i < members.size(); i++) names[i] = members.get(i).label;
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this)
                .setTitle(f[1])
                .setItems(names, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        if (w >= 0 && w < members.size()) launchEntry(members.get(w), null);
                    }
                })
                .setPositiveButton(R.string.folder_add, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) { showAddToFolder(id); }
                })
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.folder_dissolve, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        p.removeFolder(id);
                        refreshApps();
                    }
                });
        b.show();
    }

    private void showAddToFolder(final String id) {
        final List<String> has = p.folderComps(id);
        final List<Apps.Entry> all = new ArrayList<>();
        for (Apps.Entry e : visibleApps) if (!has.contains(e.comp)) all.add(e);
        CharSequence[] names = new CharSequence[all.size()];
        for (int i = 0; i < all.size(); i++) names[i] = all.get(i).label;
        final boolean[] checked = new boolean[all.size()];
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.folder_add)
                .setMultiChoiceItems(names, checked,
                        new android.content.DialogInterface.OnMultiChoiceClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w, boolean on) {
                                checked[w] = on;
                            }
                        })
                .setPositiveButton(R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        List<String> comps = new ArrayList<>(has);
                        for (int i = 0; i < checked.length; i++)
                            if (checked[i] && !comps.contains(all.get(i).comp)) comps.add(all.get(i).comp);
                        String[] f = p.folder(id);
                        p.putFolder(id, f == null ? "文件夹" : f[1], comps);
                        List<String> pin = p.pinned();
                        for (String c : comps) pin.remove(c);
                        p.pinned(pin);
                        refreshApps();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void createFolderWith(List<String> comps) {
        if (comps == null || comps.isEmpty()) return;
        String id = p.newFolderId();
        p.putFolder(id, getString(R.string.folder_default) + " " + id.substring(1), comps);
        List<String> pin = p.pinned();
        for (String c : comps) pin.remove(c);
        if (!pin.contains("folder:" + id)) pin.add("folder:" + id);
        p.pinned(pin);
        refreshApps();
        Toast.makeText(this, R.string.folder_created, Toast.LENGTH_SHORT).show();
    }

    /** 对应系统桌面的「批量选择图标」：勾选多个应用后一次性操作。 */
    private void showBatchPicker() {
        final List<Apps.Entry> all = new ArrayList<>(visibleApps);
        CharSequence[] names = new CharSequence[all.size()];
        for (int i = 0; i < all.size(); i++) names[i] = all.get(i).label;
        final boolean[] checked = new boolean[all.size()];
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.batch_title)
                .setMultiChoiceItems(names, checked,
                        new android.content.DialogInterface.OnMultiChoiceClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w, boolean on) {
                                checked[w] = on;
                            }
                        })
                .setPositiveButton(R.string.batch_next, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        final List<String> comps = new ArrayList<>();
                        for (int i = 0; i < checked.length; i++) if (checked[i]) comps.add(all.get(i).comp);
                        if (!comps.isEmpty()) showBatchAction(comps);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showBatchAction(final List<String> comps) {
        final String[] ops = {
                getString(R.string.batch_pin), getString(R.string.batch_dock),
                getString(R.string.batch_hide), getString(R.string.batch_folder),
        };
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.batch_action) + " · " + comps.size())
                .setItems(ops, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        List<String> l;
                        switch (w) {
                            case 0:
                                l = p.pinned();
                                for (String c : comps) if (!l.contains(c)) l.add(c);
                                p.pinned(l);
                                break;
                            case 1:
                                l = p.dock();
                                for (String c : comps) { l.remove(c); l.add(0, c); }
                                while (l.size() > 5) l.remove(l.size() - 1);
                                p.dock(l);
                                break;
                            case 2:
                                l = p.hidden();
                                for (String c : comps) if (!l.contains(c)) l.add(c);
                                p.hidden(l);
                                break;
                            case 3:
                                createFolderWith(comps);
                                return;
                            default: return;
                        }
                        refreshApps();
                        Toast.makeText(MainActivity.this, R.string.batch_done, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** 对应系统桌面的「长按拖动缩略图可调整页面顺序」：把图标搬到相邻页。 */
    private void movePage(Apps.Entry e, int dir) {
        List<String> l = p.pinned();
        int idx = l.indexOf(e.comp);
        if (idx < 0) return;
        int per = Math.max(1, p.cols() * 4);
        int to = idx + dir * per;
        if (to < 0) to = 0;
        if (to > l.size() - 1) to = l.size() - 1;
        if (to == idx) return;
        l.remove(idx);
        l.add(to, e.comp);
        p.pinned(l);
        refreshApps();
        Toast.makeText(this, dir < 0 ? R.string.page_prev : R.string.page_next, Toast.LENGTH_SHORT).show();
    }


    /** 长按空白处：现代桌面该有的快捷菜单，不再是直接跳自定义页。 */
    private void showHomeMenu() {
        final String[] items = {
                getString(R.string.menu_theme),
                getString(R.string.diy_wallpaper),
                getString(R.string.vivo_desktop_settings),
                getString(R.string.sys_back_to_system),
                getString(R.string.sys_set_default),
                getString(R.string.batch_title),
        };
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.home_menu_title)
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        switch (w) {
                            case 0: openDiy(); break;
                            case 1: pickWallpaper(); break;
                            case 2: SystemLinks.tryDesktopSettings(MainActivity.this); break;
                            case 3: SystemLinks.openHomeChooser(MainActivity.this); break;
                            case 4: SystemLinks.setAsDefault(MainActivity.this); break;
                            case 5: showBatchPicker(); break;
                            default: break;
                        }
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** 原子隐私系统入口：探测失败时给官方手势/路径提示，不伪装实现。 */
    private void handlePrivacyGesture() {
        if (!SystemLinks.tryPrivacySpace(this))
            Toast.makeText(this, R.string.sys_privacy_hint, Toast.LENGTH_LONG).show();
    }

    /** 0=主屏 1=Dock 2=隐藏应用 3=左屏快捷 */
    private void pickApps(final int kind) {
        final List<Apps.Entry> all = new ArrayList<>(apps);
        final List<String> cur = kind == 0 ? p.pinned()
                : (kind == 1 ? p.dock() : (kind == 2 ? p.hidden() : p.leftApps()));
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
                        if (kind == 3) while (out.size() > 10) out.remove(out.size() - 1);
                        if (kind == 0) p.pinned(out);
                        else if (kind == 1) p.dock(out);
                        else if (kind == 2) p.hidden(out);
                        else p.leftApps(out);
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
        for (View v : leftCards)
            v.setBackground(Theme.glass(Math.min(80, p.glass() + 4),
                    p.corner() + 6, accent, p.darkText(), dens));
    }

    private void updateTextColors() {
        int fg = Theme.text(p.darkText());
        int sub = Theme.sub(p.darkText());
        for (TextView t : primaryTexts) t.setTextColor(fg);
        for (TextView t : subTexts) t.setTextColor(sub);
        int sh = p.darkText() ? 0x33FFFFFF : 0x66000000;
        for (TextView t : leftPrimaries) {
            t.setTextColor(fg);
            t.setShadowLayer(dp(1.2f), 0, dp(1f), sh);
        }
        for (TextView t : leftSubs) {
            t.setTextColor(sub);
            t.setShadowLayer(dp(1f), 0, dp(1f), sh);
        }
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

    // ---------- 统一动效（GPU 合成层，不触发子 View 重绘） ----------

    /**
     * v1.4.0：不再把整层 alpha 从 0 拉到 1，也不做 scale —— 那会让整屏图标在
     * 每次切页/进出场时集体「闪一下」。只做纯位移（必要时轻微 0.94→1 的 alpha），
     * 始终是硬件层 translation，由合成器插值，不重绘任何子 View。
     */
    private void animateOverlayIn(View v, float fromY, long dur) {
        if (!p.anim()) { resetOverlay(v); return; }
        v.animate().cancel();
        v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        v.setAlpha(0.9f);
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.setTranslationY(horizontalTransition ? 0f : fromY);
        v.setTranslationX(horizontalTransition ? dp(64) : 0f);
        v.animate().alpha(1f).translationY(0f).translationX(0f)
                .setDuration(dur)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .withEndAction(new Runnable() {
                    @Override public void run() { v.setLayerType(View.LAYER_TYPE_NONE, null); }
                }).start();
    }

    private void animateOverlayOut(final View v) {
        if (!p.anim()) { v.setVisibility(View.GONE); resetOverlay(v); return; }
        v.animate().cancel();
        v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        v.animate().alpha(0.92f)
                .translationY(horizontalTransition ? 0f : dp(26))
                .translationX(horizontalTransition ? dp(48) : 0f)
                .setDuration(170)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.2f))
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        v.setVisibility(View.GONE);
                        resetOverlay(v);
                        v.setLayerType(View.LAYER_TYPE_NONE, null);
                    }
                }).start();
    }

    private void resetOverlay(View v) {
        if (v == null) return;
        v.setAlpha(1f);
        v.setTranslationY(0f);
        v.setTranslationX(0f);
        v.setScaleX(1f);
        v.setScaleY(1f);
    }

    /** 拖拽结束后的弹性吸附：只动画 translation，不碰 alpha。 */
    private void settleOverlay(final View v, float from, float to, final boolean show) {
        v.animate().cancel();
        v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        v.setTranslationY(from);
        v.animate().translationY(to).setDuration(230)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (!show) v.setVisibility(View.GONE);
                        resetOverlay(v);
                        v.setLayerType(View.LAYER_TYPE_NONE, null);
                    }
                }).start();
    }

    private void animateHomeIn() {
        if (!p.anim() || homeLayer == null) return;
        homeLayer.animate().cancel();
        // 只做极轻的缩放，不改 alpha：从应用返回时不会看到整屏图标闪一下
        homeLayer.setAlpha(1f);
        homeLayer.setScaleX(1.012f);
        homeLayer.setScaleY(1.012f);
        homeLayer.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f)).start();
    }

    private void openDrawer() { openDrawer(false); }

    private void openDrawer(boolean horizontal) {
        horizontalTransition = horizontal;
        closeOverlays(false);
        // 关键：抽屉与自定义面板是全屏透明层，若不隐藏主屏，时钟/日期/图标/提示文字
        // 会一起透上来造成整屏字叠字。下层只保留壁纸 + 暗化，玻璃卡正好露出壁纸。
        homeLayer.setVisibility(View.GONE);
        drawer.setVisibility(View.VISIBLE);
        animateOverlayIn(drawer, dp(52), 260);
        if (drawerPager != null) drawerPager.goTo(0, false);
        filterDrawer();
    }

    private void openDiy() {
        horizontalTransition = false;
        closeOverlays(false);
        homeLayer.setVisibility(View.GONE);
        diy.setVisibility(View.VISIBLE);
        animateOverlayIn(diy, dp(36), 240);
    }

    private void closeOverlays() { closeOverlays(true); }

    private void closeOverlays(boolean animated) {
        if (drawer != null && drawer.getVisibility() == View.VISIBLE) {
            if (animated) animateOverlayOut(drawer);
            else { drawer.animate().cancel(); drawer.setVisibility(View.GONE); }
        }
        if (diy != null && diy.getVisibility() == View.VISIBLE) {
            if (animated) animateOverlayOut(diy);
            else { diy.animate().cancel(); diy.setVisibility(View.GONE); }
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
                dragStartY = ry;
                dragActive = false;
                dragHeight = root.getHeight() > 0 ? root.getHeight()
                        : getResources().getDisplayMetrics().heightPixels;
                twoFingerDown = false;
                twoFingerDone = false;
                startInPager = inside(pinnedPager, rx, ry) || inside(drawerPager, rx, ry);
                startInScroll = hitScrollable(root, rx, ry);
                feedDetector = !hitInteractive(root, rx, ry) && !startInScroll;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (ev.getPointerCount() >= 2) {
                    twoFingerStartY = ev.getY(0);
                    twoFingerDown = true;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                // vivo 官方「桌面双指上滑」唤起原子隐私系统；消费掉双指序列避免分页乱滑
                if (twoFingerDown && ev.getPointerCount() >= 2) {
                    if (!twoFingerDone && twoFingerStartY - ev.getY(0) > dp(100)) {
                        twoFingerDone = true;
                        handlePrivacyGesture();
                    }
                    return true;
                }

                // ① 抽屉跟手拖拽：手指走多少，抽屉就跟着走多少（GPU 合成层 translation）
                if (dragActive) {
                    float ty = clamp(drawerDragFrom + (ry - dragStartY), 0f, (float) dragHeight);
                    drawer.setTranslationY(ty);
                    return true;
                }
                float mdy = ry - dragStartY;
                boolean overlaysNow = drawer.getVisibility() == View.VISIBLE
                        || diy.getVisibility() == View.VISIBLE;
                boolean upOk = (p.gesture() == 0 || p.gesture() == 2) && mdy < -dp(24)
                        && feedDetector && !startInScroll && !isLeftScreenVisible()
                        && !overlaysNow;
                boolean downOk = mdy > dp(24) && drawer.getVisibility() == View.VISIBLE;
                if (upOk || downOk) {
                    horizontalTransition = false;
                    dragActive = true;
                    drawer.animate().cancel();
                    drawerDragFrom = upOk ? dragHeight : 0f;
                    if (upOk) {
                        homeLayer.setVisibility(View.GONE);
                        drawer.setVisibility(View.VISIBLE);
                        resetOverlay(drawer);
                        drawer.setAlpha(1f);
                        drawer.setTranslationY((float) dragHeight);
                        if (drawerPager != null) drawerPager.goTo(0, false);
                        filterDrawer(); // 只在拖拽开始时算一次，不在每帧重算列表
                    }
                    drawer.setTranslationY(clamp(drawerDragFrom + mdy, 0f, (float) dragHeight));
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP: {
                if (twoFingerDone) { twoFingerDown = false; return true; }
                // ② 拖拽抬手：按位置弹性吸附，全程不重建列表、不改 alpha
                if (dragActive) {
                    dragActive = false;
                    float cur = drawer.getTranslationY();
                    boolean show = cur < dragHeight * 0.48f;
                    settleOverlay(drawer, cur, show ? 0f : (float) dragHeight, show);
                    if (!show) homeLayer.setVisibility(View.VISIBLE);
                    updateDefaultState();
                    return true;
                }
                float dx = rx - downX, dy = ry - downY;
                boolean overlays = drawer.getVisibility() == View.VISIBLE
                        || diy.getVisibility() == View.VISIBLE;
                int mode = p.gesture();
                boolean horiz = Math.abs(dx) > dp(95) && Math.abs(dx) > Math.abs(dy) * 1.3f;
                boolean vert = Math.abs(dy) > dp(80) && Math.abs(dy) > Math.abs(dx) * 1.2f;

                // ③ 水平：只有起点不在 Pager / ScrollView 内才用于「主屏↔抽屉」切换
                if (horiz && (mode == 1 || mode == 2) && !startInPager && !startInScroll) {
                    if (dx < 0 && !overlays) openDrawer(true);
                    else if (dx > 0 && drawer.getVisibility() == View.VISIBLE) {
                        horizontalTransition = true;
                        closeOverlays();
                    }
                    break;
                }

                // ④ 垂直兜底：上划开抽屉已由拖拽接管；这里只处理面板下滑关闭。
                //    左屏 / 滚动容器内的上划只滚内容，不再误开全部应用。
                if (vert && feedDetector && !startInScroll && !isLeftScreenVisible()
                        && dy > 0 && overlays) closeOverlays();
                break;
            }
            default: break;
        }
        if (feedDetector) detector.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static boolean inside(View v, float rx, float ry) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        Rect r = new Rect();
        return v.getGlobalVisibleRect(r) && r.contains((int) rx, (int) ry);
    }

    /** 起点是否落在可滚动容器（左屏 ScrollView、DIY ScrollView）内。 */
    private static boolean hitScrollable(View v, float rx, float ry) {
        Rect r = new Rect();
        if (v.getVisibility() != View.VISIBLE || !v.getGlobalVisibleRect(r)) return false;
        if (!r.contains((int) rx, (int) ry)) return false;
        if (v instanceof ScrollView) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--)
                if (hitScrollable(g.getChildAt(i), rx, ry)) return true;
        }
        return false;
    }

    private boolean isLeftScreenVisible() {
        return homeLayer != null && homeLayer.getVisibility() == View.VISIBLE
                && p.leftScreen() && pinnedPager != null && pinnedPager.page() == 0;
    }

    private static boolean hitInteractive(View v, float rx, float ry) {
        Rect r = new Rect();
        if (v.getVisibility() != View.VISIBLE || !v.getGlobalVisibleRect(r)) return false;
        if (!r.contains((int) rx, (int) ry)) return false;
        // 不把 AbsListView / HorizontalScrollView 整体判为交互区：
        // 否则主屏图标网格与分页容器会吞掉长按，导致「长按空白处自定义」失效。
        if (v.isClickable() || v.isLongClickable() || v instanceof EditText
                || v instanceof SeekBar || v instanceof Switch || v instanceof ScrollView) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--)
                if (hitInteractive(g.getChildAt(i), rx, ry)) return true;
        }
        return false;
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        closeOverlays(false);
        animateHomeIn();
    }

    @Override public void onBackPressed() {
        if (drawer.getVisibility() == View.VISIBLE || diy.getVisibility() == View.VISIBLE) {
            horizontalTransition = false;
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
        if (everResumed) animateHomeIn();
        everResumed = true;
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
