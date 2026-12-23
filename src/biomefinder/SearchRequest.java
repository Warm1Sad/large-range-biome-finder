package biomefinder;

import java.math.BigInteger;
import java.util.Set;

/** Validated, immutable snapshot of one search. */
final class SearchRequest {
    static final long MAX_BLOCK_COORD = 29_999_984L;
    static final int MAX_CHUNK_COORD = 1_874_999;
    /** Native keeps one byte per chunk up to this size; larger scans stream rows with bounded memory. */
    static final long IN_MEMORY_SCAN_CHUNKS = 128_000_000L;
    static final int MAX_RESULTS = 500;

    static final class InputException extends Exception {
        final String field;
        InputException(String field, String message) {
            super(message);
            this.field = field;
        }
    }

    final long seed;
    final int targetSide;
    final int topK;
    final int tpY;
    final int minChunkX;
    final int minChunkZ;
    final int chunksX;
    final int chunksZ;
    final boolean excludeMode;
    final boolean avoidSlimes;
    final Set<Integer> selected;
    final byte[] allowed;

    private SearchRequest(long seed, int targetSide, int topK, int tpY, int minChunkX, int minChunkZ,
                          int chunksX, int chunksZ, boolean excludeMode, boolean avoidSlimes,
                          Set<Integer> selected, byte[] allowed) {
        this.seed = seed;
        this.targetSide = targetSide;
        this.topK = topK;
        this.tpY = tpY;
        this.minChunkX = minChunkX;
        this.minChunkZ = minChunkZ;
        this.chunksX = chunksX;
        this.chunksZ = chunksZ;
        this.excludeMode = excludeMode;
        this.avoidSlimes = avoidSlimes;
        this.selected = Set.copyOf(selected);
        this.allowed = allowed;
    }

    static SearchRequest parse(String seedText, String targetText, String topKText, String tpYText,
                               String xMinText, String zMinText, String xMaxText, String zMaxText,
                               boolean chunkUnits, boolean excludeMode, Set<Integer> selected)
            throws InputException {
        return parse(seedText, targetText, topKText, tpYText, xMinText, zMinText, xMaxText, zMaxText,
            chunkUnits, excludeMode, selected, false);
    }

    static SearchRequest parse(String seedText, String targetText, String topKText, String tpYText,
                               String xMinText, String zMinText, String xMaxText, String zMaxText,
                               boolean chunkUnits, boolean excludeMode, Set<Integer> selected, boolean avoidSlimes)
            throws InputException {
        long seed = parseSeed(seedText);
        int target = parseInt(targetText, "target", "目标边长", 1, 1_000_000);
        int topK = parseInt(topKText, "topK", "结果数量", 1, MAX_RESULTS);
        int tpY = parseInt(tpYText, "tpY", "TP 高度", -64, 320);
        long xMin = parseCoordinate(xMinText, "xMin", "X 最小值");
        long zMin = parseCoordinate(zMinText, "zMin", "Z 最小值");
        long xMax = parseCoordinate(xMaxText, "xMax", "X 最大值");
        long zMax = parseCoordinate(zMaxText, "zMax", "Z 最大值");

        long minCx, maxCx, minCz, maxCz;
        if (chunkUnits) {
            if (Math.abs(xMin) > MAX_CHUNK_COORD || Math.abs(xMax) > MAX_CHUNK_COORD
                || Math.abs(zMin) > MAX_CHUNK_COORD || Math.abs(zMax) > MAX_CHUNK_COORD) {
                throw new InputException("range", "区块坐标超出世界边界（±1,874,999 区块）。");
            }
            minCx = xMin; maxCx = xMax; minCz = zMin; maxCz = zMax;
        } else {
            if (Math.abs(xMin) > MAX_BLOCK_COORD || Math.abs(xMax) > MAX_BLOCK_COORD
                || Math.abs(zMin) > MAX_BLOCK_COORD || Math.abs(zMax) > MAX_BLOCK_COORD) {
                throw new InputException("range", "方块坐标超出世界边界（±29,999,984 格）。");
            }
            // Only chunks completely contained in the requested block range
            // participate. A chunk c occupies blocks [16c, 16c+15].
            minCx = Math.ceilDiv(xMin, 16L);
            maxCx = Math.floorDiv(xMax - 15L, 16L);
            minCz = Math.ceilDiv(zMin, 16L);
            maxCz = Math.floorDiv(zMax - 15L, 16L);
        }
        if (xMin > xMax || zMin > zMax) {
            throw new InputException("range", "范围的最小值不能大于最大值，请检查 X、Z 四至。");
        }
        if (maxCx < minCx || maxCz < minCz) {
            throw new InputException("range", "这个范围连 1 个完整区块都容纳不下，请扩大范围或切换到「区块」单位。");
        }
        long width = maxCx - minCx + 1;
        long height = maxCz - minCz + 1;

        if (!excludeMode && selected.isEmpty())
            throw new InputException("biomes", "「只允许所选群系」模式至少需要勾选一个群系。");

        byte[] allowed = BiomeCatalog.allowedMask(excludeMode, selected);
        return new SearchRequest(seed, target, topK, tpY, (int) minCx, (int) minCz,
            (int) width, (int) height, excludeMode, avoidSlimes, selected, allowed);
    }

    static long parseSeed(String text) throws InputException {
        String s = clean(text);
        if (s.isEmpty()) throw new InputException("seed", "请输入世界种子。");
        boolean negative = false;
        if (s.startsWith("+") || s.startsWith("-")) {
            negative = s.charAt(0) == '-';
            s = s.substring(1);
        }
        if (s.isEmpty()) throw new InputException("seed", "种子格式不正确。");
        try {
            if (s.startsWith("0x") || s.startsWith("0X")) {
                String hex = s.substring(2);
                if (hex.isEmpty() || hex.length() > 16 || !hex.matches("[0-9a-fA-F]+"))
                    throw new InputException("seed", "十六进制种子应为 0x 加 1～16 位十六进制数字（例如 0x1234ABCD）。");
                BigInteger value = new BigInteger(hex, 16);
                if (negative) value = value.negate();
                if (value.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0)
                    throw new InputException("seed", "种子超出 64 位有符号整数范围。");
                return value.longValue();
            }
            if (!s.matches("[0-9]+")) throw new InputException("seed", "种子应为十进制整数或 0x 开头的十六进制数。");
            BigInteger value = new BigInteger(s);
            if (negative) value = value.negate();
            if (value.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0
                || value.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0)
                throw new InputException("seed", "十进制种子超出 64 位有符号整数范围（-9223372036854775808 ～ 9223372036854775807）。");
            return value.longValue();
        } catch (NumberFormatException e) {
            throw new InputException("seed", "种子格式不正确。");
        }
    }

    static String clean(String text) {
        if (text == null) return "";
        return text.replace(",", "").replace("_", "").replace("，", "").replace(" ", "").trim();
    }

    static int parseInt(String text, String field, String label, int min, int max) throws InputException {
        String s = clean(text);
        if (s.isEmpty()) throw new InputException(field, "请输入" + label + "。");
        try {
            long v = Long.parseLong(s);
            if (v < min || v > max)
                throw new InputException(field, label + "必须在 " + Theme.fmt(min) + " ～ " + Theme.fmt(max) + " 之间。");
            return (int) v;
        } catch (NumberFormatException e) {
            throw new InputException(field, label + "必须是整数。");
        }
    }

    static long parseCoordinate(String text, String field, String label) throws InputException {
        String s = clean(text);
        if (s.isEmpty()) throw new InputException(field, "请填写" + label + "。");
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw new InputException(field, label + "必须是整数坐标。");
        }
    }
}
