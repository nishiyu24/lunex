package com.nishiyu.lunex.script.screen;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.script.ScriptLedger;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 画面のスクリプト（{@link ScreenScripts}）をクライアントにつなぐ（PL-6c）。旧来の {@code ClientScriptManager} の入口と同じ形で、
 * Enderframe の連携（退避中。{@code src/enderframe-parked}）から呼ぶ。
 *
 * <ul>
 *   <li>クライアントの tick の終わりに進める（クライアントの主スレッド）</li>
 *   <li>fetch はサーバーへ {@code fetch_request} を送り、{@code fetch_response} で応答を受ける</li>
 *   <li>出力と誤りはクライアントのログに出す（Lua の版は標準エラーに出した）</li>
 *   <li>ワールドから出るとすべて閉じる</li>
 * </ul>
 */
@EventBusSubscriber(modid = Lunex.MODID, value = Dist.CLIENT)
public final class ClientScreenScripts {

    private static final ScreenScripts SCRIPTS = new ScreenScripts(ScriptLedger::fromRegistries, new ScreenScripts.Bridge() {
        @Override
        public void sendFetch(String sessionId, String requestId, String endpoint) {
            CompoundTag tag = new CompoundTag();
            tag.putString("requestId", requestId);
            tag.putString("endpoint", endpoint);
            tag.putString("json", "{}");
            PacketDistributor.sendToServer(new AppMessageC2SPacket(sessionId, "fetch_request", tag));
        }

        @Override
        public void log(String sessionId, String line) {
            Lunex.LOGGER.info("[Screen {}] {}", sessionId, line);
        }
    });

    private ClientScreenScripts() {
    }

    /** 画面のスクリプトを読み込む（前のプログラムは止める）。 */
    public static void loadClientScript(String sessionId, String text) {
        SCRIPTS.load(sessionId, text);
    }

    /** 画面の操作（{@code on("action", …)}）。 */
    public static void triggerClientEvent(String sessionId, String actionName, Object value) {
        SCRIPTS.action(sessionId, actionName, value);
    }

    public static void handleFetchResponse(String requestId, String json) {
        SCRIPTS.fetchResponse(requestId, json);
    }

    public static void handleServerEvent(String sessionId, String eventName, String json) {
        SCRIPTS.serverEvent(sessionId, eventName, json);
    }

    public static void clearSession(String sessionId) {
        SCRIPTS.clear(sessionId);
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        SCRIPTS.tick();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        SCRIPTS.clearAll();
    }
}
