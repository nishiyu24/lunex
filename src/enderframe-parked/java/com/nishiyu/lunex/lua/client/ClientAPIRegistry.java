package com.nishiyu.lunex.lua.client;

import com.nishiyu.lunex.api.client.ClientDOMAPI;
import com.nishiyu.lunex.api.client.ClientFetchAPI;
import com.nishiyu.lunex.lua.APIRegistry;
import com.nishiyu.lunex.lua.APIRegistry.SuggestionDef;

import java.util.ArrayList;
import java.util.List;

public class ClientAPIRegistry extends APIRegistry {

    @Override
    protected void registerAPIs() {
        registerAPIClass("document", ClientDOMAPI.class);
        registerAPIClass("", ClientFetchAPI.class);

        // -----------------------------------------------------
        // クライアントDOM要素 (element) 用のメソッドサジェスト
        // (DOMの要素は動的に生成されるため、型情報を手動で定義して補完対象にする)
        // -----------------------------------------------------
        suggestions.add(new SuggestionDef("api", "element", "setText", List.of("str:text"), new ArrayList<>(), "テキストを設定します。", "Sets text.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "setAttribute", List.of("str:attr", "str:value"), new ArrayList<>(), "属性を設定します。", "Sets an attribute.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "removeAttribute", List.of("str:attr"), new ArrayList<>(), "属性を削除します。", "Removes an attribute.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "addEventListener", List.of("str:event", "val:action"), new ArrayList<>(), "イベントリスナーを登録します。", "Adds an event listener.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "getAttribute", List.of("str:attr"), List.of("str:value"), "属性を取得します。", "Gets an attribute.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "getText", new ArrayList<>(), List.of("str:text"), "テキストを取得します。", "Gets the text.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "appendElement", List.of("str:tag", "str:newId"), new ArrayList<>(), "子要素を追加します。", "Appends a child element.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "remove", new ArrayList<>(), new ArrayList<>(), "要素を削除します。", "Removes the element.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "clear", new ArrayList<>(), new ArrayList<>(), "子要素を全てクリアします。", "Clears all child elements.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "setSpeed", List.of("num:speed"), new ArrayList<>(), "動画等の再生速度を設定します。", "Sets playback speed.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "seek", List.of("num:seconds"), new ArrayList<>(), "動画等の再生位置をシークします。", "Seeks playback position.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "play", new ArrayList<>(), new ArrayList<>(), "動画を再生します。", "Plays the video.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "pause", new ArrayList<>(), new ArrayList<>(), "動画を一時停止します。", "Pauses the video.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "togglePause", new ArrayList<>(), new ArrayList<>(), "動画の再生・一時停止を切り替えます。", "Toggles play/pause.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "stop", new ArrayList<>(), new ArrayList<>(), "動画を停止して先頭に戻します。", "Stops and rewinds the video.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "setVolume", List.of("num:volume"), new ArrayList<>(), "動画の音量を 0.0〜1.0 で設定します。", "Sets volume (0.0-1.0).", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "setMuted", List.of("bool:muted"), new ArrayList<>(), "動画をミュートします。", "Mutes the video.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "setLoop", List.of("bool:loop"), new ArrayList<>(), "動画のループ再生を設定します。", "Sets loop playback.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "isPaused", new ArrayList<>(), List.of("bool:paused"), "動画が一時停止中かを取得します。", "Returns whether the video is paused.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "getCurrentTime", new ArrayList<>(), List.of("num:seconds"), "動画の現在の再生位置を取得します。", "Gets the current playback position.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "getDuration", new ArrayList<>(), List.of("num:seconds"), "動画の長さを取得します。", "Gets the video duration.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "getVolume", new ArrayList<>(), List.of("num:volume"), "動画の音量を取得します。", "Gets the video volume.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "isMuted", new ArrayList<>(), List.of("bool:muted"), "動画がミュート中かを取得します。", "Returns whether the video is muted.", false, false, new ArrayList<>()));
        suggestions.add(new SuggestionDef("api", "element", "isLooping", new ArrayList<>(), List.of("bool:loop"), "動画がループ中かを取得します。", "Returns whether the video is looping.", false, false, new ArrayList<>()));
    }
}