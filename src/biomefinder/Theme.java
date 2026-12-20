package biomefinder;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.text.NumberFormat;
import java.util.Locale;

/** Palette, fonts, vector icons and shared painting helpers. */
final class Theme {
    private Theme() {}

    static final Color BG = new Color(8, 15, 28);
    static final Color SURFACE = new Color(15, 26, 44);
    static final Color SURFACE_2 = new Color(20, 35, 57);
    static final Color FIELD = new Color(9, 19, 35);
    static final Color BORDER = new Color(37, 57, 82);
    static final Color BORDER_SOFT = new Color(28, 45, 67);
    static final Color TEXT = new Color(235, 242, 250);
    static final Color TEXT_SOFT = new Color(183, 199, 216);
    static final Color MUTED = new Color(117, 140, 164);
    static final Color FAINT = new Color(72, 94, 119);
    static final Color ACCENT = new Color(63, 231, 180);
    static final Color CYAN = new Color(74, 183, 255);
    static final Color AMBER = new Color(255, 199, 100);
    static final Color DANGER = new Color(255, 126, 145);
    static final Color INK = new Color(5, 23, 28);

    static final String FONT_FAMILY = pick("Microsoft YaHei UI", "Microsoft YaHei", "Segoe UI", Font.SANS_SERIF);
    static final String MONO_FAMILY = pick("Cascadia Mono", "Consolas", "Courier New", Font.MONOSPACED);

    static final Font FONT = new Font(FONT_FAMILY, Font.PLAIN, 13);
    static final Font FONT_SMALL = new Font(FONT_FAMILY, Font.PLAIN, 12);
    static final Font FONT_TINY = new Font(FONT_FAMILY, Font.PLAIN, 11);
    static final Font FONT_BOLD = new Font(FONT_FAMILY, Font.BOLD, 13);
    static final Font FONT_SECTION = new Font(FONT_FAMILY, Font.BOLD, 14);
    static final Font FONT_LABEL = new Font(FONT_FAMILY, Font.BOLD, 12);
    static final Font FONT_TITLE = new Font(FONT_FAMILY, Font.BOLD, 28);
    static final Font FONT_SUBTITLE = new Font(FONT_FAMILY, Font.PLAIN, 13);
    static final Font FONT_VALUE = new Font(FONT_FAMILY, Font.BOLD, 24);
    static final Font MONO = new Font(MONO_FAMILY, Font.PLAIN, 13);
    static final Font MONO_BOLD = new Font(MONO_FAMILY, Font.BOLD, 13);
    static final Font MONO_SMALL = new Font(MONO_FAMILY, Font.PLAIN, 12);
    static final Font MONO_LARGE = new Font(MONO_FAMILY, Font.BOLD, 18);

    private static final NumberFormat INT_FORMAT = NumberFormat.getIntegerInstance(Locale.US);

    private static String pick(String... names) {
        String[] available;
        try {
            available = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(Locale.ROOT);
        } catch (Throwable t) {
            return names[names.length - 1];
        }
        for (String wanted : names) {
            for (String have : available) if (have.equalsIgnoreCase(wanted)) return have;
        }
        return names[names.length - 1];
    }

    static void install() {
        try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (Exception ignored) { }
        UIManager.put("ToolTip.background", SURFACE_2);
        UIManager.put("ToolTip.foreground", TEXT);
        UIManager.put("ToolTip.font", FONT_SMALL);
        UIManager.put("ToolTip.border", BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(BORDER), BorderFactory.createEmptyBorder(6, 9, 6, 9)));
        UIManager.put("Panel.background", SURFACE);
        UIManager.put("Label.foreground", TEXT);
        UIManager.put("Label.font", FONT);
        UIManager.put("Button.font", FONT_BOLD);
        UIManager.put("TextField.font", FONT);
        UIManager.put("ScrollBar.width", 10);
    }

    static Color alpha(Color c, int a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, a)));
    }

    static Color mix(Color a, Color b, double t) {
        t = Math.max(0, Math.min(1, t));
        return new Color(
            (int) Math.round(a.getRed() * (1 - t) + b.getRed() * t),
            (int) Math.round(a.getGreen() * (1 - t) + b.getGreen() * t),
            (int) Math.round(a.getBlue() * (1 - t) + b.getBlue() * t));
    }

    static String fmt(long n) {
        return INT_FORMAT.format(n);
    }

    static void aa(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    static Image logoImage(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        aa(g);
        RoundRectangle2D bg = new RoundRectangle2D.Float(0, 0, size - 1, size - 1, size * 0.30f, size * 0.30f);
        g.setPaint(new GradientPaint(0, 0, new Color(22, 64, 83), size, size, new Color(9, 26, 44)));
        g.fill(bg);
        g.setPaint(new GradientPaint(0, 0, alpha(ACCENT, 210), size, size, alpha(CYAN, 180)));
        g.setStroke(new BasicStroke(Math.max(1.2f, size / 30f)));
        g.draw(bg);
        g.clip(bg);
        // A compact pixel "biome map".
        String[] pattern = {"01120", "11302", "13224", "32024", "20044"};
        Color[] palette = {
            new Color(80, 220, 163), new Color(65, 164, 242), new Color(255, 201, 103),
            new Color(224, 129, 112), new Color(149, 111, 218)
        };
        float gap = size * 0.026f;
        float tile = size * 0.118f;
        float start = (size - (tile * 5 + gap * 4)) / 2f;
        for (int row = 0; row < 5; row++) {
            for (int col = 0; col < 5; col++) {
                int p = pattern[row].charAt(col) - '0';
                float x = start + col * (tile + gap);
                float y = start + row * (tile + gap);
                g.setColor(palette[p]);
                g.fill(new RoundRectangle2D.Float(x, y, tile, tile, tile * 0.35f, tile * 0.35f));
                g.setColor(new Color(255, 255, 255, 45));
                g.fill(new RoundRectangle2D.Float(x + tile * .12f, y + tile * .10f, tile * .62f, tile * .16f,
                    tile * .12f, tile * .12f));
            }
        }
        g.dispose();
        return img;
    }

    static Icon icon(String kind, int size, Color color) {
        return new VectorIcon(kind, size, color);
    }

    private static final class VectorIcon implements Icon {
        private final String kind;
        private final int size;
        private final Color color;

        VectorIcon(String kind, int size, Color color) {
            this.kind = kind;
            this.size = size;
            this.color = color;
        }

        @Override public int getIconWidth() { return size; }
        @Override public int getIconHeight() { return size; }

        @Override public void paintIcon(Component c, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            aa(g);
            g.translate(x, y);
            float s = size;
            g.setColor(c != null && !c.isEnabled() ? alpha(color, 100) : color);
            g.setStroke(new BasicStroke(Math.max(1.35f, s / 11f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (kind) {
                case "play" -> {
                    Path2D p = new Path2D.Float();
                    p.moveTo(s * .28, s * .16);
                    p.lineTo(s * .82, s * .50);
                    p.lineTo(s * .28, s * .84);
                    p.closePath();
                    g.fill(p);
                }
                case "stop" -> g.fill(new RoundRectangle2D.Float(s * .21f, s * .21f, s * .58f, s * .58f, s * .12f, s * .12f));
                case "copy" -> {
                    RoundRectangle2D.Float back = new RoundRectangle2D.Float(s * .30f, s * .14f, s * .54f, s * .62f, s * .12f, s * .12f);
                    g.draw(back);
                    g.draw(new RoundRectangle2D.Float(s * .18f, s * .27f, s * .49f, s * .56f, s * .10f, s * .10f));
                }
                case "search" -> {
                    g.draw(new Ellipse2D.Float(s * .12f, s * .12f, s * .56f, s * .56f));
                    g.draw(new java.awt.geom.Line2D.Float(s * .61f, s * .61f, s * .88f, s * .88f));
                }
                case "edit" -> {
                    Path2D p = new Path2D.Float();
                    p.moveTo(s * .20, s * .78);
                    p.lineTo(s * .24, s * .54);
                    p.lineTo(s * .66, s * .12);
                    p.lineTo(s * .88, s * .34);
                    p.lineTo(s * .46, s * .76);
                    p.closePath();
                    g.draw(p);
                    g.draw(new java.awt.geom.Line2D.Float(s * .56f, s * .22f, s * .78f, s * .44f));
                }
                case "chevron" -> {
                    g.draw(new java.awt.geom.Line2D.Float(s * .34f, s * .18f, s * .68f, s * .50f));
                    g.draw(new java.awt.geom.Line2D.Float(s * .68f, s * .50f, s * .34f, s * .82f));
                }
                case "check" -> {
                    g.draw(new java.awt.geom.Line2D.Float(s * .17f, s * .52f, s * .41f, s * .75f));
                    g.draw(new java.awt.geom.Line2D.Float(s * .41f, s * .75f, s * .84f, s * .26f));
                }
                case "close" -> {
                    g.draw(new java.awt.geom.Line2D.Float(s * .23f, s * .23f, s * .77f, s * .77f));
                    g.draw(new java.awt.geom.Line2D.Float(s * .77f, s * .23f, s * .23f, s * .77f));
                }
                case "info" -> {
                    g.draw(new Ellipse2D.Float(s * .10f, s * .10f, s * .80f, s * .80f));
                    g.fill(new Ellipse2D.Float(s * .44f, s * .29f, s * .12f, s * .12f));
                    g.draw(new java.awt.geom.Line2D.Float(s * .50f, s * .46f, s * .50f, s * .72f));
                }
                default -> {
                    g.fill(new Ellipse2D.Float(s * .33f, s * .33f, s * .34f, s * .34f));
                }
            }
            g.dispose();
        }
    }
}
