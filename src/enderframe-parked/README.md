# Enderframe 連携コード（退避）

Enderframe から切り離した時点の、Enderframe 依存コードの退避場所です。
このディレクトリはビルド対象外（どの sourceSet にも含まれない）です。

ゲーム内 IDE（PI-1a）は、ここのコードを使わずに `script/editor/ide/` に新しく作りました。残っているのは、スクリーンブロック・ポータブルスクリーン・AR グラスの描画（PI-1b。`docs/DESIGN_PLAN.md` の B10.37）です。

ここのコードが使う旧レンダラの API（`WebRenderCore`・`UIElement`・`WebAnimator` など）は、今の Enderframe にはありません。そのままでは戻せないので、`Surfaces`・`WebSessionProvider` などの公開 API で書き直してください。
本体側の該当ファイルは仮置き実装（バニラ描画 / 内容を保持するだけのスタブ）に置き換えてあります。

パッケージは本体の 5 領域（`common`・`bio`・`machine`・`network`・`script`）の構成に合わせてあり、本体側の同名クラスと同じ位置にあります。

| 退避ファイル | 本体側の対応 |
| :--- | :--- |
| `common/client/EnderFrameIntegration.java` | （本体側なし。再統合時に追加） |
| `machine/client/PortableScreenItemRenderer.java` | `machine/client/PortableScreenItemRenderer`（仮置き描画） |
| `machine/menu/PortableScreenScreen.java` | `machine/menu/PortableScreenScreen`（仮置き） |

## 再統合時の注意

- 画面（スクリーン）のセッションは本体の `network/mcnet/ScreenSessionManager`（持ち主・コンピューター・`fetch` の受け手を渡す構築子）を使います。
- 画面のクライアント側のスクリプトは Lunex Script（ホスト `screen`、`void main()`）です。`EnderFrameIntegration` は `script/screen/ClientScreenScripts`（`loadClientScript`・`triggerClientEvent`）を呼びます。画面の操作は `on("action", (name, value) => …)`、コンピューターからの通知は `on("server_event", (name, json) => …)` に届きます。
- 画面の DOM を操作する API はまだありません。足すときは、台帳（`script/ScriptModules` の `screen_client`）に宣言（`ScriptModuleSpec`。説明 `.doc(ja, en)` は必須）を書き、実装を `.implement(…)` か画面のホストの結び付けで渡します。補完・型検査は台帳から自動で作られます。手書きの補完一覧は作りません。
