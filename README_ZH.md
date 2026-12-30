# IVI 手機端同步小幫手（Android Phone）

此專案專供 **安裝在手機上**，透過手機熱點 / 區網直接連線車機內建 WebSocket 伺服器（Port `8765`，**免雲端伺服器**），用來即時同步：
- **神盾測速照相**（`com.aegislab.speedcam`）測速通知 + 手機 GPS 車速
- **YT Music Advanced**（`app.rvx.android.apps.youtube.music`）曲目、播放狀態與雙向控制

## 打包與使用步驟
1. 將此資料夾上傳至 GitHub Repository（確認包含 `.github/workflows/build-apk.yml`）。
2. 到 **Actions** 下載 **IVI-Phone-Companion-APK** 並解壓縮出 `.apk`。
3. 手機開啟個人熱點，讓 **IVI-SYSTEM** 車機連上該熱點。
4. 在手機 App 點擊 **「1. 授權讀取神盾與 YT Music 通知」**。
5. 將車機主桌面顯示的位址（例如 `ws://192.168.43.12:8765/ws`）填入 App 欄位，按下 **「2. 立即連線車機」**（斷線會每 3 秒自動重連）。
6. 按下 **「3. 開啟 GPS 車速推播」**，即可測試或上路即時顯示車速與測速警示（也可點擊 **「測試推送神盾測速警示」** 立即試聽車機語音）。
