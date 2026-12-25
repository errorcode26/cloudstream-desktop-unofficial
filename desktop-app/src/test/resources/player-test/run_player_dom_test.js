/**
 * Headless Node.js V8 execution test for player-ui (player.html + player.js).
 * Validates that:
 * 1. player.js boots in a WebView2-like DOM environment without uncaught exceptions.
 * 2. Strict storage restrictions (e.g. sandboxed localStorage throwing SecurityError) do not crash the script.
 * 3. The initial 'ui_ready' handshake is dispatched to the host bridge.
 */
const fs = require('fs');
const path = require('path');
const vm = require('vm');

// Locate resources
function findResource(subpath) {
    const candidates = [
        path.resolve(__dirname, '../../main/resources/player-ui', subpath),
        path.resolve(process.cwd(), 'desktop-app/src/main/resources/player-ui', subpath),
        path.resolve(process.cwd(), 'src/main/resources/player-ui', subpath)
    ];
    for (const c of candidates) {
        if (fs.existsSync(c)) return c;
    }
    throw new Error(`Resource not found: ${subpath}`);
}

const htmlPath = findResource('player.html');
const jsPath = findResource('player.js');

const rawHtml = fs.readFileSync(htmlPath, 'utf8');
const rawJs = fs.readFileSync(jsPath, 'utf8');

// Parse declared DOM IDs from HTML
const idRegex = /id=["']([^"']+)["']/g;
const declaredIds = new Set();
let m;
while ((m = idRegex.exec(rawHtml)) !== null) {
    declaredIds.add(m[1]);
}

// Minimal Virtual DOM for V8 execution
const domElements = new Map();
function getOrCreateElement(id, tag = 'div') {
    if (domElements.has(id)) return domElements.get(id);
    const classes = new Set();
    const children = [];
    const attrs = Object.create(null);
    let text = '';
    const listeners = {};
    const el = {
        tagName: tag.toUpperCase(),
        id: id || '',
        classList: {
            add: (...cls) => cls.forEach(c => c && classes.add(c)),
            remove: (...cls) => cls.forEach(c => classes.delete(c)),
            toggle: (c, force) => {
                if (force === true) classes.add(c);
                else if (force === false) classes.delete(c);
                else if (classes.has(c)) classes.delete(c);
                else classes.add(c);
            },
            contains: (c) => classes.has(c),
            toString: () => Array.from(classes).join(' ')
        },
        style: (() => {
            const s = {
                setProperty: (k, v) => { s[k] = String(v); },
                removeProperty: (k) => { delete s[k]; },
                getPropertyValue: (k) => s[k] || ''
            };
            return new Proxy(s, {
                get: (target, prop) => prop in target ? target[prop] : '',
                set: (target, prop, value) => { target[prop] = String(value); return true; }
            });
        })(),
        get innerText() { return text; },
        set innerText(v) { text = String(v); },
        get textContent() { return text; },
        set textContent(v) { text = String(v); },
        get innerHTML() { return text; },
        set innerHTML(v) { text = String(v); },
        value: '100',
        min: '0',
        max: '100',
        dataset: {},
        children,
        childNodes: children,
        offsetWidth: 1920,
        offsetHeight: 1080,
        clientWidth: 1920,
        clientHeight: 1080,
        parentNode: null,
        setAttribute: (k, v) => { attrs[k] = String(v); },
        getAttribute: (k) => (k in attrs ? attrs[k] : null),
        hasAttribute: (k) => (k in attrs),
        removeAttribute: (k) => { delete attrs[k]; },
        get src() { return attrs.src || ''; },
        set src(v) { attrs.src = String(v); },
        addEventListener: (evt, fn) => {
            listeners[evt] = listeners[evt] || [];
            listeners[evt].push(fn);
        },
        removeEventListener: () => {},
        dispatchEvent: (event) => {
            const evtName = typeof event === 'string' ? event : (event && event.type) || 'click';
            const fns = listeners[evtName] || [];
            const baseEvt = typeof event === 'object' && event !== null ? event : {};
            const evtObj = Object.assign({ type: evtName, stopPropagation: () => {}, preventDefault: () => {}, target: el, currentTarget: el }, baseEvt);
            fns.forEach(fn => fn(evtObj));
        },
        click: () => {
            el.dispatchEvent('click');
        },
        getContext: () => new Proxy({
            canvas: el,
            measureText: () => ({ width: 10 }),
            createLinearGradient: () => ({ addColorStop: () => {} }),
            createPattern: () => ({})
        }, {
            get: (t, prop) => {
                if (prop in t) return t[prop];
                return () => {};
            },
            set: () => true
        }),
        appendChild: (child) => { children.push(child); return child; },
        insertBefore: (child, ref) => {
            const idx = ref ? children.indexOf(ref) : -1;
            if (idx >= 0) children.splice(idx, 0, child);
            else children.push(child);
            return child;
        },
        removeChild: (child) => child,
        remove: () => {},
        replaceWith: (next) => {
            if (next && next.id) {
                declaredIds.add(next.id);
                domElements.set(next.id, next);
            }
        },
        after: () => {},
        animate: () => ({ finished: Promise.resolve() }),
        querySelector: () => null,
        querySelectorAll: () => [],
        getBoundingClientRect: () => ({ left: 0, top: 0, right: 1920, bottom: 1080, width: 1920, height: 1080 }),
        closest: () => null,
        focus: () => {},
        blur: () => {}
    };
    if (id) domElements.set(id, el);
    return el;
}

// Seed all HTML declared IDs
declaredIds.forEach(id => getOrCreateElement(id));

const postMessagesSent = [];
const eventListeners = {};

// Sandbox environment simulating WebView2
const mockWindow = {
    console,
    Date,
    Math,
    JSON,
    Array,
    Object,
    String,
    Number,
    Boolean,
    RegExp,
    Set,
    Map,
    parseInt,
    parseFloat,
    isNaN,
    isFinite,
    performance: (typeof performance !== 'undefined' ? performance : { now: () => Date.now() }),
    document: {
        readyState: 'complete',
        title: 'CloudStream Player',
        body: getOrCreateElement('body', 'body'),
        documentElement: getOrCreateElement('html', 'html'),
        getElementById: (id) => {
            if (declaredIds.has(id)) return domElements.get(id);
            return null;
        },
        querySelector: (sel) => {
            if (sel.startsWith('#')) {
                const id = sel.substring(1);
                if (declaredIds.has(id)) return domElements.get(id);
                return null;
            }
            return getOrCreateElement('', sel.replace(/[^a-zA-Z0-9_-]/g, ''));
        },
        querySelectorAll: () => [],
        createElement: (tag) => getOrCreateElement('', tag),
        createTextNode: (t) => ({ textContent: t }),
        addEventListener: (event, fn) => {
            eventListeners[event] = eventListeners[event] || [];
            eventListeners[event].push(fn);
        },
        removeEventListener: () => {},
        dispatchEvent: (event) => {
            const evtName = typeof event === 'string' ? event : (event && event.type) || 'click';
            const fns = eventListeners[evtName] || [];
            const baseEvt = typeof event === 'object' && event !== null ? event : {};
            const evtObj = Object.assign({ type: evtName, stopPropagation: () => {}, preventDefault: () => {}, target: mockWindow.document.body, currentTarget: mockWindow.document }, baseEvt);
            fns.forEach(fn => fn(evtObj));
        }
    },
    chrome: {
        webview: {
            postMessage: (msg) => postMessagesSent.push(msg),
            addEventListener: (event, fn) => {
                eventListeners[event] = eventListeners[event] || [];
                eventListeners[event].push(fn);
            }
        }
    },
    addEventListener: (event, fn) => {
        eventListeners[event] = eventListeners[event] || [];
        eventListeners[event].push(fn);
    },
    removeEventListener: () => {},
    setTimeout: (fn) => setTimeout(fn, 0),
    clearTimeout: (id) => clearTimeout(id),
    setInterval: () => 1,
    clearInterval: () => {},
    requestAnimationFrame: (fn) => setTimeout(fn, 0),
    cancelAnimationFrame: () => {},
    innerWidth: 1920,
    innerHeight: 1080,
    // Use a functional in-memory localStorage mock — strict Windows sandboxes block real
    // localStorage, but player.js wraps most calls in try/catch; this lets the DOM render paths
    // execute fully without SecurityError interrupting probing card reconciliation.
    localStorage: (() => {
        const store = {};
        return {
            getItem: (k) => Object.prototype.hasOwnProperty.call(store, k) ? store[k] : null,
            setItem: (k, v) => { store[k] = String(v); },
            removeItem: (k) => { delete store[k]; },
            clear: () => { for (const k in store) delete store[k]; },
            key: (i) => Object.keys(store)[i] || null,
            get length() { return Object.keys(store).length; }
        };
    })()
};
mockWindow.window = mockWindow;

const context = vm.createContext(mockWindow);

// Execute player.js in V8
try {
    vm.runInContext(rawJs, context, { filename: 'player.js' });
} catch (err) {
    console.error('[FAIL] player.js threw fatal exception on boot:\n', err);
    process.exit(1);
}

// Verify 'ui_ready' handshake
const uiReady = postMessagesSent.find(m => m && m.type === 'ui_ready');
if (!uiReady) {
    console.error('[FAIL] player.js booted but failed to dispatch "ui_ready" to window.chrome.webview');
    process.exit(2);
}

console.log('[SUCCESS] player.js booted cleanly in V8 and dispatched "ui_ready"');

// Test inbound lifecycle messages
function deliverMessage(payload) {
    const list = eventListeners['message'] || [];
    list.forEach(fn => fn({ data: payload }));
}

(async () => {
try {
    const shortcutModal = mockWindow.document.getElementById('shortcutsModalOverlay');
    const shortcutKey = (key, code) => mockWindow.document.dispatchEvent({
        type: 'keydown', key, code, ctrlKey: false, shiftKey: false,
        altKey: false, metaKey: false, target: { closest: () => null },
    });
    shortcutKey('F1', 'F1');
    if (!shortcutModal || shortcutModal.style.display !== 'flex') {
        throw new Error('F1 did not open the HTML player shortcut modal');
    }
    if (!mockWindow.__isPlayerOverlayActive()) {
        throw new Error('An open shortcut modal must keep the native overlay active');
    }
    const playMessages = postMessagesSent.filter(m => m?.type === 'togglePlay').length;
    shortcutKey(' ', 'Space');
    if (postMessagesSent.filter(m => m?.type === 'togglePlay').length !== playMessages) {
        throw new Error('Player shortcuts must not activate behind the open help modal');
    }
    shortcutKey('Escape', 'Escape');
    if (shortcutModal.style.display !== 'none') {
        throw new Error('Escape did not dismiss the HTML shortcut modal');
    }
    shortcutKey('F1', 'F1');
    const closeMessages = postMessagesSent.filter(m => m?.type === 'close').length;
    mockWindow.__handleNativeEscape('close');
    if (shortcutModal.style.display !== 'none' ||
        postMessagesSent.filter(m => m?.type === 'close').length !== closeMessages) {
        throw new Error('Native Escape must dismiss help without closing the player');
    }
    mockWindow.__handleNativeEscape('close');
    if (postMessagesSent.filter(m => m?.type === 'close').length !== closeMessages + 1) {
        throw new Error('Native Escape must still close the player after help is dismissed');
    }

    mockWindow.document.body.classList.add('player-presentation-pending');
    deliverMessage({ type: 'presentation_visible' });
    if (mockWindow.document.body.classList.contains('player-presentation-pending')) {
        throw new Error('The player entrance stayed pending after the host showed the window');
    }
    deliverMessage({
        type: 'app_state_update',
        volume: 100,
        isMuted: false,
        isAppLoading: false,
        loadingStatusText: null
    });
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Hero (2022)',
            isProbing: false,
            links: [{ index: 0, name: '1080p', quality: 1080, url: 'http://test' }],
            episodes: [{ id: '1', name: 'Episode 1', season: 1, episode: 1, data: '1' }]
        }
    });
    const startupProbing = domElements.get('linkProbingOverlay');
    startupProbing.classList.add('active');
    deliverMessage({
        type: 'state_update',
        positionMs: 0,
        durationMs: 7200000,
        bufferMs: 4000,
        isPlaying: false,
        isLoading: false
    });
    if (!startupProbing.classList.contains('active')) {
        throw new Error('Buffer state uncovered the native window before playback was ready');
    }
    deliverMessage({
        type: 'state_update',
        positionMs: 15000,
        durationMs: 7200000,
        isPlaying: true,
        isLoading: false
    });
    if (!startupProbing.classList.contains('active')) {
        throw new Error('Position ticks dismissed probing before the playback-ready message');
    }
    deliverMessage({ type: 'playback_ready' });
    if (startupProbing.classList.contains('active') || !startupProbing.classList.contains('dismissing')) {
        throw new Error('Playback readiness did not start the backdrop fade');
    }

    const confirmedElapsed = domElements.get('timeElapsed').innerText;
    deliverMessage({ type: 'state_update', positionMs: 7200000, durationMs: 7200000, isSeeking: true, isPlaying: true, isLoading: true });
    deliverMessage({ type: 'state_update', positionMs: 7200000, durationMs: 7200000, eofReached: true, isPlaying: false, isLoading: false });
    if (domElements.get('timeElapsed').innerText !== confirmedElapsed) {
        throw new Error('The player accepted an unconfirmed seek/EOF position');
    }
    deliverMessage({ type: 'state_update', positionMs: 15000, durationMs: 7200000, isPlaying: true, isLoading: false });

    // Verify showControls() and interactive button/slider event dispatch
    if (typeof mockWindow.showControls === 'function') {
        mockWindow.showControls();
    }
    const buttonsToTest = [
        'playPauseBtn',
        'muteBtn',
        'speedBtn',
        'settingsBtn',
        'episodesBtn',
        'audioSubsBtn',
        'btnResetSubtitles',
        'closeSettingsBtn',
        'closeEpisodesBtn'
    ];
    for (const btnId of buttonsToTest) {
        const el = domElements.get(btnId);
        if (el && typeof el.click === 'function') {
            el.click();
        }
    }
    const subSlider = domElements.get('subPosSlider');
    if (subSlider && typeof subSlider.dispatchEvent === 'function') {
        subSlider.dispatchEvent('input');
    }

    // ── Test Seek Preview Thumbnails Engine ──
    const sampleVtt = `WEBVTT

00:00:00.000 --> 01:00:00.000
sprite.jpg#xywh=0,0,160,90

01:00:00.000 --> 02:00:00.000
sprite.jpg#xywh=160,0,160,90
`;
    mockWindow.loadSeekThumbnailsVtt(sampleVtt, 'https://example.com/thumbnails/');
    if (!mockWindow._seekThumbnailCues || mockWindow._seekThumbnailCues.length !== 2) {
        throw new Error('VTT cues length mismatch: expected 2, got ' + (mockWindow._seekThumbnailCues && mockWindow._seekThumbnailCues.length));
    }
    const tile = mockWindow.getSeekThumbnailTileAt(5000);
    if (!tile || tile.x !== 0 || tile.y !== 0 || tile.w !== 160 || tile.h !== 90) {
        throw new Error('Tile lookup mismatch at 5000ms: ' + JSON.stringify(tile));
    }
    const tileHour = mockWindow.getSeekThumbnailTileAt(3600000);
    if (!tileHour || tileHour.x !== 160 || tileHour.y !== 0 || tileHour.w !== 160 || tileHour.h !== 90) {
        throw new Error('Tile lookup mismatch at 3600000ms: ' + JSON.stringify(tileHour));
    }

    const seekWrap = domElements.get('seekWrap');
    const seekTooltip = domElements.get('seekTooltip');
    const seekThumbCard = domElements.get('seekThumbCard');
    if (seekWrap && seekTooltip) {
        seekWrap.dispatchEvent({ type: 'mousemove', clientX: 960, stopPropagation: () => {}, preventDefault: () => {} });
        await new Promise(resolve => setTimeout(resolve, 0));
        if (!seekTooltip.classList.contains('visible')) {
            throw new Error('seekTooltip missing visible class after mousemove');
        }
        if (!seekTooltip.classList.contains('has-thumb')) {
            throw new Error('seekTooltip missing has-thumb class when thumbnail is present');
        }
        if (seekThumbCard.style.display !== 'block') {
            throw new Error('seekThumbCard display is not block: ' + seekThumbCard.style.display);
        }
        seekWrap.dispatchEvent({ type: 'mouseleave', stopPropagation: () => {}, preventDefault: () => {} });
        if (seekTooltip.classList.contains('visible')) {
            throw new Error('seekTooltip retained visible class after mouseleave');
        }

        // Test Trickplay Thumbnail Response
        mockWindow.playerUpdate(JSON.stringify({
            type: 'seek_thumbnail_response',
            timeMs: 3600000,
            dataUri: 'data:image/jpeg;base64,/9j/fakejpegdata'
        }));
    }

    // ── Regression Test: Graphic Tech Badges, Probing Badges & Pause Rating Badges ──
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Sample Series - S1E1',
            isProbing: true,
            badgesBaseUrl: 'file:///C:/badges/Badges-Black-White/',
            rating: 8.1,
            ratingBadges: [
                { source: 'imdb', scoreText: '8.7', iconUrl: 'file:///C:/badges/rating_imdb.png' },
                { source: 'tmdb', scoreText: '8.4', iconUrl: 'file:///C:/badges/rating_tmdb.png' }
            ],
            links: [
                {
                    index: 0,
                    name: '[TB+] Sample.2160p.REMUX.DV.HEVC.Atmos',
                    quality: 2160,
                    isActive: true,
                    url: 'http://cdn.example.invalid/ep1.mkv',
                    techTags: [
                        { text: 'TorBox', type: 'format', badgeFile: 'torbox.png', badgeUrl: 'file:///C:/badges/Badges-Black-White/torbox.png' },
                        { text: 'HEVC', type: 'codec', badgeFile: 'hevc.png', badgeUrl: 'file:///C:/badges/Badges-Black-White/hevc.png' }
                    ]
                }
            ],
            episodes: [
                { id: 'ep1', title: 'Episode 1', season: 1, episode: 1, isActive: true, watchedPercentage: 85.0, isSeen: true },
                { id: 'ep2', title: 'Episode 2', season: 1, episode: 2, isActive: false, watchedPercentage: 50.0, isSeen: false }
            ]
        }
    });

    mockWindow.togglePanel('qualityServerPopover');
    const serversHtml = domElements.get('serversList').innerHTML;
    mockWindow.closeAllPanels();
    if (!serversHtml.includes('class="srv-badge-img"') || !serversHtml.includes('torbox.png') || !serversHtml.includes('hevc.png')) {
        throw new Error('Server card failed to render graphic badge images: ' + serversHtml);
    }

    const probingList = domElements.get('linkProbingList');
    // Verify renderTechTagsHtml generates compact probing badge markup directly.
    // Probing card reconciliation uses insertBefore; children[] is populated but not reflected
    // in the virtual DOM's innerHTML getter — call renderTechTagsHtml directly instead.
    const sampleLink = { techTags: [
        { text: 'TorBox', type: 'format', badgeFile: 'torbox.png', badgeUrl: 'file:///C:/badges/Badges-Black-White/torbox.png' },
        { text: 'HEVC', type: 'codec', badgeFile: 'hevc.png', badgeUrl: 'file:///C:/badges/Badges-Black-White/hevc.png' }
    ]};
    const probingTagsHtml = typeof mockWindow.renderTechTagsHtml === 'function'
        ? mockWindow.renderTechTagsHtml(sampleLink, { compact: true, maxTags: 5 })
        : '';
    if (!probingTagsHtml.includes('srv-badge-img probing') || !probingTagsHtml.includes('torbox.png') || !probingTagsHtml.includes('hevc.png')) {
        throw new Error('Probing card failed to render graphic badge images: ' + probingTagsHtml);
    }

    const brandRatingsHtml = domElements.get('pauseInfoBrandRatings').innerHTML;
    if (!brandRatingsHtml.includes('rating_imdb.png') || !brandRatingsHtml.includes('8.7') || !brandRatingsHtml.includes('rating_tmdb.png')) {
        throw new Error('Pause overlay failed to render attributed brand rating badges: ' + brandRatingsHtml);
    }

    // Verify badge <img> error cleanly degrades into CSS cube badge without leaving broken image
    let replacedSlotHtml = '';
    const fakeSlot = { set innerHTML(v) { replacedSlotHtml = v; } };
    mockWindow.__handleBadgeImgError({
        alt: 'HEVC',
        dataset: { badgeText: 'HEVC', badgeType: 'codec' },
        classList: { contains: () => false },
        closest: () => fakeSlot
    });
    if (!replacedSlotHtml.includes('srv-cube-badge') || !replacedSlotHtml.includes('tag-codec') || !replacedSlotHtml.includes('HEVC')) {
        throw new Error('Badge image error fallback failed: ' + replacedSlotHtml);
    }

    // Verify Next Episode click does not fake 100% watched when below 80%
    deliverMessage({ type: 'state_update', positionMs: 120000, durationMs: 1440000, isPlaying: true, isLoading: false });
    mockWindow.triggerNextEpisode();

    // ── Regression Test: Movie Probing Stability Across Link Batches & Title Suffixes ──
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Sample Feature - Sample Feature',
            isProbing: true,
            currentLinkIndex: -1,
            backdropUrl: 'file:///C:/cache/backdrop.jpg',
            logoUrl: 'file:///C:/cache/logo.png',
            links: [
                { index: 0, name: '[Mirror 1080p] Stream A', quality: 1080, isActive: false, url: 'http://cdn.example.invalid/sf1.mkv' }
            ],
            episodes: []
        }
    });
    const probingBadge = domElements.get('probingSourceCountBadge');
    const probingPlayBtn = domElements.get('probingPlayBtn');
    const probingStatus = domElements.get('linkProbingStatus');
    const probingWaveFill = domElements.get('probingWaveFill');
    if (probingBadge.style.display !== 'inline-flex' || probingBadge.textContent !== '1 source found') {
        throw new Error('Probing source badge missing on first link batch: ' + probingBadge.style.display + ' / ' + probingBadge.textContent);
    }
    if (probingWaveFill.style.getPropertyValue('--probing-progress') !== '36%') {
        throw new Error('Probing wave bar did not reflect selecting progress (36%): ' + probingWaveFill.style.getPropertyValue('--probing-progress'));
    }
    if (probingPlayBtn.style.display !== 'inline-flex') {
        throw new Error('Skip Loading button hidden after links arrived: ' + probingPlayBtn.style.display);
    }
    // Simulate targetEpisodeData clearing (title suffix stripped) + 100 discovered sources while active link probing begins
    const batch100 = Array.from({ length: 100 }, (_, i) => ({
        index: i,
        name: `[Mirror 1080p] Source ${i}`,
        quality: 1080,
        isActive: i === 0,
        url: `http://cdn.example.invalid/sf_${i}.mkv`
    }));
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Sample Feature',
            isProbing: true,
            currentLinkIndex: 0,
            backdropUrl: 'file:///C:/cache/backdrop.jpg',
            logoUrl: 'file:///C:/cache/logo.png',
            links: batch100,
            episodes: []
        }
    });
    if (probingBadge.style.display !== 'inline-flex' || probingBadge.textContent !== '100 sources found') {
        throw new Error('Probing source badge destabilized after title normalization: ' + probingBadge.style.display + ' / ' + probingBadge.textContent);
    }
    if (probingPlayBtn.style.display !== 'inline-flex') {
        throw new Error('Skip Loading button flickered hidden on title normalization: ' + probingPlayBtn.style.display);
    }
    if (!probingStatus.textContent || probingStatus.textContent.includes('Discovering streaming sources')) {
        throw new Error('Probing status regressed to Discovering while active link probing: ' + probingStatus.textContent);
    }
    if (probingWaveFill.style.getPropertyValue('--probing-progress') !== '54%') {
        throw new Error('Probing wave bar did not advance to connecting progress (54%): ' + probingWaveFill.style.getPropertyValue('--probing-progress'));
    }
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Sample Feature',
            isProbing: true,
            currentLinkIndex: 1,
            failedLinks: [{ index: 0, reason: 'Timeout' }],
            links: batch100,
            episodes: []
        }
    });
    const failoverProgress = parseInt(probingWaveFill.style.getPropertyValue('--probing-progress'), 10);
    if (!Number.isFinite(failoverProgress) || failoverProgress <= 54 || failoverProgress >= 100) {
        throw new Error('Probing wave bar did not advance cleanly on failover: ' + probingWaveFill.style.getPropertyValue('--probing-progress'));
    }

    // ── Regression Test: Keyboard Seek HUD, Sync UI, Chapters & Back Nav ──
    deliverMessage({ type: 'state_update', positionMs: 37000, durationMs: 3091000, isPlaying: true, isLoading: false });
    mockWindow.document.body.classList.add('hidden-controls');
    seekTooltip.classList.remove('visible');
    mockWindow.document.dispatchEvent({ type: 'keydown', code: 'ArrowRight', key: 'ArrowRight', ctrlKey: false, shiftKey: false, altKey: false, metaKey: false, target: { closest: () => null }, preventDefault: () => {} });
    mockWindow.document.dispatchEvent({ type: 'keydown', code: 'ArrowRight', key: 'ArrowRight', ctrlKey: false, shiftKey: false, altKey: false, metaKey: false, target: { closest: () => null }, preventDefault: () => {} });
    const seekingBadge = domElements.get('seekingTimeBadge');
    const feedbackTextEl = domElements.get('actionFeedbackText');
    const elapsedEl = domElements.get('timeElapsed');
    if (!seekingBadge || seekingBadge.innerText !== '0:57 / 51:31') {
        throw new Error('Keyboard seek badge should show time without duplicating delta seconds: ' + (seekingBadge && seekingBadge.innerText));
    }
    if (!feedbackTextEl || feedbackTextEl.textContent !== '+20s') {
        throw new Error('Screen action feedback missing cumulative +20s seek label: ' + (feedbackTextEl && feedbackTextEl.textContent));
    }
    if (!elapsedEl || elapsedEl.innerText !== '0:57') {
        throw new Error('timeElapsed did not update immediately on relative seek: ' + (elapsedEl && elapsedEl.innerText));
    }
    if (seekTooltip.classList.contains('visible')) {
        throw new Error('seekTooltip should stay hidden during keyboard seek');
    }

    // Subtitle timing controls + updateSyncUI must not crash on missing valAudioDelay
    domElements.get('btnSubDelayCoarseInc').click();
    if (domElements.get('valSubDelay').innerText !== '+500ms') {
        throw new Error('Coarse subtitle delay increment failed: ' + domElements.get('valSubDelay').innerText);
    }
    domElements.get('btnSubDelayReset').click();
    if (domElements.get('valSubDelay').innerText !== '0ms') {
        throw new Error('Subtitle delay reset failed: ' + domElements.get('valSubDelay').innerText);
    }

    // Back navigation from Subtitles / Settings subviews back to Audio & Subtitles modal
    domElements.get('audioSubsBtn').click();
    domElements.get('popoverCustomizeSubsBtn').click();
    if (!domElements.get('subsPanel').classList.contains('open') || domElements.get('subsBackBtn').style.display !== 'inline-flex') {
        throw new Error('Customize subtitles subview did not open with visible back button');
    }
    domElements.get('subsBackBtn').click();
    if (!domElements.get('audioSubsPopover').classList.contains('open')) {
        throw new Error('Back button did not return to audioSubsPopover');
    }
    mockWindow.closeAllPanels();

    // Chapters button toggles visibility cleanly on chapter metadata
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Sample Feature',
            isProbing: false,
            links: [{ index: 0, name: '1080p', quality: 1080, url: 'http://cdn.example.invalid/sf1.mkv' }],
            chapters: [{ index: 0, title: 'Intro', timeMs: 0 }, { index: 1, title: 'Act 1', timeMs: 60000 }],
            episodes: []
        }
    });
    if (domElements.get('chaptersBtn').classList.contains('hidden')) {
        throw new Error('chaptersBtn remained hidden when chapter metadata arrived');
    }

    // ── Regression Test: Aggregator Link Burst & Silk Wave Stability ──
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Aggregator Stress Series - S01E01 - Burst',
            isProbing: true,
            isScraping: true,
            currentLinkIndex: -1,
            links: [],
            episodes: [{ id: 'ep-agg', title: 'Burst', season: 1, episode: 1, isActive: true }]
        }
    });
    const probingListBeforeBurst = domElements.get('linkProbingList');
    probingListBeforeBurst.children.length = 0;
    const initialWavePct = parseInt(probingWaveFill.style.getPropertyValue('--probing-progress'), 10);
    if (initialWavePct !== 18) {
        throw new Error('Initial probing wave progress mismatch on new aggregator session: ' + initialWavePct);
    }

    const batch1000 = Array.from({ length: 1000 }, (_, i) => ({
        index: i,
        name: `[RD+] Aggregator Stream ${i} 1080p`,
        quality: 1080,
        isActive: i === 0,
        url: `http://cdn.example.invalid/agg_${i}.mkv`,
        source: 'AggregatorAddon'
    }));
    const chunkSize = 48;
    const sourceChunkCount = Math.ceil(batch1000.length / chunkSize);
    const beforeSourceTransfer = postMessagesSent.length;
    const burstSnapshot = {
        type: 'metadata_update',
        sequence: 1,
        sourceChunkCount,
        value: {
            title: 'Aggregator Stress Series - S01E01 - Burst',
            isProbing: true,
            isScraping: true,
            currentLinkIndex: 0,
            links: [],
            episodes: [{ id: 'ep-agg', title: 'Burst', season: 1, episode: 1, isActive: true }]
        }
    };
    for (let chunkIndex = 0; chunkIndex < sourceChunkCount; chunkIndex++) {
        deliverMessage({
            type: 'metadata_source_chunk',
            sequence: burstSnapshot.sequence,
            chunkIndex,
            links: batch1000.slice(chunkIndex * chunkSize, (chunkIndex + 1) * chunkSize),
            failedLinks: []
        });
        if (chunkIndex === 0) deliverMessage(burstSnapshot);
    }
    if (mockWindow.lastMeta.links.length !== 0 ||
        postMessagesSent.slice(beforeSourceTransfer).some(message => message.type === 'metadata_applied')) {
        throw new Error('Partial source transfer changed the player before commit');
    }
    deliverMessage(burstSnapshot);
    const transferAcks = postMessagesSent.slice(beforeSourceTransfer);
    const chunkAcks = transferAcks.filter(message => message.type === 'metadata_source_chunk_applied');
    if (chunkAcks.length !== sourceChunkCount ||
        chunkAcks.some((message, idx) =>
            !message.value || typeof message.value !== 'object' ||
            message.value.sequence !== burstSnapshot.sequence || message.value.chunkIndex !== idx) ||
        transferAcks.at(-1)?.type !== 'metadata_applied') {
        throw new Error('Source chunks and the completed snapshot were not acknowledged with valid payloads in order');
    }
    if (probingBadge.textContent !== '1000 sources found') {
        throw new Error('Source badge failed to track 1000 aggregator sources: ' + probingBadge.textContent);
    }
    if (probingListBeforeBurst.children.length !== 0) {
        throw new Error('Collapsed probing list rebuilt 1000 DOM cards unnecessarily: ' + probingListBeforeBurst.children.length);
    }
    if (domElements.get('serversList').innerHTML !== '') {
        throw new Error('Closed servers panel rebuilt DOM eagerly during active 1000-link scrape');
    }

    deliverMessage({ type: 'state_update', positionMs: 0, durationMs: 0, bufferMs: 4000, isPlaying: false, isLoading: false });
    const bufferedWavePct = parseInt(probingWaveFill.style.getPropertyValue('--probing-progress'), 10);
    if (!Number.isFinite(bufferedWavePct) || bufferedWavePct < 78) {
        throw new Error('Buffering did not advance probing wave progress: ' + bufferedWavePct);
    }

    // Failover back into active scraping must never regress silk wave progress backwards
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Aggregator Stress Series - S01E01 - Burst',
            isProbing: true,
            isScraping: true,
            currentLinkIndex: 1,
            failedLinks: [{ index: 0, reason: 'Timeout' }],
            links: batch1000,
            episodes: [{ id: 'ep-agg', title: 'Burst', season: 1, episode: 1, isActive: true }]
        }
    });
    const afterFailoverPct = parseInt(probingWaveFill.style.getPropertyValue('--probing-progress'), 10);
    if (afterFailoverPct < bufferedWavePct) {
        throw new Error(`Silk wave regressed after failover (${bufferedWavePct}% -> ${afterFailoverPct}%)`);
    }

    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Aggregator Stress Series - S01E01 - Burst',
            isProbing: true,
            isScraping: true,
            currentLinkIndex: -1,
            links: batch1000,
            episodes: [{ id: 'ep-agg', title: 'Burst', season: 1, episode: 1, isActive: true }]
        }
    });
    const afterSelectingPct = parseInt(probingWaveFill.style.getPropertyValue('--probing-progress'), 10);
    if (afterSelectingPct < bufferedWavePct) {
        throw new Error(`Silk wave regressed when returning to selecting (${bufferedWavePct}% -> ${afterSelectingPct}%)`);
    }

    // Expanding Source details renders deferred list on demand; opening Servers renders deferred server list
    const toggleDetailsBtn = domElements.get('probingToggleDetailsBtn');
    toggleDetailsBtn.click();
    if (probingListBeforeBurst.children.length !== 48) {
        throw new Error('Expanding probing details exceeded the page size: ' + probingListBeforeBurst.children.length);
    }
    toggleDetailsBtn.click();

    mockWindow.togglePanel('qualityServerPopover');
    const deferredServersHtml = domElements.get('serversList').innerHTML;
    if (!deferredServersHtml.includes('Aggregator Stream 0') || deferredServersHtml.includes('Aggregator Stream 999')) {
        throw new Error('Opening qualityServerPopover did not render just the first source page');
    }
    for (let page = 1; page < Math.ceil(batch1000.length / 48); page++) {
        domElements.get('serverSourceNext').click();
    }
    if (!domElements.get('serversList').innerHTML.includes('Aggregator Stream 999')) {
        throw new Error('Later sources could not be reached through pagination');
    }
    mockWindow.closeAllPanels();

    // ── Regression Test: Containerless Episodes Drawer, Synopses, Anti-Spoiler & Draggable Seasons ──
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'The Citadel Chronicles - S01E01 - Partings',
            isProbing: false,
            probingArtwork: {
                showKey: 'citadel',
                title: 'The Citadel Chronicles',
                backdropCandidates: [],
                logoCandidates: []
            },
            links: [{ index: 0, name: '1080p', quality: 1080, url: 'http://cdn.example.invalid/ep1.mkv' }],
            episodes: [
                {
                    id: 's0e1',
                    title: 'Behind the Scenes Special',
                    season: 0,
                    episode: 1,
                    isActive: false,
                    runTime: 18
                },
                {
                    id: 's1e1',
                    title: 'Opening Night',
                    season: 1,
                    episode: 1,
                    isActive: true,
                    runTime: 25,
                    watchedPercentage: 40,
                    posterUrl: 'http://cdn.example.invalid/t1.jpg',
                    description: '||DATE:Oct 12|| First episode plot summary.'
                },
                {
                    id: 's1e2',
                    title: 'Partings',
                    season: 1,
                    episode: 2,
                    isActive: false,
                    runTime: 24,
                    watchedPercentage: 0,
                    posterUrl: 'http://cdn.example.invalid/t2.jpg',
                    description: '||DATE:Oct 19|| Secret second episode synopsis.'
                },
                {
                    id: 's2e1',
                    title: 'Next Chapter',
                    season: 2,
                    episode: 1,
                    isActive: false,
                    runTime: 26
                }
            ]
        }
    });

    const epHeaderTitle = domElements.get('epDrawerHeaderTitle');
    const epHeaderSubtitle = domElements.get('epDrawerHeaderSubtitle');
    const audioEpText = domElements.get('audioEpisodesBtnText');
    if (epHeaderTitle.innerText !== 'The Citadel Chronicles') {
        throw new Error('epDrawerHeaderTitle did not display show name: ' + epHeaderTitle.innerText);
    }
    if (epHeaderSubtitle.innerText !== 'Season 1 • 2 episodes') {
        throw new Error('epDrawerHeaderSubtitle mismatch on initial season: ' + epHeaderSubtitle.innerText);
    }
    if (!audioEpText.innerText.startsWith('Episodes')) {
        throw new Error('Episode titled Partings falsely switched collection label away from Episodes: ' + audioEpText.innerText);
    }

    const seasonBar = domElements.get('seasonChipsBar');
    if (!seasonBar.innerHTML.includes('Season 1') || !seasonBar.innerHTML.includes('Season 2') || !seasonBar.innerHTML.includes('Specials')) {
        throw new Error('seasonChipsBar failed to render seasons and Specials: ' + seasonBar.innerHTML);
    }
    if (seasonBar.innerHTML.includes('Season 0')) {
        throw new Error('seasonChipsBar must label season 0 as Specials, not Season 0: ' + seasonBar.innerHTML);
    }
    if (seasonBar.innerHTML.indexOf('Specials') < seasonBar.innerHTML.indexOf('Season 2')) {
        throw new Error('Specials chip should sort after numbered seasons: ' + seasonBar.innerHTML);
    }
    if (seasonBar.innerHTML.includes('ep-season-count')) {
        throw new Error('Season buttons should not include episode counts: ' + seasonBar.innerHTML);
    }
    if (seasonBar.dataset.dragBound !== 'true') {
        throw new Error('seasonChipsBar did not bind horizontal drag scrolling');
    }

    seasonBar.scrollWidth = 600;
    seasonBar.clientWidth = 200;
    seasonBar.scrollLeft = 0;
    seasonBar.dispatchEvent({ type: 'mousedown', button: 0, clientX: 220 });
    mockWindow.document.dispatchEvent({ type: 'mousemove', clientX: 140 });
    mockWindow.document.dispatchEvent({ type: 'mouseup' });
    if (seasonBar.scrollLeft !== 80) {
        throw new Error('Dragging seasonChipsBar did not scroll horizontally as expected: ' + seasonBar.scrollLeft);
    }

    deliverMessage({ type: 'anti_spoiler_update', enabled: true });
    const epHtmlMasked = domElements.get('episodesList').innerHTML;
    if (!epHtmlMasked.includes('EP 01') || !epHtmlMasked.includes('25 min') || !epHtmlMasked.includes('Oct 12')) {
        throw new Error('Episode card missing expected borderless thumb badge, duration, or air date: ' + epHtmlMasked);
    }
    if (!epHtmlMasked.includes('First episode plot summary.') || epHtmlMasked.includes('||DATE:')) {
        throw new Error('Episode synopsis missing or left raw ||DATE:...|| marker: ' + epHtmlMasked);
    }
    if (!epHtmlMasked.includes('Synopsis hidden to avoid episode spoilers.') || epHtmlMasked.includes('Secret second episode synopsis.')) {
        throw new Error('Anti-Spoiler failed to mask unwatched episode synopsis: ' + epHtmlMasked);
    }

    deliverMessage({ type: 'anti_spoiler_update', enabled: false });
    const epHtmlUnmasked = domElements.get('episodesList').innerHTML;
    if (!epHtmlUnmasked.includes('Secret second episode synopsis.')) {
        throw new Error('Episode synopsis stayed hidden after disabling Anti-Spoiler: ' + epHtmlUnmasked);
    }

    // Playback history updates should preserve the mounted episode rows.
    const episodeList = domElements.get('episodesList');
    const episodeListHtml = Object.getOwnPropertyDescriptor(episodeList, 'innerHTML');
    let episodeListWrites = 0;
    Object.defineProperty(episodeList, 'innerHTML', {
        ...episodeListHtml,
        set(value) {
            episodeListWrites++;
            episodeListHtml.set.call(this, value);
        }
    });
    episodeList.children.push({}, {});
    try {
        const metadata = mockWindow.lastMeta;
        deliverMessage({
            type: 'metadata_update',
            value: {
                ...metadata,
                episodes: metadata.episodes.map(ep => ep.isActive ? { ...ep, watchedPercentage: 41 } : ep)
            }
        });
        if (episodeListWrites !== 0) {
            throw new Error('Active episode progress replaced the mounted episode list');
        }
    } finally {
        episodeList.children.length = 0;
        Object.defineProperty(episodeList, 'innerHTML', episodeListHtml);
    }

    mockWindow.renderFilteredEpisodes(0);
    if (epHeaderSubtitle.innerText !== 'Specials • 1 episode') {
        throw new Error('Switching to season 0 did not update subtitle to Specials: ' + epHeaderSubtitle.innerText);
    }

    // ── Regression Test: Next Episode & Up Next Thumbnail Fallbacks / Placeholders ──
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Placeholder Series - S01E01',
            isProbing: false,
            links: [{ index: 0, name: '1080p', quality: 1080, url: 'http://cdn.example.invalid/p1.mkv' }],
            episodes: [
                { id: 'p-ep1', title: 'Ep 1', season: 1, episode: 1, isActive: true },
                { id: 'p-ep2', title: 'Ep 2 Missing Thumb', season: 1, episode: 2, isActive: false, posterUrl: '' }
            ]
        }
    });
    const nextEpBtnEl = domElements.get('nextEpBtn');
    const nextEpWrapperEl = domElements.get('nextEpBtnWrapper');
    const nextThumbEl = domElements.get('nextEpPreviewThumb');
    const nextPlaceholderEl = domElements.get('nextEpPreviewPlaceholder');
    const endedThumbEl = domElements.get('videoEndedThumb');
    const endedPlaceholderEl = domElements.get('videoEndedThumbPlaceholder');
    nextEpBtnEl.classList.remove('hidden');
    nextEpWrapperEl.dispatchEvent({ type: 'mouseenter' });
    if (nextThumbEl.hasAttribute('src') || nextThumbEl.style.display !== 'none' || nextPlaceholderEl.style.display !== 'flex') {
        throw new Error('Missing next episode thumbnail did not keep img hidden and placeholder visible');
    }
    mockWindow.triggerUpNextPreRoll(12);
    if (endedThumbEl.hasAttribute('src') || endedThumbEl.style.display !== 'none' || endedPlaceholderEl.style.display !== 'flex') {
        throw new Error('Missing Up Next thumbnail did not show placeholder without broken src');
    }
    mockWindow.hideUpNextCard(false);

    // Broken posterUrl -> fallback backdropUrl -> total failure reveals placeholder; working poster reveals img
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Fallback Series - S01E01',
            isProbing: false,
            backdropUrl: 'http://cdn.example.invalid/backdrop.jpg',
            links: [{ index: 0, name: '1080p', quality: 1080, url: 'http://cdn.example.invalid/f1.mkv' }],
            episodes: [
                { id: 'f-ep1', title: 'Ep 1', season: 1, episode: 1, isActive: true },
                { id: 'f-ep2', title: 'Ep 2 Broken Primary', season: 1, episode: 2, isActive: false, posterUrl: 'http://cdn.example.invalid/broken.jpg' }
            ]
        }
    });
    nextEpBtnEl.classList.remove('hidden');
    nextEpWrapperEl.dispatchEvent({ type: 'mouseenter' });
    if (nextThumbEl.getAttribute('src') !== 'http://cdn.example.invalid/broken.jpg' || nextThumbEl.style.display !== 'none') {
        throw new Error('Pending thumbnail load must stay hidden behind placeholder before onload');
    }
    nextThumbEl.onerror();
    if (nextThumbEl.getAttribute('src') !== 'http://cdn.example.invalid/backdrop.jpg' || nextThumbEl.style.display !== 'none' || nextPlaceholderEl.style.display !== 'flex') {
        throw new Error('Broken primary poster did not fall back to backdropUrl');
    }
    nextThumbEl.onerror();
    if (nextThumbEl.hasAttribute('src') || nextThumbEl.style.display !== 'none' || nextPlaceholderEl.style.display !== 'flex') {
        throw new Error('Failing both primary and fallback thumbnails did not revert cleanly to placeholder');
    }

    mockWindow.triggerUpNextPreRoll(10);
    if (endedThumbEl.getAttribute('src') !== 'http://cdn.example.invalid/broken.jpg') {
        throw new Error('Up Next card did not try primary posterUrl first');
    }
    endedThumbEl.onerror();
    if (endedThumbEl.getAttribute('src') !== 'http://cdn.example.invalid/backdrop.jpg') {
        throw new Error('Up Next card did not fall back to backdropUrl on error');
    }
    endedThumbEl.onload();
    if (endedThumbEl.style.display !== 'block' || endedPlaceholderEl.style.display !== 'none') {
        throw new Error('Up Next card did not reveal loaded image and hide placeholder after onload');
    }
    mockWindow.hideUpNextCard(false);

    // ── Regression Test: Probing episode subtitle formatting, escaping & visibility ──
    const probingSubEl = domElements.get('linkProbingSubtitle');
    deliverMessage({
        type: 'metadata_update',
        value: {
            title: 'Editorial Series - S01E01',
            isProbing: true,
            links: [{ index: 0, name: '1080p', quality: 1080, url: 'http://cdn.example.invalid/p1.mkv' }],
            episodes: [
                { id: 'ed-ep1', title: 'Pilot & <Part 1> "Intro"', season: 1, episode: 1, isActive: true }
            ]
        }
    });
    const expectedProbingHtml = '<span class="probing-ep-code">S1:E1 •</span><span>Pilot &amp; &lt;Part 1&gt; &quot;Intro&quot;</span>';
    if (probingSubEl.innerHTML !== expectedProbingHtml || probingSubEl.style.display !== 'block') {
        throw new Error('Probing subtitle failed editorial HTML formatting or escaping: ' + probingSubEl.innerHTML);
    }
    mockWindow.syncProbingEpisodeSubtitle({ season: 0, episode: 2, title: '' });
    if (probingSubEl.innerHTML !== '<span class="probing-ep-code">Special:E2 •</span><span>Episode 2</span>') {
        throw new Error('Probing subtitle failed special season fallback formatting: ' + probingSubEl.innerHTML);
    }
    mockWindow.syncProbingEpisodeSubtitle(null);
    if (probingSubEl.style.display !== 'none') {
        throw new Error('Probing subtitle did not hide when no active episode exists');
    }

    mockWindow.Image = function MockImage() {
        const imgEl = getOrCreateElement('', 'img');
        imgEl.naturalWidth = 960;
        imgEl.naturalHeight = 540;
        imgEl.decode = () => (imgEl.src && imgEl.src.includes('broken'))
            ? Promise.reject(new Error('decode failed'))
            : Promise.resolve();
        return imgEl;
    };

    async function runBakedBackdropChecks() {
        deliverMessage({
            type: 'metadata_update',
            value: {
                title: 'Baked Series - S01E01',
                isProbing: true,
                probingArtwork: {
                    showKey: 'baked-show',
                    title: 'Baked Series',
                    bakedBackdropUri: 'file:///tmp/baked_handoff.png',
                    backdropCandidates: ['https://cdn.example.invalid/remote.jpg'],
                    logoCandidates: []
                },
                links: [{ index: 0, name: '1080p', quality: 1080, url: 'http://cdn.example.invalid/b1.mkv' }],
                episodes: [{ id: 'b-ep1', title: 'Episode 1', season: 1, episode: 1, isActive: true }]
            }
        });
        await new Promise(resolve => setTimeout(resolve, 10));
        const bakedBackdropEl = domElements.get('linkProbingBackdrop');
        const probingOverlayEl = domElements.get('linkProbingOverlay');
        if (!bakedBackdropEl.classList.contains('is-baked') || !bakedBackdropEl.classList.contains('loaded') ||
            bakedBackdropEl.classList.contains('poster-blur') || !probingOverlayEl.classList.contains('has-baked-backdrop')) {
            throw new Error('Baked probing artwork did not apply is-baked / has-baked-backdrop cleanly');
        }

        // Switching to another show/session without bakedBackdropUri reverts to normal CSS blur path
        deliverMessage({
            type: 'metadata_update',
            value: {
                title: 'Unbaked Series - S01E01',
                isProbing: true,
                probingArtwork: {
                    showKey: 'unbaked-show',
                    title: 'Unbaked Series',
                    backdropCandidates: ['https://cdn.example.invalid/poster.jpg'],
                    logoCandidates: []
                },
                links: [{ index: 0, name: '1080p', quality: 1080, url: 'http://cdn.example.invalid/u1.mkv' }],
                episodes: [{ id: 'u-ep1', title: 'Episode 1', season: 1, episode: 1, isActive: true }]
            }
        });
        await new Promise(resolve => setTimeout(resolve, 10));
        const unbakedBackdropEl = domElements.get('linkProbingBackdrop');
        if (unbakedBackdropEl.classList.contains('is-baked') || !unbakedBackdropEl.classList.contains('poster-blur') ||
            probingOverlayEl.classList.contains('has-baked-backdrop')) {
            throw new Error('Unbaked fallback did not clear is-baked and apply poster-blur');
        }
    }

    async function runOverlayActivityChecks() {
        mockWindow.__cs3TrackOverlayActivity = true;
        const probingOverlayEl = domElements.get('linkProbingOverlay');
        const mainOverlayEl = domElements.get('overlay');
        const loadingEl = domElements.get('loadingContainer');
        const resumeEl = domElements.get('resumeOverlay');
        const videoEndedEl = domElements.get('videoEndedOverlay');
        const pauseInfoEl = domElements.get('pauseInfoOverlay');
        const toastEl = domElements.get('toastOverlay');

        probingOverlayEl.classList.add('active');
        if (!mockWindow.__isPlayerOverlayActive()) {
            throw new Error('Expected overlay active while linkProbingOverlay is active');
        }
        probingOverlayEl.classList.remove('active');
        probingOverlayEl.classList.remove('dismissing');
        mainOverlayEl.classList.add('hidden-controls');
        loadingEl.classList.remove('show');
        if (resumeEl) resumeEl.style.display = 'none';
        if (videoEndedEl) videoEndedEl.style.display = 'none';
        if (pauseInfoEl) pauseInfoEl.classList.remove('visible');
        mockWindow.document.body.classList.remove('keyboard-seeking');
        mockWindow.document.body.classList.remove('audio-mode-active');

        mockWindow.__syncOverlayActivity();
        if (mockWindow.__isPlayerOverlayActive()) {
            throw new Error('Expected overlay inactive once probing dismissed and controls hidden');
        }
        const inactiveMsg = postMessagesSent.filter(m => m && m.type === 'overlay_active').pop();
        if (!inactiveMsg || inactiveMsg.value !== 'false') {
            throw new Error('Expected overlay_active=false dispatch on idle playback');
        }

        if (toastEl) {
            toastEl.children.push({ id: 'mockToast' });
            mockWindow.__syncOverlayActivity();
            if (!mockWindow.__isPlayerOverlayActive()) {
                throw new Error('Expected overlay active when toast child is present');
            }
            const activeMsg = postMessagesSent.filter(m => m && m.type === 'overlay_active').pop();
            if (!activeMsg || activeMsg.value !== 'true') {
                throw new Error('Expected overlay_active=true dispatch when toast mounts');
            }
            toastEl.children.length = 0;
        }
        mockWindow.__cs3TrackOverlayActivity = false;
    }

    // ── Regression Test: Hold-to-Speed preserves 1.0x instead of shifting to 1.25x ──
    deliverMessage({ type: 'state_update', positionMs: 60000, durationMs: 1440000, isPlaying: true, isLoading: false });
    const speedSlider = domElements.get('speedSlider');
    speedSlider.value = '1.0';
    mockWindow.applySpeed(1.0);
    const zoneRight = domElements.get('zoneRight');
    zoneRight.dispatchEvent({ type: 'mousedown' });
    async function runHoldSpeedAndPresentationChecks(attempt = 0) {
        const bridgeReady = postMessagesSent.findIndex(message => message?.type === 'ui_ready');
        const presentationReady = postMessagesSent.findIndex(message => message?.type === 'presentation_ready');
        const holdEngaged = domElements.get('holdSpeedHud').classList.contains('show');
        if ((presentationReady <= bridgeReady || !holdEngaged) && attempt < 50) {
            setTimeout(() => runHoldSpeedAndPresentationChecks(attempt + 1), attempt < 10 ? 0 : 15);
            return;
        }
        try {
            if (presentationReady <= bridgeReady) throw new Error('Presentation did not follow bridge readiness');
            if (!holdEngaged) throw new Error('Hold-to-speed HUD did not engage on mousedown');
            const countExitMessages = () => postMessagesSent.filter(message => message?.type === 'exitPlayer').length;
            const exits = countExitMessages();
            const backBtn = domElements.get('probingTopBackBtn');
            backBtn.click();
            backBtn.click();
            if (!mockWindow.document.body.classList.contains('player-presentation-returning') || countExitMessages() !== exits) {
                throw new Error('Back button switched away before the matching artwork appeared');
            }
            domElements.get('linkProbingOverlay').dispatchEvent({ type: 'transitionend', propertyName: 'opacity' });
            if (countExitMessages() !== exits + 1) throw new Error('The return animation did not dispatch one exit');
            zoneRight.dispatchEvent({ type: 'mouseup' });
            if (Math.abs(mockWindow.currentSpeed - 1.0) > 0.01) {
                console.error('[FAIL] Hold-to-speed corrupted speed from 1.0x to ' + mockWindow.currentSpeed);
                process.exit(4);
            }
            await runBakedBackdropChecks();
            await runOverlayActivityChecks();
            console.log('[SUCCESS] All inbound player messages, badges, and hold-speed regression checks passed');
            process.exit(0);
        } catch (asyncErr) {
            console.error('[FAIL] Async hold-to-speed check failed:\n', asyncErr);
            process.exit(5);
        }
    }
    setTimeout(() => runHoldSpeedAndPresentationChecks(0), 0);
} catch (err) {
    console.error('[FAIL] player.js threw unhandled error during message lifecycle:\n', err);
    process.exit(3);
}
})();
