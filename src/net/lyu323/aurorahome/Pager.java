package net.lyu323.aurorahome;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

/**
 * 极简分页容器：HorizontalScrollView + 固定页宽 + 抬手/fling 自动吸附到整页。
 * v1.3.0：自绘 ValueAnimator 吸附（DecelerateInterpolator，GPU 合成层只改 scrollX）、
 * 切页时新页轻微缩放淡入、越界回调用于「主屏末页继续左滑进抽屉」。
 * 纯 framework View，无 AndroidX / ViewPager 依赖。
 */
public final class Pager extends HorizontalScrollView {

    public interface OnPageChanged { void onPage(int index); }
    public interface OnEdge { /** dir<0 左越界（想看下一页/抽屉），dir>0 右越界（想回主屏） */ void onEdge(int dir); }

    private int pageWidth;
    private int current = -1;
    private int startPage;
    private OnPageChanged cb;
    private OnEdge edge;
    private boolean snappedByFling;
    private boolean swipeEnabled = true;
    private boolean animatePages = true;
    private boolean snapping;
    private ValueAnimator snap;
    private float edgeDownX;

    public Pager(Context c) {
        super(c);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(View.OVER_SCROLL_NEVER);
        setFillViewport(false);
    }

    public void setOnPageChanged(OnPageChanged c) { cb = c; }
    public void setOnEdge(OnEdge e) { edge = e; }
    public void pageWidth(int w) { pageWidth = Math.max(1, w); }
    public int pageWidth() { return pageWidth; }
    public int page() { return current < 0 ? 0 : current; }
    public void startPage(int i) { startPage = Math.max(0, i); }
    /** 重建分页时强制回到指定页（忽略当前页码）。 */
    public void resetTo(int i) { startPage = Math.max(0, i); current = -1; }
    public void setSwipeEnabled(boolean v) { swipeEnabled = v; }
    public void setAnimatePages(boolean v) { animatePages = v; }

    public int pageCount() {
        if (getChildCount() == 0) return 0;
        View c = getChildAt(0);
        return c instanceof ViewGroup ? ((ViewGroup) c).getChildCount() : 1;
    }

    public View pageView(int i) {
        if (getChildCount() == 0) return null;
        View row = getChildAt(0);
        if (!(row instanceof ViewGroup) || i < 0 || i >= ((ViewGroup) row).getChildCount()) return null;
        return ((ViewGroup) row).getChildAt(i);
    }

    /** 用固定页宽的子 LinearLayout 重建全部页，保持当前页码不跳回首页。 */
    public void setPages(View[] pages) {
        int keep = current < 0 ? startPage : current;
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : pages)
            row.addView(v, new LinearLayout.LayoutParams(pageWidth, LayoutParams.MATCH_PARENT));
        removeAllViews();
        addView(row, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        current = -1;
        final int target = Math.min(keep, Math.max(0, pages.length - 1));
        post(new Runnable() {
            @Override public void run() { goTo(target, false); }
        });
    }

    public void goTo(int index, boolean smooth) {
        int max = Math.max(0, pageCount() - 1);
        int i = index < 0 ? 0 : (index > max ? max : index);
        int x = i * pageWidth;
        if (snap != null) snap.cancel();
        if (smooth) snapTo(x); else { scrollTo(x, 0); report(i); }
    }

    /** 自绘吸附：只改 scrollX，由 RenderNode 合成，不触发子 View 重绘。 */
    private void snapTo(int target) {
        if (snap != null) snap.cancel();
        final int from = getScrollX();
        if (from == target) return;
        snap = ValueAnimator.ofInt(from, target);
        snap.setDuration(260);
        snap.setInterpolator(new DecelerateInterpolator(1.5f));
        snapping = true;
        snap.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                scrollTo((Integer) a.getAnimatedValue(), 0);
            }
        });
        snap.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                snapping = false;
                report((getScrollX() + pageWidth / 2) / pageWidth);
            }
        });
        snap.start();
    }

    @Override
    protected void onScrollChanged(int l, int t, int ol, int ot) {
        super.onScrollChanged(l, t, ol, ot);
        if (!snapping) report((l + pageWidth / 2) / pageWidth);
    }

    private void report(int i) {
        if (i == current) return;
        int prev = current;
        current = i;
        View v = pageView(i);
        if (v != null && animatePages && prev >= 0) {
            v.setAlpha(0.72f);
            v.setScaleX(0.975f);
            v.setScaleY(0.975f);
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(210)
                    .setInterpolator(new DecelerateInterpolator(1.4f)).start();
        }
        if (cb != null) cb.onPage(i);
    }

    @Override public void fling(int velocityX) {
        if (pageWidth <= 0 || !swipeEnabled) return;
        int base = (getScrollX() + pageWidth / 2) / pageWidth;
        int target = velocityX > 320 ? base + 1 : (velocityX < -320 ? base - 1 : base);
        snappedByFling = true;
        int max = Math.max(0, pageCount() - 1);
        if (target > max && edge != null) edge.onEdge(-1);
        if (target < 0 && edge != null) edge.onEdge(1);
        goTo(target, true);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        return swipeEnabled && super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!swipeEnabled) return false;
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            snappedByFling = false;
            edgeDownX = ev.getX();
        }
        boolean r = super.onTouchEvent(ev);
        if (ev.getActionMasked() == MotionEvent.ACTION_UP && !snappedByFling && pageWidth > 0) {
            final int base = (getScrollX() + pageWidth / 2) / pageWidth;
            // 慢慢拖到边界还继续拉，也给一次越界回调（快滑由 fling 分支处理）
            float dx = ev.getX() - edgeDownX;
            float th = 60 * getResources().getDisplayMetrics().density;
            int max = Math.max(0, pageCount() - 1);
            if (edge != null && base == 0 && dx > th) edge.onEdge(1);
            else if (edge != null && base == max && dx < -th) edge.onEdge(-1);
            post(new Runnable() {
                @Override public void run() { goTo(base, true); }
            });
        }
        return r;
    }
}
