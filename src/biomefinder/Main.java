package biomefinder;

import javax.swing.*;
import java.awt.*;

/** Double-click entry point of the single-file executable jar. */
public final class Main {
    private Main() {}

    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            try {
                FinderFrame frame = new FinderFrame();
                frame.setVisible(true);
            } catch (Throwable t) {
                t.printStackTrace();
                try {
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                } catch (Exception ignored) { }
                JOptionPane.showMessageDialog(null,
                    "大范围群系查找器启动失败：\n" + (t.getMessage() == null ? t.toString() : t.getMessage())
                        + "\n\n需要 64 位 Windows 与 Java 26 运行环境。",
                    "启动失败", JOptionPane.ERROR_MESSAGE);
                System.exit(1);
            }
        });
    }
}
