# Local modifications to the pinned Cubiomes source

Upstream: [xpple/cubiomes](https://github.com/xpple/cubiomes) at commit
`c46948910da94c7a1cd4747ac1db78474dc1a531` (MIT, see `LICENSE`).

The bundled source is unchanged except for one build-time size change in
`biomenoise.c`:

- `climateToBiome()` and its `#include` directives are guarded by
  `#ifndef BHF_263_ONLY` / `#ifdef BHF_263_ONLY` so that a build made with
  `-DBHF_263_ONLY` only links the Minecraft Java **26.3** biome table.
- With the flag enabled, the function selects the 26.3 tree directly instead of
  carrying the unused 1.18–26.2 and 26.4 tables. The lookup formula, comparison
  logic and 26.3 table data are untouched.

`build.ps1` defines `BHF_263_ONLY`. This application only targets Minecraft
Java 26.3, so the removed tables could never be selected. A normal build
without that define still supports every upstream version table.
