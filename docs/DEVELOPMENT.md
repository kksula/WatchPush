# 開發技術紀錄

## 架構
- App：app/src/main/java/tw/watchpush/local/MainActivity.java（介面、選擇已配對裝置、匯入、安裝狀態）
- InstallLink.java（正常 Bluetooth Classic RFCOMM/SPP、安全 socket 與收發生命週期）
- NativeRpkInstallSession.java（正式檔案傳輸、窗口 ACK、完整驗證、安裝回覆）
- DesignPackager.java（WFP2 原始封裝重建與完整性檢查）
- RpkInspector.java、WatchPushProtocolCore.java（本地檢查及共用協定）
- RpkInstallSession.java 的 readFrame / Listener 仍被現行路徑使用；LocalLanEndpoint、NetworkStateNotice 是未採用的舊下載路徑程式，不是正式流程。
- watchfaces/projects（四款使用者原始錶盤專案）
- tools/make_project.py（完整已簽章 RPK 轉 WFP2）
- tests（40 項 JVM 模擬）與 watchfaces/test-metrics.js（四款資料邏輯）

## 排查與已知限制
SPP 連線後仍需檔案傳輸、CRC／位移檢查、安裝成功回覆。早期下載方式在實機 0% 停滯，改走原生檔案通道後成功。中間 ACK 應依位移確認，最終回覆用 CRC32 高 16 位核對，不能將中間 CRC 當作完整檔案 CRC32。異常、拒絕、額外驗證要求應停止；不要跳過驗證或取消既有配對。正式路徑最多 16 封包一批，也可逐包確認。

舊 WFP1 重新解壓再壓縮破壞原始可驗證封裝；WFP2 保存原始 local records、外層 RPK signature block、central directory、EOCD 和 SHA-256，保留內層 CERT。它不生成新簽章，也不是完整的原廠信任鏈驗證器。未知手錶、套件大小限制、ZIP64 或其他 RPK 類型都沒有全面測試。安裝拒絕 code 1 的唯一原因未得到證實；不要自動刪除使用者錶盤。

海拔使用 BlueOS sensor.subscribeBarometer，可接受標準 Pa 與兼容 hPa/kPa，優先採用手機天氣同步的海平面氣壓 P0 計算。手錶原廠海拔計日誌證實其從天氣取得 P0；vivo 健康的天氣同步資料模型亦將海平面氣壓放入 weather pressure 欄位。1.7 透過既有可讀天氣快取檢查 P0／seaPressure／pressure 欄位及明確的天氣 P0 快取候選，只接受合理的 Pa、hPa 或 kPa；若無有效參考值則使用 101325 Pa 並以 * 標記未校正估算。快取實際欄位與原廠演算法細節尚未實機確認，不能保證一致。日出日落改讀手機同步的天氣快取（weather.WEATHER_INFO_G），僅顯示當地當日的有效 Unix 時間戳；原廠 widget 日誌證實存在日出日落時間戳，但自製錶盤實際快取欄位尚待實機驗證。步數優先使用官方日統計，快取僅備援。AOD／熄屏停止感測器訂閱。

1.8 觀察到原廠天氣程式送出 event.altbar.GETP0，新增唯讀公共事件訂閱；不發送該事件、不修改原廠氣壓值。事件訂閱與回呼、UI onclick、私有 storage.getSync/set 採用 BlueOS 文件所列 API。事件實際 payload 格式與可接收性未知，僅接受明確欄位或專用事件的合理壓力數值。手動校正以最新感測壓力與使用者輸入海拔反推 P0，24 小時失效，新的天氣事件可取代。各款本地資料隔離；若韌體不支援觸控或事件傳遞，仍顯示原有估算，不宣稱實機已驗。

### 1.8 實機回饋
- 未校正海拔顯示尾端 `*`，確定氣壓感測值有更新，但本次測試尚未取得有效的自動校正參考值。
- 點擊海拔欄位成功開啟手動校正介面，輸入原廠海拔計參考值後，錶盤成功顯示 `mC`；單次比較與原廠相差約 2 公尺。這不是絕對海拔精度保證，也未驗證長時間追蹤、跨重啟保存或全部配色逐一實測。
- 不記錄測試地點、座標或實際海拔讀值；後續維持自動 P0 校正為研究項目。
