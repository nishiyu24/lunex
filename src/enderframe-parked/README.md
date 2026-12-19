# Enderframe 連携コード（退避）

Enderframe から切り離した時点の、Enderframe 依存コードの退避場所です。
このディレクトリはビルド対象外（どの sourceSet にも含まれない）です。

Enderframe の API が固まったら、ここを参照して UI 連携を再実装してください。
本体側の該当ファイルは仮置き実装（バニラ描画 / 内容を保持するだけのスタブ）に置き換えてあります。

パッケージは P1（COMPILATION_SPEC §10.5）の 6 大枠構成に合わせて付け替え済みで、本体側の同名クラスと同じ位置にあります。

| 退避ファイル | 本体側の対応 |
| :--- | :--- |
| `common/client/EnderFrameIntegration.java` | （本体側なし。再統合時に追加） |
| `machine/client/PortableScreenItemRenderer.java` | `machine/client/PortableScreenItemRenderer`（仮置き描画） |
| `machine/menu/PortableScreenScreen.java` | `machine/menu/PortableScreenScreen`（仮置き） |
| `network/mcnet/ScreenSessionManager.java` | `network/mcnet/ScreenSessionManager`（内容保持のみ） |
| `lua/client/ClientAPIRegistry.java` | （PX で本体側を削除。補完は `lua/EditorCatalog` が台帳から作る） |
| `api/client/ClientDOMAPI.java` | （本体側なし） |
| `api/machine/ScreenAPI.java` | `api/machine/ScreenAPI`（仮置き） |

## 再統合時の注意（PX 以降）

PX（COMPILATION_SPEC §10.5）で、Lua API の登録経路（`IMainframeAPI`・`APIRegistry`・`ClientAPIRegistry`・`ClientScriptManager#injectAPI`）は削除され、宣言台帳へ一本化されました。退避コードの `ScreenAPI`・`ClientDOMAPI`・`ClientAPIRegistry` はこれらの旧経路を参照しているため、そのままでは戻せません。

- `ClientDOMAPI` などの API は、`LuaModuleSpec.builder(VmKind.CLIENT).api("名前", Api.class, ctx -> …)` として `api/LuaModules` に宣言します（VM への注入・予約名・エディタ補完は自動）。
- 手書きの補完一覧（`ClientAPIRegistry`）は戻さず、`@LuaFunction` の説明から `EditorCatalog` に生成させます。
- 手順は COMPILATION_SPEC §10.5 PX の「追加手順（確定）」を参照してください。
- PL-6c で、クライアントの画面のスクリプトは Lua から Lunex Script（ホスト `screen`）に替わりました。`EnderFrameIntegration` は `script/screen/ClientScreenScripts`（`loadClientScript`・`triggerClientEvent`）を呼ぶように書き換えてあります。画面の操作は、操作の名前の関数を呼ぶのではなく `on("action", (name, value) => …)` に届きます。`ClientDOMAPI`（Lua の DOM 操作）は Lunex Script の宣言がまだないので、戻すときは台帳（`script/ScriptModules` の `screen_client`）に宣言と実装を足してください。
