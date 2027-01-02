# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

**日本語** | [English](README.en.md) | [한국어](docs/README.ko.md) | [简体中文](docs/README.zh-CN.md) | [繁體中文](docs/README.zh-TW.md) | [Русский](docs/README.ru.md) | [Português (BR)](docs/README.pt-BR.md) | [Bahasa Indonesia](docs/README.id.md) | [Türkçe](docs/README.tr.md) | [Español](docs/README.es.md)

デュアルSIM端末で、データ・通話・メッセージの既定SIMを別々に管理するアプリです。電波と通信品質を比較してデータSIMを自動切り替えできます。

## 端末起動時の自動起動

「設定」の「端末起動時に自動起動」は初期設定でONです。すでにOFFにしている場合はその設定を維持します。端末起動後は有効にした監視・Wi-Fi復帰だけを再開し、各機能のスイッチや権限、ロック中の制限は変更しません。自動起動がOFFでも、アプリを開くとこれらの機能を再開できます。

## 主な機能

- 手動切り替えと、通信品質が低下した時の自動切り替え。
- Wi-Fi接続時の復帰先をデータ・通話・メッセージごとに指定。
- SIM別の電波・セル・通信品質の表示（Android 16 や One UI 7/8/9 環境の `SignalStrength` フォールバック取得にも対応）。
- 月次・期間指定・複数トッピング・手動残量に対応したデータプラン管理。
- 通話中の切り替え抑制、連続判定・クールダウン・ヒステリシス・ピンポン抑制・候補別バックオフ、手動切り替え後の一時保持。
- 一時切り替えの前に通信品質を確認し、電波表示だけが低下した場合の不要な切り替えを防止。OSの検証結果の反映が遅い場合は、ハングしない有界プローブで実際に通信して疎通を確認します。
- 速度測定では、十分なデータが得られれば、初期接続の待ち時間を除いた定常転送区間の速度を優先します。
- **省電力モード（5Gオート相当の自動4G制御）**: Shizuku / Sui 経由で Android の `ALLOWED_NETWORK_TYPES_REASON_POWER` のみを使用し、ユーザーの優先ネットワーク設定（`REASON_USER`）を上書きせずに Wi-Fi 接続中・画面オフ時（15秒猶予）・高速移動中（セル切替頻度検知＋3分保持）・低バッテリー時（20%以下/25%復帰）の 5G NR を自動無効化・自動復元します（対象 SIM 選択・通話中保護・オフ/停止時の自動復元対応）。
- 省電力・通信量最適化: 消灯中の監視停止、自動切替OFF（Wi-Fi復帰専用）時の不要な起床抑制、省電力モード／高速移動中の定期速度測定・候補SIM計測・無線スキャン間引き、Wi-Fi安定接続時の5分間隔待機およびWi-Fi接続中のセルラートリガー抑止、端末起動・アプリ更新後の自動復帰。
- 端末内の診断ログの表示・書き出し。
- 「ホーム」「無線」「設定」の3画面はJetpack ComposeとMaterial 3を使用しています。「設定」の **Material You**（初期設定はON）で壁紙に合わせたテーマカラーを適用します（Dynamic Color）。OFFにすると標準のブルーテーマに戻ります。
- 「設定」→「ライセンス」から、SIM Pilot本体とオープンソースライブラリをまとめたフルスクリーンの一覧を開けます。名前・ライセンス・IDで検索でき、詳細画面ではライセンス全文を読んだり、クリップボードにコピーしたりできます。
- **全10言語対応**: 日本語・英語・韓国語・簡体字中国語・繁体字中国語・ロシア語・ポルトガル語（ブラジル）・インドネシア語・トルコ語・スペイン語に対応し、Android 13以降のアプリ別言語設定（`locales_config.xml`）に対応します。

## 対応環境・初期設定

Android 12（API 31）以降を搭載した `arm64-v8a` 対応のDSDV端末と、ShizukuまたはShizuku Plusが必要です。Android 16・One UI 7/8/9 環境にも対応しており、端末で切り替え方法を検出できた機能だけを有効にします。

安定版 `v1.12.2` のターゲットSDKはAPI 37です。リリースAPKでは、R8によるコード圧縮と未使用リソースの削除を行い、収録ロケールを対応する全10言語（`en` / `ja` / `ko` / `zh-CN` / `zh-TW` / `ru` / `pt-BR` / `id` / `tr` / `es`）に絞ることで容量を抑えています。

1. [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) または [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest) から配布APKをインストールします。
2. Shizukuを起動してSIM Pilotへのアクセスを許可します。
3. 電話・位置情報の権限を許可し、必要に応じてバッテリー最適化の対象外にします。
4. 「設定」で品質判定とWi-Fi接続時の動作、データプランを確認します。
5. 「データSIMを自動切替」をONにします。

## 通信量・制限

品質の測定には通信を使用します。Wi-Fi接続中は自動フェイルオーバーやセルラートリガーを止め、消灯中は監視・通信測定を停止します。切り替えや比較で通信が一時途切れる場合があります。通話中の切り替えは抑制しますが、すべての通信アプリの継続を保証する機能ではありません。

残容量の集計にはOS側の遅延があります。請求や正確な残容量は通信事業者の案内を確認し、必要なら手動残量を使ってください。自動復帰がONでも、Shizukuが起動するまでは切り替えを待ちます。

## プライバシー・停止

診断ログは端末内へ保存します。電話番号・ICCID・IMEIは記録しません。回線名、電波値、セル識別情報、通信量、切り替え履歴を含むため、ログを共有する前に内容を確認してください。疎通確認にはAndroidの接続確認先、速度測定にはCloudflare Speed Testを使用します。

自動切り替えを止める場合はスイッチをOFFにします。必要ならデータ・通話・メッセージの既定SIMを手動で戻します。

## 開発者向け・ライセンス

ビルド手順、内部構造、検証方法は[開発者向けガイド](docs/development.md)を、使用するツールのバージョンは[ビルド環境](docs/build-environment.md)を参照してください。不具合報告は[Issues](https://github.com/OneUI-Mods/sim-pilot/issues)へ、端末・OS・対象アプリの版と再現手順を添えてください。

SIM Pilot本体は[LICENSE](LICENSE)に記載のとおり **All rights reserved** です。リポジトリの公開は再配布の許諾を意味しません。第三者コンポーネントは[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)を参照してください。

[OneUI Modsのアプリ一覧](https://github.com/OneUI-Mods)

## 開発を応援する

このプロジェクトが役に立ったら、[GitHub Sponsors](https://github.com/sponsors/ryuya0124) で開発を応援していただけるとうれしいです。

[![開発を応援する](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
