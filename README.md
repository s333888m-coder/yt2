# YT Premium Pro (Full-Version Kotlin Android App)

## Full Features Included
1. **YouTube Premium Dark UI**: Full native Material 3 dark header, Premium badge, bottom navigation (Home, Shorts, Subs, Smart Reply, BG Play), and fullscreen support.
2. **Picture-in-Picture (PiP) Mode**: Floating video window button in top bar + automatic PiP when pressing Home during playback.
3. **True Screen-Off Background Audio**: Custom `BackgroundWebView` + `BackgroundAudioService` foreground media service with wake-lock so music keeps playing when the screen turns off.
4. **Action-Bar Local MP4 Downloader**: Injects a `⬇ Save MP4` button directly beside Like/Dislike/Share in the video action bar, saving videos locally to `Downloads/YTProPremium/` in your chosen quality (`1080p`, `720p`, `480p`, or `Audio M4A`).
5. **5 Live Simultaneous Multi-Profiles + Device & Proxy Isolation**:
   - Independent WebView sessions (`P1`–`P5`) with unique virtual Android device profiles (Pixel 8 Pro, Galaxy S24 Ultra, OnePlus 12, Xiaomi 14, Nothing Phone 2).
   - Optional per-profile custom HTTP/SOCKS proxy setting for separate network IPs.
6. **Humanized Comment Engine + Public Visibility Green Tick (`✓`)**:
   - Realistic human keystroke typing simulation, anti-burst cooldown guard, and auto-switch to "Newest" comments.
   - Public (logged-out) verification check 8.5s after posting that stamps a **Green `✓ Publicly Visible`** or **Amber `⏳ Held / Private`** badge directly on your comment and sends a beep notification.
7. **5-Method Toggleable Ad-Blocker & Custom Beep Alerts**:
   - All 5 AdBlock methods toggleable independently.
   - Custom WAV beep sounds for New Video, Live Stream, Comment Replies, Blue-Dot/Online Activity, and Comment Verification.

## GitHub Actions Auto-Build
Push all files (including `.github/workflows/build-apk.yml`) to GitHub. Open **Actions** -> download **YTPro-Premium-APK** from Artifacts!
