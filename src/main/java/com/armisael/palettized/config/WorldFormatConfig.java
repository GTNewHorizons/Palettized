package com.armisael.palettized.config;

import com.armisael.palettized.Palettized;
import com.gtnewhorizon.gtnhlib.config.Config;

/**
 * Configures the compression, compaction, and read cache of Palettized files. The settings don't change the file
 * format.
 */
@Config(modid = Palettized.MODID, category = "worldformat", configSubDirectory = "Palettized", filename = "WorldFormat")
@Config.LangKeyPattern
@Config.RequiresMcRestart
public class WorldFormatConfig {

    @Config.Comment({ "The zstd level of compacted data.",
        "A higher level means smaller files, but more time spent compacting (especially on world close or server stop).",
        "The default is a good balance, and changing it isn't recommended." })
    @Config.RangeInt(min = 1, max = 19)
    public static int compactionZstdLevel = 9;

    @Config.Comment({ "The zstd level of chunk saves.",
        "A higher level means slower saves, but smaller files while the game is running.",
        "The level doesn't affect the file size when the game isn't running.",
        "The default is a good balance, and changing it isn't recommended." })
    @Config.RangeInt(min = 1, max = 19)
    public static int saveZstdLevel = 3;

    @Config.Comment({ "The outdated data in MiB that a file in use needs before a compaction.",
        "The file also needs more outdated data than current data. A file that closes is compacted at any size." })
    @Config.RangeInt(min = 0, max = 1024)
    public static int minDeadMegabytes = 1;

    @Config.Comment({ "The memory in MiB for chunk data that was read last.",
        "A larger cache can save disk reads, and occasionally allow slightly faster chunk loads." })
    @Config.RangeInt(min = 0, max = 1024)
    public static int groupCacheMegabytes = 32;

    public static long getMinDeadBytes() {
        return toBytes(minDeadMegabytes);
    }

    public static long getGroupCacheBytes() {
        return toBytes(groupCacheMegabytes);
    }

    private static long toBytes(int megabytes) {
        final int MEBIBYTE_BITS = 20;
        return (long) megabytes << MEBIBYTE_BITS;
    }
}
