package biomefinder;

import javax.swing.*;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.util.*;
import java.util.List;
import java.util.function.IntConsumer;

/** Hand-painted Swing components used by both the main window and the picker. */
final class Components {
    private Components() {}

    static class RoundedPanel extends JPanel {
        private final Color fill;
        private final Color border;
        private final int radius;

        RoundedPanel(LayoutManager layout, Color fill, int radius, Color border) {
            super(layout);
            this.fill = fill;
            this.border = border;
            this.radius = radius;
            setOpaque(false);
        }

        RoundedPanel(LayoutManager layout, Color fill, int radius) {
            this(layout, fill, radius, null);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            float w = getWidth(), h = getHeight();
            RoundRectangle2D.Float r = new RoundRectangle2D.Float(.5f, .5f, Math.max(0, w - 1f), Math.max(0, h - 1f), radius, radius);
            if (fill != null) {
                g.setColor(fill);
                g.fill(r);
            }
            if (border != null) {
                g.setColor(border);
                g.draw(r);
            }
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    static final class Card extends RoundedPanel {
        Card(LayoutManager layout) {
            super(layout, Theme.SURFACE, 18, Theme.BORDER_SOFT);
        }
    }

    enum ButtonKind { PRIMARY, SECONDARY, GHOST, DANGER, OUTLINE }

    static final class RoundedButton extends JButton {
        private ButtonKind kind;

        RoundedButton(String text, ButtonKind kind) {
            super(text);
            this.kind = kind;
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setFocusable(true);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFont(Theme.FONT_BOLD);
            setBorder(BorderFactory.createEmptyBorder(9, 14, 9, 14));
            setIconTextGap(8);
            setHorizontalAlignment(SwingConstants.CENTER);
            getModel().addChangeListener(e -> repaint());
            updateForeground();
        }

        void setKind(ButtonKind kind) {
            this.kind = kind;
            updateForeground();
            repaint();
        }

        ButtonKind getKind() { return kind; }

        @Override public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setCursor(enabled ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            updateForeground();
            repaint();
        }

        private void updateForeground() {
            Color fg = switch (kind) {
                case PRIMARY -> Theme.INK;
                case OUTLINE -> Theme.ACCENT;
                case DANGER -> Theme.DANGER;
                case GHOST -> Theme.TEXT_SOFT;
                case SECONDARY -> Theme.TEXT;
            };
            setForeground(isEnabled() ? fg : Theme.FAINT);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            int w = getWidth(), h = getHeight(), arc = 12;
            boolean hover = isEnabled() && getModel().isRollover();
            boolean down = isEnabled() && getModel().isPressed();
            Color top, bottom, border = null;
            switch (kind) {
                case PRIMARY -> {
                    top = hover ? new Color(104, 243, 199) : Theme.ACCENT;
                    bottom = hover ? new Color(74, 212, 247) : new Color(52, 187, 224);
                    if (down) { top = Theme.mix(top, Theme.INK, .12); bottom = Theme.mix(bottom, Theme.INK, .12); }
                }
                case OUTLINE -> {
                    top = bottom = hover ? new Color(25, 65, 70) : new Color(18, 47, 55);
                    border = Theme.alpha(Theme.ACCENT, hover ? 185 : 110);
                    if (down) top = bottom = Theme.mix(top, Theme.INK, .15);
                }
                case DANGER -> {
                    top = bottom = hover ? new Color(80, 37, 54) : new Color(59, 29, 43);
                    border = new Color(126, 59, 81);
                    if (down) top = bottom = Theme.mix(top, Theme.INK, .14);
                }
                case GHOST -> {
                    top = bottom = hover ? new Color(25, 45, 66) : new Color(0, 0, 0, 0);
                    if (down) top = bottom = new Color(31, 55, 76);
                }
                default -> {
                    top = bottom = hover ? new Color(31, 53, 80) : Theme.SURFACE_2;
                    border = hover ? new Color(67, 95, 126) : Theme.BORDER;
                    if (down) top = bottom = new Color(24, 42, 66);
                }
            }
            if (!isEnabled()) {
                top = bottom = Theme.mix(Theme.SURFACE, Theme.FIELD, .3);
                border = Theme.BORDER_SOFT;
            }
            RoundRectangle2D.Float rr = new RoundRectangle2D.Float(.5f, .5f, w - 1f, h - 1f, arc, arc);
            if (kind == ButtonKind.PRIMARY && isEnabled()) {
                g.setPaint(new GradientPaint(0, 0, top, w, h, bottom));
            } else {
                g.setColor(top);
            }
            if (top.getAlpha() > 0) g.fill(rr);
            if (border != null) {
                g.setColor(border);
                g.draw(rr);
            }
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    static class RoundedTextField extends JTextField {
        private String hint = "";
        private boolean error;
        private boolean hover;
        private int radius = 10;

        RoundedTextField(String hint) {
            this.hint = hint == null ? "" : hint;
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(8, 11, 8, 11));
            setForeground(Theme.TEXT);
            setCaretColor(Theme.ACCENT);
            setSelectionColor(Theme.alpha(Theme.CYAN, 95));
            setSelectedTextColor(Color.WHITE);
            setDisabledTextColor(Theme.MUTED);
            setFont(Theme.FONT);
            setBackground(Theme.FIELD);
            addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) { repaint(); }
                @Override public void focusLost(FocusEvent e) { repaint(); }
            });
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
        }

        void setHint(String hint) {
            this.hint = hint == null ? "" : hint;
            repaint();
        }

        void setError(boolean error) {
            if (this.error != error) {
                this.error = error;
                repaint();
            }
        }

        boolean isError() { return error; }

        @Override public void setText(String t) {
            super.setText(t);
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            int w = getWidth(), h = getHeight();
            RoundRectangle2D.Float rr = new RoundRectangle2D.Float(.5f, .5f, w - 1f, h - 1f, radius, radius);
            g.setColor(Theme.FIELD);
            g.fill(rr);
            Color border = error ? Theme.DANGER : isFocusOwner() ? Theme.alpha(Theme.ACCENT, 215)
                : hover ? new Color(72, 99, 127) : Theme.BORDER;
            g.setColor(border);
            g.setStroke(new BasicStroke(isFocusOwner() && !error ? 1.6f : 1f));
            g.draw(rr);
            g.dispose();
            super.paintComponent(graphics);
            if (getText().isEmpty() && !hint.isEmpty()) {
                Graphics2D hintG = (Graphics2D) graphics.create();
                Theme.aa(hintG);
                // Hints contain Chinese even on fields that use a monospaced
                // numeric font; use the UI family so no tofu boxes appear.
                hintG.setFont(Theme.FONT.deriveFont(Font.PLAIN, Math.min(getFont().getSize2D(), 16f)));
                hintG.setColor(Theme.FAINT);
                Insets in = getInsets();
                FontMetrics fm = hintG.getFontMetrics();
                int baseline = (h - fm.getHeight()) / 2 + fm.getAscent();
                hintG.drawString(hint, in.left, baseline);
                hintG.dispose();
            }
        }
    }

    /** A small rounded non-editable label for headers, counters and status. */
    static final class PillLabel extends JLabel {
        private Color bg;
        private Color fg;
        private Color border;
        private int radius;

        PillLabel(String text, Color bg, Color fg, Color border, Font font, int radius) {
            super(text);
            this.bg = bg;
            this.fg = fg;
            this.border = border;
            this.radius = radius;
            setFont(font);
            setForeground(fg);
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
            setHorizontalAlignment(SwingConstants.CENTER);
        }

        void setPillColors(Color bg, Color fg, Color border) {
            this.bg = bg;
            this.fg = fg;
            this.border = border;
            setForeground(fg);
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            RoundRectangle2D.Float rr = new RoundRectangle2D.Float(.5f, .5f, getWidth() - 1f, getHeight() - 1f, radius, radius);
            if (bg != null) { g.setColor(bg); g.fill(rr); }
            if (border != null) { g.setColor(border); g.draw(rr); }
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    static final class SegmentedControl extends JPanel {
        private final List<Segment> segments = new ArrayList<>();
        private int selected = 0;
        private IntConsumer onChange;

        SegmentedControl(String... labels) {
            super(new GridLayout(1, labels.length, 0, 0));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(3, 3, 3, 3));
            ButtonGroup group = new ButtonGroup();
            for (int i = 0; i < labels.length; i++) {
                final int index = i;
                Segment b = new Segment(labels[i]);
                segments.add(b);
                group.add(b);
                add(b);
                b.addActionListener(e -> {
                    if (selected != index) {
                        selected = index;
                        repaint();
                        if (onChange != null) onChange.accept(index);
                    }
                });
                if (i == 0) b.setSelected(true);
            }
        }

        void setOnChange(IntConsumer listener) { this.onChange = listener; }
        int getSelectedIndex() { return selected; }

        void setSelectedIndex(int index) {
            selected = Math.max(0, Math.min(segments.size() - 1, index));
            segments.get(selected).setSelected(true);
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            RoundRectangle2D.Float rr = new RoundRectangle2D.Float(.5f, .5f, getWidth() - 1f, getHeight() - 1f, 12, 12);
            g.setColor(Theme.FIELD);
            g.fill(rr);
            g.setColor(Theme.BORDER);
            g.draw(rr);
            g.dispose();
            super.paintComponent(graphics);
        }

        private final class Segment extends JToggleButton {
            Segment(String text) {
                super(text);
                setOpaque(false);
                setContentAreaFilled(false);
                setBorderPainted(false);
                setFocusPainted(false);
                setRolloverEnabled(true);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setFont(Theme.FONT_BOLD);
                setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
                getModel().addChangeListener(e -> repaint());
                addMouseListener(new MouseAdapter() {
                    @Override public void mouseEntered(MouseEvent e) { repaint(); }
                    @Override public void mouseExited(MouseEvent e) { repaint(); }
                });
            }

            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                Theme.aa(g);
                int w = getWidth(), h = getHeight();
                Shape shape = new RoundRectangle2D.Float(1, 1, w - 2, h - 2, 9, 9);
                if (isSelected() && isEnabled()) {
                    g.setPaint(new GradientPaint(0, 0, new Color(80, 235, 192), w, 0, new Color(59, 202, 224)));
                    g.fill(shape);
                } else if (isEnabled() && getModel().isRollover()) {
                    g.setColor(new Color(28, 47, 71));
                    g.fill(shape);
                }
                g.dispose();
                setForeground(!isEnabled() ? Theme.FAINT : (isSelected() ? Theme.INK : Theme.TEXT_SOFT));
                super.paintComponent(graphics);
            }
        }
    }

    static final class SmoothProgressBar extends JComponent {
        private double value;

        SmoothProgressBar() {
            setOpaque(false);
            setPreferredSize(new Dimension(100, 10));
            setMinimumSize(new Dimension(40, 10));
        }

        void setValue(double v) {
            v = Math.max(0, Math.min(1, v));
            if (Math.abs(v - value) > 0.0001) {
                value = v;
                repaint();
            }
        }

        double getValue() { return value; }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            int w = getWidth(), h = getHeight();
            RoundRectangle2D.Float track = new RoundRectangle2D.Float(0, 0, w, h, h, h);
            g.setColor(new Color(10, 21, 38));
            g.fill(track);
            if (value > 0 && w > 2) {
                Shape old = g.getClip();
                g.clip(track);
                g.setPaint(new GradientPaint(0, 0, Theme.ACCENT, Math.max(1, w), 0, Theme.CYAN));
                g.fill(new java.awt.geom.Rectangle2D.Float(0, 0, (float) (w * value), h));
                g.setClip(old);
                // subtle highlight
                g.setColor(new Color(255, 255, 255, 40));
                g.fill(new RoundRectangle2D.Float(3, 2, Math.max(0, (float)(w * value) - 6), Math.max(1, h * .28f), h, h));
            }
            g.dispose();
        }
    }

    static void styleScroll(JScrollPane scroll) {
        scroll.setBorder(null);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUI(new DarkScrollbarUI());
        scroll.getHorizontalScrollBar().setUI(new DarkScrollbarUI());
        for (JScrollBar b : new JScrollBar[] {scroll.getVerticalScrollBar(), scroll.getHorizontalScrollBar()}) {
            b.setOpaque(false);
            b.setPreferredSize(new Dimension(9, 9));
            b.setUnitIncrement(24);
            b.setBlockIncrement(160);
        }
        scroll.setViewportBorder(null);
        scroll.setCorner(JScrollPane.LOWER_RIGHT_CORNER, new JPanel() {
            @Override protected void paintComponent(Graphics g) { }
            @Override public boolean isOpaque() { return false; }
        });
    }

    private static final class DarkScrollbarUI extends BasicScrollBarUI {
        @Override protected void configureScrollBarColors() {
            thumbColor = new Color(66, 91, 118);
            trackColor = new Color(12, 23, 39);
        }
        @Override protected JButton createDecreaseButton(int orientation) { return zeroButton(); }
        @Override protected JButton createIncreaseButton(int orientation) { return zeroButton(); }
        private JButton zeroButton() {
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(0, 0));
            b.setMinimumSize(new Dimension(0, 0));
            b.setMaximumSize(new Dimension(0, 0));
            b.setBorder(BorderFactory.createEmptyBorder());
            return b;
        }
        @Override protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            g2.setColor(new Color(11, 22, 38));
            if (r.width > r.height) g2.fillRoundRect(r.x, r.y + 2, r.width, Math.max(2, r.height - 4), 8, 8);
            else g2.fillRoundRect(r.x + 2, r.y, Math.max(2, r.width - 4), r.height, 8, 8);
            g2.dispose();
        }
        @Override protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
            if (r.isEmpty() || !scrollbar.isEnabled()) return;
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            g2.setColor(new Color(69, 96, 124));
            g2.fillRoundRect(r.x + 2, r.y + 2, Math.max(2, r.width - 4), Math.max(4, r.height - 4), 8, 8);
            g2.dispose();
        }
    }

    static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
