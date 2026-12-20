/*
 * Fast nearest-biome search for the vertical scanner.
 *
 * Cubiomes' climateToBiome(mc, np, hint) already uses the previous leaf as an
 * upper bound, but visits child subtrees in their storage order. Here the same
 * branch-and-bound search visits the nearest child boxes first, which finds a
 * tight bound earlier and prunes more nodes. Ties keep the hint leaf; among
 * other leaves the canonical depth-first rank is used. The search therefore
 * returns the same biome as the cached Cubiomes call for the same hint.
 *
 * The biome tables come from the pinned Cubiomes commit. See
 * vendor/cubiomes-src/.../LICENSE (MIT).
 */
#include "biomenoise.h"
#include "tables/btree263.h"

#include <stdint.h>

enum { BT_LEN = (int)(sizeof(btree263_nodes) / sizeof(uint64_t)) };

static uint32_t leafRank[BT_LEN];
static uint32_t subtreeMinRank[BT_LEN];
static uint32_t nextRank;

static inline uint64_t distToNode(const uint64_t np[6], int idx)
{
    uint64_t ds = 0, node = btree263_nodes[idx];
    for (uint32_t i = 0; i < 6; i++) {
        uint32_t pidx = (uint32_t)((node >> (8 * i)) & 0xFF);
        uint64_t a = np[i] - (uint64_t)(int64_t)btree263_param[pidx][1];
        uint64_t b = (uint64_t)(int64_t)btree263_param[pidx][0] - np[i];
        uint64_t d = (int64_t)a > 0 ? a : (int64_t)b > 0 ? b : 0;
        ds += d * d;
    }
    return ds;
}

static uint32_t assignRanks(int idx, int depth)
{
    if (subtreeMinRank[idx] != 0) return subtreeMinRank[idx];
    if (btree263_steps[depth] == 0) {
        uint32_t rank = nextRank++;
        leafRank[idx] = rank;
        return subtreeMinRank[idx] = rank;
    }
    int depthAfter = depth;
    uint32_t step;
    do {
        step = btree263_steps[depthAfter];
        depthAfter++;
    } while (idx + (int)step >= BT_LEN);
    uint16_t inner = (uint16_t)(btree263_nodes[idx] >> 48);
    uint32_t minimum = UINT32_MAX;
    for (uint32_t i = 0, n = btree263_order; i < n; i++) {
        uint32_t childMin = assignRanks(inner, depthAfter);
        if (childMin < minimum) minimum = childMin;
        inner += (uint16_t)step;
        if (inner >= BT_LEN) break;
    }
    return subtreeMinRank[idx] = minimum;
}

void biome263NNInit(void)
{
    if (subtreeMinRank[0] != 0) return;
    nextRank = 1;
    assignRanks(0, 0);
}

typedef struct {
    uint64_t lb;
    int idx;
} Child;

static inline int leafId(int idx)
{
    return (int)((btree263_nodes[idx] >> 48) & 0xFF);
}

static void searchNN(const uint64_t np[6], int idx, int depth,
                     uint64_t *bestDist, uint32_t *bestRank, int *bestLeaf)
{
    if (btree263_steps[depth] == 0) {
        uint64_t d = distToNode(np, idx);
        uint32_t r = leafRank[idx];
        if (d < *bestDist || (d == *bestDist && r < *bestRank)) {
            *bestDist = d;
            *bestRank = r;
            *bestLeaf = idx;
        }
        return;
    }
    int depthAfter = depth;
    uint32_t step;
    do {
        step = btree263_steps[depthAfter];
        depthAfter++;
    } while (idx + (int)step >= BT_LEN);

    Child children[12];
    int count = 0;
    uint16_t inner = (uint16_t)(btree263_nodes[idx] >> 48);
    for (uint32_t i = 0, n = btree263_order; i < n; i++) {
        uint64_t lb = distToNode(np, inner);
        // Insertion-sort the at-most-six children by lower bound.
        int j = count++;
        while (j > 0 && children[j - 1].lb > lb) {
            children[j] = children[j - 1];
            j--;
        }
        children[j].lb = lb;
        children[j].idx = inner;
        inner += (uint16_t)step;
        if (inner >= BT_LEN) break;
    }
    for (int i = 0; i < count; i++) {
        uint64_t lb = children[i].lb;
        if (lb > *bestDist) break;
        if (lb == *bestDist && subtreeMinRank[children[i].idx] >= *bestRank) continue;
        searchNN(np, children[i].idx, depthAfter, bestDist, bestRank, bestLeaf);
    }
}

int climateToBiome263NN(const uint64_t np[6], uint64_t *hint)
{
    uint64_t bestDist = UINT64_MAX;
    uint32_t bestRank = UINT32_MAX;
    int bestLeaf = 0;
    uint64_t h = *hint;
    if (h < (uint64_t)BT_LEN && (btree263_nodes[h] >> 56) == 0xFF) {
        bestLeaf = (int)h;
        bestDist = distToNode(np, bestLeaf);
        bestRank = 0; // an existing hint wins equal-distance ties
    }
    searchNN(np, 0, 0, &bestDist, &bestRank, &bestLeaf);
    *hint = (uint64_t)bestLeaf;
    return leafId(bestLeaf);
}
