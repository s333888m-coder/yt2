package com.ytprolite.app.adblock

import android.net.Uri
import android.webkit.WebResourceResponse
import com.ytprolite.app.data.AdBlockConfig
import com.ytprolite.app.data.VirtualDeviceProfile
import java.io.ByteArrayInputStream

object AdBlockEngine {

    private val BLOCKED_HOSTS = setOf(
        "googleads.g.doubleclick.net",
        "ad.doubleclick.net",
        "static.doubleclick.net",
        "pubads.g.doubleclick.net",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "www.googleadservices.com",
        "adservice.google.com",
        "adservice.google.co.in",
        "partner.googleadservices.com",
        "s0.2mdn.net",
        "fundingchoicesmessages.google.com"
    )

    private val BLOCKED_PATH_MARKERS = listOf(
        "/pagead/",
        "/ptracking",
        "/api/stats/ads",
        "/api/stats/atr",
        "/get_midroll_info",
        "ad_break",
        "adformat=",
        "adunit=",
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com"
    )

    fun shouldBlockUrl(url: String, cfg: AdBlockConfig): Boolean {
        if (!cfg.method1Network) return false
        val lower = url.lowercase()
        // Never block comment creation or Innertube browse/comment endpoints
        if (lower.contains("comment/create_comment") || lower.contains("comment/perform_comment_action")) {
            return false
        }
        val host = runCatching { Uri.parse(lower).host.orEmpty() }.getOrDefault("")
        if (BLOCKED_HOSTS.any { host == it || host.endsWith(".$it") }) return true
        return BLOCKED_PATH_MARKERS.any { lower.contains(it) }
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            200,
            "OK",
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    fun buildInjectionScript(
        cfg: AdBlockConfig,
        profileName: String,
        device: VirtualDeviceProfile,
        preferredQuality: String
    ): String {
        val safeProfile = profileName.replace("\\", "\\\\").replace("'", "\\'")
        val safeQuality = preferredQuality.replace("'", "")
        val sb = StringBuilder()

        sb.append("(function() {\n")
        sb.append("  const PROFILE_NAME = '$safeProfile';\n")
        sb.append("  const PREFERRED_QUALITY = '$safeQuality';\n")
        sb.append("  window.__ytProProfile = PROFILE_NAME;\n")

        // 0. Per-Profile Distinct Device Metadata & Clean Dark Premium Polish
        sb.append("""
            if (!window.__ytProDeviceSpoofed) {
              window.__ytProDeviceSpoofed = true;
              try {
                Object.defineProperty(navigator, 'hardwareConcurrency', { get: () => ${device.hardwareConcurrency}, configurable: true });
                Object.defineProperty(navigator, 'deviceMemory', { get: () => ${device.deviceMemory}, configurable: true });
                Object.defineProperty(navigator, 'platform', { get: () => '${device.platform}', configurable: true });
              } catch (e) {}
            }
        """.trimIndent())
        sb.append("\n")

        // Method 2: CSS Cosmetic Hider + Premium Dark Theme Refinements
        if (cfg.method2Css) {
            sb.append("""
                if (!document.getElementById('ytpro-premium-css')) {
                  const style = document.createElement('style');
                  style.id = 'ytpro-premium-css';
                  style.textContent = `
                    ytm-promoted-sparkles-web-renderer,
                    ytm-promoted-video-renderer,
                    ytm-companion-ad-renderer,
                    ytm-statement-banner-renderer,
                    ytm-ad-slot-renderer,
                    ad-slot-renderer,
                    .ad-container,
                    .video-ads,
                    .ytp-ad-module,
                    .ytp-ad-overlay-container,
                    .ytp-ad-text-overlay,
                    .ytm-mealbar-promo-renderer,
                    ytm-reel-shelf-renderer[is-ad],
                    [layout*="display-ad"],
                    #player-ads,
                    #masthead-ad,
                    ytm-pivot-bar-renderer {
                      display: none !important;
                      visibility: hidden !important;
                      height: 0 !important;
                      max-height: 0 !important;
                    }
                    #ytpro-dl-action-btn {
                      display: inline-flex;
                      align-items: center;
                      gap: 6px;
                      background: #272727;
                      color: #f1f1f1;
                      border: 1px solid #3ea6ff;
                      border-radius: 18px;
                      padding: 7px 13px;
                      font-size: 13px;
                      font-weight: 600;
                      margin-left: 8px;
                      cursor: pointer;
                      white-space: nowrap;
                      flex-shrink: 0;
                    }
                    #ytpro-dl-action-btn:active {
                      background: #3ea6ff;
                      color: #0f0f0f;
                    }
                    .ytpro-verify-badge {
                      display: inline-flex;
                      align-items: center;
                      gap: 4px;
                      margin-left: 8px;
                      padding: 2px 8px;
                      border-radius: 12px;
                      font-size: 11px;
                      font-weight: 700;
                      vertical-align: middle;
                    }
                    .ytpro-verify-public {
                      background: #143d1d;
                      color: #4ade80;
                      border: 1px solid #2ba640;
                    }
                    .ytpro-verify-held {
                      background: #422b06;
                      color: #fbbf24;
                      border: 1px solid #f59e0b;
                    }
                  `;
                  (document.head || document.documentElement).appendChild(style);
                }
            """.trimIndent())
            sb.append("\n")
        }

        // Method 4: Safe Player JSON / Fetch Ad-Slot Stripper (Never touches comment endpoints!)
        if (cfg.method4JsonPatch) {
            sb.append("""
                if (!window.__ytProFetchPatched) {
                  window.__ytProFetchPatched = true;
                  const stripAds = (obj) => {
                    if (!obj || typeof obj !== 'object') return obj;
                    if (obj.adPlacements) obj.adPlacements = [];
                    if (obj.playerAds) obj.playerAds = [];
                    if (obj.adSlots) obj.adSlots = [];
                    if (obj.adBreakHeartbeatParams) delete obj.adBreakHeartbeatParams;
                    return obj;
                  };
                  try {
                    if (window.ytInitialPlayerResponse) {
                      stripAds(window.ytInitialPlayerResponse);
                    }
                  } catch (e) {}
                  const origFetch = window.fetch;
                  window.fetch = async function(...args) {
                    const url = (typeof args[0] === 'string') ? args[0] : (args[0] && args[0].url) || '';
                    if (url.includes('comment/create_comment') || url.includes('comment/perform_comment_action')) {
                      return origFetch.apply(this, args);
                    }
                    if (url.includes('/pagead/') || url.includes('/api/stats/ads') || url.includes('doubleclick')) {
                      if (window.YTProBridge) window.YTProBridge.onAdBlocked('Method4-Fetch');
                      return new Response('{}', { status: 200, headers: { 'Content-Type': 'application/json' } });
                    }
                    const resp = await origFetch.apply(this, args);
                    if (url.includes('/youtubei/v1/player')) {
                      try {
                        const clone = resp.clone();
                        const data = await clone.json();
                        stripAds(data);
                        window.__ytProLatestPlayerData = data;
                        return new Response(JSON.stringify(data), {
                          status: resp.status,
                          statusText: resp.statusText,
                          headers: resp.headers
                        });
                      } catch (e) {
                        return resp;
                      }
                    }
                    return resp;
                  };
                }
            """.trimIndent())
            sb.append("\n")
        }

        // Method 3: Video Ad Auto-Skip & Fast-Forward
        if (cfg.method3AutoSkip) {
            sb.append("""
                if (!window.__ytProSkipLoop) {
                  window.__ytProSkipLoop = setInterval(() => {
                    try {
                      const player = document.querySelector('.html5-video-player');
                      const video = document.querySelector('video');
                      const isAd = (player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting')))
                                   || document.querySelector('.ytp-ad-player-overlay, .ytp-ad-preview-container, .ytp-ad-skip-button-modern');
                      if (isAd && video) {
                        video.muted = true;
                        if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.1) {
                          video.currentTime = video.duration;
                        }
                        video.playbackRate = 16;
                        const skipBtn = document.querySelector(
                          '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, button[id*="skip"]'
                        );
                        if (skipBtn) skipBtn.click();
                        if (window.YTProBridge) window.YTProBridge.onAdBlocked('Method3-Skip');
                      } else if (video && video.playbackRate > 4) {
                        video.playbackRate = 1;
                      }
                    } catch (e) {}
                  }, 250);
                }
            """.trimIndent())
            sb.append("\n")
        }

        // Method 5: Popup & Anti-Adblock Killer
        if (cfg.method5PopupKiller) {
            sb.append("""
                if (!window.__ytProPopupObserver) {
                  window.__ytProPopupObserver = new MutationObserver(() => {
                    try {
                      document.querySelectorAll(
                        'ytm-mealbar-promo-renderer, .ytp-ad-overlay-close-button, tp-yt-paper-dialog'
                      ).forEach(el => {
                        const txt = (el.innerText || '').toLowerCase();
                        if (txt.includes('ad blocker') || txt.includes('youtube premium') || el.classList.contains('ytp-ad-overlay-close-button')) {
                          el.remove();
                          if (window.YTProBridge) window.YTProBridge.onAdBlocked('Method5-Popup');
                        }
                      });
                    } catch (e) {}
                  });
                  if (document.body) {
                    window.__ytProPopupObserver.observe(document.body, { childList: true, subtree: true });
                  }
                }
            """.trimIndent())
            sb.append("\n")
        }

        // Background Audio Playback + Video Playback State Reporter
        if (cfg.backgroundPlay) {
            sb.append("""
                if (!window.__ytProBgPlay) {
                  window.__ytProBgPlay = true;
                  try {
                    Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
                    Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
                    document.addEventListener('visibilitychange', e => e.stopImmediatePropagation(), true);
                  } catch (e) {}
                  setInterval(() => {
                    try {
                      const v = document.querySelector('video');
                      if (v && window.YTProBridge) {
                        const playing = !v.paused && !v.ended && v.readyState > 2;
                        const title = (document.title || 'YouTube Video').replace(' - YouTube', '');
                        if (window.__ytProLastPlaying !== playing) {
                          window.__ytProLastPlaying = playing;
                          window.YTProBridge.onVideoPlaybackState(playing, title);
                        }
                      }
                    } catch (e) {}
                  }, 2000);
                }
            """.trimIndent())
            sb.append("\n")
        }

        // In-Page Local MP4 Download Button Injector (right next to Like / Dislike / Share!)
        sb.append("""
            window.__ytProTriggerDownload = function() {
              try {
                const urlParams = new URLSearchParams(window.location.search);
                const vidId = urlParams.get('v') || (window.location.pathname.includes('/shorts/') ? window.location.pathname.split('/shorts/')[1].split('/')[0] : '');
                const title = (document.querySelector('h2.slim-video-information-title, .slim-video-metadata-header h2')?.innerText || document.title || 'YouTube_Video').replace(' - YouTube', '').trim();
                let streamUrl = '';
                const pData = window.__ytProLatestPlayerData || window.ytInitialPlayerResponse;
                if (pData && pData.streamingData) {
                  const fmts = pData.streamingData.formats || [];
                  const adaptive = pData.streamingData.adaptiveFormats || [];
                  const targetH = PREFERRED_QUALITY === '1080p' ? 1080 : (PREFERRED_QUALITY === '720p' ? 720 : 360);
                  if (PREFERRED_QUALITY === 'audio') {
                    const aud = adaptive.find(f => f.url && (f.mimeType || '').includes('audio/mp4')) || fmts.find(f => f.url);
                    if (aud) streamUrl = aud.url;
                  } else {
                    const exact = fmts.find(f => f.url && f.height && f.height >= targetH)
                               || fmts.slice().reverse().find(f => f.url)
                               || adaptive.find(f => f.url && (f.mimeType || '').includes('video/mp4'));
                    if (exact) streamUrl = exact.url;
                  }
                }
                if (window.YTProBridge) {
                  window.YTProBridge.onRequestVideoDownload(vidId || '', title, streamUrl || '');
                }
              } catch (e) {
                if (window.YTProBridge) window.YTProBridge.onQuickReplyStatus(false, 'Download init error: ' + e.message);
              }
            };

            if (!window.__ytProActionBarObserver) {
              window.__ytProActionBarObserver = setInterval(() => {
                try {
                  if (!window.location.href.includes('/watch') && !window.location.href.includes('/shorts/')) return;
                  if (document.getElementById('ytpro-dl-action-btn')) return;
                  const actionBar = document.querySelector(
                    '.slim-video-action-bar-actions, ytm-slim-video-action-bar-renderer .slim-video-action-bar-actions, .slim-scrollable-action-bar'
                  );
                  if (actionBar) {
                    const btn = document.createElement('button');
                    btn.id = 'ytpro-dl-action-btn';
                    btn.type = 'button';
                    btn.innerHTML = '⬇ Save MP4 (' + PREFERRED_QUALITY + ')';
                    btn.onclick = (ev) => {
                      ev.preventDefault();
                      ev.stopPropagation();
                      window.__ytProTriggerDownload();
                    };
                    actionBar.appendChild(btn);
                  }
                } catch (e) {}
              }, 1500);
            }
        """.trimIndent())
        sb.append("\n")

        // Live Blue-Dot, Live Stream, & Comment Reply Scanner
        sb.append("""
            if (!window.__ytProEventScanner) {
              window.__ytProEventScanner = true;
              window.__ytProSeenEvents = window.__ytProSeenEvents || new Set();
              setInterval(() => {
                try {
                  if (!window.YTProBridge) return;
                  document.querySelectorAll('ytm-channel-list-sub-menu-avatar-renderer, .channel-list-sub-menu-avatar').forEach(node => {
                    const nameEl = node.querySelector('.channel-title, span, a');
                    const chName = (nameEl && (nameEl.getAttribute('aria-label') || nameEl.innerText || '')).trim();
                    if (!chName) return;
                    const hasBlueDot = node.querySelector('.new-content-dot, [class*="unread"], [class*="blue-dot"], .yt-spec-avatar-shape--live-ring') !== null
                                       || (node.innerHTML || '').includes('new-content');
                    const isLive = (node.innerHTML || '').toLowerCase().includes('live');
                    if (isLive) {
                      const key = 'live:' + PROFILE_NAME + ':' + chName;
                      if (!window.__ytProSeenEvents.has(key)) {
                        window.__ytProSeenEvents.add(key);
                        window.YTProBridge.onChannelLive(chName, PROFILE_NAME);
                      }
                    } else if (hasBlueDot) {
                      const key = 'dot:' + PROFILE_NAME + ':' + chName;
                      if (!window.__ytProSeenEvents.has(key)) {
                        window.__ytProSeenEvents.add(key);
                        window.YTProBridge.onChannelBlueDot(chName, PROFILE_NAME);
                      }
                    }
                  });
                  document.querySelectorAll('ytm-notification-renderer, .notification-renderer').forEach(item => {
                    const txt = (item.innerText || '').trim();
                    if (!txt) return;
                    const lower = txt.toLowerCase();
                    if (lower.includes('replied') || lower.includes('reply') || lower.includes('जवाब')) {
                      const key = 'reply:' + PROFILE_NAME + ':' + txt.slice(0, 60);
                      if (!window.__ytProSeenEvents.has(key)) {
                        window.__ytProSeenEvents.add(key);
                        const channelGuess = txt.split(' ')[0] || 'Channel';
                        window.YTProBridge.onCommentReply(channelGuess, PROFILE_NAME, txt.slice(0, 140));
                      }
                    }
                  });
                } catch (e) {}
              }, 6000);
            }
        """.trimIndent())

        sb.append("\n})();")
        return sb.toString()
    }

    /**
     * Humanized Typing Comment / Reply Engine:
     * - Simulates realistic human keystroke timing rather than instant bot paste
     * - Automatically switches sort to "Newest" after posting
     * - Reports posted comment back to Android for real-time public visibility verification
     */
    fun buildHumanizedCommentScript(
        replyText: String,
        profileName: String,
        humanized: Boolean
    ): String {
        val escaped = replyText
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
        val safeProfile = profileName.replace("\\", "\\\\").replace("'", "\\'")
        val delayMs = if (humanized) 45 else 5

        return """
            (function() {
              try {
                const TEXT = '$escaped';
                const PROFILE = '$safeProfile';
                const CHAR_DELAY = $delayMs;
                const urlParams = new URLSearchParams(window.location.search);
                const videoId = urlParams.get('v') || '';

                let input = document.querySelector('textarea.comment-simplebox-text, textarea[placeholder], div[contenteditable="true"]');
                if (!input) {
                  const trigger = document.querySelector(
                    'button[aria-label*="Reply"], button[aria-label*="reply"], .comment-simplebox-placeholder, ytm-comment-simplebox-renderer, ytm-comments-entry-point-header-renderer'
                  );
                  if (trigger) {
                    trigger.scrollIntoView({ behavior: 'smooth', block: 'center' });
                    trigger.click();
                  }
                }

                setTimeout(() => {
                  const box = document.querySelector('textarea.comment-simplebox-text, textarea[placeholder], div[contenteditable="true"]');
                  if (!box) {
                    if (window.YTProBridge) window.YTProBridge.onQuickReplyStatus(false, 'Pehle video ka Comment section open karein');
                    return;
                  }
                  box.focus();
                  let idx = 0;
                  let current = '';

                  function typeNext() {
                    if (idx < TEXT.length) {
                      current += TEXT[idx];
                      idx++;
                      if (box.tagName === 'TEXTAREA' || box.tagName === 'INPUT') {
                        const setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')?.set;
                        if (setter) setter.call(box, current); else box.value = current;
                      } else {
                        box.innerText = current;
                      }
                      box.dispatchEvent(new Event('input', { bubbles: true }));
                      setTimeout(typeNext, CHAR_DELAY + Math.floor(Math.random() * 35));
                    } else {
                      box.dispatchEvent(new Event('change', { bubbles: true }));
                      setTimeout(() => {
                        const sendBtn = document.querySelector(
                          'button[aria-label*="Comment"], button[aria-label*="Reply"], button[aria-label*="Send"], .comment-simplebox-submit button'
                        );
                        if (sendBtn && !sendBtn.disabled) {
                          sendBtn.click();
                          if (window.YTProBridge) {
                            window.YTProBridge.onQuickReplyStatus(true, 'Comment bheja gaya! Public visibility verify ho rahi hai...');
                            if (videoId) {
                              window.YTProBridge.onCommentPostedForVerification(videoId, TEXT, PROFILE);
                            }
                          }
                          // Try switching comments filter to "Newest" so user sees their comment
                          setTimeout(() => {
                            const newestChip = Array.from(document.querySelectorAll('yt-chip-cloud-chip-renderer, button, span'))
                              .find(el => (el.innerText || '').trim().toLowerCase() === 'newest');
                            if (newestChip) newestChip.click();
                          }, 2200);
                        } else {
                          if (window.YTProBridge) window.YTProBridge.onQuickReplyStatus(true, 'Humanized text type ho gaya - Send button tap karein');
                        }
                      }, 450);
                    }
                  }
                  typeNext();
                }, 650);
              } catch (e) {
                if (window.YTProBridge) window.YTProBridge.onQuickReplyStatus(false, 'Comment error: ' + e.message);
              }
            })();
        """.trimIndent()
    }

    /**
     * Injects a real Green Tick ("✓ Public") or Amber ("⏳ Held/Hidden") badge
     * directly beside the user's matching comment in the WebView DOM.
     */
    fun buildCommentBadgeScript(commentSnippet: String, isPublic: Boolean): String {
        val safeSnippet = commentSnippet
            .take(40)
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", " ")
        val badgeClass = if (isPublic) "ytpro-verify-public" else "ytpro-verify-held"
        val badgeLabel = if (isPublic) "✓ Publicly Visible" else "⏳ Held / Private"

        return """
            (function() {
              try {
                const snippet = '$safeSnippet'.toLowerCase().trim();
                if (!snippet) return;
                const comments = document.querySelectorAll('ytm-comment-renderer, .comment-content, .comment-text');
                comments.forEach(node => {
                  const txt = (node.innerText || '').toLowerCase();
                  if (txt.includes(snippet)) {
                    const existing = node.querySelector('.ytpro-verify-badge');
                    if (existing) existing.remove();
                    const badge = document.createElement('span');
                    badge.className = 'ytpro-verify-badge $badgeClass';
                    badge.textContent = '$badgeLabel';
                    const header = node.querySelector('.comment-header, .comment-author, span') || node;
                    header.appendChild(badge);
                  }
                });
              } catch (e) {}
            })();
        """.trimIndent()
    }
}
