# Palettized

Palettized makes multiple changes to world data to allow for lower memory use, faster saves/loads, and smaller save
files. There are also other utilities provided.

## Features

1. **World format:** Worlds are saved in Palettized's own files instead of Anvil region files. Terrain is stored 
   separately from entities and tile entities, and only what changed is written. This results in vastly significantly
   save files than before. Anvil worlds are converted when they are loaded. 
2. **Section palette:** Each section uses a palette to represent its blocks.
3. **Light:** Sections with uniform skylight or block light represent themselves by only one number.
4. **Biomes:** Chunks with one biome share the same small object. Chunks with more than one biome use a palette.
5. **Saved block properties:** A block can have properties beyond its metadata, like modern Blockstates. Palettized 
   saves their values in the section's palette. Saved property names are stored globally in `level.dat`.

## Configuration

`config/Palettized/WorldFormat.cfg` has a few options to fine-tune the world format:

- Zstd compression levels for saves and compaction
- Chunk load cache size
- Minimum outdated data before a file in use is compacted

## API

- Block states and their properties come from the block state API of
  [GTNHLib](https://github.com/GTNewHorizons/GTNHLib) (`BlockStates`). Palettized is the storage behind that API, and
  doesn't add a block state API of its own.
- `PalettizedChunks` reads and writes saved chunks and sections, for mods that used to read region files. A mod can also
  register an `IChunkConverter` to add its own data to a world that was saved without the mod.
- `PalettizedSections` reads the blocks of a saved section.

## World compatibility

- Do not use this mod yet, it is in active development and the world format is changing constantly.
