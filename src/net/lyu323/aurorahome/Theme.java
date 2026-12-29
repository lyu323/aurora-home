package net.lyu323.aurorahome;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/** 6 套内置渐变主题 + 6 套强调色；全部是原生 GradientDrawable，不依赖任何图片资源。 */
public final class Theme {

    /** 每套：左上 / 右下 / 极光光斑。 */
    public static final int[][] GRADIENTS = {
            {0xFF06131B, 0xFF123A4A, 0xFF2E8F9E}, // 极夜青
            {0xFF1B1030, 0xFF4A2568, 0xFFB26BC8}, // 紫晶黄昏
            {0xFF102A22, 0xFF256B4A, 0xFF7FE0A8}, // 薄荷晨曦
            {0xFF2A1520, 0xFF7A3448, 0xFFFF9BB0}, // 樱粉晨光
            {0xFF2A1B0E, 0xFF8A5A28, 0xFFFFC879}, // 琥珀日落
            {0xFF0A1428, 0xFF1C3F7A, 0xFF63A8FF}, // 深海午夜
    };

    public static final int[] ACCENTS = {
            0xFF7FF0C6, 0xFF7FD8FF, 0xFFC79BFF, 0xFFFF9BC4, 0xFFFFC879, 0xFF9BE8A0,
    };

    public static final String[] THEME_NAMES = {"极夜青", "紫晶黄昏", "薄荷晨曦", "樱粉晨光", "琥珀日落", "深海午夜"};
    public static final String[] ACCENT_NAMES = {"薄荷", "天蓝", "紫罗兰", "樱粉", "琥珀", "青柠"};

    private Theme() { }

    public static GradientDrawable gradient(int index) {
        int[] c = GRADIENTS[index % GRADIENTS.length];
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{c[0], c[1], c[0]});
        g.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        return g;
    }

    /** 玻璃卡：半透明底 + 极淡折射描边；alpha 为 10~90 的百分比。 */
    public static GradientDrawable glass(int alpha, int cornerDp, int accent, boolean darkText, float density) {
        int a = (int) (255 * (alpha / 100f));
        int base = darkText ? 0xFFF2F7FA : 0xFF0A1A24;
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.argb(a, Color.red(base), Color.green(base), Color.blue(base)));
        g.setCornerRadius(cornerDp * density);
        g.setStroke(Math.max(1, (int) density),
                Color.argb(90, Color.red(accent), Color.green(accent), Color.blue(accent)));
        return g;
    }

    public static int text(boolean darkText) { return darkText ? 0xFF12222C : 0xFFF2F8FC; }

    public static int sub(boolean darkText) { return darkText ? 0xFF4C6472 : 0xFFA9C6D2; }

    public static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }
}
