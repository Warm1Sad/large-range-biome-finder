package biomefinder;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.util.*;
import java.util.List;

/** Searchable, multi-select biome picker with full-height Chinese names. */
final class BiomePickerDialog extends JDialog {
    private final Set<Integer> working;
    private final boolean excludeMode;
    private final int dimension;
    private final List<BiomeCatalog.Entry> entries;
    private final Map<Integer, BiomeToggle> toggles = new LinkedHashMap<>();
    private final JPanel grid = new JPanel();
    private final CardLayout cards = new CardLayout();
    private final JPanel cardPanel = new JPanel(cards);
    private final JScrollPane scroll;
    private final Components.RoundedTextField searchField = new Components.RoundedTextField("搜索中文名或英文 ID，例如：平原 / plains");
    private final Components.PillLabel countLabel = new Components.PillLabel("", Theme.alpha(Theme.ACCENT, 25),
        Theme.ACCENT, Theme.alpha(Theme.ACCENT, 90), Theme.FONT_BOLD, 15);
    private final Components.RoundedButton oceanButton = new Components.RoundedButton("海洋类", Components.ButtonKind.OUTLINE);
    private final Components.RoundedButton snowyButton = new Components.RoundedButton("寒带冰雪类", Components.ButtonKind.OUTLINE);
    private final Components.RoundedButton allButton = new Components.RoundedButton("全选", Components.ButtonKind.GHOST);
    private final Components.RoundedButton clearButton = new Components.RoundedButton("清空", Components.ButtonKind.GHOST);
    private boolean syncing;
    private Set<Integer> result;

    private BiomePickerDialog(Window owner, boolean excludeMode, Set<Integer> selected, int dimension) {
        super(owner, "选择群系 · Minecraft 26.3", ModalityType.APPLICATION_MODAL);
        this.excludeMode = excludeMode;
        this.dimension = dimension;
        this.entries = BiomeCatalog.entriesFor(dimension);
        this.working = new LinkedHashSet<>(selected);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(820, 590));
        setSize(940, 700);
        setResizable(true);

        JPanel root = new JPanel(new BorderLayout(0, 16));
        root.setBackground(Theme.BG);
        root.setBorder(new EmptyBorder(22, 24, 18, 24));
        setContentPane(root);

        // Header
        JPanel header = new JPanel(new BorderLayout(14, 0));
        header.setOpaque(false);
        JLabel logo = new JLabel(new ImageIcon(Theme.logoImage(40)));
        header.add(logo, BorderLayout.WEST);
        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));
        JLabel title = new JLabel("选择要" + (excludeMode ? "排除" : "允许") + "的群系");
        title.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 22));
        title.setForeground(Theme.TEXT);
        JLabel sub = new JLabel("Minecraft Java 26.3  ·  " + (dimension == 1 ? "下界（地狱）" : "主世界") + " "
            + entries.size() + " 个群系  ·  " + (excludeMode ? "勾选后将不会出现在结果里" : "只有勾选的群系可以出现在结果里"));
        sub.setFont(Theme.FONT_SMALL);
        sub.setForeground(Theme.MUTED);
        titles.add(title);
        titles.add(Box.createVerticalStrut(4));
        titles.add(sub);
        header.add(titles, BorderLayout.CENTER);
        Components.PillLabel mode = new Components.PillLabel(excludeMode ? "排除模式" : "包含模式",
            excludeMode ? Theme.alpha(Theme.AMBER, 24) : Theme.alpha(Theme.ACCENT, 24),
            excludeMode ? Theme.AMBER : Theme.ACCENT,
            Theme.alpha(excludeMode ? Theme.AMBER : Theme.ACCENT, 100), Theme.FONT_BOLD, 15);
        header.add(mode, BorderLayout.EAST);
        root.add(header, BorderLayout.NORTH);

        // Search and category actions
        JPanel controls = new JPanel(new BorderLayout(10, 0));
        controls.setOpaque(false);
        searchField.setPreferredSize(new Dimension(260, 38));
        searchField.setToolTipText("按中文名、英文 ID 或数字群系 ID 筛选，下面只显示匹配项；已勾选项目不会丢失");
        controls.add(searchField, BorderLayout.CENTER);
        JPanel chips = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        chips.setOpaque(false);
        oceanButton.setToolTipText("单击选中全部 9 种海洋群系；再次单击取消这一类。冻洋同时属于寒带类。");
        snowyButton.setToolTipText("单击选中全部 18 种可在某高度降雪的群系（含针叶林、原始针叶林、风袭丘陵/森林、石岸、雪林、雪坡与冰峰）；再次单击取消这一类。");
        allButton.setToolTipText("选中当前维度的全部群系");
        clearButton.setToolTipText("清空全部勾选");
        List<Components.RoundedButton> chipList = new ArrayList<>();
        if (dimension == 0) {
            chipList.add(oceanButton);
            chipList.add(snowyButton);
        }
        chipList.add(allButton);
        chipList.add(clearButton);
        for (Components.RoundedButton b : chipList) {
            b.setFont(Theme.FONT_SMALL);
            b.setBorder(BorderFactory.createEmptyBorder(8, 11, 8, 11));
            chips.add(b);
        }
        controls.add(chips, BorderLayout.EAST);
        root.add(controls, BorderLayout.CENTER);

        // Biome grid
        grid.setOpaque(false);
        grid.setBorder(new EmptyBorder(10, 4, 12, 4));
        grid.setLayout(new GridLayout(0, 4, 8, 6));
        cardPanel.setOpaque(false);
        cardPanel.add(grid, "grid");
        JPanel empty = new JPanel(new GridBagLayout());
        empty.setOpaque(false);
        JLabel noMatch = new JLabel("没有匹配的群系，换个关键词试试");
        noMatch.setFont(Theme.FONT);
        noMatch.setForeground(Theme.MUTED);
        empty.add(noMatch);
        cardPanel.add(empty, "empty");
        JPanel holder = new JPanel(new BorderLayout());
        holder.setOpaque(false);
        holder.add(cardPanel, BorderLayout.NORTH);
        scroll = new JScrollPane(holder);
        Components.styleScroll(scroll);
        Components.RoundedPanel gridFrame = new Components.RoundedPanel(new BorderLayout(), Theme.SURFACE, 16, Theme.BORDER_SOFT);
        gridFrame.setBorder(new EmptyBorder(10, 10, 10, 6));
        gridFrame.add(scroll, BorderLayout.CENTER);

        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        JPanel countRow = new JPanel(new BorderLayout());
        countRow.setOpaque(false);
        JLabel hint = new JLabel("点击整行即可勾选 · 可同时选择任意多个群系");
        hint.setForeground(Theme.MUTED);
        hint.setFont(Theme.FONT_SMALL);
        countRow.add(hint, BorderLayout.WEST);
        countRow.add(countLabel, BorderLayout.EAST);
        body.add(countRow, BorderLayout.NORTH);
        body.add(gridFrame, BorderLayout.CENTER);
        root.add(body, BorderLayout.SOUTH);

        // Footer has to live below the center body, so rebuild the border layout:
        // NORTH=header, CENTER=controls(second row)+body wrapper, SOUTH=footer.
        root.removeAll();
        root.add(header, BorderLayout.NORTH);
        JPanel center = new JPanel(new BorderLayout(0, 14));
        center.setOpaque(false);
        center.add(controls, BorderLayout.NORTH);
        center.add(body, BorderLayout.CENTER);
        root.add(center, BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout());
        footer.setOpaque(false);
        JLabel footNote = new JLabel(dimension == 1
            ? "下界群系不随高度变化；筛选框只影响显示，不会取消已选群系。"
            : "海洋类与寒带类（含高山可降雪的针叶林、风袭群系等）可以叠加；筛选框只影响显示。");
        footNote.setFont(Theme.FONT_SMALL);
        footNote.setForeground(Theme.MUTED);
        footer.add(footNote, BorderLayout.WEST);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        Components.RoundedButton cancel = new Components.RoundedButton("取消", Components.ButtonKind.SECONDARY);
        Components.RoundedButton apply = new Components.RoundedButton("应用选择", Components.ButtonKind.PRIMARY);
        apply.setIcon(Theme.icon("check", 15, Theme.INK));
        cancel.setPreferredSize(new Dimension(92, 38));
        apply.setPreferredSize(new Dimension(132, 38));
        actions.add(cancel);
        actions.add(apply);
        footer.add(actions, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        for (BiomeCatalog.Entry entry : entries) {
            BiomeToggle toggle = new BiomeToggle(entry);
            toggle.setSelected(working.contains(entry.id()));
            toggle.addItemListener(e -> {
                if (syncing) return;
                if (e.getStateChange() == ItemEvent.SELECTED) working.add(entry.id());
                else working.remove(entry.id());
                selectionChanged();
            });
            toggles.put(entry.id(), toggle);
        }
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { filter(); }
            @Override public void removeUpdate(DocumentEvent e) { filter(); }
            @Override public void changedUpdate(DocumentEvent e) { filter(); }
        });
        oceanButton.addActionListener(e -> toggleCategory(BiomeCatalog.OCEAN_IDS));
        snowyButton.addActionListener(e -> toggleCategory(BiomeCatalog.SNOWY_IDS));
        allButton.addActionListener(e -> setAll(new LinkedHashSet<>(entries.stream().map(BiomeCatalog.Entry::id).toList())));
        clearButton.addActionListener(e -> setAll(Set.of()));
        cancel.addActionListener(e -> dispose());
        apply.addActionListener(e -> {
            result = new LinkedHashSet<>(working);
            dispose();
        });
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        filter();
        selectionChanged();
        getContentPane().setBackground(Theme.BG);
    }

    static Set<Integer> show(Component parent, boolean excludeMode, Set<Integer> selected, int dimension) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        BiomePickerDialog dialog = new BiomePickerDialog(owner, excludeMode, selected, dimension);
        dialog.setLocationRelativeTo(parent);
        SwingUtilities.invokeLater(dialog.searchField::requestFocusInWindow);
        dialog.setVisible(true);
        return dialog.result;
    }

    private void selectionChanged() {
        countLabel.setText("已选 " + working.size() + " / " + entries.size());
        if (dimension == 0) {
            styleCategory(oceanButton, BiomeCatalog.OCEAN_IDS, "海洋类");
            styleCategory(snowyButton, BiomeCatalog.SNOWY_IDS, "寒带冰雪类");
        }
        allButton.setEnabled(working.size() < entries.size());
        clearButton.setEnabled(!working.isEmpty());
    }

    private void styleCategory(Components.RoundedButton button, List<Integer> ids, String label) {
        boolean all = working.containsAll(ids);
        boolean some = ids.stream().anyMatch(working::contains);
        // Keep to Chinese text here: the UI font does not reliably contain ✓.
        button.setText(label + (all ? " · 全选" : some ? " · 部分" : ""));
        button.setKind(all ? Components.ButtonKind.PRIMARY : Components.ButtonKind.OUTLINE);
    }

    private void toggleCategory(List<Integer> ids) {
        if (working.containsAll(ids)) working.removeAll(ids);
        else working.addAll(ids);
        syncToggles();
    }

    private void setAll(Set<Integer> ids) {
        working.clear();
        working.addAll(ids);
        syncToggles();
    }

    private void syncToggles() {
        syncing = true;
        try {
            for (Map.Entry<Integer, BiomeToggle> e : toggles.entrySet()) e.getValue().setSelected(working.contains(e.getKey()));
        } finally {
            syncing = false;
        }
        selectionChanged();
    }

    private void filter() {
        String q = searchField.getText().trim().toLowerCase(Locale.ROOT);
        grid.removeAll();
        int matches = 0;
        for (BiomeCatalog.Entry entry : entries) {
            boolean match = q.isEmpty() || entry.zh().toLowerCase(Locale.ROOT).contains(q)
                || entry.en().toLowerCase(Locale.ROOT).contains(q)
                || ("minecraft:" + entry.en()).contains(q)
                || String.valueOf(entry.id()).equals(q);
            if (match) {
                grid.add(toggles.get(entry.id()));
                matches++;
            }
        }
        cards.show(cardPanel, matches == 0 ? "empty" : "grid");
        grid.revalidate();
        grid.repaint();
        scroll.getVerticalScrollBar().setValue(0);
    }

    private final class BiomeToggle extends JToggleButton {
        private final BiomeCatalog.Entry entry;
        private boolean hover;

        BiomeToggle(BiomeCatalog.Entry entry) {
            this.entry = entry;
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(200, 36));
            setMinimumSize(new Dimension(170, 36));
            setToolTipText(entry.tooltip());
            getAccessibleContext().setAccessibleName(entry.zh() + "，minecraft:" + entry.en());
            getAccessibleContext().setAccessibleDescription("按空格键或回车键切换勾选状态");
            getModel().addChangeListener(e -> repaint());
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
            addActionListener(e -> {
                // Action + Space work even though painting is fully custom.
            });
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            int w = getWidth(), h = getHeight();
            boolean selected = isSelected();
            RoundRectangle2D.Float rr = new RoundRectangle2D.Float(.5f, .5f, w - 1f, h - 1f, 11, 11);
            Color fill = selected ? Theme.alpha(entry.color(), 30) : hover ? new Color(23, 41, 64) : new Color(12, 24, 41);
            g.setColor(fill);
            g.fill(rr);
            g.setColor(isFocusOwner() ? Theme.alpha(Theme.ACCENT, 210)
                : selected ? Theme.alpha(entry.color(), 155) : hover ? new Color(61, 87, 115) : Theme.BORDER_SOFT);
            g.setStroke(new BasicStroke(isFocusOwner() ? 1.5f : 1f));
            g.draw(rr);
            // Biome color dot.
            g.setColor(entry.color());
            g.fill(new Ellipse2D.Float(12, h / 2f - 4, 8, 8));
            // Checkbox.
            float bx = 29, by = h / 2f - 8, bs = 16;
            RoundRectangle2D.Float box = new RoundRectangle2D.Float(bx, by, bs, bs, 5, 5);
            if (selected) {
                g.setColor(entry.color());
                g.fill(box);
                g.setColor(Theme.INK);
                g.setStroke(new BasicStroke(2.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine((int) (bx + 3.7), (int) (by + 8.3), (int) (bx + 6.7), (int) (by + 11.4));
                g.drawLine((int) (bx + 6.7), (int) (by + 11.4), (int) (bx + 12.4), (int) (by + 4.8));
            } else {
                g.setColor(new Color(21, 39, 61));
                g.fill(box);
                g.setColor(hover ? new Color(100, 132, 162) : Theme.MUTED);
                g.draw(box);
            }
            // Chinese name.
            g.setFont(Theme.FONT);
            g.setColor(selected ? Theme.TEXT : Theme.TEXT_SOFT);
            FontMetrics fm = g.getFontMetrics();
            int cy = (h - fm.getHeight()) / 2 + fm.getAscent();
            g.drawString(entry.zh(), 54, cy);
            // Tiny ID on the right, useful while comparing with commands/web tools.
            g.setFont(Theme.FONT_TINY);
            g.setColor(selected ? Theme.alpha(entry.color(), 220) : Theme.FAINT);
            String id = Integer.toString(entry.id());
            int iw = g.getFontMetrics().stringWidth(id);
            g.drawString(id, w - iw - 9, cy);
            g.dispose();
        }
    }
}
