# WatchPush 開發約定
- 先閱讀 README.md、CHANGELOG.md 與 docs/DEVELOPMENT.md。
- 僅 iQOO WATCH B3F / DPD2306E_A_1.66.2 已實測。不要宣稱其他型號已支援。
- 保存正常既有配對；不得跳過驗證、修改已簽章 RPK、寫入手錶韌體或把失敗當成功。
- 修改核心傳輸前先跑 python run_tests.py；改錶盤資料邏輯後跑 node watchfaces/test-metrics.js。區分模擬與實機。
- 不提交私鑰、密碼、裝置身分資訊、第三方 APK、完整 SDK、個人日誌或抓包；release APK 上 GitHub Release，不提交到源碼。
- 修改版號：Android manifest、UI 版本文字、build.py；錶盤 package ID、版本號與簽章保持可覆蓋更新的相容規則。
