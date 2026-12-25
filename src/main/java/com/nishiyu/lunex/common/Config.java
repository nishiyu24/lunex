package com.nishiyu.lunex.common;

import net.neoforged.neoforge.common.ModConfigSpec;

public class Config {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    public static final ModConfigSpec.BooleanValue ENABLE_WEB_SERVER = BUILDER
            .comment("Set to false to disable the local web server for the Lunex editor.")
            .define("enableWebServer", true);
    public static final ModConfigSpec.BooleanValue ENABLE_YOUTUBE_SUPPORT = BUILDER
            .comment("Enable YouTube video playback support (will download yt-dlp automatically in the background).")
            .define("enableYouTubeSupport", false);
    public static final ModConfigSpec.BooleanValue ENABLE_HTTP_API = BUILDER
            .comment("Enable or disable the HTTP API (http.*) for computer programs.")
            .define("enableHttpApi", true);
    public static final ModConfigSpec.BooleanValue HTTP_ALLOW_LOCAL_IP = BUILDER
            .comment("Allow HTTP requests to local/private IP addresses (e.g. localhost, 192.168.x.x).",
                    "Set to false to prevent SSRF (Server-Side Request Forgery) attacks on multiplayer servers.",
                    "While false, every address a host name resolves to is checked, and so is the target of every redirect.",
                    "This is not a complete barrier: a host name can change its address between the check and the connection.",
                    "If that matters to you, also block the server's outgoing connections with a firewall, or set enableHttpApi to false.")
            .define("httpAllowLocalIp", false);
    public static final ModConfigSpec.BooleanValue ENABLE_CHAT_EVENT = BUILDER
            .comment("Let computer programs receive chat through the ChatReceived event (off by default because it lets computer owners read what players say).",
                    "Only messages that start with chatEventPrefix, sent within chatEventRadius blocks of the computer, are delivered.",
                    "Reboot machines after turning this on. Turning it off stops delivery at once.")
            .define("enableChatEvent", false);
    public static final ModConfigSpec.ConfigValue<String> CHAT_EVENT_PREFIX = BUILDER
            .comment("What a chat message must start with to reach computer programs (1-8 characters, no spaces, not starting with /). The prefix is removed before delivery.")
            .define("chatEventPrefix", "!", com.nishiyu.lunex.script.computer.ComputerChat::validPrefix);
    public static final ModConfigSpec.IntValue CHAT_EVENT_RADIUS = BUILDER
            .comment("How close (in blocks) a player must be to a computer for its program to receive the message.")
            .defineInRange("chatEventRadius", 16, 1, 64);
    public static final ModConfigSpec.ConfigValue<String> WORKSPACE_DIR = BUILDER
            .comment("The directory where programs, UI files, and JSON data are stored.",
                    "Relative to the 'run' directory (the game's root folder).")
            .define("workspaceDirectory", "lunex_programs");
    // -----------------------------------------------------------------
    // 新規追加: Traitの表示設定
    // -----------------------------------------------------------------
    public static final ModConfigSpec.EnumValue<TraitVisibility> TRAIT_VISIBILITY = BUILDER
            .comment("Set the visibility level of locked traits in the Bio Printer.",
                    "HIDDEN: Completely hidden.",
                    "SILHOUETTE: Only shows existence (???).",
                    "NAME_AND_MATERIALS: Shows name and required materials.",
                    "FULL: Shows all information including stats and abilities.")
            .defineEnum("traitVisibility", TraitVisibility.SILHOUETTE);
    // -----------------------------------------------------------------
    // mechanical の BioMob のグリッド動作コスト（旧タートルの稼働コスト）
    // -----------------------------------------------------------------
    public static final ModConfigSpec.DoubleValue BIO_GRID_ACTION_COST_MULTIPLIER = BUILDER
            .comment("Energy cost multiplier for mechanical Bio Mob grid actions (mob.forward / turn / dig / place).",
                    "Base costs: move 200 FE, turn 50 FE, dig 150 FE, place 50 FE. Set to 0 to make grid actions free.")
            .defineInRange("bioGridActionCostMultiplier", 1.0, 0.0, 100.0);
    // -----------------------------------------------------------------
    // BioMob の AI の負荷（COMPILATION_SPEC §10.5 PE-1・PE-2・PE-4）
    // -----------------------------------------------------------------
    public static final ModConfigSpec.IntValue BIO_PATH_STARTS_PER_TICK = BUILDER
            .comment("Maximum number of Bio Mob path computations started per dimension per tick.",
                    "Requests beyond this wait in a queue (mobs near players first; waiting raises the priority).")
            .defineInRange("bioPathStartsPerTick", 8, 1, 1000);
    public static final ModConfigSpec.BooleanValue BIO_SENSOR_THROTTLE = BUILDER
            .comment("Sample Bio Mob sensors less often far from players (x2 beyond 32 blocks, x4 beyond 64 blocks).",
                    "Sensors are re-sampled at once when a player comes back into range.")
            .define("bioSensorThrottle", false);
    public static final ModConfigSpec.BooleanValue BIO_BRAIN_EVENT_DRIVEN = BUILDER
            .comment("Re-evaluate Bio Mob behavior trees only on events, sensor changes, timers and finished actions (PE-4).",
                    "Set to false to evaluate every tick like before (for comparison and troubleshooting).")
            .define("bioBrainEventDriven", true);
    public static final ModConfigSpec.IntValue AI_WORKER_THREADS = BUILDER
            .comment("Threads that run shared Lunex Script AI (lunex_ai) in parallel at the end of each server tick, including the server thread (PE-5).",
                    "0 = automatic (cores - 1, at most 4). 1 = run on the server thread only. Takes effect on the next server start.")
            .defineInRange("aiWorkerThreads", 0, 0, 64);
    // -----------------------------------------------------------------
    public static final ModConfigSpec SPEC = BUILDER.build();

    // -----------------------------------------------------------------
    // General Settings (一般的な設定)
    // -----------------------------------------------------------------
    static {
        BUILDER.push("General");
    }

    static {
        BUILDER.pop();
    }

    // -----------------------------------------------------------------
    // HTTP API Settings (HTTP通信に関する設定)
    // -----------------------------------------------------------------
    static {
        BUILDER.push("HTTP API");
    }

    static {
        BUILDER.pop();
    }

    // -----------------------------------------------------------------
    // Workspace Settings (作業スペースに関する設定)
    // -----------------------------------------------------------------
    static {
        BUILDER.push("Workspace");
    }

    static {
        BUILDER.pop();
    }

    // -----------------------------------------------------------------
    // Enum定義: 未解放Traitの表示レベル
    // -----------------------------------------------------------------
    public enum TraitVisibility {
        HIDDEN,             // 全非表示（ツリーに存在すらしないように見せる）
        SILHOUETTE,         // 存在表示（ノードは表示するが「???」にする）
        NAME_AND_MATERIALS, // 名前＆材料表示（効果や説明は隠す）
        FULL                // 性能まで全表示（すべて丸見え）
    }
}