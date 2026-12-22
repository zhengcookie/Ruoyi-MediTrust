<div align="center">

# 云链·医问 · Ruoyi-MediTrust

**検証可能な電子カルテ — 署名、コンソーシアムチェーンへの記録、改ざんされていないことの証明。**

[English](README.en.md) · [简体中文](README.md) · [日本語](README.ja.md)

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/zhengcookie/Ruoyi-MediTrust/ci.yml?branch=main&style=for-the-badge&label=CI" alt="CI" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/stargazers"><img src="https://img.shields.io/github/stars/zhengcookie/Ruoyi-MediTrust?style=for-the-badge&logo=github" alt="Stars" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/network/members"><img src="https://img.shields.io/github/forks/zhengcookie/Ruoyi-MediTrust?style=for-the-badge&logo=github" alt="Forks" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/graphs/contributors"><img src="https://img.shields.io/github/contributors/zhengcookie/Ruoyi-MediTrust?style=for-the-badge" alt="Contributors" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues"><img src="https://img.shields.io/github/issues/zhengcookie/Ruoyi-MediTrust?style=for-the-badge" alt="Issues" /></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=for-the-badge" alt="License: MIT" /></a>

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust"><img src="docs/assets/hero-en.svg" alt="Ruoyi-MediTrust hero" width="100%" /></a>

<p align="center">
  <b>Built on</b> RuoYi · Vue 3 · Spring Boot · FISCO-BCOS 2.x · Solidity
</p>

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues/new?labels=enhancement">✨ 機能提案</a> · <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues/new?labels=bug">🐛 バグ報告</a> · <a href="#クイックスタート">🚀 クイックスタート</a>

</div>

---

## このプロジェクトについて

> 電子カルテの信頼性は、その背後にある証明にかかっています。本プロジェクトは **作成 → 署名 → チェーン記録 → 検証** のループを閉じ、プラットフォーム運用者でさえ黙って書き換えられないチェーンに対してカルテを照合できるようにします。

- **チェーン上の最小データ** — チェーンには `SHA-256` ハッシュ、署名、公開鍵、メタデータのみを保存。患者の本文はアプリケーション DB に残ります。[ADR-0003](docs/adr/0003-chain-minimal-data.md) を参照。
- **三重検証** — `hashMatch ∧ signatureValid ∧ chainReceipt` のすべてが成立して初めて検証成功。ローカル DB の改ざんだけでは通りません。
- **1 バージョン 1 記録** — 各バージョンを固定フィールド順で正規化し、ハッシュ化・署名・記録。履歴を追跡できます。
- **ロール分離** — 医師は作成/署名/記録、患者は閲覧/検証。アクセスポリシーにより管理者はカルテ本文を拒否されます。
- **ローカル再現可能** — ワンクリック起動は fail-fast プリフライトで、起動前にポート、鍵、証明書、ビルド成果物を検査します。

<sub>用語と信頼境界：[GLOSSARY.md](GLOSSARY.md) · [医療身分ベースライン](docs/medical-identity-baseline.md)</sub>

---

## スクリーンショット

<p align="center"><sub><code>ruoyi-web-vue3-ts/e2e/</code> の Playwright 証明チェーン回帰テストから取得。</sub></p>

<table>
  <tr>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/03-doctor-evidenced.png" alt="医師画面・記録済み" width="100%" />
      <br /><sub><b>医師画面 · カルテ管理</b><br />作成 → 署名 → 記録、バージョンごとのステータス</sub>
    </td>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/04-doctor-verify-dialog.png" alt="検証ダイアログ" width="100%" />
      <br /><sub><b>検証ダイアログ</b><br />ハッシュ一致 + 署名有効 + チェーン受領</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/05-patient-my-medical.png" alt="患者画面・マイカルテ" width="100%" />
      <br /><sub><b>患者画面 · マイカルテ</b><br />カルテ閲覧と記録の検証</sub>
    </td>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/06-patient-verify-dialog.png" alt="患者検証" width="100%" />
      <br /><sub><b>患者画面 · 検証</b><br />同じ信頼チェックを患者側から</sub>
    </td>
  </tr>
</table>

---

## 検証の仕組み

```
  医師                        アプリ                          FISCO-BCOS チェーン
    |                            |                                 |
    |-- カルテ作成 ------------->|                                 |
    |                            |-- 正規化（固定フィールド順）       |
    |                            |-- SHA-256 -> contentHash        |
    |<-- ECDSA 署名 -------------|                                 |
    |-- /evidenceMedicalRecord ->|-- storeEvidence(tx) ----------->|
    |                            |-- receipt.status を確認 --------|
    |                            |<-- tx hash / ブロック / アドレス --|
    |                            |                                 |
    |-- GET /verifyMedicalRecord |                                 |
    |                            |-- ハッシュ再計算 --------------->|
    |                            |-- 署名検証（ローカル鍵）          |
    |                            |-- queryEvidence --------------->|
    |                            |<-- trusted = 3 つすべて成立 ------|
```

**ステータス遷移：** `PENDING` → `EVIDENCED`（成功）または `FAILED`（手動再投）。

**正確な保証**（言い過ぎを避けるため重要）：

- 署名検証にはローカル保存の公開鍵（記録内の鍵、フォールバックは医師プロフィールの鍵）を使用し、チェーンが返した公開鍵は**使用も比較もしていません**。
- チェーン上の `doctorSignature` が**空でない場合のみ**ローカル署名との比較が行われます。`storeEvidence` コントラクトは空でない署名を要求しないため、ハッシュ一致＋チェーン署名が空でも `trusted=true` になり得ます。
- フィールド暗号化（`ENC:v1`）はカルテ本文とバージョンスナップショットを対象とします。既存の平文行は opt-in 移行を実行するまで平文のままです。

---

## 機能マトリクス

| モジュール | 主な機能 |
| --- | --- |
| **医師画面** | ダッシュボード、予約承認、患者管理、カルテ作成/署名/記録/検証 |
| **患者画面** | 予約、マイカルテ、独立検証 |
| **チェーン層** | `MedicalEvidence` / `MedicalPlatform` Solidity コントラクト、SDK 2.9.1、単一グループ 2.x ノード |
| **信頼制御** | RBAC、アクセスポリシー（管理者は本文不可読）、認可と監査ログ、フィールド暗号化 |
| **エンジニアリング** | Maven マルチモジュール backend、Vue 3 + TypeScript frontend、CI ゲート、Playwright E2E |

---

## 技術スタック

<div align="center">
  <a href="https://vuejs.org/"><img src="https://img.shields.io/badge/Vue_3.5-35495E?style=for-the-badge&logo=vuedotjs&logoColor=4FC08D" alt="Vue 3.5" /></a>
  <a href="https://www.typescriptlang.org/"><img src="https://img.shields.io/badge/TypeScript_5.9-3178C6?style=for-the-badge&logo=typescript&logoColor=white" alt="TypeScript 5.9" /></a>
  <a href="https://vite.dev/"><img src="https://img.shields.io/badge/Vite_8-646CFF?style=for-the-badge&logo=vite&logoColor=white" alt="Vite 8" /></a>
  <a href="https://element-plus.org/"><img src="https://img.shields.io/badge/Element_Plus-409EFF?style=for-the-badge" alt="Element Plus" /></a>
  <a href="https://pinia.vuejs.org/"><img src="https://img.shields.io/badge/Pinia-FFD859?style=for-the-badge&logo=pinia&logoColor=black" alt="Pinia" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring_Boot_2.5.15-6DB33F?style=for-the-badge&logo=springboot&logoColor=white" alt="Spring Boot 2.5.15" /></a>
  <a href="https://fisco-bcos-documentation.readthedocs.io/"><img src="https://img.shields.io/badge/FISCO--BCOS_2.x-1A9CFF?style=for-the-badge" alt="FISCO-BCOS 2.x" /></a>
  <a href="https://soliditylang.org/"><img src="https://img.shields.io/badge/Solidity-363636?style=for-the-badge&logo=solidity&logoColor=white" alt="Solidity" /></a>
  <a href="https://www.mysql.com/"><img src="https://img.shields.io/badge/MySQL_8.0-4479A1?style=for-the-badge&logo=mysql&logoColor=white" alt="MySQL 8.0" /></a>
  <a href="https://redis.io/"><img src="https://img.shields.io/badge/Redis-DC382D?style=for-the-badge&logo=redis&logoColor=white" alt="Redis" /></a>
</div>

| レイヤー | 技術 |
| --- | --- |
| フロントエンド | Vue 3.5 + TypeScript 5.9 + Element Plus + Vite 8 + Pinia |
| バックエンド | Spring Boot 2.5.15（RuoYi 3.8.7、Maven マルチモジュール、Java 8 ターゲット） |
| ブロックチェーン | FISCO-BCOS Java SDK 2.9.1 + Solidity コントラクト（`MedicalEvidence`、`MedicalPlatform`） |
| ストレージ | MySQL 8.0（スキーマ `meditrust`）+ Redis |

---

## クイックスタート

### 要件

- JDK 11（ランチャーは `JAVA_HOME\bin\java.exe`、なければ PATH の `java.exe` を使用。Maven は Java 8 ターゲット）
- Maven 3.x（wrapper なし）
- Node.js `^20.19.0 || >=22.12.0`（Vite 8 に必要）
- MySQL 8.0 と Redis（既定 `127.0.0.1:6379`）
- FISCO-BCOS 2.x ノード（既定 `127.0.0.1:20200`、グループ `1`）。ワンクリック起動のプリフライトではノード未到達は警告のみで、バックエンドは起動しますが実際のチェーン記録は利用できません。

### 1. クローンと設定

```sh
git clone https://github.com/zhengcookie/Ruoyi-MediTrust.git
cd Ruoyi-MediTrust
```

Windows の場合は設定テンプレートをコピーし、実際の値を記入してください：

```bat
copy local.env.bat.example local.env.bat
```

プリフライトに最低限必要な変数：

| 変数 | 用途 |
| --- | --- |
| `MEDITRUST_SIGN_MASTER_KEY` | 医師署名秘密鍵の暗号化管理用マスターキー |
| `MEDITRUST_RECORD_KEY` | カルテ暗号化（`ENC:v1`）用マスターキー |
| `FISCO_EVIDENCE_ADDRESS` | デプロイ済み記録コントラクト アドレス（`0x` + 16 進 40 桁） |

ローカルデモ以外（`MEDITRUST_LOCAL_DEMO != true`）では `MAIL_USERNAME` / `MAIL_PASSWORD` が必須で、`MEDITRUST_EXPOSE_VERIFICATION_CODE` を `true` にしてはいけません。オフラインデモは `deploy/local-demo/local-demo.env.example.bat` をコピーしてください（プレースホルダ `CHANGE_ME` は拒否されます）。詳細は[シークレット管理](docs/fixes/secrets-management.md)。

### 2. データベース準備

- 既存の `meditrust` スキーマ：`HRIP_Backend_match/sql/` の `upgrade_t*.sql` を順番に実行（冪等）。T3 は T2 に、T5 は T2/T3 に、T10 は T1/T2 に依存するため、先に[医療身分ベースライン](docs/medical-identity-baseline.md)のチェックリストを参照。
- 新規環境：完全なゼロから構築するスクリプトはリポジトリに**ありません**。現在のスキーマ バックアップをメンテナーに request してください（`meditrust_backup_*.sql` は gitignore 済み）。`meditrust-chain.sql` は歴史的エクスポートなので初期化に使わないでください。

### 3. 手動ビルドと起動

```powershell
cd HRIP_Backend_match
mvn -DskipTests package
java -jar ruoyi-admin\target\ruoyi-admin.jar     # http://localhost:8085

cd ..\ruoyi-web-vue3-ts
npm install
npm run dev                                       # http://localhost:5173
```

バックエンド起動前に cmd セッションで `call ..\local.env.bat` を実行してください。開発サーバーは `/dev-api` を `http://localhost:8085` にプロキシします。

### 4. ワンクリック起動（Windows）

まずビルド成果物を作成し、ルートの `一键启动.bat` を実行します。

```bat
cd HRIP_Backend_match && mvn -pl ruoyi-admin -am package -DskipTests
cd ..\ruoyi-web-vue3-ts && npm ci --legacy-peer-deps && npm run build:prod
```

ランチャーは `scripts/oneclick-preflight.ps1` を実行し、必須変数・鍵・証明書・ポート・ビルド成果物のいずれかが欠けていれば fail-fast します。FISCO ノード未到達は警告のみです。バックエンド起動後は `/captchaImage` をポーリングして `8085` の準備完了を待ってから（最大約 90 秒）frontend `5173`（`vite preview`、`/prod-api` → `8085`）を起動し、Spring Boot の起動中にプロキシが 502 を返すのを防ぎます。プリフライトは到達性とファイル存在のみを確認し、DB パスワードやコントラクトの有効性は検証しません（起動時設定は `MediTrustStartupSelfCheck` が担当）。

---

## テストとチェック

| 対象 | コマンド |
| --- | --- |
| バックエンド | `mvn test`（`HRIP_Backend_match/` 内） |
| フロント 型チェック | `npm run type-check` |
| フロント 単体テスト | `npm test` |
| フロント Lint | `npm run lint:check` |
| 証明 E2E | [e2e/README.md](ruoyi-web-vue3-ts/e2e/README.md)（backend/frontend/chain すべて稼働が必要） |

---

## ロードマップ

- [x] 証明ループ：作成 → 署名 → 記録 → 検証
- [x] 医師/患者画面と Playwright 証明回帰
- [x] CI ゲート：backend 単体テスト、frontend lint / type-check / 単体テスト / 本番ビルド
- [ ] AI カルテアシスタント — 認可済みデータのみ、診断結論を書かず、権限を迂回せず、チェーン鍵に直接アクセスしない

優先順位：[アップグレード計画](docs/upgrade/项目升级实施方案.md) · 既知の問題：[open issues](https://github.com/zhengcookie/Ruoyi-MediTrust/issues)

---

## コントリビューション

Issue と Pull Request、どちらも歓迎します。

1. リポジトリを Fork しブランチを作成：`git checkout -b feature/AmazingFeature`
2. コミット：`git commit -m 'Add some AmazingFeature'`
3. Push：`git push origin feature/AmazingFeature`
4. Pull Request を開く

提出前に上記のチェックをローカルで実行してください。CI はすべての PR で backend 単体テストと frontend lint / type-check / 単体テスト / 本番ビルドを実行します。

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/graphs/contributors"><img src="https://contrib.rocks/image?repo=zhengcookie/Ruoyi-MediTrust" alt="Contributors" /></a>

---

## ライセンス

MIT © 2025–2026 zhengcookie — [LICENSE](LICENSE) を参照。
フロントエンド ディレクトリ `ruoyi-web-vue3-ts/` は上流 RuoYi-Vue3 の MIT ライセンス（Copyright (c) 2023 黄龙）を保持しています。

---

## 連絡先と感謝

[GitHub @zhengcookie](https://github.com/zhengcookie) · [プロジェクト ホーム](https://github.com/zhengcookie/Ruoyi-MediTrust)

[RuoYi](https://www.ruoyi.vip)、[FISCO-BCOS](https://github.com/FISCO-BCOS/FISCO-BCOS)、[FISCO-BCOS Java SDK](https://github.com/FISCO-BCOS/java-sdk) に感謝します。
