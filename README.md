# Palettized

Palettized makes multiple changes to world data to allow for lower memory use, faster saves/loads, and smaller save
files. There are also other utilities provided. Features are modular, and can be enabled and disabled via the
Palettized config (WIP).

## Features

1. **World format:** Worlds are saved in Palettized's own files instead of Anvil region files. Terrain is stored 
   separately from entities and tile entities, and only what changed is written. This results in vastly significantly
   save files than before. Anvil worlds are converted when they are loaded. 
2. **Section palette:** Each section uses a palette to represent its blocks.
3. **Light:** Sections with uniform skylight or block light represent themselves by only one number.
4. **Biomes:** Chunks with one biome share the same small object. Chunks with more than one biome use a palette.
5. **Height map:** The height map of a chunk is saved as a palette of each height's distance above the chunk's lowest.
   In memory it stays vanilla's array, so other mods read it as before.
6. **Saved block properties:** A block can have properties beyond its metadata, like modern Blockstates. Palettized 
   saves their values in the section's palette. Saved property names are stored globally in `level.dat`.

## API

- Block states and their properties come from the block state API of
  [GTNHLib](https://github.com/GTNewHorizons/GTNHLib) (`BlockStates`). Palettized is the storage behind that API, and
  doesn't add a block state API of its own.
- `PalettizedChunks` reads and writes saved chunks and sections, for mods that used to read region files. A mod can also
  register a `ChunkConverter` to add its own data to an Anvil world while it is converted.
- `PalettizedSections` reads the blocks of a saved section.

## World compatibility

- Do not use this mod yet, it is in active development and the world format is changing constantly.
