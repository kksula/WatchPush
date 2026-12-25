# WatchPush — iQOO WATCH 本地錶盤安裝器

專為 **iQOO WATCH 藍牙版（BlueOS，實測藍牙名稱 iQOO WATCH B3F）** 開發的 Android 本地錶盤管理、預編譯 RPK 封裝及藍牙安裝工具。開發目標是讓手錶使用者可以自行設計、封裝與安裝錶盤，不必先連到 OrbitV 或第三方錶盤商店，也不必更換手錶韌體。

> 非官方獨立開發工具，與 vivo、iQOO 或 OrbitV 無隸屬關係。只在下列手錶和韌體實測；不表示支援其他 BlueOS 裝置。請使用自己有權使用的相容錶盤，不進行韌體修改或解除既有配對。

## 實測環境

| 項目 | 內容 |
|---|---|
| 手錶 | iQOO WATCH 藍牙版 |
| 實測藍牙名稱 | iQOO WATCH B3F |
| 韌體 | DPD2306E_A_1.66.2 |
| 系統 | BlueOS（藍河） |
| 錶盤 | 圓形 466 × 466 |
| 手機端 | Android 8.0 以上；Android 12+ 需要附近裝置權限 |
| 本版 | WatchPush 1.6；四款錶盤 1.0.0.14 |

其他 iQOO、vivo WATCH 型號，以及其他韌體版本均未測試。

## 開發背景與主要功能

原先透過手機上的第三方工具安裝自製錶盤，必須連接其商店才能進行安裝；即使只是要送出本地檔案，也容易受到網路或商店狀態影響。因此開發 WatchPush，將**本地檔案、藍牙傳輸與手錶安裝結果**整合在獨立 Android App。

- **獨立藍牙安裝**：從已配對的手錶建立連線；不須登入第三方服務，也不要求重新配對。
- **本地錶盤管理**：內建四種配色、預覽、選取本地相容 RPK，以及匯入和匯出 WFP2 封裝。
- **高速傳輸**：根據手錶回覆確認資料位移及 CRC32，分批傳送；保留逐包模式作為備援。
- **明確的安裝狀態**：區分藍牙連線、檔案傳送、等待安裝與手錶回報成功；遇到錯誤或額外驗證時停止。
- **保留原廠使用方式**：完成安裝後斷開 WatchPush，再恢復 vivo 健康連線。

## 安裝與使用

1. 若已發佈 APK，從 GitHub Releases 下載對應版本並安裝到 Android；開發過程也可直接使用可信的簽章測試 APK。測試簽章、未上架 Google Play；請僅安裝可信來源。
2. 先透過 vivo 健康完成手錶正常配對；若原管理 App 佔用連線，暫時斷開它或關閉其附近裝置權限，**不要取消配對**。
3. 打開 WatchPush，選擇已配對的手錶並確認藍牙連線。
4. 選四款內建錶盤之一，或匯入本地 .rpk／WFP2 設計 ZIP；安裝前可確認預覽。
5. 安裝並等待手錶明確回報成功。高速模式最多 16 封包一批；若不穩定可切回逐包模式。
6. 斷開 WatchPush 後，可恢復 vivo 健康的權限與連線。

傳輸與封裝本身不需要網路、OrbitV、帳號登入或 ADB。藍牙成功連線不代表安裝成功；只有手錶回覆安裝成功才算完成。

## 自製錶盤與 WFP2

四款內建：冰藍、螢光綠、紫、粉紅。原有直排版面含日期、農曆、星期、天氣、日出日落、步數、海拔、電量與 AOD。海拔以手錶氣壓估算（不是 GPS 校正後的絕對海拔），與原廠數字可能不同。日出日落改為讀取 vivo 健康同步到手錶的天氣時間戳記，不內建固定地區或座標、不額外取得 GPS 定位；同步資料缺失或不是當日則顯示 --:--。資料欄位尚待實機確認。

錶盤原始碼在 `watchfaces/projects/`。使用合法取得的 BlueOS Studio SDK 中 blueos-pack 編譯，每款專案的標準指令如下（在對應子目錄執行）：

```bash
node <blueos-pack>/bin/index.js build --device-type watch-round --force
```

使用相容的正式工具及適用簽章產出 RPK 後，再轉成 WatchPush WFP2：

```bash
python tools/make_project.py my-face.rpk my-face.wfp2.zip --preview preview.png
```

WFP2 保存已編譯及簽章的原始 RPK records、完整外層簽章、中央目錄與 SHA-256，可逐位元重建；**不是在手機上把任意 UX、PNG 或 JS 編譯成 RPK 的工具**。不修改已簽章的套件內容、不跳過手錶的安裝驗證。

## 開發與測試

需要完整 JDK 17+、Python 3、Android SDK Platform 35 與 Build Tools 35.0.0；四款錶盤另需 BlueOS Studio SDK。SDK、私鑰、個人 BLE 日誌和裝置識別資訊都不放入 Git。

```bash
python run_tests.py
node watchfaces/test-metrics.js
python build.py --sdk <Android SDK 路徑>
```

未提供 keystore 會生成未簽章 APK，不可直接安裝。已有同一把 Android APK 私密簽章金鑰的所有者可在本機設定 WATCHPUSH_KS_PASS（必要時 WATCHPUSH_KEY_PASS）環境變數，使用 `--keystore` 與 `--alias` 建立簽章 APK。別將密碼、keystore 或 BlueOS SDK 的私鑰推進 Git。不同 Android APK 簽章無法直接覆蓋更新。Android APK 簽章與手錶 RPK 簽章彼此獨立。

1.6 APK 與四款 RPK 已編譯，APK 簽章檢查、40 項 JVM 回歸、四款錶盤 JS 模擬與 WFP2 逐位元重建均通過。手機端傳輸方式維持不變，整合後的日出日落顯示尚待實機確認。詳見 [版本紀錄](CHANGELOG.md) 及 [開發技術紀錄](docs/DEVELOPMENT.md)。

## 已知限制與實測紀錄

- 已實測成功：手錶接受安裝指令、原生藍牙檔案傳輸、手錶回報安裝成功，並實際顯示粉紅及冰藍錶盤。
- 高速模式傳輸約 248 KB 錶盤，使用者觀察的安裝時間約十幾秒；不同環境可能有差異。
- 海拔來自氣壓推算，可能與原廠海拔氣壓計顯示不同；並非保證精準海拔。
- 1.6 的日出日落改讀手機天氣同步資料；若手錶韌體未提供相容欄位，將顯示 --:--，不使用固定位置替代。
- 傳送完成卻被手錶拒絕時，請確認錶盤儲存空間、套件相容性及安裝條件。不要反覆強制安裝，也不要修改現有配對或韌體。

## 權利與使用

本專案先作個人開發與測試用途保存；未另行決定開源授權。第三方的名稱、商標與 SDK 屬各權利人。請勿散布無權分享的 RPK、工具或素材。
