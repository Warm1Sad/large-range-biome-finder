package biomefinder;

import java.awt.Color;
import java.util.*;

/** All 56 Overworld biomes that generate in Minecraft Java 26.3. */
final class BiomeCatalog {
    private BiomeCatalog() {}

    record Entry(int id, String zh, String en, Color color) {
        String tooltip() {
            return "<html><b style='font-size:12px'>" + Components.escapeHtml(zh) + "</b><br>"
                + "<span style='color:#7b91a8'>minecraft:" + en + " · 群系 ID " + id + "</span></html>";
        }
    }

    private static Color c(int rgb) { return new Color(rgb); }

    static final List<Entry> ALL = List.of(
        new Entry(0, "海洋", "ocean", c(0x3869C9)),
        new Entry(1, "平原", "plains", c(0x7ACB62)),
        new Entry(2, "沙漠", "desert", c(0xE6C86C)),
        new Entry(3, "风袭丘陵", "windswept_hills", c(0x99A39B)),
        new Entry(4, "森林", "forest", c(0x429C5B)),
        new Entry(5, "针叶林", "taiga", c(0x4B9085)),
        new Entry(6, "沼泽", "swamp", c(0x688056)),
        new Entry(7, "河流", "river", c(0x4A9DE2)),
        new Entry(10, "冻洋", "frozen_ocean", c(0x7F95E4)),
        new Entry(11, "冻河", "frozen_river", c(0x90B9E3)),
        new Entry(12, "雪原", "snowy_plains", c(0xD9E5ED)),
        new Entry(14, "蘑菇岛", "mushroom_fields", c(0xB688D6)),
        new Entry(16, "沙滩", "beach", c(0xDDD19D)),
        new Entry(21, "丛林", "jungle", c(0x4AB94D)),
        new Entry(23, "稀疏丛林", "sparse_jungle", c(0x77B862)),
        new Entry(24, "深海", "deep_ocean", c(0x294DA8)),
        new Entry(25, "石岸", "stony_shore", c(0xA8AAA3)),
        new Entry(26, "积雪沙滩", "snowy_beach", c(0xC7D8E8)),
        new Entry(27, "桦木森林", "birch_forest", c(0x8DC374)),
        new Entry(29, "黑森林", "dark_forest", c(0x28623F)),
        new Entry(30, "积雪针叶林", "snowy_taiga", c(0x96C7D0)),
        new Entry(32, "原始松木针叶林", "old_growth_pine_taiga", c(0x6D8970)),
        new Entry(34, "风袭森林", "windswept_forest", c(0x64886D)),
        new Entry(35, "热带草原", "savanna", c(0xB8B45F)),
        new Entry(36, "热带高原", "savanna_plateau", c(0xAAA94F)),
        new Entry(37, "恶地", "badlands", c(0xD18151)),
        new Entry(38, "疏林恶地", "wooded_badlands", c(0xBC9268)),
        new Entry(44, "暖水海洋", "warm_ocean", c(0x30BEC6)),
        new Entry(45, "温水海洋", "lukewarm_ocean", c(0x369CC8)),
        new Entry(46, "冷水海洋", "cold_ocean", c(0x3A7EC6)),
        new Entry(48, "温水深海", "deep_lukewarm_ocean", c(0x277CA6)),
        new Entry(49, "冷水深海", "deep_cold_ocean", c(0x2D5FAB)),
        new Entry(50, "冰冻深海", "deep_frozen_ocean", c(0x607CD1)),
        new Entry(129, "向日葵平原", "sunflower_plains", c(0xE8D35F)),
        new Entry(131, "风袭沙砾丘陵", "windswept_gravelly_hills", c(0xA69F96)),
        new Entry(132, "繁花森林", "flower_forest", c(0x7BCB84)),
        new Entry(140, "冰刺之地", "ice_spikes", c(0xC8E8F5)),
        new Entry(155, "原始桦木森林", "old_growth_birch_forest", c(0x7DB16F)),
        new Entry(160, "原始云杉针叶林", "old_growth_spruce_taiga", c(0x52806E)),
        new Entry(163, "风袭热带草原", "windswept_savanna", c(0xC2AA60)),
        new Entry(165, "风蚀恶地", "eroded_badlands", c(0xDB8C57)),
        new Entry(168, "竹林", "bamboo_jungle", c(0x6DCB59)),
        new Entry(174, "溶洞", "dripstone_caves", c(0xB08C7E)),
        new Entry(175, "繁茂洞穴", "lush_caves", c(0x4FBA91)),
        new Entry(177, "草甸", "meadow", c(0x9BC884)),
        new Entry(178, "雪林", "grove", c(0xA4CDD5)),
        new Entry(179, "积雪山坡", "snowy_slopes", c(0xBDDFEB)),
        new Entry(180, "尖峭山峰", "jagged_peaks", c(0xD7E6F0)),
        new Entry(181, "冰封山峰", "frozen_peaks", c(0xADD0E9)),
        new Entry(182, "裸岩山峰", "stony_peaks", c(0x9AA49F)),
        new Entry(183, "深暗之域", "deep_dark", c(0x365D67)),
        new Entry(184, "红树林沼泽", "mangrove_swamp", c(0x659D70)),
        new Entry(185, "樱花树林", "cherry_grove", c(0xF0A9C1)),
        new Entry(186, "苍白之园", "pale_garden", c(0xAEB8B4)),
        new Entry(187, "硫黄洞穴", "sulfur_caves", c(0xC2B85F)),
        new Entry(188, "斑驳森林", "dappled_forest", c(0xC98D57))
    );

    /** The five Nether (地狱/下界) biomes generated in Minecraft Java 26.3. */
    static final List<Entry> NETHER = List.of(
        new Entry(8, "下界荒地", "nether_wastes", c(0x9C403C)),
        new Entry(170, "灵魂沙峡谷", "soul_sand_valley", c(0x765A4B)),
        new Entry(171, "绯红森林", "crimson_forest", c(0xC02F4D)),
        new Entry(172, "诡异森林", "warped_forest", c(0x2E9A8D)),
        new Entry(173, "玄武岩三角洲", "basalt_deltas", c(0x68707D))
    );

    /** The nine ocean biomes; frozen_ocean is also in SNOWY. */
    static final List<Integer> OCEAN_IDS = List.of(0, 10, 24, 44, 45, 46, 48, 49, 50);
    /**
     * Overworld biomes where snow can actually fall at some height in Y -64..319.
     * Verified against the real 26.3 coldEnoughToSnow() rules, not just names:
     * taiga, its old-growth variants, windswept hills/forest/gravelly hills,
     * stony shore and the frozen/deep-frozen oceans can all be snowy on high ground.
     * Frozen oceans overlap OCEAN_IDS, so the union with the 9 oceans is 25 biomes.
     */
    static final List<Integer> SNOWY_IDS = List.of(
        3, 5, 10, 11, 12, 25, 26, 30, 32, 34, 50, 131, 140, 160, 178, 179, 180, 181
    );

    static List<Entry> entriesFor(int dimension) {
        return dimension == 1 ? NETHER : ALL;
    }

    static byte[] allowedMask(boolean excludeMode, Set<Integer> selected) {
        byte[] allowed = new byte[256];
        if (excludeMode) {
            Arrays.fill(allowed, (byte) 1);
            for (int id : selected) if (id >= 0 && id < 256) allowed[id] = 0;
        } else {
            for (Entry e : ALL) if (selected.contains(e.id)) allowed[e.id] = 1;
            for (Entry e : NETHER) if (selected.contains(e.id)) allowed[e.id] = 1;
        }
        return allowed;
    }

    static Entry byId(int id) {
        for (Entry e : ALL) if (e.id == id) return e;
        for (Entry e : NETHER) if (e.id == id) return e;
        return new Entry(id, "未知群系 " + id, "unknown_" + id, Theme.MUTED);
    }

    static boolean containsAll(Set<Integer> selected, Collection<Integer> ids) {
        return selected.containsAll(ids);
    }
}
