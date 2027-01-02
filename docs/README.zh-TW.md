# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | **繁體中文** | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | [Español](README.es.md)

專為雙卡裝置打造的應用程式，可分別管理行動數據、通話與簡訊的預設 SIM 卡，並透過比較訊號與行動網路連線品質自動切換行動數據 SIM 卡。

## 開機後自動啟動

**設定**中的**開機後自動啟動**預設為開啟；若您先前已手動關閉，則會維持關閉狀態。裝置重新啟動後，僅會在背景恢復您已啟用的監控與 Wi-Fi 還原功能，不會變更各項功能開關、權限或鎖定畫面限制。即使關閉自動啟動，只要開啟應用程式即可恢復這些功能。

## 主要功能

- 支援手動切換，以及在連線品質下降時自動切換。
- 連線至 Wi-Fi 時，可分別指定行動數據、通話與簡訊要還原的預設 SIM 卡。
- 顯示各張 SIM 卡的訊號、基地台細胞與連線品質資訊（支援 Android 16 與 One UI 7/8/9 環境下的 `SignalStrength` 備援讀取）。
- 支援月租方案、自訂計費週期、多筆流量加購包與手動輸入剩餘流量的數據方案管理。
- 通話期間抑制切換；內建連續判定、冷卻時間、遲滯門檻、防乒乓反覆切換、依候選門號退避以及手動切換後暫時鎖定等防護機制。
- 在進行暫時切換前會先驗證連線品質，避免僅因訊號格數下降而觸發不必要的切換。若系統網路驗證結果更新較慢，會直接透過不會卡死的有界探測測試實際連線狀態。
- 測速時只要取得足夠資料，便會優先採用排除初始連線等待時間後的穩定傳輸區段速率。
- **省電模式（類似 5G 自動的智慧 4G 控制）**：透過 Shizuku / Sui 僅使用 Android 的 `ALLOWED_NETWORK_TYPES_REASON_POWER`，在不覆蓋使用者偏好的網路類型（`REASON_USER`）下，於連線 Wi-Fi、螢幕關閉（15 秒寬限）、高速移動（基地台切換頻率偵測與 3 分鐘維持）與低電量（≤20%，≥25% 或充電時解除）時自動限制與還原 5G NR，支援目標 SIM 選擇、通話中保護與可靠自動還原。
- 省電與流量最佳化：螢幕關閉時暫停監控；關閉自動切換（僅啟用 Wi-Fi 還原）時減少不必要的背景喚醒；在省電模式與高速移動期間自動調降定期測速、候選 SIM 檢查與無線電掃描頻率；穩定連線 Wi-Fi 時降頻為每 5 分鐘一次並抑制行動網路數據機事件觸發；裝置重新啟動或應用程式更新後自動恢復運作。
- 檢視並匯出儲存在裝置本機的診斷紀錄。
- **首頁**、**無線電**、**設定**三個畫面皆採用 Jetpack Compose 與 Material 3 打造。**設定**中的 **Material You**（預設開啟）可透過 Dynamic Color 依桌布套用主題配色；關閉後即恢復預設藍色主題。
- 前往**設定** → **授權條款**即可在單一全螢幕清單中檢視 SIM Pilot 本體與開源函式庫，支援依名稱、授權條款或 ID 搜尋，點進詳細頁面即可閱讀完整條文或複製到剪貼簿。
- **完整支援 10 種語言**：提供日文、英文、韓文、簡體中文、繁體中文、俄文、葡萄牙文（巴西）、印尼文、土耳其文與西班牙文介面，並支援 Android 13 以上的個別應用程式語言設定（`locales_config.xml`）。

## 支援環境與初始設定

需要執行 Android 12（API 31）以上版本、支援 `arm64-v8a` 的雙卡雙待（DSDV）裝置，以及 Shizuku 或 Shizuku Plus。已相容於 Android 16 與 One UI 7/8/9 環境，且只會啟用在裝置上偵測到相容切換方式的功能。

穩定版 `v1.12.2` 的目標 SDK 為 API 37。正式版 APK 採用 R8 程式碼壓縮並移除未使用的資源，同時僅保留支援的 10 種語系（`en` / `ja` / `ko` / `zh-CN` / `zh-TW` / `ru` / `pt-BR` / `id` / `tr` / `es`）以縮減檔案大小。

1. 從 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest) 安裝正式版 APK。
2. 啟動 Shizuku 並授權 SIM Pilot 存取權限。
3. 授予電話與位置權限，並視需要將本應用程式排除於電池最佳化之外。
4. 在**設定**中確認品質判定條件、Wi-Fi 連線時的運作方式與數據方案設定。
5. 開啟**自動切換行動數據 SIM 卡**。

## 數據用量與限制

品質測量會消耗行動網路流量。連線至 Wi-Fi 期間會停止自動容錯移轉與行動網路觸發，螢幕關閉期間也會暫停監控與網路測量。切換或比較過程中連線可能會短暫中斷。雖然通話期間會抑制切換，但無法保證所有通訊應用程式都不受任何中斷。

系統的剩餘流量統計可能會有延遲。帳單與確切剩餘用量請以電信業者資訊為準，必要時請使用手動剩餘流量功能。即使已開啟自動還原，在 Shizuku 啟動前仍會暫緩執行切換。

## 隱私與停用方式

診斷紀錄僅儲存在裝置本機，不會記錄電話號碼、ICCID 或 IMEI。但內容包含門號名稱、訊號數值、細胞識別資訊、數據用量與切換紀錄，分享前請務必先檢視內容。連線檢測使用 Android 連線檢查端點，測速則使用 Cloudflare Speed Test。

若要停止自動切換，請關閉對應開關；必要時請手動將行動數據、通話與簡訊的預設 SIM 卡改回原本設定。

## 開發者指南與授權條款

建置步驟、內部架構與驗證方式請參閱[開發者指南（日文）](development.md)，使用工具版本請參閱[建置環境](build-environment.md)。回報問題請前往 [Issues](https://github.com/OneUI-Mods/sim-pilot/issues)，並附上裝置型號、作業系統與目標應用程式版本及重現步驟。

如 [LICENSE](../LICENSE) 所述，SIM Pilot 本體為 **All rights reserved**（保留所有權利）。公開程式碼庫並不代表授權重新散布。第三方元件請參閱 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。

[OneUI Mods 應用程式目錄](https://github.com/OneUI-Mods)

## 支持開發

如果這個專案對你有幫助，歡迎透過 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的開發工作。

[![支持開發](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
