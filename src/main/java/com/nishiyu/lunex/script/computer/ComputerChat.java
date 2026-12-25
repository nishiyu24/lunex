package com.nishiyu.lunex.script.computer;

import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.script.ServerViews;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.ServerChatEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;

/**
 * チャットをコンピューターの {@code ChatReceived} に渡す（PH-3。DESIGN_PLAN.md B5.12）。全員の発言を読めると監視に使えるので、
 * サーバーの設定 {@code enableChatEvent} が真のときだけ、近くの人の、決まった記号で始まる発言だけを渡す。発言そのものは変えない・消さない。
 *
 * <p>{@link #validPrefix} は設定の読み込み（レジストリより前）から呼ばれるので、ここには重い static の値を置かない。
 */
public final class ComputerChat {

    /** 記号の長さの上限。 */
    private static final int MAX_PREFIX = 8;

    private ComputerChat() {
    }

    static void register() {
        // 他の MOD が取り消した発言は渡さない（最後に見る）
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (ServerChatEvent e) -> {
            if (!enabled()) return;
            ServerPlayer player = e.getPlayer();
            String text = e.getRawText();
            // 本体は主スレッドで出す。別のスレッドから出す MOD があっても、コンピューターは主スレッドで触る
            if (player.server.isSameThread()) receive(ComputerScripts.hosts(), player, text);
            else player.server.execute(() -> receive(ComputerScripts.hosts(), player, text));
        });
    }

    /** 設定で許されているか。設定を読む前（単体試験）は既定値（許さない）。 */
    static boolean enabled() {
        try {
            return Config.ENABLE_CHAT_EVENT.get();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /** 記号に使えるか。空なら全部の発言が当てはまり、{@code /} はコマンドなので届かない。 */
    public static boolean validPrefix(@Nullable Object o) {
        return o instanceof String s && !s.isEmpty() && s.length() <= MAX_PREFIX && !s.startsWith("/") && s.chars().noneMatch(Character::isWhitespace);
    }

    /** 記号を除いた発言（前後の空白も除く）。記号で始まらない・記号だけなら null。 */
    @Nullable
    static String strip(String prefix, String text) {
        if (!validPrefix(prefix)) return null;
        String s = text.strip();
        if (!s.startsWith(prefix)) return null;
        String rest = s.substring(prefix.length()).strip();
        return rest.isEmpty() ? null : rest;
    }

    private static void receive(Collection<ComputerHost> hosts, ServerPlayer player, String text) {
        String message = strip(Config.CHAT_EVENT_PREFIX.get(), text);
        if (message == null) return;
        int radius = Config.CHAT_EVENT_RADIUS.get();
        String name = player.getGameProfile().getName();
        for (ComputerHost h : hosts) {
            var computer = h.computer();
            if (computer.getLevel() == null || computer.isRemoved()) continue;
            if (ServerViews.inRange(player, computer.getLevel(), Vec3.atCenterOf(computer.getBlockPos()), radius)) h.fire("ChatReceived", name, message);
        }
    }
}
