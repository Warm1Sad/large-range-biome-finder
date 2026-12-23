#define WIN32_LEAN_AND_MEAN
#include <windows.h>

#include "generator.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <new>
#include <thread>
#include <utility>
#include <vector>

#define FINDER_EXPORT extern "C" __declspec(dllexport)

extern "C" int biome263HintDepthRange(uint64_t hint, int64_t *lo, int64_t *hi);
extern "C" int biome263HintContains(uint64_t hint, const uint64_t np[6]);
extern "C" void biome263NNInit(void);
extern "C" int climateToBiome263NN(const uint64_t np[6], uint64_t *hint);

// Keep this layout in sync with NativeBridge.java.  It is returned through a
// caller-supplied pointer, so there are no ownership or ABI string issues.
struct NativeResult {
    int64_t centerX;
    int64_t centerZ;
    int32_t chunkX;
    int32_t chunkZ;
    int32_t sideChunks;
    int32_t reserved;
};

struct Finder {
    uint64_t seed = 0;
    int32_t minChunkX = 0;
    int32_t minChunkZ = 0;
    int32_t width = 0;   // chunks
    int32_t height = 0;  // chunks
    int32_t threads = 1;
    int32_t topK = 20;
    int32_t targetSide = 0; // >0: stop as soon as a target-sized square is found
    bool targetMode = false;
    bool slimeFree = false; // require every chunk of the target to be a non-slime chunk
    bool allAllowed = false;
    int32_t searchMode = 0; // 0 = all 16 columns, 1 = one-column centre prefilter (approximate)
    int32_t dimension = 0;  // 0 = Overworld, 1 = Nether
    uint8_t allowed[256]{};
    std::atomic<int64_t> done{0};
    std::atomic<int64_t> columnsTested{0};
    std::atomic<int64_t> fullColumns{0};
    std::atomic<int64_t> goodChunks{0};
    std::atomic<int64_t> lookups{0};
    int64_t total = 0;
    bool streaming = false; // large ranges: row-streaming maximal-square passes, O(width) memory
    std::atomic<int32_t> streamPass{0};
    std::atomic<int64_t> doneInPass{0};
    std::atomic<bool> cancelled{false};
    std::vector<uint8_t> good;
    std::vector<uint8_t> originalGood;
    std::vector<NativeResult> results;
    // Chunks proven to fail at least one of the 16 strict biome columns during
    // standard-mode candidate verification. They are excluded from later
    // cheap-prefilter candidate searches (a square containing one cannot be
    // valid in standard mode).
    std::vector<std::pair<int32_t, int32_t>> targetPoison;
    int32_t status = -2; // -2 = not started
};

static constexpr int64_t IN_MEMORY_CHUNK_LIMIT = 128LL * 1024 * 1024;
static constexpr int64_t ORIGINAL_GOOD_LIMIT = 8LL * 1024 * 1024;
static constexpr size_t TARGET_DP_MEMORY_BUDGET = 256ULL * 1024 * 1024;

// The two interior columns are the most representative and usually reject a
// non-matching chunk first. All sixteen are still tested in standard mode.
static const int32_t kColOrder[16][2] = {
    {1,1},{2,2},{1,2},{2,1},{0,0},{1,0},{2,0},{3,0},
    {0,1},{3,1},{0,2},{3,2},{0,3},{1,3},{2,3},{3,3}
};

// Exact Minecraft Java 26.3 slime-chunk test.
// WorldgenRandom.seedSlimeChunk(x, z, seed, 987234911) adds the same
// overflow-prone 32-bit chunk terms as the historical formula, xors the salt,
// then asks a LegacyRandomSource (Java LCG) for nextInt(10) == 0.
static inline bool isSlimeChunk(uint64_t seed, int32_t cx, int32_t cz)
{
    uint32_t x = (uint32_t)cx;
    uint32_t z = (uint32_t)cz;
    int32_t tx = (int32_t)(x * x * 4987142u);
    int32_t tx2 = (int32_t)(x * 5947611u);
    int32_t tz = (int32_t)(z * z);
    int32_t tz2 = (int32_t)(z * 389711u);
    uint64_t mixed = seed;
    mixed += (uint64_t)(int64_t)tx;
    mixed += (uint64_t)(int64_t)tx2;
    mixed += (uint64_t)((int64_t)tz * 4392871LL);
    mixed += (uint64_t)(int64_t)tz2;
    mixed ^= 987234911ULL;

    uint64_t state = (mixed ^ 0x5DEECE66DULL) & ((1ULL << 48) - 1);
    for (;;) {
        state = (state * 0x5DEECE66DULL + 11ULL) & ((1ULL << 48) - 1);
        int32_t u = (int32_t)(state >> 17);
        int32_t r = u % 10;
        // Java's signed int overflow in `u - r + 9 < 0` rejects a value.
        int32_t check = (int32_t)((uint32_t)u - (uint32_t)r + 9u);
        if (check >= 0) return r == 0;
    }
}

static int32_t sampleAt(const Generator* g, int32_t x4, int32_t y4, int32_t z4)
{
    return sampleBiomeNoise(&g->bn, nullptr, x4, y4, z4, nullptr, 0);
}


// A column of 96 independent sampleBiomeNoise() calls would recompute the
// horizontal climate noises 96 times.  Minecraft only varies depth with y, so
// compute those horizontal noises once and reproduce the exact arithmetic of
// sampleBiomeNoise()/climateToBiome() for each of the 96 vertical samples.
// tests/NativeEquivalenceTest checks every emitted id against Cubiomes'
// untouched sampleBiomeNoise implementation.
static inline float peaksAndValleysLocal(float weirdness)
{
    return -(std::fabs(std::fabs(weirdness) - 0.6666667F) - 0.33333334F) * 3.0F;
}

// Nether biomes (1.16+) depend on the two climate noises at x/z only;
// getNetherBiome ignores y. One sample per 4x4 column is therefore the exact
// full-height answer for the Nether.
static bool columnGoodNether(const NetherNoise* nn, const uint8_t allowed[256],
                             int32_t x4, int32_t z4, int64_t* lookupCount = nullptr)
{
    if (lookupCount) (*lookupCount)++;
    int id = getNetherBiome(nn, x4, 0, z4, nullptr);
    return id >= 0 && id < 256 && allowed[id];
}

static bool columnGoodFast(const BiomeNoise* bn, const uint8_t allowed[256], int32_t x, int32_t z,
                           int32_t* dump = nullptr, int64_t* lookupCount = nullptr)
{
    double px = x, pz = z;
    px += sampleDoublePerlin(&bn->climate[NP_SHIFT], x, 0, z) * 4.0;
    pz += sampleDoublePerlin(&bn->climate[NP_SHIFT], z, x, 0) * 4.0;

    float c = (float)sampleDoublePerlin(&bn->climate[NP_CONTINENTALNESS], px, 0, pz);
    float e = (float)sampleDoublePerlin(&bn->climate[NP_EROSION], px, 0, pz);
    float w = (float)sampleDoublePerlin(&bn->climate[NP_WEIRDNESS], px, 0, pz);
    float h = (float)sampleDoublePerlin(&bn->climate[NP_HUMIDITY], px, 0, pz);
    float t = (float)sampleDoublePerlin(&bn->climate[NP_TEMPERATURE], px, 0, pz);

    float np_param[] = {c, e, peaksAndValleysLocal(w), w};
    double off = getSpline(bn->sp, np_param) + 0.015F;

    int64_t params[6];
    params[0] = (int64_t)(10000.0F * t);
    params[1] = (int64_t)(10000.0F * h);
    params[2] = (int64_t)(10000.0F * c);
    params[3] = (int64_t)(10000.0F * e);
    params[5] = (int64_t)(10000.0F * w);

    int64_t depthByY[96];
    for (int i = 0; i < 96; ++i) {
        int y = i - 16;
        float d = 1.0 - (y * 4) / 128.0 - 83.0 / 160.0 + off;
        depthByY[i] = (int64_t)(10000.0F * d);
    }
    uint64_t hint = 0;
    if (dump) {
        // Diagnostic mode: report every vertical id.
        for (int i = 0; i < 96; ++i) {
            params[4] = depthByY[i];
            int id = climateToBiome263NN((const uint64_t*)params, &hint);
            dump[i] = id;
        }
        return true;
    }
    // The vertical climate line is monotonic in depth. When a cached leaf is
    // allowed and contains the current point, every following y whose depth
    // stays inside the same leaf parameter box yields that same allowed id.
    // Jump over that whole interval instead of evaluating each y separately.
    int i = 0;
    while (i < 96) {
        params[4] = depthByY[i];
        if (lookupCount) (*lookupCount)++;
        int id = climateToBiome263NN((const uint64_t*)params, &hint);
        if (id < 0 || id > 255 || !allowed[id]) return false;
        if (!biome263HintContains(hint, (const uint64_t*)params)) {
            // Nearest-leaf fallback returned a non-zero-distance candidate.
            // Do not extrapolate it to neighbouring y values.
            i++;
            continue;
        }
        int64_t lo = 0, hi = 0;
        if (!biome263HintDepthRange(hint, &lo, &hi)) return false;
        i++;
        while (i < 96 && depthByY[i] <= hi && depthByY[i] >= lo) i++;
    }
    return true;
}

FINDER_EXPORT const char* finder_abi_version()
{
    return "biome-finder-native/1";
}

FINDER_EXPORT Finder* finder_create(
    int64_t seed,
    int32_t minChunkX, int32_t minChunkZ,
    int32_t width, int32_t height,
    const uint8_t* allowed256,
    int32_t topK,
    int32_t threads,
    int32_t mode,
    int32_t dimension,
    int32_t targetSide,
    int32_t slimeFree)
{
    if (!allowed256 || width <= 0 || height <= 0 || topK <= 0) return nullptr;
    if (minChunkX < -1875000 || minChunkZ < -1875000) return nullptr;
    if ((int64_t)minChunkX + width > 1875000 || (int64_t)minChunkZ + height > 1875000) return nullptr;

    Finder* f = new (std::nothrow) Finder();
    if (!f) return nullptr;
    f->seed = (uint64_t)seed;
    f->minChunkX = minChunkX;
    f->minChunkZ = minChunkZ;
    f->width = width;
    f->height = height;
    f->topK = topK;
    f->targetSide = targetSide;
    f->targetMode = targetSide > 0;
    f->slimeFree = slimeFree != 0;
    f->searchMode = std::max(0, std::min<int32_t>(mode, 16));
    f->dimension = dimension == 1 ? 1 : 0;
    std::memcpy(f->allowed, allowed256, 256);
    f->allAllowed = true;
    for (int i = 0; i < 256; ++i) {
        if (!allowed256[i]) {
            f->allAllowed = false;
            break;
        }
    }
    unsigned hc = std::thread::hardware_concurrency();
    if (hc == 0) hc = 1;
    if (threads <= 0) threads = (int32_t)std::min<unsigned>(hc, 32u);
    f->threads = std::max(1, std::min<int32_t>(threads, 64));
    f->total = (int64_t)width * (int64_t)height;
    // Up to 128 MiB of chunk flags stays in RAM for fast parallel scanning and
    // repeated DP passes. Larger ranges (up to the full world border) use a
    // bounded row-streaming fallback instead of refusing the search or trying
    // to allocate terabytes. BIOME_FINDER_FORCE_STREAM is a test hook.
    f->streaming = f->total > IN_MEMORY_CHUNK_LIMIT || std::getenv("BIOME_FINDER_FORCE_STREAM") != nullptr;
    // Target mode evaluates rows on the fly and does not need a chunk grid.
    if (!f->streaming && !f->targetMode) f->good.assign((size_t)f->total, 0);
    return f;
}

FINDER_EXPORT void finder_destroy(Finder* f)
{
    delete f;
}

FINDER_EXPORT void finder_cancel(Finder* f)
{
    if (f) f->cancelled.store(true, std::memory_order_relaxed);
}

// Test hook: force one Finder onto the bounded-memory streaming path without
// affecting other instances or the reference generators in the same process.
FINDER_EXPORT void finder_test_force_streaming(Finder* f)
{
    if (!f) return;
    f->streaming = true;
    f->good.clear();
    f->good.shrink_to_fit();
}

FINDER_EXPORT double finder_progress(Finder* f)
{
    if (!f || f->total <= 0) return 0.0;
    if (f->status == 0) return 1.0;
    if (f->streaming || f->targetMode) {
        double frac = (double)f->doneInPass.load(std::memory_order_relaxed) / (double)f->total;
        frac = std::max(0.0, std::min(1.0, frac));
        double p = ((double)f->streamPass.load(std::memory_order_relaxed) + frac * 0.98) / (double)std::max(1, f->topK);
        return std::min(p, 0.98);
    }
    int64_t d = f->done.load(std::memory_order_relaxed);
    double p = (double)d / (double)f->total;
    if (p < 0.0) p = 0.0;
    // Leave the last few percent for the maximal-square pass.
    return std::min(p * 0.98, 0.98);
}

FINDER_EXPORT int32_t finder_result_count(Finder* f)
{
    return f ? (int32_t)f->results.size() : 0;
}

FINDER_EXPORT int32_t finder_get_result(Finder* f, int32_t index, NativeResult* out)
{
    if (!f || !out || index < 0 || index >= (int32_t)f->results.size()) return 0;
    *out = f->results[(size_t)index];
    return 1;
}

FINDER_EXPORT int32_t finder_get_original_good(Finder* f, uint8_t* out)
{
    if (!f || !out || f->originalGood.size() != (size_t)f->total) return 0;
    std::memcpy(out, f->originalGood.data(), f->originalGood.size());
    return 1;
}

// Evaluates one chunk using the selected mode and updates the scan counters.
static bool evaluateChunk(Finder* f, Generator* gen, int32_t bx, int32_t bz,
                          int32_t columnLimit, int64_t* localLookups, bool countStats = true)
{
    for (int ci = 0; ci < columnLimit; ++ci) {
        const auto& c = kColOrder[ci];
        int32_t x4 = bx * 4 + c[0];
        int32_t z4 = bz * 4 + c[1];
        if (countStats) f->columnsTested.fetch_add(1, std::memory_order_relaxed);
        bool cg = f->dimension == 1
            ? columnGoodNether(&gen->nn, f->allowed, x4, z4, localLookups)
            : columnGoodFast(&gen->bn, f->allowed, x4, z4, nullptr, localLookups);
        if (cg && countStats) f->fullColumns.fetch_add(1, std::memory_order_relaxed);
        if (!cg) return false;
    }
    if (countStats) f->goodChunks.fetch_add(1, std::memory_order_relaxed);
    return true;
}

static NativeResult makeResult(Finder* f, int32_t bestX, int32_t bestZ, int32_t best)
{
    int32_t bx = f->minChunkX + bestX;
    int32_t bz = f->minChunkZ + bestZ;
    NativeResult r{};
    r.chunkX = bx;
    r.chunkZ = bz;
    r.sideChunks = best;
    // Geometric centre of the square: for odd sides this is the centre of
    // the central chunk; for even sides it is the four-chunk corner.
    r.centerX = (int64_t)bx * 16 + (int64_t)best * 8;
    r.centerZ = (int64_t)bz * 16 + (int64_t)best * 8;
    return r;
}

// Bounded-memory fallback for ranges above IN_MEMORY_CHUNK_LIMIT.
//
// Each greedy maximal-square pass streams rows and computes the DP on the fly,
// using O(width) memory. Previously selected squares are treated as blocked
// on later passes. This is deliberately single-threaded: ranges reaching this
// path are enormous, and the goal is to remain correct and usable at world
// border scale without a fixed grid allocation. The ordinary in-memory path
// remains fully multi-threaded.
static int32_t runStreaming(Finder* f)
{
    const int32_t W = f->width;
    const int32_t H = f->height;
    const int32_t columnLimit = f->searchMode >= 1 ? std::min(f->searchMode, 16) : 16;
    bool allAllowed = true;
    for (int i = 0; i < 256; ++i) {
        if (!f->allowed[i]) {
            allAllowed = false;
            break;
        }
    }

    std::vector<int32_t> prev((size_t)W + 1, 0), cur((size_t)W + 1, 0);
    std::vector<uint8_t> blockedRow((size_t)W, 0);
    Generator gen;
    if (!allAllowed) {
        setupGenerator(&gen, MC_26_3, 0);
        applySeed(&gen, f->dimension == 1 ? DIM_NETHER : DIM_OVERWORLD, f->seed);
    }

    for (int32_t rank = 0; rank < f->topK; ++rank) {
        if (f->cancelled.load(std::memory_order_relaxed)) {
            f->status = 1;
            return f->status;
        }
        f->streamPass.store(rank, std::memory_order_relaxed);
        f->doneInPass.store(0, std::memory_order_relaxed);
        std::fill(prev.begin(), prev.end(), 0);
        int32_t best = 0, bestX = 0, bestZ = 0;
        int64_t localLookups = 0;

        for (int32_t z = 0; z < H; ++z) {
            if ((z & 63) == 0 && f->cancelled.load(std::memory_order_relaxed)) {
                f->status = 1;
                return f->status;
            }
            bool hasBlocked = !f->results.empty();
            if (hasBlocked) {
                std::fill(blockedRow.begin(), blockedRow.end(), (uint8_t)0);
                for (const NativeResult& r : f->results) {
                    int32_t r0 = r.chunkZ - f->minChunkZ;
                    if (z < r0 || z >= r0 + r.sideChunks) continue;
                    int32_t x0 = r.chunkX - f->minChunkX;
                    std::fill(blockedRow.begin() + x0, blockedRow.begin() + x0 + r.sideChunks, (uint8_t)1);
                }
            }
            cur[0] = 0;
            for (int32_t x = 0; x < W; ++x) {
                if ((x & 4095) == 0 && f->cancelled.load(std::memory_order_relaxed)) {
                    f->status = 1;
                    return f->status;
                }
                bool good = !hasBlocked || !blockedRow[(size_t)x];
                if (good && !allAllowed) {
                    good = evaluateChunk(f, &gen, f->minChunkX + x, f->minChunkZ + z, columnLimit, &localLookups);
                }
                if (good) {
                    int32_t a = prev[(size_t)x + 1];
                    int32_t b = cur[(size_t)x];
                    int32_t c = prev[(size_t)x];
                    int32_t v = 1 + std::min(a, std::min(b, c));
                    cur[(size_t)x + 1] = v;
                    if (v > best) {
                        best = v;
                        bestX = x - v + 1;
                        bestZ = z - v + 1;
                    }
                } else {
                    cur[(size_t)x + 1] = 0;
                }
            }
            prev.swap(cur);
            f->doneInPass.store((int64_t)(z + 1) * (int64_t)W, std::memory_order_relaxed);
        }
        f->lookups.fetch_add(localLookups, std::memory_order_relaxed);
        if (best <= 0) break;
        f->results.push_back(makeResult(f, bestX, bestZ, best));
    }
    f->done.store(f->total, std::memory_order_relaxed);
    f->status = 0;
    return f->status;
}

// ---------------------------------------------------------------- target mode
// The UI's normal search stops as soon as it reaches the user's target side.
// A chunk passes when its biome columns pass (strict or centre-column prefilter)
// and, when requested, it is not a slime chunk. Each result is exactly
// targetSide x targetSide chunks. Up to topK non-overlapping target squares
// are returned; with the default topK=1 this stops at the first square.

static inline bool insideSelected(const Finder* f, int32_t x, int32_t z)
{
    if (!f->targetPoison.empty()) {
        int32_t wx = f->minChunkX + x;
        int32_t wz = f->minChunkZ + z;
        for (const auto& p : f->targetPoison) {
            if (p.first == wx && p.second == wz) return true;
        }
    }
    for (const NativeResult& r : f->results) {
        int32_t rx = r.chunkX - f->minChunkX;
        int32_t rz = r.chunkZ - f->minChunkZ;
        if (x >= rx && x < rx + r.sideChunks && z >= rz && z < rz + r.sideChunks) return true;
    }
    return false;
}

static inline bool targetChunkGood(Finder* f, Generator* gen, int32_t bx, int32_t bz,
                                   int32_t columnLimit, int64_t* localLookups)
{
    if (!f->allAllowed && !evaluateChunk(f, gen, bx, bz, columnLimit, localLookups)) return false;
    if (f->slimeFree && f->dimension == 0 && isSlimeChunk(f->seed, bx, bz)) {
        if (!f->allAllowed) f->goodChunks.fetch_sub(1, std::memory_order_relaxed);
        return false;
    }
    if (f->allAllowed) f->goodChunks.fetch_add(1, std::memory_order_relaxed);
    return true;
}

// Multi-threaded target search for ranges up to the in-memory threshold.
// Rows are split into overlapping bands so every target square belongs wholly
// to at least one band. The first hit stops all other bands immediately.
static int32_t runTargetMemory(Finder* f)
{
    const int32_t W = f->width;
    const int32_t H = f->height;
    const int32_t T = f->targetSide;
    const int32_t columnLimit = f->searchMode >= 1 ? std::min(f->searchMode, 16) : 16;
    const size_t dpBytes = (size_t)(W + 1) * sizeof(int32_t) * 2;
    int maxByMemory = (int)std::max<size_t>(1, TARGET_DP_MEMORY_BUDGET / std::max<size_t>(1, dpBytes));
    int nt = std::max(1, std::min(f->threads, std::min(H, maxByMemory)));

    for (int32_t rank = 0; rank < f->topK; ++rank) {
        if (f->cancelled.load(std::memory_order_relaxed)) {
            f->status = 1;
            return f->status;
        }
        f->streamPass.store(rank, std::memory_order_relaxed);
        f->doneInPass.store(0, std::memory_order_relaxed);
        std::atomic<bool> hit{false};
        std::atomic<bool> stop{false};
        int32_t hitX = 0, hitZ = 0;

        auto worker = [&](int ti) {
            int32_t bandStart = (int32_t)((int64_t)ti * H / nt);
            int32_t bandEnd = (int32_t)((int64_t)(ti + 1) * H / nt);
            if (bandStart >= bandEnd) return;
            int32_t scanEnd = std::min<int32_t>(H, bandEnd + T - 1);
            std::vector<int32_t> prev((size_t)W + 1, 0), cur((size_t)W + 1, 0);
            Generator gen;
            bool genReady = false;
            int64_t localLookups = 0;

            for (int32_t z = bandStart; z < scanEnd; ++z) {
                if ((z & 31) == 0) {
                    if (f->cancelled.load(std::memory_order_relaxed)) { stop.store(true, std::memory_order_relaxed); return; }
                    if (hit.load(std::memory_order_relaxed)) return;
                }
                cur[0] = 0;
                int32_t localDone = 0;
                for (int32_t x = 0; x < W; ++x) {
                    if ((x & 1023) == 0) {
                        if (f->cancelled.load(std::memory_order_relaxed)) { stop.store(true, std::memory_order_relaxed); return; }
                        if (hit.load(std::memory_order_relaxed)) return;
                    }
                    localDone++;
                    bool good = f->results.empty() || !insideSelected(f, x, z);
                    if (good) {
                        bool needGen = !f->allAllowed || (f->slimeFree && f->dimension == 0);
                        if (needGen && !genReady) {
                            setupGenerator(&gen, MC_26_3, 0);
                            applySeed(&gen, f->dimension == 1 ? DIM_NETHER : DIM_OVERWORLD, f->seed);
                            genReady = true;
                        }
                        good = targetChunkGood(f, &gen, f->minChunkX + x, f->minChunkZ + z,
                                               columnLimit, &localLookups);
                    }
                    if (good) {
                        int32_t a = prev[(size_t)x + 1];
                        int32_t b = cur[(size_t)x];
                        int32_t c = prev[(size_t)x];
                        int32_t v = 1 + std::min(a, std::min(b, c));
                        if (v > T) v = T;
                        cur[(size_t)x + 1] = v;
                        if (v >= T) {
                            int32_t topX = x - T + 1;
                            int32_t topZ = z - T + 1;
                            if (topZ >= bandStart && topZ < bandEnd) {
                                if (!hit.exchange(true, std::memory_order_relaxed)) {
                                    hitX = topX;
                                    hitZ = topZ;
                                }
                                f->doneInPass.fetch_add(localDone, std::memory_order_relaxed);
                                f->lookups.fetch_add(localLookups, std::memory_order_relaxed);
                                return;
                            }
                        }
                    } else {
                        cur[(size_t)x + 1] = 0;
                    }
                }
                prev.swap(cur);
                f->doneInPass.fetch_add(localDone, std::memory_order_relaxed);
            }
            f->lookups.fetch_add(localLookups, std::memory_order_relaxed);
        };

        std::vector<std::thread> pool;
        pool.reserve((size_t)nt - 1);
        for (int i = 1; i < nt; ++i) {
            try { pool.emplace_back(worker, i); } catch (...) { break; }
        }
        worker(0);
        for (auto& th : pool) th.join();
        if (f->cancelled.load(std::memory_order_relaxed)) {
            f->status = 1;
            return f->status;
        }
        if (!hit.load(std::memory_order_relaxed)) break;
        f->results.push_back(makeResult(f, hitX, hitZ, T));
        f->doneInPass.store(f->total, std::memory_order_relaxed);
    }
    f->done.store(f->total, std::memory_order_relaxed);
    f->status = 0;
    return f->status;
}

// Target search for ranges too large for a chunk grid: one sequential row
// stream, O(width) memory, stopping at the first target square.
static int32_t runTargetStreaming(Finder* f)
{
    const int32_t W = f->width;
    const int32_t H = f->height;
    const int32_t T = f->targetSide;
    const int32_t columnLimit = f->searchMode >= 1 ? std::min(f->searchMode, 16) : 16;
    std::vector<int32_t> prev((size_t)W + 1, 0), cur((size_t)W + 1, 0);
    std::vector<uint8_t> blockedRow((size_t)W, 0);
    Generator gen;
    bool genReady = false;
    int64_t localLookups = 0;

    for (int32_t rank = 0; rank < f->topK; ++rank) {
        if (f->cancelled.load(std::memory_order_relaxed)) {
            f->status = 1;
            return f->status;
        }
        f->streamPass.store(rank, std::memory_order_relaxed);
        f->doneInPass.store(0, std::memory_order_relaxed);
        std::fill(prev.begin(), prev.end(), 0);
        int32_t foundX = -1, foundZ = -1;
        for (int32_t z = 0; z < H && foundX < 0; ++z) {
            if ((z & 63) == 0 && f->cancelled.load(std::memory_order_relaxed)) {
                f->status = 1;
                return f->status;
            }
            bool hasBlocked = !f->results.empty();
            if (hasBlocked) {
                std::fill(blockedRow.begin(), blockedRow.end(), (uint8_t)0);
                for (const NativeResult& r : f->results) {
                    int32_t r0 = r.chunkZ - f->minChunkZ;
                    if (z < r0 || z >= r0 + r.sideChunks) continue;
                    int32_t x0 = r.chunkX - f->minChunkX;
                    std::fill(blockedRow.begin() + x0, blockedRow.begin() + x0 + r.sideChunks, (uint8_t)1);
                }
            }
            cur[0] = 0;
            for (int32_t x = 0; x < W; ++x) {
                if ((x & 4095) == 0 && f->cancelled.load(std::memory_order_relaxed)) {
                    f->status = 1;
                    return f->status;
                }
                bool good = !hasBlocked || !blockedRow[(size_t)x];
                if (good) {
                    bool needGen = !f->allAllowed || (f->slimeFree && f->dimension == 0);
                    if (needGen && !genReady) {
                        setupGenerator(&gen, MC_26_3, 0);
                        applySeed(&gen, f->dimension == 1 ? DIM_NETHER : DIM_OVERWORLD, f->seed);
                        genReady = true;
                    }
                    good = targetChunkGood(f, &gen, f->minChunkX + x, f->minChunkZ + z,
                                           columnLimit, &localLookups);
                }
                if (good) {
                    int32_t a = prev[(size_t)x + 1];
                    int32_t b = cur[(size_t)x];
                    int32_t c = prev[(size_t)x];
                    int32_t v = 1 + std::min(a, std::min(b, c));
                    if (v > T) v = T;
                    cur[(size_t)x + 1] = v;
                    if (v >= T) {
                        foundX = x - T + 1;
                        foundZ = z - T + 1;
                        f->doneInPass.store((int64_t)z * W + x + 1, std::memory_order_relaxed);
                        break;
                    }
                } else {
                    cur[(size_t)x + 1] = 0;
                }
            }
            if (foundX < 0) f->doneInPass.store((int64_t)(z + 1) * W, std::memory_order_relaxed);
            prev.swap(cur);
        }
        if (foundX < 0) break;
        f->results.push_back(makeResult(f, foundX, foundZ, T));
    }
    f->lookups.fetch_add(localLookups, std::memory_order_relaxed);
    f->done.store(f->total, std::memory_order_relaxed);
    f->status = 0;
    return f->status;
}

// ---------------------------------------------------------------------------
// Exact standard-mode acceleration: cheap 1-column candidate search, then full
// 16-column verification. Any candidate whose chunk fails a strict column is
// poisoned (that chunk can never belong to a strict target square); the cheap
// search runs again avoiding it. This is equivalent to searching the strict
// 16-column good grid directly, but normally avoids evaluating 15 extra columns
// for the vast majority of chunks. In the common case the first candidate is
// valid, so strict mode runs at near centre-column speed plus one small
// verification pass.
// ---------------------------------------------------------------------------

static bool findOneTargetCheap(Finder* f, int32_t& outX, int32_t& outZ)
{
    const int32_t W = f->width;
    const int32_t H = f->height;
    const int32_t T = f->targetSide;
    const size_t dpBytes = (size_t)(W + 1) * sizeof(int32_t) * 2;
    int maxByMemory = (int)std::max<size_t>(1, TARGET_DP_MEMORY_BUDGET / std::max<size_t>(1, dpBytes));
    int nt = std::max(1, std::min(f->threads, std::min(H, maxByMemory)));
    std::atomic<bool> hit{false};
    int32_t hitX = 0, hitZ = 0;

    auto worker = [&](int ti) {
        int32_t bandStart = (int32_t)((int64_t)ti * H / nt);
        int32_t bandEnd = (int32_t)((int64_t)(ti + 1) * H / nt);
        if (bandStart >= bandEnd) return;
        int32_t scanEnd = std::min<int32_t>(H, bandEnd + T - 1);
        std::vector<int32_t> prev((size_t)W + 1, 0), cur((size_t)W + 1, 0);
        Generator gen;
        bool genReady = false;
        int64_t localLookups = 0;
        for (int32_t z = bandStart; z < scanEnd; ++z) {
            if ((z & 31) == 0) {
                if (f->cancelled.load(std::memory_order_relaxed) || hit.load(std::memory_order_relaxed)) return;
            }
            cur[0] = 0;
            int32_t localDone = 0;
            for (int32_t x = 0; x < W; ++x) {
                if ((x & 1023) == 0) {
                    if (f->cancelled.load(std::memory_order_relaxed) || hit.load(std::memory_order_relaxed)) return;
                }
                localDone++;
                bool good = !insideSelected(f, x, z);
                if (good) {
                    bool needGen = !f->allAllowed || (f->slimeFree && f->dimension == 0);
                    if (needGen && !genReady) {
                        setupGenerator(&gen, MC_26_3, 0);
                        applySeed(&gen, f->dimension == 1 ? DIM_NETHER : DIM_OVERWORLD, f->seed);
                        genReady = true;
                    }
                    // One interior column: any strict 16-column-good square is
                    // also good under this necessary condition.
                    good = targetChunkGood(f, &gen, f->minChunkX + x, f->minChunkZ + z, 1, &localLookups);
                }
                if (good) {
                    int32_t v = 1 + std::min(prev[(size_t)x + 1], std::min(cur[(size_t)x], prev[(size_t)x]));
                    if (v > T) v = T;
                    cur[(size_t)x + 1] = v;
                    if (v >= T) {
                        int32_t topX = x - T + 1;
                        int32_t topZ = z - T + 1;
                        if (topZ >= bandStart && topZ < bandEnd) {
                            if (!hit.exchange(true, std::memory_order_relaxed)) {
                                hitX = topX;
                                hitZ = topZ;
                            }
                            f->doneInPass.fetch_add(localDone, std::memory_order_relaxed);
                            f->lookups.fetch_add(localLookups, std::memory_order_relaxed);
                            return;
                        }
                    }
                } else {
                    cur[(size_t)x + 1] = 0;
                }
            }
            prev.swap(cur);
            f->doneInPass.fetch_add(localDone, std::memory_order_relaxed);
        }
        f->lookups.fetch_add(localLookups, std::memory_order_relaxed);
    };

    std::vector<std::thread> pool;
    pool.reserve((size_t)nt - 1);
    for (int i = 1; i < nt; ++i) {
        try { pool.emplace_back(worker, i); } catch (...) { break; }
    }
    worker(0);
    for (auto& th : pool) th.join();
    if (hit.load(std::memory_order_relaxed)) {
        outX = hitX;
        outZ = hitZ;
        return true;
    }
    return false;
}

// Full strict verification of one T x T candidate. Returns true only when all
// T*T chunks pass all 16 biome columns. On failure, every failing chunk is
// appended to `bad` so one iteration can exclude all of them.
static bool verifyTargetCandidate(Finder* f, int32_t topX, int32_t topZ,
                                  std::vector<std::pair<int32_t, int32_t>>& bad)
{
    const int32_t T = f->targetSide;
    Generator gen;
    setupGenerator(&gen, MC_26_3, 0);
    applySeed(&gen, f->dimension == 1 ? DIM_NETHER : DIM_OVERWORLD, f->seed);
    int64_t localLookups = 0;
    bad.clear();
    for (int32_t dz = 0; dz < T; ++dz) {
        if ((dz & 3) == 0 && f->cancelled.load(std::memory_order_relaxed)) return false;
        for (int32_t dx = 0; dx < T; ++dx) {
            int32_t bx = f->minChunkX + topX + dx;
            int32_t bz = f->minChunkZ + topZ + dz;
            if (!evaluateChunk(f, &gen, bx, bz, 16, &localLookups, false)) {
                bad.emplace_back(bx, bz);
            }
        }
    }
    f->lookups.fetch_add(localLookups, std::memory_order_relaxed);
    return bad.empty();
}

static int32_t runTargetExact(Finder* f)
{
    const int32_t T = f->targetSide;
    for (int32_t rank = 0; rank < f->topK; ++rank) {
        f->streamPass.store(rank, std::memory_order_relaxed);
        f->doneInPass.store(0, std::memory_order_relaxed);
        for (;;) {
            if (f->cancelled.load(std::memory_order_relaxed)) {
                f->status = 1;
                return f->status;
            }
            int32_t hx = 0, hz = 0;
            if (!findOneTargetCheap(f, hx, hz)) {
                if (f->cancelled.load(std::memory_order_relaxed)) {
                    f->status = 1;
                    return f->status;
                }
                f->done.store(f->total, std::memory_order_relaxed);
                f->status = 0;
                return f->status;
            }
            std::vector<std::pair<int32_t, int32_t>> bad;
            bool valid = verifyTargetCandidate(f, hx, hz, bad);
            if (f->cancelled.load(std::memory_order_relaxed)) {
                f->status = 1;
                return f->status;
            }
            if (valid) {
                f->results.push_back(makeResult(f, hx, hz, T));
                f->doneInPass.store(f->total, std::memory_order_relaxed);
                break;
            }
            // A failed chunk is strictly bad. Never consider it again.
            for (const auto& p : bad) {
                bool known = false;
                for (const auto& old : f->targetPoison) {
                    if (old.first == p.first && old.second == p.second) { known = true; break; }
                }
                if (!known) f->targetPoison.push_back(p);
            }
        }
    }
    f->done.store(f->total, std::memory_order_relaxed);
    f->status = 0;
    return f->status;
}

static int32_t runTarget(Finder* f)
{
    if (f->targetSide > f->width || f->targetSide > f->height) {
        f->done.store(f->total, std::memory_order_relaxed);
        f->status = 0;
        return f->status;
    }
    // Standard mode uses the exact cheap-candidate + full-verification path.
    // Turbo / explicitly reduced-column test modes keep the direct approximate
    // band search. Neither allocates a per-chunk grid: the legacy 128M-chunk
    // threshold must not send target searches to the single-threaded fallback.
    if (f->searchMode == 0) return runTargetExact(f);
    return runTargetMemory(f);
}

FINDER_EXPORT int32_t finder_run(Finder* f)
{
    if (!f) return -1;
    biome263NNInit();
    if (f->status != -2) return f->status;
    if (f->cancelled.load(std::memory_order_relaxed)) {
        f->status = 1;
        return f->status;
    }
    if (f->targetMode) return runTarget(f);
    if (f->streaming) return runStreaming(f);

    const int32_t W = f->width;
    const int32_t H = f->height;
    bool allAllowed = true;
    for (int i = 0; i < 256; ++i) {
        if (!f->allowed[i]) {
            allAllowed = false;
            break;
        }
    }

    if (allAllowed) {
        std::fill(f->good.begin(), f->good.end(), (uint8_t)1);
        f->done.store(f->total, std::memory_order_relaxed);
    } else {
        std::atomic<int32_t> next{0};
        const int32_t batch = 8;
        auto worker = [&]() {
            Generator gen;
            setupGenerator(&gen, MC_26_3, 0);
            applySeed(&gen, f->dimension == 1 ? DIM_NETHER : DIM_OVERWORLD, f->seed);
            int64_t localLookups = 0;
            // 0 is the standard 16-column check; 1..16 directly selects how
            // many of the interior-first sample columns form the prefilter.
            const int columnLimit = f->searchMode >= 1 ? std::min(f->searchMode, 16) : 16;
            for (;;) {
                int32_t begin = next.fetch_add(batch, std::memory_order_relaxed);
                if (begin >= (int32_t)f->total) break;
                int32_t end = std::min<int32_t>(begin + batch, (int32_t)f->total);
                for (int32_t idx = begin; idx < end; ++idx) {
                    if (f->cancelled.load(std::memory_order_relaxed)) return;
                    int32_t cz = idx / W;
                    int32_t cx = idx - cz * W;
                    int32_t bx = f->minChunkX + cx;
                    int32_t bz = f->minChunkZ + cz;
                    bool ok = evaluateChunk(f, &gen, bx, bz, columnLimit, &localLookups);
                    f->good[(size_t)idx] = ok ? (uint8_t)1 : (uint8_t)0;
                    f->done.fetch_add(1, std::memory_order_relaxed);
                }
            }
            f->lookups.fetch_add(localLookups, std::memory_order_relaxed);
        };

        int32_t nt = std::max(1, std::min(f->threads, (int32_t)f->total));
        std::vector<std::thread> pool;
        pool.reserve((size_t)nt - 1);
        for (int32_t i = 1; i < nt; ++i) {
            try {
                pool.emplace_back(worker);
            } catch (...) {
                break;
            }
        }
        worker();
        for (auto& th : pool) th.join();
        if (f->cancelled.load(std::memory_order_relaxed)) {
            f->status = 1;
            return f->status;
        }
    }

    if (f->total <= ORIGINAL_GOOD_LIMIT) f->originalGood = f->good;
    // Repeated maximal-square DP.  After selecting a square, all its chunks
    // are excluded, which gives the requested greedy, non-overlapping list.
    std::vector<int32_t> prev(W + 1, 0), cur(W + 1, 0);
    for (int32_t rank = 0; rank < f->topK; ++rank) {
        if (f->cancelled.load(std::memory_order_relaxed)) {
            f->status = 1;
            return f->status;
        }
        std::fill(prev.begin(), prev.end(), 0);
        int32_t best = 0, bestX = 0, bestZ = 0;
        for (int32_t z = 0; z < H; ++z) {
            cur[0] = 0;
            size_t row = (size_t)z * W;
            for (int32_t x = 0; x < W; ++x) {
                if (f->good[row + x]) {
                    int32_t a = prev[x + 1];
                    int32_t b = cur[x];
                    int32_t c = prev[x];
                    int32_t v = 1 + std::min(a, std::min(b, c));
                    cur[x + 1] = v;
                    if (v > best) {
                        best = v;
                        // Scanning in z-major/x-minor order makes this the
                        // topmost and then leftmost square for equal sides.
                        bestX = x - v + 1;
                        bestZ = z - v + 1;
                    }
                } else {
                    cur[x + 1] = 0;
                }
            }
            prev.swap(cur);
        }
        if (best <= 0) break;
        for (int32_t dz = 0; dz < best; ++dz) {
            std::fill(&f->good[(size_t)(bestZ + dz) * W + bestX],
                      &f->good[(size_t)(bestZ + dz) * W + bestX] + best,
                      (uint8_t)0);
        }
        f->results.push_back(makeResult(f, bestX, bestZ, best));
    }
    f->done.store(f->total, std::memory_order_relaxed);
    f->status = 0;
    return f->status;
}

// Small diagnostic surface used by the automated equivalence tests.
FINDER_EXPORT int32_t finder_sample_biome(int64_t seed, int32_t x4, int32_t y4, int32_t z4)
{
    Generator gen;
    setupGenerator(&gen, MC_26_3, 0);
    applySeed(&gen, DIM_OVERWORLD, (uint64_t)seed);
    return sampleAt(&gen, x4, y4, z4);
}

FINDER_EXPORT int32_t finder_sample_nether_biome(int64_t seed, int32_t x4, int32_t z4)
{
    Generator gen;
    setupGenerator(&gen, MC_26_3, 0);
    applySeed(&gen, DIM_NETHER, (uint64_t)seed);
    return getNetherBiome(&gen.nn, x4, 0, z4, nullptr);
}

FINDER_EXPORT int32_t finder_is_slime_chunk(int64_t seed, int32_t chunkX, int32_t chunkZ)
{
    return isSlimeChunk((uint64_t)seed, chunkX, chunkZ) ? 1 : 0;
}

FINDER_EXPORT int32_t finder_column_good(
    int64_t seed, int32_t x4, int32_t z4, const uint8_t* allowed256)
{
    if (!allowed256) return 0;
    biome263NNInit();
    Generator gen;
    setupGenerator(&gen, MC_26_3, 0);
    applySeed(&gen, DIM_OVERWORLD, (uint64_t)seed);
    return columnGoodFast(&gen.bn, allowed256, x4, z4) ? 1 : 0;
}

FINDER_EXPORT int32_t finder_debug_stats(Finder* f, int64_t* out)
{
    if (!f || !out) return 0;
    out[0] = f->columnsTested.load(std::memory_order_relaxed);
    out[1] = f->fullColumns.load(std::memory_order_relaxed);
    out[2] = f->goodChunks.load(std::memory_order_relaxed);
    out[3] = f->total;
    out[4] = f->lookups.load(std::memory_order_relaxed);
    return 1;
}

FINDER_EXPORT int32_t finder_column_dump(int64_t seed, int32_t x4, int32_t z4, int32_t* out96)
{
    if (!out96) return 0;
    biome263NNInit();
    Generator gen;
    setupGenerator(&gen, MC_26_3, 0);
    applySeed(&gen, DIM_OVERWORLD, (uint64_t)seed);
    static const uint8_t allowAll[256] = {0};
    columnGoodFast(&gen.bn, allowAll, x4, z4, out96);
    return 1;
}
