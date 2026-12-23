package biomefinder;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumnModel;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.util.*;
import java.util.List;

/**
 * Main window. All numeric work is handed to NativeEngine on a worker thread;
 * Swing itself only does parsing, presentation, clipboard and cancellation.
 */
final class FinderFrame extends JFrame {
    static final String VERSION = "1.4.0";
    // HTML width is given in CSS pixels, which Swing's HTML renderer scales
    // relative to the UI font. 306 yields ~410 device pixels on this Metal UI
    // and keeps all wrapped labels inside the fixed 472 px settings column.
    private static final int WRAP_PX = 306;

    // Inputs
    private final Components.RoundedTextField seedField =
        new Components.RoundedTextField("输入种子，例如 12345 或 -5334424680164465377");
    private final Components.RoundedTextField targetField = new Components.RoundedTextField("");
    private final Components.RoundedTextField topKField = new Components.RoundedTextField("");
    private final Components.RoundedTextField tpYField = new Components.RoundedTextField("");
    private final Components.RoundedTextField xMinField = new Components.RoundedTextField("X 最小");
    private final Components.RoundedTextField zMinField = new Components.RoundedTextField("Z 最小");
    private final Components.RoundedTextField xMaxField = new Components.RoundedTextField("X 最大");
    private final Components.RoundedTextField zMaxField = new Components.RoundedTextField("Z 最大");
    private final Components.SegmentedControl unitSeg = new Components.SegmentedControl("格数 · 方块坐标", "区块坐标");
    private final Components.SegmentedControl dimensionSeg = new Components.SegmentedControl("主世界", "地狱（下界）");
    private final Components.SegmentedControl modeSeg = new Components.SegmentedControl("只包含所选群系", "排除所选群系");
    private final Components.SegmentedControl slimeSeg = new Components.SegmentedControl("不限史莱姆", "排除史莱姆区块");
    private final Components.SegmentedControl precisionSeg = new Components.SegmentedControl("标准 · 逐列全高度", "极速 · 中心列预筛");

    private final JLabel targetInfoLabel = new JLabel();
    private final JLabel rangeInfoLabel = new JLabel();
    private final JLabel biomeSummaryLabel = new JLabel();
    private final JLabel biomeNamesLabel = new JLabel();
    private final JLabel errorLabel = new JLabel();
    private final Set<Integer> selectedBiomes = new LinkedHashSet<>();
    private final List<Set<Integer>> savedSelections = new ArrayList<>(List.of(new LinkedHashSet<>(), new LinkedHashSet<>()));
    private final boolean[] savedExclude = {true, false};
    private int dimension = 0; // 0 = Overworld, 1 = Nether (地狱/下界)
    private boolean excludeMode = true;
    private int currentUnit = 0; // 0 = block coordinates, 1 = chunk coordinates

    private Components.PillLabel biomeCountPill;
    private Components.RoundedButton chooseBiomeButton;
    private Components.RoundedButton startButton;
    private Components.RoundedButton copyAllButton;
    private Components.PillLabel resultCountPill;

    // Results
    private final List<NativeEngine.SearchResult> results = new ArrayList<>();
    private final ResultModel resultModel = new ResultModel();
    private JTable table;
    private JPanel tableCards;
    private CardLayout tableCardLayout;
    private JLabel emptyTitle;
    private JLabel emptyDescription;
    private int hoverActionRow = -1;

    // Stats
    private StatCard sideStat;
    private StatCard areaStat;
    private StatCard targetStat;

    // Progress / worker
    private Components.SmoothProgressBar progressBar;
    private JLabel statusLabel;
    private JLabel timeLabel;
    private JLabel progressNoteLabel;
    private JLabel slimeInfoLabel;
    private javax.swing.Timer progressTimer;
    private SearchWorker activeWorker;
    private long searchStartNanos;
    private boolean searching;
    private boolean resultsApproximate;
    private int resultsTargetSide;
    private JPanel leftContent;
    private JPanel leftFooter;

    FinderFrame() {
        super("大范围群系查找器  ·  Minecraft Java 26.3");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        List<Image> icons = new ArrayList<>();
        for (int s : new int[] {16, 32, 48, 64}) icons.add(Theme.logoImage(s));
        setIconImages(icons);
        selectedBiomes.addAll(defaultSelection());
        savedSelections.get(0).addAll(selectedBiomes);
        modeSeg.setSelectedIndex(1); // default: exclude the selected biomes
        targetField.setText("21");
        topKField.setText("1");
        tpYField.setText("128");
        xMinField.setText("-1000");
        zMinField.setText("-1000");
        xMaxField.setText("1000");
        zMaxField.setText("1000");

        JPanel root = new BackdropPanel(new BorderLayout());
        setContentPane(root);
        root.add(buildHeader(), BorderLayout.NORTH);
        root.add(buildBody(), BorderLayout.CENTER);
        installInputListeners();
        updateDerivedLabels();
        updateDimensionChrome();
        showIdleEmptyState();
        progressTimer = new javax.swing.Timer(160, e -> tickProgress());
        progressTimer.setCoalesce(true);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                SearchWorker worker = activeWorker;
                if (worker != null) worker.requestCancel();
            }
        });
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        int w = Math.min(1440, Math.max(1180, screen.width - 100));
        int h = Math.min(900, Math.max(700, screen.height - 120));
        setMinimumSize(new Dimension(1260, 700));
        setSize(w, h);
        setLocationRelativeTo(null);
    }

    private static Set<Integer> defaultSelection() {
        LinkedHashSet<Integer> set = new LinkedHashSet<>();
        for (BiomeCatalog.Entry e : BiomeCatalog.ALL) {
            if (BiomeCatalog.OCEAN_IDS.contains(e.id()) || BiomeCatalog.SNOWY_IDS.contains(e.id())) set.add(e.id());
        }
        return set;
    }

    // ------------------------------------------------------------------ header
    private JPanel buildHeader() {
        JPanel header = new JPanel(new BorderLayout(16, 0));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(18, 28, 14, 28));
        header.add(new JLabel(new ImageIcon(Theme.logoImage(54))), BorderLayout.WEST);

        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));
        JLabel overline = new JLabel("LARGE-RANGE BIOME FINDER   /   MINECRAFT JAVA 26.3");
        overline.setForeground(Theme.ACCENT);
        overline.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 11));
        JLabel title = new JLabel("大范围群系查找器");
        title.setForeground(Theme.TEXT);
        title.setFont(Theme.FONT_TITLE);
        JLabel sub = new JLabel("主世界 + 地狱群系搜索  ·  结果互不共享区块  ·  本地离线计算");
        sub.setForeground(Theme.MUTED);
        sub.setFont(Theme.FONT_SUBTITLE);
        titles.add(overline);
        titles.add(Box.createVerticalStrut(2));
        titles.add(title);
        titles.add(Box.createVerticalStrut(2));
        titles.add(sub);
        header.add(titles, BorderLayout.CENTER);

        JPanel chips = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        chips.setOpaque(false);
        chips.add(new Components.PillLabel("JAVA 26.3", Theme.alpha(Theme.ACCENT, 22), Theme.ACCENT,
            Theme.alpha(Theme.ACCENT, 85), Theme.FONT_LABEL, 15));
        chips.add(new Components.PillLabel("全高度严格", Theme.alpha(Theme.CYAN, 18), new Color(135, 205, 255),
            Theme.alpha(Theme.CYAN, 75), Theme.FONT_LABEL, 15));
        chips.add(new Components.PillLabel("单文件 · 离线", new Color(20, 35, 56), Theme.TEXT_SOFT,
            Theme.BORDER, Theme.FONT_LABEL, 15));
        header.add(chips, BorderLayout.EAST);
        return header;
    }

    // --------------------------------------------------------------- body/layout
    private JPanel buildBody() {
        JPanel main = new JPanel(new BorderLayout(18, 0));
        main.setOpaque(false);
        main.setBorder(BorderFactory.createEmptyBorder(0, 28, 20, 28));
        main.add(buildLeftPanel(), BorderLayout.WEST);
        main.add(buildRightPanel(), BorderLayout.CENTER);
        return main;
    }

    private JPanel buildLeftPanel() {
        leftContent = new JPanel(new GridBagLayout());
        leftContent.setOpaque(false);
        leftContent.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 8));

        JPanel c1 = card();
        addSection(c1, "01", "维度与种子", "相同种子总是得到相同结果");
        dimensionSeg.setToolTipText("<html><b>主世界</b>：56 个群系，逐列检查 Y −64…319 的全部高度。<br>"
            + "<b>地狱（下界）</b>：5 个下界群系，群系不随高度变化，每列只需 1 次采样。</html>");
        addGB(c1, dimensionSeg, 0, 1, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(8, 0, 0, 0));
        seedField.setFont(Theme.MONO_LARGE);
        seedField.setToolTipText("世界种子：十进制 64 位有符号整数，或 0x 开头的十六进制数");
        addGB(c1, seedField, 0, 2, 2, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(10, 0, 6, 0));
        addGB(c1, hintLabel("支持负数、十进制整数，或 0x 开头的十六进制。"), 0, 3, 2, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
        addCard(c1, 12);

        JPanel c2 = card();
        addSection(c2, "02", "目标与搜索范围", "达到目标即停止");
        targetField.setFont(Theme.MONO_LARGE);
        targetField.setHorizontalAlignment(JTextField.CENTER);
        targetField.setPreferredSize(new Dimension(78, 38));
        targetField.setToolTipText("目标空置域边长（按区块计）。找到满足群系规则的 N×N 正方形就立即输出并停止，不再扫完整个范围寻找最大正方形。");
        JPanel targetRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        targetRow.setOpaque(false);
        targetRow.add(targetField);
        targetRow.add(Box.createHorizontalStrut(12));
        targetInfoLabel.setFont(Theme.FONT_SMALL);
        targetInfoLabel.setForeground(Theme.TEXT_SOFT);
        targetRow.add(targetInfoLabel);
        addGB(c2, targetRow, 0, 1, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(8, 0, 4, 0));
        addGB(c2, hintLabel("达标即停：输出边长固定为目标值的正方形，不再扫描全范围找最大值。"),
            0, 2, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
        addGB(c2, divider(), 0, 3, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(12, 0, 11, 0));

        JPanel rangeHead = new JPanel(new BorderLayout(8, 0));
        rangeHead.setOpaque(false);
        JLabel rangeTitle = new JLabel("搜索范围");
        rangeTitle.setFont(Theme.FONT_BOLD);
        rangeTitle.setForeground(Theme.TEXT);
        rangeHead.add(rangeTitle, BorderLayout.WEST);
        unitSeg.setPreferredSize(new Dimension(222, 34));
        rangeHead.add(unitSeg, BorderLayout.EAST);
        addGB(c2, rangeHead, 0, 4, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 8, 0));

        for (Components.RoundedTextField f : List.of(xMinField, zMinField, xMaxField, zMaxField)) {
            f.setFont(Theme.MONO);
            f.setPreferredSize(new Dimension(185, 37));
        }
        JPanel grid = new JPanel(new GridBagLayout());
        grid.setOpaque(false);
        addGB(grid, labeledField("X 最小值", xMinField, Theme.CYAN), 0, 0, 1, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 0, 8, 5));
        addGB(grid, labeledField("Z 最小值", zMinField, Theme.AMBER), 1, 0, 1, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 5, 8, 0));
        addGB(grid, labeledField("X 最大值", xMaxField, Theme.CYAN), 0, 1, 1, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 5));
        addGB(grid, labeledField("Z 最大值", zMaxField, Theme.AMBER), 1, 1, 1, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 5, 0, 0));
        addGB(c2, grid, 0, 5, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 7, 0));
        rangeInfoLabel.setFont(Theme.FONT_SMALL);
        rangeInfoLabel.setForeground(Theme.MUTED);
        addGB(c2, rangeInfoLabel, 0, 6, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 3, 0));

        JPanel presets = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        presets.setOpaque(false);
        JLabel presetLabel = new JLabel("快速范围");
        presetLabel.setFont(Theme.FONT_TINY);
        presetLabel.setForeground(Theme.FAINT);
        presets.add(presetLabel);
        for (int[] p : new int[][] {{2000, 0}, {5000, 1}, {10000, 2}}) {
            String label = p[1] == 2 ? "±10,000 示例" : "±" + Theme.fmt(p[0]);
            Components.RoundedButton b = new Components.RoundedButton(label, Components.ButtonKind.GHOST);
            b.setFont(Theme.FONT_TINY);
            b.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
            b.setToolTipText("把 X、Z 的最小值设为 -" + Theme.fmt(p[0]) + "，最大值设为 " + Theme.fmt(p[0]) + "（格数）"
                + (p[0] >= 10000 ? "；全高度扫描大范围需要几分钟，可在运行时随时停止" : ""));
            b.addActionListener(e -> setBlockPreset(p[0]));
            presets.add(b);
        }
        addGB(c2, presets, 0, 7, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, -6, 0, 0));
        addGB(c2, divider(), 0, 8, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(11, 0, 9, 0));
        precisionSeg.setToolTipText("<html><b>标准 · 逐列全高度</b>：每个区块检查全部 16 条 4×4 格柱，逐列严格。<br>"
            + "<b>极速 · 中心列预筛</b>：每区块只检查 1 条内部柱，约快 6～9 倍，<br>但可能漏查边缘违规列，结果可能误报。达到目标仍会立即停止。</html>");
        JLabel speedLabel = new JLabel("速度模式（极速仅中心列预筛，可能误报）");
        speedLabel.setFont(Theme.FONT_LABEL);
        speedLabel.setForeground(Theme.TEXT_SOFT);
        addGB(c2, speedLabel, 0, 9, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 6, 0));
        addGB(c2, precisionSeg, 0, 10, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
        addCard(c2, 12);

        JPanel c3 = card();
        biomeCountPill = new Components.PillLabel("已选 18", Theme.alpha(Theme.ACCENT, 22), Theme.ACCENT,
            Theme.alpha(Theme.ACCENT, 80), Theme.FONT_LABEL, 14);
        addSection(c3, "03", "群系筛选", biomeCountPill);
        addGB(c3, modeSeg, 0, 1, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(8, 0, 8, 0));
        chooseBiomeButton = new Components.RoundedButton("选择 / 编辑群系", Components.ButtonKind.OUTLINE);
        chooseBiomeButton.setIcon(Theme.icon("edit", 15, Theme.ACCENT));
        chooseBiomeButton.setPreferredSize(new Dimension(0, 40));
        chooseBiomeButton.addActionListener(e -> openBiomePicker());
        addGB(c3, chooseBiomeButton, 0, 2, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 8, 0));
        biomeSummaryLabel.setFont(Theme.FONT_BOLD);
        biomeSummaryLabel.setForeground(Theme.TEXT);
        addGB(c3, biomeSummaryLabel, 0, 3, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 3, 0));
        biomeNamesLabel.setFont(Theme.FONT_SMALL);
        biomeNamesLabel.setForeground(Theme.MUTED);
        addGB(c3, biomeNamesLabel, 0, 4, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 7, 0));
        addGB(c3, hintLabel("支持搜索、多选；可一键选择海洋类或寒带冰雪类。"),
            0, 5, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
        addGB(c3, divider(), 0, 6, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(11, 0, 9, 0));
        JLabel slimeLabel = new JLabel("史莱姆区块筛选（仅主世界）");
        slimeLabel.setFont(Theme.FONT_LABEL);
        slimeLabel.setForeground(Theme.TEXT_SOFT);
        addGB(c3, slimeLabel, 0, 7, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 6, 0));
        slimeSeg.setToolTipText("<html><b>不限史莱姆</b>：只按群系规则筛选。<br><b>排除史莱姆区块</b>：要求目标 N×N 正方形内的"
            + "每一个区块都不是史莱姆区块（Java 26.3 规则）。<br>目标越大，完全没有史莱姆区块的概率越低。</html>");
        addGB(c3, slimeSeg, 0, 8, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 7, 0));
        slimeInfoLabel = new JLabel();
        slimeInfoLabel.setFont(Theme.FONT_TINY);
        slimeInfoLabel.setForeground(Theme.MUTED);
        addGB(c3, slimeInfoLabel, 0, 9, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
        addCard(c3, 12);

        JPanel c4 = card();
        addSection(c4, "04", "结果与传送", "");
        topKField.setFont(Theme.MONO_LARGE);
        topKField.setHorizontalAlignment(JTextField.CENTER);
        topKField.setToolTipText("最多输出几个达标结果（1–500），默认 1：找到第一个目标立即停止。设为更大值时会继续寻找与已输出结果不共享区块的另一个达标正方形，凑够数量或扫描结束即停。");
        tpYField.setFont(Theme.MONO_LARGE);
        tpYField.setHorizontalAlignment(JTextField.CENTER);
        tpYField.setToolTipText("复制 /tp 指令时使用的 Y 坐标；可随时修改，不会触发重新搜索。默认 128。");
        JPanel outputGrid = new JPanel(new GridBagLayout());
        outputGrid.setOpaque(false);
        addGB(outputGrid, labeledField("最多输出达标结果数（默认 1）", topKField, Theme.TEXT_SOFT), 0, 0, 1, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 5));
        addGB(outputGrid, labeledField("TP 指令高度 Y（−64…320）", tpYField, Theme.TEXT_SOFT), 1, 0, 1, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 5, 0, 0));
        addGB(c4, outputGrid, 0, 1, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(8, 0, 7, 0));
        addGB(c4, hintLabel("支持逐条或全部复制 TP；结果互不共享区块。"),
            0, 2, 2, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
        addCard(c4, 10);

        GridBagConstraints filler = new GridBagConstraints();
        filler.gridx = 0; filler.gridy = leftContent.getComponentCount(); filler.weightx = 1; filler.weighty = 1;
        filler.fill = GridBagConstraints.BOTH;
        leftContent.add(Box.createGlue(), filler);

        JScrollPane scroll = new JScrollPane(leftContent, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        Components.styleScroll(scroll);
        scroll.setPreferredSize(new Dimension(472, 0));
        scroll.setMinimumSize(new Dimension(448, 0));
        scroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);

        // Keep the primary action pinned below the scrolling cards.
        leftFooter = new JPanel(new GridBagLayout());
        leftFooter.setOpaque(false);
        leftFooter.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 8));
        errorLabel.setVisible(false);
        errorLabel.setForeground(Theme.DANGER);
        errorLabel.setFont(Theme.FONT_SMALL);
        addGB(leftFooter, errorLabel, 0, 0, 1, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 6, 0));
        startButton = new Components.RoundedButton("开始查找", Components.ButtonKind.PRIMARY);
        startButton.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 15));
        startButton.setIcon(Theme.icon("play", 17, Theme.INK));
        startButton.setPreferredSize(new Dimension(0, 48));
        startButton.setToolTipText("按当前种子、范围和群系规则寻找达到目标边长的合格正方形；找到即停并输出结果");
        startButton.addActionListener(e -> onStartOrStop());
        addGB(leftFooter, startButton, 0, 1, 1, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 4, 0));
        JLabel privacy = new JLabel("向下滚动左侧可设置结果数量与 TP 高度  ·  本地离线计算", SwingConstants.CENTER);
        privacy.setFont(Theme.FONT_SMALL);
        privacy.setForeground(Theme.MUTED);
        privacy.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        addGB(leftFooter, privacy, 0, 2, 1, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.setPreferredSize(new Dimension(472, 0));
        wrapper.add(scroll, BorderLayout.CENTER);
        wrapper.add(leftFooter, BorderLayout.SOUTH);
        return wrapper;
    }

    private static Components.Card card() {
        Components.Card card = new Components.Card(new GridBagLayout());
        card.setBorder(BorderFactory.createEmptyBorder(13, 16, 14, 16));
        return card;
    }

    private void addCard(Component card, int gap) {
        addLeft(card, gap);
    }

    private void addLeft(Component comp, int gap) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = leftContent.getComponentCount();
        c.weightx = 1;
        c.weighty = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(0, 0, gap, 0);
        leftContent.add(comp, c);
    }

    private static void addGB(Container parent, Component comp, int x, int y, int w, int h,
                              double wx, double wy, int fill, Insets insets) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x; c.gridy = y; c.gridwidth = w; c.gridheight = h;
        c.weightx = wx; c.weighty = wy; c.fill = fill; c.insets = insets;
        c.anchor = GridBagConstraints.NORTHWEST;
        parent.add(comp, c);
    }

    private static JPanel sectionHeader(String number, String title, JComponent trailing) {
        JPanel panel = new JPanel(new BorderLayout(8, 0));
        panel.setOpaque(false);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 7, 0));
        left.setOpaque(false);
        left.add(new Components.PillLabel(number, Theme.alpha(Theme.ACCENT, 22), Theme.ACCENT,
            Theme.alpha(Theme.ACCENT, 80), Theme.MONO_BOLD, 8));
        JLabel t = new JLabel(title);
        t.setFont(Theme.FONT_SECTION);
        t.setForeground(Theme.TEXT);
        left.add(t);
        panel.add(left, BorderLayout.WEST);
        if (trailing != null) panel.add(trailing, BorderLayout.EAST);
        return panel;
    }

    private static void addSection(JPanel card, String number, String title, String note) {
        JLabel noteLabel = new JLabel(note == null ? "" : note);
        noteLabel.setFont(Theme.FONT_TINY);
        noteLabel.setForeground(Theme.MUTED);
        addGB(card, sectionHeader(number, title, noteLabel), 0, 0, 2, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
    }

    private static void addSection(JPanel card, String number, String title, JComponent trailing) {
        addGB(card, sectionHeader(number, title, trailing), 0, 0, 2, 1, 1, 0,
            GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
    }

    private static JLabel hintLabel(String text) {
        JLabel label = new JLabel("<html><body style='width:" + WRAP_PX + "px'>" + text + "</body></html>");
        label.setFont(Theme.FONT_SMALL);
        label.setForeground(Theme.MUTED);
        return label;
    }

    private static JPanel divider() {
        JPanel p = new JPanel();
        p.setBackground(Theme.BORDER_SOFT);
        p.setPreferredSize(new Dimension(0, 1));
        p.setMinimumSize(new Dimension(0, 1));
        return p;
    }

    private static JPanel labeledField(String label, JTextField field, Color labelColor) {
        JPanel p = new JPanel(new BorderLayout(0, 5));
        p.setOpaque(false);
        JLabel l = new JLabel(label);
        l.setFont(Theme.FONT_LABEL);
        l.setForeground(labelColor);
        p.add(l, BorderLayout.NORTH);
        p.add(field, BorderLayout.CENTER);
        return p;
    }

    // ---------------------------------------------------------------- right side
    private JPanel buildRightPanel() {
        JPanel right = new JPanel(new BorderLayout(0, 13));
        right.setOpaque(false);

        JPanel titleRow = new JPanel(new BorderLayout(12, 0));
        titleRow.setOpaque(false);
        JPanel titles = new JPanel(new GridLayout(2, 1, 0, 3));
        titles.setOpaque(false);
        JPanel first = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        first.setOpaque(false);
        JLabel heading = new JLabel("搜索结果");
        heading.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 21));
        heading.setForeground(Theme.TEXT);
        first.add(heading);
        resultCountPill = new Components.PillLabel("等待搜索", new Color(21, 38, 60), Theme.MUTED,
            Theme.BORDER, Theme.FONT_LABEL, 15);
        first.add(resultCountPill);
        titles.add(first);
        JLabel sub = new JLabel("达到目标即输出  ·  结果之间不共享任何区块");
        sub.setFont(Theme.FONT_SMALL);
        sub.setForeground(Theme.MUTED);
        titles.add(sub);
        titleRow.add(titles, BorderLayout.CENTER);
        copyAllButton = new Components.RoundedButton("复制全部 TP", Components.ButtonKind.OUTLINE);
        copyAllButton.setIcon(Theme.icon("copy", 15, Theme.ACCENT));
        copyAllButton.setEnabled(false);
        copyAllButton.setPreferredSize(new Dimension(146, 38));
        copyAllButton.setToolTipText("把全部结果复制为多行 /tp @s X Y Z 指令；使用当前填写的 TP 高度");
        copyAllButton.addActionListener(e -> copyAll());
        titleRow.add(copyAllButton, BorderLayout.EAST);
        right.add(titleRow, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(0, 12));
        center.setOpaque(false);
        JPanel stats = new JPanel(new GridLayout(1, 3, 11, 0));
        stats.setOpaque(false);
        stats.setPreferredSize(new Dimension(0, 98));
        sideStat = new StatCard("达标空置域", Theme.ACCENT);
        areaStat = new StatCard("空置域面积", Theme.CYAN);
        targetStat = new StatCard("目标达成情况", Theme.AMBER);
        stats.add(sideStat);
        stats.add(areaStat);
        stats.add(targetStat);
        center.add(stats, BorderLayout.NORTH);
        center.add(buildResultsCard(), BorderLayout.CENTER);
        right.add(center, BorderLayout.CENTER);
        return right;
    }

    private JPanel buildResultsCard() {
        Components.Card card = new Components.Card(new BorderLayout());
        card.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));

        table = new JTable(resultModel) {
            @Override public String getToolTipText(MouseEvent e) {
                int r = rowAtPoint(e.getPoint());
                int c = columnAtPoint(e.getPoint());
                if (r < 0 || r >= results.size()) return null;
                NativeEngine.SearchResult result = results.get(r);
                if (c == 5) {
                    Integer y = currentTpYOrNull();
                    return y == null ? "TP 高度 Y 无效，请把左侧 TP 高度设为 −64…320 的整数"
                        : "点击复制：" + tpCommand(result, y);
                }
                if (c == 3) {
                    return (result.sideChunks() % 2 == 1)
                        ? "奇数区块边长：中心区块的方块中心（X、Z 均为 8 mod 16）"
                        : "偶数区块边长：四个中心区块的公共交点（X、Z 均为 16 的倍数）";
                }
                if (c == 4) {
                    return "空置域方块范围（含边界）：X " + result.minBlockX() + " 到 " + result.maxBlockX()
                        + "；Z " + result.minBlockZ() + " 到 " + result.maxBlockZ();
                }
                return null;
            }
        };
        table.setRowHeight(56);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setBackground(Theme.SURFACE);
        table.setForeground(Theme.TEXT);
        table.setBorder(BorderFactory.createEmptyBorder());
        table.setSelectionBackground(new Color(24, 52, 69));
        table.setSelectionForeground(Theme.TEXT);
        table.setFont(Theme.FONT);
        table.setFillsViewportHeight(true);
        table.setRowSelectionAllowed(true);
        table.setCellSelectionEnabled(false);
        table.setFocusable(true);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        table.setSurrendersFocusOnKeystroke(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setResizingAllowed(false);
        table.setDefaultRenderer(Object.class, new ResultRenderer());
        JTableHeader header = table.getTableHeader();
        header.setDefaultRenderer(new HeaderRenderer());
        header.setPreferredSize(new Dimension(0, 40));
        header.setBackground(new Color(11, 22, 39));
        header.setOpaque(true);
        table.setAutoCreateColumnsFromModel(true);
        TableColumnModel cols = table.getColumnModel();
        int[] widths = {43, 132, 140, 183, 210, 108};
        int[] mins = {36, 104, 108, 139, 151, 108};
        for (int i = 0; i < widths.length; i++) {
            cols.getColumn(i).setPreferredWidth(widths[i]);
            cols.getColumn(i).setMinWidth(mins[i]);
            if (i == 5) cols.getColumn(i).setCellRenderer(new ActionRenderer());
        }
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                int row = table.rowAtPoint(e.getPoint());
                int col = table.columnAtPoint(e.getPoint());
                if (row >= 0 && col == 5) copyTp(row);
            }
            @Override public void mouseExited(MouseEvent e) {
                setHoverActionRow(-1);
            }
        });
        table.addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                int col = table.columnAtPoint(e.getPoint());
                setHoverActionRow(row >= 0 && col == 5 ? row : -1);
            }
        });
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "copyTp");
        table.getActionMap().put("copyTp", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                int row = table.getSelectedRow();
                if (row >= 0) copyTp(row);
            }
        });
        table.getAccessibleContext().setAccessibleName("空置域搜索结果表");
        table.getAccessibleContext().setAccessibleDescription("每行一个达到目标边长的空置域。选中行后按 Enter 可复制该行 TP 指令。");

        JScrollPane tableScroll = new JScrollPane(table);
        Components.styleScroll(tableScroll);
        tableScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        tableScroll.getViewport().setBackground(Theme.SURFACE);
        tableScroll.setBackground(Theme.SURFACE);
        // Changing scroll-bar policy may reinstall the Metal scroll-pane UI
        // border, so clear it again after all scroll-pane configuration.
        tableScroll.setBorder(BorderFactory.createEmptyBorder());
        tableScroll.setViewportBorder(null);

        JPanel empty = buildEmptyPanel();
        tableCardLayout = new CardLayout();
        tableCards = new JPanel(tableCardLayout);
        tableCards.setOpaque(false);
        tableCards.add(tableScroll, "table");
        tableCards.add(empty, "empty");
        tableCardLayout.show(tableCards, "empty");
        JPanel tableWrapper = new JPanel(new BorderLayout());
        tableWrapper.setOpaque(false);
        tableWrapper.setBorder(BorderFactory.createEmptyBorder(1, 5, 0, 4));
        tableWrapper.add(tableCards, BorderLayout.CENTER);
        card.add(tableWrapper, BorderLayout.CENTER);
        card.add(buildProgressFooter(), BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildEmptyPanel() {
        JPanel empty = new JPanel(new GridBagLayout());
        empty.setOpaque(false);
        JPanel box = new JPanel();
        box.setOpaque(false);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        JLabel art = new JLabel(new ImageIcon(Theme.logoImage(84)));
        art.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyTitle = new JLabel("还没有结果", SwingConstants.CENTER);
        emptyTitle.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyTitle.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 20));
        emptyTitle.setForeground(Theme.TEXT);
        emptyDescription = new JLabel("", SwingConstants.CENTER);
        emptyDescription.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyDescription.setFont(Theme.FONT);
        emptyDescription.setForeground(Theme.MUTED);
        box.add(art);
        box.add(Box.createVerticalStrut(14));
        box.add(emptyTitle);
        box.add(Box.createVerticalStrut(8));
        box.add(emptyDescription);
        empty.add(box);
            setEmptyState("还没有结果", "在左侧填写种子与搜索范围，选好群系后点击「开始查找」。<br>程序会寻找达到目标边长的合格正方形，找到即停。");
        return empty;
    }

    private void setEmptyState(String title, String description) {
        emptyTitle.setText(title);
        emptyDescription.setText("<html><body style='text-align:center;width:510px'>" + description + "</body></html>");
    }

    private JPanel buildProgressFooter() {
        JPanel footer = new JPanel(new GridBagLayout());
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createEmptyBorder(10, 15, 11, 15));
        JPanel statusRow = new JPanel(new BorderLayout(10, 0));
        statusRow.setOpaque(false);
        statusLabel = new JLabel("等待开始 · 设置条件后点击「开始查找」");
        statusLabel.setFont(Theme.FONT_SMALL);
        statusLabel.setForeground(Theme.MUTED);
        timeLabel = new JLabel("");
        timeLabel.setFont(Theme.FONT_SMALL);
        timeLabel.setForeground(Theme.MUTED);
        statusRow.add(statusLabel, BorderLayout.CENTER);
        statusRow.add(timeLabel, BorderLayout.EAST);
        addGB(footer, statusRow, 0, 0, 1, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
        progressBar = new Components.SmoothProgressBar();
        progressBar.setPreferredSize(new Dimension(100, 10));
        addGB(footer, progressBar, 0, 1, 1, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(8, 0, 9, 0));
        progressNoteLabel = new JLabel("全高度：Y −64…319（96 个采样层）  ·  水平精度：4×4 格  ·  正方形按区块边界对齐");
        progressNoteLabel.setFont(Theme.FONT_TINY);
        progressNoteLabel.setForeground(Theme.FAINT);
        addGB(footer, progressNoteLabel, 0, 2, 1, 1, 1, 0, GridBagConstraints.HORIZONTAL, new Insets(0, 0, 0, 0));
        return footer;
    }

    // ------------------------------------------------------------- input listeners
    private void installInputListeners() {
        DocumentListener dl = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onInputChanged(); }
            @Override public void removeUpdate(DocumentEvent e) { onInputChanged(); }
            @Override public void changedUpdate(DocumentEvent e) { onInputChanged(); }
        };
        for (Components.RoundedTextField f : allInputFields()) f.getDocument().addDocumentListener(dl);
        unitSeg.setOnChange(this::changeRangeUnit);
        dimensionSeg.setOnChange(this::changeDimension);
        modeSeg.setOnChange(index -> {
            excludeMode = index == 1;
            savedExclude[dimension] = excludeMode;
            clearErrors();
            updateBiomeLabels();
        });
        slimeSeg.setOnChange(index -> {
            clearErrors();
            updateSlimeInfo();
        });
    }

    private void changeDimension(int newDimension) {
        if (searching) {
            dimensionSeg.setSelectedIndex(dimension);
            return;
        }
        if (newDimension == dimension) return;
        savedSelections.get(dimension).clear();
        savedSelections.get(dimension).addAll(selectedBiomes);
        savedExclude[dimension] = excludeMode;
        dimension = newDimension == 1 ? 1 : 0;
        selectedBiomes.clear();
        selectedBiomes.addAll(savedSelections.get(dimension));
        excludeMode = savedExclude[dimension];
        modeSeg.setSelectedIndex(excludeMode ? 1 : 0);
        clearErrors();
        updateDerivedLabels();
        updateDimensionChrome();
        // Results from the other dimension must never stay on screen under
        // the newly selected dimension.
        results.clear();
        resultModel.setRows(results);
        table.clearSelection();
        copyAllButton.setEnabled(false);
        resultCountPill.setText("等待搜索");
        resultCountPill.setForeground(Theme.MUTED);
        progressBar.setValue(0);
        timeLabel.setText("");
        progressTimer.stop();
        resetStats(false);
        setStatus("等待开始 · 设置条件后点击「开始查找」", Theme.MUTED);
        showIdleEmptyState();
        tableCardLayout.show(tableCards, "empty");
    }

    private void updateDimensionChrome() {
        boolean overworld = dimension == 0;
        for (int i = 0; i < slimeSeg.getComponentCount(); i++) slimeSeg.getComponent(i).setEnabled(overworld);
        if (!overworld) slimeSeg.setSelectedIndex(0);
        updateSlimeInfo();
        if (progressNoteLabel != null) {
            progressNoteLabel.setText(dimension == 1
                ? "下界群系不随高度变化（每列 1 次采样）  ·  水平精度：4×4 格  ·  正方形按区块边界对齐"
                : "全高度：Y −64…319（96 个采样层）  ·  水平精度：4×4 格  ·  正方形按区块边界对齐");
        }
        precisionSeg.setToolTipText(dimension == 1
            ? "<html><b>标准 · 逐列全高度</b>：每个区块检查全部 16 个 4×4 格列；地狱群系不随高度变化，每列只需 1 次采样。<br>"
                + "<b>极速 · 中心列预筛</b>：每区块只检查 1 条内部列，约快数倍，但可能漏查边缘违规列，结果可能误报。</html>"
            : "<html><b>标准 · 逐列全高度</b>：每个区块检查全部 16 条 4×4 格柱，逐列严格。<br>"
                + "<b>极速 · 中心列预筛</b>：每区块只检查 1 条内部柱，约快 6～9 倍，<br>但可能漏查边缘违规列，结果可能误报。达到目标仍会立即停止。</html>");
    }

    private void showIdleEmptyState() {
        if (dimension == 1) {
            setEmptyState("还没有地狱群系结果",
                "先选择要包含或排除的地狱群系，再点击「开始查找」。<br>可搜索：下界荒地、灵魂沙峡谷、绯红森林、诡异森林、玄武岩三角洲。");
        } else {
            setEmptyState("还没有结果", "在左侧填写种子与搜索范围，选好群系后点击「开始查找」。<br>程序会寻找达到目标边长的合格正方形，找到即停。");
        }
    }

    private List<Components.RoundedTextField> allInputFields() {
        return List.of(seedField, targetField, topKField, tpYField, xMinField, zMinField, xMaxField, zMaxField);
    }

    private void onInputChanged() {
        clearErrors();
        updateDerivedLabels();
        if (table != null && table.getSelectedRow() >= 0) table.repaint();
    }

    private void setBlockPreset(int r) {
        unitSeg.setSelectedIndex(0);
        currentUnit = 0;
        xMinField.setText("-" + r);
        zMinField.setText("-" + r);
        xMaxField.setText(Integer.toString(r));
        zMaxField.setText(Integer.toString(r));
        clearErrors();
        updateDerivedLabels();
    }

    private void changeRangeUnit(int newIndex) {
        if (newIndex == currentUnit) return;
        try {
            long xmin = SearchRequest.parseCoordinate(xMinField.getText(), "xMin", "X 最小值");
            long zmin = SearchRequest.parseCoordinate(zMinField.getText(), "zMin", "Z 最小值");
            long xmax = SearchRequest.parseCoordinate(xMaxField.getText(), "xMax", "X 最大值");
            long zmax = SearchRequest.parseCoordinate(zMaxField.getText(), "zMax", "Z 最大值");
            if (xmin > xmax || zmin > zmax) throw new SearchRequest.InputException("range", "范围的最小值不能大于最大值。");
            if (newIndex == 1) {
                long minCx = Math.ceilDiv(xmin, 16L), maxCx = Math.floorDiv(xmax - 15L, 16L);
                long minCz = Math.ceilDiv(zmin, 16L), maxCz = Math.floorDiv(zmax - 15L, 16L);
                if (minCx > maxCx || minCz > maxCz) throw new SearchRequest.InputException("range", "原范围不足以容纳一个完整区块。");
                xMinField.setText(Long.toString(minCx));
                zMinField.setText(Long.toString(minCz));
                xMaxField.setText(Long.toString(maxCx));
                zMaxField.setText(Long.toString(maxCz));
            } else {
                if (Math.abs(xmin) > SearchRequest.MAX_CHUNK_COORD || Math.abs(xmax) > SearchRequest.MAX_CHUNK_COORD
                    || Math.abs(zmin) > SearchRequest.MAX_CHUNK_COORD || Math.abs(zmax) > SearchRequest.MAX_CHUNK_COORD)
                    throw new SearchRequest.InputException("range", "区块坐标超出世界边界（±1,874,999 区块）。");
                xMinField.setText(Long.toString(xmin * 16));
                zMinField.setText(Long.toString(zmin * 16));
                xMaxField.setText(Long.toString(xmax * 16 + 15));
                zMaxField.setText(Long.toString(zmax * 16 + 15));
            }
            currentUnit = newIndex;
            clearErrors();
            updateDerivedLabels();
        } catch (SearchRequest.InputException ex) {
            unitSeg.setSelectedIndex(currentUnit);
            showInputError(ex);
        }
    }

    private void updateDerivedLabels() {
        // Target summary.
        try {
            int target = SearchRequest.parseInt(targetField.getText(), "target", "目标边长", 1, 1_000_000);
            targetInfoLabel.setText("<html><b>" + target + " × " + target + " 区块</b>　<span style='color:#7a90a8'>≈ "
                + Theme.fmt((long) target * 16) + " × " + Theme.fmt((long) target * 16) + " 格 · 找到即停</span></html>");
            targetInfoLabel.setForeground(Theme.TEXT_SOFT);
        } catch (SearchRequest.InputException ex) {
            targetInfoLabel.setText("输入有效的正整数目标（按区块计）");
            targetInfoLabel.setForeground(Theme.DANGER);
        }
        updateRangeInfo();
        updateBiomeLabels();
        updateSlimeInfo();
    }

    private boolean avoidSlimes() {
        return dimension == 0 && slimeSeg.getSelectedIndex() == 1;
    }

    private void updateSlimeInfo() {
        if (slimeInfoLabel == null) return;
        if (dimension == 1) {
            slimeInfoLabel.setText("地狱（下界）没有史莱姆区块，因此此筛选只适用于主世界。");
            slimeInfoLabel.setForeground(Theme.FAINT);
            return;
        }
        if (!avoidSlimes()) {
            slimeInfoLabel.setText("不筛选史莱姆：只检查群系，目标区域内允许有史莱姆区块。");
            slimeInfoLabel.setForeground(Theme.MUTED);
            return;
        }
        int target;
        try {
            target = SearchRequest.parseInt(targetField.getText(), "target", "目标边长", 1, 1_000_000);
        } catch (SearchRequest.InputException ex) {
            slimeInfoLabel.setText("请输入有效的目标边长后再筛选史莱姆。");
            slimeInfoLabel.setForeground(Theme.AMBER);
            return;
        }
        double p = Math.pow(0.9, (double) target * target);
        String pct;
        if (p == 0.0) pct = "＜1e-300%";
        else if (p >= 0.01) pct = String.format(Locale.ROOT, "%.2f%%", p * 100.0);
        else if (p >= 0.0001) pct = String.format(Locale.ROOT, "%.4f%%", p * 100.0);
        else pct = String.format(Locale.ROOT, "%.2e%%", p * 100.0);
        slimeInfoLabel.setText("<html><body style='width:" + WRAP_PX + "px'>目标 <b>" + target + " × " + target
            + "</b> 的全部 <b>" + Theme.fmt((long) target * target) + "</b> 个区块都不是史莱姆区块：理论概率约 <b>" + pct
            + "</b>。目标越大越稀有，建议先用较小目标。</body></html>");
        slimeInfoLabel.setForeground(p < 0.01 ? Theme.AMBER : Theme.TEXT_SOFT);
    }

    private void updateRangeInfo() {
        boolean chunks = currentUnit == 1;
        try {
            long xmin = SearchRequest.parseCoordinate(xMinField.getText(), "xMin", "X 最小值");
            long zmin = SearchRequest.parseCoordinate(zMinField.getText(), "zMin", "Z 最小值");
            long xmax = SearchRequest.parseCoordinate(xMaxField.getText(), "xMax", "X 最大值");
            long zmax = SearchRequest.parseCoordinate(zMaxField.getText(), "zMax", "Z 最大值");
            if (xmin > xmax || zmin > zmax) throw new SearchRequest.InputException("range", "范围无效");
            long minCx, maxCx, minCz, maxCz;
            if (chunks) {
                if (Math.abs(xmin) > SearchRequest.MAX_CHUNK_COORD || Math.abs(xmax) > SearchRequest.MAX_CHUNK_COORD
                    || Math.abs(zmin) > SearchRequest.MAX_CHUNK_COORD || Math.abs(zmax) > SearchRequest.MAX_CHUNK_COORD)
                    throw new SearchRequest.InputException("range", "范围无效");
                minCx = xmin; maxCx = xmax; minCz = zmin; maxCz = zmax;
            } else {
                if (Math.abs(xmin) > SearchRequest.MAX_BLOCK_COORD || Math.abs(xmax) > SearchRequest.MAX_BLOCK_COORD
                    || Math.abs(zmin) > SearchRequest.MAX_BLOCK_COORD || Math.abs(zmax) > SearchRequest.MAX_BLOCK_COORD)
                    throw new SearchRequest.InputException("range", "范围无效");
                minCx = Math.ceilDiv(xmin, 16L); maxCx = Math.floorDiv(xmax - 15L, 16L);
                minCz = Math.ceilDiv(zmin, 16L); maxCz = Math.floorDiv(zmax - 15L, 16L);
            }
            if (minCx > maxCx || minCz > maxCz) {
                rangeInfoLabel.setText("<html><body style='width:" + WRAP_PX + "px'><font color='#ff7e91'>范围过小：没有完整区块</font></body></html>");
                return;
            }
            long w = maxCx - minCx + 1, h = maxCz - minCz + 1, cells = w * h;
            String largeNote = " · 达标即停";
            if (cells > SearchRequest.IN_MEMORY_SCAN_CHUNKS) largeNote += " · 低内存逐行流式";
            rangeInfoLabel.setToolTipText("<html>仅统计完整落入所填范围的区块。每个候选空置域也必须完整位于这个有效搜索区内。<br>"
                + "搜索范围只受 Minecraft 世界边界限制（方块 ±29,999,984 / 区块 ±1,874,999）。<br>"
                + "现在搜索采用达标即停：找到满足目标边长的正方形就立即输出。<br>只有目标始终无解时才会扫完整个范围；"
                + "可随时停止，实际 ETA 按运行中的进度计算。</html>");
            rangeInfoLabel.setText("<html><body style='width:" + WRAP_PX + "px'>有效区：X <b>" + minCx + "…" + maxCx + "</b> · Z <b>"
                + minCz + "…" + maxCz + "</b> · <b>" + w + " × " + h + "</b> 区块（" + Theme.fmt(cells) + "）"
                + largeNote + "</body></html>");
            rangeInfoLabel.setForeground(Theme.MUTED);
        } catch (SearchRequest.InputException ex) {
            rangeInfoLabel.setText("<html><body style='width:" + WRAP_PX + "px'><font color='#ff7e91'>请填写有效的整数范围</font></body></html>");
        }
    }

    private void updateBiomeLabels() {
        biomeCountPill.setText("已选 " + selectedBiomes.size());
        boolean nether = dimension == 1;
        int total = BiomeCatalog.entriesFor(dimension).size();
        String groupName = nether ? "地狱群系" : "群系";
        String fullGroupName = nether ? "地狱群系" : "主世界群系";
        String detail;
        if (excludeMode) {
            if (selectedBiomes.isEmpty()) {
                biomeSummaryLabel.setText("未排除任何" + groupName);
                detail = "所有 " + total + " 个" + fullGroupName + "都可以出现在结果里。";
            } else if (selectedBiomes.size() == total) {
                biomeSummaryLabel.setText("全部 " + total + " 个" + groupName + "都被排除");
                detail = "没有允许出现的群系，因此不会找到任何结果。";
            } else {
                biomeSummaryLabel.setText("已排除 " + selectedBiomes.size() + " 个" + groupName + "  ·  "
                    + (total - selectedBiomes.size()) + " 个群系允许出现");
                detail = previewNames(selectedBiomes);
            }
        } else {
            if (selectedBiomes.isEmpty()) {
                biomeSummaryLabel.setText("尚未选择任何" + groupName);
                detail = "「只包含所选群系」模式至少要勾选一个群系。";
            } else if (selectedBiomes.size() == total) {
                biomeSummaryLabel.setText(nether ? "允许全部 5 个地狱群系" : "允许全部 56 个群系");
                detail = "所有" + fullGroupName + "都可以出现在结果里。";
            } else {
                biomeSummaryLabel.setText("只允许 " + selectedBiomes.size() + " 个" + groupName + "出现");
                detail = previewNames(selectedBiomes);
            }
        }
        biomeNamesLabel.setText("<html><body style='width:" + WRAP_PX + "px'>" + detail + "</body></html>");
    }

    private String previewNames(Set<Integer> ids) {
        List<String> names = new ArrayList<>();
        for (BiomeCatalog.Entry e : BiomeCatalog.entriesFor(dimension)) if (ids.contains(e.id())) names.add(e.zh());
        int max = 6;
        String joined = String.join("、", names.subList(0, Math.min(max, names.size())));
        if (names.size() > max) joined += " … 等 " + names.size() + " 个";
        return joined;
    }

    private void openBiomePicker() {
        Set<Integer> chosen = BiomePickerDialog.show(this, excludeMode, selectedBiomes, dimension);
        if (chosen != null) {
            selectedBiomes.clear();
            selectedBiomes.addAll(chosen);
            clearErrors();
            updateBiomeLabels();
        }
    }

    // ------------------------------------------------------------- validation UI
    private void clearErrors() {
        for (Components.RoundedTextField f : allInputFields()) f.setError(false);
        if (errorLabel.isVisible()) {
            errorLabel.setVisible(false);
            errorLabel.setText("");
            revalidateFooter();
        }
    }

    private void showInputError(SearchRequest.InputException ex) {
        for (Components.RoundedTextField f : allInputFields()) f.setError(false);
        Components.RoundedTextField focus = null;
        switch (ex.field) {
            case "seed" -> focus = seedField;
            case "target" -> focus = targetField;
            case "topK" -> focus = topKField;
            case "tpY" -> focus = tpYField;
            case "xMin" -> focus = xMinField;
            case "zMin" -> focus = zMinField;
            case "xMax" -> focus = xMaxField;
            case "zMax" -> focus = zMaxField;
            case "range" -> {
                xMinField.setError(true); zMinField.setError(true); xMaxField.setError(true); zMaxField.setError(true);
                focus = xMinField;
            }
            case "biomes" -> focus = null;
        }
        if (focus != null) focus.setError(true);
        errorLabel.setText("<html><body style='width:" + WRAP_PX + "px'><font color='#ff7e91'><b>输入有误：</b>"
            + Components.escapeHtml(ex.getMessage()) + "</font></body></html>");
        errorLabel.setVisible(true);
        revalidateFooter();
        Toolkit.getDefaultToolkit().beep();
        if (focus != null) {
            Components.RoundedTextField target = focus;
            SwingUtilities.invokeLater(target::requestFocusInWindow);
        } else chooseBiomeButton.requestFocusInWindow();
    }

    private void revalidateFooter() {
        if (leftFooter == null) return;
        leftFooter.revalidate();
        leftFooter.repaint();
        if (leftFooter.getParent() != null) {
            leftFooter.getParent().revalidate();
            leftFooter.getParent().repaint();
        }
    }

    // --------------------------------------------------------------- search start
    private void onStartOrStop() {
        if (searching) {
            stopSearch();
            return;
        }
        clearErrors();
        SearchRequest request;
        try {
            request = SearchRequest.parse(seedField.getText(), targetField.getText(), topKField.getText(), tpYField.getText(),
                xMinField.getText(), zMinField.getText(), xMaxField.getText(), zMaxField.getText(),
                currentUnit == 1, excludeMode, selectedBiomes, avoidSlimes());
        } catch (SearchRequest.InputException ex) {
            showInputError(ex);
            return;
        }
        startSearch(request);
    }

    private void startSearch(SearchRequest request) {
        searching = true;
        boolean turbo = precisionSeg.getSelectedIndex() == 1;
        boolean nether = dimension == 1;
        resultsApproximate = false;
        resultsTargetSide = request.targetSide;
        results.clear();
        resultModel.setRows(List.of());
        resultModel.fireTableDataChanged();
        resultModel.setRows(results);
        table.clearSelection();
        setHoverActionRow(-1);
        copyAllButton.setEnabled(false);
        resultCountPill.setText(turbo ? "极速预筛中…" : "计算中…");
        resultCountPill.setForeground(Theme.AMBER);
        progressBar.setValue(0);
        progressTimer.start();
        searchStartNanos = System.nanoTime();
        boolean large = (long) request.chunksX * request.chunksZ > 500_000L;
        boolean veryLarge = (long) request.chunksX * request.chunksZ > SearchRequest.IN_MEMORY_SCAN_CHUNKS;
        int wanted = request.targetSide;
        String goal = wanted + " × " + wanted;
        if (turbo) {
            setStatus(veryLarge
                ? "超大范围低内存流式搜索中…寻找 " + goal + " 目标（中心列预筛），找到即停，可随时停止"
                : "极速预筛中…寻找 " + goal + " 目标（仅中心列预筛），找到即停，可随时停止", Theme.TEXT_SOFT);
        } else if (veryLarge) {
            setStatus("超大范围低内存流式搜索中…寻找 " + goal + " 目标，找到即停，可随时停止", Theme.TEXT_SOFT);
        } else if (nether) {
            setStatus(large ? "地狱搜索中…寻找 " + goal + " 目标，找到即停，可随时停止"
                : "正在搜索地狱群系 " + goal + " 目标，找到即停…", Theme.TEXT_SOFT);
        } else {
            setStatus(large ? "大范围搜索中…寻找 " + goal + " 目标，找到即停，可随时停止"
                : "正在搜索 " + goal + " 目标空置域，找到即停…", Theme.TEXT_SOFT);
        }
        timeLabel.setText("已用 00:00");
        if (turbo) {
            setEmptyState("正在寻找 " + goal + " 目标…", nether
                ? "只检查每区块的中心列；下界群系不随高度变化。<br>达到目标立即停止；这只是近似预筛，未逐列验证。"
                : "只检查每区块的中心列；达到目标立即停止。<br>极速模式未逐列验证，结果可能误报。");
        } else if (nether) {
            setEmptyState("正在搜索地狱 " + goal + " 目标…", "正在逐列检查全部 4×4 列的下界群系，<br>找到第一个 " + goal + " 合格正方形立即输出。");
        } else {
            setEmptyState("正在搜索 " + goal + " 目标空置域…", "正在逐列检查 Y −64…319 的全部群系" + (request.avoidSlimes ? "及史莱姆区块" : "")
                + "，<br>找到第一个 " + goal + " 合格正方形立即输出。");
        }
        tableCardLayout.show(tableCards, "empty");
        resetStats(true);
        if (turbo) {
            sideStat.setSub("中心列极速预筛中…");
            areaStat.setSub("极速预筛中（近似）");
            targetStat.setSub("极速近似 · 未逐列验证");
        }
        startButton.setText("停止搜索");
        startButton.setKind(Components.ButtonKind.DANGER);
        startButton.setIcon(Theme.icon("stop", 15, Theme.DANGER));
        startButton.setEnabled(true);
        SearchWorker worker = new SearchWorker(request, turbo, nether);
        activeWorker = worker;
        worker.execute();
    }

    private void stopSearch() {
        SearchWorker worker = activeWorker;
        if (worker != null) {
            worker.requestCancel();
            startButton.setText("正在停止…");
            startButton.setEnabled(false);
            setStatus("正在停止，请稍候…", Theme.AMBER);
        }
    }

    private void finishSearchButton() {
        searching = false;
        startButton.setEnabled(true);
        startButton.setKind(Components.ButtonKind.PRIMARY);
        startButton.setText("开始查找");
        startButton.setIcon(Theme.icon("play", 17, Theme.INK));
    }

    private void tickProgress() {
        SearchWorker worker = activeWorker;
        if (worker == null) return;
        NativeEngine engine = worker.engine;
        double p = engine == null ? 0.0 : engine.progress();
        progressBar.setValue(p);
        long elapsedMs = (System.nanoTime() - searchStartNanos) / 1_000_000L;
        StringBuilder sb = new StringBuilder("已用 ").append(formatDuration(elapsedMs));
        if (p > 0.97) sb.append("  ·  正在整理结果");
        else if (p > 0.02) {
            long remaining = (long) (elapsedMs * (1.0 - p) / p);
            sb.append("  ·  ").append((int) Math.round(p * 100)).append("%  ·  预计剩余 ").append(formatDuration(remaining));
        } else sb.append("  ·  正在初始化");
        timeLabel.setText(sb.toString());
    }

    private final class SearchWorker extends SwingWorker<SearchOutcome, Void> {
        private final SearchRequest request;
        private final boolean turbo;
        private final boolean nether;
        private volatile NativeEngine engine;
        private volatile boolean cancelRequested;

        SearchWorker(SearchRequest request, boolean turbo, boolean nether) {
            this.request = request;
            this.turbo = turbo;
            this.nether = nether;
        }

        void requestCancel() {
            cancelRequested = true;
            NativeEngine e = engine;
            if (e != null) e.cancel();
        }

        @Override protected SearchOutcome doInBackground() {
            long start = System.nanoTime();
            NativeEngine e = null;
            try {
                e = new NativeEngine(request.seed, request.minChunkX, request.minChunkZ, request.chunksX, request.chunksZ,
                    request.allowed, request.topK, turbo ? 1 : 0, nether ? 1 : 0,
                    request.targetSide, request.avoidSlimes);
                engine = e;
                if (cancelRequested) e.cancel();
                int code = e.run();
                List<NativeEngine.SearchResult> out = code == 0 ? List.copyOf(e.results()) : List.of();
                return new SearchOutcome(code == 0 ? 0 : 1, out, null, (System.nanoTime() - start) / 1_000_000L);
            } catch (Throwable t) {
                return new SearchOutcome(2, List.of(), t, (System.nanoTime() - start) / 1_000_000L);
            }
        }

        @Override protected void done() {
            progressTimer.stop();
            activeWorker = null;
            NativeEngine finishedEngine = engine;
            if (finishedEngine != null) {
                try { finishedEngine.close(); } catch (Throwable ignored) { }
            }
            SearchOutcome outcome;
            try {
                outcome = get();
            } catch (Throwable t) {
                outcome = new SearchOutcome(2, List.of(), t, 0);
            }
            finishSearchButton();
            if (outcome.status == 2) {
                Throwable error = outcome.error;
                if (error != null) error.printStackTrace();
                String msg = error == null ? "未知错误" : (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
                setStatus("计算失败：" + msg, Theme.DANGER);
                timeLabel.setText("用时 " + formatDuration(outcome.elapsedMs));
                progressBar.setValue(0);
                resultCountPill.setText("计算失败");
                resultCountPill.setForeground(Theme.DANGER);
                setEmptyState("计算没有完成", "计算引擎返回了错误。请检查左侧范围与输入；<br>如果问题持续出现，请重新启动程序。");
                tableCardLayout.show(tableCards, "empty");
                resetStats(false);
                return;
            }
            if (outcome.status == 1) {
                setStatus("已停止搜索 · 没有保存未完成的中间结果", Theme.AMBER);
                timeLabel.setText("用时 " + formatDuration(outcome.elapsedMs));
                progressBar.setValue(0);
                resultCountPill.setText("已停止");
                resultCountPill.setForeground(Theme.AMBER);
                setEmptyState("搜索已停止", "没有生成新的结果。可以调整条件后再次点击「开始查找」。");
                tableCardLayout.show(tableCards, "empty");
                resetStats(false);
                return;
            }
            results.clear();
            results.addAll(outcome.rows);
            resultsApproximate = turbo;
            resultModel.setRows(results);
            progressBar.setValue(1.0);
            timeLabel.setText("用时 " + formatDuration(outcome.elapsedMs));
            int goalSide = request.targetSide;
            String goalText = goalSide + " × " + goalSide;
            if (results.isEmpty()) {
                if (turbo) {
                    setStatus((nether ? "地狱" : "") + "极速近似完成 · 未找到 " + goalText + " 目标（仅中心列预筛，未逐列验证）", Theme.AMBER);
                    resultCountPill.setText("极速近似 · 0 个");
                } else {
                    setStatus((nether ? "地狱" : "") + "搜索完成 · 范围内没有找到 " + goalText + " 目标空置域", Theme.AMBER);
                    resultCountPill.setText("0 个结果");
                }
                resultCountPill.setForeground(Theme.AMBER);
                if (turbo) {
                    setEmptyState("极速预筛没有找到 " + goalText + " 目标",
                        "极速模式只检查每区块的一个中心列，已扫描整个范围。<br>"
                            + (request.avoidSlimes ? "目标内无史莱姆区块的条件很稀有，可尝试缩小目标或关闭史莱姆筛选。<br>" : "")
                            + "请切回「标准 · 逐列全高度」确认，或调整目标、范围与群系条件。");
                } else {
                    if (nether) {
                        setEmptyState("没有找到地狱 " + goalText + " 目标空置域",
                            "已经扫描整个范围。可以尝试缩小目标、扩大搜索范围、减少排除的地狱群系，或改用「只包含所选群系」模式。<br>下界群系按 4×4 格逐列检查全部区域（群系不随高度变化）。");
                    } else {
                        setEmptyState("没有找到 " + goalText + " 目标空置域",
                            (request.avoidSlimes ? "目标区域内完全没有史莱姆区块的条件非常稀有，可尝试缩小目标或关闭史莱姆筛选。<br>" : "")
                                + "已经扫描整个范围。可以尝试缩小目标、扩大搜索范围、减少排除的群系，或改用「只包含所选群系」模式。<br>全高度严格检查会淘汰任意高度出现不允许群系的区域。");
                    }
                }
                tableCardLayout.show(tableCards, "empty");
                copyAllButton.setEnabled(false);
                resetStats(false);
                markNoResultsStats(request.targetSide, turbo, nether);
            } else {
                tableCardLayout.show(tableCards, "table");
                table.clearSelection();
                copyAllButton.setEnabled(true);
                resultCountPill.setText(turbo ? "极速近似 · " + results.size() + " 个" : results.size() + " 个空置域");
                resultCountPill.setForeground(turbo ? Theme.AMBER : Theme.ACCENT);
                if (turbo) {
                    setStatus("极速近似完成 · 找到 " + results.size() + " 个 " + goalText
                        + " 目标（仅中心列预筛，可能误报；未逐列验证）", Theme.AMBER);
                } else {
                    setStatus((nether ? "地狱" : "") + "搜索完成 · 找到 " + results.size() + " 个 " + goalText + " 目标空置域"
                        + (request.avoidSlimes ? " · 区域内无史莱姆区块" : "") + "（达标即停）", Theme.ACCENT);
                }
                updateStats(results, request.targetSide, turbo, nether);
            }
        }
    }

    private record SearchOutcome(int status, List<NativeEngine.SearchResult> rows, Throwable error, long elapsedMs) {}

    private void resetStats(boolean running) {
        sideStat.setValue("—", Theme.TEXT_SOFT);
        sideStat.setSub(running ? "正在搜索…" : "等待搜索");
        areaStat.setValue("—", Theme.TEXT_SOFT);
        areaStat.setSub("等待搜索");
        targetStat.setValue("—", Theme.TEXT_SOFT);
        try {
            int target = SearchRequest.parseInt(targetField.getText(), "target", "目标边长", 1, 1_000_000);
            targetStat.setSub("目标 " + target + " × " + target + " 区块");
        } catch (SearchRequest.InputException ex) {
            targetStat.setSub("目标无效");
        }
    }

    private void markNoResultsStats(int target, boolean turbo, boolean nether) {
        sideStat.setSub(turbo ? "中心列预筛没有找到目标（近似）"
            : "整个范围都没有找到目标空置域");
        areaStat.setSub(turbo ? "极速近似 · 没有结果" : "没有结果");
        targetStat.setSub("目标 " + target + " × " + target + " 区块 · " + (turbo ? "预筛无结果" : "无合格区域"));
    }

    private void updateStats(List<NativeEngine.SearchResult> rows, int target, boolean turbo, boolean nether) {
        NativeEngine.SearchResult top = rows.get(0);
        int side = top.sideChunks();
        sideStat.setValue(side + " × " + side + " 区块", Theme.ACCENT);
        sideStat.setSub(Theme.fmt((long) side * 16) + " × " + Theme.fmt((long) side * 16) + " 格");
        areaStat.setValue(Theme.fmt(top.areaBlocks()) + " 格²", Theme.CYAN);
        areaStat.setSub(turbo ? "极速近似 · 未逐列验证" : Theme.fmt((long) side * side) + " 区块² · 达标结果");
        if (turbo) {
            sideStat.setSub("仅中心列预筛 · 结果可能误报");
            targetStat.setValue("预筛达标", Theme.ACCENT);
            targetStat.setSub("极速近似 · 请切回标准模式确认");
            return;
        }
        if (side >= target) {
            targetStat.setValue("已达标", Theme.ACCENT);
            targetStat.setSub("达到目标 " + target + " × " + target + " 区块" + (rows.size() > 1 ? " · 共 " + rows.size() + " 个" : ""));
        } else {
            targetStat.setValue("未达标", Theme.AMBER);
            targetStat.setSub("目标 " + target + " × " + target + " · 最大仅 " + side + " × " + side);
        }
    }

    private void setStatus(String text, Color color) {
        statusLabel.setText(text);
        statusLabel.setForeground(color);
    }

    private static String formatDuration(long ms) {
        long total = Math.max(0, ms) / 1000L;
        long h = total / 3600, m = (total % 3600) / 60, s = total % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%02d:%02d", m, s);
    }

    // --------------------------------------------------------------- clipboard
    private static String tpCommand(NativeEngine.SearchResult r, int y) {
        return "/tp @s " + r.centerX() + " " + y + " " + r.centerZ();
    }

    private Integer currentTpYOrNull() {
        try {
            return SearchRequest.parseInt(tpYField.getText(), "tpY", "TP 高度", -64, 320);
        } catch (SearchRequest.InputException e) {
            return null;
        }
    }

    private void copyTp(int row) {
        if (row < 0 || row >= results.size()) return;
        Integer y = currentTpYOrNull();
        if (y == null) {
            showInputError(new SearchRequest.InputException("tpY", "TP 高度必须是 −64…320 的整数，才能复制指令。"));
            return;
        }
        String cmd = tpCommand(results.get(row), y);
        if (copyToClipboard(cmd)) {
            setStatus("已复制第 " + (row + 1) + " 条 TP 指令：" + cmd, Theme.ACCENT);
            table.requestFocusInWindow();
            table.setRowSelectionInterval(row, row);
        } else {
            setStatus("复制失败：系统剪贴板暂时不可用，请稍后再点一次。", Theme.DANGER);
        }
    }

    private void copyAll() {
        if (results.isEmpty()) return;
        Integer y = currentTpYOrNull();
        if (y == null) {
            showInputError(new SearchRequest.InputException("tpY", "TP 高度必须是 −64…320 的整数，才能复制指令。"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (NativeEngine.SearchResult r : results) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(tpCommand(r, y));
        }
        if (copyToClipboard(sb.toString())) {
            setStatus("已复制全部 " + results.size() + " 条 TP 指令 · 每行一条 · Y = " + y, Theme.ACCENT);
        } else {
            setStatus("复制失败：系统剪贴板暂时不可用，请稍后再试。", Theme.DANGER);
        }
    }

    private static boolean copyToClipboard(String text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
            return true;
        } catch (IllegalStateException ex) {
            try {
                Thread.sleep(60);
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        } catch (Exception ex) {
            return false;
        }
    }

    private void setHoverActionRow(int row) {
        if (hoverActionRow == row) return;
        hoverActionRow = row;
        if (table != null) {
            table.setCursor(row >= 0 ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            int first = Math.max(0, Math.min(hoverActionRow, row));
            int second = Math.max(0, Math.max(hoverActionRow, row));
            if (first < resultModel.getRowCount()) table.repaint();
        }
    }

    // --------------------------------------------------------------- table parts
    private static final String[] COLUMNS = {"#", "边长 · 达标情况", "面积（达标）", "中心坐标 (X, Z)", "空置域范围（方块）", "操作"};

    private final class ResultModel extends AbstractTableModel {
        private List<NativeEngine.SearchResult> rows = List.of();

        void setRows(List<NativeEngine.SearchResult> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }
        @Override public Object getValueAt(int row, int column) { return rows.get(row); }
        @Override public boolean isCellEditable(int row, int column) { return false; }
    }

    private final class HeaderRenderer extends DefaultTableCellRenderer {
        HeaderRenderer() { setHorizontalAlignment(CENTER); }
        @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                                 boolean focus, int row, int col) {
            JLabel l = (JLabel) super.getTableCellRendererComponent(t, value, selected, focus, row, col);
            l.setFont(Theme.FONT_LABEL);
            l.setForeground(Theme.TEXT_SOFT);
            l.setBackground(new Color(11, 22, 39));
            l.setOpaque(true);
            l.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER_SOFT),
                BorderFactory.createEmptyBorder(10, 6, 10, 6)));
            l.setHorizontalAlignment(CENTER);
            return l;
        }
    }

    private final class ResultRenderer extends DefaultTableCellRenderer {
        ResultRenderer() { setVerticalAlignment(CENTER); }

        @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                                 boolean hasFocus, int row, int column) {
            JLabel l = (JLabel) super.getTableCellRendererComponent(t, "", isSelected, false, row, column);
            if (row < 0 || row >= results.size()) return l;
            NativeEngine.SearchResult r = results.get(row);
            l.setIcon(null);
            l.setOpaque(true);
            l.setBackground(isSelected ? new Color(24, 52, 69) : (row % 2 == 0 ? Theme.SURFACE : new Color(17, 31, 51)));
            l.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
            l.setHorizontalAlignment(SwingConstants.LEFT);
            l.setVerticalAlignment(SwingConstants.CENTER);
            l.setForeground(Theme.TEXT_SOFT);
            l.setFont(Theme.FONT);
            switch (column) {
                case 0 -> {
                    l.setText(String.format("%02d", row + 1));
                    l.setFont(Theme.MONO_SMALL);
                    l.setForeground(Theme.MUTED);
                    l.setHorizontalAlignment(SwingConstants.CENTER);
                    l.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
                }
                case 1 -> {
                    // Snapshot from the search that produced these rows, not the
                    // live editable target field: editing target later must not
                    // flip an already-finished row between 达标 / 未达标.
                    boolean hit = r.sideChunks() >= resultsTargetSide;
                    // HTML text does not inherit Java's logical-font fallback;
                    // use the UI family for every cell that mixes numbers and Chinese.
                    l.setFont(Theme.FONT_BOLD);
                    l.setForeground(Theme.TEXT);
                    if (resultsApproximate) {
                        l.setText("<html><b>" + r.sideChunks() + " × " + r.sideChunks()
                            + "</b><br><font color='#ffc764'><b>○ 近似预筛</b></font></html>");
                    } else {
                        l.setText("<html><b>" + r.sideChunks() + " × " + r.sideChunks() + "</b>"
                            + "<br><font color='" + (hit ? "#3fe7b4" : "#ffc764") + "'><b>" + (hit ? "● 已达标" : "○ 未达标")
                            + "</b></font></html>");
                    }
                }
                case 2 -> {
                    l.setFont(Theme.FONT_BOLD);
                    l.setForeground(Theme.TEXT);
                    l.setText("<html><b>" + Theme.fmt(r.areaBlocks()) + "</b> 格²<br><font color='#7c94aa' size='2'>"
                        + Theme.fmt((long) r.sideChunks() * r.sideChunks()) + " 区块²</font></html>");
                }
                case 3 -> {
                    l.setFont(Theme.FONT_BOLD);
                    l.setForeground(Theme.TEXT);
                    String kind = (r.sideChunks() & 1) == 1 ? "中心区块的方块中心" : "偶数边长 · 四区块交点";
                    l.setText("<html><b>(" + r.centerX() + ", " + r.centerZ() + ")</b><br><font color='#7c94aa' size='2'>"
                        + kind + "</font></html>");
                }
                case 4 -> {
                    l.setFont(Theme.FONT_SMALL);
                    l.setForeground(Theme.TEXT_SOFT);
                    l.setText("<html>X <b>" + r.minBlockX() + "</b> ～ <b>" + r.maxBlockX()
                        + "</b><br>Z <b>" + r.minBlockZ() + "</b> ～ <b>" + r.maxBlockZ() + "</b></html>");
                }
                default -> { }
            }
            return l;
        }
    }

    private final class ActionRenderer extends JPanel implements TableCellRenderer {
        ActionRenderer() { setOpaque(false); }

        @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                                 boolean hasFocus, int row, int col) {
            putClientProperty("active", row == hoverActionRow || isSelected);
            return this;
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            int w = getWidth(), h = getHeight();
            int bw = Math.min(94, w - 12), bh = 29;
            float x = (w - bw) / 2f, y = (h - bh) / 2f;
            boolean active = Boolean.TRUE.equals(getClientProperty("active"));
            RoundRectangle2D.Float rr = new RoundRectangle2D.Float(x, y, bw, bh, 10, 10);
            g.setColor(active ? new Color(25, 75, 80) : new Color(17, 48, 58));
            g.fill(rr);
            g.setColor(Theme.alpha(Theme.ACCENT, active ? 220 : 115));
            g.draw(rr);
            Icon icon = Theme.icon("copy", 13, Theme.ACCENT);
            icon.paintIcon(this, g, (int) x + 10, (int) y + (bh - 13) / 2);
            g.setFont(Theme.FONT_BOLD);
            g.setColor(Theme.ACCENT);
            FontMetrics fm = g.getFontMetrics();
            int baseline = (int) (y + (bh - fm.getHeight()) / 2f + fm.getAscent());
            g.drawString("复制 TP", (int) x + 29, baseline);
            g.dispose();
        }
    }

    // ------------------------------------------------------------- small widgets
    private static final class StatCard extends Components.RoundedPanel {
        private final JLabel value;
        private final JLabel sub;
        private final Color accent;

        StatCard(String caption, Color accent) {
            super(new GridBagLayout(), Theme.SURFACE, 16, Theme.BORDER_SOFT);
            this.accent = accent;
            setBorder(BorderFactory.createEmptyBorder(11, 16, 11, 12));
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = 0; c.gridy = 0; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
            c.anchor = GridBagConstraints.WEST;
            JLabel cap = new JLabel(caption);
            cap.setFont(Theme.FONT_SMALL);
            cap.setForeground(Theme.MUTED);
            add(cap, c);
            c.gridy = 1; c.insets = new Insets(1, 0, 0, 0);
            value = new JLabel("—");
            value.setFont(Theme.FONT_VALUE);
            value.setForeground(Theme.TEXT_SOFT);
            add(value, c);
            c.gridy = 2; c.insets = new Insets(1, 0, 0, 0);
            sub = new JLabel("等待搜索");
            sub.setFont(Theme.FONT_TINY);
            sub.setForeground(Theme.MUTED);
            add(sub, c);
        }

        void setValue(String text, Color color) {
            value.setText(text);
            value.setForeground(color);
            revalidate();
            repaint();
        }

        void setSub(String text) { sub.setText(text); revalidate(); repaint(); }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.aa(g);
            g.setColor(accent);
            g.fill(new RoundRectangle2D.Float(0, 17, 3.2f, getHeight() - 34f, 3.2f, 3.2f));
            g.dispose();
        }
    }

    private static final class BackdropPanel extends JPanel {
        BackdropPanel(LayoutManager layout) {
            super(layout);
            setOpaque(false);
        }

        @Override protected void paintComponent(Graphics graphics) {
            int w = getWidth(), h = getHeight();
            Graphics2D g = (Graphics2D) graphics.create();
            g.setPaint(new GradientPaint(0, 0, new Color(7, 14, 27), w, h, new Color(10, 21, 37)));
            g.fillRect(0, 0, w, h);
            Theme.aa(g);
            if (w > 0 && h > 0) {
                float r = Math.max(w, h) * 0.40f;
                g.setPaint(new RadialGradientPaint(new java.awt.geom.Point2D.Float(w * .12f, 0), r,
                    new float[] {0f, 1f}, new Color[] {Theme.alpha(Theme.ACCENT, 24), Theme.alpha(Theme.ACCENT, 0)}));
                g.fillRect(0, 0, w, h);
                g.setPaint(new RadialGradientPaint(new java.awt.geom.Point2D.Float(w * .95f, h * .88f), r,
                    new float[] {0f, 1f}, new Color[] {Theme.alpha(Theme.CYAN, 20), Theme.alpha(Theme.CYAN, 0)}));
                g.fillRect(0, 0, w, h);
                g.setColor(new Color(92, 143, 170, 18));
                g.setStroke(new BasicStroke(1f));
                int step = 42;
                for (int x = 28; x < w; x += step) {
                    for (int y = 105; y < h; y += step) {
                        g.fillOval(x, y, 1, 1);
                    }
                }
            }
            g.dispose();
            super.paintComponent(graphics);
        }
    }
}
