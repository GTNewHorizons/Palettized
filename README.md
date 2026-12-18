# Palettized

Palettized stores the blocks, light, biomes, and height map of a Minecraft 1.7.10 world as palettes. A section that has
40 kinds of block stores those 40 once and a small index for each position, in place of one full block ID and metadata
value for each position.

It replaces the section storage of [EndlessIDs](https://github.com/GTMEGA/EndlessIDs) and of vanilla, in memory, in
saves, and in the chunk packets between the server and the client. The ID limits of EndlessIDs stay as they are.

## Features

- **Blocks and metadata.** Each section has one palette of block states. A position takes 0, 1, 2, 4, or 8 bits,
  by the number of states in the section. A section of one state, such as stone or air, takes no index at all.
- **Light.** A block light or sky light layer whose positions all have one value doesn't have an array in memory.
- **Biomes.** Each chunk column has a palette of its biomes. Columns of one biome share one array.
- **Height map.** The height map of a column is saved as a palette of each height's distance above the column's
  lowest. In memory it stays vanilla's array, so other mods read it as before.
- **Saved block properties.** A block can have properties beyond its metadata. Palettized saves their values in the
  section's palette, and keeps them when a piston moves the block or a mod cancels a placement.

## API

- Block states and their properties come from the block state API of
  [GTNHLib](https://github.com/GTNewHorizons/GTNHLib) (`BlockStates`). Palettized is the storage behind that API, and
  doesn't add a block state API of its own.

## Dependencies

- [EndlessIDs](https://github.com/GTMEGA/EndlessIDs)
- [ChunkAPI](https://github.com/LegacyModdingMC/ChunkAPI)
- [FalsePatternLib](https://github.com/FalsePattern/FalsePatternLib)
- [GTNHLib](https://github.com/GTNewHorizons/GTNHLib)
- [UniMixins](https://github.com/LegacyModdingMC/UniMixins)

## World compatibility

- Do not use this mod yet, it is in active development and the world format is changing constantly.
