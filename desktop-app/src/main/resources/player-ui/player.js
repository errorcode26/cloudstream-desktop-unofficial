    // Bridge: JS -> Kotlin
    // Use window.send so inline onclick="send(...)" attributes can call it
    window.send = (type, value) => {
        const normalized = (value !== null && typeof value === 'object') ? value : (value === undefined ? '' : String(value));
        const payload = { type, value: normalized };
        const bridge = window.chrome && window.chrome.webview;
        if (bridge) bridge.postMessage(payload);
        else console.log('[JS→Kotlin]', payload);
    };
    const send = window.send; // local alias for script-internal use

    window.onerror = function(msg, url, line, col, error) {
        console.error('[WebView Error]', msg, url, line, col, error);
        try {
            send('clientLog', `[JS Error] ${msg} at ${line}:${col}`);
        } catch (_) {}
    };


    const fmt = (ms) => {
        if (!ms || ms < 0 || isNaN(ms)) return '0:00';
        const s = Math.floor(ms / 1000);
        const h = Math.floor(s / 3600);
        const m = Math.floor((s % 3600) / 60);
        const sec = s % 60;
        const mm = String(m).padStart(h > 0 ? 2 : 1, '0');
        const ss = String(sec).padStart(2, '0');
        return h > 0 ? `${h}:${mm}:${ss}` : `${mm}:${ss}`;
    };

    const escapeHtml = (str) => {
        if (!str) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    };

    const safeImageUrl = (url) => {
        if (!url) return '';
        const trimmed = String(url).trim();
        if (!trimmed) return '';
        try {
            const parsed = new URL(trimmed, window.location.href);
            if (parsed.protocol === 'http:' || parsed.protocol === 'https:' || parsed.protocol === 'data:' || parsed.protocol === 'file:') {
                if (parsed.protocol === 'data:' && !/^data:image\/(png|jpeg|jpg|webp|gif|bmp);base64,/i.test(trimmed)) {
                    return '';
                }
                return escapeHtml(trimmed);
            }
        } catch (_) {}
        return '';
    };

    document.addEventListener('click', (e) => {
        const el = e.target && typeof e.target.closest === 'function'
            ? e.target.closest('[data-cs3-action]')
            : null;
        if (!el) return;
        const action = el.getAttribute('data-cs3-action');
        const value = el.getAttribute('data-cs3-value') || '';
        const closeMode = el.getAttribute('data-cs3-close');
        if (action) {
            // Capture phase runs before panel/context-menu stopPropagation() listeners.
            e.stopPropagation();
            send(action, value);
            if (closeMode === 'panels') closeAllPanels();
            else if (closeMode === 'ctx') closeContextMenu();
        }
    }, true);

    const normalizeAudioName = (name) => {
        if (!name) return '';
        return String(name)
            .replace(/\s*\([^)]*(?:stereo|surround|mono|\d+\.\d+|ch)[^)]*\)/gi, '')
            .replace(/\s*\[[^\]]*\]/g, '')
            .toLowerCase()
            .trim();
    };
    window.normalizeAudioName = normalizeAudioName;

    const isTrackMatchingResolution = (trackName, trackUrl, meta) => {
        if (!meta) return false;
        if (meta.activeLazyVideoTrackUrl && trackUrl) {
            return trackUrl === meta.activeLazyVideoTrackUrl;
        }
        if (!trackName) return false;

        const resParts = meta.resolution ? meta.resolution.split('x') : [];
        const w = resParts[0] ? parseInt(resParts[0].trim(), 10) : 0;
        const h = resParts[1] ? parseInt(resParts[1].trim(), 10) : 0;

        const nameLower = String(trackName).toLowerCase().trim();

        // 1. Direct height matching: e.g. "1080p", "720p", "480p", "2160p"
        if (h > 0) {
            if (nameLower.includes(h + 'p') || nameLower.startsWith(h.toString())) return true;
            // Cinemascope / ultrawide letterbox aspect ratio tolerance:
            // 1080p stream cropped to 2.40:1 (1920x800, 1920x804, 1920x816) matches 1080p track
            if (w === 1920 && nameLower.includes('1080')) return true;
            // 720p ultrawide (1280x534..1280x720) matches 720p track
            if (w === 1280 && nameLower.includes('720')) return true;
            // 4K ultrawide (3840x1600..3840x2160) matches 4k/2160p track
            if (w === 3840 && (nameLower.includes('2160') || nameLower.includes('4k'))) return true;
            // Standard height ranges
            if (h >= 700 && h <= 1080 && nameLower.includes('1080')) return true;
            if (h >= 480 && h < 700 && nameLower.includes('720')) return true;
        }

        // 2. Direct width matching: e.g. "1920", "1280"
        if (w > 0 && (nameLower.includes(w + 'p') || nameLower.startsWith(w.toString()))) {
            return true;
        }

        return false;
    };

    const isTrackHD = (trackName, meta) => {
        const nameLower = String(trackName || '').toLowerCase();
        if (nameLower.includes('1080') || nameLower.includes('720') || nameLower.includes('2160') || nameLower.includes('4k')) {
            return true;
        }
        if (meta && meta.resolution) {
            const resParts = meta.resolution.split('x');
            const w = resParts[0] ? parseInt(resParts[0].trim(), 10) : 0;
            const h = resParts[1] ? parseInt(resParts[1].trim(), 10) : 0;
            if (h >= 720 || w >= 1280) return true;
        }
        return false;
    };

    let lastKnownQualityLabel = 'Auto';
    window._lastKnownQualityLabel = 'Auto';

    const formatStandardQualityLabel = (resStr, fallbackTrackName) => {
        if (resStr && typeof resStr === 'string' && resStr.includes('x')) {
            const parts = resStr.split('x');
            const w = parseInt(parts[0].trim(), 10) || 0;
            const h = parseInt(parts[1].trim(), 10) || 0;
            if (w >= 3800 || h >= 1600) { lastKnownQualityLabel = '4K'; return '4K'; }
            if (w >= 2500 || h >= 1300) { lastKnownQualityLabel = '1440p'; return '1440p'; }
            if (w >= 1900 || (h >= 750 && h <= 1100)) { lastKnownQualityLabel = '1080p'; return '1080p'; }
            if (w >= 1200 || (h >= 500 && h < 750)) { lastKnownQualityLabel = '720p'; return '720p'; }
            if (w >= 800 || (h >= 400 && h < 500)) { lastKnownQualityLabel = '480p'; return '480p'; }
            if (w >= 600 || (h >= 300 && h < 400)) { lastKnownQualityLabel = '360p'; return '360p'; }
            if (h > 0) { lastKnownQualityLabel = `${h}p`; return `${h}p`; }
        } else if (resStr && typeof resStr === 'string' && resStr.trim()) {
            const clean = resStr.trim().toLowerCase();
            if (clean.includes('4k') || clean.includes('2160')) { lastKnownQualityLabel = '4K'; return '4K'; }
            if (clean.includes('1440') || clean.includes('2k')) { lastKnownQualityLabel = '1440p'; return '1440p'; }
            if (clean.includes('1080')) { lastKnownQualityLabel = '1080p'; return '1080p'; }
            if (clean.includes('720')) { lastKnownQualityLabel = '720p'; return '720p'; }
            if (clean.includes('480')) { lastKnownQualityLabel = '480p'; return '480p'; }
            if (clean.includes('360')) { lastKnownQualityLabel = '360p'; return '360p'; }
        }

        if (fallbackTrackName) {
            const nameClean = String(fallbackTrackName).trim();
            const lower = nameClean.toLowerCase();
            if (lower.includes('4k') || lower.includes('2160')) { lastKnownQualityLabel = '4K'; return '4K'; }
            if (lower.includes('1440') || lower.includes('2k')) { lastKnownQualityLabel = '1440p'; return '1440p'; }
            if (lower.includes('1080')) { lastKnownQualityLabel = '1080p'; return '1080p'; }
            if (lower.includes('720')) { lastKnownQualityLabel = '720p'; return '720p'; }
            if (lower.includes('480')) { lastKnownQualityLabel = '480p'; return '480p'; }
            if (lower.includes('360')) { lastKnownQualityLabel = '360p'; return '360p'; }
        }

        // Never expose raw internal MPV track names like "Track 1", "Video 1"
        if (lastKnownQualityLabel && lastKnownQualityLabel !== 'Auto') {
            return lastKnownQualityLabel;
        }
        return 'Auto';
    };
    window.formatStandardQualityLabel = formatStandardQualityLabel;

    // State
    let currentSpeed = 1.0;
    window.currentSpeed = 1.0;
    let isSeeking = false, durationMs = 0, currentPosMs = 0;
    let isMuted = false, currentVolume = 100;
    let isMenuOpen = false;
    let subDelaySec = 0, audioDelaySec = 0;
    let subOverrideVisible = true, subCaptionsFilterOn = false, subBloatFilterOn = true, subUppercaseOn = false;
    let isAudioNormOn = false, isAudioSpatialOn = false, isVolumeMaxOn = false;
    let currentTitle = '', currentEpisodeId = '', resumeHandled = false, userDismissedProbing = false, pendingResumeMs = 0;
    let isAppLoading = false;
    let linksData = [];
    let maturityAdvisoryTimer = null;
    let lastShownAdvisoryMedia = '';
    let currentLinkIndex = -1;
    let seekLockTimer = null;
    let episodesData = [];
    let loadingTimer = null;
    let isCurrentlyLoading = false;
    let globalIsLoading = false;   // set by C++ via state_update (core_idle || paused-for-cache)
    let globalIsPlaying = false;
    let endCountdownTimer = null;
    window.autoPlayEnabled = true;
    let _cachedChapters = [];
    let _cachedSkipIntervals = [];
    let _trickplayThumbCache = new Map();
    let _lastSeekThumbReqTime = 0;
    let _lastSeekThumbReqTimer = null;
    let _lastHoverTimeMs = null;

    function thumbCacheNearest(targetBucket, maxDistSec = 30) {
        if (_trickplayThumbCache.has(targetBucket)) {
            return _trickplayThumbCache.get(targetBucket);
        }
        let bestUri = null;
        let bestDist = Infinity;
        const maxDistMs = maxDistSec * 1000;
        for (const [bTime, uri] of _trickplayThumbCache.entries()) {
            const dist = Math.abs(bTime - targetBucket);
            if (dist < bestDist && dist <= maxDistMs) {
                bestDist = dist;
                bestUri = uri;
            }
        }
        return bestUri;
    }
    let _activeChapterIndex = -1;
    let pauseInfoMode = 'delay_5s'; // 'delay_5s', 'delay_10s', 'delay_20s', 'immediate', 'off'
    let showPauseCast = true;
    let currentCastList = [];
    let pauseCastMode = 'character';
    let pauseInfoTimer = null;
    let currentLyrics = [];
    let activeLyricIndex = -1;
    let hasShownMaturityAdvisoryThisSession = false;

    // ── Synced Lyrics Engine Helpers (Top-Level Scope) ───────────────────
    function parseLyrics(text) {
        if (!text || typeof text !== 'string') return [];
        const lines = text.split(/\r?\n/);
        const parsed = [];
        const timeRegex = /\[(\d{1,2}):(\d{2})(?:\.(\d{2,3}))?\]/g;

        for (const raw of lines) {
            let match;
            timeRegex.lastIndex = 0;
            while ((match = timeRegex.exec(raw)) !== null) {
                const min = parseInt(match[1], 10);
                const sec = parseInt(match[2], 10);
                const ms = match[3] ? parseInt(match[3].padEnd(3, '0').slice(0, 3), 10) : 0;
                const textOnly = raw.replace(timeRegex, '').trim();
                if (textOnly) {
                    parsed.push({ timeMs: (min * 60 + sec) * 1000 + ms, text: textOnly });
                }
            }
        }
        return parsed.sort((a, b) => a.timeMs - b.timeMs);
    }

    function updateSyncedLyrics(posMs) {
        if (!currentLyrics || currentLyrics.length === 0) return;
        let nextIdx = -1;
        for (let i = 0; i < currentLyrics.length; i++) {
            if (currentLyrics[i].timeMs <= posMs) {
                nextIdx = i;
            } else {
                break;
            }
        }

        if (nextIdx !== activeLyricIndex) {
            activeLyricIndex = nextIdx;
            const list = document.getElementById('audioLyricsList');
            if (!list) return;

            const lines = list.querySelectorAll('.lyric-line');
            lines.forEach((line, idx) => {
                line.classList.toggle('active', idx === activeLyricIndex);
            });

            const activeLine = list.querySelector('.lyric-line.active');
            if (activeLine) {
                activeLine.scrollIntoView({ behavior: 'smooth', block: 'center' });
            }
        }
    }
    window.updateSyncedLyrics = updateSyncedLyrics;

    function renderLyricsList(lyrics) {
        const list = document.getElementById('audioLyricsList');
        if (!list) return;
        currentLyrics = lyrics || [];
        activeLyricIndex = -1;

        if (!currentLyrics || currentLyrics.length === 0) {
            list.innerHTML = `
                <div class="lyrics-placeholder">
                    <svg viewBox="0 0 24 24" width="48" height="48" fill="currentColor" style="opacity: 0.35; margin-bottom: 12px;">
                        <path d="M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z"/>
                    </svg>
                    <p id="audioLyricsStatusText">No timed lyrics available for this stream</p>
                </div>`;
            return;
        }

        list.innerHTML = currentLyrics.map((line, idx) => `
            <div class="lyric-line" data-idx="${idx}" data-time="${line.timeMs}">
                ${line.text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")}
            </div>
        `).join('');

        list.querySelectorAll('.lyric-line').forEach(el => {
            el.addEventListener('click', () => {
                const t = parseInt(el.dataset.time, 10);
                if (!isNaN(t)) {
                    send('seekTo', t);
                }
            });
        });
    }

    // Element References
    const overlay       = document.getElementById('overlay');
    const playPauseBtn  = document.getElementById('playPauseBtn');
    const muteBtn       = document.getElementById('muteBtn');
    const seekBar       = document.getElementById('seekBar');
    const seekFill      = document.getElementById('seekFill');
    const seekBuffer    = document.getElementById('seekBuffer');
    const volumeBar     = document.getElementById('volumeBar');
    const timeDisplay   = document.getElementById('timeDisplay');
    const timeElapsed   = document.getElementById('timeElapsed');
    const timeDuration  = document.getElementById('timeDuration');
    const fullscreenBtn = document.getElementById('fullscreenBtn');
    const backBtn       = document.getElementById('backBtn');
    const loadingContainer = document.getElementById('loadingContainer');
    const loadingStatus = document.getElementById('loadingStatus');
    const titleDisplay  = document.getElementById('titleDisplay');
    const nextEpBtn     = document.getElementById('nextEpBtn');
    const episodesBtn   = document.getElementById('episodesBtn');
    const episodesPanel = document.getElementById('episodesPanel');
    const chaptersBtn   = document.getElementById('chaptersBtn');
    const chaptersPanel = document.getElementById('chaptersPanel');
    const chaptersList  = document.getElementById('chaptersList');
    const chaptersSubtitle = document.getElementById('chaptersSubtitle');
    const resumeOverlay = document.getElementById('resumeOverlay');
    const videoEndedOverlay = document.getElementById('videoEndedOverlay');
    const seasonSelectWrap = document.getElementById('seasonSelectWrap');
    const seasonSelect     = document.getElementById('seasonSelect');
    const seekWrap      = document.getElementById('seekWrap');
    const seekChapters  = document.getElementById('seekChapters');
    const seekTooltip   = document.getElementById('seekTooltip');
    const seekThumbCard = document.getElementById('seekThumbCard');
    const seekThumbViewport = document.getElementById('seekThumbViewport');
    const seekThumbImg  = document.getElementById('seekThumbImg');
    const seekThumbSprite = document.getElementById('seekThumbSprite');
    const seekThumbSkeleton = document.getElementById('seekThumbSkeleton');
    const seekTooltipTime = document.getElementById('seekTooltipTime');


    // Zone references
    const zoneLeft          = document.getElementById('zoneLeft');
    const zoneCenter        = document.getElementById('zoneCenter');
    const zoneRight         = document.getElementById('zoneRight');
    const ctxMenu           = document.getElementById('contextMenuOverlay');

    // ── Paced Probing Status Controller ─────────────────────────────────────────
    // Prevents text flickering and rapid-fire string jumping by enforcing a minimum
    // readable visual dwell time (800ms) while preventing stale timers or status regressions.
    let _probingPacerCurrentText = '';
    let _probingPacerCurrentPhase = '';
    let _probingPacerNextChangeTime = 0;
    let _probingPacerTimer = null;
    let _probingPacerPending = null;
    let _probingHasDiscoveredSources = false;
    let _probingLivePhase = 'discovering';
    let _probingTotalLinks = 0;
    let _probingFailedCount = 0;
    let _probingBufferedSec = 0;
    let _probingMaxProgressPct = 18;
    let _lastAppliedWaveProgress = '';
    let _wasProbingExhausted = false;
    let _serversListDirty = false;
    let probingDetailsExpanded = false;
    let appLoadingDetail = '';
    const probingSummary = {
        discovering: 'Finding sources…',
        selecting: 'Selecting a source…',
        connecting: 'Testing a source…',
        failover: 'Trying another source…',
        buffering: 'Buffering playback…',
        exhausted: 'Couldn’t start playback',
    };
    let _dismissCleanupTimer = null;
    let _dismissTransitionEl = null;
    let _dismissTransitionFn = null;

    function cancelProbingDismissalAnimations() {
        if (_dismissCleanupTimer) { clearTimeout(_dismissCleanupTimer); _dismissCleanupTimer = null; }
        if (_dismissTransitionEl && _dismissTransitionFn) {
            _dismissTransitionEl.removeEventListener('transitionend', _dismissTransitionFn);
        }
        _dismissTransitionEl = null;
        _dismissTransitionFn = null;
    }

    function probingDetailText(text) {
        return text.replace(/(?:https?:\/\/|magnet:\?)[^\s<>"']+/gi, '[link]');
    }

    function computeProbingProgressPct(phase) {
        if (phase === 'exhausted') return 100;
        let rawPct = 18;
        if (phase === 'buffering') {
            const targetSec = window.isLiveStream ? 3.0 : 5.0;
            const frac = Math.min(1, Math.max(0, _probingBufferedSec / targetSec));
            rawPct = Number((78 + frac * 20).toFixed(1));
        } else if (phase === 'failover') {
            if (_probingTotalLinks <= 0 || _probingFailedCount <= 0) {
                rawPct = 64;
            } else {
                const windowSize = Math.max(1, Math.min(_probingTotalLinks, 8));
                const ratio = Math.min(1, _probingFailedCount / windowSize);
                rawPct = Number((54 + ratio * 26).toFixed(1));
            }
        } else if (phase === 'connecting') {
            if (_probingFailedCount > 0) {
                const windowSize = Math.max(1, Math.min(_probingTotalLinks, 8));
                const ratio = Math.min(1, _probingFailedCount / windowSize);
                rawPct = Number((54 + ratio * 26).toFixed(1));
            } else {
                rawPct = 54;
            }
        } else if (phase === 'selecting') {
            rawPct = 36;
        }
        if (rawPct > _probingMaxProgressPct) {
            _probingMaxProgressPct = rawPct;
        }
        return _probingMaxProgressPct;
    }

    function syncProbingWaveBar(statusText = '') {
        const phase = _probingLivePhase || _probingPacerCurrentPhase || 'discovering';
        const progressPct = computeProbingProgressPct(phase);
        const container = document.getElementById('probingStatusContainer');
        if (container) {
            container.classList.toggle('details-open', !!probingDetailsExpanded);
            container.classList.toggle('is-discovering', phase === 'discovering');
            container.classList.toggle('is-buffering', phase === 'buffering');
            container.classList.toggle('is-exhausted', phase === 'exhausted');
        }
        const waveBar = document.getElementById('probingWaveBar');
        if (waveBar) {
            const nextVal = String(Math.round(progressPct));
            if (waveBar.getAttribute('aria-valuenow') !== nextVal) {
                waveBar.setAttribute('aria-valuenow', nextVal);
            }
            if (statusText && waveBar.getAttribute('aria-valuetext') !== statusText) {
                waveBar.setAttribute('aria-valuetext', statusText);
            }
        }
        const waveFill = document.getElementById('probingWaveFill');
        if (waveFill) {
            const nextProgress = `${progressPct}%`;
            if (_lastAppliedWaveProgress !== nextProgress) {
                _lastAppliedWaveProgress = nextProgress;
                waveFill.style.setProperty('--probing-progress', nextProgress);
            }
        }
    }

    function renderProbingStatus() {
        const phase = _probingLivePhase || _probingPacerCurrentPhase || 'discovering';
        const targetSec = window.isLiveStream ? 3.0 : 5.0;
        let summary = probingSummary[phase] || probingSummary.discovering;
        if (phase === 'buffering' && _probingBufferedSec > 0.05) {
            const bufferedClamped = Math.min(_probingBufferedSec, targetSec);
            summary = `Buffering playback… (${bufferedClamped.toFixed(1)}s / ${targetSec.toFixed(0)}s)`;
        }
        const text = (probingDetailsExpanded || phase === 'exhausted') && _probingPacerCurrentText
            ? probingDetailText(_probingPacerCurrentText) : summary;
        const status = document.getElementById('linkProbingStatus');
        if (status && status.textContent !== text) status.textContent = text;
        syncProbingWaveBar(text);
        if (loadingStatus && appLoadingDetail) {
            const nextLoadingText = probingDetailsExpanded ? probingDetailText(appLoadingDetail) : 'Preparing playback…';
            if (loadingStatus.textContent !== nextLoadingText) {
                loadingStatus.textContent = nextLoadingText;
            }
        }
    }

    function applyProbingStatusDirect(text, phase) {
        _probingLivePhase = phase || _probingLivePhase || 'discovering';
        _probingPacerCurrentPhase = phase;
        _probingPacerCurrentText = text;
        _probingPacerNextChangeTime = Date.now() + 800;
        renderProbingStatus();
    }

    const setProbingStatus = (text, phase = '', immediate = false) => {
        if (!text) return;
        if (phase === 'discovering' && _probingHasDiscoveredSources && !immediate) return;
        if (phase) {
            _probingLivePhase = phase;
            syncProbingWaveBar();
        }

        if (phase && _probingPacerCurrentPhase === phase && _probingPacerCurrentText === text) {
            if (_probingPacerTimer) { clearTimeout(_probingPacerTimer); _probingPacerTimer = null; }
            _probingPacerPending = null;
            return;
        }

        if (immediate) {
            if (_probingPacerTimer) { clearTimeout(_probingPacerTimer); _probingPacerTimer = null; }
            _probingPacerPending = null;
            applyProbingStatusDirect(text, phase);
            return;
        }

        const now = Date.now();
        if (now < _probingPacerNextChangeTime && _probingPacerCurrentText !== '') {
            _probingPacerPending = { text, phase };
            if (!_probingPacerTimer) {
                _probingPacerTimer = setTimeout(() => {
                    _probingPacerTimer = null;
                    if (_probingPacerPending) {
                        const next = _probingPacerPending;
                        _probingPacerPending = null;
                        applyProbingStatusDirect(next.text, next.phase);
                    }
                }, Math.max(50, _probingPacerNextChangeTime - now));
            }
            return;
        }

        if (_probingPacerTimer) { clearTimeout(_probingPacerTimer); _probingPacerTimer = null; }
        _probingPacerPending = null;
        applyProbingStatusDirect(text, phase);
    };

    function createSourcePager(prefix, render) {
        const pageSize = 48;
        let page = 0;
        const nav = document.getElementById(prefix + 'Pages');
        const previous = document.getElementById(prefix + 'Previous');
        const next = document.getElementById(prefix + 'Next');
        const range = document.getElementById(prefix + 'Range');
        previous.addEventListener('click', () => { page--; render(); });
        next.addEventListener('click', () => { page++; render(); });
        return {
            hide() { nav.hidden = true; },
            reset() { page = 0; },
            slice(items) {
                const last = Math.max(0, Math.ceil(items.length / pageSize) - 1);
                page = Math.max(0, Math.min(page, last));
                const start = page * pageSize;
                const end = Math.min(start + pageSize, items.length);
                nav.hidden = last === 0;
                previous.disabled = page === 0;
                next.disabled = page === last;
                range.textContent = `${start + 1}–${end} of ${items.length}`;
                return items.slice(start, end);
            }
        };
    }

    function indexFailedSources(failures) {
        const byUrl = new Map();
        const byIndex = new Map();
        for (const failure of failures) {
            if (failure.url) byUrl.set(failure.url, failure);
            byIndex.set(failure.index, failure);
        }
        return link => byUrl.get(link.url) ?? byIndex.get(link.index);
    }

    const probingSourcePager = createSourcePager('probingSource', () => reconcileProbingList(window._latestProbingMeta));
    const serverSourcePager = createSourcePager('serverSource', () => renderFilteredServers());

    function reconcileProbingList(meta) {
        const pList = document.getElementById('linkProbingList');
        if (!pList || !meta) return;
        const failedSource = indexFailedSources(meta.failedLinks || []);
        const currIdx = typeof meta.currentLinkIndex === 'number' ? meta.currentLinkIndex : -1;

        if (meta.links && meta.links.length > 0) {
            const initialSpinner = pList.querySelector('.probing-initial-spinner');
            if (initialSpinner) {
                pList.removeChild(initialSpinner);
            }

            const existingCards = new Map();
            pList.querySelectorAll('.link-probing-item').forEach(el => {
                if (el.dataset.url) existingCards.set(el.dataset.url, el);
            });

            const failedCards = [];
            const activeCards = [];
            const queuedCards = [];
            for (const linkItem of meta.links) {
                if (failedSource(linkItem)) failedCards.push(linkItem);
                else if (currIdx >= 0 && linkItem.index === currIdx) activeCards.push(linkItem);
                else queuedCards.push(linkItem);
            }
            const visibleLinks = probingSourcePager.slice([...failedCards, ...activeCards, ...queuedCards]);
            const activeUrls = new Set(visibleLinks.map(l => l.url));

            existingCards.forEach((card, url) => {
                if (!activeUrls.has(url)) {
                    card.remove();
                }
            });

            visibleLinks.forEach((l, i) => {
                let st = 'waiting';
                let statusKey = '';
                let statusBadgeHtml = '';
                const failedInfo = failedSource(l);

                const qVal = l.quality;
                let qBadgeClass = 'fhd';
                let qLabel = '';
                if (qVal && qVal >= 2160) {
                    qBadgeClass = 'uhd';
                    qLabel = '4K UHD';
                } else if (qVal && qVal >= 1080) {
                    qBadgeClass = 'fhd';
                    qLabel = '1080p FHD';
                } else if (qVal && qVal >= 720) {
                    qBadgeClass = 'fhd';
                    qLabel = '720p HD';
                } else if (qVal && qVal > 0 && qVal !== 400) {
                    qBadgeClass = '';
                    qLabel = `${qVal}p`;
                }
                const qualityKey = qLabel ? `${qBadgeClass}:${qLabel}` : '';
                const qualityHtml = qLabel ? `<span class="link-quality-badge ${qBadgeClass}">${qLabel}</span>` : '';

                if (failedInfo) {
                    st = 'failed';
                    const reason = probingDetailText(failedInfo.reason || '');
                    const cleanReason = reason.length > 25 ? reason.slice(0, 25) + '…' : reason;
                    const err = cleanReason ? `FAILED • ${cleanReason}` : 'FAILED';
                    statusKey = `failed:${err}`;
                    statusBadgeHtml = `<span class="link-status-badge failed"><svg width="10" height="10" viewBox="0 0 24 24" fill="currentColor"><path d="M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z"/></svg> ${escapeHtml(err)}</span>`;
                } else if (currIdx >= 0 && l.index === currIdx) {
                    st = 'active';
                    statusKey = 'active';
                    statusBadgeHtml = `<span class="link-status-badge testing"><div class="link-spinner"><span></span></div> TESTING</span>`;
                } else {
                    st = 'waiting';
                    statusKey = 'waiting';
                    statusBadgeHtml = `<span class="link-status-badge queue">QUEUED</span>`;
                }

                const rawProbingName = probingDetailText(l.name || `Source ${i + 1}`);
                let cleanProbingName = rawProbingName.replace(/^[⚡\s]+/, '').trim();
                cleanProbingName = cleanProbingName.replace(/\[\s*0+(?:\.0+)?\s*(?:GB|MB|GiB|MiB|B|KB)\s*\]|\(\s*0+(?:\.0+)?\s*(?:GB|MB|GiB|MiB|B|KB)\s*\)|\b0+(?:\.0+)?\s*(?:GB|MB|GiB|MiB|B|KB)\b/gi, '').trim();
                cleanProbingName = cleanProbingName.replace(/\[\s*\]|\(\s*\)/g, '').replace(/[\s\-_•/·:]+$/g, '').trim();
                cleanProbingName = cleanProbingName || rawProbingName;

                const probingTagsHtml = renderTechTagsHtml(l, { compact: true, maxTags: 5 });
                const tagsKey = `${window.__BADGES_BASE_URL__ || ''}::${probingTagsHtml}`;
                const targetClassName = `link-probing-item ${st}`;
                let card = existingCards.get(l.url);

                if (card) {
                    if (card.className !== targetClassName) {
                        card.className = targetClassName;
                    }
                    if (!card._clickBound) {
                        card._clickBound = true;
                        card.style.cursor = 'pointer';
                        card.onclick = () => { send('changeLink', card.dataset.url); };
                    }
                    if (card._lastStatusKey !== statusKey) {
                        card._lastStatusKey = statusKey;
                        const badgeContainer = card.querySelector('.link-badge-container');
                        if (badgeContainer) badgeContainer.innerHTML = statusBadgeHtml;
                    }
                    if (card._lastQualityKey !== qualityKey) {
                        card._lastQualityKey = qualityKey;
                        const qBadge = card.querySelector('.link-quality-badge');
                        if (qualityHtml) {
                            if (qBadge) {
                                qBadge.outerHTML = qualityHtml;
                            } else {
                                const titleWrap = card.querySelector('.link-title-wrap');
                                if (titleWrap) titleWrap.insertAdjacentHTML('beforeend', qualityHtml);
                            }
                        } else if (qBadge) {
                            qBadge.remove();
                        }
                    }
                    if (card._lastTagsKey !== tagsKey) {
                        card._lastTagsKey = tagsKey;
                        const tagsRow = card.querySelector('.link-probing-tags-row');
                        if (probingTagsHtml) {
                            if (tagsRow) {
                                tagsRow.innerHTML = probingTagsHtml;
                            } else {
                                const mainWrap = card.querySelector('.link-probing-main');
                                if (mainWrap) mainWrap.insertAdjacentHTML('beforeend', `<div class="link-probing-tags-row">${probingTagsHtml}</div>`);
                            }
                        } else if (tagsRow) {
                            tagsRow.remove();
                        }
                    }
                } else {
                    card = document.createElement('div');
                    card.className = targetClassName;
                    card.dataset.url = l.url;
                    card._lastStatusKey = statusKey;
                    card._lastQualityKey = qualityKey;
                    card._lastTagsKey = tagsKey;
                    card._clickBound = true;
                    card.style.cursor = 'pointer';
                    card.onclick = () => { send('changeLink', card.dataset.url); };
                    const provider = probingDetailText(l.source || '');
                    card.innerHTML = `
                        <div class="link-probing-main">
                            <div class="link-title-wrap" style="display: flex; align-items: center; gap: 4px; min-width: 0;">
                                <span style="font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; max-width: 420px;">${escapeHtml(cleanProbingName)}</span>
                                ${qualityHtml}
                            </div>
                            ${provider && !cleanProbingName.toLowerCase().includes(provider.toLowerCase()) ? `<span class="link-probing-provider">${escapeHtml(provider)}</span>` : ''}
                            ${probingTagsHtml ? `<div class="link-probing-tags-row">${probingTagsHtml}</div>` : ''}
                        </div>
                        <div class="link-badge-container">${statusBadgeHtml}</div>
                    `;
                }
                const currentChildAtIndex = pList.children[i];
                if (currentChildAtIndex !== card) {
                    pList.insertBefore(card, currentChildAtIndex || null);
                }
            });

            const activeProb = pList.querySelector('.link-probing-item.active');
            const activeUrl = activeProb ? activeProb.dataset.url : null;
            if (activeProb && pList.scrollHeight > pList.clientHeight && activeUrl && window._lastScrolledActiveUrl !== activeUrl) {
                if (!window.probingScrollRaf) {
                    window.probingScrollRaf = requestAnimationFrame(() => {
                        window.probingScrollRaf = null;
                        const target = pList.querySelector('.link-probing-item.active');
                        if (target && pList.scrollHeight > pList.clientHeight) {
                            const listRect = pList.getBoundingClientRect();
                            const targetRect = target.getBoundingClientRect();
                            const isVisible = targetRect.top >= listRect.top && targetRect.bottom <= listRect.bottom;
                            if (!isVisible) {
                                target.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
                            }
                            window._lastScrolledActiveUrl = target.dataset.url;
                        }
                    });
                }
            }
        } else {
            probingSourcePager.hide();
            if (!_probingHasDiscoveredSources) {
                const hasExistingCards = pList.querySelector('.link-probing-item') !== null;
                if (!meta.isExhausted && !hasExistingCards && !pList.querySelector('.probing-initial-spinner')) {
                    pList.innerHTML = `<div class="probing-initial-spinner">
                        <div class="link-spinner"><span></span></div>
                        <span>Discovering high-speed playback sources…</span>
                    </div>`;
                }
            }
        }
    }

    function applyProbingListVisibility(showDetails) {
        probingDetailsExpanded = showDetails;
        if (!showDetails) probingSourcePager.hide();
        if (showDetails && window._latestProbingMeta && typeof reconcileProbingList === 'function') {
            reconcileProbingList(window._latestProbingMeta);
        }
        const listEl = document.getElementById('linkProbingList');
        if (listEl) {
            listEl.classList.toggle('collapsed', !showDetails);
            listEl.inert = !showDetails;
            listEl.setAttribute('aria-hidden', String(!showDetails));
        }
        document.getElementById('probingToggleDetailsBtn')?.setAttribute('aria-expanded', String(showDetails));
        renderProbingStatus();
    }

    document.getElementById('probingToggleDetailsBtn')?.addEventListener('click', (event) => {
        event.stopPropagation();
        applyProbingListVisibility(!probingDetailsExpanded);
    });
    applyProbingListVisibility(false);

    let probingShowKey;
    const probingArtworkRequests = new Map();

    async function decodeProbingImage(url) {
        const image = new Image();
        image.src = url;
        let timeout;
        try {
            await Promise.race([
                image.decode(),
                new Promise((_, reject) => {
                    timeout = setTimeout(() => reject(new Error('Artwork timed out')), 900);
                }),
            ]);
            return image;
        } catch (_) {
            image.removeAttribute('src');
            return null;
        } finally {
            clearTimeout(timeout);
        }
    }

    async function updateProbingImage(id, candidates, title) {
        const normalized = (candidates || []).map((entry, rank) => (
            typeof entry === 'string'
                ? { url: entry, baked: false, rank }
                : { url: entry.url, baked: !!entry.baked, rank }
        ));
        const key = JSON.stringify(normalized.map(({ url, baked }) => ({ url, baked })));
        if (probingArtworkRequests.get(id)?.key === key) return;
        const request = { key };
        probingArtworkRequests.set(id, request);
        const hero = id === 'linkProbingLogo' ? document.getElementById('linkProbingHero') : null;
        hero?.classList.toggle('logo-pending', normalized.length > 0);

        // A cached or pre-baked local raster can paint immediately while a remote candidate is fetching.
        const order = [...normalized];
        const cachedIndex = order.findIndex(({ url }) => url.startsWith('file:'));
        if (cachedIndex > 0) order.unshift(order.splice(cachedIndex, 1)[0]);
        let bestRank = normalized.length;
        for (const { url, baked, rank } of order) {
            if (rank >= bestRank) continue;
            const image = await decodeProbingImage(url);
            if (probingArtworkRequests.get(id) !== request) return;
            if (!image) continue;

            const current = document.getElementById(id);
            if (!current) return;
            bestRank = rank;
            if (
                current.src === image.src &&
                current.hasAttribute('src') &&
                (id !== 'linkProbingBackdrop' || current.classList.contains('is-baked') === baked)
            ) {
                if (hero) break;
                continue;
            }
            image.id = id;
            if (id === 'linkProbingBackdrop') {
                image.alt = '';
                image.classList.add('loaded');
                if (baked) {
                    image.classList.add('is-baked');
                } else {
                    const isWide = image.naturalWidth >= image.naturalHeight * 1.4;
                    const fillsViewport = image.naturalWidth >= window.innerWidth &&
                        image.naturalHeight >= window.innerHeight;
                    if (!isWide || !fillsViewport) image.classList.add('poster-blur');
                }
            } else {
                image.alt = title;
            }
            const canFade = id === 'linkProbingBackdrop' &&
                !document.body.classList.contains('player-presentation-pending') &&
                typeof image.animate === 'function' &&
                !window.matchMedia?.('(prefers-reduced-motion: reduce)')?.matches;
            if (canFade && current.classList.contains('loaded')) {
                document.querySelector('.probing-backdrop-fading')?.remove();
                current.removeAttribute('id');
                current.classList.add('probing-backdrop-fading');
                current.after(image);
                image.animate({ opacity: [0, 1] }, { duration: 180, easing: 'ease-out' })
                    .finished.then(() => current.remove(), () => current.remove());
            } else {
                current.replaceWith(image);
                if (canFade) image.animate({ opacity: [0, 1] }, { duration: 180, easing: 'ease-out' });
            }
            if (id === 'linkProbingBackdrop') {
                document.getElementById('linkProbingOverlay')?.classList.toggle('has-baked-backdrop', baked);
            }
            if (hero) {
                hero.classList.add('has-logo');
                break;
            }
        }
        hero?.classList.remove('logo-pending');
    }

    function formatProbingSubtitleParts(epCode, epTitle) {
        return `<span class="probing-ep-code">${escapeHtml(epCode)} •</span><span>${escapeHtml(epTitle)}</span>`;
    }

    let _lastProbingSubtitleKey = '';
    function syncProbingEpisodeSubtitle(activeEp) {
        const pSubtitle = document.getElementById('linkProbingSubtitle');
        if (!pSubtitle) return;
        if (!activeEp) {
            if (_lastProbingSubtitleKey !== 'none' || pSubtitle.style.display !== 'none') {
                _lastProbingSubtitleKey = 'none';
                pSubtitle.style.display = 'none';
            }
            return;
        }
        const s = activeEp.season !== undefined && activeEp.season !== null ? activeEp.season : 1;
        const ep = activeEp.episode;
        const epCode = `${formatSeasonShort(s)}:E${ep}`;
        const epTitle = activeEp.title ? activeEp.title : `Episode ${ep}`;
        const nextKey = `${epCode} • ${epTitle}`;
        if (_lastProbingSubtitleKey !== nextKey) {
            _lastProbingSubtitleKey = nextKey;
            pSubtitle.innerHTML = formatProbingSubtitleParts(epCode, epTitle);
        }
        if (pSubtitle.style.display !== 'block') pSubtitle.style.display = 'block';
    }
    window.syncProbingEpisodeSubtitle = syncProbingEpisodeSubtitle;

    function hydrateInitialProbingSubtitle() {
        const pSubtitle = document.getElementById('linkProbingSubtitle');
        if (!pSubtitle) return;
        const rawText = (pSubtitle.textContent || '').trim();
        if (!rawText || rawText.includes('{{')) return;
        const sepIdx = rawText.indexOf(' • ');
        if (sepIdx <= 0) return;
        const epCode = rawText.slice(0, sepIdx).trim();
        const epTitle = rawText.slice(sepIdx + 3).trim();
        if (!epCode || !epTitle) return;
        _lastProbingSubtitleKey = `${epCode} • ${epTitle}`;
        pSubtitle.innerHTML = formatProbingSubtitleParts(epCode, epTitle);
        pSubtitle.style.display = 'block';
    }

    function syncProbingArtwork(artwork) {
        if (!artwork) return;
        const title = document.getElementById('linkProbingTitle');
        if (title && title.textContent !== artwork.title) title.textContent = artwork.title;

        if (probingShowKey !== artwork.showKey) {
            probingShowKey = artwork.showKey;
            probingArtworkRequests.clear();
            document.querySelector('.probing-backdrop-fading')?.remove();
            document.getElementById('linkProbingOverlay')?.classList.remove('has-baked-backdrop');
            const backdrop = document.getElementById('linkProbingBackdrop');
            backdrop?.classList.remove('loaded', 'poster-blur', 'is-baked');
            backdrop?.removeAttribute('src');
            document.getElementById('linkProbingHero')?.classList.remove('has-logo');
            const logo = document.getElementById('linkProbingLogo');
            logo?.removeAttribute('src');
            if (logo) logo.alt = '';
        }

        const backdropTargets = [];
        if (artwork.bakedBackdropUri) {
            backdropTargets.push({ url: artwork.bakedBackdropUri, baked: true });
        }
        for (const url of (artwork.backdropCandidates || [])) {
            if (url) backdropTargets.push({ url, baked: false });
        }
        void updateProbingImage('linkProbingBackdrop', backdropTargets, artwork.title);
        void updateProbingImage('linkProbingLogo', artwork.logoCandidates, artwork.title);
    }

    hydrateInitialProbingSubtitle();
    syncProbingArtwork(window.initialProbingArtwork);

    function hardResetAllOverlays(options = {}) {
        const hasIncomingLinks = !!options.hasIncomingLinks;
        // Kill all pending timers that could fire from a stale session
        if (window.resumeDismissTimer) { clearTimeout(window.resumeDismissTimer); window.resumeDismissTimer = null; }
        cancelProbingDismissalAnimations();
        if (loadingTimer) { clearTimeout(loadingTimer); loadingTimer = null; }
        if (endCountdownTimer) { clearInterval(endCountdownTimer); endCountdownTimer = null; }
        if (_probingPacerTimer) { clearTimeout(_probingPacerTimer); _probingPacerTimer = null; }
        if (cumulativeSeekTimer) { clearTimeout(cumulativeSeekTimer); cumulativeSeekTimer = null; }
        cumulativeSeekMs = 0;
        lastSeekSign = 0;
        if (typeof window.__resetSeekLock === 'function') window.__resetSeekLock();
        if (typeof window.__resetHoldSpeedState === 'function') window.__resetHoldSpeedState();
        if (typeof window.__resetLoopState === 'function') window.__resetLoopState();

        _probingPacerPending = null;
        _probingPacerCurrentText = '';
        _probingPacerCurrentPhase = '';
        _probingLivePhase = 'discovering';
        _probingPacerNextChangeTime = 0;
        _probingTotalLinks = 0;
        _probingFailedCount = 0;
        _probingBufferedSec = 0;
        _probingMaxProgressPct = 18;
        _lastAppliedWaveProgress = '';
        _wasProbingExhausted = false;
        _serversListDirty = false;
        window._latestProbingMeta = null;
        appLoadingDetail = '';
        renderProbingStatus();
        _probingHasDiscoveredSources = hasIncomingLinks;
        if (!hasIncomingLinks) {
            const pBadge = document.getElementById('probingSourceCountBadge');
            if (pBadge && pBadge.style.display !== 'none') pBadge.style.display = 'none';
        }

        // Reset all session-scoped JS state
        resumeHandled = false;
        userDismissedProbing = false;
        pendingResumeMs = 0;
        durationMs = 0;
        currentPosMs = 0;
        isSeeking = false;
        isCurrentlyLoading = false;
        globalIsLoading = false;
        globalIsPlaying = false;

        // Force all overlays to their correct initial state.
        // Link probing overlay is displayed as the atomic central status card for every new session/episode.
        const pOverlay = document.getElementById('linkProbingOverlay');
        if (pOverlay) {
            pOverlay.classList.add('active');
            pOverlay.classList.remove('dismissing');
        }
        const errActions = document.getElementById('linkProbingErrorActions');
        if (errActions) errActions.style.display = 'none';
        const pPlayBtn = document.getElementById('probingPlayBtn');
        if (pPlayBtn) {
            pPlayBtn.style.display = hasIncomingLinks ? 'inline-flex' : 'none';
            pPlayBtn.style.opacity = '';
            pPlayBtn.style.pointerEvents = '';
            pPlayBtn.innerHTML = `<svg viewBox="0 0 24 24" fill="currentColor" width="16" height="16"><path d="M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z"/></svg> Skip Loading`;
        }
        const normActions = document.getElementById('linkProbingActions');
        if (normActions) normActions.style.display = hasIncomingLinks ? 'flex' : 'none';
        const retryBtn = document.getElementById('probingRetryBtn');
        if (retryBtn) { retryBtn.style.opacity = ''; retryBtn.style.pointerEvents = ''; }

        const videoEndedOvl = document.getElementById('videoEndedOverlay');
        if (videoEndedOvl) videoEndedOvl.style.display = 'none';
        if (typeof hideUpNextCard === 'function') {
            hideUpNextCard(false);
        }
        upNextDismissedEpisodeId = null;

        if (resumeOverlay) resumeOverlay.style.display = 'none';
        if (loadingContainer) loadingContainer.classList.remove('show');

        clearPauseInfoTimer();
        const pauseOverlay = document.getElementById('pauseInfoOverlay');
        const pauseBackdrop = document.getElementById('pauseBackdrop');
        if (pauseOverlay) { pauseOverlay.classList.remove('visible'); }
        if (pauseBackdrop) { pauseBackdrop.classList.remove('visible'); }

        document.body.classList.remove('audio-mode-active');
        const audioTabCover = document.getElementById('audioTabCover');
        const audioTabLyrics = document.getElementById('audioTabLyrics');
        const audioCoverView = document.getElementById('audioCoverView');
        const audioLyricsView = document.getElementById('audioLyricsView');
        if (audioTabCover) audioTabCover.classList.add('active');
        if (audioTabLyrics) audioTabLyrics.classList.remove('active');
        if (audioCoverView) audioCoverView.style.display = 'flex';
        if (audioLyricsView) audioLyricsView.style.display = 'none';

        const banner = document.getElementById('maturityAdvisoryBanner');
        if (banner) banner.classList.remove('active');
        if (maturityAdvisoryTimer) {
            clearTimeout(maturityAdvisoryTimer);
            maturityAdvisoryTimer = null;
        }
        hasShownMaturityAdvisoryThisSession = false;

        // Ensure the main player UI base state is restored internally (visibility handled by evaluateUIStates)
        const mainOverlay = document.getElementById('overlay');
        if (mainOverlay) { mainOverlay.style.display = ''; mainOverlay.style.opacity = ''; }

        if (seekFill) seekFill.style.width = '0%';
        if (seekBar) seekBar.value = 0;
        if (seekBuffer) seekBuffer.style.width = '0%';
        if (timeDisplay) timeDisplay.innerText = '0:00 / 0:00';
        chaptersBtn?.classList.add('hidden');

    }

    function updatePauseInfoBadge() {
        const badge = document.getElementById('ctxPauseInfoBadge');
        if (!badge) return;
        switch (pauseInfoMode) {
            case 'delay_5s': badge.innerText = '5s'; break;
            case 'delay_10s': badge.innerText = '10s'; break;
            case 'delay_20s': badge.innerText = '20s'; break;
            case 'immediate': badge.innerText = '0s'; break;
            case 'off': badge.innerText = 'Off'; break;
            default: badge.innerText = '5s'; break;
        }
        badge.style.color = (pauseInfoMode === 'off') ? 'rgba(255, 255, 255, 0.45)' : '#9D4EDD';
    }

    function clearPauseInfoTimer() {
        if (pauseInfoTimer) {
            clearTimeout(pauseInfoTimer);
            pauseInfoTimer = null;
        }
    }

    function hidePauseInfoOverlay() {
        clearPauseInfoTimer();
        const pauseOverlay = document.getElementById('pauseInfoOverlay');
        const pauseBackdrop = document.getElementById('pauseBackdrop');
        const pauseCast = document.getElementById('pauseInfoCast');
        const castShowcase = document.getElementById('pauseCastShowcase');
        if (pauseOverlay) pauseOverlay.classList.remove('visible');
        if (pauseBackdrop) pauseBackdrop.classList.remove('visible');
        if (pauseCast) pauseCast.classList.remove('visible');
        if (castShowcase) castShowcase.classList.remove('active');
    }

    function schedulePauseInfoOverlay() {
        clearPauseInfoTimer();
        const pOverlay = document.getElementById('linkProbingOverlay');
        const isProbing = pOverlay && pOverlay.classList.contains('active');
        const videoEndedOvl = document.getElementById('videoEndedOverlay');
        const isVideoEnded = videoEndedOvl && videoEndedOvl.style.display === 'flex';

        if (globalIsPlaying || isProbing || isAppLoading || isVideoEnded || pauseInfoMode === 'off') {
            hidePauseInfoOverlay();
            return;
        }

        const pauseOverlay = document.getElementById('pauseInfoOverlay');
        const pauseBackdrop = document.getElementById('pauseBackdrop');
        const pauseCast = document.getElementById('pauseInfoCast');
        if (!pauseOverlay) return;

        const showOverlays = () => {
            pauseOverlay.classList.add('visible');
            if (pauseBackdrop) pauseBackdrop.classList.add('visible');
            if (showPauseCast && currentCastList && currentCastList.length > 0 && pauseCast) {
                pauseCast.classList.add('visible');
            }
            const advisoryBanner = document.getElementById('maturityAdvisoryBanner');
            if (advisoryBanner) advisoryBanner.classList.remove('active');
        };

        if (pauseInfoMode === 'immediate') {
            showOverlays();
            return;
        }

        let delayMs = 5000;
        if (pauseInfoMode === 'delay_10s') delayMs = 10000;
        else if (pauseInfoMode === 'delay_20s') delayMs = 20000;

        pauseInfoTimer = setTimeout(() => {
            const currentProbing = document.getElementById('linkProbingOverlay')?.classList.contains('active');
            const currentEnded = document.getElementById('videoEndedOverlay')?.style.display === 'flex';
            if (!globalIsPlaying && !currentProbing && !isAppLoading && !currentEnded && pauseInfoMode !== 'off') {
                showOverlays();
            }
        }, delayMs);
    }

    function dismissResumeOverlay() {
        if (window.resumeDismissTimer) {
            clearTimeout(window.resumeDismissTimer);
            window.resumeDismissTimer = null;
        }
        if (resumeOverlay && resumeOverlay.style.display !== 'none' && !resumeOverlay.classList.contains('dismissing')) {
            resumeOverlay.classList.add('dismissing');
            setTimeout(() => {
                resumeOverlay.style.display = 'none';
                resumeOverlay.classList.remove('dismissing');
            }, 280);
        }
        resumeHandled = true;
    }

    function evaluateResumeOverlay() {
        if (resumeHandled) return;
        const pOverlay = document.getElementById('linkProbingOverlay');
        const isProbing = pOverlay && pOverlay.classList.contains('active');
        const videoEndedOvl = document.getElementById('videoEndedOverlay');
        const isVideoEnded = videoEndedOvl && videoEndedOvl.style.display === 'flex';
        const hasOpenPanel = isMenuOpen || document.body.classList.contains('panel-open') || !!document.querySelector('.panel.open, .ep-fullscreen-drawer.open');

        // Automatically dismiss and mark handled if playback has progressed > 8s past resume or moved outside resume window
        if (!resumeHandled && pendingResumeMs >= 10000 && currentPosMs > 0) {
            if (currentPosMs > pendingResumeMs + 8000 || currentPosMs < pendingResumeMs - 2000) {
                dismissResumeOverlay();
                return;
            }
        }

        // Only display resume pill if at least 10s into video, not at the very end, and within initial playback resume window
        const isEligible = pendingResumeMs >= 10000 && (durationMs <= 0 || pendingResumeMs < (durationMs - 15000)) &&
            (currentPosMs <= 0 || (currentPosMs >= pendingResumeMs - 2000 && currentPosMs <= pendingResumeMs + 8000));
        const shouldShow = isEligible && !resumeHandled && !isProbing && !isAppLoading && !isVideoEnded && !hasOpenPanel;

        if (shouldShow) {
            const timeElem = document.getElementById('resumeTime');
            if (timeElem && timeElem.innerText !== fmt(pendingResumeMs)) timeElem.innerText = fmt(pendingResumeMs);
            if (resumeOverlay && resumeOverlay.style.display !== 'flex') {
                resumeOverlay.classList.remove('dismissing');
                resumeOverlay.style.display = 'flex';
                void resumeOverlay.offsetWidth;
            }
            if (!window.resumeDismissTimer) {
                window.resumeDismissTimer = setTimeout(() => {
                    dismissResumeOverlay();
                }, 7000);
            }
        } else {
            if (resumeOverlay && resumeOverlay.style.display !== 'none' && !resumeOverlay.classList.contains('dismissing')) {
                resumeOverlay.style.display = 'none';
            }
        }
    }

    function evaluateUIStates() {
        const pOverlay = document.getElementById('linkProbingOverlay');
        const isProbing = pOverlay && pOverlay.classList.contains('active');
        const videoEndedOvl = document.getElementById('videoEndedOverlay');
        const isVideoEnded = videoEndedOvl && videoEndedOvl.style.display === 'flex';
        
        // Master visibility control for the main player UI.
        // #overlay starts with hide-main-ui in HTML — controls are invisible on cold boot.
        // dismissProbingOverlay() removes hide-main-ui with a smooth CSS fade-in.
        // This block only handles the non-probing edge case (e.g. fast re-evaluate after dismiss).
        const mainOverlay = document.getElementById('overlay');
        if (mainOverlay && !isProbing) {
            if (mainOverlay.classList.contains('hide-main-ui')) {
                mainOverlay.classList.remove('hide-main-ui');
            }
        }
        
        // 1. Pause Info Overlay (Configurable Delay / Immediate / Off)
        if (globalIsPlaying || isProbing || isAppLoading || isVideoEnded || pauseInfoMode === 'off') {
            hidePauseInfoOverlay();
        } else {
            const pauseOverlay = document.getElementById('pauseInfoOverlay');
            if (!pauseInfoTimer && pauseOverlay && !pauseOverlay.classList.contains('visible')) {
                schedulePauseInfoOverlay();
            }
        }
        
        // 2. Loading Container (Spinner)
        // If the video is actively playing, only genuine native buffering (stalled cache) can show the spinner.
        // Micro-seeks should NEVER force the center loading spinner to flash.
        const isNativeBuffering = globalIsLoading && !isSeeking;
        const isScrapingPhase = isAppLoading && !globalIsPlaying && (currentPosMs <= 100);
        const shouldBeLoading = (isNativeBuffering || isScrapingPhase) && !isProbing && !isVideoEnded && !isSeeking;
        
        const getCleanLoadingText = () => {
            if (isNativeBuffering) return 'Buffering...';
            if (isScrapingPhase) return 'Loading source...';
            return 'Buffering...';
        };

        if (shouldBeLoading !== isCurrentlyLoading) {
            isCurrentlyLoading = shouldBeLoading;
            clearTimeout(loadingTimer);
            if (shouldBeLoading) {
                loadingTimer = setTimeout(() => {
                    if (loadingContainer) loadingContainer.classList.add('show');
                    if (loadingStatus) loadingStatus.innerText = getCleanLoadingText();
                }, 200);
            } else {
                if (loadingContainer) loadingContainer.classList.remove('show');
                if (loadingStatus) loadingStatus.innerText = '';
            }
        } else if (shouldBeLoading) {
             if (loadingStatus) loadingStatus.innerText = getCleanLoadingText();
        }
    }

    // Panel toggles
    const panels = ['qualityServerPopover','audioSubsPopover','episodesPanel','chaptersPanel','serversPanel','subsPanel','settingsPanel','speedPanel','aspectPanel'];

    // SVG Icons
    const SVGS = {
        play:  `<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M8 6.82v10.36c0 .79.87 1.27 1.54.84l8.14-5.18c.62-.39.62-1.29 0-1.69L9.54 5.98C8.87 5.55 8 6.03 8 6.82z"/></svg>`,
        pause: `<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M8 19c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2s-2 .9-2 2v10c0 1.1.9 2 2 2zm6-12v10c0 1.1.9 2 2 2s2-.9 2-2V7c0-1.1-.9-2-2-2s-2 .9-2 2z"/></svg>`,
        rewind10: `<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 3.58 8 8 8s8-3.58 8-8-3.58-8-8-8z"/></svg>`,
        forward10: `<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M12 5V1l5 5-5 5V7c-3.31 0-6 2.69-6 6s2.69 6 6 6 6-2.69 6-6h2c0 4.42-3.58 8-8 8s-8-3.58-8-8 8-8 8-8z"/></svg>`,
        rewind: `<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 3.58 8 8 8s8-3.58 8-8-3.58-8-8-8z"/></svg>`,
        forward: `<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M12 5V1l5 5-5 5V7c-3.31 0-6 2.69-6 6s2.69 6 6 6 6-2.69 6-6h2c0 4.42-3.58 8-8 8s-8-3.58-8-8 8-8 8-8z"/></svg>`,
        volHigh:`<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z"/></svg>`,
        volMed: `<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M18.5 12c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM5 9v6h4l5 5V4L9 9H5z"/></svg>`,
        volLow: `<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M7 9v6h4l5 5V4L11 9H7z"/></svg>`,
        volMute:`<svg viewBox="0 0 24 24" fill="currentColor" width="100%" height="100%"><path d="M16.5 12c0-1.77-1.02-3.29-2.5-4.03v2.21l2.45 2.45c.03-.2.05-.41.05-.63zm2.5 0c0 .94-.2 1.82-.54 2.64l1.51 1.51C20.63 14.91 21 13.5 21 12c0-4.28-2.99-7.86-7-8.77v2.06c2.89.86 5 3.54 5 6.71zM4.27 3L3 4.27 7.73 9H3v6h4l5 5v-6.73l4.25 4.25c-.67.52-1.42.93-2.25 1.18v2.06c1.38-.31 2.63-.95 3.69-1.81L19.73 21 21 19.73l-9-9L4.27 3zM12 4L9.91 6.09 12 8.18V4z"/></svg>`,
        check:  `<svg viewBox="0 0 24 24" fill="currentColor" width="16" height="16"><path d="M9 16.2L4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4L9 16.2z"/></svg>`,
    };

    // Volume OSD (Single unified HUD for all volume changes)
    let volumeOsdTimer = null;
    const showVolumeOsd = (vol, isMutedState = null) => {
        const osd = document.getElementById('volumeOsd');
        const txt = document.getElementById('volumeOsdText');
        const icon = document.getElementById('volumeOsdIcon');
        const fill = document.getElementById('volumeOsdBarFill');
        if (!osd || !txt || !icon) return;
        
        const effectiveMuted = (isMutedState !== null) ? isMutedState : (isMuted || vol <= 0);
        const maxVol = (typeof isVolumeMaxOn !== 'undefined' && isVolumeMaxOn) ? 200 : 100;
        const clampedVol = Math.round(Math.max(0, Math.min(maxVol, vol)));
        
        txt.innerText = effectiveMuted ? 'Muted' : `${clampedVol}%`;
        if (fill) {
            const fillPct = Math.min(100, (clampedVol / maxVol) * 100);
            fill.style.width = effectiveMuted ? '0%' : `${fillPct}%`;
        }
        if (effectiveMuted) {
            icon.innerHTML = SVGS.volMute;
        } else if (clampedVol < 34) {
            icon.innerHTML = SVGS.volLow;
        } else if (clampedVol < 67) {
            icon.innerHTML = SVGS.volMed;
        } else {
            icon.innerHTML = SVGS.volHigh;
        }
        
        osd.classList.add('show');
        clearTimeout(volumeOsdTimer);
        volumeOsdTimer = setTimeout(() => { osd.classList.remove('show'); }, 1200);
    };
    window.showVolumeOsd = showVolumeOsd;

    // Action Feedback
    let feedbackTimer;
    const triggerActionFeedback = (svgHtml, align = 'center', text = '') => {
        const fb = document.getElementById('actionFeedback');
        const fbIcon = document.getElementById('actionFeedbackIcon');
        const fbText = document.getElementById('actionFeedbackText');
        const lc = document.getElementById('loadingContainer');
        if (fbIcon) fbIcon.innerHTML = svgHtml;
        if (fbText) {
            if (text) {
                fbText.textContent = text;
                fbText.style.display = 'block';
            } else {
                fbText.textContent = '';
                fbText.style.display = 'none';
            }
        }
        if (fb) {
            fb.classList.remove('animate');
            void fb.offsetWidth; // Force reflow
            
            if (align === 'left') {
                fb.style.left = '25%'; fb.style.top = '50%';
            } else if (align === 'right') {
                fb.style.left = '75%'; fb.style.top = '50%';
            } else {
                fb.style.left = '50%'; fb.style.top = '50%';
            }
            
            fb.classList.add('animate');
        }
        if (lc) lc.style.opacity = '0';
        clearTimeout(feedbackTimer);
        feedbackTimer = setTimeout(() => { 
            if (fb) fb.classList.remove('animate'); 
            if (lc) lc.style.opacity = '1';
        }, 500);
    };

    // Auto-hide Controls & Subtitle Clearance Engine
    window.userBaseSubPos = 100;
    window.currentAppliedSubPos = 100;
    let _cachedBottomBarHeight = 0;

    const updateSubtitleOffset = (controlsVisible, forceMeasure = false) => {
        const isAudio = (typeof isAudioStationActive !== 'undefined' && !!isAudioStationActive) ||
                        (typeof isAudioActive !== 'undefined' && !!isAudioActive) ||
                        (typeof isAudioMode !== 'undefined' && !!isAudioMode) ||
                        (document.body && document.body.classList.contains('audio-mode-active')) ||
                        (window.lastMeta && !!window.lastMeta.isAudioMode);
        if (isAudio) {
            return;
        }
        const basePos = (typeof window.userBaseSubPos === 'number' && !isNaN(window.userBaseSubPos)) ? window.userBaseSubPos : 100;
        let targetSubPos = basePos;
        if (controlsVisible) {
            if (forceMeasure || _cachedBottomBarHeight <= 0) {
                const bBar = document.getElementById('bottomBar');
                if (bBar && bBar.offsetHeight > 0) _cachedBottomBarHeight = bBar.offsetHeight;
            }
            const barHeight = _cachedBottomBarHeight > 0 ? _cachedBottomBarHeight : 124;
            const winH = (window.innerHeight > 0) ? window.innerHeight : 1080;
            // Calculate proportional percentage lift needed to clear the bottom controls dock plus 12px breathing margin
            const requiredLiftPx = barHeight + 12;
            const offsetPct = Math.min(28, Math.max(6, Math.round((requiredLiftPx / winH) * 100)));
            targetSubPos = Math.max(35, basePos - offsetPct);
        }
        if (window.currentAppliedSubPos !== targetSubPos) {
            window.currentAppliedSubPos = targetSubPos;
            send('setMpvProperty', 'sub-pos:' + targetSubPos);
        }
    };
    window.updateSubtitleOffset = updateSubtitleOffset;
    window.addEventListener('resize', () => { _cachedBottomBarHeight = 0; }, { passive: true });

    let hideTimer;
    let lastMouseX = -1;
    let lastMouseY = -1;
    let isHoveringControls = false;
    let _lastSentCursorState = null;
    let _lastCursorTarget = null;

    const resolveTargetCursorKind = (target) => {
        const body = document.body;
        if (!body) return 'default';
        if (body.classList.contains('hidden-controls') && !body.classList.contains('is-pip')) {
            return 'none';
        }
        if (!target || typeof target.closest !== 'function') {
            return 'default';
        }
        if (target.closest('input[type="text"], input[type="search"], textarea, [contenteditable]')) {
            return 'text';
        }
        if (target.closest('.pip-drag-handle')) {
            return 'grab';
        }
        if (target.closest('button, a, [role="button"], input[type="range"], input[type="checkbox"], select, .clickable, .source-item, .episode-item, .ep-card, .ctx-item, .panel-item, .chapter-item, .track-item, .speed-option, .aspect-option')) {
            return 'pointer';
        }
        return 'default';
    };

    const syncCursorState = (target = _lastCursorTarget) => {
        if (!window.__cs3TrackOverlayActivity) return;
        if (target !== undefined) {
            _lastCursorTarget = target;
        }
        const nextCursor = resolveTargetCursorKind(_lastCursorTarget);
        if (nextCursor !== _lastSentCursorState) {
            _lastSentCursorState = nextCursor;
            send('cursor_state', nextCursor);
        }
    };
    window.__syncCursorState = syncCursorState;

    // Do not hide controls if the user's mouse is actively resting on the top bar, bottom bar, or open panels
    document.querySelectorAll('.top-bar, .bottom-bar, .panel').forEach(el => {
        el.addEventListener('mouseenter', () => { isHoveringControls = true; clearTimeout(hideTimer); });
        el.addEventListener('mouseleave', () => { isHoveringControls = false; showControls(); });
    });
    
    const showControls = (e, forceHide = false) => {
        if (document.body.classList.contains('keyboard-seeking')) {
            return; // Never show full controls while keyboard seeking is active!
        }
        if (forceHide) {
            isHoveringControls = false;
        }
        if (e && e.type === 'mousemove') {
            if (!document.body.classList.contains('hidden-controls') && e.target && e.target !== _lastCursorTarget) {
                syncCursorState(e.target);
            }
            const dist = Math.hypot(e.clientX - lastMouseX, e.clientY - lastMouseY);
            if (dist < 3) {
                return; // Ignore synthesized mousemove where mouse didn't actually move
            }
            lastMouseX = e.clientX;
            lastMouseY = e.clientY;
        }
        const hoverTarget = (e && e.target) ? e.target : undefined;
        const pOverlay = document.getElementById('linkProbingOverlay');
        const isProbing = pOverlay && pOverlay.classList.contains('active');
        const wasHidden = document.body.classList.contains('hidden-controls') || overlay.classList.contains('hidden-controls');
        if (isProbing && !userDismissedProbing && !globalIsPlaying && currentPosMs <= 50) {
            clearTimeout(hideTimer);
            document.body.classList.remove('hidden-controls');
            syncCursorState(hoverTarget);
            if (wasHidden) updateSubtitleOffset(true);
            return;
        }
        if (overlay.style.opacity === '0' && videoEndedOverlay.style.display !== 'flex') {
            overlay.style.opacity = '';
        }
        overlay.classList.remove('hidden-controls');
        overlay.classList.remove('hide-main-ui');
        document.body.classList.remove('hidden-controls');
        syncCursorState(hoverTarget);
        if (wasHidden) updateSubtitleOffset(true);
        const sBtn = document.getElementById('skipBtn');
        if (sBtn) {
            sBtn.classList.remove('idle-faded');
            window._skipBtnActiveSince = Date.now();
        }
        clearTimeout(hideTimer);
        if (!globalIsPlaying && pauseInfoMode !== 'immediate' && pauseInfoMode !== 'off') {
            hidePauseInfoOverlay();
            schedulePauseInfoOverlay();
        }
        if (!isMenuOpen && !isSeeking && (forceHide || !isHoveringControls)) {
            hideTimer = setTimeout(() => {
                if (!isHoveringControls && !isSeeking && !isMenuOpen) {
                    overlay.classList.add('hidden-controls');
                    document.body.classList.add('hidden-controls');
                    syncCursorState();
                    updateSubtitleOffset(false);
                }
            }, 3500);
        }
    };
    window.showControls = showControls;
    window.onNativeKeyActivity = (isSeeking = false) => {
        isHoveringControls = false;
        if (document.body.classList.contains('hidden-controls')) {
            if (isSeeking) {
                triggerKeyboardSeekingHud();
            }
            return;
        }
        showControls(null, true);
    };
    window.triggerSeekFeedback = (dir) => {
        const seekStep = window.seekDurationMs || 10000;
        const delta = (dir === 'left' ? -seekStep : seekStep);
        const absSeconds = Math.round(Math.abs(cumulativeSeekMs || delta) / 1000);
        const seekText = (dir === 'left' ? `-${absSeconds}s` : `+${absSeconds}s`);
        if (dir === 'left') {
            triggerActionFeedback(SVGS.rewind10, 'left', seekText);
        } else if (dir === 'right') {
            triggerActionFeedback(SVGS.forward10, 'right', seekText);
        }
        if (document.body.classList.contains('hidden-controls')) {
            triggerKeyboardSeekingHud();
        }
    };

    const triggerMouseSideSeek = (dir) => {
        const seekMs = window.seekDurationMs || 10000;
        doRelativeSeek(dir < 0 ? -seekMs : seekMs);
    };
    window.__cs3MouseSideSeek = triggerMouseSideSeek;

    const consumeSideMouseEvent = (e) => {
        if (e.button === 3 || e.button === 4) {
            e.preventDefault();
            e.stopPropagation();
            return true;
        }
        return false;
    };

    window.addEventListener('pointerdown', (e) => {
        if (e.button === 3) {
            // Mouse 4 (Back) -> Relative seek backward
            e.preventDefault();
            e.stopPropagation();
            triggerMouseSideSeek(-1);
        } else if (e.button === 4) {
            // Mouse 5 (Forward) -> Relative seek forward
            e.preventDefault();
            e.stopPropagation();
            triggerMouseSideSeek(1);
        }
    }, true);
    window.addEventListener('pointerup', consumeSideMouseEvent, true);
    window.addEventListener('mousedown', consumeSideMouseEvent, true);
    window.addEventListener('mouseup', consumeSideMouseEvent, true);
    window.addEventListener('auxclick', consumeSideMouseEvent, true);

    document.addEventListener('mousemove', showControls);

    // Throttled User Interaction for continuous autoplay/sleep timer resets (every 5s max)
    let _lastUserInteractionSent = 0;
    const notifyUserInteraction = () => {
        const now = Date.now();
        if (now - _lastUserInteractionSent > 5000) {
            _lastUserInteractionSent = now;
            send('userInteraction');
        }
    };
    document.addEventListener('mousemove', notifyUserInteraction);
    document.addEventListener('keydown', notifyUserInteraction);
    document.addEventListener('pointerdown', notifyUserInteraction);
    
    // Global Focus Lock Prevention: Never allow buttons, sliders, or panels to trap keyboard focus.
    // Use capture phase (true) so it executes before any stopPropagation() in child elements.
    document.addEventListener('focusin', (e) => {
        if (!e.target.closest('input[type="text"], input[type="search"], textarea, [contenteditable]')) {
            if (e.target instanceof HTMLElement) {
                e.target.blur();
            }
        }
    }, true);

    document.addEventListener('pointerdown', (e) => {
        if (!e.target.closest('input[type="text"], input[type="search"], textarea, [contenteditable]')) {
            if (document.activeElement && document.activeElement instanceof HTMLElement && document.activeElement !== document.body) {
                document.activeElement.blur();
            }
        }
    }, true);

    document.addEventListener('click', e => {
        // Blur active element so buttons don't retain focus when UI hides
        if (!e.target.closest('input[type="text"], input[type="search"], textarea, [contenteditable]') && document.activeElement instanceof HTMLElement) {
            document.activeElement.blur();
        }
        showControls(e);
    });
    
    let keyboardSeekingTimer = null;
    function triggerKeyboardSeekingHud() {
        if (keyboardSeekingTimer) {
            clearTimeout(keyboardSeekingTimer);
            keyboardSeekingTimer = null;
        }
        document.body.classList.add('keyboard-seeking');
        keyboardSeekingTimer = setTimeout(() => {
            document.body.classList.remove('keyboard-seeking');
            keyboardSeekingTimer = null;
        }, 1400);
    }
    window.triggerKeyboardSeekingHud = triggerKeyboardSeekingHud;

    document.addEventListener('keydown', (e) => {
        isHoveringControls = false;
        // Never flash full UI on keyboard shortcut actions when controls are hidden
        if (document.body.classList.contains('hidden-controls')) {
            const isSeekKey = e.code === 'ArrowLeft' || e.code === 'ArrowRight' || e.code === 'KeyJ' || e.code === 'KeyL' || (!e.ctrlKey && !e.altKey && !e.metaKey && e.key >= '0' && e.key <= '9');
            if (isSeekKey) {
                triggerKeyboardSeekingHud();
            }
            return;
        }
        showControls(e, true);
    });

    // Panel Management
    let _returnToPanelId = null;
    const syncPanelBackButtons = () => {
        const subsBack = document.getElementById('subsBackBtn');
        const settingsBack = document.getElementById('settingsBackBtn');
        const showSubsBack = _returnToPanelId === 'audioSubsPopover';
        const showSettingsBack = _returnToPanelId === 'audioSubsPopover';
        if (subsBack) subsBack.style.display = showSubsBack ? 'inline-flex' : 'none';
        if (settingsBack) settingsBack.style.display = showSettingsBack ? 'inline-flex' : 'none';
    };

    const closeAllPanels = () => {
        panels.forEach(id => document.getElementById(id)?.classList.remove('open'));
        document.getElementById('playerModalBackdrop')?.classList.remove('active');
        document.getElementById('qualityServerBtn')?.classList.remove('active');
        document.getElementById('audioSubsBtn')?.classList.remove('active');
        document.getElementById('chaptersBtn')?.classList.remove('active');
        document.getElementById('speedBtn')?.classList.remove('active');
        document.getElementById('aspectBtn')?.classList.remove('active');
        if (typeof switchToSubTracksView === 'function') switchToSubTracksView();
        _returnToPanelId = null;
        syncPanelBackButtons();
        isMenuOpen = false;
        document.body.classList.remove('panel-open');
        document.body.classList.remove('subs-panel-open');
        showControls();
        evaluateResumeOverlay();
    };
    // Expose on window so inline onclick="closeAllPanels()" attributes work
    window.closeAllPanels = closeAllPanels;
    const isServersViewOpen = () => {
        const popover = document.getElementById('qualityServerPopover');
        const legacyPanel = document.getElementById('serversPanel');
        return Boolean(
            (popover && popover.classList.contains('open')) ||
            (legacyPanel && legacyPanel.classList.contains('open'))
        );
    };

    const flushDirtyServersList = () => {
        if (_serversListDirty && typeof renderFilteredServers === 'function') {
            _serversListDirty = false;
            renderFilteredServers();
        }
    };

    const togglePanel = (id, returnToPanelId = null) => {
        const el = document.getElementById(id);
        if (!el) return;
        const wasOpen = el.classList.contains('open');
        closeAllPanels();
        if (!wasOpen) {
            _returnToPanelId = returnToPanelId || null;
            syncPanelBackButtons();
            el.classList.add('open');
            document.getElementById('playerModalBackdrop')?.classList.add('active');
            isMenuOpen = true;
            document.body.classList.add('panel-open');
            if (id === 'subsPanel') {
                document.body.classList.add('subs-panel-open');
                if (typeof window.updateSubtitlePreview === 'function') window.updateSubtitlePreview();
            }
            if (resumeOverlay) resumeOverlay.style.display = 'none';
            const sBtn = document.getElementById('skipBtn');
            if (sBtn) sBtn.style.display = 'none';
            if (id === 'qualityServerPopover') {
                document.getElementById('qualityServerBtn')?.classList.add('active');
                flushDirtyServersList();
            } else if (id === 'audioSubsPopover') {
                document.getElementById('audioSubsBtn')?.classList.add('active');
            } else if (id === 'chaptersPanel') {
                document.getElementById('chaptersBtn')?.classList.add('active');
            } else if (id === 'speedPanel') {
                document.getElementById('speedBtn')?.classList.add('active');
            } else if (id === 'aspectPanel') {
                document.getElementById('aspectBtn')?.classList.add('active');

            } else if (id === 'episodesPanel') {
                if (typeof renderFilteredEpisodes === 'function' && typeof currentSelectedSeason !== 'undefined') {
                    renderFilteredEpisodes(currentSelectedSeason, typeof currentSelectedChunk !== 'undefined' ? currentSelectedChunk : -1, true);
                }
            } else if (id === 'serversPanel') {
                flushDirtyServersList();
            }
        }
    };
    // Expose so inline onclick and context menu items can call it
    window.togglePanel = togglePanel;
    panels.forEach(id => {
        const panel = document.getElementById(id);
        panel?.addEventListener('click', e => e.stopPropagation());
    });

    // Close buttons
    document.getElementById('closeEpisodesBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeChaptersBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeServersBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeSubsBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeSettingsBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeQualityBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeAudioBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeSpeedBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeSleepTimerBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });
    document.getElementById('closeAspectBtn')?.addEventListener('click', e => { e.stopPropagation(); closeAllPanels(); });

    // Season Dropdown Selector Change Event
    seasonSelect?.addEventListener('change', e => {
        renderFilteredEpisodes(parseInt(e.target.value));
    });

    // Resume Floating Pill
    const btnStartOverElem = document.getElementById('btnStartOver');
    if (btnStartOverElem) {
        btnStartOverElem.addEventListener('click', (e) => {
            if (e) { e.preventDefault(); e.stopPropagation(); }
            dismissResumeOverlay();
            pendingResumeMs = 0;
            send('seekTo', 0);
            send('play');
            triggerActionFeedback(SVGS.rewind10, 'center');
            showControls();
        });
    }
    const btnDismissResumeElem = document.getElementById('btnDismissResume');
    if (btnDismissResumeElem) {
        btnDismissResumeElem.addEventListener('click', (e) => {
            if (e) { e.preventDefault(); e.stopPropagation(); }
            dismissResumeOverlay();
            showControls();
        });
    }

    // Seek Bar
    seekBar.addEventListener('mousedown', () => { 
        if (window.isLiveStream || durationMs <= 0) return;
        isSeeking = true; 
    });
    seekBar.addEventListener('input', e => {
        if (window.isLiveStream || durationMs <= 0) return;
        let pct = e.target.value / 10;
        pct = Math.max(0, Math.min(100, pct));
        seekFill.style.width = `${pct}%`;
        currentPosMs = (pct / 100) * durationMs;
        const curSeekStr = fmt(currentPosMs);
        const totSeekStr = fmt(durationMs);
        if (timeDisplay) timeDisplay.innerText = `${curSeekStr} / ${totSeekStr}`;
        if (timeElapsed) timeElapsed.innerText = curSeekStr;
        if (timeDuration) timeDuration.innerText = totSeekStr;
    });
    seekBar.addEventListener('mouseup', e => {
        if (window.isLiveStream || durationMs <= 0) {
            // Live stream or unknown duration. Ignore seek!
            isSeeking = false;
            return;
        }
        let pct = e.target.value / 10;
        pct = Math.max(0, Math.min(100, pct));
        const targetMs = Math.round((pct / 100) * durationMs);
        currentPosMs = targetMs;
        send('seekTo', targetMs);
        // Hold the lock — release via incoming state update, not a timer
        clearTimeout(seekLockTimer);
        seekLockTimer = setTimeout(() => { isSeeking = false; }, 800);
    });
    seekBar.addEventListener('change', () => {
        // Fallback release if mouseup didn't fire (e.g. touch or drag-out)
        if (!window.isLiveStream && durationMs > 0) {
            clearTimeout(seekLockTimer);
            seekLockTimer = setTimeout(() => { isSeeking = false; }, 1500);
        }
    });

    // Live Badge Click -> Jump to live broadcast edge
    document.getElementById('liveBadge')?.addEventListener('click', (e) => {
        if (e) { e.preventDefault(); e.stopPropagation(); }
        send('seekLive');
        if (typeof triggerActionFeedback === 'function') triggerActionFeedback('LIVE', 'center');
    });

    // Volume & Mute Visuals Synchronization
    const updateVolumeTrack = (val) => {
        const maxVol = (typeof isVolumeMaxOn !== 'undefined' && isVolumeMaxOn) ? 200 : 100;
        const pct = Math.max(0, Math.min(100, (val / maxVol) * 100));
        volumeBar.style.setProperty('--vol-pct', pct + '%');
        const pipVolFill = document.getElementById('pipVolumeFill');
        if (pipVolFill) pipVolFill.style.height = pct + '%';
        if (typeof window.updatePipVolumeUI === 'function') {
            window.updatePipVolumeUI(val, isMuted);
        }
    };

    const applyMuteVisuals = (muted) => {
        isMuted = muted;
        updateMuteIcon();
        const displayVal = muted ? 0 : currentVolume;
        volumeBar.value = displayVal;
        updateVolumeTrack(displayVal);
    };

    updateVolumeTrack(100); // Initialize

    volumeBar.addEventListener('input', e => {
        const maxVol = (typeof isVolumeMaxOn !== 'undefined' && isVolumeMaxOn) ? 200 : 100;
        const v = Math.max(0, Math.min(maxVol, parseInt(e.target.value) || 0));
        currentVolume = v;
        if (isMuted && v > 0) {
            isMuted = false;
            send('toggleMute');
        }
        updateMuteIcon();
        updateVolumeTrack(v);
        send('setVolume', v);
        showVolumeOsd(v, isMuted);
    });

    const volGroupElem = document.querySelector('.vol-group');
    volumeBar.addEventListener('mousedown', () => volGroupElem?.classList.add('is-dragging'));
    window.addEventListener('mouseup', () => volGroupElem?.classList.remove('is-dragging'));

    document.addEventListener('wheel', e => {
        const isCtxOpen = ctxMenu && ctxMenu.style.display === 'block';
        if (isMenuOpen || isCtxOpen || (e.target && e.target.closest('#contextMenuOverlay'))) return;

        let newVol = currentVolume;
        const maxVol = (typeof isVolumeMaxOn !== 'undefined' && isVolumeMaxOn) ? 200 : 100;
        // Scroll up increases volume, scroll down decreases
        if (e.deltaY < 0) {
            newVol = Math.min(maxVol, newVol + 5);
        } else if (e.deltaY > 0) {
            newVol = Math.max(0, newVol - 5);
        }

        if (newVol !== currentVolume) {
            currentVolume = newVol;
            if (isMuted && newVol > 0) {
                isMuted = false;
                send('toggleMute');
            }
            applyMuteVisuals(isMuted);
            send('setVolume', newVol);
            showVolumeOsd(newVol, isMuted);
        }
    });

    // Mute Icon
    const updateMuteIcon = () => {
        const w1 = document.getElementById('volWave1');
        const w2 = document.getElementById('volWave2');
        const w3 = document.getElementById('volWave3');
        const cross = document.getElementById('volCross');
        if (!w1 || !w2 || !w3 || !cross) return;

        if (isMuted || currentVolume === 0) {
            w1.style.opacity = '0'; w1.style.transform = 'scale(0.5)';
            w2.style.opacity = '0'; w2.style.transform = 'scale(0.5)';
            w3.style.opacity = '0'; w3.style.transform = 'scale(0.5)';
            cross.style.opacity = '1'; cross.style.transform = 'scale(1)';
        } else {
            cross.style.opacity = '0'; cross.style.transform = 'scale(0.5)';
            w1.style.opacity = '1'; w1.style.transform = 'scale(1)';

            if (currentVolume < 33) {
                w2.style.opacity = '0'; w2.style.transform = 'scale(0.8)';
                w3.style.opacity = '0'; w3.style.transform = 'scale(0.8)';
            } else if (currentVolume < 66) {
                w2.style.opacity = '1'; w2.style.transform = 'scale(1)';
                w3.style.opacity = '0'; w3.style.transform = 'scale(0.8)';
            } else {
                w2.style.opacity = '1'; w2.style.transform = 'scale(1)';
                w3.style.opacity = '1'; w3.style.transform = 'scale(1)';
            }
        }
    };

    // Cumulative seek tracking state
    let cumulativeSeekMs = 0;
    let cumulativeSeekTimer = null;
    let lastSeekSign = 0;

    // Helper: seek relative
    const doRelativeSeek = (deltaMs) => {
        if (durationMs <= 0) return; // Prevent relative seek on live/unknown duration
        isSeeking = true;
        currentPosMs = Math.max(0, Math.min(durationMs || Infinity, currentPosMs + deltaMs));
        let pct = 0;
        if (durationMs > 0) {
            pct = (currentPosMs / durationMs) * 100;
            pct = Math.max(0, Math.min(100, pct));
            seekFill.style.width = `${pct}%`;
            seekBar.value = pct * 10;
        }
        const curStr = fmt(currentPosMs);
        const totStr = fmt(durationMs);
        const timeFormatted = `${curStr} / ${totStr}`;
        if (timeDisplay) timeDisplay.innerText = timeFormatted;
        if (timeElapsed) timeElapsed.innerText = curStr;
        if (timeDuration) timeDuration.innerText = totStr;

        const currentSign = Math.sign(deltaMs);
        if (lastSeekSign !== currentSign) {
            cumulativeSeekMs = deltaMs;
            lastSeekSign = currentSign;
        } else {
            cumulativeSeekMs += deltaMs;
        }
        if (cumulativeSeekTimer) {
            clearTimeout(cumulativeSeekTimer);
        }
        cumulativeSeekTimer = setTimeout(() => {
            cumulativeSeekMs = 0;
            lastSeekSign = 0;
            cumulativeSeekTimer = null;
        }, 850);

        const absSeconds = Math.round(Math.abs(cumulativeSeekMs) / 1000);
        const seekText = (cumulativeSeekMs < 0 ? `-${absSeconds}s` : `+${absSeconds}s`);
        const timeBadge = document.getElementById('seekingTimeBadge');
        if (timeBadge) {
            timeBadge.innerText = timeFormatted;
        }
        if (document.body.classList.contains('hidden-controls')) {
            triggerKeyboardSeekingHud();
        }

        if (deltaMs < 0) {
            triggerActionFeedback(SVGS.rewind10, 'left', seekText);
        } else if (deltaMs > 0) {
            triggerActionFeedback(SVGS.forward10, 'right', seekText);
        }
        send('seekBy', deltaMs);
        clearTimeout(seekLockTimer);
        seekLockTimer = setTimeout(() => { isSeeking = false; }, 800);
    };
    window.__resetSeekLock = () => {
        clearTimeout(seekLockTimer);
        isSeeking = false;
    };

    // Backend Messages
    const updateAudioPlayPauseIcon = () => {
        const audioPlayPauseBtn = document.getElementById('audioStationPlayPauseBtn');
        if (audioPlayPauseBtn) {
            const playIcon = audioPlayPauseBtn.querySelector('.audio-play-icon');
            const pauseIcon = audioPlayPauseBtn.querySelector('.audio-pause-icon');
            if (playIcon && pauseIcon) {
                playIcon.style.display = globalIsPlaying ? 'none' : 'block';
                pauseIcon.style.display = globalIsPlaying ? 'block' : 'none';
            }
        }
    };
    window.updateAudioPlayPauseIcon = updateAudioPlayPauseIcon;

    const forceShowLoading = () => {
        if (globalIsPlaying) {
            isCurrentlyLoading = true;
            clearTimeout(loadingTimer);
            loadingContainer.classList.add('show');
        }
    };

    let lastRenderedSeekPct = -1;
    let lastRenderedBufferPct = -1;
    let playbackPositionPending = false;

    function updateAudioTimeline(bufferMs) {
        const audioCur = document.getElementById('audioCurrentTime');
        const audioTot = document.getElementById('audioTotalDuration');
        const audioScrubProg = document.getElementById('audioScrubProgress');
        const audioScrubBuf = document.getElementById('audioScrubBuffered');
        if (!isAudioScrubbing) {
            const curStr = fmt(currentPosMs);
            const totStr = fmt(durationMs);
            if (audioCur && audioCur.textContent !== curStr) audioCur.textContent = curStr;
            if (audioTot && audioTot.textContent !== totStr) audioTot.textContent = totStr;
            if (audioScrubProg && durationMs > 0) {
                const ratio = Math.max(0, Math.min(1, currentPosMs / durationMs));
                audioScrubProg.style.width = `${ratio * 100}%`;
                lastRenderedWaveformPct = ratio;
                if (!globalIsPlaying) renderAudioWaveform(ratio);
            }
        }
        if (audioScrubBuf && durationMs > 0 && typeof bufferMs === 'number') {
            const bufPct = Math.max(0, Math.min(100, (bufferMs / durationMs) * 100));
            audioScrubBuf.style.width = `${bufPct}%`;
        }
        updateSyncedLyrics(currentPosMs);
    }

    const updateClockDisplay = () => {
        const endTimeContainer = document.getElementById('endTimeContainer');
        const clockSegment = document.getElementById('clockSegment');
        const clockValue = document.getElementById('clockValue');
        const timeDivider1 = document.getElementById('timeDivider1') || document.getElementById('timeDivider');
        const endTimeSegment = document.getElementById('endTimeSegment');
        const endTimeValue = document.getElementById('endTimeValue');
        const timeDivider2 = document.getElementById('timeDivider2');
        const serverQualitySegment = document.getElementById('serverQualitySegment');
        const serverQualityValue = document.getElementById('serverQualityValue');

        const showEndTime = document.getElementById('btnToggleEndTime')?.classList.contains('active') ?? false;
        const showClock = document.getElementById('btnToggleClock')?.classList.contains('active') ?? false;
        const showServerQuality = document.getElementById('btnToggleServerQuality')?.classList.contains('active') ?? false;

        if (!endTimeContainer) return;

        const setDisplay = (element, display) => {
            if (element && element.style.display !== display) element.style.display = display;
        };

        let hasClock = false;
        let hasEnd = false;

        if (showClock && clockSegment && clockValue) {
            const clockStr = new Date().toLocaleTimeString([], {hour: 'numeric', minute:'2-digit', hour12: true});
            if (clockValue.textContent !== clockStr) clockValue.textContent = clockStr;
            setDisplay(clockSegment, 'inline-flex');
            hasClock = true;
        } else if (clockSegment) {
            setDisplay(clockSegment, 'none');
        }

        if (showEndTime && durationMs > 0 && currentPosMs < durationMs && endTimeSegment && endTimeValue) {
            let currentSpeed = window.currentSpeed || 1.0;

            const holdSpeedHud = document.getElementById('holdSpeedHud');
            if (holdSpeedHud && holdSpeedHud.classList.contains('show')) {
                const hudText = document.getElementById('holdSpeedHudText')?.textContent || "";
                if (hudText.includes('0.5x')) currentSpeed = 0.5;
                else if (hudText.includes('2x')) currentSpeed = 2.0;
            }

            const msLeft = (durationMs - currentPosMs) / currentSpeed;
            const endStr = new Date(Date.now() + msLeft).toLocaleTimeString([], {hour: 'numeric', minute:'2-digit', hour12: true});
            if (endTimeValue.textContent !== endStr) endTimeValue.textContent = endStr;
            setDisplay(endTimeSegment, 'inline-flex');
            hasEnd = true;
        } else if (endTimeSegment) {
            setDisplay(endTimeSegment, 'none');
        }

        if (showServerQuality && serverQualitySegment && serverQualityValue) {
            const meta = window.lastMeta;
            const links = (meta && meta.links) || [];
            const currIdx = typeof currentLinkIndex === 'number' && currentLinkIndex >= 0 ? currentLinkIndex : 0;
            const activeLink = links[currIdx] || links.find(l => l.isActive);

            const siteName = (activeLink && activeLink.source) ? activeLink.source.trim() : '';
            const rawName = activeLink ? (activeLink.name || '') : '';

            let cleanSource = siteName;
            if (!cleanSource && rawName) {
                let firstLine = rawName.split(/\r?\n/)[0].trim();
                firstLine = firstLine.replace(/[\p{Extended_Pictographic}\u{1F300}-\u{1F9FF}\u{2600}-\u{26FF}\u{2700}-\u{27BF}]/gu, '').trim();
                const bracketMatch = firstLine.match(/\[([^\]]+)\]/);
                if (bracketMatch) {
                    const candidate = bracketMatch[1].trim();
                    if (!/\b(2160p|4k|1440p|1080p|720p|480p|360p|hdr|dv|remux|bluray|web-?dl|web-?rip)\b/i.test(candidate)) {
                        cleanSource = candidate;
                    }
                }
                if (!cleanSource) {
                    let s = firstLine.replace(/\.[a-z0-9]{2,4}$/i, '');
                    s = s.replace(/\b(2160p|4k|uhd|1440p|1080p|fhd|720p|hd|480p|360p|sd)\b/gi, '');
                    s = s.replace(/\b(remux|bluray|blu-ray|bdrip|brrip|web-?dl|web-?rip|camrip|cam|telesync|hdts|hdrip|dvdrip)\b/gi, '');
                    s = s.replace(/\b(hdr10\+|hdr10|hdr|dolby[\s._-]?vision|dv|dovi)\b/gi, '');
                    s = s.replace(/\b(x265|h265|hevc|x264|h264|avc|av1|prores|10bit|10-bit)\b/gi, '');
                    s = s.replace(/\b(atmos|truehd|dts-?hd|dts:x|dts|ddp5\.1|dd\+5\.1|dd5\.1|eac3|ac3|flac|aac|opus)\b/gi, '');
                    s = s.replace(/[._]/g, ' ');
                    s = s.replace(/\[\s*\]|\(\s*\)/g, '').replace(/[\s\-_•/·:]+$/g, '').replace(/^[\s\-_•/·:]+/g, '').replace(/\s{2,}/g, ' ').trim();
                    if (s.length > 0 && s.length <= 24) cleanSource = s;
                }
            }
            if (!cleanSource && activeLink) {
                cleanSource = `Source ${currIdx + 1}`;
            }

            let qualityStr = '';
            const declaredQuality = (activeLink && typeof activeLink.quality === 'number' && activeLink.quality > 0 && activeLink.quality !== 400)
                ? activeLink.quality
                : 0;

            if (declaredQuality > 0) {
                qualityStr = declaredQuality >= 2160 ? '4K' : `${declaredQuality}p`;
            } else if (rawName) {
                const qMatch = rawName.match(/\b(2160p|4k|1440p|1080p|720p|480p|360p)\b/i);
                if (qMatch) {
                    qualityStr = qMatch[1].toLowerCase() === '4k' ? '4K' : qMatch[1].toLowerCase();
                }
            }

            if (!qualityStr && meta && meta.resolution) {
                qualityStr = formatStandardQualityLabel(meta.resolution, '');
            }

            if ((!qualityStr || qualityStr === 'Auto') && lastKnownQualityLabel && lastKnownQualityLabel !== 'Auto') {
                qualityStr = lastKnownQualityLabel;
            }

            if (!qualityStr) qualityStr = 'Auto';

            const rawEffectiveSize = (activeLink && activeLink.size) || (activeLink && activeLink.isActive && window.currentFileSize) || window.currentFileSize || '';
            const sizeVal = parseFloat(String(rawEffectiveSize || '').replace(/[^\d.]/g, ''));
            const effectiveSize = (!isNaN(sizeVal) && sizeVal > 0) ? String(rawEffectiveSize).trim() : '';

            let hdrTag = '';
            if (rawName) {
                if (/\b(dv|dolby[\s._-]?vision)\b/i.test(rawName)) {
                    hdrTag = 'DV';
                } else if (/\b(hdr10\+|hdr10plus)\b/i.test(rawName)) {
                    hdrTag = 'HDR10+';
                } else if (/\b(hdr10|hdr)\b/i.test(rawName)) {
                    hdrTag = 'HDR';
                }
            }

            let chipsHtml = '';
            if (cleanSource) {
                chipsHtml += `<span>${escapeHtml(cleanSource)}</span>`;
            }
            if (qualityStr && qualityStr !== 'Auto') {
                chipsHtml += `<span class="quality-badge-chip">${escapeHtml(qualityStr)}</span>`;
            }
            if (hdrTag) {
                chipsHtml += `<span class="quality-badge-chip quality-badge-gold">${escapeHtml(hdrTag)}</span>`;
            }
            if (effectiveSize) {
                chipsHtml += `<span style="opacity: 0.65;">• ${escapeHtml(effectiveSize)}</span>`;
            }
            if (!chipsHtml) {
                chipsHtml = `<span>Auto</span>`;
            }

            if (serverQualityValue.innerHTML !== chipsHtml) serverQualityValue.innerHTML = chipsHtml;
            setDisplay(serverQualitySegment, 'inline-flex');
        } else if (serverQualitySegment) {
            setDisplay(serverQualitySegment, 'none');
        }

        if (timeDivider1) {
            setDisplay(timeDivider1, (hasClock && hasEnd) ? 'block' : 'none');
        }
        if (timeDivider2) {
            setDisplay(timeDivider2, 'none');
        }

        if (hasClock || hasEnd) {
            setDisplay(endTimeContainer, 'inline-flex');
        } else {
            setDisplay(endTimeContainer, 'none');
        }
    };
    window.updateClockDisplay = updateClockDisplay;

    const handleStateUpdate = (s) => {
        playbackPositionPending = s.isSeeking === true || s.eofReached === true;
        const hasConfirmedPosition = !playbackPositionPending && typeof s.positionMs === 'number';
        if (typeof s.durationMs === 'number' && s.durationMs > 0 && s.durationMs !== durationMs) {
            durationMs = s.durationMs;
            renderSeekbarChapters(_cachedChapters, _cachedSkipIntervals);
        } else if (typeof s.durationMs === 'number') {
            durationMs = s.durationMs;
        }
        const incomingPos = (typeof s.positionMs === 'number') ? s.positionMs : currentPosMs;

        if (isSeeking && hasConfirmedPosition) {
            // While seeking, ignore MPV position updates (they lag behind)
            // But if MPV sends a position close to what we requested, release the lock
            if (Math.abs(incomingPos - currentPosMs) < 2000 && incomingPos >= 0) {
                clearTimeout(seekLockTimer);
                isSeeking = false;
                currentPosMs = incomingPos;
                if (durationMs > 0) {
                    let pct = (currentPosMs / durationMs) * 100;
                    pct = Math.max(0, Math.min(100, pct));
                    lastRenderedSeekPct = pct;
                    seekFill.style.width = `${pct}%`;
                    seekBar.value = pct * 10;
                    const pipProg = document.getElementById('pipProgressFill');
                    if (pipProg && !window.isPipSeeking) pipProg.style.width = `${pct}%`;
                    const pipThumb = document.getElementById('pipSeekThumb');
                    if (pipThumb && !window.isPipSeeking) pipThumb.style.left = `${pct}%`;
                    
                    if (typeof s.bufferMs === 'number') {
                        let bufPct = (s.bufferMs / durationMs) * 100;
                        bufPct = Math.max(0, Math.min(100, bufPct));
                        lastRenderedBufferPct = bufPct;
                        seekBuffer.style.width = `${bufPct}%`;
                        const pipBuf = document.getElementById('pipBufferFill');
                        if (pipBuf) pipBuf.style.width = `${bufPct}%`;
                    }
                }
            }
            // Otherwise keep ignoring (MPV is still catching up)
        } else if (!isSeeking && hasConfirmedPosition) {
            currentPosMs = incomingPos;
            if (durationMs > 0) {
                let pct = (currentPosMs / durationMs) * 100;
                pct = Math.max(0, Math.min(100, pct));
                if (Math.abs(pct - lastRenderedSeekPct) >= 0.05) {
                    lastRenderedSeekPct = pct;
                    seekFill.style.width = `${pct}%`;
                    seekBar.value = pct * 10;
                    const pipProg = document.getElementById('pipProgressFill');
                    if (pipProg && !window.isPipSeeking) pipProg.style.width = `${pct}%`;
                    const pipThumb = document.getElementById('pipSeekThumb');
                    if (pipThumb && !window.isPipSeeking) pipThumb.style.left = `${pct}%`;
                    const epPanel = document.getElementById('episodesPanel');
                    if (epPanel && epPanel.classList.contains('open')) {
                        const activeEpProg = epPanel.querySelector('.ep-row-desk.active .ep-row-prog-fill, .ep-card-desk.active .ep-card-prog-fill');
                        if (activeEpProg) {
                            activeEpProg.style.width = `${pct}%`;
                            if (pct < 85) {
                                activeEpProg.classList.remove('completed');
                            } else {
                                activeEpProg.classList.add('completed');
                            }
                        }
                    }
                }
                
                if (typeof s.bufferMs === 'number') {
                    window._latestStateBufferMs = s.bufferMs;
                    let bufPct = (s.bufferMs / durationMs) * 100;
                    bufPct = Math.max(0, Math.min(100, bufPct));
                    if (Math.abs(bufPct - lastRenderedBufferPct) >= 0.1) {
                        lastRenderedBufferPct = bufPct;
                        seekBuffer.style.width = `${bufPct}%`;
                        const pipBuf = document.getElementById('pipBufferFill');
                        if (pipBuf) pipBuf.style.width = `${bufPct}%`;
                    }
                }
            }
        }
        if (typeof s.bufferMs === 'number') {
            window._latestStateBufferMs = s.bufferMs;
            const bufAheadSec = Math.max(0, (s.bufferMs - incomingPos) / 1000);
            if (!window.hasDismissedInitialProbing && bufAheadSec > 0.05) {
                const prevSec = _probingBufferedSec;
                const prevTextKey = `${_probingLivePhase}:${prevSec.toFixed(1)}`;
                _probingBufferedSec = Math.max(_probingBufferedSec, bufAheadSec);
                const nextTextKey = `buffering:${_probingBufferedSec.toFixed(1)}`;
                const pOverlay = document.getElementById('linkProbingOverlay');
                if (pOverlay && pOverlay.classList.contains('active') && !pOverlay.classList.contains('dismissing')) {
                    if (_probingLivePhase !== 'exhausted') {
                        if (prevTextKey !== nextTextKey) {
                            _probingLivePhase = 'buffering';
                            _probingPacerCurrentPhase = 'buffering';
                            renderProbingStatus();
                        } else if (_probingBufferedSec - prevSec >= 0.02) {
                            _probingLivePhase = 'buffering';
                            syncProbingWaveBar();
                        }
                    }
                }
            }
        }
        if (window.isLiveStream) {
            const liveFormatted = currentPosMs > 0 ? `${fmt(currentPosMs)}` : 'LIVE';
            if (timeElapsed && timeElapsed.textContent !== liveFormatted) { timeElapsed.textContent = liveFormatted; }
            if (timeDuration && timeDuration.textContent !== 'LIVE') { timeDuration.textContent = 'LIVE'; }
            if (timeDisplay && timeDisplay.textContent !== liveFormatted) {
                timeDisplay.textContent = liveFormatted;
            }
        } else {
            const curT = fmt(currentPosMs);
            const totT = fmt(durationMs);
            const timeFormatted = `${curT} / ${totT}`;
            if (timeElapsed && timeElapsed.textContent !== curT) { timeElapsed.textContent = curT; }
            if (timeDuration && timeDuration.textContent !== totT) { timeDuration.textContent = totT; }
            if (timeDisplay && timeDisplay.textContent !== timeFormatted) {
                timeDisplay.textContent = timeFormatted;
            }
        }
        const pipTime = document.getElementById('pipTimeDisplay');
        if (pipTime && !window.isPipSeeking) {
            const pipFormatted = window.isLiveStream ? (currentPosMs > 0 ? fmt(currentPosMs) : 'LIVE') : `${fmt(currentPosMs)} / ${fmt(durationMs)}`;
            if (pipTime.textContent !== pipFormatted) pipTime.textContent = pipFormatted;
        }
        if (document.body.classList.contains('audio-mode-active')) updateAudioTimeline(s.bufferMs);

        // Update active chapter in real time
        if (_cachedChapters && _cachedChapters.length > 0) {
            let activeIdx = -1;
            for (let i = _cachedChapters.length - 1; i >= 0; i--) {
                if (currentPosMs >= _cachedChapters[i].timeMs) {
                    activeIdx = i;
                    break;
                }
            }
            if (activeIdx !== _activeChapterIndex) {
                _activeChapterIndex = activeIdx;
                const items = chaptersList?.querySelectorAll('.chapter-item');
                if (items) {
                    items.forEach((item, idx) => {
                        if (idx === activeIdx) item.classList.add('active');
                        else item.classList.remove('active');
                    });
                }
            }
        }

        // ── Real-time Active Skip Button Evaluation ─────────────────────
        const skipBtn = document.getElementById('skipBtn');
        const skipBtnLabel = document.getElementById('skipBtnLabel');
        if (skipBtn) {
            if (_cachedSkipIntervals && _cachedSkipIntervals.length > 0 && !isSeeking && hasConfirmedPosition) {
                const hasOpenPanel = isMenuOpen || document.body.classList.contains('panel-open') || !!document.querySelector('.panel.open, .ep-fullscreen-drawer.open');
                const activeInv = !hasOpenPanel && _cachedSkipIntervals.find(inv =>
                    inv.startMs >= 0 &&
                    inv.endMs > inv.startMs &&
                    (inv.endMs - inv.startMs >= 3000) &&
                    currentPosMs >= inv.startMs &&
                    currentPosMs < inv.endMs
                );
                if (activeInv) {
                    if (skipBtnLabel) {
                        const typeName = (activeInv.type || '').toUpperCase();
                        let label = activeInv.label;
                        if (!label || label === 'Intro') {
                            if (typeName === 'RECAP') label = 'Skip Recap';
                            else if (typeName === 'ENDING' || typeName === 'OUTRO') label = 'Skip Outro';
                            else if (typeName === 'PREVIEW') label = 'Skip Preview';
                            else label = 'Skip Intro';
                        }
                        if (skipBtnLabel.textContent !== label) skipBtnLabel.textContent = label;
                    }
                    if (skipBtn.style.display !== 'inline-flex') {
                        skipBtn.style.display = 'inline-flex';
                    }
                } else if (skipBtn.style.display !== 'none') {
                    skipBtn.style.display = 'none';
                }
            } else if (skipBtn.style.display !== 'none') {
                skipBtn.style.display = 'none';
            }
        }

        // ── Up Next Card (15s Pre-Roll Evaluation) ───────────────────────
        if (!isSeeking && hasConfirmedPosition && durationMs > 30000 && typeof currentEpisodeId !== 'undefined') {
            const isAudioMode = !!(document.body.classList.contains('audio-mode-active') || (window.lastMeta && window.lastMeta.isAudioMode));
            const activeEpIdx = (episodesData || []).findIndex(e => e.isActive);
            const nextCandidate = (activeEpIdx !== -1 && activeEpIdx < (episodesData || []).length - 1) ? episodesData[activeEpIdx + 1] : null;
            const isNextCandidateLocked = !!(nextCandidate && (nextCandidate.isLocked || (nextCandidate.id && (nextCandidate.id.startsWith('unreleased_') || nextCandidate.id.startsWith('synthetic_') || nextCandidate.id === 'null' || nextCandidate.id === '{}' || nextCandidate.id === '[]' || !nextCandidate.id.trim()))));
            const hasNextEp = !!(nextCandidate && !isNextCandidateLocked);
            const remainingMs = durationMs - currentPosMs;

            let isOutroZone = false;
            if (_cachedSkipIntervals && _cachedSkipIntervals.length > 0) {
                const outroInv = _cachedSkipIntervals.find(inv => {
                    const t = (inv.type || '').toUpperCase();
                    return (t === 'ENDING' || t === 'OUTRO') && inv.startMs >= 0 && inv.endMs > inv.startMs;
                });
                if (outroInv && remainingMs <= 25000 && currentPosMs >= outroInv.startMs && currentPosMs >= durationMs * 0.80) {
                    isOutroZone = true;
                }
            }

            const isEligibleTime = (remainingMs <= 15000 && remainingMs > 0) || isOutroZone;
            const isDismissed = (typeof upNextDismissedEpisodeId !== 'undefined' && upNextDismissedEpisodeId === currentEpisodeId);

            if (hasNextEp && !isAudioMode && isEligibleTime && !isDismissed) {
                if (typeof isUpNextPreRollActive !== 'undefined' && !isUpNextPreRollActive) {
                    if (typeof triggerUpNextPreRoll === 'function') {
                        triggerUpNextPreRoll(Math.max(1, Math.round(remainingMs / 1000)));
                    }
                }
            } else if (typeof isUpNextPreRollActive !== 'undefined' && isUpNextPreRollActive && remainingMs > 16000 && !isOutroZone) {
                if (typeof hideUpNextCard === 'function') {
                    hideUpNextCard(false);
                }
            }
        }
        
        if (!window._clockTimerAdded) {
            window._clockTimerAdded = true;
            setInterval(() => { if (typeof window.updateClockDisplay === 'function') window.updateClockDisplay(); }, 1000);
        }
        
        const wasPlaying = globalIsPlaying;
        if (s.isPlaying !== undefined) {
            globalIsPlaying = !!s.isPlaying;
        }

        if (wasPlaying !== globalIsPlaying) {
            syncWaveformAnimation();
            playPauseBtn.classList.toggle('is-playing', globalIsPlaying);
            if (typeof window.updatePipPlayPauseIcon === 'function') {
                window.updatePipPlayPauseIcon();
            }
            updateAudioPlayPauseIcon();
            document.body.classList.toggle('audio-playing', globalIsPlaying);
            const eqEl = document.getElementById('audioStationEq');
            if (eqEl) eqEl.classList.toggle('playing', globalIsPlaying);
        }

        if (s.volume !== undefined) { 
            currentVolume = s.volume; 
        }
        if (s.isMuted !== undefined) {
            applyMuteVisuals(s.isMuted === true);
        } else if (s.volume !== undefined) {
            applyMuteVisuals(isMuted);
        }
        const wasLoading = globalIsLoading;
        if (s.isLoading !== undefined) {
            globalIsLoading = s.isLoading;
        }

        if (wasPlaying !== globalIsPlaying || wasLoading !== globalIsLoading) {
            evaluateUIStates();
        }

        evaluateResumeOverlay();
    };

    // Expose globally so input handlers can use it
    window.renderFilteredEpisodes = (selectedSeason = currentSelectedSeason, targetChunk = -1, shouldScroll = false) =>
        renderFilteredEpisodes(selectedSeason, targetChunk, shouldScroll);

    let activeServerFilter = 'All';

    window.copyToClipboard = (encodedUrl, btn) => {
        const text = decodeURIComponent(encodedUrl || '');
        if (!text) return;
        if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(text);
        } else {
            const ta = document.createElement('textarea');
            ta.value = text;
            document.body.appendChild(ta);
            ta.select();
            document.execCommand('copy');
            document.body.removeChild(ta);
        }
        if (btn) {
            btn.classList.add('copied');
            const orig = btn.innerHTML;
            btn.innerHTML = '<svg viewBox="0 0 24 24" width="13" height="13" fill="currentColor"><path d="M9 16.17L4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z"/></svg>';
            setTimeout(() => {
                btn.classList.remove('copied');
                btn.innerHTML = orig;
            }, 1200);
        }
    };

    function parseStreamTechTags(rawName) {
        if (!rawName) return [];
        const tags = [];
        const upper = rawName.toUpperCase();

        // 0. Debrid providers
        if (upper.includes('[RD') || upper.includes('RD+') || upper.includes('REAL-DEBRID')) {
            tags.push({ text: 'Real-Debrid', type: 'format', badge: 'rd.png' });
        } else if (upper.includes('[TB') || upper.includes('TB+') || upper.includes('TORBOX')) {
            tags.push({ text: 'TorBox', type: 'format', badge: 'torbox.png' });
        } else if (upper.includes('[AD') || upper.includes('AD+') || upper.includes('ALLDEBRID')) {
            tags.push({ text: 'AllDebrid', type: 'format', badge: 'alldebrid.png' });
        } else if (upper.includes('[PM') || upper.includes('PM+') || upper.includes('PREMIUMIZE')) {
            tags.push({ text: 'Premiumize', type: 'format', badge: 'premiumize.png' });
        } else if (upper.includes('[DL') || upper.includes('DL+') || upper.includes('DEBRID-LINK') || upper.includes('DEBRIDLINK')) {
            tags.push({ text: 'Debrid-Link', type: 'format', badge: 'debridlink.png' });
        }

        // 1. Format / Rip Source
        if (upper.includes('REMUX')) {
            tags.push({ text: 'REMUX', type: 'format', badge: 'source-remux.png' });
        } else if (upper.includes('BLURAY') || upper.includes('BLU-RAY') || upper.includes('BDRIP') || upper.includes('BRRIP')) {
            tags.push({ text: 'BluRay', type: 'format', badge: 'source-bluray.png' });
        } else if (upper.includes('WEB-DL') || upper.includes('WEBDL')) {
            tags.push({ text: 'WEB-DL', type: 'format', badge: 'source-webdl.png' });
        } else if (upper.includes('WEBRIP') || upper.includes('WEB-RIP')) {
            tags.push({ text: 'WEBRip', type: 'format', badge: 'source-webrip.png' });
        } else if (upper.includes('CAMRIP') || upper.includes('CAM-RIP') || upper.includes('HDCAM') || /\bCAM\b/.test(upper)) {
            tags.push({ text: 'CAM', type: 'format', badge: 'cam.png' });
        } else if (upper.includes('TELESYNC') || upper.includes('HDTS') || upper.includes('HD-TS') || /\bTS\b/.test(upper)) {
            tags.push({ text: 'TeleSync', type: 'format', badge: 'telesync.png' });
        } else if (upper.includes('TELECINE') || upper.includes('HDTC') || /\bTC\b/.test(upper)) {
            tags.push({ text: 'TeleCine', type: 'format', badge: 'tc.png' });
        } else if (upper.includes('SCREENER') || upper.includes('DVDSCR') || /\bSCR\b/.test(upper)) {
            tags.push({ text: 'SCR', type: 'format', badge: 'scr.png' });
        } else if (upper.includes('HDTV') || upper.includes('PDTV')) {
            tags.push({ text: 'HDTV', type: 'format', badge: 'source-hdtv.png' });
        } else if (upper.includes('DVDRIP') || upper.includes('DVD-RIP') || /\bDVD\b/.test(upper)) {
            tags.push({ text: 'DVD', type: 'format', badge: 'source-dvd.png' });
        }

        // Editions
        if (upper.includes('IMAX ENHANCED')) {
            tags.push({ text: 'IMAX Enhanced', type: 'format', badge: 'imax-enhanced.png' });
        } else if (upper.includes('IMAX')) {
            tags.push({ text: 'IMAX', type: 'format', badge: 'imax.png' });
        }
        if (upper.includes('DIRECTORS CUT') || upper.includes("DIRECTOR'S CUT") || /\bDC\b/.test(upper)) {
            tags.push({ text: "Director's Cut", type: 'format', badge: 'directors-cut.png' });
        } else if (upper.includes('EXTENDED')) {
            tags.push({ text: 'Extended', type: 'format', badge: 'extended.png' });
        } else if (upper.includes('REMASTERED') || upper.includes('REMASTER')) {
            tags.push({ text: 'Remastered', type: 'format', badge: 'remastered.png' });
        } else if (/\bPROPER\b/.test(upper)) {
            tags.push({ text: 'PROPER', type: 'format', badge: 'proper.png' });
        }

        // 2. Dynamic Range / HDR
        if (upper.includes('DOLBY VISION') || upper.includes('DOVI') || upper.includes('DV ') || upper.includes('.DV.') || upper.includes('-DV-') || upper.includes('[DV]')) {
            tags.push({ text: 'DV', type: 'hdr', badge: 'dolby-vision.png' });
        } else if (upper.includes('HDR10+')) {
            tags.push({ text: 'HDR10+', type: 'hdr', badge: 'hdr10plus.png' });
        } else if (upper.includes('HDR10')) {
            tags.push({ text: 'HDR10', type: 'hdr', badge: 'hdr10.png' });
        } else if (upper.includes(' HDR ') || upper.includes('.HDR.') || upper.includes('-HDR-') || upper.includes('[HDR]')) {
            tags.push({ text: 'HDR', type: 'hdr', badge: 'hdr.png' });
        }

        // 3. Video Codec
        if (upper.includes('AV1')) {
            tags.push({ text: 'AV1', type: 'codec', badge: 'av1.png' });
        } else if (upper.includes('HEVC') || upper.includes('X265') || upper.includes('H.265') || upper.includes('H265')) {
            tags.push({ text: 'HEVC', type: 'codec', badge: 'hevc.png' });
        } else if (upper.includes('X264') || upper.includes('H.264') || upper.includes('H264') || upper.includes('AVC')) {
            tags.push({ text: 'AVC', type: 'codec', badge: 'avc.png' });
        } else if (upper.includes('PRORES')) {
            tags.push({ text: 'ProRes', type: 'codec', badge: 'prores.png' });
        } else if (upper.includes('VP9')) {
            tags.push({ text: 'VP9', type: 'codec', badge: 'vp9.png' });
        }
        if (upper.includes('10BIT') || upper.includes('10-BIT') || upper.includes('10 BIT')) {
            tags.push({ text: '10-bit', type: 'codec', badge: '10bit.png' });
        }

        // 4. Audio Codec
        if (upper.includes('ATMOS')) {
            tags.push({ text: 'Atmos', type: 'audio', badge: 'atmos.png' });
        }
        if (upper.includes('TRUEHD')) {
            tags.push({ text: 'TrueHD', type: 'audio', badge: 'truehd.png' });
        } else if (upper.includes('DTS:X') || upper.includes('DTS-X')) {
            tags.push({ text: 'DTS:X', type: 'audio', badge: 'dtsx.png' });
        } else if (upper.includes('DTS-HD') || upper.includes('DTSHD')) {
            tags.push({ text: 'DTS-HD', type: 'audio', badge: 'dtshd-ma.png' });
        } else if (upper.includes('DTS')) {
            tags.push({ text: 'DTS', type: 'audio', badge: 'dts.png' });
        } else if (upper.includes('DDP5.1') || upper.includes('DDP 5.1') || upper.includes('EAC3 5.1') || upper.includes('E-AC-3 5.1') || upper.includes('DDP5')) {
            tags.push({ text: 'DDP 5.1', type: 'audio', badge: 'ddplus.png' });
        } else if (upper.includes('DDP7.1') || upper.includes('DDP 7.1') || upper.includes('EAC3 7.1')) {
            tags.push({ text: 'DDP 7.1', type: 'audio', badge: 'ddplus.png' });
        } else if (upper.includes('DDP2') || upper.includes('DDP 2.0') || upper.includes('DDP') || upper.includes('DD+') || upper.includes('EAC3') || upper.includes('E-AC-3')) {
            tags.push({ text: 'DD+', type: 'audio', badge: 'ddplus.png' });
        } else if (upper.includes('DD5.1') || upper.includes('DD 5.1') || upper.includes('AC3 5.1') || upper.includes('AC-3 5.1')) {
            tags.push({ text: 'DD 5.1', type: 'audio', badge: 'dd.png' });
        } else if (upper.includes('FLAC')) {
            tags.push({ text: 'FLAC', type: 'audio', badge: 'flac.png' });
        } else if (upper.includes('AAC 5.1') || upper.includes('AAC5.1')) {
            tags.push({ text: 'AAC 5.1', type: 'audio', badge: 'aac.png' });
        } else if (upper.includes('AAC')) {
            tags.push({ text: 'AAC', type: 'audio', badge: 'aac.png' });
        } else if (upper.includes('OPUS')) {
            tags.push({ text: 'Opus', type: 'audio', badge: 'opus.png' });
        }

        // Audio Channels
        if (upper.includes('7.1') || upper.includes('8CH') || upper.includes('8 CH')) {
            tags.push({ text: '7.1', type: 'audio', badge: '7-1.png' });
        } else if (upper.includes('5.1') || upper.includes('6CH') || upper.includes('6 CH')) {
            tags.push({ text: '5.1', type: 'audio', badge: '5-1.png' });
        } else if (upper.includes('2.0') || upper.includes('2CH') || upper.includes('STEREO')) {
            tags.push({ text: '2.0', type: 'audio', badge: '2-0.png' });
        }

        // Audio & Subtitle Features
        if (upper.includes('DUAL AUDIO') || upper.includes('DUAL-AUDIO') || upper.includes('DUALAUDIO')) {
            tags.push({ text: 'Dual Audio', type: 'audio', badge: 'dual-audio.png' });
        } else if (upper.includes('MULTI AUDIO') || upper.includes('MULTI-AUDIO') || upper.includes('MULTIAUDIO')) {
            tags.push({ text: 'Multi Audio', type: 'audio', badge: 'multi-audio.png' });
        } else if (upper.includes('DUBBED') || /\bDUB\b/.test(upper)) {
            tags.push({ text: 'Dubbed', type: 'audio', badge: 'dubbed.png' });
        }
        if (upper.includes('MULTI SUB') || upper.includes('MULTI-SUB') || upper.includes('MULTISUB')) {
            tags.push({ text: 'Multi Sub', type: 'format', badge: 'multi-sub.png' });
        }

        // 5. Languages (Audio flags)
        if (/\b(HIN|HINDI)\b/.test(upper)) {
            tags.push({ text: 'HIN', type: 'format', badge: 'lang-hi.png' });
        }
        if (/\b(ENG|ENGLISH)\b/.test(upper)) {
            tags.push({ text: 'ENG', type: 'format', badge: 'lang-en.png' });
        }
        if (/\b(TAM|TAMIL)\b/.test(upper)) {
            tags.push({ text: 'TAM', type: 'format', badge: 'lang-ta.png' });
        }
        if (/\b(TEL|TELUGU)\b/.test(upper)) {
            tags.push({ text: 'TEL', type: 'format', badge: 'lang-te.png' });
        }
        if (/\b(MAL|MALAYALAM)\b/.test(upper)) {
            tags.push({ text: 'MAL', type: 'format', badge: 'lang-ml.png' });
        }
        if (/\b(KAN|KANNADA)\b/.test(upper)) {
            tags.push({ text: 'KAN', type: 'format', badge: 'lang-kn.png' });
        }
        if (/\b(SPA|SPANISH|CASTELLANO)\b/.test(upper)) {
            tags.push({ text: 'SPA', type: 'format', badge: 'lang-es.png' });
        }
        if (/\b(FRE|FRA|FRENCH|VFF|VFQ)\b/.test(upper)) {
            tags.push({ text: 'FRE', type: 'format', badge: 'lang-fr.png' });
        }
        if (/\b(GER|DEU|GERMAN|DEUTSCH)\b/.test(upper)) {
            tags.push({ text: 'GER', type: 'format', badge: 'lang-de.png' });
        }
        if (/\b(ITA|ITALIAN)\b/.test(upper)) {
            tags.push({ text: 'ITA', type: 'format', badge: 'lang-it.png' });
        }
        if (/\b(POR|PORTUGUESE)\b/.test(upper)) {
            tags.push({ text: 'POR', type: 'format', badge: 'lang-pt.png' });
        }
        if (/\b(RUS|RUSSIAN)\b/.test(upper)) {
            tags.push({ text: 'RUS', type: 'format', badge: 'lang-ru.png' });
        }
        if (/\b(JPN|JAPANESE)\b/.test(upper)) {
            tags.push({ text: 'JPN', type: 'format', badge: 'lang-ja.png' });
        }
        if (/\b(KOR|KOREAN)\b/.test(upper)) {
            tags.push({ text: 'KOR', type: 'format', badge: 'lang-ko.png' });
        }
        if (/\b(CHI|CHINESE|MANDARIN|CANTONESE)\b/.test(upper)) {
            tags.push({ text: 'CHI', type: 'format', badge: 'lang-zh.png' });
        }
        if (/\b(ARA|ARABIC)\b/.test(upper)) {
            tags.push({ text: 'ARA', type: 'format', badge: 'lang-ar.png' });
        }
        if (/\b(TUR|TURKISH)\b/.test(upper)) {
            tags.push({ text: 'TUR', type: 'format', badge: 'lang-tr.png' });
        }

        // Deduplicate tags by text
        const seen = new Set();
        return tags.filter(t => {
            if (seen.has(t.text)) return false;
            seen.add(t.text);
            return true;
        });
    }

    window.__handleBadgeImgError = (img) => {
        if (!img) return;
        const slot = img.closest ? img.closest('.srv-tag-slot') : img.parentNode;
        const text = (img.dataset && img.dataset.badgeText) || img.alt || '';
        const type = (img.dataset && img.dataset.badgeType) || 'format';
        const compact = img.classList && img.classList.contains('probing');
        if (slot) {
            slot.innerHTML = `<span class="srv-cube-badge ${compact ? 'probing ' : ''}tag-${escapeHtml(type)}">${escapeHtml(text)}</span>`;
        } else if (img.style) {
            img.style.display = 'none';
        }
    };

    const resolveLinkTechTags = (link) => {
        if (link && Array.isArray(link.techTags) && link.techTags.length > 0) {
            return link.techTags.map(t => ({
                text: t.text || '',
                type: t.type || 'format',
                badgeUrl: t.badgeUrl || ((t.badgeFile && window.__BADGES_BASE_URL__) ? (window.__BADGES_BASE_URL__ + t.badgeFile) : ''),
            })).filter(t => t.text);
        }
        const rawName = (link && link.name) || '';
        const baseUrl = window.__BADGES_BASE_URL__ || '';
        return parseStreamTechTags(rawName).map(t => ({
            text: t.text,
            type: t.type || 'format',
            badgeUrl: (t.badge && baseUrl) ? (baseUrl + t.badge) : '',
        }));
    };

    const renderTechTagsHtml = (link, options = {}) => {
        const compact = !!options.compact;
        const maxTags = options.maxTags || 8;
        const tags = resolveLinkTechTags(link).slice(0, maxTags);
        return tags.map(t => {
            const safeText = escapeHtml(t.text);
            const safeType = escapeHtml(t.type || 'format');
            if (t.badgeUrl) {
                const safeUrl = escapeHtml(t.badgeUrl);
                return `<span class="srv-tag-slot"><img src="${safeUrl}" class="srv-badge-img${compact ? ' probing' : ''}" alt="${safeText}" title="${safeText}" loading="lazy" data-badge-text="${safeText}" data-badge-type="${safeType}" onerror="window.__handleBadgeImgError(this);" /></span>`;
            }
            return `<span class="srv-cube-badge ${compact ? 'probing ' : ''}tag-${safeType}">${safeText}</span>`;
        }).join('');
    };
    window.renderTechTagsHtml = renderTechTagsHtml;

    window.setServerFilter = (filterVal) => {
        serverSourcePager.reset();
        activeServerFilter = filterVal;
        renderFilteredServers();
    };

    const renderFilteredServers = () => {
        try {
            if (!Array.isArray(linksData)) return;
            let filtered = linksData.filter(l => {
                if (!l) return false;
                if (activeServerFilter === 'All') return true;
            
            const isHls = l.isM3u8 || (l.name || '').toLowerCase().includes('hls') || (l.url || '').includes('.m3u8');
            const isDash = l.isDash || (l.name || '').toLowerCase().includes('dash') || (l.url || '').includes('.mpd');
            
            if (activeServerFilter === 'Auto / HLS') return isHls || isDash;
            if (activeServerFilter === 'MP4 (Downloadable)') return !isHls && !isDash;

            const nameLower = (l.name || '').toLowerCase();
            if (activeServerFilter === '⚡ Debrid') {
                return (l.name || '').includes('⚡') || (l.name || '').includes('[TB]') || (l.name || '').includes('[RD]') ||
                       (l.name || '').includes('[AD]') || (l.name || '').includes('[PM]') || (l.name || '').includes('[DL]') ||
                       nameLower.includes('torbox') || nameLower.includes('real-debrid') || nameLower.includes('alldebrid') ||
                       nameLower.includes('premiumize') || nameLower.includes('debrid');
            }
            if (activeServerFilter === 'REMUX') return nameLower.includes('remux');
            if (activeServerFilter === 'BluRay') return /\b(bluray|blu-ray|bdrip|brrip)\b/i.test(l.name || '');
            if (activeServerFilter === 'WEB-DL') return /\b(web-dl|webdl|webrip|web-rip)\b/i.test(l.name || '');
            
            const qVal = l.quality;
            const isAutoQuality = !qVal || qVal === 400 || qVal <= 0;
            const qStr = isAutoQuality ? '' : String(qVal).toLowerCase();
            if (activeServerFilter === '4K') return qVal >= 2160 || qStr === '2160' || qStr === '4k';
            if (activeServerFilter === '1080p') return (qVal >= 1080 && qVal < 2160) || qStr === '1080';
            if (activeServerFilter === '720p') return (qVal >= 720 && qVal < 1080) || qStr === '720';
            if (activeServerFilter === 'SD') return (qVal > 0 && qVal < 720) || qStr === '480' || qStr === '360' || qStr.includes('sd');
            
            return false;
        });

        const serverSub = document.getElementById('serverSubtitle');
        if (serverSub) serverSub.innerText = `${filtered.length} source${filtered.length !== 1 ? 's' : ''} available`;
        
        // Build available chips based on raw linksData
        const availableChips = new Set(['All']);
        linksData.forEach(l => {
            const isHls = l.isM3u8 || (l.name || '').toLowerCase().includes('hls') || (l.url || '').includes('.m3u8');
            const isDash = l.isDash || (l.name || '').toLowerCase().includes('dash') || (l.url || '').includes('.mpd');
            if (isHls || isDash) availableChips.add('Auto / HLS');

            const nameLower = (l.name || '').toLowerCase();
            if ((l.name || '').includes('⚡') || (l.name || '').includes('[TB]') || (l.name || '').includes('[RD]') ||
                (l.name || '').includes('[AD]') || (l.name || '').includes('[PM]') || (l.name || '').includes('[DL]') ||
                nameLower.includes('torbox') || nameLower.includes('real-debrid') || nameLower.includes('alldebrid') ||
                nameLower.includes('premiumize') || nameLower.includes('debrid')) {
                availableChips.add('⚡ Debrid');
            }
            if (nameLower.includes('remux')) availableChips.add('REMUX');
            if (/\b(bluray|blu-ray|bdrip|brrip)\b/i.test(l.name || '')) availableChips.add('BluRay');
            if (/\b(web-dl|webdl|webrip|web-rip)\b/i.test(l.name || '')) availableChips.add('WEB-DL');
            
            const qVal = l.quality;
            const isAutoQuality = !qVal || qVal === 400 || qVal <= 0;
            const qStr = isAutoQuality ? '' : String(qVal).toLowerCase();
            if (qVal >= 2160 || qStr === '2160' || qStr === '4k') availableChips.add('4K');
            else if ((qVal >= 1080 && qVal < 2160) || qStr === '1080') availableChips.add('1080p');
            else if ((qVal >= 720 && qVal < 1080) || qStr === '720') availableChips.add('720p');
            else if ((qVal > 0 && qVal < 720) || qStr === '480' || qStr === '360' || qStr.includes('sd')) availableChips.add('SD');
        });
        
        const order = ['All', '4K', '1080p', '720p', 'SD', '⚡ Debrid', 'REMUX', 'BluRay', 'WEB-DL', 'Auto / HLS'];
        const chipsHtml = order.filter(c => availableChips.has(c)).map(c => 
            `<div class="filter-chip ${activeServerFilter === c ? 'active' : ''}" onclick="setServerFilter('${c}')">${c}</div>`
        ).join('');
        
        const filterContainer = document.getElementById('filterChipsContainer');
        if (filterContainer && filterContainer._lastChipsHtml !== chipsHtml) {
            filterContainer.innerHTML = chipsHtml;
            filterContainer._lastChipsHtml = chipsHtml;
        }

        const serversListElem = document.getElementById('serversList');
        if (!serversListElem) return;
        filtered = serverSourcePager.slice(filtered);

        if (filtered.length === 0) {
            serversListElem.innerHTML = `<div style="padding: 20px; text-align: center; color: rgba(255,255,255,0.5);">No sources match your filter.</div>`;
            serversListElem._lastSignature = null;
            return;
        }

        const failedArr = (window.lastMeta && window.lastMeta.failedLinks) || [];
        const failedSource = indexFailedSources(failedArr);
        const currentFailedJson = JSON.stringify(filtered.map(failedSource));
        const listSignature = activeServerFilter + '::' + (window.__BADGES_BASE_URL__ || '') + '::' + (window.currentFileSize || '') + '::' + filtered.map(l => (l.url || '') + ':' + (l.name || '') + ':' + (l.quality || '') + ':' + (l.size || '') + ':' + (l.isTorrent || '') + ':' + (l.seeds || '') + ':' + (l.logoUrl || '') + ':' + ((l.techTags || []).map(t => t.badgeUrl || t.text).join(','))).join('|');

        if (serversListElem._lastSignature === listSignature && serversListElem._lastFailedJson === currentFailedJson && serversListElem.children.length === filtered.length) {
            // Update active state in-place without rebuilding DOM under hover cursor
            const items = serversListElem.querySelectorAll('.srv-item');
            items.forEach((item, idx) => {
                const l = filtered[idx];
                if (l) {
                    if (l.isActive) {
                        item.classList.add('active');
                        const check = item.querySelector('.srv-check');
                        if (check && !check.innerHTML) check.innerHTML = SVGS.check;
                    } else {
                        item.classList.remove('active');
                        const check = item.querySelector('.srv-check');
                        if (check && check.innerHTML) check.innerHTML = '';
                    }
                }
            });
            return;
        }

        serversListElem._lastSignature = listSignature;
        serversListElem._lastFailedJson = currentFailedJson;

        serversListElem.innerHTML = filtered.map(l => {
            try {
                if (!l) return '';
                const failedInfo = failedSource(l);
            const isFailed = !!failedInfo;

            const qVal = l.quality;
            const isAutoQuality = !qVal || qVal === 400 || qVal <= 0;
            const isHls = l.isM3u8 || (l.name || '').toLowerCase().includes('hls') || (l.url || '').includes('.m3u8');
            const isDash = l.isDash || (l.name || '').toLowerCase().includes('dash') || (l.url || '').includes('.mpd');
            
            const qStr = isAutoQuality ? (isHls ? 'HLS' : isDash ? 'DASH' : 'Auto') : (String(qVal) + 'p');
            const qStrLower = String(qVal || '').toLowerCase();
            const is4K = qStrLower.includes('2160') || qStrLower.includes('4k') || qVal >= 2160;
            const isHD = qStrLower.includes('1080') || qVal >= 1080;
            const is720 = qStrLower.includes('720') || (qVal >= 720 && qVal < 1080);
            
            let badgeText = '480p SD';
            let badgeClass = 'sd';
            if (isFailed) {
                badgeText = failedInfo.reason ? (failedInfo.reason.length > 10 ? failedInfo.reason.slice(0, 8) + '…' : failedInfo.reason) : 'FAILED';
                badgeClass = 'error';
            } else if (l.isTorrent) {
                badgeText = l.seeds ? `P2P · ${l.seeds}s` : 'P2P';
                badgeClass = 'p2p';
            } else if (is4K) {
                badgeText = '4K UHD';
                badgeClass = 'uhd';
            } else if (isHD) {
                badgeText = '1080p FHD';
                badgeClass = 'fhd';
            } else if (is720) {
                badgeText = '720p HD';
                badgeClass = 'hd';
            } else if (isAutoQuality) {
                badgeText = isHls ? 'HLS' : isDash ? 'DASH' : 'AUTO';
                badgeClass = 'hd';
            }
            
            const urlEncoded = encodeURIComponent(l.url || '');
            const itemClasses = ['srv-item'];
            if (l.isActive) itemClasses.push('active');
            if (isFailed) itemClasses.push('failed');

            const rawName = l.name || ('Source ' + (l.index + 1));
            const rawSizeText = l.size || (l.isActive && window.currentFileSize ? window.currentFileSize : '');
            const serverSizeNum = parseFloat(String(rawSizeText || '').replace(/[^\d.]/g, ''));
            const sizeText = (!isNaN(serverSizeNum) && serverSizeNum > 0) ? String(rawSizeText).trim() : '';

            // Clean title for display: strip file size, brackets, and redundant tech noise
            let cleanName = rawName.replace(/^⚡\s*/, '').trim();
            if (sizeText) {
                cleanName = cleanName.replace(new RegExp(`\\[?\\s*${sizeText.replace('.', '\\.')}\\s*\\]?`, 'ig'), '').trim();
            }
            cleanName = cleanName.replace(/\[\s*0+(?:\.0+)?\s*(?:GB|MB|GiB|MiB|B|KB)\s*\]|\(\s*0+(?:\.0+)?\s*(?:GB|MB|GiB|MiB|B|KB)\s*\)|\b0+(?:\.0+)?\s*(?:GB|MB|GiB|MiB|B|KB)\b/gi, '').trim();
            cleanName = cleanName.replace(/\b(2160p|4k|uhd|1440p|2k|1080p|fhd|720p|hd|480p|360p|sd)\b/gi, '').trim();
            cleanName = cleanName.replace(/\b(remux|bluray|blu-ray|bdrip|brrip|web-?dl|web-?rip|camrip|cam|telesync|hdts|hdrip|dvdrip)\b/gi, '').trim();
            cleanName = cleanName.replace(/\b(hdr10\+|hdr10|hdr|dolby[\s._-]?vision|dv|dovi)\b/gi, '').trim();
            cleanName = cleanName.replace(/\b(x265|h265|hevc|x264|h264|avc|av1|prores|10bit|10-bit)\b/gi, '').trim();
            cleanName = cleanName.replace(/\b(atmos|truehd|dts-?hd|dts:x|dts|ddp5\.1|dd\+5\.1|dd5\.1|eac3|ac3|flac|aac|opus)\b/gi, '').trim();
            cleanName = cleanName.replace(/[._]/g, ' ');
            cleanName = cleanName.replace(/\[\s*\]|\(\s*\)/g, '').replace(/[\s\-_•/·:]+$/g, '').replace(/^[\s\-_•/·:]+/g, '').replace(/\s{2,}/g, ' ').trim();
            cleanName = escapeHtml(cleanName || ('Source ' + (l.index + 1)));

            // Extract tags: render resolved badge images with CSS pill fallback on error
            const tagsHtml = renderTechTagsHtml(l, { compact: false, maxTags: 8 });
            const sizeHtml = sizeText ? `<span class="srv-cube-badge tag-size">${escapeHtml(sizeText)}</span>` : '';

            // Logo HTML
            const logoHtml = l.logoUrl
                ? `<img src="${escapeHtml(l.logoUrl)}" class="srv-logo" onerror="this.style.display='none';this.nextElementSibling.style.display='block';" alt="" /><svg class="srv-logo-fallback" viewBox="0 0 24 24" fill="currentColor" style="display:none;"><path d="M4 1h16c.55 0 1 .45 1 1v4c0 .55-.45 1-1 1H4c-.55 0-1-.45-1-1V2c0-.55.45-1 1-1zm0 8h16c.55 0 1 .45 1 1v4c0 .55-.45 1-1 1H4c-.55 0-1-.45-1-1v-4c0-.55.45-1 1-1zm0 8h16c.55 0 1 .45 1 1v4c0 .55-.45 1-1 1H4c-.55 0-1-.45-1-1v-4c0-.55.45-1 1-1z"/><circle cx="19" cy="4" r="1" fill="currentColor"/><circle cx="19" cy="12" r="1" fill="currentColor"/><circle cx="19" cy="20" r="1" fill="currentColor"/></svg>`
                : `<svg class="srv-logo-fallback" viewBox="0 0 24 24" fill="currentColor"><path d="M4 1h16c.55 0 1 .45 1 1v4c0 .55-.45 1-1 1H4c-.55 0-1-.45-1-1V2c0-.55.45-1 1-1zm0 8h16c.55 0 1 .45 1 1v4c0 .55-.45 1-1 1H4c-.55 0-1-.45-1-1v-4c0-.55.45-1 1-1zm0 8h16c.55 0 1 .45 1 1v4c0 .55-.45 1-1 1H4c-.55 0-1-.45-1-1v-4c0-.55.45-1 1-1z"/><circle cx="19" cy="4" r="1" fill="currentColor"/><circle cx="19" cy="12" r="1" fill="currentColor"/><circle cx="19" cy="20" r="1" fill="currentColor"/></svg>`;

            const playingHtml = l.isActive ? `<span class="srv-now-playing-pill"><svg viewBox="0 0 24 24" width="11" height="11" fill="currentColor"><path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-2 14.5v-9l6 4.5-6 4.5z"/></svg> NOW PLAYING</span>` : '';
            const qualityHtml = `<span class="srv-quality-pill ${badgeClass}">${badgeText}</span>`;
            const tooltip = isFailed ? (failedInfo.reason || 'Playback Failed') : rawName;

            return `<div class="${itemClasses.join(' ')}" onclick="send('changeLink', decodeURIComponent('${urlEncoded}'));closeAllPanels();" title="${tooltip}">
                <span class="srv-check">${l.isActive ? SVGS.check : ''}</span>
                <div class="srv-logo-box">${logoHtml}</div>
                <div class="srv-body">
                    <div class="srv-title-row">
                        <span class="srv-clean-name">${cleanName}</span>
                    </div>
                    <div class="srv-tag-row">
                        ${tagsHtml}
                        ${sizeHtml}
                    </div>
                </div>
                <div class="srv-actions-right">
                    ${playingHtml}
                    ${qualityHtml}
                    <button class="srv-copy-btn" onclick="event.stopPropagation();copyToClipboard('${urlEncoded}', this);" title="Copy Stream URL">
                        <svg viewBox="0 0 24 24" width="13" height="13" fill="currentColor"><path d="M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z"/></svg>
                    </button>
                </div>
            </div>`;
            } catch (cardErr) {
                console.error('[PlayerServers] Failed rendering server item:', cardErr);
                return '';
            }
        }).join('');
        } catch (err) {
            console.error('[PlayerServers] renderFilteredServers critical failure:', err);
        }
    };
    window.renderFilteredServers = renderFilteredServers;

    let currentSelectedSeason = null;
    let currentSelectedChunk = 0;

    const getEpisodeChunkSize = (count) => (count > 200 ? 50 : 25);

    const syncChunkNavButtons = () => {
        const scroller = document.getElementById('chunkChipsScroll');
        const prevBtn = document.getElementById('chunkPrevBtn');
        const nextBtn = document.getElementById('chunkNextBtn');
        if (!scroller || !prevBtn || !nextBtn) return;
        const maxScroll = Math.max(0, scroller.scrollWidth - scroller.clientWidth);
        const hasOverflow = maxScroll > 4;
        prevBtn.style.display = hasOverflow ? 'inline-flex' : 'none';
        nextBtn.style.display = hasOverflow ? 'inline-flex' : 'none';
        prevBtn.disabled = scroller.scrollLeft <= 2;
        nextBtn.disabled = scroller.scrollLeft >= maxScroll - 2;
    };

    const scrollEpisodeDrawerToActive = () => {
        requestAnimationFrame(() => {
            const activeSeasonBtn = document.querySelector('#seasonChipsBar .ep-season-btn.active');
            if (activeSeasonBtn) activeSeasonBtn.scrollIntoView({ inline: 'center', block: 'nearest', behavior: 'auto' });
            const activeChunkBtn = document.querySelector('#chunkChipsBar .chunk-chip.active');
            if (activeChunkBtn) activeChunkBtn.scrollIntoView({ inline: 'center', block: 'nearest', behavior: 'auto' });
            syncChunkNavButtons();
            const active = document.querySelector('#episodesList .ep-row-desk.active') || document.querySelector('#episodesList .ep-card-desk.active') || document.querySelector('#episodesList .ep-card.active');
            if (active) active.scrollIntoView({ block: 'center', behavior: 'auto' });
        });
    };

    const formatSeasonLabel = (season) => {
        if (season === 0) return 'Specials';
        if (typeof season === 'number' && season < 0) return `Special ${Math.abs(season)}`;
        return `Season ${season}`;
    };

    const formatSeasonShort = (season) => {
        if (season === 0) return 'Special';
        if (typeof season === 'number' && season < 0) return `Special ${Math.abs(season)}`;
        return `S${season}`;
    };

    const sortSeasonNumbers = (list) => {
        const regular = list.filter(s => s > 0).sort((a, b) => a - b);
        const specials = list.filter(s => s <= 0).sort((a, b) => a - b);
        return regular.concat(specials);
    };

    const isAudioPartsCollection = (episodes, meta) => {
        const isAudioType = !!(meta && (meta.type === 'AudioBook' || meta.type === 'Music' || meta.type === 'Podcast'));
        const isAudioActive = !!(meta?.isAudioMode || document.body.classList.contains('audio-mode-active'));
        if (!isAudioType && !isAudioActive) return false;
        return Array.isArray(episodes) && episodes.some(e => /^(?:part|pt)\s*(?:\d+|[ivxlcdm]+)\b/i.test((e.title || '').trim()));
    };

    const getEpisodeCollectionLabels = (episodes, meta) => {
        const isAudioActive = !!(meta?.isAudioMode || document.body.classList.contains('audio-mode-active'));
        const isAudioType = !!(meta && (meta.type === 'AudioBook' || meta.type === 'Music' || meta.type === 'Podcast'));
        if (isAudioPartsCollection(episodes, meta)) {
            return { heading: 'Parts', unitSingular: 'part', unitPlural: 'parts', isAudioCollection: true };
        }
        if (isAudioActive || isAudioType) {
            return { heading: 'Chapters', unitSingular: 'chapter', unitPlural: 'chapters', isAudioCollection: true };
        }
        return { heading: 'Episodes', unitSingular: 'episode', unitPlural: 'episodes', isAudioCollection: false };
    };

    const resolveShowDisplayTitle = (meta) => {
        if (!meta) return '';
        if (meta.probingArtwork && typeof meta.probingArtwork.title === 'string' && meta.probingArtwork.title.trim()) {
            return meta.probingArtwork.title.trim();
        }
        let raw = (meta.title || '').trim();
        if (!raw) return '';
        raw = raw.replace(/\s*-\s*(?:S\d+[:\s-]*)?E(?:pisode)?\s*\d+.*$/i, '').trim();
        if (raw.includes(' - ')) {
            const parts = raw.split(' - ').map(p => p.trim()).filter(Boolean);
            if (parts.length >= 2) {
                raw = parts[0];
            }
        }
        return raw;
    };

    const renderFilteredEpisodes = (selectedSeason = currentSelectedSeason, targetChunk = -1, shouldScroll = false) => {
        if (selectedSeason === undefined || selectedSeason === null) {
            selectedSeason = (currentSelectedSeason !== null && currentSelectedSeason !== undefined) ? currentSelectedSeason : 1;
        }
        currentSelectedSeason = selectedSeason;
        const filtered = episodesData.filter(ep => {
            const epSeason = ep.season !== undefined && ep.season !== null ? ep.season : 1;
            return epSeason === selectedSeason;
        });

        const epDrawerHeaderSubtitle = document.getElementById('epDrawerHeaderSubtitle');
        if (epDrawerHeaderSubtitle && episodesData.length > 0) {
            const labels = getEpisodeCollectionLabels(episodesData, window.lastMeta);
            const countNum = filtered.length;
            const unitLabel = countNum === 1 ? labels.unitSingular : labels.unitPlural;
            const countText = `${Number(countNum).toLocaleString()} ${unitLabel}`;
            epDrawerHeaderSubtitle.innerText = labels.isAudioCollection
                ? countText
                : `${formatSeasonLabel(selectedSeason)} • ${countText}`;
            epDrawerHeaderSubtitle.style.display = 'block';
        }

        const chunkSize = getEpisodeChunkSize(filtered.length);
        const chunkWrap = document.getElementById('chunkSelectWrap');
        const chunkBar = document.getElementById('chunkChipsBar');

        let episodesToRender = filtered;
        if (filtered.length > chunkSize) {
            if (chunkWrap) chunkWrap.style.display = 'flex';
            const totalChunks = Math.ceil(filtered.length / chunkSize);

            if (targetChunk < 0) {
                const activeIdx = filtered.findIndex(e => e.isActive);
                currentSelectedChunk = activeIdx >= 0 ? Math.floor(activeIdx / chunkSize) : 0;
            } else {
                currentSelectedChunk = Math.min(Math.max(0, targetChunk), totalChunks - 1);
            }

            if (chunkBar) {
                const chunkHtml = Array.from({ length: totalChunks }, (_, cIdx) => {
                    const start = cIdx * chunkSize + 1;
                    const end = Math.min((cIdx + 1) * chunkSize, filtered.length);
                    const isChunkActive = cIdx === currentSelectedChunk;
                    return `<button class="chunk-chip ${isChunkActive ? 'active' : ''}" onclick="onChunkChipClick(${selectedSeason}, ${cIdx})">
                        ${start}–${end}
                    </button>`;
                }).join('');
                if (chunkBar._lastChunkHtml !== chunkHtml) {
                    chunkBar.innerHTML = chunkHtml;
                    chunkBar._lastChunkHtml = chunkHtml;
                }
            }

            const startIdx = currentSelectedChunk * chunkSize;
            episodesToRender = filtered.slice(startIdx, startIdx + chunkSize);
            requestAnimationFrame(syncChunkNavButtons);
        } else {
            if (chunkWrap) chunkWrap.style.display = 'none';
            currentSelectedChunk = 0;
        }

        const listEl = document.getElementById('episodesList');
        if (listEl) {
            const isAudioActive = !!(document.body.classList.contains('audio-mode-active') || (window.lastMeta && window.lastMeta.isAudioMode));
            const spoilerActive = typeof antiSpoilerEnabled !== 'undefined' ? antiSpoilerEnabled : true;
            const spoilerRevealed = typeof isEpisodesSpoilerRevealed !== 'undefined' ? isEpisodesSpoilerRevealed : false;
            // Active playback progress is updated in place. History sync must not
            // replace every visible episode row and restart thumbnail loading.
            const epSignature = `${selectedSeason}:${currentSelectedChunk}:${chunkSize}:${isAudioActive}:${spoilerActive}:${spoilerRevealed}:${episodesToRender.map(e => `${e.id}:${e.isActive}:${e.isActive ? '' : e.isSeen}:${e.isActive ? '' : Math.round(e.watchedPercentage || 0)}:${!!e.isLocked}:${!!e.isUnreleased}:${!!e.isMissingFromProvider}:${e.formattedReleaseDate || ''}:${e.releaseDateText || ''}:${e.description || ''}:${e.date || ''}:${e.runTime || ''}:${e.posterUrl || ''}`).join('|')}`;
            if (listEl._lastEpSignature === epSignature && listEl.children.length === episodesToRender.length) {
                // Update active episode progress fill in-place without destroying DOM under hover cursor
                const activeEp = episodesToRender.find(e => e.isActive);
                if (activeEp) {
                    const activeProgEl = listEl.querySelector('.ep-row-desk.active .ep-row-prog-fill, .ep-card-desk.active .ep-card-prog-fill');
                    if (activeProgEl) {
                        let pct = 0;
                        if (typeof durationMs === 'number' && durationMs > 0 && typeof currentPosMs === 'number' && currentPosMs > 0) {
                            pct = Math.min(100, Math.max(0, Math.round((currentPosMs / durationMs) * 100)));
                        } else if (typeof activeEp.watchedPercentage === 'number') {
                            pct = Math.min(100, Math.max(0, Math.round(activeEp.watchedPercentage)));
                        }
                        const width = `${pct}%`;
                        if (activeProgEl.style.width !== width) activeProgEl.style.width = width;
                        activeProgEl.classList.toggle('completed', pct >= 85);
                        const activeCard = listEl.querySelector('.ep-row-desk.active, .ep-card-desk.active');
                        if (activeCard) activeCard.classList.toggle('watched', pct >= 85);
                    }
                }
                if (shouldScroll) {
                    scrollEpisodeDrawerToActive();
                } else {
                    requestAnimationFrame(syncChunkNavButtons);
                }
                return;
            }
            listEl._lastEpSignature = epSignature;
            listEl.innerHTML = episodesToRender.map((ep, i) => {
                const num = ep.episode || (i + 1 + (currentSelectedChunk * chunkSize));
                const padNum = String(num).padStart(2, '0');
                const epIdEncoded = encodeURIComponent(ep.id || '');
                const epTitleEscaped = escapeHtml(ep.title || ('Episode ' + num));
                const safePosterUrl = safeImageUrl(ep.posterUrl);
                const thumbImg = safePosterUrl
                    ? `<img src="${safePosterUrl}" class="ep-row-thumb" alt="${epTitleEscaped}" loading="lazy" decoding="async" onerror="this.style.display='none'">`
                    : '';

                let progressPercent = 0;
                let isCompletedWatched = false;
                if (ep.isActive) {
                    if (typeof durationMs === 'number' && durationMs > 0 && typeof currentPosMs === 'number' && currentPosMs > 0) {
                        progressPercent = Math.min(100, Math.max(0, Math.round((currentPosMs / durationMs) * 100)));
                    } else if (typeof ep.watchedPercentage === 'number') {
                        progressPercent = Math.min(100, Math.max(0, Math.round(ep.watchedPercentage)));
                    }
                    if (progressPercent >= 85) {
                        isCompletedWatched = true;
                    }
                } else {
                    if (typeof ep.watchedPercentage === 'number') {
                        progressPercent = Math.min(100, Math.max(0, Math.round(ep.watchedPercentage)));
                    }
                    if (progressPercent >= 85 || ep.isSeen) {
                        isCompletedWatched = true;
                    }
                }

                const isLocked = !!(ep.isLocked || (ep.id && (ep.id.startsWith('unreleased_') || ep.id.startsWith('synthetic_') || ep.id === 'null' || ep.id === '{}' || ep.id === '[]' || !ep.id.trim())));
                const rawLockText = (ep.releaseDateText || '').trim();
                const formattedDate = (ep.formattedReleaseDate || '').trim();
                const looksUnavailable = /missing|unavailable|not on/i.test(rawLockText);
                const isUnreleasedEp = ep.isUnreleased === true && !looksUnavailable;
                let lockText = 'Unavailable';
                let toastMsg = 'Episode is currently unavailable';
                let lockStatusClass = 'unavailable';

                if (isUnreleasedEp) {
                    lockStatusClass = 'unreleased';
                    if (formattedDate) {
                        lockText = `Releases ${formattedDate}`;
                        toastMsg = `Not yet released — releases ${formattedDate}`;
                    } else if (rawLockText && !/^upcoming$/i.test(rawLockText)) {
                        lockText = rawLockText;
                        toastMsg = `Not yet released (${rawLockText})`;
                    } else {
                        lockText = 'Unreleased';
                        toastMsg = 'Episode is not yet released';
                    }
                } else if (formattedDate) {
                    lockText = `Unavailable · ${formattedDate}`;
                    toastMsg = `Episode is currently unavailable (${formattedDate})`;
                }

                const hasStartedPlayback = progressPercent > 0;
                const shouldHideSpoilers = !!(
                    typeof antiSpoilerEnabled !== 'undefined' &&
                    antiSpoilerEnabled &&
                    !isEpisodesSpoilerRevealed &&
                    !ep.isActive &&
                    !hasStartedPlayback &&
                    !isCompletedWatched
                );

                const playingEq = ep.isActive
                    ? `<span class="ep-playing-bars" aria-hidden="true"><span></span><span></span><span></span></span>`
                    : '';

                const watchedBadge = (!ep.isActive && !isLocked && isCompletedWatched)
                    ? `<div class="ep-thumb-watched-badge" title="Watched">${SVGS.check}</div>`
                    : '';

                const thumbOverlay = (!isLocked && !ep.isActive)
                    ? `<div class="ep-card-play-hover"><svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M8 5v14l11-7z"/></svg></div>`
                    : '';

                const progBar = (!isLocked && (ep.isActive || progressPercent > 0 || isCompletedWatched))
                    ? `<div class="ep-row-prog-bar"><div class="ep-row-prog-fill ${isCompletedWatched ? 'completed' : ''}" style="width: ${isCompletedWatched ? 100 : progressPercent}%;"></div></div>`
                    : '';

                const safeToastAttr = toastMsg.replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/"/g, '&quot;');
                const cardClickHandler = isLocked
                    ? `showHudToast('${safeToastAttr}')`
                    : `send('loadEpisode', decodeURIComponent('${epIdEncoded}'));closeAllPanels();`;

                const rawDescription = ep.description || '';
                const dateMatch = rawDescription.match(/\|\|DATE:(.*?)\|\|/i);
                const airDateStr = (dateMatch ? dateMatch[1] : (ep.date || '')).trim();
                const cleanSynopsis = rawDescription.replace(/\|\|DATE:.*?\|\|/gi, '').trim();

                const synopsisHtml = cleanSynopsis
                    ? (shouldHideSpoilers
                        ? `<p class="ep-row-synopsis spoiler-masked">Synopsis hidden to avoid episode spoilers.</p>`
                        : `<p class="ep-row-synopsis">${escapeHtml(cleanSynopsis)}</p>`)
                    : '';

                const subParts = [];
                if (isLocked) {
                    subParts.push(`<span class="ep-row-status-tag ${lockStatusClass}">${escapeHtml(lockText)}</span>`);
                }
                if (airDateStr) {
                    subParts.push(`<span class="ep-row-date">${escapeHtml(airDateStr)}</span>`);
                }
                const sublineHtml = subParts.length > 0
                    ? `<div class="ep-row-meta-line">${subParts.join('')}</div>`
                    : '';

                const thumbDurationHtml = ep.runTime
                    ? `<span class="ep-row-thumb-dur">${escapeHtml(String(ep.runTime))} min</span>`
                    : '';

                return `<div class="ep-row-desk ${ep.isActive ? 'active' : ''} ${isCompletedWatched ? 'watched' : ''} ${isLocked ? 'locked' : ''} ${shouldHideSpoilers ? 'spoiler-blurred' : ''}" onclick="${cardClickHandler}">
                    <div class="ep-row-thumb-wrap">
                        <svg class="ep-card-desk-thumb-fallback" viewBox="0 0 24 24" fill="currentColor"><path d="M8 5v14l11-7z"/></svg>
                        ${thumbImg}
                        <div class="ep-row-thumb-scrim"></div>
                        <span class="ep-row-thumb-ep">EP ${padNum}</span>
                        ${thumbDurationHtml}
                        ${watchedBadge}
                        ${thumbOverlay}
                        ${progBar}
                    </div>
                    <div class="ep-row-info">
                        <div class="ep-row-header-line">
                            <div class="ep-row-title-line">
                                <span class="ep-row-title">${epTitleEscaped}</span>
                            </div>
                            ${playingEq}
                        </div>
                        ${synopsisHtml}
                        ${sublineHtml}
                    </div>
                </div>`;
            }).join('');
        }

        if (shouldScroll) {
            scrollEpisodeDrawerToActive();
        }
    };
    window.renderFilteredEpisodes = renderFilteredEpisodes;

    const enableHorizontalWheelScroll = (el) => {
        if (!el || el.dataset.wheelBound) return;
        el.dataset.wheelBound = 'true';
        el.addEventListener('wheel', (e) => {
            if (el.scrollWidth <= el.clientWidth) return;
            const delta = Math.abs(e.deltaY) >= Math.abs(e.deltaX) ? e.deltaY : e.deltaX;
            if (delta !== 0) {
                e.preventDefault();
                e.stopPropagation();
                el.scrollLeft += delta;
            }
        }, { passive: false });
    };

    const enableHorizontalDragScroll = (el) => {
        if (!el || el.dataset.dragBound) return;
        el.dataset.dragBound = 'true';
        let isDown = false;
        let didDrag = false;
        let startX = 0;
        let startScrollLeft = 0;
        let suppressClickUntil = 0;

        el.addEventListener('mousedown', (e) => {
            if (e.button !== 0 || el.scrollWidth <= el.clientWidth) return;
            isDown = true;
            didDrag = false;
            startX = e.clientX || 0;
            startScrollLeft = el.scrollLeft || 0;
        });

        window.addEventListener('mousemove', (e) => {
            if (!isDown) return;
            const dx = (e.clientX || 0) - startX;
            if (!didDrag && Math.abs(dx) > 4) {
                didDrag = true;
                el.classList.add('is-dragging');
            }
            if (didDrag) {
                e.preventDefault();
                el.scrollLeft = startScrollLeft - dx;
            }
        });

        window.addEventListener('mouseup', () => {
            if (!isDown) return;
            isDown = false;
            el.classList.remove('is-dragging');
            if (didDrag) {
                suppressClickUntil = Date.now() + 80;
                didDrag = false;
            }
        });

        el.addEventListener('click', (e) => {
            if (Date.now() < suppressClickUntil) {
                e.preventDefault();
                e.stopPropagation();
            }
        }, true);
    };

    const seasonChipsBarEl = document.getElementById('seasonChipsBar');
    enableHorizontalWheelScroll(seasonChipsBarEl);
    enableHorizontalDragScroll(seasonChipsBarEl);
    const chunkChipsScrollEl = document.getElementById('chunkChipsScroll');
    enableHorizontalWheelScroll(chunkChipsScrollEl);
    enableHorizontalDragScroll(chunkChipsScrollEl);
    chunkChipsScrollEl?.addEventListener('scroll', syncChunkNavButtons, { passive: true });
    document.getElementById('chunkPrevBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        if (chunkChipsScrollEl) {
            chunkChipsScrollEl.scrollBy({ left: -240, behavior: 'smooth' });
        }
    });
    document.getElementById('chunkNextBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        if (chunkChipsScrollEl) {
            chunkChipsScrollEl.scrollBy({ left: 240, behavior: 'smooth' });
        }
    });

    const onSeasonChipClick = (s) => {
        const seasonNum = parseInt(s, 10);
        currentSelectedSeason = seasonNum;
        document.querySelectorAll('#seasonChipsBar .ep-season-btn').forEach(btn => {
            const btnSeason = parseInt(btn.getAttribute('data-season'), 10);
            btn.classList.toggle('active', btnSeason === seasonNum);
        });
        requestAnimationFrame(() => {
            const listEl = document.getElementById('episodesList');
            if (listEl) listEl.scrollTop = 0;
            const contentEl = document.querySelector('.ep-drawer-content');
            if (contentEl) contentEl.scrollTop = 0;
            renderFilteredEpisodes(seasonNum, 0, false);
            const activeSeasonBtn = document.querySelector('#seasonChipsBar .ep-season-btn.active');
            if (activeSeasonBtn) activeSeasonBtn.scrollIntoView({ inline: 'nearest', block: 'nearest', behavior: 'smooth' });
        });
    };
    window.onSeasonChipClick = onSeasonChipClick;

    const onChunkChipClick = (seasonNum, chunkIdx) => {
        requestAnimationFrame(() => {
            const listEl = document.getElementById('episodesList');
            if (listEl) listEl.scrollTop = 0;
            renderFilteredEpisodes(seasonNum, chunkIdx, false);
            const activeChunkBtn = document.querySelector('#chunkChipsBar .chunk-chip.active');
            if (activeChunkBtn) activeChunkBtn.scrollIntoView({ inline: 'center', block: 'nearest', behavior: 'smooth' });
            syncChunkNavButtons();
        });
    };
    window.onChunkChipClick = onChunkChipClick;

    const triggerMaturityAdvisory = () => {
        if (hasShownMaturityAdvisoryThisSession) return;
        const meta = window.lastMeta;
        if (!meta) return;
        const banner = document.getElementById('maturityAdvisoryBanner');
        const badge = document.getElementById('advisoryRatingBadge');
        const reasons = document.getElementById('advisoryReasonsText');
        const subtext = document.getElementById('advisorySubtext');
        if (!banner || !badge || !reasons || !subtext) return;

        const rating = (meta.contentRating && meta.contentRating.trim().length > 0) ? meta.contentRating.trim().toUpperCase() : '';
        const tags = Array.isArray(meta.tags) ? meta.tags : [];

        // Relevant content advisory keywords
        const advisoryKeywords = ['GORE', 'VIOLENCE', 'HORROR', 'PSYCHOLOGICAL', 'THRILLER', 'CRIME', 'LANGUAGE', 'NUDITY', 'SUBSTANCE', 'MATURE', 'DARK', 'ACTION', 'DRAMA', 'SCI-FI', 'FANTASY', 'ADVENTURE', 'ROMANCE'];
        const matchedAdvisories = tags.map(t => String(t).toUpperCase()).filter(t => advisoryKeywords.some(k => t.includes(k)));

        let reasonsList = matchedAdvisories.length > 0 ? matchedAdvisories.slice(0, 3) : tags.slice(0, 3).map(t => String(t).toUpperCase());

        // Only show if we have either a rating or genres/tags
        if (!rating && reasonsList.length === 0) return;

        const displayRating = rating || '16+';
        badge.innerText = displayRating;

        const isMature = ['18+', 'TV-MA', 'R', 'RATED R', 'NC-17', 'MA', '18', 'GORE', 'HORROR'].includes(displayRating);
        if (reasonsList.length > 0) {
            reasons.innerText = reasonsList.join(' • ');
        } else {
            reasons.innerText = isMature ? 'VIOLENCE • LANGUAGE • MATURE THEMES' : 'GENERAL THEMES';
        }

        subtext.innerText = isMature ? 'Viewer discretion is advised' : 'Suitable for broad audiences';

        hasShownMaturityAdvisoryThisSession = true;

        if (maturityAdvisoryTimer) {
            clearTimeout(maturityAdvisoryTimer);
            maturityAdvisoryTimer = null;
        }

        banner.classList.add('active');

        maturityAdvisoryTimer = setTimeout(() => {
            banner.classList.remove('active');
            maturityAdvisoryTimer = null;
        }, 5500);
    };
    window.triggerMaturityAdvisory = triggerMaturityAdvisory;

    const handleMetadataUpdate = (meta) => {
        window.lastMeta = meta;
        if (meta && meta.badgesBaseUrl) {
            window.__BADGES_BASE_URL__ = meta.badgesBaseUrl;
        }
        const isLive = !!(meta && meta.isLive);
        window.isLiveStream = isLive;
        document.body.classList.toggle('is-live-stream', isLive);
        const liveBadgeEl = document.getElementById('liveBadge');
        if (liveBadgeEl) {
            liveBadgeEl.style.display = isLive ? 'inline-flex' : 'none';
        }
        // 1. Session & State Reset
        // Detect a genuinely new playback session (new title OR new episode).
        // IMPORTANT: currentLinkIndex changes are NOT a new session — they happen
        // during error recovery (trying next source) within the same episode.
        const activeEp = (meta.episodes || []).find(e => e.isActive);
        const activeId = activeEp ? activeEp.id : '';
        const normalizeSessionBaseTitle = (rawTitle) => {
            if (!rawTitle) return '';
            return String(rawTitle).split(' - ')[0].trim().toLowerCase();
        };
        if (meta.title) {
            // A genuinely new playback session occurs on initial startup, when switching to a
            // different episode ID, or when launching an unrelated title (base title changed).
            // Title suffixes and asynchronous episode list arrival for the same title must not reset overlays.
            const isInitialSession = !currentTitle;
            const prevBaseTitle = normalizeSessionBaseTitle(currentTitle);
            const nextBaseTitle = normalizeSessionBaseTitle(meta.title);
            const hasBaseTitleSwitch = prevBaseTitle !== '' && nextBaseTitle !== '' && prevBaseTitle !== nextBaseTitle;
            const isEpisodeChange = (currentEpisodeId !== '' && activeId !== '' && currentEpisodeId !== activeId) ||
                hasBaseTitleSwitch;
            const isNewSession = isInitialSession || isEpisodeChange;
            const hasIncomingLinks = Array.isArray(meta.links) && meta.links.length > 0;

            if (isNewSession) {
                probingSourcePager.reset();
                serverSourcePager.reset();
                lastKnownQualityLabel = 'Auto';
                window._lastKnownQualityLabel = 'Auto';
                _trickplayThumbCache.clear();
                if (window.hasDismissedInitialProbing && isInitialSession) {
                    userDismissedProbing = true;
                    window.hasDismissedInitialProbing = true;
                    dismissProbingOverlay();
                } else {
                    window.hasDismissedInitialProbing = false;
                    userDismissedProbing = false;
                    // *** Atomically reset ALL state so stale timers/overlays can't race ***
                    hardResetAllOverlays({
                        hasIncomingLinks,
                    });
                }
            }
            currentTitle = meta.title;
            if (activeId) currentEpisodeId = activeId;
            // Always track the link index, but it doesn't trigger a session reset.
            if (meta.currentLinkIndex !== undefined) currentLinkIndex = meta.currentLinkIndex;

            if (isNewSession) {

                // Immediately pre-fill the probing screen with the NEW episode's data
                // so there is zero window where old/stale data is visible on screen.
                const pStatus = document.getElementById('linkProbingStatus');
                const pList = document.getElementById('linkProbingList');

                // Clear stale link list only on genuine episode switch if no incoming links exist.
                // Otherwise, keyed reconciliation preserves existing DOM nodes cleanly.
                if (isEpisodeChange && !hasIncomingLinks && pList) {
                    pList.innerHTML = '';
                }

                // Reset status text cleanly via the pacer only when no links are available yet
                if (!hasIncomingLinks && pStatus) {
                    setProbingStatus('Discovering streaming sources…', 'discovering', true);
                }

                syncProbingEpisodeSubtitle(activeEp);
            }
              let niceTitle = meta.title;
            if (niceTitle) {
                const parts = niceTitle.split(' - ');
                // If it looks like "Show Name - S1E1 - Show Name", drop the repeated end part.
                if (parts.length >= 3 && parts[0].trim() === parts[parts.length - 1].trim()) {
                    parts.pop();
                    niceTitle = parts.join(' - ');
                }
            }
            titleDisplay.innerText = niceTitle || "CloudStream Player";
            document.title = meta.title;
            if (typeof window.updateClockDisplay === 'function') window.updateClockDisplay();
        }

        if (meta.startPositionMs !== undefined && !resumeHandled) {
            pendingResumeMs = meta.startPositionMs;
            evaluateResumeOverlay();
        }

        syncProbingArtwork(meta.probingArtwork);

        // Populate Pause Info Overlay
        const pauseLogo = document.getElementById('pauseInfoLogo');
        const pauseFallback = document.getElementById('pauseInfoTitleFallback');
        const pauseEp = document.getElementById('pauseInfoEpisode');
        const pausePlot = document.getElementById('pauseInfoPlot');
        const pauseYear = document.getElementById('pauseInfoYear');
        const pauseTags = document.getElementById('pauseInfoTags');
        const pauseMeta = document.getElementById('pauseInfoMeta');
        
        if (meta.logoUrl && meta.logoUrl.trim().length > 0) {
            if (pauseLogo) {
                pauseLogo.onerror = () => {
                    pauseLogo.style.display = 'none';
                    if (pauseFallback) { pauseFallback.innerText = meta.title || ''; pauseFallback.style.display = 'block'; }
                };
                pauseLogo.src = meta.logoUrl;
                pauseLogo.style.display = 'block';
            }
            if (pauseFallback) pauseFallback.style.display = 'none';
        } else if (meta.title) {
            if (pauseLogo) pauseLogo.style.display = 'none';
            if (pauseFallback) { pauseFallback.innerText = meta.title; pauseFallback.style.display = 'block'; }
        }

        const activeEpInfo = (meta.episodes || []).find(ep => ep.isActive);
        if (activeEpInfo) {
            const s = activeEpInfo.season !== undefined && activeEpInfo.season !== null ? activeEpInfo.season : 1;
            const ep = activeEpInfo.episode;
            const epTitle = activeEpInfo.title ? activeEpInfo.title : `Episode ${ep}`;
            pauseEp.innerText = `S${s}:E${ep} • ${epTitle}`;
            pauseEp.style.display = 'block';
        } else {
            pauseEp.style.display = 'none';
        }

        if (meta.plot || (activeEpInfo && activeEpInfo.description)) {
            const rawPlot = (activeEpInfo && activeEpInfo.description) ? activeEpInfo.description : meta.plot;
            pausePlot.innerText = rawPlot.replace(/\|\|DATE:.*?\|\|/g, '').trim();
            pausePlot.style.display = '-webkit-box';
        } else {
            pausePlot.style.display = 'none';
        }

        let hasMeta = false;

        const pauseRating = document.getElementById('pauseInfoRating');
        if (pauseRating) {
            if (meta.contentRating && meta.contentRating.trim().length > 0) {
                pauseRating.innerText = meta.contentRating.trim().toUpperCase();
                pauseRating.style.display = 'inline-flex';
                hasMeta = true;
            } else {
                pauseRating.style.display = 'none';
            }
        }

        const pauseBrandRatings = document.getElementById('pauseInfoBrandRatings');
        const pauseScore = document.getElementById('pauseInfoScore');
        const pauseScoreText = document.getElementById('pauseInfoScoreText');
        const activeEpForScore = (meta.episodes || []).find(e => e.isActive);
        const epScoreForPause = activeEpForScore ? activeEpForScore.score : null;
        const effectiveScoreForPause = (epScoreForPause && epScoreForPause > 0) ? epScoreForPause : (meta.rating && meta.rating > 0 ? meta.rating : null);
        const brandBadges = Array.isArray(meta.ratingBadges) ? meta.ratingBadges : [];

        if (pauseBrandRatings && brandBadges.length > 0) {
            pauseBrandRatings.innerHTML = brandBadges.map(rb => {
                const srcKeyRaw = (rb.source || '').toLowerCase();
                const srcKey = escapeHtml(srcKeyRaw);
                const labelFallback = srcKeyRaw === 'tvmaze'
                    ? 'TVM'
                    : srcKeyRaw === 'anidb'
                        ? 'AniDB'
                        : srcKeyRaw === 'imdb'
                            ? 'IMDb'
                            : srcKeyRaw === 'tmdb'
                                ? 'TMDB'
                                : (rb.source || 'score').toUpperCase();
                const scoreTxt = escapeHtml(rb.scoreText || '');
                const iconHtml = rb.iconUrl
                    ? `<img src="${escapeHtml(rb.iconUrl)}" class="pause-brand-badge-img" alt="${escapeHtml(labelFallback)}" onerror="this.style.display='none';if(this.nextElementSibling)this.nextElementSibling.style.display='inline';" /><span class="pause-brand-badge-fallback" style="display:none;">${escapeHtml(labelFallback)}</span>`
                    : `<span class="pause-brand-badge-fallback">${escapeHtml(labelFallback)}</span>`;
                return `<span class="pause-brand-badge ${srcKey}">${iconHtml}<span>${scoreTxt}</span></span>`;
            }).join('');
            pauseBrandRatings.style.display = 'inline-flex';
            if (pauseScore) pauseScore.style.display = 'none';
            hasMeta = true;
        } else {
            if (pauseBrandRatings) {
                pauseBrandRatings.innerHTML = '';
                pauseBrandRatings.style.display = 'none';
            }
            if (effectiveScoreForPause && pauseScore && pauseScoreText) {
                pauseScoreText.innerText = effectiveScoreForPause.toFixed(1);
                pauseScore.style.display = 'inline-flex';
                hasMeta = true;
            } else if (pauseScore) {
                pauseScore.style.display = 'none';
            }
        }

        if (meta.year) {
            pauseYear.innerText = meta.year;
            pauseYear.style.display = 'inline-flex';
            hasMeta = true;
        } else {
            pauseYear.style.display = 'none';
        }

        if (meta.tags && meta.tags.length > 0) {
            pauseTags.innerText = meta.tags.slice(0, 3).join(' • ');
            pauseTags.style.display = 'inline-block';
            hasMeta = true;
        } else {
            pauseTags.style.display = 'none';
        }

        pauseMeta.style.display = hasMeta ? 'flex' : 'none';

        // Populate Starring Cast Overlay
        window.currentMeta = meta;
        currentCastList = (meta.actors || []).filter(actor => {
            const r = (actor.role || '').trim().toLowerCase();
            return r !== 'director' && r !== 'creator' && r !== 'writer' && r !== 'producer' && r !== 'executive producer';
        });

        window.setPauseCastMode = function(mode) {
            pauseCastMode = (mode === 'va') ? 'va' : 'character';
            const charBtn = document.getElementById('pauseCastCharBtn');
            const vaBtn = document.getElementById('pauseCastVABtn');
            if (charBtn && vaBtn) {
                if (pauseCastMode === 'va') {
                    charBtn.classList.remove('active');
                    vaBtn.classList.add('active');
                } else {
                    charBtn.classList.add('active');
                    vaBtn.classList.remove('active');
                }
            }
            renderPauseCastOverlay();
        };

        window.togglePauseCastMode = function(e) {
            if (e) e.stopPropagation();
            window.setPauseCastMode(pauseCastMode === 'character' ? 'va' : 'character');
        };

        function getCastCardInfo(actor, isVaMode, isAnimationTitle) {
            const role = (actor.role || '').trim();
            const hasVoiceActor = actor.voiceActorName && actor.voiceActorName.trim().length > 0;
            const isVoiceExplicit = /\(voice(?:\s+actor)?\)/i.test(role);


            if (hasVoiceActor) {
                if (isVaMode) {
                    const charName = actor.name || '';
                    return {
                        badge: 'VOICE ACTOR',
                        mainName: actor.voiceActorName,
                        mainImg: actor.voiceActorImage || actor.image,
                        secName: actor.name,
                        secImg: actor.image,
                        subline: charName ? `Voice of ${charName}` : (role ? `as ${role}` : ''),
                    };
                } else {
                    return {
                        badge: 'CHARACTER',
                        mainName: actor.name || 'Unknown',
                        mainImg: actor.image,
                        secName: actor.voiceActorName,
                        secImg: actor.voiceActorImage,
                        subline: `VA: ${actor.voiceActorName}`,
                    };
                }
            }

            if (isVoiceExplicit || (isAnimationTitle && role.length > 0)) {
                const cleanChar = role.replace(/\s*\((?:voice|voice\s+actor)\)/i, '').trim();
                return {
                    badge: 'VOICE ACTOR',
                    mainName: actor.name || 'Unknown',
                    mainImg: actor.image,
                    secName: null,
                    secImg: null,
                    subline: cleanChar ? `Voice of ${cleanChar}` : (role ? `as ${role}` : ''),
                };
            }

            // Live-action
            let subline = '';
            if (role.length > 0) {
                subline = role.toLowerCase().startsWith('as ') ? role : `as ${role}`;
            }
            return {
                badge: 'STARRING CAST',
                mainName: actor.name || 'Unknown',
                mainImg: actor.image,
                secName: null,
                secImg: null,
                subline: subline,
            };
        }

        function renderPauseCastOverlay() {
            const pauseCast = document.getElementById('pauseInfoCast');
            const castListEl = document.getElementById('pauseInfoCastList');
            const starringLabel = document.getElementById('pauseInfoStarringLabel');
            const animeSwitchEl = document.getElementById('pauseCastAnimeSwitch');
            const showcaseEl = document.getElementById('pauseCastShowcase');
            const posterEl = document.getElementById('pauseCastShowcasePoster');
            const fallbackEl = document.getElementById('pauseCastShowcaseFallback');
            const nameEl = document.getElementById('pauseCastShowcaseName');
            const roleEl = document.getElementById('pauseCastShowcaseRole');
            const showcaseBadge = showcaseEl ? showcaseEl.querySelector('.pause-cast-showcase-badge') : null;

            if (!castListEl) return;

            const castSignature = `${pauseCastMode}:${(currentCastList || []).map(a => `${a.name}:${a.role}:${a.voiceActorName || ''}:${a.image || ''}`).join('|')}`;
            if (castListEl._lastCastSignature === castSignature && castListEl.children.length === Math.min((currentCastList || []).length, 6)) {
                if (pauseCast) pauseCast.style.display = 'flex';
                return;
            }
            castListEl._lastCastSignature = castSignature;
            castListEl.innerHTML = '';

            if (!currentCastList || currentCastList.length === 0) {
                if (pauseCast) pauseCast.style.display = 'none';
                if (showcaseEl) showcaseEl.classList.remove('active');
                return;
            }

            const hasDualCast = currentCastList.some(actor => actor.voiceActorName && actor.voiceActorName.trim().length > 0);
            const currentTags = (window.currentMeta && window.currentMeta.tags) ? window.currentMeta.tags : [];
            const isAnimationTitle = currentTags.some(t => /^(?:animation|anime)$/i.test((t || '').trim())) || (currentCastList.length > 0 && currentCastList.every(a => a.isAnime));
            const isVoiceCast = isAnimationTitle || (hasDualCast && pauseCastMode === 'va');

            if (animeSwitchEl) {
                animeSwitchEl.style.display = hasDualCast ? 'inline-flex' : 'none';
            }
            if (starringLabel) {
                starringLabel.textContent = isVoiceCast ? 'VOICE CAST' : 'STARRING';
            }

            const charBtn = document.getElementById('pauseCastCharBtn');
            const vaBtn = document.getElementById('pauseCastVABtn');
            if (charBtn && vaBtn) {
                if (pauseCastMode === 'va') {
                    charBtn.classList.remove('active');
                    vaBtn.classList.add('active');
                } else {
                    charBtn.classList.add('active');
                    vaBtn.classList.remove('active');
                }
            }

            if (showcaseEl && !showcaseEl.dataset.bound) {
                showcaseEl.dataset.bound = 'true';
                showcaseEl.addEventListener('mouseenter', () => {
                    if (window._castShowcaseHideTimer) {
                        clearTimeout(window._castShowcaseHideTimer);
                        window._castShowcaseHideTimer = null;
                    }
                });
                showcaseEl.addEventListener('mouseleave', () => {
                    if (window._castShowcaseHideTimer) clearTimeout(window._castShowcaseHideTimer);
                    window._castShowcaseHideTimer = setTimeout(() => {
                        if (showcaseEl) showcaseEl.classList.remove('active');
                    }, 250);
                });
            }

            const showActorInShowcase = (actor) => {
                if (!actor || !showcaseEl || !nameEl) return;
                if (window._castShowcaseHideTimer) {
                    clearTimeout(window._castShowcaseHideTimer);
                    window._castShowcaseHideTimer = null;
                }

                const info = getCastCardInfo(actor, pauseCastMode === 'va', isAnimationTitle);
                const initial = (info.mainName[0] || '?').toUpperCase();

                nameEl.textContent = info.mainName;

                if (roleEl) {
                    roleEl.textContent = info.subline;
                    roleEl.style.display = roleEl.textContent ? 'block' : 'none';
                }

                if (showcaseBadge) {
                    showcaseBadge.textContent = info.badge;
                }

                if (info.mainImg && info.mainImg.trim().length > 0) {
                    if (posterEl) {
                        posterEl.src = info.mainImg;
                        posterEl.alt = info.mainName;
                        posterEl.style.display = 'block';
                        posterEl.onerror = () => {
                            posterEl.style.display = 'none';
                            if (fallbackEl) {
                                fallbackEl.textContent = initial;
                                fallbackEl.style.display = 'flex';
                            }
                        };
                    }
                    if (fallbackEl) fallbackEl.style.display = 'none';
                } else {
                    if (posterEl) {
                        posterEl.removeAttribute('src');
                        posterEl.style.display = 'none';
                    }
                    if (fallbackEl) {
                        fallbackEl.textContent = initial;
                        fallbackEl.style.display = 'flex';
                    }
                }

                showcaseEl.classList.add('active');
            };

            currentCastList.slice(0, 6).forEach(actor => {
                const card = document.createElement('div');
                card.className = 'pause-cast-card';

                const isVaMode = (pauseCastMode === 'va');
                const info = getCastCardInfo(actor, isVaMode, isAnimationTitle);

                const safeMainName = escapeHtml(info.mainName);
                const initial = escapeHtml((info.mainName || '?')[0].toUpperCase());
                const safeMainImg = safeImageUrl(info.mainImg);
                const safeSecImg = safeImageUrl(info.secImg);

                let avatarHtml = '';
                if (safeMainImg) {
                    avatarHtml = `<img class="pause-cast-avatar" src="${safeMainImg}" alt="${safeMainName}" />`;
                } else {
                    avatarHtml = `<div class="pause-cast-avatar-fallback">${initial}</div>`;
                }

                let badgeHtml = '';
                const badgeTitle = isVaMode ? 'Click to show Character' : 'Click to show Voice Cast';
                if (safeSecImg) {
                    badgeHtml = `<img class="pause-cast-va-badge" src="${safeSecImg}" alt="${escapeHtml(info.secName || '')}" title="${badgeTitle}" onclick="window.togglePauseCastMode(event)" />`;
                } else if (info.secName && info.secName.trim().length > 0) {
                    const icon = isVaMode ? '🎭' : '🎙';
                    badgeHtml = `<div class="pause-cast-va-badge-icon" title="${badgeTitle}" onclick="window.togglePauseCastMode(event)">${icon}</div>`;
                }

                const roleHtml = info.subline ? `<div class="pause-cast-role">${escapeHtml(info.subline)}</div>` : '';

                card.innerHTML = `
                    <div class="pause-cast-avatar-wrap" ${hasDualCast ? `title="${badgeTitle}" onclick="window.togglePauseCastMode(event)"` : ''}>
                        ${avatarHtml}
                        ${badgeHtml}
                    </div>
                    <div class="pause-cast-info">
                        <div class="pause-cast-name">${safeMainName}</div>
                        ${roleHtml}
                    </div>
                `;
                if (safeMainImg) {
                    const imgEl = card.querySelector('.pause-cast-avatar');
                    if (imgEl) {
                        imgEl.addEventListener('error', () => {
                            const fallback = document.createElement('div');
                            fallback.className = 'pause-cast-avatar-fallback';
                            fallback.textContent = (info.mainName || '?')[0].toUpperCase();
                            imgEl.replaceWith(fallback);
                        }, { once: true });
                    }
                }

                card.addEventListener('mouseenter', () => {
                    showActorInShowcase(actor);
                });
                card.addEventListener('mouseleave', () => {
                    if (window._castShowcaseHideTimer) clearTimeout(window._castShowcaseHideTimer);
                    window._castShowcaseHideTimer = setTimeout(() => {
                        if (showcaseEl) showcaseEl.classList.remove('active');
                    }, 250);
                });

                castListEl.appendChild(card);
            });

            if (pauseCast) pauseCast.style.display = 'flex';
        }

        // Link Probing Overlay Logic
        const pOverlay = document.getElementById('linkProbingOverlay');
        const isProbingActive = pOverlay && pOverlay.classList.contains('active') && !pOverlay.classList.contains('dismissing');

        // Pause cast overlay is never visible during probing — skip DOM work to avoid compositor invalidation.
        if (!isProbingActive) {
            renderPauseCastOverlay();
            triggerMaturityAdvisory();
        }
        const pList = document.getElementById('linkProbingList');
        const pStatus = document.getElementById('linkProbingStatus');

        if (meta.isExhausted === true) {
            userDismissedProbing = false;
            _wasProbingExhausted = true;
        } else if (_wasProbingExhausted) {
            _wasProbingExhausted = false;
            _probingMaxProgressPct = 18;
            _lastAppliedWaveProgress = '';
            _probingBufferedSec = 0;
        }

        if ((meta.isProbing === true || meta.isExhausted === true) && !userDismissedProbing) {
            // Only re-show the overlay if it isn't already mid-dismiss or dismissed.
            if (!pOverlay.classList.contains('dismissing')) {
                if (!pOverlay.classList.contains('active')) {
                    clearTimeout(hideTimer);
                    document.body.classList.remove('hidden-controls');
                    pOverlay.classList.add('active');
                }
            } else {
                // Overlay is mid-dismiss but Kotlin says scraping is still live — abort the
                // dismissal and snap back to active so the overlay never disappears and re-appears.
                cancelProbingDismissalAnimations();
                pOverlay.classList.remove('dismissing');
                pOverlay.classList.add('active');
                userDismissedProbing = false;
            }

            const resumeOvl = document.getElementById('resumeOverlay');
            if (resumeOvl) resumeOvl.style.display = 'none';

            const activeEpInfo = (meta.episodes || []).find(e => e.isActive);
            syncProbingEpisodeSubtitle(activeEpInfo);
            // Steady Live Status label
            const totalLinks = (meta.links || []).length;
            if (totalLinks > 0) {
                _probingHasDiscoveredSources = true;
            }
            const failedArr = meta.failedLinks || [];
            const failedCount = failedArr.length;
            if (failedCount > _probingFailedCount) {
                _probingBufferedSec = 0;
            } else if (meta.isScraping === true && totalLinks === 0 && failedCount === 0 && _probingFailedCount > 0) {
                _probingMaxProgressPct = 18;
                _lastAppliedWaveProgress = '';
                _probingBufferedSec = 0;
            }
            _probingTotalLinks = totalLinks;
            _probingFailedCount = failedCount;
            const lastFailed = failedArr[failedArr.length - 1];
            const currIdx = typeof meta.currentLinkIndex === 'number' ? meta.currentLinkIndex : -1;
            const currentLinkObj = currIdx >= 0 ? ((meta.links || []).find(l => l.index === currIdx) || (meta.links || [])[currIdx]) : null;
            const currQualityLabel = (currentLinkObj && currentLinkObj.quality && currentLinkObj.quality > 0 && currentLinkObj.quality !== 400) ? ` (${currentLinkObj.quality}p)` : '';

            // Update persistent source count badge in header with in-place text mutation
            const pBadge = document.getElementById('probingSourceCountBadge');
            if (pBadge) {
                if (totalLinks > 0) {
                    const badgeText = `${totalLinks} source${totalLinks === 1 ? '' : 's'} found`;
                    if (pBadge.textContent !== badgeText) {
                        pBadge.textContent = badgeText;
                    }
                    if (pBadge.style.display !== 'inline-flex') {
                        pBadge.style.display = 'inline-flex';
                    }
                } else if (!_probingHasDiscoveredSources && (!pList || !pList.querySelector('.link-probing-item'))) {
                    if (pBadge.style.display !== 'none') {
                        pBadge.style.display = 'none';
                    }
                }
            }


            if (pStatus) {
                if (failedCount >= totalLinks && totalLinks > 0) {
                    setProbingStatus(`All ${totalLinks} sources failed • Waiting for fallback…`, 'exhausted');
                } else if (failedCount > 0 && lastFailed) {
                    cancelProbingDismissalAnimations();
                    userDismissedProbing = false;
                    pOverlay.classList.remove('dismissing');
                    const failedLinkObj = (meta.links || []).find(l => (lastFailed.url && l.url === lastFailed.url) || l.index === lastFailed.index) || (meta.links || [])[lastFailed.index];
                    const failedName = failedLinkObj ? failedLinkObj.name : `Source ${failedCount}`;
                    const currName = currentLinkObj ? currentLinkObj.name : `Source ${currIdx + 1}`;
                    const failReason = lastFailed.reason ? ` (${lastFailed.reason})` : '';
                    setProbingStatus(`${failedName} failed${failReason} • Trying ${currName}${currQualityLabel}…`, 'failover');
                } else if (currIdx >= 0 && currentLinkObj) {
                    const currName = currentLinkObj.name || `Source ${currIdx + 1}`;
                    setProbingStatus(`Connecting to ${currName}${currQualityLabel}…`, 'connecting');
                } else if (currIdx < 0 && totalLinks > 0) {
                    setProbingStatus(`Found ${totalLinks} source${totalLinks === 1 ? '' : 's'} • Selecting preferred link…`, 'selecting');
                } else if (!_probingHasDiscoveredSources) {
                    setProbingStatus('Discovering streaming sources…', 'discovering');
                }
            }

            window._latestProbingMeta = meta;
            if (probingDetailsExpanded) {
                reconcileProbingList(meta);
            } else if (pList) {
                const initialSpinner = pList.querySelector('.probing-initial-spinner');
                if (meta.links && meta.links.length > 0) {
                    if (initialSpinner) pList.removeChild(initialSpinner);
                } else if (!_probingHasDiscoveredSources && !meta.isExhausted && !initialSpinner && !pList.querySelector('.link-probing-item')) {
                    pList.innerHTML = `<div class="probing-initial-spinner">
                        <div class="link-spinner"><span></span></div>
                        <span>Discovering high-speed playback sources…</span>
                    </div>`;
                }
            }

            const pPlayBtn = document.getElementById('probingPlayBtn');
            if (pPlayBtn && (totalLinks > 0 || _probingHasDiscoveredSources) && pPlayBtn.style.display !== 'inline-flex') {
                pPlayBtn.style.display = 'inline-flex';
            }
        } else if (meta.isProbing === false && !meta.isExhausted) {
            // Kotlin finished link selection / dispatched link to engine.
            setProbingStatus('Buffering playback…', 'buffering');

            // Audio mode dismisses immediately since there are no video frames
            if (meta.isAudioMode) {
                dismissProbingOverlay();
            }
            
            // Highlight the successfully resolved link
            const pList = document.getElementById('linkProbingList');
            if (pList) {
                const activeProb = pList.querySelector('.link-probing-item.active');
                if (activeProb) {
                    activeProb.classList.remove('active');
                    activeProb.classList.add('success');
                    const badgeContainer = activeProb.querySelector('.link-badge-container') || activeProb.querySelector('div:last-child');
                    if (badgeContainer) {
                        badgeContainer.innerHTML = '<span class="link-status-badge ready"><svg width="12" height="12" viewBox="0 0 24 24" fill="currentColor"><path d="M9 16.2L4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4L9 16.2z"/></svg> READY</span>';
                    }
                }
            }
        }

        // Handle Exhausted / Failure State
        const errActions = document.getElementById('linkProbingErrorActions');
        const normActions = document.getElementById('linkProbingActions');
        const canSkipProbing = (meta.links && meta.links.length > 0) || _probingHasDiscoveredSources;
        if (meta.isExhausted === true) {
            userDismissedProbing = false;
            cancelProbingDismissalAnimations();
            if (_probingPacerTimer) {
                clearTimeout(_probingPacerTimer);
                _probingPacerTimer = null; _probingPacerPending = null; _probingPacerCurrentText = ''; _probingPacerCurrentPhase = '';
            }
            if (pOverlay) {
                pOverlay.classList.remove('dismissing');
                pOverlay.classList.add('active');
            }
            if (normActions && normActions.style.display !== 'none') normActions.style.display = 'none';
            if (errActions) {
                if (errActions.style.display !== 'flex') errActions.style.display = 'flex';
                const retryBtn = document.getElementById('probingRetryBtn');
                if (retryBtn) { retryBtn.style.opacity = ''; retryBtn.style.pointerEvents = ''; }
                const serversBtn = document.getElementById('probingServersBtn');
                if (serversBtn) serversBtn.style.display = (meta.links && meta.links.length > 0) ? 'inline-flex' : 'none';
            }
            applyProbingStatusDirect(meta.exhaustionReason || 'No streaming sources available', 'exhausted');
            const pList = document.getElementById('linkProbingList');
            if (pList && (!meta.links || meta.links.length === 0)) {
                pList.innerHTML = `
                    <div style="padding: 26px 16px; text-align: center; color: var(--text-secondary); font-size: 13.5px; line-height: 1.5;">
                        <svg viewBox="0 0 24 24" width="30" height="30" fill="rgba(255,255,255,0.3)" style="margin-bottom: 8px; display: block; margin-left: auto; margin-right: auto;"><path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-2h2v2zm0-4h-2V7h2v6z"/></svg>
                        <span>No streaming sources available for this title.</span>
                    </div>
                `;
            }
        } else {
            if (errActions && errActions.style.display !== 'none') errActions.style.display = 'none';
            if (normActions) {
                const nextNormDisplay = (meta.isProbing === true && canSkipProbing) ? 'flex' : 'none';
                if (normActions.style.display !== nextNormDisplay) normActions.style.display = nextNormDisplay;
            }
        }

        evaluateResumeOverlay();
        evaluateUIStates();
        // Episodes
        if (meta.episodes && meta.episodes.length > 0) {
            episodesBtn.classList.remove('hidden');
            episodesData = meta.episodes;
            const collectionLabels = getEpisodeCollectionLabels(meta.episodes, meta);
            const drawerHeading = collectionLabels.heading;

            const epPanelTitle = document.getElementById('epPanelTitle');
            if (epPanelTitle) {
                epPanelTitle.innerText = drawerHeading;
            }
            const showTitle = resolveShowDisplayTitle(meta);

            const epSeriesTitle = document.getElementById('epSeriesTitle');
            if (epSeriesTitle) {
                epSeriesTitle.innerText = showTitle || meta.title || '';
            }
            const epDrawerHeaderTitle = document.getElementById('epDrawerHeaderTitle');
            if (epDrawerHeaderTitle) {
                epDrawerHeaderTitle.innerText = showTitle || drawerHeading;
                epDrawerHeaderTitle.style.display = 'block';
            }
            const episodesBtnTitle = episodesBtn ? episodesBtn.querySelector('.capsule-title') : null;
            if (episodesBtnTitle) {
                episodesBtnTitle.innerText = drawerHeading;
            }
            if (episodesBtn) {
                episodesBtn.title = `Browse ${drawerHeading} (Hotkey: E)`;
            }
            const spoilerMediaKey = showTitle || meta.title || '';
            if (window._lastSpoilerMediaKey !== undefined && window._lastSpoilerMediaKey !== spoilerMediaKey) {
                if (typeof isEpisodesSpoilerRevealed !== 'undefined') {
                    isEpisodesSpoilerRevealed = false;
                }
            }
            window._lastSpoilerMediaKey = spoilerMediaKey;
            const nerdStatsKey = `${meta.title || ''}:${meta.currentLinkIndex ?? ''}`;
            if (window._lastNerdStatsKey !== undefined && window._lastNerdStatsKey !== nerdStatsKey) {
                if (typeof window.resetNerdStats === 'function') window.resetNerdStats();
            }
            window._lastNerdStatsKey = nerdStatsKey;
            if (typeof syncSpoilerButtonUi === 'function') {
                syncSpoilerButtonUi();
            }
            const epPanelSub = document.getElementById('epPanelSub');
            if (epPanelSub) {
                const countUnit = meta.episodes.length === 1 ? collectionLabels.unitSingular : collectionLabels.unitPlural;
                epPanelSub.innerText = `${meta.episodes.length} ${countUnit}`;
            }

            // Detect unique seasons (regular seasons > 0 first, Specials <= 0 after)
            const rawSeasons = [...new Set(meta.episodes.map(ep => ep.season !== undefined && ep.season !== null ? ep.season : 1))];
            const seasons = sortSeasonNumbers(rawSeasons);

            // Populate Show Identity in Drawer Sidebar
            const epLogo = document.getElementById('epDrawerLogo');
            const epFallbackTitle = document.getElementById('epDrawerTitleFallback');
            const epMetaRow = document.getElementById('epDrawerMetaRow');
            const epPlot = document.getElementById('epDrawerPlot');

            if (meta.logoUrl && meta.logoUrl.trim().length > 0) {
                if (epLogo) {
                    epLogo.onerror = () => {
                        epLogo.style.display = 'none';
                        if (epFallbackTitle) { epFallbackTitle.innerText = showTitle || meta.title || ''; epFallbackTitle.style.display = 'block'; }
                    };
                    epLogo.src = meta.logoUrl;
                    epLogo.style.display = 'block';
                }
                if (epFallbackTitle) epFallbackTitle.style.display = 'none';
            } else {
                if (epLogo) epLogo.style.display = 'none';
                if (epFallbackTitle) { epFallbackTitle.innerText = showTitle || meta.title || ''; epFallbackTitle.style.display = 'block'; }
            }

            if (epMetaRow) {
                const metaItems = [];
                if (meta.year) metaItems.push(meta.year);
                if (meta.genres && meta.genres.length > 0) {
                    metaItems.push(meta.genres.slice(0, 2).join(', '));
                } else if (meta.type) {
                    metaItems.push(meta.type);
                }
                if (seasons.length > 0) {
                    metaItems.push(`${seasons.length} ${seasons.length === 1 ? 'Season' : 'Seasons'}`);
                }
                if (metaItems.length > 0) {
                    epMetaRow.innerText = metaItems.join(' • ');
                    epMetaRow.style.display = 'flex';
                } else {
                    epMetaRow.style.display = 'none';
                }
            }

            if (epPlot) {
                const plotText = (meta.plot || meta.description || '').trim();
                if (plotText.length > 0) {
                    epPlot.innerText = plotText;
                    epPlot.style.display = '-webkit-box';
                } else {
                    epPlot.style.display = 'none';
                }
            }

            const sChipsBar = document.getElementById('seasonChipsBar');
            const activeEp = meta.episodes.find(e => e.isActive);
            const activeSeason = activeEp && activeEp.season !== undefined && activeEp.season !== null ? activeEp.season : seasons[0];

            if (currentSelectedSeason === null || !seasons.includes(currentSelectedSeason)) {
                currentSelectedSeason = activeSeason;
            }

            if (seasonSelectWrap) {
                seasonSelectWrap.style.display = seasons.length > 1 ? 'flex' : 'none';
            }
            if (sChipsBar) {
                const seasonsHtml = seasons.map(s => {
                    const isSActive = (s === currentSelectedSeason);
                    return `<button type="button" class="ep-season-btn ${isSActive ? 'active' : ''}" data-season="${s}" onclick="onSeasonChipClick(${s})">
                        <span class="ep-season-title">${formatSeasonLabel(s)}</span>
                    </button>`;
                }).join('');
                if (sChipsBar._lastSeasonsHtml !== seasonsHtml) {
                    sChipsBar.innerHTML = seasonsHtml;
                    sChipsBar._lastSeasonsHtml = seasonsHtml;
                }
            }
            const listEl = document.getElementById('episodesList');
            const epPanel = document.getElementById('episodesPanel');
            const isEpPanelOpen = epPanel && epPanel.classList.contains('open');
            if (isEpPanelOpen && listEl && listEl.children.length > 0) {
                const savedScrollTop = listEl.scrollTop;
                renderFilteredEpisodes(currentSelectedSeason, typeof currentSelectedChunk !== 'undefined' ? currentSelectedChunk : -1, false);
                if (listEl.scrollTop !== savedScrollTop) listEl.scrollTop = savedScrollTop;
            } else {
                renderFilteredEpisodes(currentSelectedSeason, -1, false);
            }

            const activeIdx = meta.episodes.findIndex(e => e.isActive);
            const nextCandidate = (activeIdx !== -1 && activeIdx < meta.episodes.length - 1) ? meta.episodes[activeIdx + 1] : null;
            const isNextCandidateLocked = !!(nextCandidate && (nextCandidate.isLocked || (nextCandidate.id && (nextCandidate.id.startsWith('unreleased_') || nextCandidate.id.startsWith('synthetic_') || nextCandidate.id === 'null' || nextCandidate.id === '{}' || nextCandidate.id === '[]' || !nextCandidate.id.trim()))));
            if (nextCandidate && !isNextCandidateLocked) nextEpBtn?.classList.remove('hidden');
            else nextEpBtn?.classList.add('hidden');
        } else {
            episodesData = [];
            episodesBtn.classList.add('hidden');
            nextEpBtn.classList.add('hidden');
        }
        // Links / Servers
        if (meta.links && meta.links.length > 0) {
            linksData = meta.links;
            const filterWrap = document.getElementById('serversFilterWrap');
            if (filterWrap) {
                const nextFilterDisplay = meta.links.length > 1 ? 'block' : 'none';
                if (filterWrap.style.display !== nextFilterDisplay) {
                    filterWrap.style.display = nextFilterDisplay;
                }
            }
            if (!isServersViewOpen()) {
                _serversListDirty = true;
                const serverSub = document.getElementById('serverSubtitle');
                if (serverSub) {
                    const nextSub = `${meta.links.length} source${meta.links.length !== 1 ? 's' : ''} available`;
                    if (serverSub.innerText !== nextSub) serverSub.innerText = nextSub;
                }
            } else {
                _serversListDirty = false;
                renderFilteredServers();
            }
        } else {
            linksData = [];
            serverSourcePager.hide();
            _serversListDirty = false;
            const serverSub = document.getElementById('serverSubtitle');
            if (serverSub) serverSub.innerText = '0 sources available';
            const sList = document.getElementById('serversList');
            if (sList) {
                sList.innerHTML = '';
                sList._lastSignature = null;
            }
        }
        // Audio Tracks
        let audioHtml = '';
        const renderedAudioNames = new Set();

        // 1. Native MPV Audio Tracks (already attached to MPV engine)
        if (meta.audioTracks && meta.audioTracks.length > 0) {
            for (const t of meta.audioTracks) {
                const displayName = t.name || ('Track ' + t.id);
                renderedAudioNames.add(displayName.toLowerCase().trim());
                const normalized = normalizeAudioName(displayName);
                if (normalized) renderedAudioNames.add(normalized);

                audioHtml += `
                    <div class="track-item ${t.isSelected ? 'active' : ''}" data-cs3-action="setAudioTrack" data-cs3-value="${escapeHtml(t.id)}" data-cs3-close="panels">
                        <span class="track-check">${t.isSelected ? SVGS.check : ''}</span>
                        <span class="track-name">${escapeHtml(displayName)}</span>
                    </div>`;
            }
        }

        // 2. Lazy Proxy Audio Tracks (available alternative languages)
        if (meta.lazyAudioTracks && meta.lazyAudioTracks.length > 0) {
            for (const t of meta.lazyAudioTracks) {
                const displayName = t.name;
                const normalized = normalizeAudioName(displayName);
                const isAlreadyAttached = (meta.activeLazyAudioTrackUrl && meta.activeLazyAudioTrackUrl === t.url);
                const isNameRendered = renderedAudioNames.has(displayName.toLowerCase().trim()) || (normalized && renderedAudioNames.has(normalized));

                if (!isAlreadyAttached && !isNameRendered) {
                    audioHtml += `
                        <div class="track-item" data-cs3-action="loadLazyAudioTrack" data-cs3-value="${escapeHtml(t.url)}" data-cs3-close="panels">
                            <span class="track-check"></span>
                            <span class="track-name">${escapeHtml(displayName)}</span>
                        </div>`;
                }
            }
        }
        const audioListElem = document.getElementById('audioList');
        if (audioListElem && audioListElem._lastAudioHtml !== audioHtml) {
            audioListElem.innerHTML = audioHtml || `<div style="padding:10px 20px;font-size:13px;color:#666;">No audio tracks</div>`;
            audioListElem._lastAudioHtml = audioHtml;
        }

        // Video Tracks (Qualities)
        let videoHtml = '';
        const renderedVideoNames = new Set();

        // 1. Lazy Video Quality Variants (from HLS / DASH manifests)
        if (meta.lazyVideoTracks && meta.lazyVideoTracks.length > 0) {
            const anyMatched = meta.lazyVideoTracks.some(t => isTrackMatchingResolution(t.name, t.url, meta));

            meta.lazyVideoTracks.forEach((t, index) => {
                const displayName = t.name;
                renderedVideoNames.add(displayName.toLowerCase().trim());
                const hd = isTrackHD(displayName, meta);
                const resBadge = `<span class="srv-badge ${hd ? 'hd' : 'sd'}">${hd ? 'HD' : 'SD'}</span>`;
                
                const isActive = anyMatched 
                    ? isTrackMatchingResolution(t.name, t.url, meta)
                    : (index === 0);
                    
                videoHtml += `
                    <div class="track-item ${isActive ? 'active' : ''}" data-cs3-action="loadLazyVideoTrack" data-cs3-value="${escapeHtml(t.url)}" data-cs3-close="panels">
                        <span class="track-check">${isActive ? SVGS.check : ''}</span>
                        <span class="track-name">${escapeHtml(displayName)} ${resBadge}</span>
                    </div>`;
            });
        }

        // 2. Native MPV Video Tracks (if multiple native video tracks exist)
        if (meta.videoTracks && meta.videoTracks.length > 1) {
            for (const t of meta.videoTracks) {
                const displayName = t.name || ('Track ' + t.id);
                if (!renderedVideoNames.has(displayName.toLowerCase().trim())) {
                    const hd = isTrackHD(displayName, meta);
                    const resBadge = `<span class="srv-badge ${hd ? 'hd' : 'sd'}">${hd ? 'HD' : 'SD'}</span>`;
                    videoHtml += `
                        <div class="track-item ${t.isSelected ? 'active' : ''}" data-cs3-action="setVideoTrack" data-cs3-value="${escapeHtml(t.id)}" data-cs3-close="panels">
                            <span class="track-check">${t.isSelected ? SVGS.check : ''}</span>
                            <span class="track-name">${escapeHtml(displayName)} ${resBadge}</span>
                        </div>`;
                }
            }
        } else if (meta.videoTracks && meta.videoTracks.length === 1 && videoHtml === '') {
            const t = meta.videoTracks[0];
            const displayName = meta.resolution || t.name || 'Auto';
            const hd = isTrackHD(displayName, meta);
            const resBadge = `<span class="srv-badge ${hd ? 'hd' : 'sd'}">${hd ? 'HD' : 'SD'}</span>`;
            videoHtml += `
                <div class="track-item active" data-cs3-action="setVideoTrack" data-cs3-value="${escapeHtml(t.id)}" data-cs3-close="panels">
                    <span class="track-check">${SVGS.check}</span>
                    <span class="track-name">${escapeHtml(displayName)} ${resBadge}</span>
                </div>`;
        }
        const videoListElem = document.getElementById('videoList');
        if (videoListElem && videoListElem._lastVideoHtml !== videoHtml) {
            videoListElem.innerHTML = videoHtml || `<div style="padding:10px 20px;font-size:13px;color:#666;">Auto (Default)</div>`;
            videoListElem._lastVideoHtml = videoHtml;
        }

        // Update the capsule button badge with the active resolution or 'Auto'
        let fallbackTrackName = '';
        if (meta.videoTracks && meta.videoTracks.length > 0) {
            const sel = meta.videoTracks.find(t => t.isSelected);
            if (sel && sel.name) fallbackTrackName = sel.name;
        }
        if ((!meta.resolution || meta.resolution === 'Auto') && meta.links) {
            const currIdx = typeof currentLinkIndex === 'number' && currentLinkIndex >= 0 ? currentLinkIndex : 0;
            const activeLink = meta.links[currIdx] || meta.links.find(l => l.isActive);
            if (activeLink && typeof activeLink.quality === 'number' && activeLink.quality > 0 && activeLink.quality !== 400) {
                const linkQ = activeLink.quality >= 2160 ? '4K' : `${activeLink.quality}p`;
                if (!fallbackTrackName) fallbackTrackName = linkQ;
            }
        }
        const activeQualityLabel = formatStandardQualityLabel(meta.resolution, fallbackTrackName);
        const qBadge = document.getElementById('qualityServerBadge');
        if (qBadge) qBadge.innerText = activeQualityLabel;

        // Subtitle Tracks
        const formatSubItemContent = (rawName) => {
            const cleanName = (rawName || '').trim();
            if (!cleanName || cleanName.toLowerCase() === 'off') {
                return `<div class="sub-content-wrap"><span class="sub-lang-title">${cleanName || 'Off'}</span></div>`;
            }
            if (cleanName.includes(' • ')) {
                const parts = cleanName.split(' • ');
                const langPart = escapeHtml(parts[0].trim());
                const releasePart = escapeHtml(parts.slice(1).join(' • ').trim());
                return `
                    <div class="sub-content-wrap">
                        <div class="sub-primary-row">
                            <span class="sub-lang-title">${langPart}</span>
                        </div>
                        ${releasePart ? `<span class="sub-release-title" title="${releasePart}">${releasePart}</span>` : ''}
                    </div>`;
            }
            return `<div class="sub-content-wrap"><span class="sub-lang-title">${escapeHtml(cleanName)}</span></div>`;
        };

        let subHtml = '';
        const noSub = !(meta.subTracks && meta.subTracks.some(t => t.isSelected));
        subHtml += `<div class="sub-item ${noSub ? 'active' : ''}" onclick="send('setSubtitleTrack','');closeAllPanels();">
                    <span class="check-icon">${noSub ? SVGS.check : ''}</span>
                    ${formatSubItemContent('Off')}
                </div>`;
        if (meta.subTracks && meta.subTracks.length > 0) {
            subHtml += meta.subTracks.map(t => {
                const displayName = t.name || ('Track ' + t.id);
                return `
                    <div class="sub-item ${t.isSelected ? 'active' : ''}" data-cs3-action="setSubtitleTrack" data-cs3-value="${escapeHtml(t.id)}" data-cs3-close="panels">
                        <span class="check-icon">${t.isSelected ? SVGS.check : ''}</span>
                        ${formatSubItemContent(displayName)}
                    </div>`;
            }).join('');
        }
        if (meta.lazySubTracks && meta.lazySubTracks.length > 0) {
            // Deduplicate against the already rendered native tracks to prevent lazy duplicates
            const lazyUnique = meta.lazySubTracks.filter(t => !subHtml.includes(t.name));
            subHtml += lazyUnique.map(t => `
                <div class="sub-item" data-cs3-action="loadLazySubtitleTrack" data-cs3-value="${escapeHtml(t.url)}" data-cs3-close="panels">
                    <span class="check-icon"></span>
                    ${formatSubItemContent(t.name)}
                </div>`).join('');
        }

        const subListElem = document.getElementById('subList');
        if (subListElem && subListElem._lastSubHtml !== subHtml) {
            subListElem.innerHTML = subHtml;
            subListElem._lastSubHtml = subHtml;
        }

        // Auto-populate search query with title whenever metadata arrives
        const searchInput = document.getElementById('subSearchQuery');
        if (searchInput && !searchInput._userEdited && meta.title) {
            searchInput.value = meta.title;
            searchInput._defaultTitle = meta.title;
        }
        const subFontInput = document.getElementById('subFontInput');
        if (subFontInput && meta.availableSubtitleFonts !== undefined) {
            let optionsHtml = '';
            meta.availableSubtitleFonts.forEach(font => {
                const label = font === 'Inter' ? 'Inter (Default)' : font;
                optionsHtml += `<option value="${escapeHtml(font)}" style="background:#222;">${escapeHtml(label)}</option>`;
            });
            if (subFontInput._lastOptionsHtml !== optionsHtml) {
                subFontInput.innerHTML = optionsHtml;
                subFontInput._lastOptionsHtml = optionsHtml;
            }
            subFontInput.value = meta.activeSubtitleFont || 'Inter';
        }

        // Subtitle Processing & Overrides Toggle States
        if (meta.activeSubtitleOverrideEnabled !== undefined) {
            subOverrideVisible = meta.activeSubtitleOverrideEnabled === true;
            const btnOverride = document.getElementById('btnToggleSubOverride');
            if (btnOverride) {
                btnOverride.classList.toggle('active', subOverrideVisible);
            }
        }
        if (meta.activeSubtitleRemoveCaptions !== undefined) {
            subCaptionsFilterOn = meta.activeSubtitleRemoveCaptions === true;
            const btnCaptions = document.getElementById('btnToggleSubCaptions');
            if (btnCaptions) {
                btnCaptions.classList.toggle('active', subCaptionsFilterOn);
            }
        }
        if (meta.activeSubtitleRemoveBloat !== undefined) {
            subBloatFilterOn = meta.activeSubtitleRemoveBloat === true;
            const btnBloat = document.getElementById('btnToggleSubBloat');
            if (btnBloat) {
                btnBloat.classList.toggle('active', subBloatFilterOn);
            }
        }
        if (meta.activeSubtitleUppercase !== undefined) {
            subUppercaseOn = meta.activeSubtitleUppercase === true;
            const btnUpper = document.getElementById('btnToggleSubUppercase');
            if (btnUpper) {
                btnUpper.classList.toggle('active', subUppercaseOn);
            }
        }

        // Subtitle Text Color Palette
        if (meta.activeSubtitleColor) {
            document.querySelectorAll('#subTextColorPalette .desktop-color-dot').forEach(d => {
                if (d.dataset.color && d.dataset.color.toLowerCase() === meta.activeSubtitleColor.toLowerCase()) {
                    document.querySelectorAll('#subTextColorPalette .desktop-color-dot').forEach(x => x.classList.remove('active'));
                    d.classList.add('active');
                }
            });
        }

        // Helper for slider progress fill
        const updateSliderFillHelper = (slider) => {
            if (!slider) return;
            const min = parseFloat(slider.min) || 0;
            const max = parseFloat(slider.max) || 100;
            const current = parseFloat(slider.value) || 0;
            const pct = Math.max(0, Math.min(100, ((current - min) / (max - min)) * 100));
            slider.style.setProperty('--slider-pct', `${pct}%`);
        };

        // Font Size Slider
        if (meta.activeSubtitleSize) {
            const slider = document.getElementById('subSizeSlider');
            if (slider) {
                slider.value = meta.activeSubtitleSize;
                updateSliderFillHelper(slider);
                const badge = document.getElementById('subSizeVal');
                if (badge) badge.innerText = `${meta.activeSubtitleSize}px`;
            }
        }

        // Vertical Position Slider
        if (meta.activeSubtitlePos) {
            const parsedPos = parseInt(meta.activeSubtitlePos, 10);
            if (!isNaN(parsedPos)) {
                window.userBaseSubPos = parsedPos;
            }
            const slider = document.getElementById('subPosSlider');
            if (slider) {
                slider.value = meta.activeSubtitlePos;
                updateSliderFillHelper(slider);
                const badge = document.getElementById('subPosVal');
                if (badge) badge.innerText = `${meta.activeSubtitlePos}%`;
            }
            if (typeof updateSubtitleOffset === 'function') {
                updateSubtitleOffset(!document.body.classList.contains('hidden-controls'));
            }
        }

        // Initialize Background Select
        if (meta.activeSubtitleBackground) {
            const bgSelect = document.getElementById('subBgInput');
            if (bgSelect) {
                bgSelect.value = meta.activeSubtitleBackground;
            }
            if (window.updateSubtitlePreview) window.updateSubtitlePreview();
        }

        // Advanced Subtitle Styles
        if (meta.activeSubtitleBorderColor) {
            document.querySelectorAll('#subBorderColorPalette .border-dot').forEach(d => {
                if (d.dataset.color && d.dataset.color.toLowerCase() === meta.activeSubtitleBorderColor.toLowerCase()) {
                    document.querySelectorAll('#subBorderColorPalette .border-dot').forEach(x => x.classList.remove('active'));
                    d.classList.add('active');
                }
            });
        }
        if (meta.activeSubtitleShadowColor) {
            document.querySelectorAll('#subShadowColorPalette .shadow-dot').forEach(d => {
                if (d.dataset.color && d.dataset.color.toLowerCase() === meta.activeSubtitleShadowColor.toLowerCase()) {
                    document.querySelectorAll('#subShadowColorPalette .shadow-dot').forEach(x => x.classList.remove('active'));
                    d.classList.add('active');
                }
            });
        }
        if (meta.activeSubtitleBorderSize) {
            const slider = document.getElementById('subBorderSizeSlider');
            if (slider) {
                slider.value = meta.activeSubtitleBorderSize;
                updateSliderFillHelper(slider);
                const badge = document.getElementById('subBorderSizeVal');
                if (badge) badge.innerText = `${meta.activeSubtitleBorderSize}px`;
            }
        }
        if (meta.activeSubtitleShadowOffset) {
            const slider = document.getElementById('subShadowOffsetSlider');
            if (slider) {
                slider.value = meta.activeSubtitleShadowOffset;
                updateSliderFillHelper(slider);
                const badge = document.getElementById('subShadowOffsetVal');
                if (badge) badge.innerText = `${meta.activeSubtitleShadowOffset}px`;
            }
        }
        if (meta.activeSubtitleBlur) {
            const slider = document.getElementById('subBlurSlider');
            if (slider) {
                slider.value = meta.activeSubtitleBlur;
                updateSliderFillHelper(slider);
                const badge = document.getElementById('subBlurVal');
                if (badge) badge.innerText = `${meta.activeSubtitleBlur}px`;
            }
        }
        
        let subBoldState = meta.activeSubtitleBold === 'yes';
        let subItalicState = meta.activeSubtitleItalic === 'yes';
        const btnBold = document.getElementById('btnSubBold');
        if (btnBold) {
            if (subBoldState) btnBold.classList.add('active');
            else btnBold.classList.remove('active');
        }
        const btnItalic = document.getElementById('btnSubItalic');
        if (btnItalic) {
            if (subItalicState) btnItalic.classList.add('active');
            else btnItalic.classList.remove('active');
        }

        if (window.updateSubtitlePreview) {
            window.updateSubtitlePreview();
        }

        // Audio Settings & Sync
        if (meta.audioNormalization !== undefined) {
            isAudioNormOn = meta.audioNormalization === true;
            document.getElementById('btnToggleAudioNorm')?.classList.toggle('active', isAudioNormOn);
        }
        if (meta.audioNormStrength) {
            document.querySelectorAll('#audioNormChips .chip').forEach(c => {
                c.classList.toggle('active', c.getAttribute('data-val') === meta.audioNormStrength);
            });
        }
        if (meta.audioSpatial !== undefined) {
            isAudioSpatialOn = meta.audioSpatial === true;
            document.getElementById('btnToggleAudioSpatial')?.classList.toggle('active', isAudioSpatialOn);
        }
        if (meta.audioEqPreset) {
            document.querySelectorAll('#audioEqChips .chip').forEach(c => {
                c.classList.toggle('active', c.getAttribute('data-val') === meta.audioEqPreset);
            });
        }
        if (meta.audioVolumeMax !== undefined) {
            isVolumeMaxOn = meta.audioVolumeMax === true;
            document.getElementById('btnToggleVolumeMax')?.classList.toggle('active', isVolumeMaxOn);
            if (volumeBar) {
                volumeBar.max = isVolumeMaxOn ? '200' : '100';
            }
        }
        if (meta.audioDelay !== undefined && typeof meta.audioDelay === 'number') {
            const slider = document.getElementById('audioDelaySlider');
            const val = document.getElementById('audioDelayVal');
            if (slider) slider.value = meta.audioDelay;
            if (val) val.innerText = `${meta.audioDelay >= 0 ? '+' : ''}${meta.audioDelay.toFixed(2)}s`;
        }

        // Shaders
        let shaderHtml = '';
        const noShaderActive = !meta.activeShader || meta.activeShader === 'None';
        shaderHtml += `<div class="sub-item ${noShaderActive ? 'active' : ''}" onclick="send('selectShader','None');closeAllPanels();">
            <span class="sub-name">None (Default)</span>
            <span class="check-icon">${SVGS.check}</span>
        </div>`;
        if (meta.shaders && meta.shaders.length > 0) {
            shaderHtml += meta.shaders.map(s => `
                <div class="sub-item ${s === meta.activeShader ? 'active' : ''}" data-cs3-action="selectShader" data-cs3-value="${escapeHtml(s)}" data-cs3-close="panels">
                    <span class="sub-name">${escapeHtml(String(s).replace('.glsl', ''))}</span>
                    <span class="check-icon">${SVGS.check}</span>
                </div>
            `).join('');
        }
        const shaderListEl = document.getElementById('shaderList');
        if (shaderListEl && shaderListEl._lastShaderHtml !== shaderHtml) {
            shaderListEl.innerHTML = shaderHtml;
            shaderListEl._lastShaderHtml = shaderHtml;
        }

        // ── Chapters Handling ─────────────────────────────────────────
        _cachedChapters = meta.chapters || [];
        _activeChapterIndex = typeof meta.currentChapterIndex === 'number' ? meta.currentChapterIndex : -1;
        
        if (_cachedChapters && _cachedChapters.length > 0) {
            chaptersBtn?.classList.remove('hidden');
        } else {
            chaptersBtn?.classList.add('hidden');
            if (document.getElementById('chaptersPanel')?.classList.contains('open')) {
                closeAllPanels();
            }
        }
        
        // ── Skip Intervals & Active Skip Button ─────────────────────────
        _cachedSkipIntervals = meta.skipIntervals || [];
        const skipBtn = document.getElementById('skipBtn');
        const skipBtnLabel = document.getElementById('skipBtnLabel');
        if (skipBtn) {
            const hasOpenPanel = isMenuOpen || document.body.classList.contains('panel-open') || !!document.querySelector('.panel.open, .ep-fullscreen-drawer.open');
            const activeInv = meta.activeSkipInterval || (_cachedSkipIntervals.find(inv => currentPosMs >= inv.startMs && currentPosMs < inv.endMs));
            if (activeInv && !hasOpenPanel) {
                if (skipBtnLabel) skipBtnLabel.innerText = activeInv.label || 'Skip Intro';
                skipBtn.style.display = 'flex';
            } else {
                skipBtn.style.display = 'none';
            }
        }

        renderChaptersList(_cachedChapters, _activeChapterIndex);
        renderSeekbarChapters(_cachedChapters, meta.skipIntervals);

        // ── Audio Mode State & UI Sync ─────────────────────────────────────
        const isAudioActive = !!meta.isAudioMode;
        const audioStationEl = document.getElementById('audioStation');
        if (isAudioActive) {
            const enteringAudioMode = !document.body.classList.contains('audio-mode-active');
            document.body.classList.add('audio-mode-active');
            if (audioStationEl) audioStationEl.style.display = 'flex';
            if (enteringAudioMode) updateAudioTimeline(window._latestStateBufferMs);
            if (typeof updateAudioRepeatUI === 'function') updateAudioRepeatUI();
            if (typeof updateAudioPlayPauseIcon === 'function') updateAudioPlayPauseIcon();
            if (globalIsPlaying || currentPosMs > 50 || meta.isProbing === false) {
                dismissProbingOverlay();
            }

            // Always allow "Return to Video" if video tracks exist or if stream is not exclusively audio
            const hasVideo = !meta.isAudioOnlyStream || (Array.isArray(meta.videoTracks) && meta.videoTracks.length > 0);
            const returnBtn = document.getElementById('audioReturnToVideoBtn');
            if (returnBtn) {
                returnBtn.style.display = hasVideo ? 'inline-flex' : 'none';
            }
        } else {
            document.body.classList.remove('audio-mode-active');
            if (audioStationEl) audioStationEl.style.display = 'none';
        }

        syncWaveformAnimation();
        const audioModeBtn = document.getElementById('audioModeBtn');
        if (audioModeBtn) {
            audioModeBtn.classList.toggle('active', isAudioActive);
        }

        const audioStationTitle = document.getElementById('audioStationTitle');
        const audioStationSub = document.getElementById('audioStationSubtitle');
        const audioStationCover = document.getElementById('audioStationCoverImg');
        const audioStationFallback = document.getElementById('audioStationCoverFallback');
        const audioStationBackdrop = document.getElementById('audioStationBackdrop');
        const audioStationYear = document.getElementById('audioStationYearChip');

        if (audioStationTitle) {
            const cleanScraperTitle = (raw) => {
                if (!raw) return '';
                const parts = raw.split(/\s*-\s*S\d+E\d+\s*-\s*/i);
                if (parts.length > 1 && parts[0].trim().toLowerCase() === parts[1].trim().toLowerCase()) {
                    return parts[0].trim();
                }
                return raw.trim();
            };

            const bookOrSeriesTitle = cleanScraperTitle(meta.title);

            if (activeEp && activeEp.title && !activeEp.title.toLowerCase().startsWith('episode')) {
                audioStationTitle.innerText = activeEp.title;
                if (audioStationSub) audioStationSub.innerText = bookOrSeriesTitle || 'Unknown Artist';
            } else if (activeEp) {
                let epStr = '';
                if (activeEp.season !== undefined && activeEp.season !== null && activeEp.episode) epStr = `${formatSeasonLabel(activeEp.season)} • Episode ${activeEp.episode}`;
                else if (activeEp.episode) epStr = `Episode ${activeEp.episode}`;
                audioStationTitle.innerText = epStr || bookOrSeriesTitle || 'Audio Stream';
                if (audioStationSub) audioStationSub.innerText = bookOrSeriesTitle || 'Audio Stream';
            } else {
                audioStationTitle.innerText = bookOrSeriesTitle || 'Audio Stream';
                if (audioStationSub) audioStationSub.innerText = (meta.plot && meta.plot.length < 80 && !meta.plot.includes('\n')) ? meta.plot : (meta.year ? String(meta.year) : 'Audio Stream');
            }
        }

        if (audioStationYear) {
            if (meta.year) {
                audioStationYear.innerText = String(meta.year);
                audioStationYear.style.display = 'inline-block';
            } else {
                audioStationYear.style.display = 'none';
            }
        }

        const coverUrl = (activeEp ? activeEp.posterUrl : '') || meta.backdropUrl || '';

        if (coverUrl && audioStationCover) {
            if (audioStationCover.dataset.lastSrc !== coverUrl) {
                audioStationCover.dataset.lastSrc = coverUrl;
                audioStationCover.src = coverUrl;
                audioStationCover.onload = () => {
                    audioStationCover.style.display = 'block';
                    if (audioStationFallback) audioStationFallback.style.display = 'none';
                };
                audioStationCover.onerror = () => {
                    audioStationCover.style.display = 'none';
                    if (audioStationFallback) audioStationFallback.style.display = 'flex';
                };
            }
            if (audioStationBackdrop) {
                audioStationBackdrop.style.backgroundImage = `url("${coverUrl}")`;
            }
        } else if (audioStationCover) {
            audioStationCover.style.display = 'none';
            if (audioStationFallback) audioStationFallback.style.display = 'flex';
            if (audioStationBackdrop) audioStationBackdrop.style.backgroundImage = 'none';
        }

        // Nav buttons visibility in audio station
        const audioStationPrevBtn = document.getElementById('audioStationPrevTrackBtn');
        const audioStationNextBtn = document.getElementById('audioStationNextTrackBtn');
        if (episodesData && episodesData.length > 1) {
            const activeIdx = episodesData.findIndex(e => e.isActive);
            if (audioStationPrevBtn) audioStationPrevBtn.style.opacity = (activeIdx > 0) ? '1' : '0.35';
            if (audioStationNextBtn) audioStationNextBtn.style.opacity = (activeIdx !== -1 && activeIdx < episodesData.length - 1) ? '1' : '0.35';
        }

        // Chapters button visibility in audio station
        const audioChaptersBtn = document.getElementById('audioChaptersBtn');
        const audioChaptersBtnText = document.getElementById('audioChaptersBtnText');
        if (audioChaptersBtn) {
            const hasChapters = _cachedChapters && _cachedChapters.length > 0;
            audioChaptersBtn.style.display = hasChapters ? 'inline-flex' : 'none';
            if (hasChapters && audioChaptersBtnText) {
                audioChaptersBtnText.innerText = `Chapters (${_cachedChapters.length})`;
            }
        }

        // Episodes / Parts button visibility in audio station
        const audioEpisodesBtn = document.getElementById('audioEpisodesBtn');
        const audioEpisodesBtnText = document.getElementById('audioEpisodesBtnText');
        if (audioEpisodesBtn) {
            const hasMultipleEpisodes = episodesData && episodesData.length > 0;
            audioEpisodesBtn.style.display = hasMultipleEpisodes ? 'inline-flex' : 'none';
            if (hasMultipleEpisodes && audioEpisodesBtnText) {
                const labels = getEpisodeCollectionLabels(episodesData, meta);
                audioEpisodesBtnText.innerText = `${labels.heading} (${episodesData.length})`;
            }
        }

        // Synced Lyrics Processing
        const rawLyrics = meta.lyrics || '';
        const parsed = (rawLyrics && typeof rawLyrics === 'string') ? parseLyrics(rawLyrics) : [];
        renderLyricsList(parsed);
        const hasLyrics = parsed.length > 0;
        const audioTabSwitcher = document.getElementById('audioTabSwitcher');
        if (audioTabSwitcher) {
            audioTabSwitcher.style.display = hasLyrics ? 'inline-flex' : 'none';
        }
        if (!hasLyrics) {
            const tabCover = document.getElementById('audioTabCover');
            const tabLyrics = document.getElementById('audioTabLyrics');
            const coverView = document.getElementById('audioCoverView');
            const lyricsView = document.getElementById('audioLyricsView');
            tabCover?.classList.add('active');
            tabLyrics?.classList.remove('active');
            if (coverView) coverView.style.display = 'flex';
            if (lyricsView) lyricsView.style.display = 'none';
        }
    };

    let _lastRenderedChaptersJson = '';
    const renderChaptersList = (chapters, activeIndex) => {
        if (!chaptersList) return;
        if (!chapters || chapters.length === 0) {
            _lastRenderedChaptersJson = '';
            chaptersList.innerHTML = '<div style="padding: 24px; text-align: center; color: rgba(255,255,255,0.4); font-size: 13px;">No chapters found for this video</div>';
            if (chaptersSubtitle) chaptersSubtitle.innerText = 'No chapters available';
            return;
        }
        
        if (chaptersSubtitle) {
            chaptersSubtitle.innerText = `${chapters.length} chapter${chapters.length > 1 ? 's' : ''}`;
        }
        
        const currentJson = JSON.stringify(chapters);
        if (_lastRenderedChaptersJson !== currentJson) {
            _lastRenderedChaptersJson = currentJson;
            chaptersList.innerHTML = chapters.map((ch, idx) => {
                const isActive = idx === activeIndex;
                return `
                    <div class="chapter-item ${isActive ? 'active' : ''}" onclick="send('seekTo', ${ch.timeMs}); closeAllPanels();">
                        <div class="chapter-info">
                            <div class="chapter-num">${idx + 1}</div>
                            <div class="chapter-title">${escapeHtml(ch.title || `Chapter ${idx + 1}`)}</div>
                        </div>
                        <div class="chapter-time">${fmt(ch.timeMs)}</div>
                    </div>
                `;
            }).join('');
        } else {
            // Update active state in-place without rebuilding DOM under hover cursor
            const items = chaptersList.querySelectorAll('.chapter-item');
            if (items) {
                items.forEach((item, idx) => {
                    if (idx === activeIndex) item.classList.add('active');
                    else item.classList.remove('active');
                });
            }
        }
    };

    const renderSeekbarChapters = (chapters, skipIntervals) => {
        if (!seekChapters) return;
        seekChapters.innerHTML = '';
        
        // Render skip intervals (highlighted zones on seekbar)
        if (skipIntervals && skipIntervals.length > 0 && durationMs > 0) {
            skipIntervals.forEach(inv => {
                const leftPct = Math.max(0, Math.min(100, (inv.startMs / durationMs) * 100));
                const rightPct = Math.max(0, Math.min(100, (inv.endMs / durationMs) * 100));
                const widthPct = Math.max(0.5, rightPct - leftPct);

                const div = document.createElement('div');
                div.className = `seek-skip-interval ${inv.type ? inv.type.toLowerCase() : ''}`;
                div.style.left = `${leftPct}%`;
                div.style.width = `${widthPct}%`;
                div.title = `${inv.label || 'Skip'} (${fmt(inv.startMs)} - ${fmt(inv.endMs)})`;
                seekChapters.appendChild(div);
            });
        }

        if (!chapters || chapters.length <= 1 || durationMs <= 0) return;
        
        chapters.forEach((ch, idx) => {
            if (idx === 0 && ch.timeMs < 5000) return; // Skip start position & muxer jitter
            const pct = Math.max(0, Math.min(100, (ch.timeMs / durationMs) * 100));
            if (pct <= 0.5 || pct >= 99.5) return; // Avoid tiny edge slivers near 0% / 100%
            const notch = document.createElement('div');
            notch.className = 'chapter-notch';
            notch.style.left = `${pct}%`;
            notch.title = `${ch.title || `Chapter ${idx + 1}`} (${fmt(ch.timeMs)})`;
            seekChapters.appendChild(notch);
        });
    };

    // ── Seekbar Preview Thumbnails Engine ───────────────────
    let _seekThumbnailCues = [];
    window._seekThumbnailCues = _seekThumbnailCues;

    function parseVttTimestampMs(text) {
        if (!text) return null;
        const clean = text.trim().split(/\s+/)[0];
        if (!clean) return null;
        const parts = clean.split(':');
        if (parts.length < 2 || parts.length > 3) return null;
        const nums = parts.map(Number);
        if (nums.some(v => !Number.isFinite(v))) return null;
        const seconds = parts.length === 3
            ? nums[0] * 3600 + nums[1] * 60 + nums[2]
            : nums[0] * 60 + nums[1];
        return Math.round(seconds * 1000);
    }

    function parseVttTile(payload, baseUrl) {
        if (!payload) return null;
        const hashIdx = payload.lastIndexOf('#');
        let url = (hashIdx >= 0 ? payload.slice(0, hashIdx) : payload).trim();
        let x = 0, y = 0, w = 0, h = 0;
        if (hashIdx >= 0) {
            const fragment = payload.slice(hashIdx + 1);
            if (fragment.startsWith('xywh=')) {
                const coords = fragment.slice(5).split(',').map(Number);
                if (coords.length === 4 && coords.every(Number.isFinite) && coords[2] > 0 && coords[3] > 0) {
                    x = coords[0];
                    y = coords[1];
                    w = coords[2];
                    h = coords[3];
                }
            }
        }
        if (baseUrl && !/^https?:\/\//i.test(url)) {
            try {
                const base = new URL(baseUrl);
                base.search = '';
                base.hash = '';
                url = new URL(url, base).toString();
            } catch (_) {}
        }
        return { url, x, y, w, h };
    }

    function loadSeekThumbnailsVtt(text, baseUrl) {
        if (!text || typeof text !== 'string') {
            _seekThumbnailCues = [];
            window._seekThumbnailCues = [];
            return;
        }
        const lines = text.replace(/^\uFEFF/, '').split(/\r?\n/);
        const cues = [];
        for (let i = 0; i < lines.length; i++) {
            const line = lines[i].trim();
            const arrow = line.indexOf('-->');
            if (arrow < 0) continue;
            const startMs = parseVttTimestampMs(line.slice(0, arrow));
            const endMs = parseVttTimestampMs(line.slice(arrow + 3));
            if (startMs === null || endMs === null || endMs <= startMs) continue;
            let payload = '';
            for (let j = i + 1; j < lines.length; j++) {
                const next = lines[j].trim();
                if (!next) {
                    if (payload) break;
                    continue;
                }
                if (next.includes('-->')) break;
                if (!payload) payload = next;
            }
            const tile = parseVttTile(payload, baseUrl);
            if (tile && tile.url) {
                cues.push({ startMs, endMs, tile });
            }
        }
        cues.sort((a, b) => a.startMs - b.startMs);
        _seekThumbnailCues = cues;
        window._seekThumbnailCues = cues;
    }
    window.loadSeekThumbnailsVtt = loadSeekThumbnailsVtt;

    function setSeekThumbnailTrack(url) {
        if (!url) {
            _seekThumbnailCues = [];
            window._seekThumbnailCues = [];
            return;
        }
        fetch(url)
            .then(res => res.text())
            .then(text => loadSeekThumbnailsVtt(text, url))
            .catch(err => {
                console.warn('[Seek Thumbnails] Failed to load VTT track:', err);
            });
    }
    window.setSeekThumbnailTrack = setSeekThumbnailTrack;

    function getSeekThumbnailTileAt(timeMs) {
        if (!_seekThumbnailCues || _seekThumbnailCues.length === 0) return null;
        let low = 0;
        let high = _seekThumbnailCues.length - 1;
        while (low <= high) {
            const mid = (low + high) >> 1;
            const cue = _seekThumbnailCues[mid];
            if (timeMs >= cue.startMs && timeMs < cue.endMs) {
                return cue.tile;
            } else if (timeMs < cue.startMs) {
                high = mid - 1;
            } else {
                low = mid + 1;
            }
        }
        return null;
    }
    window.getSeekThumbnailTileAt = getSeekThumbnailTileAt;

    // Seekbar Hover Tooltip & Hover Highlight
    if (seekWrap && seekTooltip) {
        const seekHover = document.getElementById('seekHover');
        let _seekHoverRaf = 0;
        let _pendingSeekHoverEvent = null;
        let _lastSeekTooltipHtml = '';
        let _lastSeekThumbMode = '';
        let _cachedSeekTipWidth = 0;
        let _cachedSeekTipIsThumb = false;
        const applySeekHover = () => {
            _seekHoverRaf = 0;
            const e = _pendingSeekHoverEvent;
            _pendingSeekHoverEvent = null;
            if (!e || durationMs <= 0) return;
            const rect = seekWrap.getBoundingClientRect();
            const offsetX = Math.max(0, Math.min(rect.width, e.clientX - rect.left));
            const pct = rect.width > 0 ? (offsetX / rect.width) : 0;
            const hoverTimeMs = pct * durationMs;
            
            if (seekHover) {
                seekHover.style.width = `${(pct * 100).toFixed(2)}%`;
            }
            
            let chapterText = '';
            if (_cachedChapters && _cachedChapters.length > 0) {
                let matchingCh = null;
                for (let i = _cachedChapters.length - 1; i >= 0; i--) {
                    if (hoverTimeMs >= _cachedChapters[i].timeMs) {
                        matchingCh = _cachedChapters[i];
                        break;
                    }
                }
                if (matchingCh && matchingCh.title) {
                    chapterText = `<span class="seek-tooltip-chapter">${escapeHtml(matchingCh.title)}</span>`;
                }
            }
            
            // Format time display
            const timeLabel = fmt(hoverTimeMs);
            const nextTipHtml = `${timeLabel}${chapterText}`;
            if (nextTipHtml !== _lastSeekTooltipHtml) {
                _lastSeekTooltipHtml = nextTipHtml;
                if (seekTooltipTime) {
                    seekTooltipTime.innerHTML = nextTipHtml;
                } else {
                    seekTooltip.innerHTML = nextTipHtml;
                }
                _cachedSeekTipWidth = 0;
            }

            // Thumbnail evaluation (WebVTT sprite / Trickplay frame)
            _lastHoverTimeMs = hoverTimeMs;
            const tile = getSeekThumbnailTileAt(hoverTimeMs);
            const trickplayBucket = Math.round(hoverTimeMs / 2000) * 2000;
            const cachedTrickplayUri = thumbCacheNearest(trickplayBucket, 30);

            if (seekThumbCard && seekThumbViewport && seekThumbImg && seekThumbSprite) {
                if (tile) {
                    if (_lastSeekThumbMode !== 'sprite' && _lastSeekThumbMode !== 'direct') {
                        seekThumbCard.style.display = 'block';
                        seekTooltip.classList.add('has-thumb');
                        seekThumbSprite.style.display = 'none';
                        seekThumbImg.style.display = 'block';
                    }
                    const cardW = 160;

                    if (tile.w > 0 && tile.h > 0) {
                        // WebVTT Sprite Sheet
                        const scale = cardW / tile.w;
                        if (_lastSeekThumbMode !== 'sprite') {
                            _lastSeekThumbMode = 'sprite';
                            seekThumbImg.style.position = 'absolute';
                            seekThumbImg.style.transformOrigin = 'top left';
                            seekThumbImg.style.width = 'auto';
                            seekThumbImg.style.height = 'auto';
                            seekThumbImg.style.maxWidth = 'none';
                            seekThumbImg.style.maxHeight = 'none';
                            seekThumbImg.style.objectFit = 'none';
                        }
                        seekThumbImg.style.left = `-${Math.round(tile.x * scale)}px`;
                        seekThumbImg.style.top = `-${Math.round(tile.y * scale)}px`;
                        seekThumbImg.style.transform = `scale(${scale})`;
                        if (seekThumbImg.src !== tile.url) {
                            seekThumbImg.src = tile.url;
                        }
                    } else {
                        // Direct single frame image URL
                        if (_lastSeekThumbMode !== 'direct') {
                            _lastSeekThumbMode = 'direct';
                            seekThumbImg.style.position = 'static';
                            seekThumbImg.style.left = '0px';
                            seekThumbImg.style.top = '0px';
                            seekThumbImg.style.transform = 'none';
                            seekThumbImg.style.width = '100%';
                            seekThumbImg.style.height = '100%';
                            seekThumbImg.style.objectFit = 'cover';
                        }
                        if (seekThumbImg.src !== tile.url) {
                            seekThumbImg.src = tile.url;
                        }
                    }
                } else if (cachedTrickplayUri) {
                    // Headless MPV Trickplay Thumbnail frame (nearest or exact)
                    if (_lastSeekThumbMode !== 'trickplay') {
                        _lastSeekThumbMode = 'trickplay';
                        seekThumbCard.style.display = 'block';
                        seekTooltip.classList.add('has-thumb');
                        seekThumbSprite.style.display = 'none';
                        if (seekThumbSkeleton) seekThumbSkeleton.style.display = 'none';
                        seekThumbImg.style.display = 'block';
                        seekThumbImg.style.position = 'static';
                        seekThumbImg.style.left = '0px';
                        seekThumbImg.style.top = '0px';
                        seekThumbImg.style.transform = 'none';
                        seekThumbImg.style.width = '100%';
                        seekThumbImg.style.height = '100%';
                        seekThumbImg.style.objectFit = 'cover';
                    }
                    if (seekThumbImg.src !== cachedTrickplayUri) {
                        seekThumbImg.src = cachedTrickplayUri;
                    }
                } else {
                    // No frame ready yet: show skeleton shimmer, keep card dimensions stable
                    if (_lastSeekThumbMode !== 'skeleton') {
                        _lastSeekThumbMode = 'skeleton';
                        seekThumbCard.style.display = 'block';
                        seekTooltip.classList.add('has-thumb');
                        seekThumbSprite.style.display = 'none';
                        seekThumbImg.style.display = 'none';
                        if (seekThumbSkeleton) seekThumbSkeleton.style.display = 'block';
                    }
                }

                // If not an exact bucket match, request frame from native engine
                if (!tile && !_trickplayThumbCache.has(trickplayBucket)) {
                    const now = Date.now();
                    const roundedTimeMs = Math.round(hoverTimeMs);
                    if (now - _lastSeekThumbReqTime > 80) {
                        _lastSeekThumbReqTime = now;
                        send('requestSeekThumbnail', roundedTimeMs);
                    } else {
                        clearTimeout(_lastSeekThumbReqTimer);
                        _lastSeekThumbReqTimer = setTimeout(() => {
                            _lastSeekThumbReqTime = Date.now();
                            send('requestSeekThumbnail', roundedTimeMs);
                        }, 70);
                    }
                }
            }
            
            const isThumb = seekTooltip.classList.contains('has-thumb');
            if (_cachedSeekTipWidth <= 0 || isThumb !== _cachedSeekTipIsThumb) {
                _cachedSeekTipIsThumb = isThumb;
                _cachedSeekTipWidth = seekTooltip.offsetWidth || (isThumb ? 172 : 60);
            }
            const tipWidth = _cachedSeekTipWidth;
            const layoutWidth = rect.width > 0 ? rect.width : 1;
            const halfTipPct = Math.min(48, ((tipWidth / 2 + 8) / layoutWidth) * 100);
            const clampedPct = Math.max(halfTipPct, Math.min(100 - halfTipPct, pct * 100));
            seekTooltip.style.left = `${clampedPct.toFixed(2)}%`;
            seekTooltip.classList.add('visible');
        };
        seekWrap.addEventListener('mousemove', e => {
            if (durationMs <= 0) return;
            _pendingSeekHoverEvent = e;
            if (!_seekHoverRaf) {
                _seekHoverRaf = requestAnimationFrame(applySeekHover);
            }
        }, { passive: true });
        
        seekWrap.addEventListener('mouseleave', () => {
            _lastHoverTimeMs = null;
            clearTimeout(_lastSeekThumbReqTimer);
            seekTooltip.classList.remove('visible');
            if (seekHover) {
                seekHover.style.width = '0%';
            }
        });
    }

    const dismissProbingOverlay = () => {
        const pOverlay = document.getElementById('linkProbingOverlay');
        if (!pOverlay || !pOverlay.classList.contains('active')) return;
        if (pOverlay.classList.contains('dismissing')) return;

        userDismissedProbing = true;
        window.hasDismissedInitialProbing = true;
        document.getElementById('loadingContainer')?.classList.remove('show');
        pOverlay.classList.add('dismissing');
        pOverlay.classList.remove('active');

        const finish = () => {
            if (_dismissTransitionEl !== pOverlay) return;
            cancelProbingDismissalAnimations();
            pOverlay.classList.remove('dismissing');
        };
        _dismissTransitionEl = pOverlay;
        _dismissTransitionFn = (event) => {
            if (event.target === pOverlay && event.propertyName === 'opacity') finish();
        };
        pOverlay.addEventListener('transitionend', _dismissTransitionFn);
        _dismissCleanupTimer = setTimeout(finish, 320);

        if (overlay) {
            overlay.classList.remove('hide-main-ui');
            overlay.classList.add('hidden-controls');
        }
        document.body.classList.add('hidden-controls');
        syncCursorState();
        if (typeof updateSubtitleOffset === 'function') updateSubtitleOffset(false);
        evaluateUIStates();
        triggerMaturityAdvisory();
    };
    window.__dismissProbingOverlay = dismissProbingOverlay;
    let ambientModeEnabled = false;
    const syncAmbientModeUI = () => {
        const btn = document.getElementById('btnToggleAmbientMode');
        if (btn) btn.classList.toggle('active', ambientModeEnabled);
        const row = document.getElementById('ambientBlurRow');
        if (row) row.style.display = ambientModeEnabled ? 'flex' : 'none';
    };

    // Handles volume/mute/app-loading-status sent by Kotlin (separate from C++ state_update)
    const handleAppStateUpdate = (s) => {
        if (s.debugWait !== undefined) window.debugWait = s.debugWait;
        if (s.debugHasEver !== undefined) window.debugHasEver = s.debugHasEver;
        if (s.debugPos !== undefined) window.debugPos = s.debugPos;
        if (typeof s.seekDurationMs === 'number') {
            window.seekDurationMs = s.seekDurationMs;
            const seekSec = Math.round(s.seekDurationMs / 1000);
            ['skipBackwardBtn', 'audioStationSeekBackBtn', 'pipRewindBtn'].forEach(id => {
                const el = document.getElementById(id);
                if (el) el.title = `Rewind (${seekSec}s)`;
            });
            ['skipForwardBtn', 'audioStationSeekFwdBtn', 'pipForwardBtn'].forEach(id => {
                const el = document.getElementById(id);
                if (el) el.title = `Forward (${seekSec}s)`;
            });
        }

        if (s.fileSize !== undefined) {
            const rawFs = s.fileSize || '';
            const fsNum = parseFloat(String(rawFs).replace(/[^\d.]/g, ''));
            const nextFileSize = (!isNaN(fsNum) && fsNum > 0) ? String(rawFs).trim() : '';
            if (nextFileSize !== window.currentFileSize) {
                window.currentFileSize = nextFileSize;
                if (typeof updateClockDisplay === 'function') updateClockDisplay();
                if (isServersViewOpen()) {
                    if (typeof renderFilteredServers === 'function') renderFilteredServers();
                } else {
                    _serversListDirty = true;
                }
            }
        }

        if (typeof s.volume === 'number') {
            currentVolume = s.volume;
        }
        if (s.isMuted !== undefined) {
            applyMuteVisuals(s.isMuted === true);
        } else if (typeof s.volume === 'number') {
            applyMuteVisuals(isMuted);
        }
        
        if (s.isAppLoading !== undefined) {
            isAppLoading = s.isAppLoading === true;
        }
        if (typeof s.loadingStatusText === 'string' && appLoadingDetail !== s.loadingStatusText) {
            appLoadingDetail = s.loadingStatusText;
            renderProbingStatus();
        }

        if (s.interpolationEnabled !== undefined) {
            interpolationEnabled = s.interpolationEnabled === true;
            const btn = document.getElementById('btnToggleInterpolation');
            if (btn) {
                if (interpolationEnabled) {
                    btn.classList.add('active');
                    btn.innerText = 'On';
                } else {
                    btn.classList.remove('active');
                    btn.innerText = 'Off';
                }
            }
        }

        if (s.ambientModeEnabled !== undefined) {
            ambientModeEnabled = s.ambientModeEnabled === true;
            syncAmbientModeUI();
        }

        if (s.ambientBlurRadius !== undefined && s.ambientBlurRadius !== null) {
            const blurVal = String(s.ambientBlurRadius);
            document.querySelectorAll('#ambientBlurChips .chip').forEach(c => {
                c.classList.toggle('active', c.dataset.blur === blurVal);
            });
        }

        if (s.autoPlayEnabled !== undefined) {
            window.autoPlayEnabled = s.autoPlayEnabled === true;
            const btn = document.getElementById('btnToggleAutoPlay');
            if (btn) {
                if (window.autoPlayEnabled) {
                    btn.classList.add('active');
                    btn.innerText = 'On';
                } else {
                    btn.classList.remove('active');
                    btn.innerText = 'Off';
                }
            }
            const epSwitch = document.getElementById('epAutoPlaySwitch');
            if (epSwitch) {
                epSwitch.classList.toggle('active', window.autoPlayEnabled);
            }
        }

        if (s.showEndTime !== undefined) {
            const btn = document.getElementById('btnToggleEndTime');
            if (btn) {
                btn.classList.toggle('active', !!s.showEndTime);
            }
        }

        if (s.showClock !== undefined) {
            const btn = document.getElementById('btnToggleClock');
            if (btn) {
                btn.classList.toggle('active', !!s.showClock);
            }
        }

        if (s.showServerQuality !== undefined) {
            const btn = document.getElementById('btnToggleServerQuality');
            if (btn) {
                if (s.showServerQuality === true) {
                    btn.classList.add('active');
                } else {
                    btn.classList.remove('active');
                }
            }
        }

        if (s.pauseInfoMode !== undefined && s.pauseInfoMode !== null) {
            pauseInfoMode = s.pauseInfoMode;
            updatePauseInfoBadge();
        }

        if (s.showPauseCast !== undefined && s.showPauseCast !== null) {
            showPauseCast = !!s.showPauseCast;
        }

        if (s.hdrToneMapping) {
            document.querySelectorAll('#hdrToneChips .chip').forEach(c => {
                c.classList.toggle('active', c.dataset.tone === s.hdrToneMapping);
            });
        }

        if (s.hdrComputePeak !== undefined && s.hdrComputePeak !== null) {
            const btn = document.getElementById('btnToggleHdrPeak');
            if (btn) btn.classList.toggle('active', !!s.hdrComputePeak);
        }

        if (s.debandQuality) {
            document.querySelectorAll('#debandChips .chip').forEach(c => {
                c.classList.toggle('active', c.dataset.deband === s.debandQuality);
            });
        }

        if (s.dithering) {
            document.querySelectorAll('#ditherChips .chip').forEach(c => {
                c.classList.toggle('active', c.dataset.dither === s.dithering);
            });
        }

        evaluateUIStates();
        evaluateResumeOverlay();
    };

    // Unified telemetry cache combining C++ fast ticks with Kotlin libmpv polls
    const _nerdStats = {};
    window.resetNerdStats = () => {
        Object.keys(_nerdStats).forEach(k => delete _nerdStats[k]);
        window._latestStateBufferMs = null;
    };

    const isStatStrValid = (v) => v !== undefined && v !== null && String(v).trim() !== '' && String(v).trim().toUpperCase() !== 'N/A';

    const inferQualityTier = (w, h) => {
        if (!(w > 0 && h > 0)) return '';
        if (h >= 2160 || w >= 3840) return '2160p';
        if (h >= 1440 || w >= 2560) return '1440p';
        if (h >= 1080 || w >= 1920) return '1080p';
        if (h >= 720 || w >= 1280) return '720p';
        if (h >= 480 || w >= 854) return '480p';
        return `${h}p`;
    };

    const formatContainerShort = (raw) => {
        if (!isStatStrValid(raw)) return '';
        const lower = String(raw).toLowerCase();
        if (lower.includes('matroska')) return 'MKV';
        if (lower.includes('mp4') || lower.includes('mov')) return 'MP4';
        if (lower.includes('hls')) return 'HLS';
        if (lower.includes('dash')) return 'DASH';
        if (lower.includes('mpegts')) return 'TS';
        return String(raw).split(',')[0].trim().toUpperCase();
    };

    const cleanVideoCodecName = (raw) => {
        if (!isStatStrValid(raw)) return 'Unknown';
        const lower = String(raw).toLowerCase();
        if (lower.includes('hevc') || lower.includes('h265') || lower.includes('h.265')) return 'HEVC (H.265)';
        if (lower.includes('avc') || lower.includes('h264') || lower.includes('h.264')) return 'AVC (H.264)';
        if (lower.includes('av01') || lower.includes('av1')) return 'AV1';
        if (lower.includes('vp9')) return 'VP9';
        if (lower.includes('vp8')) return 'VP8';
        if (lower.includes('vc1')) return 'VC-1';
        if (lower.includes('mpeg2')) return 'MPEG-2';
        return String(raw);
    };

    const cleanAudioCodecName = (raw) => {
        if (!isStatStrValid(raw)) return 'Unknown';
        const lower = String(raw).toLowerCase();
        if (lower.includes('eac3') || lower.includes('e-ac-3')) return 'EAC-3 (DD+)';
        if (lower.includes('ac3') || lower.includes('ac-3')) return 'AC-3 (DD)';
        if (lower.includes('truehd')) return 'TrueHD';
        if (lower.includes('dts-hd')) return 'DTS-HD';
        if (lower.includes('dts')) return 'DTS';
        if (lower.includes('aac')) return 'AAC';
        if (lower.includes('flac')) return 'FLAC';
        if (lower.includes('opus')) return 'Opus';
        if (lower.includes('mp3')) return 'MP3';
        if (lower.includes('vorbis')) return 'Vorbis';
        return String(raw);
    };

    const formatBitrateRate = (bps) => {
        if (!bps || bps <= 0) return '';
        if (bps >= 1e6) return `${(bps / 1e6).toFixed(2)} Mbps`;
        if (bps >= 1e3) return `${(bps / 1e3).toFixed(0)} Kbps`;
        return `${bps} bps`;
    };

    const formatByteCount = (bytes) => {
        if (!bytes || bytes <= 0) return '';
        if (bytes >= 1073741824) return `${(bytes / 1073741824).toFixed(2)} GiB`;
        if (bytes >= 1048576) return `${(bytes / 1048576).toFixed(1)} MiB`;
        if (bytes >= 1024) return `${(bytes / 1024).toFixed(0)} KiB`;
        return `${bytes} B`;
    };

    const formatTransferRate = (bps) => {
        if (!bps || bps <= 0) return '';
        if (bps >= 1048576) return `${(bps / 1048576).toFixed(2)} MB/s`;
        if (bps >= 1024) return `${(bps / 1024).toFixed(0)} KB/s`;
        return `${Math.round(bps)} B/s`;
    };

    const formatFpsPrecise = (fps) => {
        if (!fps || fps <= 0) return '';
        return (Math.round(fps * 1000) / 1000).toFixed(3).replace(/0$/, '');
    };

    const formatChannelLabel = (rawLayout, count) => {
        if (isStatStrValid(rawLayout)) {
            const trimmed = String(rawLayout).trim();
            if (!/^auto(?:-safe)?$/i.test(trimmed)) {
                return count > 0 && !trimmed.includes('ch') ? `${trimmed} (${count}ch)` : trimmed;
            }
        }
        if (count === 2) return 'stereo (2ch)';
        if (count === 6) return '5.1 (6ch)';
        if (count === 8) return '7.1 (8ch)';
        if (count === 1) return 'mono (1ch)';
        return count > 0 ? `${count}ch` : '';
    };

    const renderDiagnostics = ({ stats, fileSizeLabel, playbackSpeed, bufferEndMs, positionMs, viewportWidth, viewportHeight, devicePixelRatio }) => {
        const st = stats;
        const setStatVal = (id, text, cls) => {
            const el = document.getElementById(id);
            if (!el) return;
            const cleanText = isStatStrValid(text) ? String(text) : '--';
            if (el.textContent !== cleanText) el.textContent = cleanText;
            const nextCls = 'stats-val' + (cls ? ' ' + cls : (cleanText === '--' ? ' muted' : ''));
            if (el.className !== nextCls) el.className = nextCls;
        };

        const vW = st.videoWidth || 0;
        const vH = st.videoHeight || 0;
        const qualityTier = inferQualityTier(vW, vH);
        const shortFmt = formatContainerShort(st.fileFormat);
        const isHw = isStatStrValid(st.hwdec) && String(st.hwdec).toLowerCase() !== 'no';

        const headerSummary = document.getElementById('statsHeaderSummary');
        if (headerSummary) {
            const parts = [shortFmt, qualityTier, isStatStrValid(st.hwdec) ? (isHw ? 'HW' : 'SW') : ''].filter(Boolean);
            headerSummary.innerText = parts.join(' · ') || '--';
        }

        // Stream container, size, speed, protocol
        const containerParts = [];
        if (isStatStrValid(st.fileFormat)) containerParts.push(String(st.fileFormat).split(',')[0].trim());
        const sizeLabel = formatByteCount(st.fileSizeBytes) || (isStatStrValid(fileSizeLabel) ? fileSizeLabel : '');
        if (sizeLabel) containerParts.push(sizeLabel);
        const spd = typeof st.playbackSpeed === 'number' && st.playbackSpeed > 0 ? st.playbackSpeed : (playbackSpeed || 1.0);
        containerParts.push(`${spd.toFixed(2)}×`);
        if (isStatStrValid(st.streamProtocol)) containerParts.push(st.streamProtocol);
        setStatVal('sStreamContainer', containerParts.join(' · '));

        // Cache & network speed
        const fallbackCacheSec = (typeof bufferEndMs === 'number' && bufferEndMs >= positionMs)
            ? Math.max(0, (bufferEndMs - positionMs) / 1000)
            : null;
        const cacheSec = (typeof st.demuxerCacheDurationSec === 'number' && st.demuxerCacheDurationSec >= 0)
            ? st.demuxerCacheDurationSec
            : fallbackCacheSec;
        const cacheParts = [];
        if (cacheSec !== null) cacheParts.push(`${cacheSec.toFixed(1)} s`);
        const cacheBytesLabel = formatByteCount(st.demuxerCacheBytes);
        if (cacheBytesLabel) cacheParts.push(cacheBytesLabel);
        const cacheRateLabel = formatTransferRate(st.cacheSpeedBytesPerSec);
        if (cacheRateLabel) cacheParts.push(cacheRateLabel);
        const cacheText = (st.pausedForCache ? '[BUFFERING] ' : '') + (cacheParts.join(' · ') || '--');
        setStatVal('sBuffer', cacheText, st.pausedForCache ? 'warn' : (cacheParts.length === 0 ? 'muted' : ''));

        // Viewport
        const dprNum = devicePixelRatio || 1;
        const vpW = Math.round(viewportWidth * dprNum);
        const vpH = Math.round(viewportHeight * dprNum);
        setStatVal('sViewport', `${vpW} × ${vpH} @ ${dprNum.toFixed(2)}× DPR`);

        // Video codec & pixel format
        const vCodecLabel = cleanVideoCodecName(st.videoCodec);
        const fmtDetail = isStatStrValid(st.pixelFormat)
            ? st.pixelFormat
            : (isStatStrValid(st.videoFormat) && !vCodecLabel.toLowerCase().includes(String(st.videoFormat).toLowerCase()) ? st.videoFormat : '');
        setStatVal('sVideoCodec', [vCodecLabel, fmtDetail].filter(Boolean).join(' · '));

        // Frames & scaling
        if (vW > 0 && vH > 0) {
            const ar = isStatStrValid(st.aspectName) ? st.aspectName : `${(vW / vH).toFixed(2)}:1`;
            let frameText = `${vW} × ${vH} (${ar})`;
            if (st.scaledWidth > 0 && st.scaledHeight > 0) {
                const isScaled = Math.abs(st.scaledWidth - vW) > 2 || Math.abs(st.scaledHeight - vH) > 2;
                frameText += isScaled ? `  →  ${st.scaledWidth} × ${st.scaledHeight}` : ' (1:1)';
            }
            setStatVal('sResolution', frameText);
        } else {
            setStatVal('sResolution', '--', 'muted');
        }

        // Decoder & VO pipeline
        const decParts = [];
        if (isStatStrValid(st.hwdec)) {
            decParts.push(isHw ? `${st.hwdec} (HW)` : 'software (CPU)');
        }
        if (isStatStrValid(st.currentVo)) {
            const voLabel = isStatStrValid(st.gpuApi) ? `${st.currentVo} (${st.gpuApi})` : st.currentVo;
            decParts.push(voLabel);
        }
        setStatVal('sHwdec', decParts.join(' · '), (!isHw && isStatStrValid(st.hwdec)) ? 'warn' : '');

        // Framerate
        const fpsParts = [];
        const srcFps = formatFpsPrecise(st.containerFps);
        const actFps = formatFpsPrecise(st.vfFps);
        if (srcFps) fpsParts.push(`${srcFps} src`);
        if (actFps && actFps !== srcFps) fpsParts.push(`${actFps} vf`);
        else if (!srcFps && actFps) fpsParts.push(`${actFps} fps`);
        if (st.displayFps > 0) fpsParts.push(`${st.displayFps.toFixed(2)} Hz`);
        setStatVal('sFramerate', fpsParts.join(' · '));

        // Dropped frames
        const decDrop = st.decoderDroppedFrames || 0;
        const voDrop = st.voDroppedFrames || 0;
        const legacyTotalDrop = st.droppedFrames || 0;
        const totalDrops = Math.max(decDrop + voDrop, legacyTotalDrop);
        const dropText = (typeof st.decoderDroppedFrames === 'number' || typeof st.voDroppedFrames === 'number')
            ? `${decDrop} dec / ${voDrop} vo`
            : `${totalDrops} total`;
        setStatVal('sDroppedFrames', dropText, totalDrops >= 10 ? 'crit' : (totalDrops > 0 ? 'warn' : ''));

        // Video bitrate
        const vBr = formatBitrateRate(st.videoBitrateBps);
        const aBr = formatBitrateRate(st.audioBitrateBps);
        let brText = vBr || (aBr ? `Audio ${aBr}` : '');
        if (vBr && aBr) {
            const totBr = formatBitrateRate((st.videoBitrateBps || 0) + (st.audioBitrateBps || 0));
            brText = `${vBr} (total ${totBr})`;
        }
        setStatVal('sBitrate', brText);

        // Color space + gamma
        const colorFields = [st.colorMatrix, st.colorPrimaries, st.colorGamma, st.colorLevels].filter(isStatStrValid);
        setStatVal('sColorInfo', colorFields.join(' / '));

        // Pipeline options
        const pipeParts = [`sync: ${isStatStrValid(st.videoSync) ? st.videoSync : 'audio'}`];
        pipeParts.push(`interp: ${st.interpolation ? 'on' : 'off'}`);
        pipeParts.push(`deband: ${st.deband ? 'on' : 'off'}`);
        if (isStatStrValid(st.activeShader)) pipeParts.push(`shader: ${st.activeShader}`);
        setStatVal('sVideoPipeline', pipeParts.join(' · '));

        // Audio codec & backend
        const aCodecParts = [cleanAudioCodecName(st.audioCodec)];
        if (aBr) aCodecParts.push(aBr);
        if (isStatStrValid(st.currentAo)) aCodecParts.push(st.currentAo);
        setStatVal('sAudioCodec', aCodecParts.join(' · '));

        // Audio decoded output channels, sample rate, format
        const outParts = [];
        const inChan = formatChannelLabel(st.audioChannels, st.audioChannelCount || 0);
        const outChan = formatChannelLabel(st.audioOutChannels, 0);
        if (inChan && outChan && inChan !== outChan && !inChan.startsWith(outChan)) {
            outParts.push(`${inChan} → ${outChan}`);
        } else if (inChan || outChan) {
            outParts.push(inChan || outChan);
        }
        if (st.audioSampleRateHz > 0) outParts.push(`${(st.audioSampleRateHz / 1000).toFixed(1)} kHz`);
        if (isStatStrValid(st.audioFormat)) outParts.push(st.audioFormat);
        setStatVal('sAudioOutput', outParts.join(' · '));

        // A/V Sync
        const syncMs = (st.avSyncSec || 0) * 1000;
        const absSync = Math.abs(syncMs);
        let syncText = `${syncMs >= 0 ? '+' : ''}${syncMs.toFixed(1)} ms`;
        if (typeof st.audioDelaySec === 'number' && Math.abs(st.audioDelaySec) >= 0.001) {
            syncText += ` · delay: ${Math.round(st.audioDelaySec * 1000)} ms`;
        }
        setStatVal('sAvSync', syncText, absSync >= 150 ? 'crit' : (absSync >= 50 ? 'warn' : ''));

        // Subtitle section
        const subSection = document.getElementById('statsSubSection');
        if (subSection) {
            const hasSubDelay = typeof st.subDelaySec === 'number' && Math.abs(st.subDelaySec) >= 0.001;
            if (isStatStrValid(st.subCodec) || hasSubDelay) {
                const subParts = [isStatStrValid(st.subCodec) ? st.subCodec : 'active'];
                if (hasSubDelay) subParts.push(`delay: ${Math.round(st.subDelaySec * 1000)} ms`);
                setStatVal('sSubTrack', subParts.join(' · '));
                subSection.style.display = 'block';
            } else {
                subSection.style.display = 'none';
            }
        }
    };
    const renderStatsForNerds = () => {
        const statsOvl = document.getElementById('statsOverlay');
        if (!statsOvl || !statsOvl.classList.contains('show')) return;
        renderDiagnostics({
            stats: _nerdStats,
            fileSizeLabel: window.currentFileSize,
            playbackSpeed: window.currentSpeed,
            bufferEndMs: window._latestStateBufferMs,
            positionMs: currentPosMs,
            viewportWidth: window.innerWidth,
            viewportHeight: window.innerHeight,
            devicePixelRatio: window.devicePixelRatio,
        });
    };
    window.renderStatsForNerds = renderStatsForNerds;

    window.copyStatsForNerds = () => {
        const lines = [];
        const summary = document.getElementById('statsHeaderSummary')?.innerText || '';
        lines.push(`Stats for Nerds${summary && summary !== '--' ? ` (${summary})` : ''}`);
        document.querySelectorAll('#statsOverlay .stats-hud-section').forEach(sec => {
            if (sec.style.display === 'none') return;
            const title = sec.querySelector('.stats-section-title')?.innerText || '';
            if (title) lines.push(`\n[${title}]`);
            const keys = sec.querySelectorAll('.stats-key');
            const vals = sec.querySelectorAll('.stats-val');
            for (let i = 0; i < keys.length; i++) {
                lines.push(`${(keys[i].innerText + ':').padEnd(13)} ${vals[i]?.innerText || '--'}`);
            }
        });
        send('copyDiagnostics', lines.join('\n'));
    };

    const handleStatsUpdate = (s) => {
        if (!s) return;
        if (isStatStrValid(s.videoCodec)) _nerdStats.videoCodec = s.videoCodec;
        if (isStatStrValid(s.videoFormat)) _nerdStats.videoFormat = s.videoFormat;
        if (isStatStrValid(s.pixelFormat)) _nerdStats.pixelFormat = s.pixelFormat;
        if (s.width > 0 && s.height > 0) {
            _nerdStats.videoWidth = s.width;
            _nerdStats.videoHeight = s.height;
        }
        if (typeof s.videoBitrate === 'number' && s.videoBitrate >= 0) _nerdStats.videoBitrateBps = s.videoBitrate;
        if (typeof s.audioBitrate === 'number' && s.audioBitrate >= 0) _nerdStats.audioBitrateBps = s.audioBitrate;
        if (typeof s.fps === 'number' && s.fps > 0) _nerdStats.vfFps = s.fps;
        if (typeof s.displayFps === 'number' && s.displayFps > 0) _nerdStats.displayFps = s.displayFps;
        if (typeof s.avsync === 'number') _nerdStats.avSyncSec = s.avsync;
        if (typeof s.voDroppedFrames === 'number') _nerdStats.voDroppedFrames = s.voDroppedFrames;
        if (typeof s.decoderDroppedFrames === 'number') _nerdStats.decoderDroppedFrames = s.decoderDroppedFrames;
        if (typeof s.droppedFrames === 'number') _nerdStats.droppedFrames = s.droppedFrames;
        if (isStatStrValid(s.hwdec)) _nerdStats.hwdec = s.hwdec;
        if (isStatStrValid(s.currentVo)) _nerdStats.currentVo = s.currentVo;
        if (isStatStrValid(s.currentAo)) _nerdStats.currentAo = s.currentAo;
        if (isStatStrValid(s.audioCodec)) _nerdStats.audioCodec = s.audioCodec;
        if (isStatStrValid(s.audioChannels) && !/^auto(?:-safe)?$/i.test(String(s.audioChannels).trim())) {
            _nerdStats.audioChannels = s.audioChannels;
        }
        if (typeof s.audioSampleRate === 'number' && s.audioSampleRate > 0) _nerdStats.audioSampleRateHz = s.audioSampleRate;
        if (isStatStrValid(s.colorMatrix)) _nerdStats.colorMatrix = s.colorMatrix;
        if (isStatStrValid(s.colorPrimaries)) _nerdStats.colorPrimaries = s.colorPrimaries;
        if (isStatStrValid(s.colorLevels)) _nerdStats.colorLevels = s.colorLevels;
        if (isStatStrValid(s.format)) _nerdStats.fileFormat = s.format;
        if (typeof s.demuxerCacheDurationSec === 'number') _nerdStats.demuxerCacheDurationSec = s.demuxerCacheDurationSec;
        renderStatsForNerds();
    };

    const handleNerdStatsUpdate = (s) => {
        if (!s) return;
        const fields = [
            'fileFormat', 'fileSizeBytes', 'streamProtocol', 'demuxerCacheDurationSec',
            'demuxerCacheBytes', 'cacheSpeedBytesPerSec', 'pausedForCache', 'playbackSpeed',
            'videoCodec', 'videoFormat', 'pixelFormat', 'videoWidth', 'videoHeight',
            'scaledWidth', 'scaledHeight', 'aspectName', 'containerFps', 'vfFps',
            'displayFps', 'decoderDroppedFrames', 'voDroppedFrames', 'videoBitrateBps',
            'hwdec', 'currentVo', 'gpuApi', 'colorMatrix', 'colorPrimaries', 'colorGamma',
            'colorLevels', 'videoSync', 'interpolation', 'deband', 'activeShader',
            'audioCodec', 'audioChannels', 'audioChannelCount', 'audioOutChannels',
            'audioSampleRateHz', 'audioFormat', 'audioBitrateBps', 'currentAo',
            'avSyncSec', 'audioDelaySec', 'subCodec', 'subDelaySec'
        ];
        for (const key of fields) {
            if (s[key] !== undefined && s[key] !== null) {
                _nerdStats[key] = s[key];
            }
        }
        if (!s.activeShader) _nerdStats.activeShader = '';
        if (!s.subCodec) _nerdStats.subCodec = '';
        renderStatsForNerds();
    };

    const formatP2pSpeed = (bytesPerSec) => {
        if (!bytesPerSec || bytesPerSec <= 0) return '0 KB/s';
        if (bytesPerSec >= 1024 * 1024) {
            return (bytesPerSec / (1024 * 1024)).toFixed(1) + ' MB/s';
        }
        return (bytesPerSec / 1024).toFixed(0) + ' KB/s';
    };

    const handleP2pStatsUpdate = (p) => {
        const hudPill = document.getElementById('p2pHudPill');
        const hudSpeed = document.getElementById('p2pHudSpeed');
        const hudSeeds = document.getElementById('p2pHudSeeds');
        const loadingStats = document.getElementById('p2pLoadingStats');
        const preloadFill = document.getElementById('p2pPreloadFill');
        const preloadDetail = document.getElementById('p2pPreloadDetail');

        if (p && p.active) {
            if (hudPill) hudPill.style.display = 'inline-flex';
            if (hudSpeed) hudSpeed.innerText = '↓ ' + formatP2pSpeed(p.downloadSpeed);
            if (hudSeeds) hudSeeds.innerText = `${p.seeds || 0} Seeds · ${p.peers || 0} Peers`;

            const loadingContainer = document.getElementById('loadingContainer');
            const isBuffering = loadingContainer && loadingContainer.classList.contains('show');

            if (loadingStats) {
                if (isBuffering || (p.progressPercent > 0 && p.progressPercent < 100)) {
                    loadingStats.style.display = 'flex';
                    if (preloadFill) preloadFill.style.width = Math.min(100, Math.max(0, p.progressPercent)) + '%';
                    if (preloadDetail) {
                        const stateMsg = p.statusText || 'Preloading Buffer';
                        preloadDetail.innerText = `${stateMsg} • ${p.seeds || 0} Seeds • ${formatP2pSpeed(p.downloadSpeed)}`;
                    }
                } else {
                    loadingStats.style.display = 'none';
                }
            }
        } else {
            if (hudPill) hudPill.style.display = 'none';
            if (loadingStats) loadingStats.style.display = 'none';
        }
    };

    const syncCropChipsUI = (mode) => {
        const target = mode || 'off';
        document.querySelectorAll('#cropChips .chip').forEach(c => {
            c.classList.toggle('active', c.dataset.crop === target);
        });
    };

    let stagedMetadataSources = null;
    let appliedMetadataSources = null;
    let lastMetadataSequence = 0;
    let activeMetadataSource = null;

    function stageMetadataSources(packet) {
        const { sequence, chunkIndex, links, failedLinks } = packet;
        if (!Number.isSafeInteger(sequence) || sequence <= lastMetadataSequence ||
            !Number.isSafeInteger(chunkIndex) || !Array.isArray(links) || !Array.isArray(failedLinks)) return;

        if (chunkIndex === 0 && (!stagedMetadataSources || sequence > stagedMetadataSources.sequence)) {
            stagedMetadataSources = { sequence, count: 0, links: [], failedLinks: [] };
        }
        const staged = stagedMetadataSources;
        if (!staged || staged.sequence !== sequence || staged.count !== chunkIndex) return;

        staged.links.push(...links);
        staged.failedLinks.push(...failedLinks);
        staged.count++;
        send('metadata_source_chunk_applied', { sequence, chunkIndex });
    }

    function applyMetadataFrame(packet) {
        const { sequence, sourceChunkCount, reuseLinks, reuseFailedLinks } = packet;
        const sequenced = Number.isSafeInteger(sequence);
        if (sequenced && sequence <= lastMetadataSequence) {
            send('clientLog', `[metadata] dropped seq=${sequence} <= last=${lastMetadataSequence}`);
            return;
        }
        let meta = packet.value;
        if (sourceChunkCount > 0) {
            const staged = stagedMetadataSources;
            if (!staged || staged.sequence !== sequence || staged.count !== sourceChunkCount) {
                send('clientLog', `[metadata] dropped seq=${sequence} missing chunks expected=${sourceChunkCount} got=${staged ? staged.count : 'null'}`);
                return;
            }
            meta = { ...meta, links: staged.links, failedLinks: staged.failedLinks };
        }
        if (reuseLinks || reuseFailedLinks) {
            if (!appliedMetadataSources) {
                send('clientLog', `[metadata] dropped seq=${sequence} missing appliedMetadataSources`);
                return;
            }
            meta = {
                ...meta,
                links: reuseLinks ? appliedMetadataSources.links : meta.links,
                failedLinks: reuseFailedLinks ? appliedMetadataSources.failedLinks : meta.failedLinks
            };
        }
        updateActiveMetadataSource(meta);
        if (sequenced) {
            lastMetadataSequence = sequence;
            appliedMetadataSources = { links: meta.links, failedLinks: meta.failedLinks };
            if (stagedMetadataSources?.sequence <= sequence) stagedMetadataSources = null;
        }
        try {
            handleMetadataUpdate(meta);
        } finally {
            if (sequenced) send('metadata_applied', sequence);
        }
    }

    function updateActiveMetadataSource(meta) {
        if (activeMetadataSource) {
            activeMetadataSource.link.isActive = false;
            activeMetadataSource.link.size = activeMetadataSource.declaredSize;
            activeMetadataSource = null;
        }
        if (!meta.sourcePlayback) return;
        const link = meta.links?.[meta.currentLinkIndex];
        if (!link) return;
        activeMetadataSource = { link, declaredSize: link.size };
        link.isActive = true;
        link.size = meta.sourcePlayback.activeSize ?? link.size;
    }

    const handleMessage = (data) => {
        try {
            // WebView2 PostWebMessageAsJson delivers the message as EITHER:
            //   - a string (when received via window.chrome.webview 'message' event e.data)
            //   - an already-parsed object (in some WebView2 versions / paths)
            // We must handle both cases.
            const p = (typeof data === 'string') ? JSON.parse(data) :
                      (data && typeof data === 'object') ? data :
                      JSON.parse(String(data));
            if (!p || !p.type) return;
            if (p.type === 'state_update') handleStateUpdate(p);
            else if (p.type === 'app_state_update') handleAppStateUpdate(p);
            else if (p.type === 'stats_update') handleStatsUpdate(p);
            else if (p.type === 'nerd_stats_update') handleNerdStatsUpdate(p);
            else if (p.type === 'p2p_stats_update') handleP2pStatsUpdate(p);
            else if (p.type === 'metadata_source_chunk') stageMetadataSources(p);
            else if (p.type === 'metadata_update') applyMetadataFrame(p);
            else if (p.type === 'presentation_sync') {
                requestAnimationFrame(() => requestAnimationFrame(() => send('presentation_painted')));
            }
            else if (p.type === 'presentation_visible') revealProbingControls();
            else if (p.type === 'playback_ready') dismissProbingOverlay();
            else if (p.type === 'subtitle_search_results') handleSubtitleSearchResults(p);
            else if (p.type === 'subtitle_title_suggestions') handleSubtitleTitleSuggestions(p);
            else if (p.type === 'show_toast') showToast(p.message);
            else if (p.type === 'show_inactivity_prompt') showInactivityPrompt();
            else if (p.type === 'hide_inactivity_prompt') hideInactivityPrompt();
            else if (p.type === 'sync_sleep_timer') syncSleepTimerUI(p.value);
            else if (p.type === 'button_shape_update') applyButtonShapeStyle(p.style);
            else if (p.type === 'anti_spoiler_update') applyAntiSpoilerState(p.enabled);
            else if (p.type === 'letterbox_crop_state') syncCropChipsUI(p.mode);
            else if (p.type === 'seek_thumbnail_response') {
                if (p.dataUri && typeof p.timeMs === 'number') {
                    const bucket = Math.round(p.timeMs / 2000) * 2000;
                    _trickplayThumbCache.set(bucket, p.dataUri);
                    if (_trickplayThumbCache.size > 256) {
                        const oldest = _trickplayThumbCache.keys().next().value;
                        _trickplayThumbCache.delete(oldest);
                    }
                    if (_lastHoverTimeMs !== null && Math.abs(_lastHoverTimeMs - p.timeMs) <= 30000) {
                        const sCard = document.getElementById('seekThumbCard');
                        const sImg = document.getElementById('seekThumbImg');
                        const sSkeleton = document.getElementById('seekThumbSkeleton');
                        const sSprite = document.getElementById('seekThumbSprite');
                        const sTip = document.getElementById('seekTooltip');
                        if (sCard && sImg && sTip) {
                            if (sSprite) sSprite.style.display = 'none';
                            if (sSkeleton) sSkeleton.style.display = 'none';
                            sImg.style.display = 'block';
                            sImg.style.position = 'static';
                            sImg.style.transform = 'none';
                            sImg.style.width = '100%';
                            sImg.style.height = '100%';
                            sImg.style.objectFit = 'cover';
                            sImg.src = p.dataUri;
                            sCard.style.display = 'block';
                            sTip.classList.add('has-thumb');
                        }
                    }
                }
            }
            else if (p.type === 'cancel_countdown') {
                if (endCountdownTimer) {
                    clearInterval(endCountdownTimer);
                    endCountdownTimer = null;
                }
                isUpNextPreRollActive = false;
                const overlay = document.getElementById('videoEndedOverlay');
                if (overlay) overlay.style.display = 'none';
            }
        } catch(e) {
            console.error('[handleMessage Error]', e);
            try {
                send('clientLog', `[handleMessage Error] ${e && e.message ? e.message : e}`);
            } catch(_) {}
        }
    };

    // window.playerUpdate is the legacy path used by some Kotlin callers that
    // call executeScript("window.playerUpdate(...)") directly
    window.playerUpdate = handleMessage;

    if (window.chrome && window.chrome.webview) {
        if (!window._msgListenerAttached) {
            window._msgListenerAttached = true;
            window.chrome.webview.addEventListener('message', e => {
                // e.data from PostWebMessageAsJson is already parsed in WebView2
                handleMessage(e.data);
            });
        }
    }

    // Subtitle Search Modal
    // ── Subtitle Search Modal & Custom Dropdown ──────────────────────────────
    const ALL_SUB_LANGUAGES = [
        { code: '', label: 'All Languages', badge: 'ALL', popular: true },
        { code: 'en', label: 'English', badge: 'ENG', popular: true },
        { code: 'es', label: 'Spanish', badge: 'ESP', popular: true },
        { code: 'fr', label: 'French', badge: 'FRA', popular: true },
        { code: 'de', label: 'German', badge: 'DEU', popular: true },
        { code: 'pt', label: 'Portuguese', badge: 'POR', popular: true },
        { code: 'it', label: 'Italian', badge: 'ITA', popular: true },
        { code: 'ar', label: 'Arabic', badge: 'ARA', popular: true },
        { code: 'hi', label: 'Hindi', badge: 'HIN', popular: true },
        { code: 'ru', label: 'Russian', badge: 'RUS', popular: true },
        { code: 'ja', label: 'Japanese', badge: 'JPN', popular: true },
        { code: 'ko', label: 'Korean', badge: 'KOR', popular: true },
        { code: 'zh', label: 'Chinese', badge: 'ZHO', popular: true },
        { code: 'tr', label: 'Turkish', badge: 'TUR', popular: true },
        { code: 'nl', label: 'Dutch', badge: 'NLD', popular: true },
        { code: 'pl', label: 'Polish', badge: 'POL', popular: true },
        { code: 'id', label: 'Indonesian', badge: 'IND', popular: true },
        { code: 'vi', label: 'Vietnamese', badge: 'VIE', popular: true },
        { code: 'th', label: 'Thai', badge: 'THA', popular: true },
        { code: 'af', label: 'Afrikaans', badge: 'AFR' },
        { code: 'sq', label: 'Albanian', badge: 'ALB' },
        { code: 'am', label: 'Amharic', badge: 'AMH' },
        { code: 'hy', label: 'Armenian', badge: 'ARM' },
        { code: 'az', label: 'Azerbaijani', badge: 'AZE' },
        { code: 'eu', label: 'Basque', badge: 'BAQ' },
        { code: 'be', label: 'Belarusian', badge: 'BEL' },
        { code: 'bn', label: 'Bengali', badge: 'BEN' },
        { code: 'bs', label: 'Bosnian', badge: 'BOS' },
        { code: 'bg', label: 'Bulgarian', badge: 'BUL' },
        { code: 'my', label: 'Burmese', badge: 'MYA' },
        { code: 'ca', label: 'Catalan', badge: 'CAT' },
        { code: 'hr', label: 'Croatian', badge: 'HRV' },
        { code: 'cs', label: 'Czech', badge: 'CZE' },
        { code: 'da', label: 'Danish', badge: 'DAN' },
        { code: 'et', label: 'Estonian', badge: 'EST' },
        { code: 'tl', label: 'Filipino', badge: 'FIL' },
        { code: 'fi', label: 'Finnish', badge: 'FIN' },
        { code: 'gl', label: 'Galician', badge: 'GLG' },
        { code: 'ka', label: 'Georgian', badge: 'GEO' },
        { code: 'el', label: 'Greek', badge: 'ELL' },
        { code: 'gu', label: 'Gujarati', badge: 'GUJ' },
        { code: 'he', label: 'Hebrew', badge: 'HEB' },
        { code: 'hu', label: 'Hungarian', badge: 'HUN' },
        { code: 'is', label: 'Icelandic', badge: 'ISL' },
        { code: 'kn', label: 'Kannada', badge: 'KAN' },
        { code: 'kk', label: 'Kazakh', badge: 'KAZ' },
        { code: 'km', label: 'Khmer', badge: 'KHM' },
        { code: 'ku', label: 'Kurdish', badge: 'KUR' },
        { code: 'lo', label: 'Lao', badge: 'LAO' },
        { code: 'lv', label: 'Latvian', badge: 'LAV' },
        { code: 'lt', label: 'Lithuanian', badge: 'LIT' },
        { code: 'mk', label: 'Macedonian', badge: 'MKD' },
        { code: 'ms', label: 'Malay', badge: 'MAY' },
        { code: 'ml', label: 'Malayalam', badge: 'MAL' },
        { code: 'mr', label: 'Marathi', badge: 'MAR' },
        { code: 'mn', label: 'Mongolian', badge: 'MON' },
        { code: 'ne', label: 'Nepali', badge: 'NEP' },
        { code: 'no', label: 'Norwegian', badge: 'NOR' },
        { code: 'fa', label: 'Persian', badge: 'PER' },
        { code: 'pa', label: 'Punjabi', badge: 'PAN' },
        { code: 'ro', label: 'Romanian', badge: 'RON' },
        { code: 'sr', label: 'Serbian', badge: 'SRP' },
        { code: 'si', label: 'Sinhala', badge: 'SIN' },
        { code: 'sk', label: 'Slovak', badge: 'SLK' },
        { code: 'sl', label: 'Slovenian', badge: 'SLV' },
        { code: 'so', label: 'Somali', badge: 'SOM' },
        { code: 'sw', label: 'Swahili', badge: 'SWA' },
        { code: 'sv', label: 'Swedish', badge: 'SWE' },
        { code: 'ta', label: 'Tamil', badge: 'TAM' },
        { code: 'te', label: 'Telugu', badge: 'TEL' },
        { code: 'uk', label: 'Ukrainian', badge: 'UKR' },
        { code: 'ur', label: 'Urdu', badge: 'URD' },
        { code: 'uz', label: 'Uzbek', badge: 'UZB' },
        { code: 'yi', label: 'Yiddish', badge: 'YID' },
    ];

    window.toggleCustomLangDropdown = (e) => {
        if (e) e.stopPropagation();
        const popover = document.getElementById('customLangPopover');
        const trigger = document.getElementById('customLangTrigger');
        if (!popover) return;
        const isOpen = popover.style.display === 'flex';
        if (isOpen) {
            popover.style.display = 'none';
        } else {
            popover.style.display = 'flex';
            renderCustomLangOptions('');
            const searchInp = document.getElementById('customLangSearchInput');
            if (searchInp) {
                searchInp.value = '';
                searchInp.focus();
            }
        }
    };

    window.filterCustomLanguages = (query) => {
        renderCustomLangOptions(query.trim().toLowerCase());
    };

    window.selectCustomLanguage = (code, label) => {
        const hiddenInp = document.getElementById('subSearchLang');
        const labelEl = document.getElementById('selectedLangLabel');
        const popover = document.getElementById('customLangPopover');
        if (hiddenInp) hiddenInp.value = code;
        if (labelEl) labelEl.innerText = label;
        if (popover) popover.style.display = 'none';
    };

    const renderCustomLangOptions = (filterText) => {
        const listEl = document.getElementById('customLangOptionsList');
        if (!listEl) return;
        const currentCode = document.getElementById('subSearchLang')?.value || '';

        let filtered = ALL_SUB_LANGUAGES;
        if (filterText) {
            filtered = ALL_SUB_LANGUAGES.filter(l => 
                l.label.toLowerCase().includes(filterText) ||
                l.badge.toLowerCase().includes(filterText) ||
                l.code.toLowerCase().includes(filterText)
            );
        }

        if (filtered.length === 0) {
            listEl.innerHTML = '<div style="color:#777;font-size:12px;text-align:center;padding:12px;">No languages found</div>';
            return;
        }

        listEl.innerHTML = filtered.map(l => {
            const isSelected = l.code === currentCode;
            return `
            <div class="custom-lang-option ${isSelected ? 'selected' : ''}" onclick="selectCustomLanguage('${l.code}', '${l.label}')">
                <span>${l.label}</span>
                <span class="custom-lang-option-badge">${l.badge}</span>
            </div>`;
        }).join('');
    };

    let _subSearchSelectedMatch = null;
    let _subSuggestTimer = null;
    let _subSuggestSeq = 0;
    let _subSuggestItems = [];
    let _subSuggestActiveIdx = -1;

    const hideSubSuggestions = () => {
        if (_subSuggestTimer) {
            clearTimeout(_subSuggestTimer);
            _subSuggestTimer = null;
        }
        _subSuggestItems = [];
        _subSuggestActiveIdx = -1;
        const popover = document.getElementById('subSearchSuggestionsPopover');
        if (popover) popover.style.display = 'none';
    };

    const updateSubMatchHint = () => {
        const hintEl = document.getElementById('subSearchMatchHint');
        const textEl = document.getElementById('subSearchMatchHintText');
        if (!hintEl || !textEl) return;
        if (_subSearchSelectedMatch) {
            const m = _subSearchSelectedMatch;
            const releasePart = m.releaseYear ? ` (${m.releaseYear})` : '';
            const typePart = m.mediaType === 'series' ? 'Series' : 'Movie';
            const idPart = m.imdbId ? ` · ${m.imdbId}` : (m.tmdbId ? ` · TMDB:${m.tmdbId}` : '');
            textEl.textContent = `Matched: ${m.title}${releasePart} · ${typePart}${idPart}`;
            hintEl.style.display = 'flex';
        } else {
            textEl.textContent = '';
            hintEl.style.display = 'none';
        }
    };

    const renderSubSuggestions = () => {
        const popover = document.getElementById('subSearchSuggestionsPopover');
        const list = document.getElementById('subSearchSuggestionsList');
        if (!popover || !list) return;

        list.textContent = '';
        if (!_subSuggestItems.length) {
            popover.style.display = 'none';
            return;
        }

        _subSuggestItems.forEach((item, idx) => {
            const btn = document.createElement('button');
            btn.type = 'button';
            btn.className = 'subsearch-suggestion-item' + (idx === _subSuggestActiveIdx ? ' active' : '');

            const main = document.createElement('span');
            main.className = 'subsearch-suggestion-main';

            const titleSpan = document.createElement('span');
            titleSpan.className = 'subsearch-suggestion-title';
            titleSpan.textContent = item.title || '';
            main.appendChild(titleSpan);

            if (item.releaseYear) {
                const yearSpan = document.createElement('span');
                yearSpan.className = 'subsearch-suggestion-year';
                yearSpan.textContent = `(${item.releaseYear})`;
                main.appendChild(yearSpan);
            }

            const metaSpan = document.createElement('span');
            metaSpan.className = 'subsearch-suggestion-meta';
            metaSpan.textContent = item.mediaType === 'series' ? 'Series' : 'Movie';

            btn.appendChild(main);
            btn.appendChild(metaSpan);
            btn.addEventListener('click', (e) => {
                e.stopPropagation();
                selectSubSuggestion(idx);
            });
            list.appendChild(btn);
        });

        popover.style.display = 'flex';
    };

    const selectSubSuggestion = (index) => {
        const item = _subSuggestItems[index];
        if (!item) return;

        _subSearchSelectedMatch = item;
        const queryInput = document.getElementById('subSearchQuery');
        const clearBtn = document.getElementById('subSearchClearBtn');
        const seasonInput = document.getElementById('subSearchSeason');
        const episodeInput = document.getElementById('subSearchEpisode');

        if (queryInput) {
            queryInput.value = item.title || '';
            queryInput._userEdited = true;
        }
        if (clearBtn) {
            clearBtn.style.display = item.title ? 'flex' : 'none';
        }

        if (item.mediaType === 'movie') {
            if (seasonInput && !seasonInput._userEdited) seasonInput.value = '';
            if (episodeInput && !episodeInput._userEdited) episodeInput.value = '';
        }

        hideSubSuggestions();
        updateSearchTypeBadge();
        updateSubMatchHint();
        doSubSearch();
    };

    const scheduleSubSuggestions = (rawQuery) => {
        if (_subSuggestTimer) {
            clearTimeout(_subSuggestTimer);
            _subSuggestTimer = null;
        }
        const trimmed = (rawQuery || '').trim();
        if (trimmed.length < 2) {
            hideSubSuggestions();
            return;
        }
        _subSuggestTimer = setTimeout(() => {
            const queryInput = document.getElementById('subSearchQuery');
            const searchView = document.getElementById('audioSubsSearchView');
            if (!queryInput || document.activeElement !== queryInput || !searchView || searchView.style.display === 'none') {
                return;
            }
            const sVal = document.getElementById('subSearchSeason')?.value?.trim();
            const epVal = document.getElementById('subSearchEpisode')?.value?.trim();
            const preferredType = (sVal || epVal) ? 'series' : '';
            const requestId = ++_subSuggestSeq;
            send('suggestSubtitleTitles', JSON.stringify({ query: trimmed, preferredType, requestId }));
        }, 300);
    };

    const handleSubtitleTitleSuggestions = (p) => {
        if (!p || p.requestId !== _subSuggestSeq) return;
        const queryInput = document.getElementById('subSearchQuery');
        const searchView = document.getElementById('audioSubsSearchView');
        if (!queryInput || !searchView || searchView.style.display === 'none') return;
        if (document.activeElement !== queryInput) return;

        _subSuggestItems = Array.isArray(p.suggestions) ? p.suggestions : [];
        _subSuggestActiveIdx = -1;
        renderSubSuggestions();
    };

    window.clearSubSearchQuery = () => {
        const queryInput = document.getElementById('subSearchQuery');
        const clearBtn = document.getElementById('subSearchClearBtn');
        if (queryInput) {
            queryInput.value = '';
            queryInput._userEdited = true;
            queryInput.focus();
        }
        if (clearBtn) clearBtn.style.display = 'none';
        _subSearchSelectedMatch = null;
        hideSubSuggestions();
        updateSubMatchHint();
    };

    window.clearSelectedSubMatch = () => {
        _subSearchSelectedMatch = null;
        updateSubMatchHint();
    };

    document.addEventListener('click', (e) => {
        const inputWrap = document.getElementById('subSearchInputWrap');
        const popover = document.getElementById('subSearchSuggestionsPopover');
        if (popover && popover.style.display === 'flex' && inputWrap && !inputWrap.contains(e.target)) {
            hideSubSuggestions();
        }
    });

    // Close language popover if clicking outside
    document.addEventListener('click', (e) => {
        const wrap = document.getElementById('customLangSelectWrap');
        const popover = document.getElementById('customLangPopover');
        if (popover && popover.style.display === 'flex' && wrap && !wrap.contains(e.target)) {
            popover.style.display = 'none';
        }
    });

    // Subtitle Search & View Switching Logic
    const updateSearchTypeBadge = () => {
        const typeBadge = document.getElementById('subSearchTypeBadge');
        const sVal = document.getElementById('subSearchSeason')?.value?.trim();
        const epVal = document.getElementById('subSearchEpisode')?.value?.trim();
        if (!typeBadge) return;
        if (sVal || epVal) {
            const sNum = sVal ? parseInt(sVal, 10) : 1;
            const epNum = epVal ? parseInt(epVal, 10) : 1;
            typeBadge.innerText = `S${String(sNum).padStart(2, '0')} E${String(epNum).padStart(2, '0')}`;
            typeBadge.style.color = '#90caf9';
            typeBadge.style.borderColor = 'rgba(33, 150, 243, 0.3)';
        } else {
            typeBadge.innerText = 'Movie';
            typeBadge.style.color = 'rgba(255, 255, 255, 0.6)';
            typeBadge.style.borderColor = 'rgba(255, 255, 255, 0.12)';
        }
    };
    window.updateSearchTypeBadge = updateSearchTypeBadge;

    const switchToSubSearchView = (autoTriggerSearch = false) => {
        const tracksHeader = document.getElementById('audioSubsTracksHeader');
        const searchHeader = document.getElementById('audioSubsSearchHeader');
        const tracksView = document.getElementById('audioSubsTracksView');
        const tracksFooter = document.getElementById('audioSubsTracksFooter');
        const searchView = document.getElementById('audioSubsSearchView');

        if (tracksHeader) tracksHeader.style.display = 'none';
        if (tracksView) tracksView.style.display = 'none';
        if (tracksFooter) tracksFooter.style.display = 'none';

        if (searchHeader) searchHeader.style.display = 'flex';
        if (searchView) searchView.style.display = 'flex';

        // Smart metadata extraction
        const queryInput = document.getElementById('subSearchQuery');
        const clearBtn = document.getElementById('subSearchClearBtn');
        const seasonInput = document.getElementById('subSearchSeason');
        const episodeInput = document.getElementById('subSearchEpisode');

        const activeEp = (episodesData || []).find(e => e.isActive) ||
                         (window.lastMeta?.episodes || []).find(e => e.isActive);

        const rawTitle = (window.lastMeta?.title || currentTitle || '').trim();

        // 1. Title Auto-population (only if user hasn't typed manually)
        if (queryInput && !queryInput._userEdited) {
            let cleanTitle = rawTitle;
            if (cleanTitle) {
                cleanTitle = cleanTitle.replace(/\s*-\s*(S\d+[:\s]*)?E(?:pisode)?\s*\d+.*$/i, '').trim();
                if (cleanTitle.includes(' - ')) {
                    cleanTitle = cleanTitle.replace(/\s*-\s*S(?:eason)?\s*\d+.*$/i, '').trim();
                }
            }
            queryInput.value = cleanTitle;
            if (clearBtn) clearBtn.style.display = cleanTitle ? 'flex' : 'none';
        }

        // 2. Season & Episode Auto-population (only if user hasn't typed manually)
        let detectedSeason = '';
        let detectedEpisode = '';

        if (activeEp) {
            if (activeEp.season !== undefined && activeEp.season !== null && activeEp.season > 0) {
                detectedSeason = activeEp.season;
            }
            if (activeEp.episode !== undefined && activeEp.episode !== null && activeEp.episode > 0) {
                detectedEpisode = activeEp.episode;
            }
        }

        // Regex fallback from title string if metadata object didn't have explicit season/episode
        if (!detectedSeason && rawTitle) {
            const sMatch = rawTitle.match(/\bS(?:eason)?\s*(\d+)\b/i);
            if (sMatch) detectedSeason = parseInt(sMatch[1], 10);
        }
        if (!detectedEpisode && rawTitle) {
            const epMatch = rawTitle.match(/\bE(?:pisode)?\s*(\d+)\b/i);
            if (epMatch) detectedEpisode = parseInt(epMatch[1], 10);
        }

        // If episode was found in a series but season was omitted, default season to 1
        if (detectedEpisode && !detectedSeason) {
            detectedSeason = 1;
        }

        if (seasonInput && !seasonInput._userEdited) {
            seasonInput.value = detectedSeason !== '' ? detectedSeason : '';
        }
        if (episodeInput && !episodeInput._userEdited) {
            episodeInput.value = detectedEpisode !== '' ? detectedEpisode : '';
        }

        updateSearchTypeBadge();

        // Focus query input
        setTimeout(() => {
            queryInput?.focus();
        }, 50);

        // Auto-trigger search if clean query is present and no results yet
        if (autoTriggerSearch && queryInput && queryInput.value.trim().length > 1 && !_cachedSearchResults) {
            doSubSearch();
        }
    };
    window.switchToSubSearchView = switchToSubSearchView;

    const switchToSubTracksView = () => {
        const tracksHeader = document.getElementById('audioSubsTracksHeader');
        const searchHeader = document.getElementById('audioSubsSearchHeader');
        const tracksView = document.getElementById('audioSubsTracksView');
        const tracksFooter = document.getElementById('audioSubsTracksFooter');
        const searchView = document.getElementById('audioSubsSearchView');
        const langPopover = document.getElementById('customLangPopover');
        hideSubSuggestions();

        if (searchHeader) searchHeader.style.display = 'none';
        if (searchView) searchView.style.display = 'none';
        if (langPopover) langPopover.style.display = 'none';

        if (tracksHeader) tracksHeader.style.display = 'flex';
        if (tracksView) tracksView.style.display = 'flex';
        if (tracksFooter) tracksFooter.style.display = 'flex';
    };
    window.switchToSubTracksView = switchToSubTracksView;

    window.openSubSearchModal = (autoSearch = false) => {
        const popover = document.getElementById('audioSubsPopover');
        if (popover && !popover.classList.contains('open')) {
            togglePanel('audioSubsPopover');
        }
        switchToSubSearchView(autoSearch);
    };

    window.closeSubSearchModal = () => {
        switchToSubTracksView();
    };

    window.showToast = (msg) => {
        if (!msg) return;
        let overlay = document.getElementById('toastOverlay');
        if (!overlay) {
            overlay = document.createElement('div');
            overlay.id = 'toastOverlay';
            document.body.appendChild(overlay);
        }

        // Deduplicate identical active toasts
        const existingToasts = overlay.querySelectorAll('.hud-toast');
        for (const t of existingToasts) {
            if (t.dataset.msg === msg) return;
        }

        while (overlay.children.length >= 2) {
            overlay.removeChild(overlay.firstChild);
        }

        const lower = msg.toLowerCase();
        let toastType = 'info';
        let title = msg;
        let subtext = '';
        let iconSvg = '';

        if (lower.includes('failed') && (lower.includes('switching') || lower.includes('source') || lower.includes('next'))) {
            toastType = 'warning';
            title = 'Switching Source';
            subtext = msg;
            iconSvg = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 9v4m0 4h.01M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z"/></svg>';
        } else if (lower.startsWith('skipped')) {
            toastType = 'skip';
            title = msg;
            subtext = '';
            iconSvg = '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M4 18l8.5-6L4 6v12zm9-12v12l8.5-6L13 6z"/></svg>';
        } else if (lower.startsWith('loaded subtitle:')) {
            toastType = 'success';
            title = 'Subtitle Loaded';
            subtext = msg.substring('Loaded subtitle:'.length).trim();
            iconSvg = '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm-9 9H7v-2h4v2zm7 0h-5v-2h5v2z"/></svg>';
        } else if (lower.startsWith('failed to load subtitle:')) {
            toastType = 'warning';
            title = 'Subtitle Load Failed';
            subtext = msg.substring('Failed to load subtitle:'.length).trim();
            iconSvg = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 9v4m0 4h.01M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z"/></svg>';
        } else if (lower.startsWith('screenshot saved to')) {
            toastType = 'success';
            title = 'Screenshot Captured';
            const dest = msg.substring('Screenshot saved to'.length).trim();
            subtext = dest ? `Saved to ${dest}` : '';
            iconSvg = '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M9 2L7.17 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2h-3.17L15 2H9zm3 15c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z"/></svg>';
        } else if (lower.startsWith('now playing') || lower.includes('ready')) {
            toastType = 'success';
            title = msg;
            iconSvg = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"><path d="M5 13l4 4L19 7"/></svg>';
        } else if (lower.startsWith('seek:')) {
            toastType = 'info';
            title = msg;
            iconSvg = '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M11 18V6l-8.5 6 8.5 6zm.5-6l8.5 6V6l-8.5 6z"/></svg>';
        } else if (lower.startsWith('loop:')) {
            toastType = 'info';
            title = msg;
            iconSvg = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M17 1l4 4-4 4m4-4H7a5 5 0 0 0-5 5v1m5 13l-4-4 4-4m-4 4h14a5 5 0 0 0 5-5v-1"/></svg>';
        } else if (lower.includes('failed') || lower.includes('error') || lower.includes('falling back') || lower.includes('timeout')) {
            toastType = 'warning';
            title = msg;
            iconSvg = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 9v4m0 4h.01M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z"/></svg>';
        } else {
            toastType = 'info';
            title = msg;
            iconSvg = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M12 16v-4m0-4h.01"/></svg>';
        }

        const toast = document.createElement('div');
        toast.className = `hud-toast ${toastType}`;
        toast.dataset.msg = msg;

        const iconWrap = document.createElement('div');
        iconWrap.className = 'hud-toast-icon-wrap';
        iconWrap.innerHTML = iconSvg;

        const content = document.createElement('div');
        content.className = 'hud-toast-content';

        const titleEl = document.createElement('div');
        titleEl.className = 'hud-toast-title';
        titleEl.textContent = title;
        content.appendChild(titleEl);

        if (subtext) {
            const subtextEl = document.createElement('div');
            subtextEl.className = 'hud-toast-subtext';
            subtextEl.textContent = subtext;
            content.appendChild(subtextEl);
        }

        toast.appendChild(iconWrap);
        toast.appendChild(content);
        overlay.appendChild(toast);

        requestAnimationFrame(() => {
            toast.classList.add('show');
        });

        const displayDuration = toastType === 'warning' ? 3600 : 2500;
        setTimeout(() => {
            toast.classList.remove('show');
            setTimeout(() => toast.remove(), 260);
        }, displayDuration);
    };

    // Subtitle Search Execution
    window.doSubSearch = () => {
        hideSubSuggestions();
        const queryEl = document.getElementById('subSearchQuery');
        const query   = queryEl?.value?.trim() || '';
        const lang    = document.getElementById('subSearchLang')?.value || '';
        const season  = document.getElementById('subSearchSeason')?.value?.trim() || '';
        const episode = document.getElementById('subSearchEpisode')?.value?.trim() || '';
        if (!query) {
            queryEl?.focus();
            return;
        }

        const resultsEl  = document.getElementById('subSearchResults');
        const statusEl   = document.getElementById('subSearchStatus');
        const chipsEl    = document.getElementById('subSearchChipsContainer');
        const searchBtn  = document.getElementById('subSearchBtn');
        const btnText    = document.getElementById('subSearchBtnText');
        const spinner    = document.getElementById('subSearchSpinner');

        if (resultsEl) resultsEl.innerHTML = '';
        if (chipsEl) { chipsEl.innerHTML = ''; chipsEl.style.display = 'none'; }
        if (statusEl) {
            statusEl.style.display = 'block';
            statusEl.innerHTML = '<div style="display:flex;align-items:center;justify-content:center;gap:10px;"><div class="subsearch-spinner"></div><span>Searching online providers...</span></div>';
        }

        if (searchBtn) searchBtn.style.pointerEvents = 'none';
        if (btnText) btnText.style.display = 'none';
        if (spinner) spinner.style.display = 'block';

        const manualQuery = Boolean(queryEl && queryEl._userEdited);
        const picked = _subSearchSelectedMatch;
        const directImdb = /^tt\d{5,}$/i.test(query) ? query.toLowerCase() : '';
        const imdbId = picked?.imdbId || directImdb || (!manualQuery && window.lastMeta && window.lastMeta.imdbId ? window.lastMeta.imdbId : '');
        const tmdbId = picked?.tmdbId || null;
        const year = picked?.year || null;
        const mediaType = picked?.mediaType || ((season || episode) ? 'series' : '');
        send('searchSubtitles', JSON.stringify({ query, lang, season, episode, imdbId, tmdbId, year, mediaType, manualQuery }));
    };

    // Render Subtitle Results with Quick Filters
    let _cachedSearchResults = [];
    let _activeFilterLang = 'all';

    const handleSubtitleSearchResults = (p) => {
        const statusEl   = document.getElementById('subSearchStatus');
        const resultsEl  = document.getElementById('subSearchResults');
        const chipsEl    = document.getElementById('subSearchChipsContainer');
        const searchBtn  = document.getElementById('subSearchBtn');
        const btnText    = document.getElementById('subSearchBtnText');
        const spinner    = document.getElementById('subSearchSpinner');

        if (searchBtn) searchBtn.style.pointerEvents = 'auto';
        if (btnText) btnText.style.display = 'block';
        if (spinner) spinner.style.display = 'none';

        if (!resultsEl) return;
        if (statusEl) statusEl.style.display = 'none';

        const results = p.results || [];
        _cachedSearchResults = results;
        _activeFilterLang = 'all';

        if (results.length === 0) {
            resultsEl.innerHTML = `
            <div style="display:flex;flex-direction:column;align-items:center;justify-content:center;padding:36px;color:#777;gap:12px;">
                <svg width="40" height="40" viewBox="0 0 24 24" fill="currentColor" style="opacity:0.6;"><path d="M11.99 2C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12S17.52 2 11.99 2zM12 20c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8zm3.5-9c.83 0 1.5-.67 1.5-1.5S16.33 8 15.5 8 14 8.67 14 9.5s.67 1.5 1.5 1.5zm-7 0c.83 0 1.5-.67 1.5-1.5S9.33 8 8.5 8 7 8.67 7 9.5 7.67 11 8.5 11zm3.5 3c-2.33 0-4.31 1.46-5.11 3.5h10.22c-.8-2.04-2.78-3.5-5.11-3.5z"/></svg>
                <div style="font-size:14px;font-weight:500;">No subtitles found</div>
                <div style="font-size:12px;color:#666;">Try adjusting the title or switching language filter to "All".</div>
            </div>`;
            return;
        }

        // Build Language Counts for Quick Filter Chips
        const langCounts = {};
        results.forEach(r => {
            const l = (r.langName || r.lang || 'Other');
            langCounts[l] = (langCounts[l] || 0) + 1;
        });

        if (chipsEl && Object.keys(langCounts).length > 1) {
            chipsEl.style.display = 'flex';
            let chipHtml = `<div class="subsearch-quick-chip active" data-lang="all" onclick="filterSubResults('all')">All (${results.length})</div>`;
            for (const [langName, count] of Object.entries(langCounts)) {
                chipHtml += `<div class="subsearch-quick-chip" data-lang="${langName}" onclick="filterSubResults('${langName}')">${langName} (${count})</div>`;
            }
            chipsEl.innerHTML = chipHtml;
        }

        renderFilteredResults();
    };

    window.filterSubResults = (langName) => {
        _activeFilterLang = langName;
        const chips = document.querySelectorAll('.subsearch-quick-chip');
        chips.forEach(c => {
            if (c.dataset.lang === langName) c.classList.add('active');
            else c.classList.remove('active');
        });
        renderFilteredResults();
    };

    const renderFilteredResults = () => {
        const resultsEl = document.getElementById('subSearchResults');
        if (!resultsEl) return;

        let filtered = _cachedSearchResults;
        if (_activeFilterLang !== 'all') {
            filtered = _cachedSearchResults.filter(r => (r.langName || r.lang || 'Other') === _activeFilterLang);
        }

        if (filtered.length === 0) {
            resultsEl.innerHTML = '<div style="color:#888;font-size:13px;text-align:center;padding:24px;">No subtitles for selected filter.</div>';
            return;
        }

        resultsEl.innerHTML = filtered.map((r, i) => {
            const originalIndex = _cachedSearchResults.indexOf(r);
            const badge = (r.langBadge || (r.lang || '??').substring(0, 3)).toUpperCase();
            const name = (r.name || 'Unknown Subtitle');
            const source = r.source || 'Online Provider';
            const epTag = [
                r.seasonNumber ? `S${String(r.seasonNumber).padStart(2,'0')}` : '',
                r.epNumber     ? `E${String(r.epNumber).padStart(2,'0')}` : ''
            ].filter(Boolean).join(' ');

            // Badge Color Class
            let badgeClass = 'other';
            if (badge === 'ENG') badgeClass = 'eng';
            else if (badge === 'ESP' || badge === 'SPA' || badge === 'SPL') badgeClass = 'esp';
            else if (badge === 'FRA' || badge === 'FRE') badgeClass = 'fra';
            else if (badge === 'DEU' || badge === 'GER') badgeClass = 'deu';
            else if (badge === 'ARA') badgeClass = 'ara';
            else if (badge === 'HIN') badgeClass = 'hin';
            else if (badge === 'POR' || badge === 'POB') badgeClass = 'por';

            return `
            <div class="sub-result-item" onclick="downloadSubtitle(event, ${originalIndex})">
                <div class="sub-lang-pill ${escapeHtml(badgeClass)}">${escapeHtml(badge)}</div>
                <div style="flex:1;min-width:0;">
                    <div style="display:flex;align-items:center;gap:8px;">
                        <span style="color:#f0f0f0;font-size:14px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">${escapeHtml(name)}</span>
                        ${epTag ? `<span style="color:#90caf9;background:rgba(33,150,243,0.12);border:1px solid rgba(33,150,243,0.25);padding:1px 6px;border-radius:5px;font-size:11px;font-weight:700;white-space:nowrap;">${escapeHtml(epTag)}</span>` : ''}
                    </div>
                    <div style="color:#777;font-size:12px;margin-top:3px;display:flex;align-items:center;gap:5px;">
                        <svg width="12" height="12" viewBox="0 0 24 24" fill="currentColor"><path d="M11.99 2C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12S17.52 2 11.99 2zm6.93 6h-2.95c-.32-1.25-.78-2.45-1.38-3.56 1.84.63 3.37 1.91 4.33 3.56zM12 4.04c.83 1.2 1.48 2.53 1.91 3.96h-3.82c.43-1.43 1.08-2.76 1.91-3.96zM4.26 14C4.1 13.36 4 12.69 4 12s.1-1.36.26-2h3.38c-.08.66-.14 1.32-.14 2 0 .68.06 1.34.14 2H4.26zm.82 2h2.95c.32 1.25.78 2.45 1.38 3.56-1.84-.63-3.37-1.9-4.33-3.56zm2.95-8H5.08c.96-1.66 2.49-2.93 4.33-3.56C8.81 5.55 8.35 6.75 8.03 8zM12 19.96c-.83-1.2-1.48-2.53-1.91-3.96h3.82c-.43 1.43-1.08 2.76-1.91 3.96zM14.34 14H9.66c-.09-.66-.16-1.32-.16-2 0-.68.07-1.35.16-2h4.68c.09.65.16 1.32.16 2 0 .68-.07 1.34-.16 2zm.25 5.56c.6-1.11 1.06-2.31 1.38-3.56h2.95c-.96 1.65-2.49 2.93-4.33 3.56zM16.36 14c.08-.66.14-1.32.14-2 0-.68-.06-1.34-.14-2h3.38c.16.64.26 1.31.26 2s-.1 1.36-.26 2h-3.38z"/></svg>
                        <span>${escapeHtml(source)}</span>
                    </div>
                </div>
                <button class="sub-download-btn" id="subDlBtn_${originalIndex}" onclick="downloadSubtitle(event, ${originalIndex})" title="Download and Apply Subtitle">
                    <svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor"><path d="M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z"/></svg>
                </button>
            </div>`;
        }).join('');
    };

    window.downloadSubtitle = (e, index) => {
        if (e) e.stopPropagation();
        const results = _cachedSearchResults;
        if (!results || !results[index]) {
            console.error('[SubSearch] Invalid index:', index);
            return;
        }
        const r = results[index];
        console.log('[SubSearch] Downloading subtitle:', r);
        
        const btn = document.getElementById(`subDlBtn_${index}`) || (e ? e.currentTarget : null);
        if (btn) {
            btn.classList.add('downloading');
            btn.innerHTML = '<div class="subsearch-spinner" style="width:16px;height:16px;border-width:2px;"></div>';
        }

        send('downloadSubtitle', JSON.stringify({
            idPrefix: r.idPrefix || '',
            data: r.data || '',
            name: r.name || '',
            lang: r.lang || '',
            source: r.source || '',
        }));
        
        // Brief success feedback then return to tracks view
        setTimeout(() => {
            if (btn) {
                btn.classList.remove('downloading');
                btn.classList.add('success');
                btn.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor"><path d="M9 16.2L4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4L9 16.2z"/></svg>';
            }
            setTimeout(() => {
                switchToSubTracksView();
            }, 450);
        }, 400);
    };

    // Mark query and season/episode as user-edited and trigger debounced text suggestions
    document.getElementById('subSearchQuery')?.addEventListener('input', function() {
        this._userEdited = true;
        _subSearchSelectedMatch = null;
        updateSubMatchHint();
        const clearBtn = document.getElementById('subSearchClearBtn');
        if (clearBtn) clearBtn.style.display = this.value ? 'flex' : 'none';
        scheduleSubSuggestions(this.value);
    });
    document.getElementById('subSearchQuery')?.addEventListener('keydown', function(e) {
        const popover = document.getElementById('subSearchSuggestionsPopover');
        const isOpen = Boolean(popover && popover.style.display === 'flex' && _subSuggestItems.length > 0);
        if (e.key === 'ArrowDown' && isOpen) {
            e.preventDefault();
            _subSuggestActiveIdx = (_subSuggestActiveIdx + 1) % _subSuggestItems.length;
            renderSubSuggestions();
        } else if (e.key === 'ArrowUp' && isOpen) {
            e.preventDefault();
            _subSuggestActiveIdx = _subSuggestActiveIdx <= 0 ? _subSuggestItems.length - 1 : _subSuggestActiveIdx - 1;
            renderSubSuggestions();
        } else if (e.key === 'Escape' && isOpen) {
            e.preventDefault();
            e.stopPropagation();
            hideSubSuggestions();
        } else if (e.key === 'Enter') {
            e.preventDefault();
            if (isOpen && _subSuggestActiveIdx >= 0) {
                selectSubSuggestion(_subSuggestActiveIdx);
            } else {
                doSubSearch();
            }
        }
    });
    document.getElementById('subSearchSeason')?.addEventListener('input', function() {
        this._userEdited = true;
        updateSearchTypeBadge();
    });
    document.getElementById('subSearchEpisode')?.addEventListener('input', function() {
        this._userEdited = true;
        updateSearchTypeBadge();
    });

    // Button Listeners
    playPauseBtn.addEventListener('click', e => { 
        e.stopPropagation(); 
        send('togglePlay'); 
        triggerActionFeedback(globalIsPlaying ? SVGS.pause : SVGS.play, 'center');
    });

    // Screen Click/Double-Click Zones logic
    let clickCount = 0;
    let clickTimer = null;
    
    // Hold-to-speed logic
    let holdSpeedTimer = null;
    let isHoldingSpeed = false;
    let wasHoldingSpeed = false;
    let originalSpeed = 1.0;
    const holdSpeedHud = document.getElementById('holdSpeedHud');
    const holdSpeedHudText = document.getElementById('holdSpeedHudText');
    const restoreHoldSpeed = () => {
        if (!isHoldingSpeed) return;
        isHoldingSpeed = false;
        holdSpeedHud.classList.remove('show');
        applySpeed(originalSpeed);
    };

    window.__resetHoldSpeedState = () => {
        clearTimeout(holdSpeedTimer);
        clearTimeout(clickTimer);
        clickCount = 0;
        if (isHoldingSpeed) {
            isHoldingSpeed = false;
            holdSpeedHud.classList.remove('show');
        }
        wasHoldingSpeed = false;
    };

    const handleZoneHoldStart = (zoneName) => {
        if (durationMs <= 0 || !globalIsPlaying) return; // Don't allow holding if paused or live stream
        clearTimeout(holdSpeedTimer);
        holdSpeedTimer = setTimeout(() => {
            isHoldingSpeed = true;
            const slider = document.getElementById('speedSlider');
            const parsedSlider = slider ? parseFloat(slider.value) : NaN;
            originalSpeed = (typeof window.currentSpeed === 'number' && !isNaN(window.currentSpeed))
                ? window.currentSpeed
                : (!isNaN(parsedSlider) ? parsedSlider : 1.0);
            const newSpeed = zoneName === 'left' ? 0.5 : 2.0;
            send('setMpvProperty', `speed:${newSpeed}`);
            holdSpeedHudText.innerText = zoneName === 'left' ? '0.5x Speed' : '2x Speed';
            holdSpeedHud.classList.add('show');
            clickCount = 0; // Prevent the release from triggering a double-tap seek
        }, 400); // Trigger after 400ms of holding
    };

    const handleZoneHoldEnd = () => {
        clearTimeout(holdSpeedTimer);
        if (isHoldingSpeed) {
            wasHoldingSpeed = true;
            setTimeout(() => { wasHoldingSpeed = false; }, 100);
            restoreHoldSpeed();
        }
    };

    const handleZoneClick = (zoneName, e) => {
        e.stopPropagation();
        if (wasHoldingSpeed) return;
        clickCount++;
        if (clickCount === 1) {
            clickTimer = setTimeout(() => {
                clickCount = 0;
                send('togglePlay');
                triggerActionFeedback(globalIsPlaying ? SVGS.pause : SVGS.play, 'center');
                showControls();
            }, 250);
        } else if (clickCount === 2) {
            clearTimeout(clickTimer);
            clickCount = 0;
            send('toggleFullscreen');
        }
    };

    function revealProbingControls() {
        if (!document.body.classList.contains('player-presentation-pending')) return;
        const slot = document.querySelector('.probing-title-slot');
        const top = slot?.getBoundingClientRect().top;
        document.body.classList.remove('player-presentation-pending');
        if (!slot?.animate || window.matchMedia?.('(prefers-reduced-motion: reduce)')?.matches) return;
        const delta = top - slot.getBoundingClientRect().top;
        const timing = { duration: 320, easing: 'cubic-bezier(.22, 1, .36, 1)' };
        if (delta) slot.animate([{ transform: `translateY(${delta}px)` }, { transform: 'none' }], timing);
        document.querySelectorAll('#linkProbingContent > :not(#linkProbingHero), #linkProbingSubtitle, #probingTopBackBtn')
            .forEach(element => element.animate([{ opacity: 0 }, { opacity: 1 }], timing));
    }

    let isExiting = false;
    function triggerExit() {
        if (isExiting) return;
        isExiting = true;
        closeAllPanels();
        const plate = document.getElementById('linkProbingOverlay');
        if (!plate || document.body.classList.contains('player-presentation-pending')) {
            send('exitPlayer');
            return;
        }
        let timeout;
        let finished = false;
        const finish = () => {
            if (finished) return;
            finished = true;
            clearTimeout(timeout);
            plate.removeEventListener('transitionend', onTransition);
            send('exitPlayer');
        };
        const onTransition = event => {
            if (event.target === plate && event.propertyName === 'opacity') finish();
        };
        plate.addEventListener('transitionend', onTransition);
        document.body.classList.add('player-presentation-returning');
        if (window.matchMedia?.('(prefers-reduced-motion: reduce)')?.matches ||
            (plate.classList.contains('active') && !plate.classList.contains('dismissing'))) {
            // An already opaque cover has no opacity transition to acknowledge.
            requestAnimationFrame(() => requestAnimationFrame(finish));
        }
        timeout = setTimeout(finish, 300);
    }

    zoneLeft.addEventListener('click', e => handleZoneClick('left', e));
    zoneCenter.addEventListener('click', e => handleZoneClick('center', e));
    zoneRight.addEventListener('click', e => handleZoneClick('right', e));

    zoneLeft.addEventListener('mousedown', () => handleZoneHoldStart('left'));
    zoneRight.addEventListener('mousedown', () => handleZoneHoldStart('right'));
    zoneLeft.addEventListener('touchstart', () => handleZoneHoldStart('left'), {passive: true});
    zoneRight.addEventListener('touchstart', () => handleZoneHoldStart('right'), {passive: true});

    ['mouseup', 'mouseleave', 'touchend', 'touchcancel'].forEach(evt => {
        zoneLeft.addEventListener(evt, handleZoneHoldEnd);
        zoneRight.addEventListener(evt, handleZoneHoldEnd);
    });

    document.getElementById('probingPlayBtn').addEventListener('click', e => { 
        e.stopPropagation(); 
        const btn = e.currentTarget;
        btn.innerHTML = `<svg viewBox="0 0 24 24" fill="currentColor" width="16" height="16"><path d="M12 4V2A10 10 0 0 0 2 12h2a8 8 0 0 1 8-8z"><animateTransform attributeName="transform" type="rotate" from="0 12 12" to="360 12 12" dur="1s" repeatCount="indefinite"/></path></svg> Skipping...`;
        btn.style.opacity = '0.7';
        btn.style.pointerEvents = 'none';
        setProbingStatus('Skipping discovery • Connecting to best source…', 'connecting', true);
        send('skipScraping'); 
    });
    document.getElementById('probingTopBackBtn')?.addEventListener('click', e => { e.stopPropagation(); triggerExit(); });
    document.getElementById('probingRetryBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        const retryBtn = e.currentTarget;
        retryBtn.style.opacity = '0.7';
        retryBtn.style.pointerEvents = 'none';
        send('retryPlayback');
    });
    document.getElementById('probingServersBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        togglePanel('serversPanel');
    });
    document.getElementById('probingCopyDiagBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        const diag = (window.lastMeta && window.lastMeta.exhaustionDiagnostics) || '';
        send('copyDiagnostics', diag);
    });
    document.getElementById('probingBackBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        triggerExit();
    });

    fullscreenBtn.addEventListener('click', e => { e.stopPropagation(); send('toggleFullscreen'); });
    const pipBtn = document.getElementById('pipBtn');
    if (pipBtn) pipBtn.addEventListener('click', e => { e.stopPropagation(); send('togglePip'); });
    backBtn.addEventListener('click', e => { e.stopPropagation(); triggerExit(); });
    muteBtn.addEventListener('click', e => {
        e.stopPropagation();
        const nextMuted = !isMuted;
        applyMuteVisuals(nextMuted);
        send('toggleMute');
    });
    document.getElementById('skipBackwardBtn').addEventListener('click', e => {
        e.stopPropagation();
        const seekMs = window.seekDurationMs || 10000;
        doRelativeSeek(-seekMs);
    });
    document.getElementById('skipForwardBtn').addEventListener('click', e => {
        e.stopPropagation();
        const seekMs = window.seekDurationMs || 10000;
        doRelativeSeek(seekMs);
    });

    const performSkipInterval = (e) => {
        if (e) {
            e.preventDefault();
            e.stopPropagation();
        }
        const r = document.getElementById('resumeOverlay');
        if (r) r.style.display = 'none';
        const sBtn = document.getElementById('skipBtn');
        if (sBtn) {
            sBtn.style.display = 'none';
            sBtn.classList.remove('idle-faded');
            window._skipBtnActiveSince = 0;
        }

        send('skipInterval');
    };

    const skipBtnElem = document.getElementById('skipBtn');
    if (skipBtnElem) {
        skipBtnElem.addEventListener('click', performSkipInterval);
        skipBtnElem.addEventListener('pointerdown', e => e.stopPropagation());
    }

    const triggerNextEpisode = () => { const activeIdx = (episodesData || []).findIndex(e => e.isActive); const nextEp = (activeIdx !== -1 && activeIdx < (episodesData || []).length - 1) ? episodesData[activeIdx + 1] : null; if (nextEp) { const isLocked = !!(nextEp.isLocked || (nextEp.id && (nextEp.id.startsWith('unreleased_') || nextEp.id.startsWith('synthetic_') || nextEp.id === 'null' || nextEp.id === '{}' || nextEp.id === '[]' || !nextEp.id.trim()))); if (isLocked) { const lockText = nextEp.releaseDateText || 'Upcoming'; const toastMsg = (lockText.includes('Missing') || lockText.includes('Unavailable') || lockText.includes('Not on')) ? lockText : 'Episode is unreleased (' + lockText + ')'; showHudToast(toastMsg); return; } }
        if (endCountdownTimer) { clearInterval(endCountdownTimer); endCountdownTimer = null; } isUpNextPreRollActive = false;
        // transition to next episode
        videoEndedOverlay.style.display = 'none';
        evaluateUIStates();
        document.getElementById('overlay').style.opacity = '';
        forceShowLoading();
        send('loadNextEpisode');
    };
    window.triggerNextEpisode = triggerNextEpisode; nextEpBtn.addEventListener('click', e => { e.stopPropagation(); triggerNextEpisode(); });

    // ── Next Episode Hover Card Logic ─────────────────────────────
    let nextEpPreviewTimer = null;
    const nextEpWrapper = document.getElementById('nextEpBtnWrapper');
    const nextEpCard = document.getElementById('nextEpPreviewCard');

    function applyEpisodeThumbWithFallback(thumb, placeholder, primaryUrl, fallbackUrl) {
        if (!thumb) return;
        const cleanUrl = (u) => {
            const s = typeof u === 'string' ? u.trim() : '';
            return (!s || s === 'null' || s === 'undefined') ? '' : s;
        };
        const candidates = [];
        for (const raw of [primaryUrl, fallbackUrl]) {
            const clean = cleanUrl(raw);
            if (clean && !candidates.includes(clean)) candidates.push(clean);
        }
        const showPlaceholder = () => {
            thumb.onload = null;
            thumb.onerror = null;
            thumb._loadedThumbUrl = '';
            thumb.removeAttribute('src');
            thumb.style.display = 'none';
            if (placeholder) placeholder.style.display = 'flex';
        };
        if (candidates.length === 0) {
            thumb._thumbReqToken = (thumb._thumbReqToken || 0) + 1;
            showPlaceholder();
            return;
        }
        if (
            thumb._loadedThumbUrl === candidates[0] &&
            thumb.getAttribute('src') === candidates[0] &&
            (typeof thumb.naturalWidth !== 'number' || (thumb.complete && thumb.naturalWidth > 0))
        ) {
            thumb.style.display = 'block';
            if (placeholder) placeholder.style.display = 'none';
            return;
        }
        const reqToken = (thumb._thumbReqToken || 0) + 1;
        thumb._thumbReqToken = reqToken;
        let idx = 0;
        const tryNext = () => {
            if (thumb._thumbReqToken !== reqToken) return;
            if (idx >= candidates.length) {
                showPlaceholder();
                return;
            }
            const url = candidates[idx++];
            thumb.style.display = 'none';
            if (placeholder) placeholder.style.display = 'flex';
            thumb.onload = () => {
                if (thumb._thumbReqToken !== reqToken) return;
                if (typeof thumb.naturalWidth === 'number' && thumb.naturalWidth === 0) {
                    tryNext();
                    return;
                }
                thumb._loadedThumbUrl = url;
                thumb.style.display = 'block';
                if (placeholder) placeholder.style.display = 'none';
            };
            thumb.onerror = () => {
                if (thumb._thumbReqToken !== reqToken) return;
                tryNext();
            };
            thumb.setAttribute('src', url);
            thumb.src = url;
            if (thumb.complete && typeof thumb.naturalWidth === 'number' && thumb.naturalWidth > 0) {
                thumb.onload();
            }
        };
        tryNext();
    }

    function updateNextEpPreview() {
        if (!episodesData || episodesData.length === 0) return false;
        const activeIdx = episodesData.findIndex(e => e.isActive);
        const nextEp = (activeIdx !== -1 && activeIdx < episodesData.length - 1) ? episodesData[activeIdx + 1] : null;
        if (!nextEp || !nextEpCard) return false;

        const thumb = document.getElementById('nextEpPreviewThumb');
        const placeholder = document.getElementById('nextEpPreviewPlaceholder');
        const title = document.getElementById('nextEpPreviewTitle');
        const metaEl = document.getElementById('nextEpPreviewMeta');
        const desc = document.getElementById('nextEpPreviewDesc');

        const epNum = nextEp.episode || (activeIdx + 2);
        const epTitle = nextEp.title ? nextEp.title : `Episode ${epNum}`;
        if (title) title.innerText = epTitle;

        let dateStr = '';
        const dateMatch = (nextEp.description || '').match(/\|\|DATE:(.*?)\|\|/i);
        if (dateMatch) {
            dateStr = dateMatch[1].trim();
        } else if (nextEp.date) {
            dateStr = nextEp.date;
        }

        const metaParts = [];
        const sNum = (nextEp.season !== undefined && nextEp.season !== null) ? nextEp.season : 1;
        metaParts.push(`${formatSeasonShort(sNum)} E${epNum}`);
        if (dateStr) metaParts.push(dateStr);
        if (nextEp.runTime) metaParts.push(`${nextEp.runTime}m`);
        if (metaEl) metaEl.innerText = metaParts.join(' • ');

        const cleanDesc = (nextEp.description || '').replace(/\|\|DATE:.*?\|\|/gi, '').trim();
        if (desc) desc.innerText = cleanDesc || 'No episode description available.';

        const fallbackBackdrop = (window.lastMeta && window.lastMeta.backdropUrl) || '';
        applyEpisodeThumbWithFallback(thumb, placeholder, nextEp.posterUrl, fallbackBackdrop);
        return true;
    }

    if (nextEpWrapper && nextEpCard) {
        nextEpWrapper.addEventListener('mouseenter', () => {
            if (nextEpBtn.classList.contains('hidden')) return;
            clearTimeout(nextEpPreviewTimer);
            if (updateNextEpPreview()) {
                nextEpCard.classList.add('visible');
            }
        });

        nextEpWrapper.addEventListener('mouseleave', () => {
            clearTimeout(nextEpPreviewTimer);
            nextEpPreviewTimer = setTimeout(() => {
                nextEpCard.classList.remove('visible');
            }, 150);
        });

        nextEpCard.addEventListener('click', (e) => {
            e.stopPropagation();
            nextEpCard.classList.remove('visible');
            triggerNextEpisode();
        });
    }

    episodesBtn.addEventListener('click', e => { e.stopPropagation(); togglePanel('episodesPanel'); });
    chaptersBtn?.addEventListener('click', e => { e.stopPropagation(); togglePanel('chaptersPanel'); });
    document.getElementById('serversBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('serversPanel'); });
    document.getElementById('subtitlesBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('subsPanel'); });
    document.getElementById('settingsBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('settingsPanel'); });
    document.getElementById('qualityBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('qualityPanel'); });
    document.getElementById('audioBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('audioPanel'); });
    document.getElementById('speedBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('speedPanel'); });
    document.getElementById('aspectBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('aspectPanel'); });

    // Sleep Timer Logic
    const applySleepTimer = (val) => {
        send('setSleepTimer', String(val));
        syncSleepTimerUI(val);
    };

    const syncSleepTimerUI = (mode) => {
        const clean = String(mode || 'off').toLowerCase().trim();
        const badge = document.getElementById('sleepTimerStatusBadge');

        let displayVal = 'Off';
        if (clean === 'end_of_episode' || clean === 'end') {
            displayVal = 'End of episode';
        } else if (clean !== 'off' && clean !== '0') {
            const mins = parseInt(clean, 10);
            displayVal = !isNaN(mins) ? `${mins}m` : clean;
        }

        if (badge) badge.innerText = displayVal;

        document.querySelectorAll('#sleepTimerSettingsChips .chip').forEach(chip => {
            chip.classList.toggle('active', chip.dataset.timer === clean);
        });
    };
    window.syncSleepTimerUI = syncSleepTimerUI;

    document.querySelectorAll('#sleepTimerSettingsChips .chip').forEach(chip => {
        chip.addEventListener('click', e => {
            e.stopPropagation();
            applySleepTimer(chip.dataset.timer);
        });
    });

    // Inactivity Prompt Modal Actions
    const showInactivityPrompt = () => {
        const overlay = document.getElementById('inactivityOverlay');
        if (overlay) overlay.style.display = 'flex';
        showControls();
    };
    window.showInactivityPrompt = showInactivityPrompt;

    const hideInactivityPrompt = () => {
        const overlay = document.getElementById('inactivityOverlay');
        if (overlay) overlay.style.display = 'none';
    };
    window.hideInactivityPrompt = hideInactivityPrompt;

    document.getElementById('inactivityContinueBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        hideInactivityPrompt();
        send('continueFromInactivity');
    });

    document.getElementById('inactivityExitBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        hideInactivityPrompt();
        triggerExit();
    });

    // Capsule Buttons (Quality & Server, Audio & Subtitles)
    document.getElementById('qualityServerBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        togglePanel('qualityServerPopover');
    });
    document.getElementById('audioSubsBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        togglePanel('audioSubsPopover');
    });

    // Popover inline controls: Speed chips, Gear, Upload sub, Sub search, Customize
    document.querySelectorAll('#speedChipsRow .cs-speed-chip').forEach(chip => {
        chip.addEventListener('click', (e) => {
            e.stopPropagation();
            const sp = parseFloat(chip.dataset.speed);
            if (!isNaN(sp)) {
                send('setSpeed', sp);
                if (typeof syncSpeedBadge === 'function') syncSpeedBadge(sp);
            }
        });
    });
    document.getElementById('popoverGearBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        closeAllPanels();
        togglePanel('settingsPanel');
    });
    document.getElementById('uploadSubBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        closeAllPanels();
        send('openLocalSubtitlePicker', '');
    });
    document.getElementById('popoverSearchSubsBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        switchToSubSearchView(false);
    });
    document.getElementById('subSearchBackBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        switchToSubTracksView();
    });
    document.getElementById('popoverCustomizeSubsBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        togglePanel('subsPanel', 'audioSubsPopover');
        const styleTabBtn = document.querySelector('.settings-tab-btn[data-tab-target="sub-style"]');
        if (styleTabBtn) styleTabBtn.click();
    });
    document.getElementById('popoverAudioSettingsBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        togglePanel('settingsPanel', 'audioSubsPopover');
        const audioTabBtn = document.querySelector('.settings-tab-btn[data-tab-target="set-audio"]');
        if (audioTabBtn) audioTabBtn.click();
    });
    document.getElementById('subsBackBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        togglePanel(_returnToPanelId || 'audioSubsPopover');
    });
    document.getElementById('settingsBackBtn')?.addEventListener('click', (e) => {
        e.stopPropagation();
        togglePanel(_returnToPanelId || 'audioSubsPopover');
    });
    document.getElementById('playerModalBackdrop')?.addEventListener('click', (e) => {
        e.stopPropagation();
        closeAllPanels();
    });
    const triggerPrevEpisode = () => {
        if (episodesData && episodesData.length > 0) {
            const activeIdx = episodesData.findIndex(e => e.isActive);
            if (activeIdx > 0) {
                const prevEp = episodesData[activeIdx - 1];
                if (prevEp && prevEp.id) {
                    forceShowLoading();
                    send('loadEpisode', prevEp.id);
                }
            }
        }
    };

    // ── Dedicated Audio Station Listeners ─────────────────────────────
    document.getElementById('audioBackBtn')?.addEventListener('click', e => { e.stopPropagation(); triggerExit(); });
    document.getElementById('audioModeBtn')?.addEventListener('click', e => { e.stopPropagation(); send('toggleAudioMode'); });
    document.getElementById('audioReturnToVideoBtn')?.addEventListener('click', e => { e.stopPropagation(); send('toggleAudioMode', false); });
    document.getElementById('audioChaptersBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('chaptersPanel'); });
    document.getElementById('audioEpisodesBtn')?.addEventListener('click', e => { e.stopPropagation(); togglePanel('episodesPanel'); });

    document.getElementById('audioStation')?.addEventListener('click', (e) => {
        if (isMenuOpen && !e.target.closest('.audio-station-dock, .audio-station-top-bar, .panel')) {
            closeAllPanels();
        }
    });

    // Tabs
    const audioTabCover = document.getElementById('audioTabCover');
    const audioTabLyrics = document.getElementById('audioTabLyrics');
    const audioCoverView = document.getElementById('audioCoverView');
    const audioLyricsView = document.getElementById('audioLyricsView');

    audioTabCover?.addEventListener('click', e => {
        e.stopPropagation();
        audioTabCover.classList.add('active');
        audioTabLyrics?.classList.remove('active');
        if (audioCoverView) audioCoverView.style.display = 'flex';
        if (audioLyricsView) audioLyricsView.style.display = 'none';
    });

    audioTabLyrics?.addEventListener('click', e => {
        e.stopPropagation();
        audioTabLyrics.classList.add('active');
        audioTabCover?.classList.remove('active');
        if (audioLyricsView) audioLyricsView.style.display = 'flex';
        if (audioCoverView) audioCoverView.style.display = 'none';
        const activeLine = document.querySelector('.lyric-line.active');
        if (activeLine) activeLine.scrollIntoView({ behavior: 'smooth', block: 'center' });
    });

    // Dedicated Shuffle & Repeat Listeners
    let audioShuffleActive = false;
    const audioShuffleBtn = document.getElementById('audioShuffleBtn');
    audioShuffleBtn?.addEventListener('click', e => {
        e.stopPropagation();
        audioShuffleActive = !audioShuffleActive;
        audioShuffleBtn.classList.toggle('active', audioShuffleActive);
        audioShuffleBtn.title = audioShuffleActive ? 'Shuffle (On)' : 'Shuffle (Off)';
        showHudToast(audioShuffleActive ? 'Shuffle: Enabled' : 'Shuffle: Disabled');
    });

    const audioRepeatBtn = document.getElementById('audioRepeatBtn');
    const audioRepeatBadge = document.getElementById('audioRepeatBadge');
    const updateAudioRepeatUI = () => {
        if (!audioRepeatBtn) return;
        audioRepeatBtn.classList.toggle('active', isLooping);
        if (audioRepeatBadge) audioRepeatBadge.style.display = isLooping ? 'inline-block' : 'none';
        audioRepeatBtn.title = isLooping ? 'Repeat Track (On)' : 'Repeat (Off)';
    };
    window.updateAudioRepeatUI = updateAudioRepeatUI;

    audioRepeatBtn?.addEventListener('click', e => {
        e.stopPropagation();
        isLooping = !isLooping;
        send('toggleLoop', isLooping);
        showHudToast(isLooping ? 'Repeat: Track' : 'Repeat: Off');
        updateAudioRepeatUI();
        const loopBadge = document.getElementById('ctxLoopBadge');
        if (loopBadge) {
            loopBadge.innerText = isLooping ? 'On' : 'Off';
            loopBadge.style.color = isLooping ? 'var(--accent-color)' : 'rgba(255, 255, 255, 0.6)';
        }
    });

    // Dedicated Play/Pause
    document.getElementById('audioStationPlayPauseBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        send('togglePlay');
    });

    // Dedicated Prev / Next
    document.getElementById('audioStationPrevTrackBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        triggerPrevEpisode();
    });
    document.getElementById('audioStationNextTrackBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        triggerNextEpisode();
    });

    // Dedicated Seeks
    document.getElementById('audioStationSeekBackBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        const seekMs = window.seekDurationMs || 10000;
        doRelativeSeek(-seekMs);
    });
    document.getElementById('audioStationSeekFwdBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        const seekMs = window.seekDurationMs || 10000;
        doRelativeSeek(seekMs);
    });

    // ── Acoustic Waveform Scrubber & Visualizer Engine ───────────────
    let isAudioScrubbing = false;
    let waveformBars = [];
    let lastWaveformSeed = '';
    let waveformAnimFrame = null;
    let lastRenderedWaveformPct = 0;

    const generateWaveformSeed = (seed) => {
        const barCount = 76;
        const bars = [];
        let hash = 0;
        for (let i = 0; i < seed.length; i++) {
            hash = (hash << 5) - hash + seed.charCodeAt(i);
            hash |= 0;
        }
        const rng = () => {
            hash = (hash * 9301 + 49297) % 233280;
            return hash / 233280;
        };
        for (let i = 0; i < barCount; i++) {
            const envelope = Math.sin((i / (barCount - 1)) * Math.PI);
            const noise = 0.35 + 0.65 * rng();
            const val = Math.max(0.18, Math.min(1.0, envelope * 0.4 + noise * 0.6));
            bars.push(val);
        }
        return bars;
    };

    const initWaveformProfile = () => {
        const meta = window.lastMeta || {};
        const title = meta.title || meta.name || '';
        if (title !== lastWaveformSeed || waveformBars.length === 0) {
            lastWaveformSeed = title;
            waveformBars = generateWaveformSeed(title || 'stream');
        }
    };

    const renderAudioWaveform = (playedRatio = 0) => {
        const canvas = document.getElementById('audioWaveformCanvas');
        if (!canvas) return;
        const ctx = canvas.getContext('2d');
        if (!ctx) return;

        const dpr = window.devicePixelRatio || 1;
        const rect = canvas.getBoundingClientRect();
        const displayWidth = rect.width;
        const displayHeight = rect.height || 24;

        if (displayWidth <= 0) return;

        const targetW = Math.floor(displayWidth * dpr);
        const targetH = Math.floor(displayHeight * dpr);
        if (canvas.width !== targetW || canvas.height !== targetH) {
            canvas.width = targetW;
            canvas.height = targetH;
        }

        ctx.save();
        ctx.scale(dpr, dpr);
        ctx.clearRect(0, 0, displayWidth, displayHeight);

        initWaveformProfile();
        lastRenderedWaveformPct = playedRatio;

        const totalBars = waveformBars.length;
        const totalGap = (totalBars - 1) * 2;
        const barWidth = Math.max(1.8, (displayWidth - totalGap) / totalBars);
        const centerY = displayHeight / 2;
        const now = performance.now() * 0.003;

        for (let i = 0; i < totalBars; i++) {
            const x = i * (barWidth + 2);
            const baseVal = waveformBars[i];

            let dynamicMod = 0;
            if (globalIsPlaying) {
                dynamicMod = Math.sin(now + i * 0.28) * 0.12 + Math.cos(now * 0.7 + i * 0.15) * 0.08;
            }
            const barHeightPct = Math.max(0.18, Math.min(1.0, baseVal + dynamicMod));
            const barH = Math.max(3, barHeightPct * (displayHeight - 4));
            const y = centerY - barH / 2;

            const isPlayed = (x + barWidth / 2) / displayWidth <= playedRatio;
            ctx.fillStyle = isPlayed ? '#ffffff' : 'rgba(255, 255, 255, 0.22)';

            const radius = barWidth / 2;
            ctx.beginPath();
            if (typeof ctx.roundRect === 'function') {
                ctx.roundRect(x, y, barWidth, barH, radius);
            } else {
                ctx.rect(x, y, barWidth, barH);
            }
            ctx.fill();
        }

        ctx.restore();
    };
    window.renderAudioWaveform = renderAudioWaveform;

    function syncWaveformAnimation() {
        if (waveformAnimFrame !== null || !globalIsPlaying || !document.body.classList.contains('audio-mode-active')) return;
        waveformAnimFrame = requestAnimationFrame(() => {
            waveformAnimFrame = null;
            if (!globalIsPlaying || !document.body.classList.contains('audio-mode-active')) return;
            renderAudioWaveform(lastRenderedWaveformPct);
            syncWaveformAnimation();
        });
    }

    window.addEventListener('resize', () => {
        if (document.body.classList.contains('audio-mode-active')) {
            renderAudioWaveform(lastRenderedWaveformPct);
        }
    });

    // Dedicated Audio Waveform Scrubber Interaction
    const audioScrubBar = document.getElementById('audioScrubBar');
    const audioScrubProgress = document.getElementById('audioScrubProgress');
    const audioCurrentTime = document.getElementById('audioCurrentTime');

    const updateAudioScrubPosition = (clientX) => {
        if (durationMs <= 0 || !audioScrubBar) return 0;
        const rect = audioScrubBar.getBoundingClientRect();
        const clickX = Math.max(0, Math.min(rect.width, clientX - rect.left));
        const pct = clickX / rect.width;
        if (audioScrubProgress) {
            audioScrubProgress.style.width = `${pct * 100}%`;
        }
        if (audioCurrentTime) {
            audioCurrentTime.innerText = fmt(Math.round(pct * durationMs));
        }
        renderAudioWaveform(pct);
        return pct;
    };

    if (audioScrubBar) {
        audioScrubBar.addEventListener('pointerdown', e => {
            if (durationMs <= 0) return;
            e.stopPropagation();
            isAudioScrubbing = true;
            audioScrubBar.classList.add('scrubbing');
            try { audioScrubBar.setPointerCapture(e.pointerId); } catch (_) {}
            updateAudioScrubPosition(e.clientX);
        });

        audioScrubBar.addEventListener('pointermove', e => {
            if (!isAudioScrubbing) return;
            e.stopPropagation();
            updateAudioScrubPosition(e.clientX);
        });

        const finishAudioScrub = (e) => {
            if (!isAudioScrubbing) return;
            isAudioScrubbing = false;
            audioScrubBar.classList.remove('scrubbing');
            try { audioScrubBar.releasePointerCapture(e.pointerId); } catch (_) {}
            if (durationMs <= 0) return;
            const pct = updateAudioScrubPosition(e.clientX);
            const targetMs = Math.round(pct * durationMs);
            currentPosMs = targetMs;
            send('seekTo', targetMs);
        };

        audioScrubBar.addEventListener('pointerup', finishAudioScrub);
        audioScrubBar.addEventListener('pointercancel', finishAudioScrub);
    }

    // Dedicated Audio Volume & Mute
    document.getElementById('audioMuteBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        const nextMuted = !isMuted;
        applyMuteVisuals(nextMuted);
        send('toggleMute');
    });

    document.getElementById('audioVolumeSlider')?.addEventListener('input', e => {
        e.stopPropagation();
        const v = Math.max(0, Math.min(100, parseInt(e.target.value, 10) || 0));
        currentVolume = v;
        if (isMuted && v > 0) {
            isMuted = false;
            send('toggleMute');
        }
        updateMuteIcon();
        updateVolumeTrack(v);
        send('setVolume', v);
    });

    // Settings Controls - Playback Speed
    const applySpeed = (val) => {
        const clamped = Math.max(0.25, Math.min(4.0, Math.round(val * 100) / 100));
        currentSpeed = clamped;
        window.currentSpeed = clamped;
        syncSpeedBadge(clamped);
        send('setSpeed', clamped);
    };
    window.applySpeed = applySpeed;

    const syncSpeedBadge = (val) => {
        const clamped = Math.max(0.25, Math.min(4.0, Math.round(val * 100) / 100));
        const heroValStr = clamped.toFixed(2) + "x";
        const valStr = Number.isInteger(clamped) ? clamped.toFixed(0) : clamped.toString();
        const isNormal = Math.abs(clamped - 1.0) < 0.01;

        // 1. Hero text readout in the speed popover
        const speedHero = document.getElementById('speedHeroDisplay');
        if (speedHero) speedHero.innerText = heroValStr;

        // 2. Control bar button and badge
        const speedBtn = document.getElementById('speedBtn');
        const speedBadge = document.getElementById('speedBadge');
        if (speedBtn && speedBadge) {
            if (isNormal) {
                speedBadge.style.display = 'none';
                speedBtn.classList.remove('speed-custom');
                speedBtn.title = 'Playback Speed (Hotkey: [ / ])';
            } else {
                speedBadge.innerText = valStr + "×";
                speedBadge.style.display = 'inline-flex';
                speedBtn.classList.add('speed-custom');
                speedBtn.title = `Playback Speed (${valStr}×)`;
            }
        }

        const speedSliderVal = document.getElementById('speedSliderVal');
        if (speedSliderVal) speedSliderVal.innerText = valStr + "×";

        // 3. Preset pills active states (compact pills, popover footer, quality modal)
        document.querySelectorAll('#speedChipsRow .speed-compact-pill, #speedChipsRow .chip, #speedChipsRow .cs-speed-chip, #speedChips .chip').forEach(el => {
            const sp = parseFloat(el.dataset.speed);
            if (!isNaN(sp) && Math.abs(clamped - sp) < 0.01) {
                el.classList.add('active');
            } else {
                el.classList.remove('active');
            }
        });

        // 4. Slider sync with track gradient fill
        const speedSlider = document.getElementById('speedSlider');
        if (speedSlider) {
            speedSlider.value = clamped;
            const min = parseFloat(speedSlider.min) || 0.25;
            const max = parseFloat(speedSlider.max) || 4.0;
            const pct = Math.max(0, Math.min(100, ((clamped - min) / (max - min)) * 100));
            speedSlider.style.setProperty('--slider-pct', `${pct}%`);
        }
    };
    window.syncSpeedBadge = syncSpeedBadge;

    document.getElementById('speedSlider')?.addEventListener('input', e => {
        e.stopPropagation();
        applySpeed(parseFloat(e.target.value));
    });
    document.querySelectorAll('#speedChipsRow .speed-compact-pill, #speedChipsRow .chip, #speedChipsRow .cs-speed-chip').forEach(chip => {
        chip.addEventListener('click', e => {
            e.stopPropagation();
            const sp = parseFloat(chip.dataset.speed);
            if (!isNaN(sp)) applySpeed(sp);
        });
    });
    document.getElementById('speedDecBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        applySpeed(currentSpeed - 0.05);
    });
    document.getElementById('speedIncBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        applySpeed(currentSpeed + 0.05);
    });
    document.getElementById('speedHeroDisplay')?.addEventListener('click', e => {
        e.stopPropagation();
        applySpeed(1.0);
    });
    document.getElementById('btnResetSpeed')?.addEventListener('click', e => {
        e.stopPropagation();
        applySpeed(1.0);
    });
    // Sync
    const updateSyncUI = () => {
        const subValEl = document.getElementById('valSubDelay');
        if (subValEl) {
            subValEl.innerText = `${subDelaySec > 0 ? '+' : ''}${Math.round(subDelaySec * 1000)}ms`;
        }
        const audioValEl = document.getElementById('valAudioDelay') || document.getElementById('audioDelayVal');
        if (audioValEl) {
            audioValEl.innerText = `${audioDelaySec > 0 ? '+' : ''}${audioDelaySec.toFixed(2)}s`;
        }
        const audioSlider = document.getElementById('audioDelaySlider');
        if (audioSlider) {
            audioSlider.value = String(audioDelaySec);
        }
    };
    const adjustSubDelaySec = (nextSec) => {
        subDelaySec = Math.round(nextSec * 10) / 10;
        if (Math.abs(subDelaySec) < 0.01) subDelaySec = 0;
        send('setMpvProperty', `sub-delay:${subDelaySec.toFixed(1)}`);
        updateSyncUI();
    };
    document.getElementById('btnSubDelayInc')?.addEventListener('click', e => { e.stopPropagation(); adjustSubDelaySec(subDelaySec + 0.1); });
    document.getElementById('btnSubDelayDec')?.addEventListener('click', e => { e.stopPropagation(); adjustSubDelaySec(subDelaySec - 0.1); });
    document.getElementById('btnSubDelayCoarseInc')?.addEventListener('click', e => { e.stopPropagation(); adjustSubDelaySec(subDelaySec + 0.5); });
    document.getElementById('btnSubDelayCoarseDec')?.addEventListener('click', e => { e.stopPropagation(); adjustSubDelaySec(subDelaySec - 0.5); });
    document.getElementById('btnSubDelayReset')?.addEventListener('click', e => { e.stopPropagation(); adjustSubDelaySec(0); });
    // Subtitle styling live preview
    window.updateSubtitlePreview = () => {
        const textEl = document.getElementById('subLivePreviewText');
        const wrapEl = document.getElementById('subLivePreviewWrapper');
        if (!textEl || !wrapEl) return;

        // Font family
        const fontInput = document.getElementById('subFontInput');
        const fontVal = fontInput ? (fontInput.value || 'Inter') : 'Inter';
        textEl.style.fontFamily = `"${fontVal}", sans-serif`;

        // Font size (scaled for preview card)
        const sizeSlider = document.getElementById('subSizeSlider');
        const sizeVal = sizeSlider ? (parseFloat(sizeSlider.value) || 45) : 45;
        textEl.style.fontSize = `${Math.round(sizeVal * 0.42)}px`;

        // Text color
        const activeColorDot = document.querySelector('#subTextColorPalette .desktop-color-dot.active');
        const textColor = activeColorDot ? (activeColorDot.dataset.color || '#FFFFFF') : '#FFFFFF';
        textEl.style.color = textColor;

        // Font styling (bold & italic)
        const isBold = document.getElementById('btnSubBold')?.classList.contains('active');
        const isItalic = document.getElementById('btnSubItalic')?.classList.contains('active');
        textEl.style.fontWeight = isBold ? 'bold' : 'normal';
        textEl.style.fontStyle = isItalic ? 'italic' : 'normal';

        // Uppercase
        const isUpper = document.getElementById('btnToggleSubUppercase')?.classList.contains('active');
        textEl.style.textTransform = isUpper ? 'uppercase' : 'none';

        // Background
        const bgSelect = document.getElementById('subBgInput');
        const bgVal = bgSelect ? bgSelect.value : '#00000000';
        wrapEl.style.backgroundColor = bgVal;

        // Border & Shadow
        const activeBorderDot = document.querySelector('#subBorderColorPalette .border-dot.active');
        const borderColor = activeBorderDot ? (activeBorderDot.dataset.color || '#000000') : '#000000';
        const borderSizeSlider = document.getElementById('subBorderSizeSlider');
        const borderSize = borderSizeSlider ? (parseFloat(borderSizeSlider.value) || 0) : 0;

        const activeShadowDot = document.querySelector('#subShadowColorPalette .shadow-dot.active');
        const shadowColor = activeShadowDot ? (activeShadowDot.dataset.color || '#000000') : '#000000';
        const shadowOffsetSlider = document.getElementById('subShadowOffsetSlider');
        const shadowOffset = shadowOffsetSlider ? (parseFloat(shadowOffsetSlider.value) || 0) : 0;
        const shadowBlurSlider = document.getElementById('subBlurSlider');
        const shadowBlur = shadowBlurSlider ? (parseFloat(shadowBlurSlider.value) || 0) : 0;

        const shadows = [];
        if (borderSize > 0 && borderColor && borderColor !== '#00000000') {
            const b = Math.max(1, Math.round(borderSize * 0.6));
            shadows.push(`-${b}px -${b}px 0 ${borderColor}`, `${b}px -${b}px 0 ${borderColor}`, `-${b}px ${b}px 0 ${borderColor}`, `${b}px ${b}px 0 ${borderColor}`);
        }
        if (shadowOffset > 0 && shadowColor && shadowColor !== '#00000000') {
            const off = Math.max(1, Math.round(shadowOffset * 0.8));
            const blur = Math.round(shadowBlur * 0.8);
            shadows.push(`${off}px ${off}px ${blur}px ${shadowColor}`);
        }
        textEl.style.textShadow = shadows.join(', ');
    };


    // Color Palettes
    const bindPalette = (containerId, onSelect) => {
        const container = document.getElementById(containerId);
        if (!container) return;
        const dots = container.querySelectorAll('.desktop-color-dot');
        dots.forEach(d => {
            d.addEventListener('click', e => {
                e.stopPropagation();
                dots.forEach(x => x.classList.remove('active'));
                d.classList.add('active');
                onSelect(d.dataset.color);
                window.updateSubtitlePreview();
            });
        });
    };

    bindPalette('subTextColorPalette', color => send('setMpvProperty', `sub-color:${color}`));
    bindPalette('subBorderColorPalette', color => send('setSubtitleBorderColor', color));
    bindPalette('subShadowColorPalette', color => send('setSubtitleShadowColor', color));

    // Subtitle Sliders
    const subSizeSlider = document.getElementById('subSizeSlider');
    const subSizeVal = document.getElementById('subSizeVal');
    if (subSizeSlider && subSizeVal) {
        subSizeSlider.addEventListener('input', e => {
            e.stopPropagation();
            subSizeVal.innerText = `${e.target.value}px`;
            send('setMpvProperty', `sub-font-size:${e.target.value}`);
            window.updateSubtitlePreview();
        });
    }

    const subBorderSizeSlider = document.getElementById('subBorderSizeSlider');
    const subBorderSizeVal = document.getElementById('subBorderSizeVal');
    if (subBorderSizeSlider && subBorderSizeVal) {
        subBorderSizeSlider.addEventListener('input', e => {
            e.stopPropagation();
            subBorderSizeVal.innerText = `${e.target.value}px`;
            send('setSubtitleBorderSize', e.target.value);
            window.updateSubtitlePreview();
        });
    }

    const subShadowOffsetSlider = document.getElementById('subShadowOffsetSlider');
    const subShadowOffsetVal = document.getElementById('subShadowOffsetVal');
    if (subShadowOffsetSlider && subShadowOffsetVal) {
        subShadowOffsetSlider.addEventListener('input', e => {
            e.stopPropagation();
            subShadowOffsetVal.innerText = `${e.target.value}px`;
            send('setSubtitleShadowOffset', e.target.value);
            window.updateSubtitlePreview();
        });
    }

    const subBlurSlider = document.getElementById('subBlurSlider');
    const subBlurVal = document.getElementById('subBlurVal');
    if (subBlurSlider && subBlurVal) {
        subBlurSlider.addEventListener('input', e => {
            e.stopPropagation();
            subBlurVal.innerText = `${e.target.value}px`;
            send('setSubtitleBlur', e.target.value);
            window.updateSubtitlePreview();
        });
    }

    const subPosSlider = document.getElementById('subPosSlider');
    const subPosVal = document.getElementById('subPosVal');
    if (subPosSlider && subPosVal) {
        subPosSlider.addEventListener('input', e => {
            e.stopPropagation();
            const val = parseInt(e.target.value, 10) || 100;
            subPosVal.innerText = `${val}%`;
            window.userBaseSubPos = val;
            send('setSubtitlePosition', String(val));
            if (typeof updateSubtitleOffset === 'function') {
                updateSubtitleOffset(!document.body.classList.contains('hidden-controls'));
            }
            window.updateSubtitlePreview();
        });
    }

    // Bold & Italic Pill Buttons
    const btnSubBold = document.getElementById('btnSubBold');
    if (btnSubBold) {
        btnSubBold.addEventListener('click', e => {
            e.stopPropagation();
            const isActive = btnSubBold.classList.toggle('active');
            send('setSubtitleBold', isActive ? 'yes' : 'no');
            window.updateSubtitlePreview();
        });
    }

    const btnSubItalic = document.getElementById('btnSubItalic');
    if (btnSubItalic) {
        btnSubItalic.addEventListener('click', e => {
            e.stopPropagation();
            const isActive = btnSubItalic.classList.toggle('active');
            send('setSubtitleItalic', isActive ? 'yes' : 'no');
            window.updateSubtitlePreview();
        });
    }

    // Mouse-wheel fine-tuning & live reactive progress fill for all desktop sliders
    const updateDesktopSliderFill = (slider) => {
        const min = parseFloat(slider.min) || 0;
        const max = parseFloat(slider.max) || 100;
        const current = parseFloat(slider.value) || 0;
        const pct = Math.max(0, Math.min(100, ((current - min) / (max - min)) * 100));
        slider.style.setProperty('--slider-pct', `${pct}%`);
    };

    document.querySelectorAll('.desktop-slider').forEach(slider => {
        updateDesktopSliderFill(slider);
        slider.addEventListener('input', () => updateDesktopSliderFill(slider));
        slider.addEventListener('wheel', e => {
            e.preventDefault();
            const step = parseFloat(slider.step) || 1;
            const min = parseFloat(slider.min);
            const max = parseFloat(slider.max);
            let current = parseFloat(slider.value);
            if (e.deltaY < 0) {
                current = Math.min(max, current + step);
            } else {
                current = Math.max(min, current - step);
            }
            slider.value = current;
            updateDesktopSliderFill(slider);
            slider.dispatchEvent(new Event('input'));
        });
    });

    // Subtitle Processing & Overrides Toggles
    const btnToggleSubOverride = document.getElementById('btnToggleSubOverride');
    if (btnToggleSubOverride) {
        btnToggleSubOverride.addEventListener('click', e => {
            e.stopPropagation();
            subOverrideVisible = !subOverrideVisible;
            btnToggleSubOverride.classList.toggle('active', subOverrideVisible);
            send('setSubtitleOverrideEnabled', subOverrideVisible);
            window.updateSubtitlePreview();
        });
    }

    const btnToggleSubCaptions = document.getElementById('btnToggleSubCaptions');
    if (btnToggleSubCaptions) {
        btnToggleSubCaptions.addEventListener('click', e => {
            e.stopPropagation();
            subCaptionsFilterOn = !subCaptionsFilterOn;
            btnToggleSubCaptions.classList.toggle('active', subCaptionsFilterOn);
            send('setSubFilterCaptions', subCaptionsFilterOn);
        });
    }

    const btnToggleSubBloat = document.getElementById('btnToggleSubBloat');
    if (btnToggleSubBloat) {
        btnToggleSubBloat.addEventListener('click', e => {
            e.stopPropagation();
            subBloatFilterOn = !subBloatFilterOn;
            btnToggleSubBloat.classList.toggle('active', subBloatFilterOn);
            send('setSubFilterBloat', subBloatFilterOn);
        });
    }

    const btnToggleSubUppercase = document.getElementById('btnToggleSubUppercase');
    if (btnToggleSubUppercase) {
        btnToggleSubUppercase.addEventListener('click', e => {
            e.stopPropagation();
            subUppercaseOn = !subUppercaseOn;
            btnToggleSubUppercase.classList.toggle('active', subUppercaseOn);
            send('setSubUppercase', subUppercaseOn);
            window.updateSubtitlePreview();
        });
    }

    // Reset Subtitles
    const btnResetSubtitles = document.getElementById('btnResetSubtitles');
    if (btnResetSubtitles) {
        btnResetSubtitles.addEventListener('click', e => {
            e.stopPropagation();
            send('resetSubtitleSettings');
            
            if (subSizeSlider && subSizeVal) {
                subSizeSlider.value = 45;
                subSizeVal.innerText = '45px';
                updateDesktopSliderFill(subSizeSlider);
            }
            const subBgInput = document.getElementById('subBgInput');
            if (subBgInput) subBgInput.value = '#00000000';
            if (subBorderSizeSlider && subBorderSizeVal) {
                subBorderSizeSlider.value = 3;
                subBorderSizeVal.innerText = '3px';
                updateDesktopSliderFill(subBorderSizeSlider);
            }
            if (subShadowOffsetSlider && subShadowOffsetVal) {
                subShadowOffsetSlider.value = 0;
                subShadowOffsetVal.innerText = '0px';
                updateDesktopSliderFill(subShadowOffsetSlider);
            }
            if (subBlurSlider && subBlurVal) {
                subBlurSlider.value = 0;
                subBlurVal.innerText = '0px';
                updateDesktopSliderFill(subBlurSlider);
            }
            if (subPosSlider && subPosVal) {
                subPosSlider.value = 100;
                subPosVal.innerText = '100%';
                updateDesktopSliderFill(subPosSlider);
                window.userBaseSubPos = 100;
                send('setSubtitlePosition', '100');
                if (typeof updateSubtitleOffset === 'function') {
                    updateSubtitleOffset(!document.body.classList.contains('hidden-controls'));
                }
            }
            
            document.querySelectorAll('#subTextColorPalette .desktop-color-dot').forEach(d => d.classList.remove('active'));
            document.querySelector('#subTextColorPalette .desktop-color-dot[data-color="#FFFFFF"]')?.classList.add('active');

            document.querySelectorAll('#subBorderColorPalette .desktop-color-dot').forEach(d => d.classList.remove('active'));
            document.querySelector('#subBorderColorPalette .desktop-color-dot[data-color="#000000"]')?.classList.add('active');
            
            document.querySelectorAll('#subShadowColorPalette .desktop-color-dot').forEach(d => d.classList.remove('active'));
            document.querySelector('#subShadowColorPalette .desktop-color-dot[data-color="#000000"]')?.classList.add('active');

            if (btnSubBold) btnSubBold.classList.remove('active');
            if (btnSubItalic) btnSubItalic.classList.remove('active');
            
            const fontInput = document.getElementById('subFontInput');
            if (fontInput) fontInput.value = 'Inter';

            subOverrideVisible = true;
            if (btnToggleSubOverride) btnToggleSubOverride.classList.add('active');

            subCaptionsFilterOn = false;
            if (btnToggleSubCaptions) btnToggleSubCaptions.classList.remove('active');

            subBloatFilterOn = true;
            if (btnToggleSubBloat) btnToggleSubBloat.classList.add('active');

            subUppercaseOn = false;
            if (btnToggleSubUppercase) btnToggleSubUppercase.classList.remove('active');

            window.updateSubtitlePreview();
        });
    }

    // Video Aspect & Zoom Manager
    let currentAspect = 'original';
    let currentZoom = 0;

    const applyAspect = (mode, notify = false) => {
        currentAspect = mode || 'original';
        if (currentAspect === 'original') {
            send('setMpvProperty', 'keepaspect:yes');
            send('setMpvProperty', 'video-aspect-override:no');
            send('setMpvProperty', 'panscan:0.0');
            if (notify) showHudToast('Aspect: Original (Fit)');
        } else if (currentAspect === 'fill') {
            send('setMpvProperty', 'keepaspect:yes');
            send('setMpvProperty', 'video-aspect-override:no');
            send('setMpvProperty', 'panscan:1.0');
            if (notify) showHudToast('Aspect: Fill (Crop)');
        } else if (currentAspect === 'stretch') {
            send('setMpvProperty', 'keepaspect:no');
            send('setMpvProperty', 'video-aspect-override:no');
            send('setMpvProperty', 'panscan:0.0');
            if (notify) showHudToast('Aspect: Stretch to Window');
        } else if (currentAspect === '16:9') {
            send('setMpvProperty', 'keepaspect:yes');
            send('setMpvProperty', 'video-aspect-override:16:9');
            send('setMpvProperty', 'panscan:0.0');
            if (notify) showHudToast('Aspect: 16:9 Widescreen');
        } else if (currentAspect === '4:3') {
            send('setMpvProperty', 'keepaspect:yes');
            send('setMpvProperty', 'video-aspect-override:4:3');
            send('setMpvProperty', 'panscan:0.0');
            if (notify) showHudToast('Aspect: 4:3 Standard');
        }
        syncAspectZoomUI();
    };
    window.applyAspect = applyAspect;

    const applyZoom = (val, notify = false) => {
        const clamped = Math.max(0, Math.min(3.0, Math.round(val * 100) / 100));
        currentZoom = clamped;
        send('setMpvProperty', `video-zoom:${clamped}`);
        if (notify) showHudToast(`Zoom: ${(1 + clamped).toFixed(2)}x`);
        syncAspectZoomUI();
    };
    window.applyZoom = applyZoom;

    const syncAspectZoomUI = () => {
        // 1. Hero text readout in popover
        const hero = document.getElementById('aspectHeroDisplay');
        const aspectLabels = {
            'original': 'Fit (Original)',
            'fill': 'Fill (Crop)',
            'stretch': 'Stretch to Window',
            '16:9': '16:9 Widescreen',
            '4:3': '4:3 Standard'
        };
        if (hero) {
            if (currentZoom > 0) {
                hero.innerText = `${(1 + currentZoom).toFixed(2)}x Zoom`;
            } else {
                hero.innerText = aspectLabels[currentAspect] || 'Fit (Original)';
            }
        }

        // 2. Control bar button and badge
        const aspectBtn = document.getElementById('aspectBtn');
        const aspectBadge = document.getElementById('aspectBadge');
        const isDefault = currentAspect === 'original' && currentZoom === 0;

        if (aspectBtn && aspectBadge) {
            if (isDefault) {
                aspectBadge.style.display = 'none';
                aspectBtn.classList.remove('aspect-custom');
                aspectBtn.title = 'Aspect Ratio & Zoom';
            } else {
                let badgeText = 'Fit';
                if (currentZoom > 0) {
                    badgeText = `${(1 + currentZoom).toFixed(1)}x`;
                } else if (currentAspect === 'fill') {
                    badgeText = 'Fill';
                } else if (currentAspect === 'stretch') {
                    badgeText = 'Stretch';
                } else if (currentAspect === '16:9') {
                    badgeText = '16:9';
                } else if (currentAspect === '4:3') {
                    badgeText = '4:3';
                }
                aspectBadge.innerText = badgeText;
                aspectBadge.style.display = 'inline-flex';
                aspectBtn.classList.add('aspect-custom');
                aspectBtn.title = `Aspect & Zoom (${hero ? hero.innerText : badgeText})`;
            }
        }

        // 3. Aspect pills (in popover and settings modal)
        document.querySelectorAll('#aspectPillsRow .speed-compact-pill, #aspectChips .chip').forEach(el => {
            if (el.dataset.aspect === currentAspect) {
                el.classList.add('active');
            } else {
                el.classList.remove('active');
            }
        });

        // 4. Zoom pills (in popover)
        document.querySelectorAll('#zoomPillsRow .speed-compact-pill').forEach(el => {
            const z = parseFloat(el.dataset.zoom);
            if (!isNaN(z) && Math.abs(currentZoom - z) < 0.05) {
                el.classList.add('active');
            } else {
                el.classList.remove('active');
            }
        });

        // 5. Sliders (popover and settings modal)
        const popSlider = document.getElementById('popoverZoomSlider');
        if (popSlider) {
            popSlider.value = currentZoom;
            const pct = Math.max(0, Math.min(100, (currentZoom / 3.0) * 100));
            popSlider.style.setProperty('--slider-pct', `${pct}%`);
        }
        const settingsSlider = document.getElementById('zoomSlider');
        if (settingsSlider) {
            settingsSlider.value = currentZoom;
        }
        const zoomVal = document.getElementById('zoomVal');
        if (zoomVal) {
            zoomVal.innerText = currentZoom.toString();
        }
    };
    window.syncAspectZoomUI = syncAspectZoomUI;

    // Aspect preset clicks (popover + settings modal)
    document.querySelectorAll('#aspectPillsRow .speed-compact-pill, #aspectChips .chip').forEach(c => {
        c.addEventListener('click', e => {
            e.stopPropagation();
            const aspect = c.dataset.aspect;
            if (aspect) applyAspect(aspect);
        });
    });

    // Zoom preset clicks (popover)
    document.querySelectorAll('#zoomPillsRow .speed-compact-pill').forEach(c => {
        c.addEventListener('click', e => {
            e.stopPropagation();
            const z = parseFloat(c.dataset.zoom);
            if (!isNaN(z)) applyZoom(z);
        });
    });

    // Zoom steppers and sliders
    document.getElementById('zoomDecBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        applyZoom(currentZoom - 0.1);
    });
    document.getElementById('zoomIncBtn')?.addEventListener('click', e => {
        e.stopPropagation();
        applyZoom(currentZoom + 0.1);
    });
    document.getElementById('popoverZoomSlider')?.addEventListener('input', e => {
        e.stopPropagation();
        applyZoom(parseFloat(e.target.value));
    });
    document.getElementById('zoomSlider')?.addEventListener('input', e => {
        e.stopPropagation();
        applyZoom(parseFloat(e.target.value));
    });

    // Resets
    const resetAspectAndZoom = () => {
        applyAspect('original');
        applyZoom(0);
    };
    document.getElementById('aspectHeroDisplay')?.addEventListener('click', e => {
        e.stopPropagation();
        resetAspectAndZoom();
    });
    document.getElementById('btnResetAspectZoom')?.addEventListener('click', e => {
        e.stopPropagation();
        resetAspectAndZoom();
    });

    document.getElementById('btnResetVideo').addEventListener('click', e => {
        e.stopPropagation();
        resetAspectAndZoom();
        
        // Reset Scale
        document.querySelectorAll('#scaleChips .chip').forEach(c => c.classList.remove('active'));
        document.querySelector('#scaleChips .chip[data-scale="spline36"]').classList.add('active');
        send('setMpvProperty', 'scale:spline36');

        // Reset HDR Tone-Mapping
        document.querySelectorAll('#hdrToneChips .chip').forEach(c => c.classList.remove('active'));
        const defTone = document.querySelector('#hdrToneChips .chip[data-tone="spline"]');
        if (defTone) defTone.classList.add('active');
        send('setMpvProperty', 'tone-mapping:spline');

        // Reset Dynamic Peak
        const peakBtn = document.getElementById('btnToggleHdrPeak');
        if (peakBtn) {
            peakBtn.classList.add('active');
            send('setMpvProperty', 'hdr-compute-peak:yes');
        }

        // Reset Deband
        document.querySelectorAll('#debandChips .chip').forEach(c => c.classList.remove('active'));
        const defDeband = document.querySelector('#debandChips .chip[data-deband="off"]');
        if (defDeband) defDeband.classList.add('active');
        send('setDebandQuality', 'off');

        // Reset Dither
        document.querySelectorAll('#ditherChips .chip').forEach(c => c.classList.remove('active'));
        const defDither = document.querySelector('#ditherChips .chip[data-dither="fruit"]');
        if (defDither) defDither.classList.add('active');
        send('setMpvProperty', 'dither:fruit');

        // Reset Ambient Mode
        ambientModeEnabled = false;
        syncAmbientModeUI();
        send('toggleAmbientMode', 'false');
        document.querySelectorAll('#ambientBlurChips .chip').forEach(c => c.classList.remove('active'));
        const defAmbientBlur = document.querySelector('#ambientBlurChips .chip[data-blur="20"]');
        if (defAmbientBlur) defAmbientBlur.classList.add('active');
        send('setAmbientBlurRadius', '20');

        // Reset Crop Black Bars
        syncCropChipsUI('off');
        send('setLetterboxCrop', 'off');
    });

    // Scale filter
    document.querySelectorAll('#scaleChips .chip').forEach(c => {
        c.addEventListener('click', e => {
            e.stopPropagation();
            document.querySelectorAll('#scaleChips .chip').forEach(x => x.classList.remove('active'));
            c.classList.add('active');
            send('setMpvProperty', `scale:${c.dataset.scale}`);
        });
    });

    // HDR Tone-mapping chips
    document.querySelectorAll('#hdrToneChips .chip').forEach(c => {
        c.addEventListener('click', e => {
            e.stopPropagation();
            document.querySelectorAll('#hdrToneChips .chip').forEach(x => x.classList.remove('active'));
            c.classList.add('active');
            send('setMpvProperty', `tone-mapping:${c.dataset.tone}`);
        });
    });

    // HDR Dynamic Peak switch
    const btnToggleHdrPeak = document.getElementById('btnToggleHdrPeak');
    if (btnToggleHdrPeak) {
        btnToggleHdrPeak.addEventListener('click', e => {
            e.stopPropagation();
            const isActive = btnToggleHdrPeak.classList.toggle('active');
            send('setMpvProperty', `hdr-compute-peak:${isActive ? 'yes' : 'no'}`);
        });
    }

    // Deband quality chips
    document.querySelectorAll('#debandChips .chip').forEach(c => {
        c.addEventListener('click', e => {
            e.stopPropagation();
            document.querySelectorAll('#debandChips .chip').forEach(x => x.classList.remove('active'));
            c.classList.add('active');
            send('setDebandQuality', c.dataset.deband);
        });
    });

    // Dither chips
    document.querySelectorAll('#ditherChips .chip').forEach(c => {
        c.addEventListener('click', e => {
            e.stopPropagation();
            document.querySelectorAll('#ditherChips .chip').forEach(x => x.classList.remove('active'));
            c.classList.add('active');
            send('setMpvProperty', `dither:${c.dataset.dither}`);
        });
    });

    // Player UI Theme Controller
    function applyThemeDomLayout(themeId) {
        const leftGroup = document.querySelector('.controls-row > .ctrl-group');
        const centerGroup = document.getElementById('bottomCenterGroup');
        const rightGroup = document.querySelector('.ctrl-group.right');
        const playBtn = document.getElementById('playPauseBtn');
        const skipBackBtn = document.getElementById('skipBackwardBtn');
        const skipFwdBtn = document.getElementById('skipForwardBtn');
        const episodesBtn = document.getElementById('episodesBtn');

        if (!leftGroup || !centerGroup || !playBtn || !skipBackBtn || !skipFwdBtn) return;

        if (themeId === 'horizon_cinema') {
            // Center group contains purely the playback cockpit
            centerGroup.appendChild(skipBackBtn);
            centerGroup.appendChild(playBtn);
            centerGroup.appendChild(skipFwdBtn);
        } else {
            const volGroup = leftGroup.querySelector('.vol-group');
            if (volGroup) {
                leftGroup.insertBefore(playBtn, volGroup);
                leftGroup.insertBefore(skipBackBtn, volGroup);
                leftGroup.insertBefore(skipFwdBtn, volGroup);
            } else {
                leftGroup.prepend(skipFwdBtn);
                leftGroup.prepend(skipBackBtn);
                leftGroup.prepend(playBtn);
            }
        }

        // Keep episodes button anchored on the right before utility icons across all themes
        if (episodesBtn && rightGroup) {
            const anchor = document.getElementById('episodesUtilityDivider') || document.getElementById('bottomUtilityGroup');
            if (anchor && anchor.parentElement === rightGroup) {
                if (episodesBtn.nextElementSibling !== anchor) {
                    rightGroup.insertBefore(episodesBtn, anchor);
                }
            } else if (episodesBtn.parentElement !== rightGroup) {
                rightGroup.prepend(episodesBtn);
            }
        }
    }

    function selectPlayerTheme(themeId) {
        if (!themeId) return;
        applyThemeDomLayout(themeId);
        document.body.dataset.playerTheme = themeId;

        document.querySelectorAll('#playerThemeChips .chip').forEach(c => {
            c.classList.toggle('active', c.dataset.theme === themeId);
        });

        document.querySelectorAll('#ctxSubmenuTheme .ctx-sub-item').forEach(item => {
            const isMatch = item.dataset.themeVal === themeId;
            item.classList.toggle('selected', isMatch);
            item.classList.toggle('active', isMatch);
            const check = item.querySelector('.ctx-sub-check');
            if (check) check.innerHTML = isMatch ? SVGS.check : '';
        });

        send('setPlayerTheme', themeId);
    }
    window.selectPlayerTheme = selectPlayerTheme;

    document.querySelectorAll('#playerThemeChips .chip').forEach(chip => {
        chip.addEventListener('click', e => {
            e.stopPropagation();
            const theme = chip.dataset.theme;
            if (theme) selectPlayerTheme(theme);
        });
    });

    function applyButtonShapeStyle(style) {
        const normalized = String(style || 'rounded').toLowerCase().trim();
        const valid = ['rounded', 'soft', 'pill', 'sharp'].includes(normalized) ? normalized : 'rounded';
        document.body.dataset.buttonShape = valid;
    }
    window.applyButtonShapeStyle = applyButtonShapeStyle;

    if (!document.body.dataset.buttonShape || document.body.dataset.buttonShape.includes('{{')) {
        applyButtonShapeStyle('rounded');
    }

    var antiSpoilerEnabled = (() => {
        const raw = document.body.dataset.antiSpoiler;
        if (!raw || raw.includes('{{')) return true;
        return String(raw).toLowerCase().trim() === 'true';
    })();
    var isEpisodesSpoilerRevealed = false;

    function hasSpoilerProtectedEpisodes() {
        if (typeof episodesData === 'undefined' || !Array.isArray(episodesData) || episodesData.length === 0) {
            return false;
        }
        return episodesData.some(ep => {
            if (!ep || ep.isActive || ep.isSeen) return false;
            const pct = typeof ep.watchedPercentage === 'number' ? Math.round(ep.watchedPercentage) : 0;
            return pct <= 0;
        });
    }

    function syncSpoilerButtonUi() {
        const btn = document.getElementById('epSpoilerBtn');
        const eyeOpen = document.getElementById('epSpoilerEyeOpen');
        const eyeClosed = document.getElementById('epSpoilerEyeClosed');
        if (!btn) return;
        const shouldShow = !!antiSpoilerEnabled && hasSpoilerProtectedEpisodes();
        btn.style.display = shouldShow ? 'inline-flex' : 'none';
        btn.classList.toggle('active', !!isEpisodesSpoilerRevealed);
        btn.setAttribute('aria-pressed', isEpisodesSpoilerRevealed ? 'true' : 'false');
        btn.title = isEpisodesSpoilerRevealed ? 'Hide unwatched episode spoilers' : 'Reveal unwatched episodes';
        if (eyeOpen) eyeOpen.style.display = isEpisodesSpoilerRevealed ? 'block' : 'none';
        if (eyeClosed) eyeClosed.style.display = isEpisodesSpoilerRevealed ? 'none' : 'block';
    }
    window.syncSpoilerButtonUi = syncSpoilerButtonUi;

    function refreshEpisodesKeepingScroll() {
        if (typeof renderFilteredEpisodes !== 'function') return;
        const listEl = document.getElementById('episodesList');
        const prevScroll = listEl ? listEl.scrollTop : 0;
        renderFilteredEpisodes(
            typeof currentSelectedSeason !== 'undefined' ? currentSelectedSeason : null,
            typeof currentSelectedChunk !== 'undefined' ? currentSelectedChunk : -1,
            false
        );
        if (listEl && listEl.scrollTop !== prevScroll) listEl.scrollTop = prevScroll;
    }

    function applyAntiSpoilerState(enabled) {
        const nextEnabled = !!enabled;
        if (antiSpoilerEnabled !== nextEnabled) {
            isEpisodesSpoilerRevealed = false;
        }
        antiSpoilerEnabled = nextEnabled;
        document.body.dataset.antiSpoiler = nextEnabled ? 'true' : 'false';
        syncSpoilerButtonUi();
        refreshEpisodesKeepingScroll();
    }
    window.applyAntiSpoilerState = applyAntiSpoilerState;

    const epSpoilerBtnEl = document.getElementById('epSpoilerBtn');
    if (epSpoilerBtnEl && !epSpoilerBtnEl.dataset.boundSpoiler) {
        epSpoilerBtnEl.dataset.boundSpoiler = '1';
        epSpoilerBtnEl.addEventListener('click', (e) => {
            e.stopPropagation();
            isEpisodesSpoilerRevealed = !isEpisodesSpoilerRevealed;
            syncSpoilerButtonUi();
            refreshEpisodesKeepingScroll();
        });
    }
    syncSpoilerButtonUi();

    if (document.body.dataset.playerTheme) {
        selectPlayerTheme(document.body.dataset.playerTheme);
    }

    // Stats for Nerds toggle
    let statsVisible = false;
    const statsOverlay = document.getElementById('statsOverlay');
    const toggleStatsForNerds = (forcedState) => {
        const nextVisible = (typeof forcedState === 'boolean') ? forcedState : !statsVisible;
        if (nextVisible === statsVisible) return;
        statsVisible = nextVisible;
        const btn = document.getElementById('btnToggleStats');
        if (statsVisible) {
            if (btn) btn.classList.add('active');
            if (statsOverlay) statsOverlay.classList.add('show');
            if (typeof window.renderStatsForNerds === 'function') window.renderStatsForNerds();
        } else {
            if (btn) btn.classList.remove('active');
            if (statsOverlay) statsOverlay.classList.remove('show');
        }
        send('toggleStats', statsVisible ? 'true' : 'false');
    };
    window.toggleStatsForNerds = toggleStatsForNerds;
    window.toggleStats = toggleStatsForNerds;

    document.getElementById('btnToggleStats')?.addEventListener('click', e => {
        e.stopPropagation();
        toggleStatsForNerds();
    });

    // Interpolation toggle
    let interpolationEnabled = false;
    const btnToggleInterpolation = document.getElementById('btnToggleInterpolation');
    if (btnToggleInterpolation) {
        btnToggleInterpolation.addEventListener('click', e => {
            e.stopPropagation();
            interpolationEnabled = !interpolationEnabled;
            if (interpolationEnabled) {
                btnToggleInterpolation.classList.add('active');
            } else {
                btnToggleInterpolation.classList.remove('active');
            }
            send('toggleInterpolation', interpolationEnabled.toString());
        });
    }

    // Ambient mode toggle & blur intensity chips
    const btnToggleAmbientMode = document.getElementById('btnToggleAmbientMode');
    if (btnToggleAmbientMode) {
        btnToggleAmbientMode.addEventListener('click', e => {
            e.stopPropagation();
            ambientModeEnabled = !ambientModeEnabled;
            syncAmbientModeUI();
            send('toggleAmbientMode', ambientModeEnabled.toString());
        });
    }
    document.querySelectorAll('#ambientBlurChips .chip').forEach(c => {
        c.addEventListener('click', e => {
            e.stopPropagation();
            document.querySelectorAll('#ambientBlurChips .chip').forEach(x => x.classList.remove('active'));
            c.classList.add('active');
            send('setAmbientBlurRadius', c.dataset.blur || '20');
        });
    });

    document.querySelectorAll('#cropChips .chip').forEach(c => {
        c.addEventListener('click', e => {
            e.stopPropagation();
            const mode = c.dataset.crop || 'off';
            syncCropChipsUI(mode);
            send('setLetterboxCrop', mode);
        });
    });

    // Tabs Navigation (scoped to parent panel)
    function setupTabs(panelId) {
        const panel = document.getElementById(panelId);
        if (!panel) return;
        const btns = panel.querySelectorAll('[data-tab-target]');
        btns.forEach(btn => {
            btn.addEventListener('click', e => {
                e.stopPropagation();
                btns.forEach(b => b.classList.remove('active'));
                panel.querySelectorAll('.settings-tab-content').forEach(c => c.classList.remove('active'));
                btn.classList.add('active');
                const targetId = btn.getAttribute('data-tab-target');
                const content = panel.querySelector('#' + targetId);
                if (content) content.classList.add('active');
                if (targetId === 'sub-style' && typeof window.updateSubtitlePreview === 'function') {
                    window.updateSubtitlePreview();
                }
            });
        });
    }
    setupTabs('subsPanel');
    setupTabs('settingsPanel');

    // ── Floating HUD Toast ──────────────────────────────────────────
    window.showHudToast = (text) => {
        if (!text) return;
        if (typeof window.showToast === 'function') {
            window.showToast(text);
        }
    };

    // ── Context Menu Logic ──────────────────────────────────────────
    let isLooping = false;
    window.__resetLoopState = () => {
        isLooping = false;
        const loopBadge = document.getElementById('ctxLoopBadge');
        if (loopBadge) {
            loopBadge.innerText = 'Off';
            loopBadge.style.color = 'rgba(255, 255, 255, 0.6)';
        }
    };
    let ctxActiveSubmenu = null;
    let ctxSubmenuCloseTimer = null;

    function closeAllSubmenus() {
        if (ctxSubmenuCloseTimer) {
            clearTimeout(ctxSubmenuCloseTimer);
            ctxSubmenuCloseTimer = null;
        }
        document.querySelectorAll('.ctx-submenu').forEach(sub => {
            sub.classList.remove('open');
            sub.style.display = 'none';
        });
        ctxActiveSubmenu = null;
    }

    function populateContextSubmenus() {
        const meta = window.lastMeta || {};
        try {

        // 1. Audio Submenu
        const audioSub = document.getElementById('ctxSubmenuAudio');
        if (audioSub) {
            let html = '<div class="ctx-sub-header">Audio Streams</div>';
            const rendered = new Set();

            if (meta.audioTracks && meta.audioTracks.length > 0) {
                for (const t of meta.audioTracks) {
                    const name = t.name || ('Track ' + t.id);
                    rendered.add(name.toLowerCase().trim());
                    const norm = normalizeAudioName(name);
                    if (norm) rendered.add(norm);

                    html += `
                        <div class="ctx-sub-item ${t.isSelected ? 'active' : ''}" data-cs3-action="setAudioTrack" data-cs3-value="${escapeHtml(t.id)}" data-cs3-close="ctx">
                            <span>${escapeHtml(name)}</span>
                            <span class="ctx-sub-check">${t.isSelected ? SVGS.check : ''}</span>
                        </div>`;
                }
            }

            if (meta.lazyAudioTracks && meta.lazyAudioTracks.length > 0) {
                for (const t of meta.lazyAudioTracks) {
                    const name = t.name;
                    const norm = normalizeAudioName(name);
                    const isAttached = (meta.activeLazyAudioTrackUrl && meta.activeLazyAudioTrackUrl === t.url);
                    const isRendered = rendered.has(name.toLowerCase().trim()) || (norm && rendered.has(norm));

                    if (!isAttached && !isRendered) {
                        html += `
                            <div class="ctx-sub-item" data-cs3-action="loadLazyAudioTrack" data-cs3-value="${escapeHtml(t.url)}" data-cs3-close="ctx">
                                <span>${escapeHtml(name)}</span>
                                <span class="ctx-sub-check"></span>
                            </div>`;
                    }
                }
            }

            html += `
                <div class="ctx-divider"></div>
                <div class="ctx-sub-header">Audio Timing</div>
                <div class="ctx-sub-item" onclick="send('setAudioDelay', -0.1);showHudToast('Audio Delay: -100ms');closeContextMenu();">
                    <span>-100 ms</span><span class="ctx-sub-check"></span>
                </div>
                <div class="ctx-sub-item" onclick="send('setAudioDelay', -0.05);showHudToast('Audio Delay: -50ms');closeContextMenu();">
                    <span>-50 ms</span><span class="ctx-sub-check"></span>
                </div>
                <div class="ctx-sub-item" onclick="send('setAudioDelay', 0.0);showHudToast('Audio Delay: Reset');closeContextMenu();">
                    <span>Reset (0s)</span><span class="ctx-sub-check"></span>
                </div>
                <div class="ctx-sub-item" onclick="send('setAudioDelay', 0.05);showHudToast('Audio Delay: +50ms');closeContextMenu();">
                    <span>+50 ms</span><span class="ctx-sub-check"></span>
                </div>
                <div class="ctx-sub-item" onclick="send('setAudioDelay', 0.1);showHudToast('Audio Delay: +100ms');closeContextMenu();">
                    <span>+100 ms</span><span class="ctx-sub-check"></span>
                </div>
            `;

            audioSub.innerHTML = html;
        }

        // 2. Subtitles Submenu
        const subsSub = document.getElementById('ctxSubmenuSubs');
        if (subsSub) {
            let html = '<div class="ctx-sub-header">Subtitles</div>';
            const hasActiveSub = meta.subTracks && meta.subTracks.some(t => t.isSelected);
            const isOff = !hasActiveSub;

            html += `
                <div class="ctx-sub-item ${isOff ? 'active' : ''}" onclick="send('setSubtitleTrack','');closeContextMenu();">
                    <span>Off</span>
                    <span class="ctx-sub-check">${isOff ? SVGS.check : ''}</span>
                </div>`;

            if (meta.subTracks && meta.subTracks.length > 0) {
                for (const t of meta.subTracks) {
                    const name = t.name || ('Track ' + t.id);
                    html += `
                        <div class="ctx-sub-item ${t.isSelected ? 'active' : ''}" data-cs3-action="setSubtitleTrack" data-cs3-value="${escapeHtml(t.id)}" data-cs3-close="ctx">
                            <span>${escapeHtml(name)}</span>
                            <span class="ctx-sub-check">${t.isSelected ? SVGS.check : ''}</span>
                        </div>`;
                }
            }

            if (meta.lazySubTracks && meta.lazySubTracks.length > 0) {
                const renderedSubNames = new Set(meta.subTracks ? meta.subTracks.map(t => (t.name || '').toLowerCase().trim()) : []);
                for (const t of meta.lazySubTracks) {
                    const name = t.name;
                    if (!renderedSubNames.has(name.toLowerCase().trim())) {
                        html += `
                            <div class="ctx-sub-item" data-cs3-action="loadLazySubtitleTrack" data-cs3-value="${escapeHtml(t.url)}" data-cs3-close="ctx">
                                <span>${escapeHtml(name)}</span>
                                <span class="ctx-sub-check"></span>
                            </div>`;
                    }
                }
            }

            html += `
                <div class="ctx-divider"></div>
                <div class="ctx-sub-header">Subtitle Timing</div>
                <div class="ctx-sub-item" onclick="send('setSubDelay', -0.1);showHudToast('Sub Delay: -100ms');closeContextMenu();">
                    <span>-100 ms</span><span class="ctx-sub-check"></span>
                </div>
                <div class="ctx-sub-item" onclick="send('setSubDelay', 0.0);showHudToast('Sub Delay: Reset');closeContextMenu();">
                    <span>Reset (0s)</span><span class="ctx-sub-check"></span>
                </div>
                <div class="ctx-sub-item" onclick="send('setSubDelay', 0.1);showHudToast('Sub Delay: +100ms');closeContextMenu();">
                    <span>+100 ms</span><span class="ctx-sub-check"></span>
                </div>
                <div class="ctx-divider"></div>
                <div class="ctx-sub-item" onclick="closeContextMenu();openSubSearchModal();">
                    <span style="color: #64B5F6;">Search Online Subtitles...</span><span class="ctx-sub-check"></span>
                </div>
                <div class="ctx-sub-item" onclick="closeContextMenu();send('openLocalSubtitlePicker','');">
                    <span style="color: #64B5F6;">Load Local Subtitle...</span><span class="ctx-sub-check"></span>
                </div>
            `;

            subsSub.innerHTML = html;
        }

        // 3. Quality & Video Submenu
        const qualSub = document.getElementById('ctxSubmenuQuality');
        if (qualSub) {
            let html = '<div class="ctx-sub-header">Stream Quality</div>';
            let activeRes = meta.resolution ? meta.resolution.split('x')[1] + 'p' : 'Auto';

            if (meta.lazyVideoTracks && meta.lazyVideoTracks.length > 0) {
                const anyMatched = meta.lazyVideoTracks.some(t => isTrackMatchingResolution(t.name, t.url, meta));
                meta.lazyVideoTracks.forEach((t, index) => {
                    const isActive = anyMatched ? isTrackMatchingResolution(t.name, t.url, meta) : (index === 0);
                    html += `
                        <div class="ctx-sub-item ${isActive ? 'active' : ''}" data-cs3-action="loadLazyVideoTrack" data-cs3-value="${escapeHtml(t.url)}" data-cs3-close="ctx">
                            <span>${escapeHtml(t.name)}</span>
                            <span class="ctx-sub-check">${isActive ? SVGS.check : ''}</span>
                        </div>`;
                });
            } else if (meta.videoTracks && meta.videoTracks.length > 0) {
                const validVideoTracks = meta.videoTracks.filter(t => !/\.(png|jpe?g|webp|bmp|gif)$/i.test(t.name || ''));
                if (validVideoTracks.length > 0) {
                    for (const t of validVideoTracks) {
                        const name = t.name || ('Track ' + t.id);
                        html += `
                            <div class="ctx-sub-item ${t.isSelected ? 'active' : ''}" data-cs3-action="setVideoTrack" data-cs3-value="${escapeHtml(t.id)}" data-cs3-close="ctx">
                                <span>${escapeHtml(name)}</span>
                                <span class="ctx-sub-check">${t.isSelected ? SVGS.check : ''}</span>
                            </div>`;
                    }
                } else {
                    html += `<div class="ctx-sub-item active"><span>Default (${activeRes})</span><span class="ctx-sub-check">${SVGS.check}</span></div>`;
                }
            } else {
                html += `<div class="ctx-sub-item active"><span>Default (${activeRes})</span><span class="ctx-sub-check">${SVGS.check}</span></div>`;
            }

            html += `
                <div class="ctx-divider"></div>
                <div class="ctx-sub-header">Aspect Ratio</div>
                <div class="ctx-sub-item ${currentAspect === 'original' ? 'active' : ''}" onclick="applyAspect('original', true);closeContextMenu();">
                    <span>Original (Fit)</span><span class="ctx-sub-check">${currentAspect === 'original' ? SVGS.check : ''}</span>
                </div>
                <div class="ctx-sub-item ${currentAspect === 'fill' ? 'active' : ''}" onclick="applyAspect('fill', true);closeContextMenu();">
                    <span>Fill (Crop)</span><span class="ctx-sub-check">${currentAspect === 'fill' ? SVGS.check : ''}</span>
                </div>
                <div class="ctx-sub-item ${currentAspect === 'stretch' ? 'active' : ''}" onclick="applyAspect('stretch', true);closeContextMenu();">
                    <span>Stretch to Fill</span><span class="ctx-sub-check">${currentAspect === 'stretch' ? SVGS.check : ''}</span>
                </div>
                <div class="ctx-sub-item ${currentAspect === '16:9' ? 'active' : ''}" onclick="applyAspect('16:9', true);closeContextMenu();">
                    <span>16:9 Widescreen</span><span class="ctx-sub-check">${currentAspect === '16:9' ? SVGS.check : ''}</span>
                </div>
                <div class="ctx-sub-item ${currentAspect === '4:3' ? 'active' : ''}" onclick="applyAspect('4:3', true);closeContextMenu();">
                    <span>4:3 Standard</span><span class="ctx-sub-check">${currentAspect === '4:3' ? SVGS.check : ''}</span>
                </div>
                <div class="ctx-divider"></div>
                <div class="ctx-sub-header">Video Zoom</div>
                <div class="ctx-sub-item ${currentZoom === 0 ? 'active' : ''}" onclick="applyZoom(0, true);closeContextMenu();">
                    <span>Fit (100%)</span><span class="ctx-sub-check">${currentZoom === 0 ? SVGS.check : ''}</span>
                </div>
                <div class="ctx-sub-item ${Math.abs(currentZoom - 0.25) < 0.05 ? 'active' : ''}" onclick="applyZoom(0.25, true);closeContextMenu();">
                    <span>Zoom In (+25%)</span><span class="ctx-sub-check">${Math.abs(currentZoom - 0.25) < 0.05 ? SVGS.check : ''}</span>
                </div>
                <div class="ctx-sub-item ${Math.abs(currentZoom - 0.5) < 0.05 ? 'active' : ''}" onclick="applyZoom(0.5, true);closeContextMenu();">
                    <span>Zoom In (+50%)</span><span class="ctx-sub-check">${Math.abs(currentZoom - 0.5) < 0.05 ? SVGS.check : ''}</span>
                </div>
            `;

            if (meta.shaders && meta.shaders.length > 0) {
                html += `<div class="ctx-divider"></div><div class="ctx-sub-header">Video Shaders</div>`;
                const noShaderActive = !meta.activeShader || meta.activeShader === 'None';
                html += `
                    <div class="ctx-sub-item ${noShaderActive ? 'active' : ''}" onclick="send('selectShader','None');closeContextMenu();">
                        <span>None (Native)</span><span class="ctx-sub-check">${noShaderActive ? SVGS.check : ''}</span>
                    </div>`;
                for (const s of meta.shaders) {
                    const isAct = (s === meta.activeShader);
                    html += `
                        <div class="ctx-sub-item ${isAct ? 'active' : ''}" data-cs3-action="selectShader" data-cs3-value="${escapeHtml(s)}" data-cs3-close="ctx">
                            <span>${escapeHtml(s)}</span><span class="ctx-sub-check">${isAct ? SVGS.check : ''}</span>
                        </div>`;
                }
            }

            qualSub.innerHTML = html;
        }

        // 4. Chapters Submenu
        const chapItem = document.getElementById('ctxItemChapters');
        const chapSub = document.getElementById('ctxSubmenuChapters');
        if (chapItem && chapSub) {
            if (meta.chapters && meta.chapters.length > 0) {
                chapItem.style.display = 'flex';
                let html = '<div class="ctx-sub-header">Chapters</div>';
                meta.chapters.forEach((ch, idx) => {
                    const isAct = (idx === meta.currentChapterIndex);
                    const time = fmt(ch.timeMs);
                    html += `
                        <div class="ctx-sub-item ${isAct ? 'active' : ''}" onclick="send('seekToChapter',${ch.index});closeContextMenu();">
                            <span>${escapeHtml(ch.title || `Chapter ${idx + 1}`)} <span style="opacity: 0.5; font-size: 11px;">(${time})</span></span>
                            <span class="ctx-sub-check">${isAct ? SVGS.check : ''}</span>
                        </div>`;
                });
                chapSub.innerHTML = html;
            } else {
                chapItem.style.display = 'none';
            }
        }

        // 5. Playback Speed Submenu
        const speedSub = document.getElementById('ctxSubmenuSpeed');
        if (speedSub) {
            let html = '<div class="ctx-sub-header">Playback Speed</div>';
            const speeds = [0.5, 0.75, 1.0, 1.25, 1.5, 2.0];
            speeds.forEach(sp => {
                const isAct = Math.abs(currentSpeed - sp) < 0.05;
                html += `
                    <div class="ctx-sub-item ${isAct ? 'active' : ''}" onclick="window.applySpeed(${sp});showHudToast('Speed: ${sp}x');closeContextMenu();">
                        <span>${sp === 1.0 ? '1.0x (Normal)' : sp + 'x'}</span>
                        <span class="ctx-sub-check">${isAct ? SVGS.check : ''}</span>
                    </div>`;
            });
            speedSub.innerHTML = html;
        }
        } catch (err) {
            console.error('[ContextMenu] populateContextSubmenus error:', err);
        }
    }

    function setupContextSubmenus() {
        document.querySelectorAll('.ctx-parent').forEach(item => {
            if (item._ctxBound) return;
            item._ctxBound = true;

            item.addEventListener('mouseenter', () => {
                if (ctxSubmenuCloseTimer) {
                    clearTimeout(ctxSubmenuCloseTimer);
                    ctxSubmenuCloseTimer = null;
                }

                const sub = item.querySelector('.ctx-submenu');
                if (!sub) return;

                document.querySelectorAll('.ctx-submenu').forEach(s => {
                    if (s !== sub) {
                        s.classList.remove('open');
                        s.style.display = 'none';
                    }
                });

                sub.style.display = 'block';
                sub.classList.add('open');
                ctxActiveSubmenu = sub;

                // Viewport boundary and quadrant collision
                const zoom = parseFloat(getComputedStyle(document.body).zoom) || 1;
                const itemRect = item.getBoundingClientRect();
                const winW = window.innerWidth / zoom;
                const winH = window.innerHeight / zoom;

                const subW = sub.offsetWidth || 230;
                const subH = sub.offsetHeight || 250;

                // Horizontal inversion: flip left if near right viewport edge
                if ((itemRect.right / zoom) + subW > winW - 12) {
                    sub.style.left = 'auto';
                    sub.style.right = '100%';
                    sub.style.marginRight = '6px';
                    sub.style.marginLeft = '0px';
                } else {
                    sub.style.left = '100%';
                    sub.style.right = 'auto';
                    sub.style.marginLeft = '6px';
                    sub.style.marginRight = '0px';
                }

                // Vertical clamping: if overflowing bottom, shift upward
                const scaledTop = itemRect.top / zoom;
                if (scaledTop + subH > winH - 12) {
                    const overflow = (scaledTop + subH) - (winH - 12);
                    const clampedTop = Math.max(-(scaledTop - 12), -overflow);
                    sub.style.top = `${clampedTop}px`;
                } else {
                    sub.style.top = '0px';
                }
            });

            item.addEventListener('mouseleave', () => {
                const sub = item.querySelector('.ctx-submenu');
                if (!sub) return;
                ctxSubmenuCloseTimer = setTimeout(() => {
                    sub.classList.remove('open');
                    sub.style.display = 'none';
                    if (ctxActiveSubmenu === sub) ctxActiveSubmenu = null;
                }, 120);
            });
        });
    }

    window.showContextMenu = (x, y) => {
        if (!ctxMenu || document.body.classList.contains('is-pip')) return;
        closeAllPanels();
        closeAllSubmenus();

        try {
            populateContextSubmenus();
            setupContextSubmenus();
        } catch (err) {
            console.error('[ContextMenu] Preparation error:', err);
        }

        const loopBadge = document.getElementById('ctxLoopBadge');
        if (loopBadge) {
            loopBadge.innerText = isLooping ? 'On' : 'Off';
            loopBadge.style.color = isLooping ? 'var(--accent-color)' : 'rgba(255, 255, 255, 0.6)';
        }

        updatePauseInfoBadge();

        ctxMenu.style.display = 'block';
        
        const zoom = parseFloat(getComputedStyle(document.body).zoom) || 1;
        const scaledX = x / zoom;
        const scaledY = y / zoom;
        const winW = window.innerWidth / zoom;
        const winH = window.innerHeight / zoom;
        
        const w = ctxMenu.offsetWidth || 230;
        const h = ctxMenu.offsetHeight || 340;

        const posX = (scaledX + w > winW - 12) ? Math.max(12, scaledX - w) : scaledX;
        const posY = (scaledY + h > winH - 12) ? Math.max(12, scaledY - h) : scaledY;

        ctxMenu.style.left = `${posX}px`;
        ctxMenu.style.top = `${posY}px`;
    };

    window.closeContextMenu = () => {
        if (ctxMenu) ctxMenu.style.display = 'none';
        closeAllSubmenus();
    };

    window.toggleLoopFromContext = () => {
        closeContextMenu();
        isLooping = !isLooping;
        send('toggleLoop', isLooping);
        showHudToast(isLooping ? 'Loop: Enabled' : 'Loop: Disabled');
        if (typeof window.updateAudioRepeatUI === 'function') {
            window.updateAudioRepeatUI();
        }
    };

    window.openShortcutsModal = () => {
        const modal = document.getElementById('shortcutsModalOverlay');
        if (!modal) return;
        closeContextMenu();
        modal.style.display = 'flex';
        if (window.__cs3SnapshotOverlayMode) send('overlay_dirty');
    };

    window.closeShortcutsModal = (e) => {
        if (e && e.target !== e.currentTarget) return;
        const modal = document.getElementById('shortcutsModalOverlay');
        if (modal) modal.style.display = 'none';
        if (window.__cs3SnapshotOverlayMode) send('overlay_dirty');
    };

    window.__handleNativeEscape = (fallbackAction) => {
        const modal = document.getElementById('shortcutsModalOverlay');
        if (modal && modal.style.display === 'flex') {
            closeShortcutsModal();
        } else {
            send(fallbackAction);
        }
    };

    window.openPauseInfoModal = () => {
        closeContextMenu();
        const modal = document.getElementById('pauseInfoModalOverlay');
        if (!modal) return;
        // Update selected class on options
        document.querySelectorAll('.pause-modal-option[data-mode]').forEach(el => {
            if (el.getAttribute('data-mode') === pauseInfoMode) {
                el.classList.add('selected');
            } else {
                el.classList.remove('selected');
            }
        });
        const castOpt = document.getElementById('pauseModalOptionCast');
        if (castOpt) {
            if (showPauseCast) castOpt.classList.add('checked');
            else castOpt.classList.remove('checked');
        }
        modal.style.display = 'flex';
    };

    window.closePauseInfoModal = (e) => {
        if (e && e.target !== e.currentTarget && !e.target.classList.contains('shortcuts-close-btn')) return;
        const modal = document.getElementById('pauseInfoModalOverlay');
        if (modal) modal.style.display = 'none';
    };

    window.togglePauseShowCast = (e) => {
        if (e) e.stopPropagation();
        showPauseCast = !showPauseCast;
        send('set_pause_show_cast', showPauseCast);
        const castOpt = document.getElementById('pauseModalOptionCast');
        if (castOpt) {
            if (showPauseCast) castOpt.classList.add('checked');
            else castOpt.classList.remove('checked');
        }
        showHudToast(showPauseCast ? 'Starring Cast: Enabled' : 'Starring Cast: Disabled');
        const pauseCast = document.getElementById('pauseInfoCast');
        if (showPauseCast && currentCastList && currentCastList.length > 0 && !globalIsPlaying && pauseInfoMode !== 'off') {
            if (pauseCast) pauseCast.classList.add('visible');
        } else {
            if (pauseCast) pauseCast.classList.remove('visible');
        }
    };

    window.selectPauseInfoMode = (mode) => {
        pauseInfoMode = mode;
        updatePauseInfoBadge();
        send('set_pause_info_mode', mode);
        const modal = document.getElementById('pauseInfoModalOverlay');
        if (modal) modal.style.display = 'none';
        const labelMap = {
            'delay_5s': 'Pause Info: 5s Delay',
            'delay_10s': 'Pause Info: 10s Delay',
            'delay_20s': 'Pause Info: 20s Delay',
            'immediate': 'Pause Info: Immediate',
            'off': 'Pause Info: Disabled'
        };
        showHudToast(labelMap[mode] || 'Pause Info Updated');
        hidePauseInfoOverlay();
        if (!globalIsPlaying) {
            schedulePauseInfoOverlay();
        }
    };

    window.togglePipFromContext = () => {
        closeContextMenu();
        send('togglePip');
    };

    window.toggleAudioModeFromContext = () => {
        closeContextMenu();
        send('toggleAudioMode');
    };

    window.openSettingsFromContext = () => {
        closeContextMenu();
        togglePanel('settingsPanel');
    };

    window.takeScreenshotFromContext = () => {
        closeContextMenu();
        send('screenshot');
        showHudToast('Screenshot Saved');
    };

    window.copyCurrentTimecode = () => {
        closeContextMenu();
        const timeStr = fmt(currentPosMs);
        if (navigator.clipboard) {
            navigator.clipboard.writeText(timeStr);
            showHudToast(`Copied timecode: ${timeStr}`);
        }
    };

    window.copyStreamUrlFromContext = () => {
        closeContextMenu();
        const activeLink = linksData.find(l => l.isActive);
        const url = activeLink?.url || (window.currentStreamUrl || '');
        if (url && navigator.clipboard) {
            navigator.clipboard.writeText(url);
            showHudToast('Copied stream URL');
        } else {
            showHudToast('No active stream URL');
        }
    };

    // Context Menu Event Listeners
    document.addEventListener('contextmenu', e => {
        if (document.body.classList.contains('is-pip')) {
            e.preventDefault();
            return;
        }
        if (e.target.closest('input,textarea,select')) return;
        e.preventDefault();
        showContextMenu(e.clientX, e.clientY);
    });

    // Stop mousedown and wheel events inside the menu from bubbling up
    if (ctxMenu) {
        ctxMenu.addEventListener('mousedown', e => e.stopPropagation());
        ctxMenu.addEventListener('wheel', e => e.stopPropagation(), { passive: true });
    }

    // Dismiss when clicking anywhere outside the menu
    document.addEventListener('mousedown', e => {
        if (ctxMenu && ctxMenu.style.display === 'block' && !ctxMenu.contains(e.target)) {
            closeContextMenu();
        }
    });

    // Keyboard Shortcuts
    // Prevent UI zooming
    document.addEventListener('wheel', e => { if (e.ctrlKey) e.preventDefault(); }, { passive: false });

    document.addEventListener('keydown', e => {
        if (e.ctrlKey && (e.key === '=' || e.key === '-' || e.key === '0')) { e.preventDefault(); return; }
        if (e.target.closest('input, textarea, [contenteditable]')) return;
        if (document.activeElement && (document.activeElement.matches('input, textarea, [contenteditable]') || document.activeElement.closest('input, textarea, [contenteditable]'))) return;
        if (document.activeElement && document.activeElement instanceof HTMLElement && document.activeElement !== document.body) {
            document.activeElement.blur();
        }

        // Dismiss context menu first on any keypress
        if (ctxMenu && ctxMenu.style.display === 'block') {
            closeContextMenu();
            if (e.key === 'Escape') return;
        }

        const shortcutsModal = document.getElementById('shortcutsModalOverlay');
        if (shortcutsModal && shortcutsModal.style.display === 'flex') {
            if (e.key === 'Escape') {
                e.preventDefault();
                closeShortcutsModal();
            } else if (e.code === 'F1') {
                e.preventDefault();
            }
            return;
        }

        if (!e.ctrlKey && !e.altKey && !e.metaKey &&
            (e.code === 'F1' || e.key === '?' || e.code === 'KeyH')) {
            e.preventDefault();
            openShortcutsModal();
            return;
        }

        const pauseModal = document.getElementById('pauseInfoModalOverlay');
        if (pauseModal && pauseModal.style.display === 'flex') {
            if (e.key === 'Escape') { closePauseInfoModal(); }
            return;
        }

        // Percentage seek (0-9)
        if (!e.ctrlKey && !e.altKey && !e.metaKey && e.key >= '0' && e.key <= '9') {
            const pct = parseInt(e.key) * 0.1;
            if (durationMs > 0) {
                isSeeking = true;
                const targetMs = durationMs * pct;
                currentPosMs = targetMs;
                const pctVal = Math.max(0, Math.min(100, pct * 100));
                if (seekFill) seekFill.style.width = `${pctVal}%`;
                if (seekBar) seekBar.value = pctVal * 10;
                const curStr = fmt(targetMs);
                const totStr = fmt(durationMs);
                if (timeDisplay) timeDisplay.innerText = `${curStr} / ${totStr}`;
                if (timeElapsed) timeElapsed.innerText = curStr;
                if (timeDuration) timeDuration.innerText = totStr;
                const timeBadge = document.getElementById('seekingTimeBadge');
                if (timeBadge) {
                    timeBadge.innerText = `Jump ${Math.round(pctVal)}%  ·  ${curStr} / ${totStr}`;
                }
                send('seekTo', targetMs);
                showHudToast(`Seek: ${Math.round(pctVal)}% (${curStr})`);
                if (document.body.classList.contains('hidden-controls')) {
                    triggerKeyboardSeekingHud();
                }
                clearTimeout(seekLockTimer);
                seekLockTimer = setTimeout(() => { isSeeking = false; }, 800);
            }
            return;
        }

        switch (e.code) {
            case 'Space': case 'KeyK':
                e.preventDefault();
                const probingOvl = document.getElementById('linkProbingOverlay');
                if (probingOvl && probingOvl.classList.contains('active') && !probingOvl.classList.contains('dismissing')) {
                    const playBtn = document.getElementById('probingPlayBtn');
                    if (playBtn && playBtn.style.display !== 'none') {
                        playBtn.click();
                        return;
                    }
                }
                send('togglePlay');
                triggerActionFeedback(globalIsPlaying ? SVGS.pause : SVGS.play, 'center');
                break;
            case 'KeyS':
                if (e.shiftKey || e.ctrlKey) {
                    e.preventDefault();
                    send('screenshot');
                } else {
                    const sBtn = document.getElementById('skipBtn');
                    if (sBtn && sBtn.style.display !== 'none') {
                        e.preventDefault();
                        performSkipInterval(e);
                    }
                }
                break;
            case 'KeyF':
                send('toggleFullscreen');
                break;
            case 'KeyQ':
                e.preventDefault();
                triggerExit();
                break;
            case 'KeyA':
                send('toggleAudioMode');
                break;
            case 'KeyP':
                send('togglePip');
                break;
            case 'KeyM':
                e.preventDefault();
                const nextKeyMuted = !isMuted;
                applyMuteVisuals(nextKeyMuted);
                send('toggleMute');
                break;
            case 'KeyN':
                e.preventDefault();
                triggerNextEpisode();
                break;
            case 'KeyD':
            case 'KeyI':
                if (e.shiftKey) { e.preventDefault(); toggleStatsForNerds(); }
                break;
            case 'ArrowLeft':
            case 'KeyJ':
                e.preventDefault();
                if (e.shiftKey) { doRelativeSeek(-2000); }
                else { doRelativeSeek(-(window.seekDurationMs || 10000)); }
                break;
            case 'ArrowRight':
            case 'KeyL':
                e.preventDefault();
                if (e.ctrlKey) { doRelativeSeek(85000); }
                else if (e.shiftKey) { doRelativeSeek(2000); }
                else { doRelativeSeek(window.seekDurationMs || 10000); }
                break;
            case 'ArrowUp':
                e.preventDefault();
                const maxVolUp = (typeof isVolumeMaxOn !== 'undefined' && isVolumeMaxOn) ? 200 : 100;
                currentVolume = Math.min(maxVolUp, (currentVolume || 0) + 5);
                volumeBar.value = currentVolume;
                updateVolumeTrack(currentVolume);
                send('setVolume', currentVolume);
                showVolumeOsd(currentVolume);
                break;
            case 'ArrowDown':
                e.preventDefault();
                currentVolume = Math.max(0, (currentVolume || 0) - 5);
                volumeBar.value = currentVolume;
                updateVolumeTrack(currentVolume);
                send('setVolume', currentVolume);
                showVolumeOsd(currentVolume);
                break;
            case 'PageUp':
                if (_cachedChapters && _cachedChapters.length > 0) {
                    e.preventDefault();
                    send('previousChapter');
                }
                break;
            case 'PageDown':
                if (_cachedChapters && _cachedChapters.length > 0) {
                    e.preventDefault();
                    send('nextChapter');
                }
                break;
            case 'Equal': case 'NumpadAdd': case 'BracketRight':
                applySpeed(currentSpeed + 0.25);
                showHudToast(`Speed: ${currentSpeed}x`);
                break;
            case 'Minus': case 'NumpadSubtract': case 'BracketLeft':
                applySpeed(currentSpeed - 0.25);
                showHudToast(`Speed: ${currentSpeed}x`);
                break;
            case 'Backspace':
                applySpeed(1.0);
                showHudToast('Speed: 1.0x (Normal)');
                break;
            case 'KeyZ':
                subDelaySec = Math.round((subDelaySec - 0.1) * 10) / 10;
                send('setSubDelay', -0.1);
                showHudToast(`Sub Delay: ${subDelaySec > 0 ? '+' : ''}${Math.round(subDelaySec * 1000)}ms`);
                break;
            case 'KeyX':
                subDelaySec = Math.round((subDelaySec + 0.1) * 10) / 10;
                send('setSubDelay', 0.1);
                showHudToast(`Sub Delay: ${subDelaySec > 0 ? '+' : ''}${Math.round(subDelaySec * 1000)}ms`);
                break;
            case 'KeyC':
                send('cycleSubtitles');
                showHudToast('Cycled Subtitle Track');
                break;
            case 'KeyV':
                send('toggleSubVisibility');
                showHudToast('Toggled Subtitles');
                break;
            case 'Escape':
                closeContextMenu();
                closeAllPanels();
                if (typeof hideUpNextCard === 'function' && isUpNextPreRollActive) {
                    hideUpNextCard(true);
                }
                break;
        }
    });

    const toggleAutoPlayState = () => {
        window.autoPlayEnabled = !window.autoPlayEnabled;
        const btn = document.getElementById('btnToggleAutoPlay');
        if (btn) {
            btn.classList.toggle('active', window.autoPlayEnabled);
            btn.innerText = window.autoPlayEnabled ? 'On' : 'Off';
        }
        const epSwitch = document.getElementById('epAutoPlaySwitch');
        if (epSwitch) {
            epSwitch.classList.toggle('active', window.autoPlayEnabled);
        }
        send('toggleAutoPlay', String(window.autoPlayEnabled));
    };

    const btnToggleAutoPlay = document.getElementById('btnToggleAutoPlay');
    if (btnToggleAutoPlay) {
        btnToggleAutoPlay.addEventListener('click', toggleAutoPlayState);
    }

    const epAutoPlayBtn = document.getElementById('epAutoPlayBtn');
    if (epAutoPlayBtn) {
        epAutoPlayBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            toggleAutoPlayState();
        });
    }

    const btnToggleEndTime = document.getElementById('btnToggleEndTime');
    if (btnToggleEndTime) {
        btnToggleEndTime.addEventListener('click', () => {
            const isActive = btnToggleEndTime.classList.toggle('active');
            send('setPrefShowEndTime', String(isActive));
            if (typeof window.updateClockDisplay === 'function') window.updateClockDisplay();
        });
    }

    const btnToggleClock = document.getElementById('btnToggleClock');
    if (btnToggleClock) {
        btnToggleClock.addEventListener('click', () => {
            const isActive = btnToggleClock.classList.toggle('active');
            send('setPrefShowClock', String(isActive));
            if (typeof window.updateClockDisplay === 'function') window.updateClockDisplay();
        });
    }

    const btnToggleServerQuality = document.getElementById('btnToggleServerQuality');
    if (btnToggleServerQuality) {
        btnToggleServerQuality.addEventListener('click', () => {
            const isActive = btnToggleServerQuality.classList.toggle('active');
            send('setPrefShowServerQuality', String(isActive));
            if (typeof window.updateClockDisplay === 'function') window.updateClockDisplay();
        });
    }

    const btnToggleAudioNorm = document.getElementById('btnToggleAudioNorm');
    if (btnToggleAudioNorm) {
        btnToggleAudioNorm.addEventListener('click', () => {
            isAudioNormOn = btnToggleAudioNorm.classList.toggle('active');
            send('setAudioNormalization', String(isAudioNormOn));
        });
    }

    const audioNormChips = document.querySelectorAll('#audioNormChips .chip');
    audioNormChips.forEach(chip => {
        chip.addEventListener('click', (e) => {
            e.stopPropagation();
            audioNormChips.forEach(c => c.classList.remove('active'));
            chip.classList.add('active');
            send('setAudioNormStrength', chip.getAttribute('data-val'));
        });
    });

    const audioEqChips = document.querySelectorAll('#audioEqChips .chip');
    audioEqChips.forEach(chip => {
        chip.addEventListener('click', (e) => {
            e.stopPropagation();
            audioEqChips.forEach(c => c.classList.remove('active'));
            chip.classList.add('active');
            send('setAudioEqPreset', chip.getAttribute('data-val'));
        });
    });

    const btnToggleAudioSpatial = document.getElementById('btnToggleAudioSpatial');
    if (btnToggleAudioSpatial) {
        btnToggleAudioSpatial.addEventListener('click', () => {
            isAudioSpatialOn = btnToggleAudioSpatial.classList.toggle('active');
            send('setAudioSpatial', String(isAudioSpatialOn));
        });
    }

    const audioDelaySlider = document.getElementById('audioDelaySlider');
    const audioDelayVal = document.getElementById('audioDelayVal');
    if (audioDelaySlider && audioDelayVal) {
        audioDelaySlider.addEventListener('input', (e) => {
            e.stopPropagation();
            const parsed = parseFloat(audioDelaySlider.value) || 0;
            audioDelaySec = parsed;
            audioDelayVal.innerText = `${parsed > 0 ? '+' : ''}${parsed.toFixed(2)}s`;
        });
        audioDelaySlider.addEventListener('change', (e) => {
            e.stopPropagation();
            send('setAudioDelay', audioDelaySlider.value);
        });
    }
    const btnToggleVolumeMax = document.getElementById('btnToggleVolumeMax');
    if (btnToggleVolumeMax) {
        btnToggleVolumeMax.addEventListener('click', () => {
            isVolumeMaxOn = btnToggleVolumeMax.classList.toggle('active');
            if (volumeBar) {
                volumeBar.max = isVolumeMaxOn ? '200' : '100';
            }
            if (!isVolumeMaxOn && currentVolume > 100) {
                currentVolume = 100;
                volumeBar.value = 100;
                updateVolumeTrack(100);
                send('setVolume', 100);
                showVolumeOsd(100);
            } else {
                updateVolumeTrack(currentVolume);
            }
            send('setAudioVolumeMax', String(isVolumeMaxOn));
        });
    }

    // Video Ended / Up Next Docked Card Logic
    let isUpNextPreRollActive = false;
    let isUpNextHovered = false;
    let isPostEofPreRoll = false;
    let upNextDismissedEpisodeId = null;

    function hideUpNextCard(markDismissed = true) {
        if (endCountdownTimer) {
            clearInterval(endCountdownTimer);
            endCountdownTimer = null;
        }
        isUpNextPreRollActive = false;
        isUpNextHovered = false;
        isPostEofPreRoll = false;
        if (markDismissed && currentEpisodeId) {
            upNextDismissedEpisodeId = currentEpisodeId;
        }
        const overlay = document.getElementById('videoEndedOverlay');
        if (overlay) overlay.style.display = 'none'; send('cancelCountdown', 'user_dismissed');
        evaluateUIStates();
        // transition to next episode
    }
    window.hideUpNextCard = hideUpNextCard;

    /* [DUPLICATE_REMOVED] function triggerNextEpisode() {
        const activeIdx = (episodesData || []).findIndex(e => e.isActive);
        const nextEp = (activeIdx !== -1 && activeIdx < (episodesData || []).length - 1) ? episodesData[activeIdx + 1] : null;
        if (!nextEp) return;
        const isLocked = !!(nextEp.isLocked || (nextEp.id && (nextEp.id.startsWith('unreleased_') || nextEp.id.startsWith('synthetic_') || nextEp.id === 'null' || nextEp.id === '{}' || nextEp.id === '[]' || !nextEp.id.trim())));
        if (isLocked) {
            const lockText = nextEp.releaseDateText || 'Upcoming';
            const toastMsg = (lockText.includes('Missing') || lockText.includes('Unavailable') || lockText.includes('Not on'))
                ? lockText
                : `Episode is unreleased (${lockText})`;
            showHudToast(toastMsg);
            return;
        }
        send('loadEpisode', decodeURIComponent(encodeURIComponent(nextEp.id)));
        closeAllPanels();
    }
    window.triggerNextEpisode = triggerNextEpisode; */

    function triggerUpNextPreRoll(secondsRemaining, fromEof = false) {
        const activeIdx = (episodesData || []).findIndex(e => e.isActive);
        const nextEp = (activeIdx !== -1 && activeIdx < (episodesData || []).length - 1) ? episodesData[activeIdx + 1] : null;
        if (!nextEp) return;

        const isLocked = !!(nextEp.isLocked || (nextEp.id && (nextEp.id.startsWith('unreleased_') || nextEp.id.startsWith('synthetic_') || nextEp.id === 'null' || nextEp.id === '{}' || nextEp.id === '[]' || !nextEp.id.trim())));
        if (isLocked) return;

        isPostEofPreRoll = !!fromEof;
        isUpNextPreRollActive = true;
        const overlay = document.getElementById('videoEndedOverlay');
        const card = document.getElementById('videoEndedNextCard');
        const thumb = document.getElementById('videoEndedThumb');
        const thumbPlaceholder = document.getElementById('videoEndedThumbPlaceholder');
        const epLabel = document.getElementById('videoEndedNextEp');
        const titleLabel = document.getElementById('videoEndedNextTitle');
        const descLabel = document.getElementById('videoEndedNextDesc');
        const timerText = document.getElementById('videoEndedSubtext');
        const durationLabel = document.getElementById('videoEndedDuration');
        const progressFill = document.getElementById('videoEndedProgressBar');

        const fallbackSrc = (window.lastMeta && window.lastMeta.backdropUrl) || '';
        applyEpisodeThumbWithFallback(thumb, thumbPlaceholder, nextEp.posterUrl, fallbackSrc);

        const sNum = (nextEp.season !== undefined && nextEp.season !== null) ? nextEp.season : 1;
        const epNum = nextEp.episode || (activeIdx + 2);
        if (epLabel) {
            epLabel.innerText = `${formatSeasonShort(sNum)} E${epNum}`;
        }
        if (titleLabel) {
            titleLabel.innerText = nextEp.title || ('Episode ' + epNum);
        }
        if (durationLabel) {
            durationLabel.innerText = nextEp.runTime ? `• ${nextEp.runTime}m` : '';
        }
        if (descLabel) {
            descLabel.innerText = (nextEp.description || '').replace(/\|\|DATE:.*?\|\|/gi, '').trim() || 'No description available.';
        }

        if (overlay) overlay.style.display = 'flex';
        evaluateUIStates();

        const isAutoPlay = window.autoPlayEnabled !== false;
        if (endCountdownTimer) {
            clearInterval(endCountdownTimer);
            endCountdownTimer = null;
        }

        if (isAutoPlay) {
            currentEndCountdown = Math.max(1, Math.min(15, secondsRemaining || 15));
            const totalDuration = currentEndCountdown;
            if (timerText) timerText.innerText = `Next in ${currentEndCountdown}s`;
            if (progressFill) progressFill.style.width = '0%';

            endCountdownTimer = setInterval(() => {
                if (isUpNextHovered) return; // Pause countdown while reading synopsis on hover
                if (!isPostEofPreRoll && (!globalIsPlaying || globalIsLoading || isSeeking || playbackPositionPending)) return;

                currentEndCountdown--;
                const elapsed = totalDuration - currentEndCountdown;
                const pct = Math.min(100, Math.max(0, (elapsed / totalDuration) * 100));
                if (progressFill) progressFill.style.width = `${pct}%`;

                if (currentEndCountdown <= 0) {
                    clearInterval(endCountdownTimer);
                    endCountdownTimer = null;
                    isUpNextPreRollActive = false;
                    triggerNextEpisode();
                } else {
                    if (timerText) timerText.innerText = `Next in ${currentEndCountdown}s`;
                }
            }, 1000);
        } else {
            if (timerText) timerText.innerText = 'Up Next';
            if (progressFill) progressFill.style.width = '0%';
        }

        if (card && !card._boundEvents) {
            card._boundEvents = true;
            card.onclick = (e) => {
                e.stopPropagation();
                if (endCountdownTimer) {
                    clearInterval(endCountdownTimer);
                    endCountdownTimer = null;
                }
                triggerNextEpisode();
            };
            card.onmouseenter = () => { isUpNextHovered = true; };
            card.onmouseleave = () => { isUpNextHovered = false; };
        }

        const dismissBtn = document.getElementById('btnDismissEnded');
        if (dismissBtn && !dismissBtn._bound) {
            dismissBtn._bound = true;
            dismissBtn.onclick = (e) => {
                e.stopPropagation();
                hideUpNextCard(true);
            };
        }

        if (overlay && !overlay._boundDismiss) {
            overlay._boundDismiss = true;
            overlay.onclick = (e) => {
                if (e.target === overlay) {
                    hideUpNextCard(true);
                }
            };
        }
    }
    window.triggerUpNextPreRoll = triggerUpNextPreRoll;

    window.showVideoEnded = (hasNextEpisode, autoPlayEnabled) => {
        if (hasNextEpisode) {
            isPostEofPreRoll = true;
            if (isUpNextPreRollActive && endCountdownTimer) { if (currentEndCountdown <= 0) { clearInterval(endCountdownTimer); endCountdownTimer = null; isUpNextPreRollActive = false; triggerNextEpisode(); } } else { triggerUpNextPreRoll(5, true); }
        } else {
            hideUpNextCard(true);
        }
    };


    // ── PiP Mode UI Logic ────────────────────────────────────────────────
    let isPipSeeking = false;
    window.isPipSeeking = false;

    const pipPlayIcon = document.getElementById('pipPlayIcon');
    const pipPauseIcon = document.getElementById('pipPauseIcon');
    const updatePipPlayPauseIcon = () => {
        const playIcon = document.getElementById('pipPlayIcon');
        const pauseIcon = document.getElementById('pipPauseIcon');
        if (playIcon && pauseIcon) {
            playIcon.style.display = globalIsPlaying ? 'none' : 'block';
            pauseIcon.style.display = globalIsPlaying ? 'block' : 'none';
        }
    };
    window.updatePipPlayPauseIcon = updatePipPlayPauseIcon;

    const updatePipTitle = () => {
        const pipTitleEl = document.getElementById('pipTitle');
        if (pipTitleEl) {
            const meta = window.lastMeta;
            let titleStr = currentTitle || (meta && meta.title) || '';
            const activeEp = episodesData && episodesData.find(e => e.isActive);
            if (activeEp) {
                if (activeEp.season !== undefined && activeEp.season !== null && activeEp.episode) {
                    titleStr = `${titleStr ? titleStr + ' • ' : ''}${formatSeasonShort(activeEp.season)} E${activeEp.episode}`;
                } else if (activeEp.episode) {
                    titleStr = `${titleStr ? titleStr + ' • ' : ''}E${activeEp.episode}`;
                }
                if (activeEp.title && !activeEp.title.toLowerCase().startsWith('episode')) {
                    titleStr += ` - ${activeEp.title}`;
                }
            }
            pipTitleEl.innerText = titleStr;
        }
    };
    window.updatePipTitle = updatePipTitle;

    const updatePipVolumeUI = (vol, muted) => {
        const slider = document.getElementById('pipVolumeSlider');
        const volIcon = document.getElementById('pipVolIcon');
        const muteIcon = document.getElementById('pipMuteIcon');
        if (slider) {
            const effectiveVol = muted ? 0 : Math.max(0, Math.min(100, Number(vol) || 0));
            slider.value = effectiveVol;
            slider.style.setProperty('--pip-vol-pct', `${effectiveVol}%`);
        }
        if (volIcon && muteIcon) {
            volIcon.style.display = (muted || vol === 0) ? 'none' : 'block';
            muteIcon.style.display = (muted || vol === 0) ? 'block' : 'none';
        }
    };
    window.updatePipVolumeUI = updatePipVolumeUI;

    let pipControlsHideTimer = null;
    const showPipControls = () => {
        const overlay = document.getElementById('pipOverlay');
        if (!overlay) return;
        overlay.classList.add('controls-visible');
        clearTimeout(pipControlsHideTimer);
        pipControlsHideTimer = setTimeout(() => {
            if (!isPipSeeking) {
                overlay.classList.remove('controls-visible');
            }
        }, 2800);
    };

    window.setPipUi = (active) => {
        if (active) {
            if (typeof closeContextMenu === 'function') closeContextMenu();
            closeAllPanels();
            document.body.classList.add('is-pip');
            updatePipPlayPauseIcon();
            updatePipTitle();
            updatePipVolumeUI(currentVolume, isMuted);
            if (durationMs > 0) {
                const pct = Math.max(0, Math.min(100, (currentPosMs / durationMs) * 100));
                const pipProg = document.getElementById('pipProgressFill');
                if (pipProg) pipProg.style.width = `${pct}%`;
                const pipThumb = document.getElementById('pipSeekThumb');
                if (pipThumb) pipThumb.style.left = `${pct}%`;
                const pipTime = document.getElementById('pipTimeDisplay');
                if (pipTime) {
                    pipTime.innerText = window.isLiveStream ? (currentPosMs > 0 ? fmt(currentPosMs) : 'LIVE') : `${fmt(currentPosMs)} / ${fmt(durationMs)}`;
                }
            }
            showPipControls();
            syncCursorState();
        } else {
            document.body.classList.remove('is-pip');
            const overlay = document.getElementById('pipOverlay');
            if (overlay) overlay.classList.remove('controls-visible');
            clearTimeout(pipControlsHideTimer);
            syncCursorState();
        }
    };

    // PiP overlay button listeners
    const pipPlayPauseBtn = document.getElementById('pipPlayPauseBtn');
    const pipRestoreBtn = document.getElementById('pipRestoreBtn');
    if (pipPlayPauseBtn) {
        pipPlayPauseBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            send('togglePlay');
            showPipControls();
        });
    }
    if (pipRestoreBtn) {
        pipRestoreBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            send('togglePip');
        });
    }

    const pipRewindBtn = document.getElementById('pipRewindBtn');
    const pipForwardBtn = document.getElementById('pipForwardBtn');
    if (pipRewindBtn) {
        pipRewindBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            const seekMs = window.seekDurationMs || 10000;
            doRelativeSeek(-seekMs);
            showPipControls();
        });
    }
    if (pipForwardBtn) {
        pipForwardBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            const seekMs = window.seekDurationMs || 10000;
            doRelativeSeek(seekMs);
            showPipControls();
        });
    }

    // PiP Volume Slider & Mute
    const pipVolumeSlider = document.getElementById('pipVolumeSlider');
    const pipMuteBtn = document.getElementById('pipMuteBtn');
    if (pipVolumeSlider) {
        pipVolumeSlider.addEventListener('input', (e) => {
            e.stopPropagation();
            const v = Math.max(0, Math.min(100, parseInt(e.target.value) || 0));
            currentVolume = v;
            if (isMuted && v > 0) {
                isMuted = false;
                send('toggleMute');
            }
            updateVolumeTrack(v);
            updatePipVolumeUI(v, isMuted);
            send('setVolume', v);
            showPipControls();
        });
    }
    if (pipMuteBtn) {
        pipMuteBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            const nextMuted = !isMuted;
            applyMuteVisuals(nextMuted);
            updatePipVolumeUI(currentVolume, nextMuted);
            send('toggleMute');
            showPipControls();
        });
    }

    // PiP Interactive Scrub Bar
    const pipSeekWrap = document.getElementById('pipSeekWrap');
    if (pipSeekWrap) {
        const getPctFromPointer = (e) => {
            const rect = pipSeekWrap.getBoundingClientRect();
            const clientX = e.clientX !== undefined ? e.clientX : (e.touches && e.touches[0] ? e.touches[0].clientX : 0);
            const offsetX = Math.max(0, Math.min(rect.width, clientX - rect.left));
            return rect.width > 0 ? (offsetX / rect.width) * 100 : 0;
        };

        pipSeekWrap.addEventListener('pointerdown', (e) => {
            if (window.isLiveStream || durationMs <= 0) return;
            e.stopPropagation();
            isPipSeeking = true;
            window.isPipSeeking = true;
            isSeeking = true;
            pipSeekWrap.classList.add('scrubbing');
            try { pipSeekWrap.setPointerCapture(e.pointerId); } catch (_) {}

            const pct = getPctFromPointer(e);
            const pipProg = document.getElementById('pipProgressFill');
            const pipThumb = document.getElementById('pipSeekThumb');
            const pipTime = document.getElementById('pipTimeDisplay');
            if (pipProg) pipProg.style.width = `${pct}%`;
            if (pipThumb) pipThumb.style.left = `${pct}%`;
            const targetMs = Math.round((pct / 100) * durationMs);
            if (pipTime) pipTime.innerText = `${fmt(targetMs)} / ${fmt(durationMs)}`;
            showPipControls();
        });

        pipSeekWrap.addEventListener('pointermove', (e) => {
            const pct = getPctFromPointer(e);
            const tooltip = document.getElementById('pipSeekTooltip');
            if (tooltip && durationMs > 0) {
                const hoverMs = Math.round((pct / 100) * durationMs);
                tooltip.innerText = fmt(hoverMs);
                tooltip.style.left = `${pct}%`;
            }
            if (isPipSeeking && durationMs > 0) {
                const pipProg = document.getElementById('pipProgressFill');
                const pipThumb = document.getElementById('pipSeekThumb');
                const pipTime = document.getElementById('pipTimeDisplay');
                if (pipProg) pipProg.style.width = `${pct}%`;
                if (pipThumb) pipThumb.style.left = `${pct}%`;
                const targetMs = Math.round((pct / 100) * durationMs);
                if (pipTime) pipTime.innerText = `${fmt(targetMs)} / ${fmt(durationMs)}`;
                showPipControls();
            }
        });

        const finishPipSeek = (e) => {
            if (!isPipSeeking) return;
            isPipSeeking = false;
            window.isPipSeeking = false;
            pipSeekWrap.classList.remove('scrubbing');
            try { pipSeekWrap.releasePointerCapture(e.pointerId); } catch (_) {}
            if (window.isLiveStream || durationMs <= 0) {
                isSeeking = false;
                return;
            }
            const pct = getPctFromPointer(e);
            const targetMs = Math.round((pct / 100) * durationMs);
            currentPosMs = targetMs;
            send('seekTo', targetMs);
            clearTimeout(seekLockTimer);
            seekLockTimer = setTimeout(() => { isSeeking = false; }, 800);
            showPipControls();
        };

        pipSeekWrap.addEventListener('pointerup', finishPipSeek);
        pipSeekWrap.addEventListener('pointercancel', finishPipSeek);
    }

    // ── Window Dragging & Cursor Inactivity via IPC ─────────────────────
    const pipOverlay = document.getElementById('pipOverlay');
    if (pipOverlay) {
        pipOverlay.addEventListener('mousemove', showPipControls);
        pipOverlay.addEventListener('mousedown', (e) => {
            // Do not start drag if clicking on interactive controls
            if (e.target.closest('button, input, .pip-seek-container, .pip-top-bar, .pip-bottom-bar, .pip-resize-edge')) return;
            send('startWindowDrag');
        });
        pipOverlay.addEventListener('dblclick', (e) => {
            if (e.target.closest('button, input, .pip-seek-container, .pip-top-bar, .pip-bottom-bar, .pip-resize-edge')) return;
            send('togglePlay');
        });
    }
    document.querySelectorAll('.pip-resize-edge').forEach(edge => {
        edge.addEventListener('mousedown', (e) => {
            e.stopPropagation();
            send('startWindowResize', edge.getAttribute('data-edge'));
        });
    });

    // ── Drag & Drop Subtitle Files ───────────────────────────────────────
    window.addEventListener('dragover', (e) => {
        e.preventDefault();
        e.stopPropagation();
        if (e.dataTransfer) {
            e.dataTransfer.dropEffect = 'copy';
        }
    });

    window.addEventListener('drop', (e) => {
        e.preventDefault();
        e.stopPropagation();
        if (e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files.length > 0) {
            const file = e.dataTransfer.files[0];
            const validExts = ['.srt', '.vtt', '.ass', '.ssa', '.sub'];
            const lower = (file.name || '').toLowerCase();
            if (validExts.some(ext => lower.endsWith(ext))) {
                if (file.path) {
                    send('loadLocalSubtitleFile', file.path);
                }
            }
        }
    });

    window.addEventListener('resize', () => {
        if (!document.body.classList.contains('hidden-controls')) {
            if (typeof updateSubtitleOffset === 'function') {
                updateSubtitleOffset(true);
            }
        }
    });

    // Ready
    let _uiReadyDispatched = false;
    let _readyRetryInterval = null;
    function signalPresentationReady() {
        const artwork = window.initialProbingArtwork;
        const hasLocalCandidate = urls => urls?.some(url => url.startsWith('file:'));
        const expectBackdrop = Boolean(artwork?.bakedBackdropUri?.startsWith('file:')) || hasLocalCandidate(artwork?.backdropCandidates);
        const deadline = performance.now() + 450;
        function afterLayout() {
            // Each candidate already has a decode timeout. Resolve the logo or its text fallback
            // before revealing the native window, including when the first candidate is remote.
            const logoReady = !document.getElementById('linkProbingHero').classList.contains('logo-pending');
            const backdropReady = !expectBackdrop || document.getElementById('linkProbingBackdrop').classList.contains('loaded');
            if ((logoReady && backdropReady) || performance.now() >= deadline) {
                requestAnimationFrame(() => send('presentation_ready'));
            } else {
                requestAnimationFrame(afterLayout);
            }
        }
        requestAnimationFrame(afterLayout);
    }
    const isElementDisplayed = (el) => Boolean(el && el.style && el.style.display && el.style.display !== 'none');
    const isPlayerOverlayActive = () => {
        const body = document.body;
        if (!body) return true;
        if (body.classList.contains('keyboard-seeking') || body.classList.contains('audio-mode-active')) {
            return true;
        }
        const pOvl = document.getElementById('linkProbingOverlay');
        if (pOvl && (pOvl.classList.contains('active') || pOvl.classList.contains('dismissing'))) return true;
        const lc = document.getElementById('loadingContainer');
        if (lc && lc.classList.contains('show')) return true;
        const ovl = document.getElementById('overlay');
        if (ovl && !ovl.classList.contains('hide-main-ui') && !ovl.classList.contains('hidden-controls') &&
            ovl.style.display !== 'none' && ovl.style.opacity !== '0') {
            return true;
        }
        const fb = document.getElementById('actionFeedback');
        if (fb && fb.classList.contains('animate')) return true;
        if (document.getElementById('volumeOsd')?.classList.contains('show') ||
            document.getElementById('holdSpeedHud')?.classList.contains('show') ||
            document.getElementById('playerHudToast')?.classList.contains('visible')) return true;
        const toastOvl = document.getElementById('toastOverlay');
        if (toastOvl && toastOvl.children && toastOvl.children.length > 0) return true;
        if (isElementDisplayed(document.getElementById('skipBtn'))) return true;
        const pauseOvl = document.getElementById('pauseInfoOverlay');
        const pauseBackdrop = document.getElementById('pauseBackdrop');
        const pauseCast = document.getElementById('pauseInfoCast');
        const castShowcase = document.getElementById('pauseCastShowcase');
        if ((pauseOvl && pauseOvl.classList.contains('visible')) ||
            (pauseBackdrop && pauseBackdrop.classList.contains('visible')) ||
            (pauseCast && pauseCast.classList.contains('visible')) ||
            (castShowcase && castShowcase.classList.contains('active'))) {
            return true;
        }
        const adv = document.getElementById('maturityAdvisoryBanner');
        if (adv && adv.classList.contains('active')) return true;
        const statsOvl = document.getElementById('statsOverlay');
        if (statsOvl && statsOvl.classList.contains('show')) return true;
        const pipOvl = document.getElementById('pipOverlay');
        if (pipOvl && pipOvl.classList.contains('controls-visible')) return true;
        if (typeof isMenuOpen !== 'undefined' && isMenuOpen) return true;
        const panelIds = ['episodesPanel', 'chaptersPanel', 'qualityServerPopover', 'audioSubsPopover', 'subsPanel', 'settingsPanel', 'speedPanel', 'aspectPanel'];
        for (let i = 0; i < panelIds.length; i++) {
            const p = document.getElementById(panelIds[i]);
            if (p && p.classList.contains('open')) return true;
        }
        if (isElementDisplayed(document.getElementById('resumeOverlay')) ||
            isElementDisplayed(document.getElementById('videoEndedOverlay')) ||
            isElementDisplayed(document.getElementById('inactivityOverlay')) ||
            isElementDisplayed(document.getElementById('contextMenuOverlay')) ||
            isElementDisplayed(document.getElementById('shortcutsModalOverlay')) ||
            isElementDisplayed(document.getElementById('pauseInfoModalOverlay')) ||
            isElementDisplayed(document.getElementById('subSearchSuggestionsPopover')) ||
            isElementDisplayed(document.getElementById('customLangPopover'))) {
            return true;
        }
        return false;
    };
    window.__isPlayerOverlayActive = isPlayerOverlayActive;

    if (window.__cs3SnapshotOverlayMode && document.documentElement) {
        document.documentElement.classList.add('cs3-linux-snapshot-mode');
    } else if (window.__cs3TrackOverlayActivity && document.documentElement) {
        document.documentElement.classList.add('cs3-linux-direct-mode');
    }

    let _lastSentOverlayActive = null;
    let _overlaySyncRaf = 0;
    let _overlayDirtyRaf = 0;
    const syncOverlayActivityNow = () => {
        _overlaySyncRaf = 0;
        if (!window.__cs3TrackOverlayActivity || !_uiReadyDispatched) return;
        const nextActive = isPlayerOverlayActive();
        if (nextActive !== _lastSentOverlayActive) {
            _lastSentOverlayActive = nextActive;
            send('overlay_active', nextActive ? 'true' : 'false');
        }
    };
    const scheduleOverlayActivitySync = () => {
        if (!window.__cs3TrackOverlayActivity || !_uiReadyDispatched) return;
        if (_overlaySyncRaf) return;
        const raf = typeof requestAnimationFrame === 'function' ? requestAnimationFrame : (fn => setTimeout(fn, 0));
        _overlaySyncRaf = raf(syncOverlayActivityNow);
    };
    const scheduleOverlayDirty = () => {
        if (!window.__cs3SnapshotOverlayMode || !_uiReadyDispatched) return;
        if (_overlayDirtyRaf) return;
        const raf = typeof requestAnimationFrame === 'function' ? requestAnimationFrame : (fn => setTimeout(fn, 0));
        _overlayDirtyRaf = raf(() => {
            _overlayDirtyRaf = 0;
            if (!window.__cs3TrackOverlayActivity || !_uiReadyDispatched) return;
            send('overlay_dirty');
        });
    };
    window.__syncOverlayActivity = syncOverlayActivityNow;

    if (typeof MutationObserver === 'function' && document.body) {
        const _ignoredSyncIds = new Set([
            'seekProgress', 'seekFill', 'seekBuffer', 'seekBar', 'seekHover',
            'curTime', 'totTime', 'timeElapsed', 'timeDuration', 'timeDisplay', 'pipTimeDisplay',
            'pipProgressFill', 'pipBufferFill', 'pipSeekThumb',
            'pauseElapsed', 'volFill', 'probingWaveFill', 'audioScrubProgress',
            'p2pPreloadFill', 'p2pHudSpeed'
        ]);
        const _ovlObserver = new MutationObserver((mutations) => {
            if (!window.__cs3TrackOverlayActivity || !_uiReadyDispatched) return;
            for (let i = 0; i < mutations.length; i++) {
                if (mutations[i].target === document.body) {
                    syncCursorState();
                }
            }
            if (!window.__cs3SnapshotOverlayMode) return;
            for (let i = 0; i < mutations.length; i++) {
                const tid = mutations[i].target && mutations[i].target.id;
                if (!tid || !_ignoredSyncIds.has(tid)) {
                    scheduleOverlayActivitySync();
                    scheduleOverlayDirty();
                    return;
                }
            }
        });
        _ovlObserver.observe(document.body, {
            subtree: Boolean(window.__cs3SnapshotOverlayMode),
            childList: true,
            attributes: true,
            attributeFilter: ['class', 'style']
        });
    }
    if (window.__cs3SnapshotOverlayMode && typeof document.addEventListener === 'function') {
        const onVisualWake = () => scheduleOverlayDirty();
        ['transitionrun', 'transitionend', 'scroll', 'input', 'load'].forEach((evt) => {
            document.addEventListener(evt, onVisualWake, { passive: true, capture: true });
        });
    }

    const notifyReady = () => {
        if (_uiReadyDispatched) return;
        if (window.chrome && window.chrome.webview) {
            _uiReadyDispatched = true;
            send('ui_ready');
            syncOverlayActivityNow();
            syncCursorState();
            signalPresentationReady();
            if (_readyRetryInterval) {
                clearInterval(_readyRetryInterval);
                _readyRetryInterval = null;
            }
        } else {
            send('ui_ready');
        }
    };

    if (window.chrome && window.chrome.webview) {
        if (!window._msgListenerAttached) {
            window._msgListenerAttached = true;
            window.chrome.webview.addEventListener('message', e => {
                handleMessage(e.data);
            });
        }
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', notifyReady);
    } else {
        notifyReady();
    }

    // Safety fallback: only retry until WebView bridge is available and ui_ready has been delivered
    if (!_uiReadyDispatched) {
        let _readyRetryCount = 0;
        _readyRetryInterval = setInterval(() => {
            _readyRetryCount++;
            if (_uiReadyDispatched || _readyRetryCount > 20) {
                clearInterval(_readyRetryInterval);
                _readyRetryInterval = null;
                return;
            }
            if (window.chrome && window.chrome.webview) {
                if (!window._msgListenerAttached) {
                    window._msgListenerAttached = true;
                    window.chrome.webview.addEventListener('message', e => {
                        handleMessage(e.data);
                    });
                }
                notifyReady();
            }
        }, 250);
    }
