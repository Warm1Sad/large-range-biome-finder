/*
 * Leaf-box helpers for skipping vertical ranges of one biome leaf.
 * The biome tables come from the pinned Cubiomes commit. See
 * vendor/cubiomes-src/.../LICENSE (MIT).
 */
#include "biomenoise.h"
#include "tables/btree263.h"

#include <stdint.h>

enum { BT_LEN = (int)(sizeof(btree263_nodes) / sizeof(uint64_t)) };
/* Depth-only parameter bounds of the leaf currently stored in hint. */
int biome263HintDepthRange(uint64_t hint, int64_t *lo, int64_t *hi)
{
    if (hint >= (uint64_t)BT_LEN) return 0;
    uint64_t node = btree263_nodes[hint];
    if ((node >> 56) != 0xFF) return 0;
    uint32_t pidx = (uint32_t)((node >> (8 * NP_DEPTH)) & 0xFF);
    *lo = btree263_param[pidx][0];
    *hi = btree263_param[pidx][1];
    return 1;
}

int biome263HintContains(uint64_t hint, const uint64_t np[6])
{
    if (hint >= (uint64_t)BT_LEN) return 0;
    uint64_t node = btree263_nodes[hint];
    if ((node >> 56) != 0xFF) return 0;
    for (int i = 0; i < 6; i++) {
        uint32_t pidx = (uint32_t)((node >> (8 * i)) & 0xFF);
        int64_t value = (int64_t)np[i];
        if (value < btree263_param[pidx][0] || value > btree263_param[pidx][1]) return 0;
    }
    return 1;
}
