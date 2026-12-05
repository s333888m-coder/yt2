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
        sb.append("  window.__ytProQuality = PREFERRED_QUALITY;\n")

        // 0. Per-Profile Distinct Device Metadata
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

        // Method 2: CSS Cosmetic Hider + Native-Look Action-Bar Download Button CSS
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
                      display: inline-flex !important;
                      align-items: center !important;
                      justify-content: center !important;
                      gap: 4px !important;
                      background: #272727 !important;
                      color: #f1f1f1 !important;
                      border: 1px solid #3ea6ff !important;
                      border-radius: 18px !important;
                      height: 32px !important;
                      padding: 0 10px !important;
                      font-size: 12px !important;
                      font-weight: 700 !important;
                      margin: 0 4px !important;
                      cursor: pointer !important;
                      white-space: nowrap !important;
                      flex-shrink: 0 !important;
                      box-sizing: border-box !important;
                      z-index: 20 !important;
                    }
                    #ytpro-dl-action-btn:active {
                      background: #3ea6ff !important;
                      color: #0f0f0f !important;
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

        // Method 4: Safe Player JSON / Fetch Ad-Slot Stripper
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

        // Upgraded Smart Action-Bar Local MP4 Download Button Injector
        // Works on BOTH classic and new 2025/2026 YouTube Mobile Watch UI (right next to Like/Dislike/Share/Gemini)
        sb.append("""
            window.__ytProTriggerDownload = function() {
              try {
                const qual = window.__ytProQuality || PREFERRED_QUALITY;
                const urlParams = new URLSearchParams(window.location.search);
                const vidId = urlParams.get('v') || (window.location.pathname.includes('/shorts/') ? window.location.pathname.split('/shorts/')[1].split('/')[0] : '');
                const title = (document.querySelector('h2.slim-video-information-title, .slim-video-metadata-header h2, h1')?.innerText || document.title || 'YouTube_Video').replace(' - YouTube', '').trim();
                let streamUrl = '';
                const pData = window.__ytProLatestPlayerData || window.ytInitialPlayerResponse;
                if (pData && pData.streamingData) {
                  const fmts = pData.streamingData.formats || [];
                  const adaptive = pData.streamingData.adaptiveFormats || [];
                  const targetH = qual === '1080p' ? 1080 : (qual === '720p' ? 720 : 360);
                  if (qual === 'audio') {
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

            window.__ytProInjectDownloadBtn = function() {
              try {
                const isVideoPage = window.location.href.includes('/watch') || window.location.href.includes('/shorts/');
                const existing = document.getElementById('ytpro-dl-action-btn');
                if (!isVideoPage) {
                  if (existing) existing.remove();
                  return;
                }
                if (existing && document.body.contains(existing) && existing.offsetParent !== null) {
                  return;
                }
                if (existing) existing.remove();

                const makeBtn = () => {
                  const qual = window.__ytProQuality || PREFERRED_QUALITY;
                  const btn = document.createElement('button');
                  btn.id = 'ytpro-dl-action-btn';
                  btn.type = 'button';
                  btn.setAttribute('aria-label', 'Download MP4');
                  btn.innerHTML = '<svg width="15" height="15" viewBox="0 0 24 24" fill="#3ea6ff"><path d="M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z"/></svg><span>' + (qual === 'audio' ? 'M4A' : 'MP4') + '</span>';
                  btn.onclick = (ev) => {
                    ev.preventDefault();
                    ev.stopPropagation();
                    window.__ytProTriggerDownload();
                  };
                  return btn;
                };

                // Strategy 1: Find Share / Dislike / Like button directly in the video metadata action row
                const allBtns = Array.from(document.querySelectorAll('button, [role="button"]')).filter(el => {
                  if (el.id === 'ytpro-dl-action-btn') return false;
                  const r = el.getBoundingClientRect();
                  return r.width > 12 && r.height > 12 && r.top > 90 && r.top < window.innerHeight * 0.9;
                });

                const matchLabel = (el, keywords) => {
                  const txt = ((el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || '') + ' ' + (el.innerText || '')).toLowerCase();
                  return keywords.some(k => txt.includes(k));
                };

                const anchorBtn =
                  allBtns.find(el => matchLabel(el, ['share', 'शेयर'])) ||
                  allBtns.find(el => matchLabel(el, ['dislike', 'नापसंद'])) ||
                  allBtns.find(el => matchLabel(el, ['like this video', 'unlike', 'subscribed', 'subscribe']));

                if (anchorBtn) {
                  let childNode = anchorBtn;
                  let parent = anchorBtn.parentElement;
                  for (let depth = 0; depth < 6 && parent; depth++) {
                    const st = window.getComputedStyle(parent);
                    const isHorizontal = (st.display.includes('flex') || st.display.includes('inline-flex')) && st.flexDirection !== 'column';
                    const siblingButtons = parent.querySelectorAll('button, [role="button"]').length;
                    if (isHorizontal && siblingButtons >= 3) {
                      if (st.overflowX === 'hidden') parent.style.overflowX = 'auto';
                      const btn = makeBtn();
                      if (childNode.nextSibling) {
                        parent.insertBefore(btn, childNode.nextSibling);
                      } else {
                        parent.appendChild(btn);
                      }
                      return;
                    }
                    childNode = parent;
                    parent = parent.parentElement;
                  }
                  if (anchorBtn.parentElement) {
                    anchorBtn.parentElement.appendChild(makeBtn());
                    return;
                  }
                }

                // Strategy 2: Classic YouTube mobile action bar fallback
                const classicBar = document.querySelector(
                  '.slim-video-action-bar-actions, ytm-slim-video-action-bar-renderer .slim-video-action-bar-actions, .slim-scrollable-action-bar, ytm-slim-video-action-bar-renderer'
                );
                if (classicBar) {
                  classicBar.appendChild(makeBtn());
                }
              } catch (e) {}
            };

            if (!window.__ytProActionBarObserver) {
              window.__ytProActionBarObserver = setInterval(window.__ytProInjectDownloadBtn, 900);
            }
            window.__ytProInjectDownloadBtn();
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
