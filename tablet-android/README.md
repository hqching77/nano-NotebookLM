# Sagent Tablet Overlay (Android)

System-wide floating **Ask AI** button for Android tablets that connects to your PC-hosted `sagent` (`POST /api/vision-ask`).

## Flow
1. Tap the floating **Ask AI** pill over any app (PDF reader, GoodNotes, browser, etc.).
2. Drag a rectangle over the region you want to ask about.
3. Lift your finger — it automatically crops, sends the screenshot to your PC's `sagent`, and pops up a scrollable answer card right on top of your app.

## 1. Start `sagent` on your PC (LAN mode)
Run from the repo root:
```powershell
.\start-lan.ps1
```
It will print your PC's LAN URL (e.g. `http://192.168.1.100:8000`). Make sure your tablet and PC are on the same Wi-Fi (or Tailscale), and allow TCP port `8000` in Windows Firewall if prompted.

## 2. Build & Install the APK
- **Option A (No Android Studio needed — GitHub Actions):** Push this repo to GitHub, open **Actions -> Build Android Tablet APK -> Run workflow**, download `sagent-tablet-debug-apk`, and install `app-debug.apk` on your tablet.
- **Option B (Android Studio):** Open `tablet-android/` in Android Studio and click **Run** (or **Build -> Build APK(s)**).

## 3. First-time Setup on Tablet
1. Open **Sagent Ask AI**.
2. Enter your PC URL (e.g. `http://192.168.1.100:8000`) and tap **1. Test Connection to PC**.
3. Tap **2. Start Floating 'Ask AI' Button**, grant **Display over other apps** and **Screen capture**, and switch to your PDF/notes app!
