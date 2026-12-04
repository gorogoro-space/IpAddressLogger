# IpAddressLogger

プレイヤーのログイン時に IP アドレス・UUID・名前を記録する Paper 用プラグイン(Paper 1.21.11 以降・Java 21 必須)。
リポジトリ: https://github.com/gorogoro-space/IpAddressLogger (LGPL-3.0)

## 作業の進め方(必ず守ること)

- **設計が確定するまで実装しない。** 機能追加や仕様変更は、まず設計案(何を・なぜ・どう変えるか、影響範囲)を提示し、承認を得てからコードを書く。
- 判断が必要な点は、選択肢を示して質問する。勝手に決めない。
- やり取りは日本語で行う。新しく書くコードのコメントは日本語でよい。既存の英語のコメントは、頼まれない限り書き換えない。
- 変更は必要最小限にする。頼まれていないリファクタリングや機能追加はしない。
- 作業後は、変更・追加・削除したファイルの一覧と変更内容を報告する。
- 仕様を変えたら README.md と CLAUDE.md も合わせて更新する。
- `git push` の前には必ず確認を取る。コミットは意味のある単位で分ける。
- リポジトリへの初回の `git push` の前には、「GitHub で Watch 設定(Custom → Issues・Pull requests・Security alerts)と、Private vulnerability reporting・CodeQL・Secret scanning(Push protection を含む)・Dependabot alerts の有効化はしましたか?」と日本語で確認する。自動 Watch は廃止されており、設定しないと issue や PR の通知が届かない。
- コミットメッセージや PR に `Co-Authored-By: Claude` などの署名を付けない。`.claude/` は Git に入れない(`.git/info/exclude` で除外済み)。
- 実装中に設計の抜けや穴に気づいたら、黙って対処せず報告して相談する。
- 記録する IP アドレス・UUID・名前は個人情報。README・コード・コミットメッセージ・issue・PR に実際の値を書かない。
- プルリクエストをチェックするときは、次の観点で確認して報告する。
  - 変更概要(何を・なぜ変えているか)
  - 脆弱性(権限チェックの漏れ、入力値の検証、パスの扱いなど)
  - 安全面(データの破損・消失、再読み込み時の後始末、他プラグインの妨げなど)
  - 性能(TPS など)の低下(高頻度イベントでの重い処理、メインスレッドでの同期 I/O、定期タスクの追加など。「最重要の設計方針」に沿っているか)

## 環境

- Paper 1.21.11(`io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT`、`compileOnly`)/ `plugin.yml` の `api-version: '1.21.11'`(1.21.11 未満のサーバーでは読み込まれない)。勝手に変えない
- **Java 21 必須。** `build.gradle.kts` の toolchain で JDK 21 を使い、Java 21 の class ファイルを出力する。勝手に変えない
- ビルド: Gradle(Kotlin DSL、wrapper 9.7.1)。`gradlew.bat clean build`(Windows)。**JDK 21 で実行する**(JDK の場所は `CLAUDE.local.md`)。「ビルドして」と言われたら常にクリーンビルドする。成果物は `build/libs/IpAddressLogger-<version>.jar`
  - IntelliJ の「アーティファクトのビルド」はクラスファイルが入らないことがある。必ず Gradle でビルドする
- バージョンは `gradle.properties` の `version` だけで管理する。`plugin.yml` の `version: '${version}'` は `processResources` でビルド時に置き換わる
- パッケージ: `space.gorogoro.ipaddresslogger`(**すべて小文字**。大文字が混ざると plugin.yml の main と一致せず起動しない)
- 動作確認は、リリース後に jar をダウンロードして PlugManX の `plugman reload` で行う。jar を差し替えるときは先に古い jar を消す(同じ名前のプラグインが 2 つあると、どちらが読まれるかわからない)
- サーバーと開発 PC の環境情報は `CLAUDE.local.md`(Git に入れない)を参照する

## 最重要の設計方針

### TPS に影響させない
- 高頻度イベント(PlayerInteractEvent、PlayerMoveEvent など)は、安い判定を先に行い、対象外なら即座に抜ける
- BlockPhysicsEvent、VehicleMoveEvent など発生頻度が極端に高いイベントは使わない
- メインスレッドでファイルや DB の同期 I/O をしない(起動時・リロード時に一度だけ行う小さなファイルの読み込みは除く)
  - 記録ファイルの書き込みは、専用の書き込みスレッド(`IpAddressLogger-writer`、1 本)だけで行う。`getConfig()`・`saveConfig()` は使わない(2.0 で変更。以前はログインのたびにメインスレッドで全体を書き直していた)
- 定期タスクは最小限にし、追加するときは頻度と理由を設計案に書く

### データの保存
- プラグインフォルダ以外には何も書き込まない

### 他プラグインとの関係
- 既存の機能を妨げないこと。イベントをキャンセルしない

## 機能仕様

(現在の実装の動作。仕様を変えたらここを更新する)

- **起動時(`onEnable`)**: プラグインフォルダと `config.yml` が無ければ作る(jar 内のもの)。`config.yml` を `new YamlConfiguration().load()` で 1 回だけ読み、`list` をメモリ上の Set に入れる。書き込みスレッド(デーモン)を作り、イベントを登録して `Loaded N entries.` を出す
  - 読み込みに失敗したら `SEVERE` で `Failed to load ... Recording is disabled.` を出し、イベントの登録も書き込みスレッドの作成もしない(壊れたファイルを数件だけで上書きしないため。`loadConfiguration()` は失敗しても空を返すので使わない)
- **ログイン時(`PlayerJoinEvent`、優先度 `MONITOR`)**: `getAddress()` が null なら何もしない。`IP アドレス(getHostAddress()) UUID 名前` の行を作り、Set に無かったときだけ書き込みを予約する(記録済みなら何もしない)。予約がすでにあれば追加しない(`AtomicBoolean`)
- **書き込み(書き込みスレッド)**: 先に予約を外してから Set の写しを取り、並べ替えて新しい `YamlConfiguration` の `list` に入れ、`config.yml.tmp` に保存して `config.yml` に置き換える(`ATOMIC_MOVE`、使えなければ `REPLACE_EXISTING` だけ)。失敗したら警告とスタックトレースを出す(その行はメモリに残り、次の書き込みで保存される)
- **停止時(`onDisable`)**: 書き込みスレッドを `shutdown()` し、予約済みの書き込みを最大 30 秒待つ。待ち切れなくても警告だけで、メインスレッドから書き直さない(一時ファイルの奪い合いを防ぐ)
- **PlugManX での入れ替え**: `onDisable` で書き込みスレッドを必ず終わらせる。static なフィールドや繰り返しタスクを足さない。`onEnable` は何度呼ばれても動くようにする
- 記録ファイルの形式(`list:` の下に `IP UUID 名前` を文字列の昇順)は 1.1 と同じ。1.1 と相互に読める
- コマンド・権限はない
- 例外はスタックトレースごと `getLogger()` に出す

## 過去にハマった点(他プロジェクトでの経験)

- `config.getString(path, "")` のように既定値を渡すと、jar 内 config.yml の既定値が参照されない。既定値なしで取得して null を判定すること
- plugin.yml で `default: true` にした権限でも、登録されないと Bukkit は「OP のみ」として扱う。全員向けの機能を権限で縛らない

## ファイル構成

- `src/main/java/space/gorogoro/ipaddresslogger/IpAddressLogger.java` — メインクラス。起動・停止、ログイン時の記録
- `src/main/resources/plugin.yml` — プラグイン定義
- `src/main/resources/config.yml` — 記録の保存先(`list`)
- `build.gradle.kts` / `settings.gradle.kts` / `gradle.properties` — Gradle の設定(バージョンは `gradle.properties`)
