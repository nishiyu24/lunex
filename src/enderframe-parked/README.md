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
| `lua/client/ClientAPIRegistry.java` | `lua/client/ClientAPIRegistry` |
| `api/lua/client/ClientDOMAPI.java` | （本体側なし） |
| `api/lua/machine/ScreenAPI.java` | `api/lua/machine/ScreenAPI`（仮置き） |
