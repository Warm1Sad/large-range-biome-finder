package biomefinder;

import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Thin, dependency-free Foreign Function &amp; Memory bridge to the pinned
 * Cubiomes-based scanner shipped inside this jar.
 */
public final class NativeEngine implements AutoCloseable {
    public static final int ABI = 1;

    public record SearchResult(int chunkX, int chunkZ, int sideChunks, long centerX, long centerZ) {
        public int minBlockX() { return chunkX * 16; }
        public int minBlockZ() { return chunkZ * 16; }
        public int maxBlockX() { return chunkX * 16 + sideChunks * 16 - 1; }
        public int maxBlockZ() { return chunkZ * 16 + sideChunks * 16 - 1; }
        public long areaBlocks() { return (long) sideChunks * sideChunks * 256L; }
    }

    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup LOOKUP;
    private static final MethodHandle H_CREATE;
    private static final MethodHandle H_RUN;
    private static final MethodHandle H_PROGRESS;
    private static final MethodHandle H_CANCEL;
    private static final MethodHandle H_FORCE_STREAM;
    private static final MethodHandle H_COUNT;
    private static final MethodHandle H_GET;
    private static final MethodHandle H_DESTROY;
    private static final MethodHandle H_SAMPLE;
    private static final MethodHandle H_SAMPLE_NETHER;
    private static final MethodHandle H_SLIME;
    private static final MethodHandle H_COLUMN_GOOD;
    private static final MethodHandle H_STATS;
    private static final MethodHandle H_DUMP;
    private static final MethodHandle H_GOOD;

    static {
        try {
            loadNativeLibrary();
            LOOKUP = SymbolLookup.loaderLookup();
            H_CREATE = down("finder_create", FunctionDescriptor.of(
                ValueLayout.ADDRESS, ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
            H_RUN = down("finder_run", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            H_PROGRESS = down("finder_progress", FunctionDescriptor.of(ValueLayout.JAVA_DOUBLE, ValueLayout.ADDRESS));
            H_CANCEL = down("finder_cancel", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
            H_FORCE_STREAM = down("finder_test_force_streaming", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
            H_COUNT = down("finder_result_count", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            H_GET = down("finder_get_result", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            H_DESTROY = down("finder_destroy", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
            H_SAMPLE = down("finder_sample_biome", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
            H_SAMPLE_NETHER = down("finder_sample_nether_biome", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
            H_SLIME = down("finder_is_slime_chunk", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
            H_COLUMN_GOOD = down("finder_column_good", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            H_STATS = down("finder_debug_stats", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            H_DUMP = down("finder_column_dump", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            H_GOOD = down("finder_get_original_good", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            String abi;
            MethodHandle abiHandle = down("finder_abi_version",
                FunctionDescriptor.of(ValueLayout.ADDRESS));
            MemorySegment s = (MemorySegment) abiHandle.invokeExact();
            abi = s.reinterpret(Long.MAX_VALUE).getString(0);
            if (!abi.equals("biome-finder-native/1")) {
                throw new IllegalStateException("Native library ABI mismatch: " + abi);
            }
        } catch (Throwable t) {
            if (t instanceof ExceptionInInitializerError e) throw e;
            throw new ExceptionInInitializerError(t);
        }
    }

    private static void loadNativeLibrary() throws Exception {
        String explicit = System.getProperty("biomefinder.native");
        if (explicit != null && !explicit.isBlank()) {
            System.load(Path.of(explicit).toAbsolutePath().toString());
            return;
        }
        // Best-effort cleanup of copies left by earlier runs. A DLL still in
        // use by another finder window is locked on Windows and safely skipped.
        Path tempRoot = Path.of(System.getProperty("java.io.tmpdir"));
        try (DirectoryStream<Path> stale = Files.newDirectoryStream(tempRoot, "biome_finder_native_v1_*.dll")) {
            for (Path old : stale) {
                try { Files.deleteIfExists(old); } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        try (InputStream in = NativeEngine.class.getResourceAsStream("/native/biome_finder_native.dll")) {
            if (in == null) throw new IllegalStateException("JAR 中缺少原生扫描库");
            // A unique file per process lets several copies of the finder run at
            // once (Windows locks a DLL while it is loaded).
            Path target = Files.createTempFile("biome_finder_native_v1_", ".dll");
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            target.toFile().deleteOnExit();
            try {
                System.load(target.toAbsolutePath().toString());
            } catch (Throwable t) {
                try { Files.deleteIfExists(target); } catch (Exception ignored) { }
                throw t;
            }
        }
    }

    private static MethodHandle down(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(
            LOOKUP.find(name).orElseThrow(() -> new UnsatisfiedLinkError("Missing native symbol: " + name)),
            descriptor);
    }

    private final MemorySegment handle;
    private final Arena arena;

    public NativeEngine(long seed, int minChunkX, int minChunkZ, int chunksX, int chunksZ,
                        byte[] allowed256, int topK) {
        this(seed, minChunkX, minChunkZ, chunksX, chunksZ, allowed256, topK, 0);
    }

    /**
     * @param searchMode 0 = full column-strict, 1 = centre-column prefilter
     *                   (fast approximation, not a proof of full coverage)
     */
    public NativeEngine(long seed, int minChunkX, int minChunkZ, int chunksX, int chunksZ,
                        byte[] allowed256, int topK, int searchMode) {
        this(seed, minChunkX, minChunkZ, chunksX, chunksZ, allowed256, topK, searchMode, 0);
    }

    /**
     * @param dimension 0 = Overworld, 1 = Nether (地狱/下界)
     */
    public NativeEngine(long seed, int minChunkX, int minChunkZ, int chunksX, int chunksZ,
                        byte[] allowed256, int topK, int searchMode, int dimension) {
        this(seed, minChunkX, minChunkZ, chunksX, chunksZ, allowed256, topK, searchMode, dimension, 0, false);
    }

    /**
     * Target search constructor: stops after finding up to {@code topK}
     * non-overlapping squares of exactly {@code targetSide} chunks.
     * {@code avoidSlimes} additionally requires every chunk in a square to be
     * a non-slime chunk (Overworld only).
     */
    public NativeEngine(long seed, int minChunkX, int minChunkZ, int chunksX, int chunksZ,
                        byte[] allowed256, int topK, int searchMode, int dimension,
                        int targetSide, boolean avoidSlimes) {
        if (allowed256 == null || allowed256.length != 256) throw new IllegalArgumentException("allowed256 must have 256 entries");
        // Shared arena: the EDT reads progress and requests cancellation while
        // the worker thread is inside the native call.
        Arena a = Arena.ofShared();
        try {
            MemorySegment mask = a.allocateFrom(ValueLayout.JAVA_BYTE, allowed256);
            int threadCount = Integer.getInteger("biomefinder.threads", 0);
            MemorySegment h = (MemorySegment) H_CREATE.invokeExact(
                seed, minChunkX, minChunkZ, chunksX, chunksZ, mask, topK, threadCount, searchMode, dimension,
                targetSide, avoidSlimes ? 1 : 0);
            if (h.equals(MemorySegment.NULL)) throw new IllegalArgumentException("搜索范围过大或参数无效");
            this.arena = a;
            this.handle = h;
        } catch (Throwable t) {
            a.close();
            throw rethrow(t);
        }
    }

    /** Returns 0 on completion, 1 if cancelled. */
    public void forceStreamingForTest() {
        try {
            H_FORCE_STREAM.invokeExact(handle);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Returns 0 on completion, 1 if cancelled. */
    public int run() {
        try {
            return (int) H_RUN.invokeExact(handle);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public double progress() {
        try {
            return (double) H_PROGRESS.invokeExact(handle);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public void cancel() {
        try {
            H_CANCEL.invokeExact(handle);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public List<SearchResult> results() {
        try {
            int n = (int) H_COUNT.invokeExact(handle);
            List<SearchResult> out = new ArrayList<>(n);
            try (Arena tmp = Arena.ofConfined()) {
                MemorySegment r = tmp.allocate(32);
                for (int i = 0; i < n; i++) {
                    int ok = (int) H_GET.invokeExact(handle, i, r);
                    if (ok != 1) throw new IllegalStateException("读取原生结果失败");
                    out.add(new SearchResult(
                        r.get(ValueLayout.JAVA_INT, 16),
                        r.get(ValueLayout.JAVA_INT, 20),
                        r.get(ValueLayout.JAVA_INT, 24),
                        r.get(ValueLayout.JAVA_LONG, 0),
                        r.get(ValueLayout.JAVA_LONG, 8)));
                }
            }
            return out;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    @Override
    public void close() {
        try {
            H_DESTROY.invokeExact(handle);
        } catch (Throwable t) {
            throw rethrow(t);
        } finally {
            arena.close();
        }
    }

    /** Diagnostic single quart-position biome sample for equivalence checks. */
    public static int sampleBiome(long seed, int x4, int y4, int z4) {
        try {
            return (int) H_SAMPLE.invokeExact(seed, x4, y4, z4);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Nether biome id at a 4-block column (dimension: Nether, y-independent). */
    public static int sampleNetherBiome(long seed, int x4, int z4) {
        try {
            return (int) H_SAMPLE_NETHER.invokeExact(seed, x4, z4);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Minecraft Java 26.3 slime chunk predicate for an Overworld chunk. */
    public static boolean isSlimeChunk(long seed, int chunkX, int chunkZ) {
        try {
            return (int) H_SLIME.invokeExact(seed, chunkX, chunkZ) != 0;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Whether every vertical sample of one 4x4 column is allowed. */
    public static boolean columnGood(long seed, int x4, int z4, byte[] allowed256) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment mask = a.allocateFrom(ValueLayout.JAVA_BYTE, allowed256);
            return (int) H_COLUMN_GOOD.invokeExact(seed, x4, z4, mask) != 0;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** columns tested/passing, good/total chunks, vertical climate lookups. */
    public long[] debugStats() {
        try (Arena tmp = Arena.ofConfined()) {
            MemorySegment out = tmp.allocate(40);
            if ((int) H_STATS.invokeExact(handle, out) != 1) return new long[5];
            long[] values = new long[5];
            for (int i = 0; i < 5; i++) values[i] = out.getAtIndex(ValueLayout.JAVA_LONG, i);
            return values;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Diagnostic: exact good/bad grid before top-K masking (row-major chunks). */
    public byte[] originalGood(int n) {
        try (Arena tmp = Arena.ofConfined()) {
            MemorySegment out = tmp.allocate(n);
            if ((int) H_GOOD.invokeExact(handle, out) != 1) throw new IllegalStateException("grid unavailable");
            byte[] result = new byte[n];
            MemorySegment.copy(out, ValueLayout.JAVA_BYTE, 0, result, 0, n);
            return result;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }


    /** All 96 vertical ids for one 4x4 column, indexed by quart-y + 16. */
    public static int[] columnDump(long seed, int x4, int z4) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment out = a.allocate(ValueLayout.JAVA_INT, 96);
            if ((int) H_DUMP.invokeExact(seed, x4, z4, out) != 1) throw new IllegalStateException("dump failed");
            int[] ids = new int[96];
            for (int i = 0; i < 96; i++) ids[i] = out.getAtIndex(ValueLayout.JAVA_INT, i);
            return ids;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    private static RuntimeException rethrow(Throwable t) {
        if (t instanceof RuntimeException r) return r;
        if (t instanceof Error e) throw e;
        return new IllegalStateException(t);
    }
}
