# CLAUDE.md：BW-Weather-Debug-TW

公開 repo，程式 GPL-3.0 (12-10 使用者選，`LICENSE`)。台灣天氣 App「BW Weather」，Android 4.1 (API 16) 以上。

- **程式的正本在私人 repo `AndyLeeAs/Android-4.1-EVO` 的 `weather/` 模組**，這裡是它的單獨版。要改天氣功能，先在 EVO 改，再把 `weather/` 同步過來；這裡只放和單獨出 App 有關的東西。
- 和 EVO `weather/` 刻意不同的地方 (同步時保留)：
  - `Net.UA` 指向這個公開 repo。
  - `tools/TlsTest.java` 拿掉了 EVO 桌面複本 (`TlsApp`) 的測試；`tools/tls-test.sh` 只測 `weather/`。
- `app/` 是外殼：applicationId `io.github.andyleeas.bwweather`、名稱 `BW Weather` (`app/src/main/res/values/strings.xml` 蓋掉模組的 `wx_app_name`)。
- **簽章金鑰不能進 repo** (公開)：CI 從 Secrets 解出 `BW_KEYSTORE_B64` (base64 的 .jks)、`BW_KEYSTORE_PASSWORD`；沒有就用 runner 的 debug 金鑰並出警告。
- 語言 (12-10)：天氣模組的 `L` 依套件判斷，這裡 (不是 `io.github.andyleeas.evo`) 預設繁體中文、狀態列導覽列預設不藏。README 提到的介面文字用中文介面的字。
- 發布：先寫 `release-notes/v<版本>.md` (給使用者看的更新說明)，再由使用者 push `v*` 標籤，**或在 Actions › Build APK › Run workflow 的 release 填 `v0.2`** (12-10 加的，手機上也能按；CI 檢查版本格式、和 versionName 一致，打標籤並發 Release) (這個工作環境不能直接推標籤，但可以 `gh workflow run build.yml -f release=v0.3` 觸發同一個流程，12-12 v0.3 就是這樣發的；發完用 REST API 下載 APK 比對簽章和上一版一樣)，CI 建好 APK 並發到 Releases，標題「BW Weather <版本>」。改版時記得加 `app/build.gradle` 的 `versionCode`。
- README 是寫給使用者的，不要放開發討論；開發相關寫在這裡。
- 規則同 EVO：純 Java、零依賴、API 16 以後的方法要加 `SDK_INT` 守衛 (CI 的 Lint NewApi 會擋)、介面英文、程式註解與 commit 用繁體中文。commit 直接推 `main`，等 Actions 成功才回報。
- 介面選樣 (12-05)：claude.ai artifact「BW Weather 7 days 選樣」slug `b9758ad1-07b4-4e62-a629-f4fb8d93cb4d`，本機檔 `/home/claude/bw-options/index.html`。7 days 標題列擠、描述「…」截斷、同類問題清單，等使用者挑選後先改這裡，再同步到 EVO `weather/`。
