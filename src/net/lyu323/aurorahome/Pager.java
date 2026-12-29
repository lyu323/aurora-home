package net.lyu323.aurorahome;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

/**
 * 极简分页容器：HorizontalScrollView + 固定页宽 + fling/抬手自动吸附到整页。
 * 纯 framework View，无 AndroidX / ViewPager 依赖；子 View 每页宽度必须等于 pageWidth。
 */
public final class Pager extends HorizontalScrollView {

    public interface OnPageChanged { void onPage(int index); }

    private int pageWidth;
    private int current = -1;
    private OnPageChanged cb;
    private boolean snappedByFling;
    private int startPage;

    public Pager(Context c) {
        super(c);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(View.OVER_SCROLL_NEVER);
        setFillViewport(false);
    }

    public void setOnPageChanged(OnPageChanged c) { cb = c; }

    public void pageWidth(int w) { pageWidth = Math.max(1, w); }

    public int pageWidth() { return pageWidth; }

    public int page() { return current < 0 ? 0 : current; }

    public void startPage(int i) { startPage = Math.max(0, i); }

    public int pageCount() {
        if (getChildCount() == 0) return 0;
        View c = getChildAt(0);
        return c instanceof ViewGroup ? ((ViewGroup) c).getChildCount() : 1;
    }

    /** 用固定页宽的子 LinearLayout 重建全部页。 */
    public void setPages(View[] pages) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : pages) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(pageWidth, LayoutParams.MATCH_PARENT);
            row.addView(v, lp);
        }
        removeAllViews();
        addView(row, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        current = -1;
        post(new Runnable() {
            @Override public void run() { goTo(startPage, false); }
        });
    }

    public void goTo(int index, boolean smooth) {
        int max = Math.max(0, pageCount() - 1);
        int i = index < 0 ? 0 : (index > max ? max : index);
        int x = i * pageWidth;
        if (smooth) smoothScrollTo(x, 0); else scrollTo(x, 0);
        report(i);
    }

    @Override
    protected void onScrollChanged(int l, int t, int ol, int ot) {
        super.onScrollChanged(l, t, ol, ot);
        report((l + pageWidth / 2) / pageWidth);
    }

    private void report(int i) {
        if (i == current) return;
        current = i;
        if (cb != null) cb.onPage(i);
    }

    /** 覆盖系统 fling：不自由滑行，直接吸附到相邻整页。 */
    @Override public void fling(int velocityX) {
        if (pageWidth <= 0) { super.fling(0); return; }
        int base = (getScrollX() + pageWidth / 2) / pageWidth;
        int target = velocityX > 350 ? base + 1 : (velocityX < -350 ? base - 1 : base);
        snappedByFling = true;
        goTo(target, true);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) snappedByFling = false;
        boolean r = super.onTouchEvent(ev);
        if (ev.getActionMasked() == MotionEvent.ACTION_UP && !snappedByFling && pageWidth > 0) {
            final int base = (getScrollX() + pageWidth / 2) / pageWidth;
            post(new Runnable() {
                @Override public void run() { goTo(base, true); }
            });
        }
        return r;
    }
}
