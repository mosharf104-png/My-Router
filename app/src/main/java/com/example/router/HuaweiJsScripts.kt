package com.example.router

/**
 * Same-origin JavaScript helpers for interacting with the Huawei DN8245V-56 (WE Egypt 2024) web console.
 * Supports main document and same-origin iframes/frames across firmware revisions.
 * All dynamic user inputs are ALWAYS encoded with RouterSecurityHelper.quoteForJs(...).
 * No credentials are ever returned to or logged by these scripts.
 */
object HuaweiJsScripts {

    private const val SHARED_DOM_HELPERS = """
        function __gatherDocs(win, out, depth) {
            if (!win || depth > 3) return;
            try {
                var d = win.document;
                if (d && out.indexOf(d) < 0) out.push(d);
                var frames = d ? d.querySelectorAll('iframe, frame') : [];
                for (var i = 0; i < frames.length; i++) {
                    try {
                        if (frames[i].contentWindow) __gatherDocs(frames[i].contentWindow, out, depth + 1);
                    } catch (_) {}
                }
            } catch (_) {}
        }
        function __gatherWins(win, out, depth) {
            if (!win || depth > 3) return;
            try {
                if (win.document && out.indexOf(win) < 0) out.push(win);
                var frames = win.document ? win.document.querySelectorAll('iframe, frame') : [];
                for (var i = 0; i < frames.length; i++) {
                    try {
                        if (frames[i].contentWindow) __gatherWins(frames[i].contentWindow, out, depth + 1);
                    } catch (_) {}
                }
            } catch (_) {}
        }
        function __isVisible(el, win) {
            if (!el) return false;
            var w = win || el.ownerDocument.defaultView || window;
            var style = w.getComputedStyle(el);
            if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
            var r = el.getBoundingClientRect();
            return r.width > 0 && r.height > 0;
        }
        function __setInputVal(el, win, val) {
            el.focus();
            var setter = Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype, 'value');
            if (setter && setter.set) {
                setter.set.call(el, val);
            } else {
                el.value = val;
            }
            el.dispatchEvent(new win.Event('input', { bubbles: true }));
            el.dispatchEvent(new win.Event('change', { bubbles: true }));
            el.dispatchEvent(new win.Event('blur', { bubbles: true }));
        }
        function __normMac(m) {
            return String(m || '').trim().toUpperCase().replace(/-/g, ':');
        }
        function __isBtnEnabled(btn, win) {
            if (!btn) return false;
            if (btn.disabled === true || btn.hasAttribute('disabled')) return false;
            var aria = (btn.getAttribute('aria-disabled') || '').toLowerCase();
            if (aria === 'true') return false;
            var w = win || btn.ownerDocument.defaultView || window;
            var st = w.getComputedStyle(btn);
            if (!st || st.display === 'none' || st.visibility === 'hidden' || st.pointerEvents === 'none') return false;
            return true;
        }
        function __redactText(s) {
            if (!s) return '';
            var out = String(s);
            out = out.replace(/(password|passwd|pwd|pass|psk|wpapsk|token|onttoken|x\.x_hw_token|cookie|authorization|secret|sessionid)=([^&\s"'\}\],]*)/gi, '$1=[REDACTED]');
            out = out.replace(/"(password|passwd|pwd|pass|psk|wpapsk|token|onttoken|cookie|authorization|secret)"\s*:\s*"[^"]*"/gi, '"$1":"[REDACTED]"');
            return out.substring(0, 1200);
        }
    """

    /**
     * Installs an idempotent XHR + fetch recorder across the main window and same-origin iframes.
     * Captures method, URL, redacted body, HTTP status, and redacted response preview and forwards
     * them to the native WeRouterRecorder @JavascriptInterface.
     */
    val INSTALL_COMMAND_RECORDER_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var wins = [];
                __gatherWins(window, wins, 0);
                function emit(kind, method, url, body, status, respText) {
                    try {
                        var urlStr = String(url || '');
                        if (window.WeRouterRecorder && typeof window.WeRouterRecorder.onNetworkEvent === 'function') {
                            window.WeRouterRecorder.onNetworkEvent(JSON.stringify({
                                kind: kind,
                                method: String(method || 'GET').toUpperCase(),
                                url: __redactText(urlStr),
                                body: __redactText(body || ''),
                                status: Number(status || 0),
                                responsePreview: __redactText(respText || ''),
                                timestampMs: Date.now()
                            }));
                        }
                        // Forward full untruncated payload ONLY for safe read-only telemetry endpoints
                        var uLow = urlStr.toLowerCase();
                        if (Number(status) === 200 && respText && respText.length > 10 &&
                            (uLow.indexOf('getlanuserdevinfo') >= 0 || uLow.indexOf('getwanlist') >= 0 || uLow.indexOf('getdslinfo') >= 0) &&
                            window.WeRouterRecorder && typeof window.WeRouterRecorder.onTelemetryResponse === 'function') {
                            window.WeRouterRecorder.onTelemetryResponse(urlStr, String(respText).substring(0, 120000));
                        }
                    } catch (_) {}
                }
                for (var i = 0; i < wins.length; i++) {
                    var w = wins[i];
                    if (w.__weRecorderInstalled) continue;
                    w.__weRecorderInstalled = true;
                    try {
                        var origOpen = w.XMLHttpRequest.prototype.open;
                        var origSend = w.XMLHttpRequest.prototype.send;
                        w.XMLHttpRequest.prototype.open = function(method, url) {
                            this.__weMethod = method;
                            this.__weUrl = url;
                            return origOpen.apply(this, arguments);
                        };
                        w.XMLHttpRequest.prototype.send = function(body) {
                            var self = this;
                            self.__weBody = (typeof body === 'string') ? body : (body ? String(body) : '');
                            self.addEventListener('loadend', function() {
                                var txt = '';
                                try { txt = typeof self.responseText === 'string' ? self.responseText : ''; } catch (_) {}
                                emit('xhr', self.__weMethod, self.__weUrl, self.__weBody, self.status, txt);
                            });
                            return origSend.apply(this, arguments);
                        };
                    } catch (_) {}
                    try {
                        if (typeof w.fetch === 'function') {
                            var origFetch = w.fetch;
                            w.fetch = function(input, init) {
                                var url = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                                var method = (init && init.method) ? init.method : (input && input.method ? input.method : 'GET');
                                var body = (init && init.body) ? String(init.body) : '';
                                return origFetch.apply(this, arguments).then(function(resp) {
                                    try {
                                        var clone = resp.clone();
                                        clone.text().then(function(t) {
                                            emit('fetch', method, url, body, resp.status, t);
                                        }).catch(function() {
                                            emit('fetch', method, url, body, resp.status, '');
                                        });
                                    } catch (_) {
                                        emit('fetch', method, url, body, resp.status, '');
                                    }
                                    return resp;
                                }).catch(function(err) {
                                    emit('fetch', method, url, body, -1, String(err));
                                    throw err;
                                });
                            };
                        }
                    } catch (_) {}
                }
                return JSON.stringify({ installed: true, windowsHooked: wins.length });
            } catch (e) {
                return JSON.stringify({ installed: false, error: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Fetches a deduplicated list of same-origin router URLs concurrently via Promise.allSettled.
     * Reuses the authenticated WebView's cookies and approved local TLS session.
     */
    fun buildStartConcurrentFetchScript(paths: List<String>): String {
        val jsList = paths.distinct().joinToString(",") { RouterSecurityHelper.quoteForJs(it) }
        return """
            (function() {
                window.__weBatchFetchDone = false;
                window.__weBatchFetchResult = null;
                var paths = [$jsList];
                Promise.allSettled(paths.map(function(p) {
                    var sep = p.indexOf('?') >= 0 ? '&' : '?';
                    return fetch(p + sep + '_t=' + Date.now(), {
                        method: 'GET',
                        credentials: 'include',
                        cache: 'no-store'
                    }).then(function(resp) {
                        return resp.text().then(function(text) {
                            return { path: p, status: resp.status, ok: resp.ok, finalUrl: resp.url || p, text: text || '' };
                        });
                    }).catch(function(err) {
                        return { path: p, status: -1, ok: false, finalUrl: p, text: '', error: String(err) };
                    });
                })).then(function(settled) {
                    var out = [];
                    for (var i = 0; i < settled.length; i++) {
                        if (settled[i].status === 'fulfilled') out.push(settled[i].value);
                        else out.push({ path: paths[i], status: -1, ok: false, error: String(settled[i].reason) });
                    }
                    window.__weBatchFetchResult = JSON.stringify({ pending: false, results: out });
                    window.__weBatchFetchDone = true;
                });
                return 'started';
            })();
        """.trimIndent()
    }

    val READ_CONCURRENT_FETCH_JS: String = """
        (function() {
            if (!window.__weBatchFetchDone) return JSON.stringify({ pending: true });
            return window.__weBatchFetchResult || JSON.stringify({ pending: false, results: [] });
        })();
    """.trimIndent()

    /**
     * Triggers real authenticated POST (fallback GET) fetches for Huawei DN8245V-56 XHR telemetry
     * endpoints confirmed to return HTTP 200 (GetLanUserDevInfo.asp, getwanlist.asp).
     */
    fun buildPostTelemetryScript(paths: List<String>): String {
        val jsList = paths.distinct().joinToString(",") { RouterSecurityHelper.quoteForJs(it) }
        return """
            (function() {
                window.__wePostTelemetryDone = false;
                var paths = [$jsList];
                var remaining = paths.length;
                if (remaining === 0) { window.__wePostTelemetryDone = true; return 'empty'; }
                function finishOne() {
                    remaining--;
                    if (remaining <= 0) window.__wePostTelemetryDone = true;
                }
                for (var i = 0; i < paths.length; i++) {
                    (function(p) {
                        fetch(p, {
                            method: 'POST',
                            credentials: 'include',
                            headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' }
                        }).then(function(r) {
                            if (r.ok) return r.text();
                            return '';
                        }).catch(function() { return ''; }).then(function() { finishOne(); });
                    })(paths[i]);
                }
                return 'started';
            })();
        """.trimIndent()
    }

    /**
     * Checks document readiness and optionally reports whether a target selector exists.
     */
    fun buildReadinessCheckScript(hintSelector: String? = null): String {
        val sel = hintSelector?.let { RouterSecurityHelper.quoteForJs(it) } ?: "null"
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var docs = [];
                    __gatherDocs(window, docs, 0);
                    var selector = $sel;
                    var hasHint = false;
                    var anyComplete = (document.readyState === 'complete' || document.readyState === 'interactive');
                    if (selector) {
                        for (var i = 0; i < docs.length; i++) {
                            if (docs[i].querySelector(selector)) { hasHint = true; break; }
                        }
                    }
                    return JSON.stringify({ readyState: document.readyState, anyComplete: anyComplete, hasHint: hasHint, docs: docs.length });
                } catch (e) {
                    return JSON.stringify({ readyState: 'error', error: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Strictly distinguishes the WE Huawei DN8245V-56 login screen from the real authenticated dashboard.
     * Prevents false-positive "authenticated" detection caused by hidden iframes or branding text.
     */
    val DETECT_PAGE_STATE_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var docs = [];
                __gatherDocs(window, docs, 0);
                var url = (window.location.href || '').toLowerCase();
                var fullText = '';
                var visiblePass = false;
                var hasAnyPassInput = false;
                var hasCaptcha = false;
                var hasLogoutOrNav = false;
                var errText = '';

                for (var di = 0; di < docs.length; di++) {
                    var doc = docs[di];
                    var t = doc.body ? (doc.body.innerText || '') : '';
                    fullText += '\n' + t;

                    var passInputs = doc.querySelectorAll('input[type="password"]');
                    if (passInputs.length > 0) hasAnyPassInput = true;
                    for (var i = 0; i < passInputs.length; i++) {
                        if (__isVisible(passInputs[i])) {
                            visiblePass = true;
                            break;
                        }
                    }

                    var capEls = doc.querySelectorAll(
                        'img[src*="captcha" i], img[src*="checkcode" i], img[src*="validatecode" i], ' +
                        'img[id*="captcha" i], img[id*="checkcode" i], img[id*="imgcode" i], ' +
                        'input[name*="captcha" i], input[name*="checkcode" i], input[id*="captcha" i], input[id*="Verification" i]'
                    );
                    for (var ci = 0; ci < capEls.length; ci++) {
                        if (__isVisible(capEls[ci])) { hasCaptcha = true; break; }
                    }

                    if (!errText) {
                        var errNodes = doc.querySelectorAll(
                            '#errnote, #err_info, #errormessage, #errtip, #ErrorMsg, #logincheck, ' +
                            '.error_msg, .login-error, #div_err, #error_msg, #ErrText, #tip_info'
                        );
                        for (var ei = 0; ei < errNodes.length; ei++) {
                            if (__isVisible(errNodes[ei])) {
                                var candidate = (errNodes[ei].innerText || '').replace(/\s+/g, ' ').trim();
                                if (candidate.length >= 3) { errText = candidate; break; }
                            }
                        }
                    }

                    var navHit = doc.querySelector(
                        '#headerLogout, #headerlogout, #logout, #btnLogout, #Logout, a[href*="logout" i], ' +
                        '#menu_top, #SecondMenuInfo, #headerTab, #MainMenu, #mainPage, ' +
                        'iframe[id="menuIframe"], iframe[name="menuIframe"], frame[name="mainFrame"], ' +
                        '#btnReboot, #btnApplySubmit'
                    );
                    if (navHit) hasLogoutOrNav = true;
                }

                var lower = fullText.toLowerCase();
                var looksLikeWeLoginText = (
                    (lower.indexOf('forget password') >= 0 && lower.indexOf('log in') >= 0) ||
                    (lower.indexOf('default login password') >= 0 && lower.indexOf('user name') >= 0) ||
                    (lower.indexOf('user name') >= 0 && lower.indexOf('password') >= 0 && lower.indexOf('log in') >= 0)
                );

                if (!errText) {
                    var errKeywords = [
                        'incorrect', 'invalid', 'password error', 'wrong', 'failed',
                        'locked', 'lock time', 'too many', 'already logged', 'maximum number',
                        'exceeded', 'try again', 'خطأ', 'غير صحيح', 'تم حظر', 'محاولات', 'مسجل الدخول'
                    ];
                    var lines = fullText.split(/\r?\n/);
                    for (var li = 0; li < lines.length; li++) {
                        var rawLine = (lines[li] || '').trim();
                        if (rawLine.length < 4 || rawLine.length > 160) continue;
                        var ll = rawLine.toLowerCase();
                        for (var ki = 0; ki < errKeywords.length; ki++) {
                            if (ll.indexOf(errKeywords[ki]) >= 0) { errText = rawLine; break; }
                        }
                        if (errText) break;
                    }
                }

                var hasStrongMenuText = (
                    lower.indexOf('logout') >= 0 ||
                    lower.indexOf('log out') >= 0 ||
                    lower.indexOf('sign out') >= 0 ||
                    lower.indexOf('device information') >= 0 ||
                    lower.indexOf('device info') >= 0 ||
                    lower.indexOf('system tools') >= 0 ||
                    lower.indexOf('wan information') >= 0 ||
                    lower.indexOf('wlan basic') >= 0 ||
                    lower.indexOf('user device information') >= 0 ||
                    lower.indexOf('one-click diagnosis') >= 0 ||
                    fullText.indexOf('تسجيل الخروج') >= 0 ||
                    fullText.indexOf('معلومات الجهاز') >= 0
                );

                var isKnownInternalAsp = (
                    url.indexOf('/html/ssmp/') >= 0 ||
                    url.indexOf('/html/bbsp/') >= 0 ||
                    url.indexOf('/html/amp/') >= 0 ||
                    url.indexOf('main.asp') >= 0
                );

                var status = 'unknown';
                if (visiblePass || looksLikeWeLoginText) {
                    status = 'login';
                } else if (hasLogoutOrNav || hasStrongMenuText || (isKnownInternalAsp && !hasAnyPassInput)) {
                    status = 'authenticated';
                } else if (url.indexOf('login') >= 0 || hasAnyPassInput) {
                    status = 'login';
                }

                return JSON.stringify({
                    status: status,
                    url: window.location.href || '',
                    errorText: errText.substring(0, 220),
                    title: document.title || '',
                    hasPasswordField: visiblePass,
                    hasCaptcha: hasCaptcha,
                    hasMenu: hasLogoutOrNav || hasStrongMenuText,
                    docsCount: docs.length
                });
            } catch (e) {
                return JSON.stringify({ status: 'error', errorText: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Safely fills and optionally submits the Huawei DN8245V-56 login form across main document
     * and same-origin iframes using JSON-quoted credentials. Never returns credential values.
     */
    fun buildLoginScript(username: String, password: String, autoSubmit: Boolean): String {
        val safeUser = RouterSecurityHelper.quoteForJs(username)
        val safePass = RouterSecurityHelper.quoteForJs(password)
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    function pickMatching(doc, win, selectors, requireVisible) {
                        for (var s = 0; s < selectors.length; s++) {
                            var list = doc.querySelectorAll(selectors[s]);
                            for (var i = 0; i < list.length; i++) {
                                var el = list[i];
                                if (el.disabled || el.type === 'hidden') continue;
                                if (!requireVisible || __isVisible(el, win)) return el;
                            }
                        }
                        return null;
                    }

                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var targetWin = null, userEl = null, passEl = null, hasCaptcha = false;
                    var totalPass = 0, totalUser = 0;

                    var userSelectors = [
                        '#txt_Username', '#txt_username', '#txt_UserName', '#user_name', '#UserName', '#username',
                        '#pc-login-user', '#Frm_Username', '#login_username', '#login_user', '#user', '#name',
                        'input[name="Username"]', 'input[name="username"]', 'input[name="UserName"]',
                        'input[autocomplete="username"]',
                        'input[name*="user" i]', 'input[id*="user" i]', 'input[placeholder*="user" i]',
                        'input[placeholder*="مستخدم"]',
                        'input[type="text"]', 'input[type="email"]'
                    ];
                    var passSelectors = [
                        '#txt_Password', '#txt_password', '#txt_PassWord', '#Password', '#password',
                        '#pc-login-password', '#Frm_Password', '#login_password', '#login_pwd', '#login_pass',
                        '#pwd', '#pass',
                        'input[name="Password"]', 'input[name="password"]',
                        'input[autocomplete="current-password"]',
                        'input[type="password"]',
                        'input[name*="pwd" i]', 'input[id*="pwd" i]', 'input[name*="pass" i]', 'input[id*="pass" i]',
                        'input[placeholder*="pass" i]', 'input[placeholder*="مرور"]'
                    ];

                    function searchForms(requireVisible, allowPasswordOnly) {
                        for (var wi = 0; wi < wins.length; wi++) {
                            var w = wins[wi], d;
                            try { d = w.document; } catch (_) { continue; }
                            if (!d) continue;
                            var p = pickMatching(d, w, passSelectors, requireVisible);
                            if (p) {
                                var u = pickMatching(d, w, userSelectors, requireVisible);
                                if (u === p) u = null;
                                if (u || allowPasswordOnly) {
                                    targetWin = w; userEl = u; passEl = p;
                                    var caps = d.querySelectorAll(
                                        'img[src*="captcha" i], img[src*="checkcode" i], img[src*="validatecode" i], ' +
                                        'input[name*="captcha" i], input[name*="checkcode" i], input[id*="captcha" i]'
                                    );
                                    for (var c = 0; c < caps.length; c++) {
                                        if (__isVisible(caps[c], w)) { hasCaptcha = true; break; }
                                    }
                                    return true;
                                }
                            }
                        }
                        return false;
                    }

                    for (var wi2 = 0; wi2 < wins.length; wi2++) {
                        try {
                            var dCnt = wins[wi2].document;
                            if (!dCnt) continue;
                            totalPass += dCnt.querySelectorAll('input[type="password"]').length;
                            totalUser += dCnt.querySelectorAll('input[type="text"], input[type="email"]').length;
                        } catch (_) {}
                    }

                    // Priority: 1) visible user+pass, 2) non-hidden user+pass, 3) visible password-only, 4) non-hidden password-only
                    if (!searchForms(true, false)) {
                        if (!searchForms(false, false)) {
                            if (!searchForms(true, true)) {
                                searchForms(false, true);
                            }
                        }
                    }

                    if (!passEl || !targetWin) {
                        return JSON.stringify({
                            filled: false,
                            submitted: false,
                            method: 'none',
                            reason: 'no_visible_inputs',
                            title: document.title || '',
                            url: window.location.href || '',
                            docsCount: wins.length,
                            passCount: totalPass,
                            userCount: totalUser
                        });
                    }
                    if (userEl) {
                        __setInputVal(userEl, targetWin, $safeUser);
                    }
                    __setInputVal(passEl, targetWin, $safePass);
                    if (hasCaptcha) {
                        return JSON.stringify({
                            filled: true,
                            submitted: false,
                            hasCaptcha: true,
                            method: 'none',
                            reason: 'captcha_detected',
                            title: document.title || '',
                            url: window.location.href || ''
                        });
                    }

                    var submitted = false, method = 'none';
                    if ($autoSubmit) {
                        var d2 = targetWin.document;
                        var btnSelectors = [
                            '#loginbutton', '#button', '#btn_login', '#btnLogin', '#btn_Login', '#Btn_Login',
                            '#pc-login-btn', '#LoginId', '#loginBtn', '#login_btn', '#login_submit', '#btn_submit',
                            'button[type="submit"]', 'input[type="submit"]',
                            'input[type="button"][onclick*="login" i]',
                            'input[type="button"][onclick*="submit" i]',
                            'button[id*="login" i]', 'input[id*="login" i]', 'a[id*="login" i]',
                            'button.login', '.login-btn', '#submit'
                        ];
                        var btn = pickMatching(d2, targetWin, btnSelectors, true)
                            || pickMatching(d2, targetWin, btnSelectors, false);
                        if (!btn) {
                            var candidates = d2.querySelectorAll('button, input[type="button"], a, div[onclick], span[onclick]');
                            var btnWords = ['log in', 'login', 'sign in', 'تسجيل الدخول', 'دخول', 'submit'];
                            for (var bi = 0; bi < candidates.length; bi++) {
                                var cand = candidates[bi];
                                if (cand.disabled) continue;
                                var label = (cand.innerText || cand.value || '').toLowerCase().trim();
                                if (label.length > 0 && label.length <= 24) {
                                    for (var bw = 0; bw < btnWords.length; bw++) {
                                        if (label === btnWords[bw] || label.indexOf(btnWords[bw]) >= 0) { btn = cand; break; }
                                    }
                                }
                                if (btn) break;
                            }
                        }
                        if (btn) {
                            btn.click(); submitted = true; method = 'click:' + (btn.id || btn.tagName);
                        } else if (typeof targetWin.LoginSubmit === 'function') {
                            targetWin.LoginSubmit('loginbutton'); submitted = true; method = 'LoginSubmit';
                        } else if (typeof targetWin.SubmitForm === 'function') {
                            targetWin.SubmitForm(); submitted = true; method = 'SubmitForm';
                        } else if (passEl.form) {
                            passEl.form.submit(); submitted = true; method = 'form.submit';
                        } else {
                            var enterEvt = new targetWin.KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true });
                            passEl.dispatchEvent(enterEvt); submitted = true; method = 'enterKey';
                        }
                    }
                    return JSON.stringify({
                        filled: true,
                        submitted: submitted,
                        hasCaptcha: false,
                        method: method,
                        title: document.title || '',
                        url: window.location.href || '',
                        passwordOnly: !userEl,
                        docsCount: wins.length,
                        passCount: totalPass,
                        userCount: totalUser
                    });
                } catch (e) {
                    return JSON.stringify({
                        filled: false,
                        submitted: false,
                        method: 'error',
                        reason: String(e),
                        title: document.title || '',
                        url: window.location.href || ''
                    });
                }
            })();
        """.trimIndent()
    }

    /**
     * Discovers real authenticated .asp route URLs exposed by the specific Huawei DN8245V-56
     * firmware's live menu globals and anchor/frame elements.
     */
    val DISCOVER_MENU_ROUTES_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var docs = [], wins = [];
                __gatherDocs(window, docs, 0);
                __gatherWins(window, wins, 0);
                var found = {};
                function addRoute(raw, label) {
                    if (!raw || typeof raw !== 'string') return;
                    var clean = raw.replace(/^\.\//, '/').trim();
                    if (clean.indexOf('http://') === 0 || clean.indexOf('https://') === 0) {
                        try {
                            var u = new URL(clean);
                            if (u.host !== window.location.host) return;
                            clean = u.pathname + u.search;
                        } catch (_) { return; }
                    }
                    if (clean.charAt(0) !== '/') {
                        if (clean.indexOf('html/') === 0 || clean.indexOf('CustomApp/') === 0) {
                            clean = '/' + clean;
                        } else {
                            return;
                        }
                    }
                    var low = clean.toLowerCase();
                    if (low.indexOf('.asp') < 0 && low.indexOf('.cgi') < 0 && low.indexOf('.html') < 0) return;
                    if (low.indexOf('logout') >= 0 || low.indexOf('login') >= 0) return;
                    if (!found[clean]) found[clean] = (label || '').substring(0, 48);
                }
                function walkObj(obj, depth) {
                    if (!obj || depth > 4) return;
                    if (Array.isArray(obj)) {
                        for (var i = 0; i < Math.min(obj.length, 150); i++) {
                            walkObj(obj[i], depth + 1);
                        }
                    } else if (typeof obj === 'object') {
                        var u = obj.url || obj.URL || obj.href || obj.page || obj.path;
                        var nm = obj.name || obj.Name || obj.title || obj.id || '';
                        if (typeof u === 'string') addRoute(u, String(nm));
                        var subs = obj.subMenus || obj.submenus || obj.children || obj.SubMenus || obj.items;
                        if (subs) walkObj(subs, depth + 1);
                    }
                }
                for (var wi = 0; wi < wins.length; wi++) {
                    var w = wins[wi];
                    var globals = ['MenuArray', 'g_MenuArray', 'MenuJsonData', 'menuJsonData', 'TopMenuArray', 'menuList', 'AllMenus', 'SysMenu'];
                    for (var gi = 0; gi < globals.length; gi++) {
                        try { if (w[globals[gi]]) walkObj(w[globals[gi]], 0); } catch (_) {}
                    }
                }
                for (var di = 0; di < docs.length; di++) {
                    var d = docs[di];
                    var els = d.querySelectorAll('a[href], iframe[src], frame[src]');
                    for (var ei = 0; ei < els.length; ei++) {
                        var attr = els[ei].getAttribute('href') || els[ei].getAttribute('src') || '';
                        addRoute(attr, (els[ei].innerText || els[ei].id || '').replace(/\s+/g, ' ').trim());
                    }
                    var scripts = d.querySelectorAll('script');
                    var pathRx = /["'](\/?(?:html|CustomApp)\/[A-Za-z0-9_\/\-\.?=&]+?\.asp(?:\?[A-Za-z0-9_=&-]+)?)["']/gi;
                    for (var si = 0; si < scripts.length; si++) {
                        var code = scripts[si].textContent || '';
                        if (code.length < 15 || code.length > 150000) continue;
                        var m;
                        var guard = 0;
                        while ((m = pathRx.exec(code)) !== null && guard < 120) {
                            addRoute(m[1], '');
                            guard++;
                        }
                    }
                }
                var list = [];
                for (var k in found) {
                    if (Object.prototype.hasOwnProperty.call(found, k)) {
                        list.push({ path: k, label: found[k] });
                    }
                }
                return JSON.stringify({ routes: list.slice(0, 120), baseUrl: window.location.href || '' });
            } catch (e) {
                return JSON.stringify({ routes: [], error: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Initiates same-origin authenticated XHR probes against Huawei's internal data endpoints
     * (e.g. GetLanUserDevInfo.asp) and stores the parsed result on window.__weLanFetchResult.
     */
    val START_AJAX_DEVICE_FETCH_JS: String = """
        (function() {
            window.__weLanFetchDone = false;
            window.__weLanFetchResult = null;
            var endpoints = [
                '/html/bbsp/common/GetLanUserDevInfo.asp',
                '/html/bbsp/userdevinfo/getuserdevinfo.asp',
                '/html/bbsp/common/lanuserinfo.asp',
                '/html/amp/wlaninfo/getlanuserdevinfo.asp'
            ];
            var idx = 0;
            var macRx = /([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})/g;
            var ipRx = /\b(?:192\.168|10\.|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b/;
            function isBadMac(m) {
                var u = (m || '').toUpperCase().replace(/-/g, ':');
                return !u || u === '00:00:00:00:00:00' || u === 'FF:FF:FF:FF:FF:FF';
            }
            function tryNext() {
                if (idx >= endpoints.length) {
                    window.__weLanFetchDone = true;
                    window.__weLanFetchResult = JSON.stringify({ devices: [], source: 'none' });
                    return;
                }
                var ep = endpoints[idx++];
                try {
                    var xhr = new XMLHttpRequest();
                    xhr.open('GET', ep + '?_=' + Date.now(), true);
                    xhr.timeout = 3500;
                    xhr.onreadystatechange = function() {
                        if (xhr.readyState !== 4) return;
                        if (xhr.status === 200 && xhr.responseText && xhr.responseText.length > 30) {
                            var txt = xhr.responseText;
                            var devs = [];
                            var seen = {};
                            // Parse Huawei "new USERDevice(...)" or "new UserDevinfo(...)" records
                            var ctorRx = /new\s+(?:USERDevice|UserDevinfo|UserDevInfo|LanHost)\s*\(([\s\S]*?)\)/gi;
                            var m;
                            while ((m = ctorRx.exec(txt)) !== null) {
                                var body = m[1];
                                var parts = body.match(/"([^"]*)"|'([^']*)'/g) || [];
                                var vals = [];
                                for (var p = 0; p < parts.length; p++) {
                                    vals.push(parts[p].slice(1, -1));
                                }
                                var dIp = '', dMac = '', dName = '', dPort = '';
                                for (var vi = 0; vi < vals.length; vi++) {
                                    var v = vals[vi].trim();
                                    if (!dIp && ipRx.test(v)) dIp = v;
                                    else if (!dMac && /^([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})$/.test(v) && !isBadMac(v)) dMac = v.toUpperCase();
                                    else if (!dPort && /ssid|wlan|lan|eth|wifi|5g|2\.4/i.test(v)) dPort = v;
                                    else if (!dName && v.length >= 2 && v.length <= 42 && !/^(online|offline|active|inactive|dhcp|static|\d+|br\d+|InternetGateway)/i.test(v) && v.indexOf('.') < 0 && v.indexOf(':') < 0) dName = v;
                                }
                                if (dMac && dIp && !seen[dMac]) {
                                    seen[dMac] = true;
                                    var pLow = dPort.toLowerCase();
                                    var dtype = 'غير محدد';
                                    if (pLow.indexOf('5') >= 0 || pLow.indexOf('ssid5') >= 0 || pLow.indexOf('wlan5') >= 0) dtype = '5GHz';
                                    else if (pLow.indexOf('2.4') >= 0 || pLow.indexOf('ssid1') >= 0 || pLow.indexOf('wlan1') >= 0) dtype = '2.4GHz';
                                    else if (pLow.indexOf('wlan') >= 0 || pLow.indexOf('ssid') >= 0 || pLow.indexOf('wifi') >= 0) dtype = 'Wi-Fi';
                                    else if (pLow.indexOf('lan') >= 0 || pLow.indexOf('eth') >= 0) dtype = 'LAN';
                                    devs.push({ name: dName || ('جهاز ' + dIp), ip: dIp, mac: dMac, type: dtype });
                                }
                            }
                            if (devs.length > 0) {
                                window.__weLanFetchDone = true;
                                window.__weLanFetchResult = JSON.stringify({ devices: devs, source: ep });
                                return;
                            }
                        }
                        tryNext();
                    };
                    xhr.onerror = function() { tryNext(); };
                    xhr.ontimeout = function() { tryNext(); };
                    xhr.send();
                } catch (_) {
                    tryNext();
                }
            }
            tryNext();
            return 'started';
        })();
    """.trimIndent()

    val READ_AJAX_DEVICE_FETCH_JS: String = """
        (function() {
            if (!window.__weLanFetchDone) return JSON.stringify({ pending: true });
            return window.__weLanFetchResult || JSON.stringify({ pending: false, devices: [] });
        })();
    """.trimIndent()

    /**
     * Collects real data from the current Huawei page and all accessible same-origin iframes:
     * HTML tables, DIV label/value pairs, Huawei JS globals, and inline <script> constructors.
     */
    val EXTRACT_LIVE_DATA_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var docs = [], wins = [];
                __gatherDocs(window, docs, 0);
                __gatherWins(window, wins, 0);
                var pairs = [];
                var tables = [];
                var inputs = [];
                var checkboxes = [];
                var selects = [];
                var allScripts = '';
                var urlLow = (window.location.href || '').toLowerCase();

                function pushPair(k, v) {
                    var kk = (k || '').replace(/\s+/g, ' ').replace(/[:：]\s*$/, '').trim();
                    var vv = (v || '').replace(/\s+/g, ' ').replace(/^[:：]\s*/, '').trim();
                    if (kk && vv && vv !== '-' && vv !== '--' && vv !== 'N/A' && kk.length <= 80 && vv.length <= 160) {
                        pairs.push([kk, vv]);
                    }
                }

                for (var i = 0; i < docs.length; i++) {
                    var doc = docs[i];
                    if (doc.location && doc.location.href) {
                        var dl = doc.location.href.toLowerCase();
                        if (dl.indexOf('wlan') >= 0 || dl.indexOf('dsl') >= 0 || dl.indexOf('wan') >= 0 || dl.indexOf('macfilter') >= 0) {
                            urlLow += ' ' + dl;
                        }
                    }

                    // 1. HTML table rows
                    var tRows = doc.querySelectorAll('tr');
                    for (var r = 0; r < tRows.length; r++) {
                        var cells = tRows[r].querySelectorAll('th, td');
                        var rowArr = [];
                        for (var c = 0; c < cells.length; c++) {
                            var txt = (cells[c].innerText || cells[c].textContent || '').replace(/\s+/g, ' ').trim();
                            if (txt) rowArr.push(txt);
                        }
                        if (rowArr.length >= 2) {
                            tables.push(rowArr);
                            pushPair(rowArr[0], rowArr[1]);
                            if (rowArr.length >= 4 && rowArr[0].length < 40 && rowArr[2].length < 40) {
                                pushPair(rowArr[2], rowArr[3]);
                            }
                        } else if (rowArr.length === 1 && rowArr[0].indexOf(':') > 0) {
                            var ci = rowArr[0].indexOf(':');
                            pushPair(rowArr[0].substring(0, ci), rowArr[0].substring(ci + 1));
                        }
                    }

                    // 2. Huawei V5 DIV-based title/value rows
                    var divTitles = doc.querySelectorAll('.table_title, .align_left, label, span[class*="title" i]');
                    for (var dt = 0; dt < divTitles.length; dt++) {
                        var el = divTitles[dt];
                        var sib = el.nextElementSibling;
                        if (sib && (el.children.length === 0) && (sib.children.length <= 1)) {
                            pushPair(el.textContent || '', sib.textContent || '');
                        }
                    }

                    // 3. Form inputs, checkboxes, selects
                    var ins = doc.querySelectorAll('input[type="text"], input[id*="ssid" i], input[name*="ssid" i], input[id*="Ssid" i]');
                    for (var k = 0; k < ins.length; k++) {
                        var inp = ins[k];
                        if (inp.value) {
                            inputs.push({ id: inp.id || '', name: inp.name || '', value: inp.value, pageUrl: doc.location ? doc.location.href : '' });
                        }
                    }
                    var cbs = doc.querySelectorAll('input[type="checkbox"]');
                    for (var cb = 0; cb < cbs.length; cb++) {
                        checkboxes.push({ id: cbs[cb].id || '', name: cbs[cb].name || '', checked: !!cbs[cb].checked });
                    }
                    var sels = doc.querySelectorAll('select');
                    for (var sl = 0; sl < sels.length; sl++) {
                        var se = sels[sl];
                        var selText = (se.options && se.selectedIndex >= 0 && se.options[se.selectedIndex]) ? se.options[se.selectedIndex].text : se.value;
                        selects.push({ id: se.id || '', name: se.name || '', value: se.value || '', text: (selText || '').trim() });
                    }

                    // 4. Collect inline script bodies (capped safely)
                    var scripts = doc.querySelectorAll('script');
                    for (var sc = 0; sc < scripts.length; sc++) {
                        var scTxt = scripts[sc].textContent || '';
                        if (scTxt.length > 20 && scTxt.length < 120000 && allScripts.length < 220000) {
                            allScripts += '\n' + scTxt;
                        }
                    }
                }

                function findPairValue(keys, excludes) {
                    for (var j = 0; j < keys.length; j++) {
                        var key = keys[j].toLowerCase();
                        for (var i = 0; i < pairs.length; i++) {
                            var label = (pairs[i][0] || '').toLowerCase();
                            if (excludes) {
                                var skip = false;
                                for (var e = 0; e < excludes.length; e++) {
                                    if (label.indexOf(excludes[e]) >= 0) { skip = true; break; }
                                }
                                if (skip) continue;
                            }
                            if (label.indexOf(key) >= 0) {
                                var val = (pairs[i][1] || '').trim();
                                if (val) return val;
                            }
                        }
                    }
                    return null;
                }
                function findScriptString(regex) {
                    var m = allScripts.match(regex);
                    return (m && m[1]) ? m[1].trim() : null;
                }
                function unescapeJsStr(s) {
                    if (!s) return s;
                    return s.replace(/\\x([0-9A-Fa-f]{2})/g, function(_, h) {
                        return String.fromCharCode(parseInt(h, 16));
                    }).trim();
                }

                var model = findPairValue(['device model', 'product class', 'product name', 'device type', 'model', 'طراز الجهاز']);
                var hwVer = findPairValue(['hardware version', 'hw version', 'إصدار الأجهزة']);
                var swVer = findPairValue(['software version', 'firmware version', 'sw version', 'إصدار البرنامج']);
                var serial = findPairValue(['serial number', 'device sn', 'ont sn', 'sn']);
                var uptime = findPairValue(['uptime', 'system up time', 'device up time', 'running time', 'مدة التشغيل']);
                var wanIpRx = /^\d{1,3}(?:\.\d{1,3}){3}$/;
                function isValidPublicWanIp(v) {
                    if (!v || !wanIpRx.test(v)) return false;
                    return v !== '0.0.0.0' && v.indexOf('192.168.') !== 0 && v.indexOf('127.') !== 0;
                }
                var wanIp = findPairValue(['external ip', 'wan ip', 'ipv4 address', 'ip address']);
                if (!isValidPublicWanIp(wanIp)) {
                    var strictWan = findPairValue(['external ip', 'wan ip']);
                    wanIp = isValidPublicWanIp(strictWan) ? strictWan : null;
                }
                function isValidStatusText(v) {
                    if (!v) return false;
                    var s = String(v).trim();
                    if (!s || s.length > 48 || /^\d+$/.test(s)) return false;
                    var l = s.toLowerCase();
                    if (l === 'sta' || l === 'null' || l === '-' || l === '--') return false;
                    if (l.indexOf('index') >= 0 || l.indexOf('sta ') >= 0 || l.indexOf('bssid') >= 0 || l.indexOf('rssi') >= 0 || l.indexOf('mac') >= 0 || l.indexOf('ssid') >= 0 || l.indexOf('channel') >= 0) return false;
                    return true;
                }
                var wanStatus = findPairValue(['wan status', 'connection status', 'ipv4 status', 'link status'], ['sta', 'index', 'wlan', 'wifi']);
                if (!isValidStatusText(wanStatus)) wanStatus = null;
                var dslStatus = findPairValue(['dsl synchronization status', 'dsl status', 'line status', 'line state', 'synchronization', 'modulation', 'dsl mode', 'line standard', 'xdsl'], ['sta', 'index', 'wlan', 'wifi']);
                if (!isValidStatusText(dslStatus)) dslStatus = null;
                var downRate = null;
                var upRate = null;
                var maxDown = null;
                var maxUp = null;
                var snrDown = null;
                var snrUp = null;
                var attDown = null;
                var attUp = null;
                var dslLabels = [];

                function normDbJs(v, allowTenthScale) {
                    if (v == null) return null;
                    var s = String(v).trim().replace(',', '.');
                    var m = s.match(/-?\d+(?:\.\d+)?/);
                    if (!m) return null;
                    var tok = m[0];
                    var num = parseFloat(tok);
                    if (isNaN(num)) return null;
                    if (allowTenthScale && tok.indexOf('.') < 0 && num >= 51 && num <= 600 && s.toLowerCase().indexOf('db') < 0) {
                        num = num / 10.0;
                    }
                    return (num % 1 === 0) ? String(num.toFixed(0)) : String(num.toFixed(1));
                }

                // 1. Scan 3+ column Huawei DN8245V-56 dslinfo.asp tables FIRST:
                //    [metric label | downstream | upstream] so pair matching never steals row[1] and skips upstream!
                for (var ti = 0; ti < tables.length; ti++) {
                    var tr = tables[ti];
                    if (tr.length < 2) continue;
                    var tLbl = (tr[0] || '').toLowerCase();
                    if (urlLow.indexOf('dsl') >= 0 && tr[0] && tr[0].length <= 45 && dslLabels.length < 20) {
                        var preview = tr.slice(0, 3).join(' / ').substring(0, 64);
                        dslLabels.push(preview);
                    }
                    if (tr.length >= 3) {
                        var v1 = (tr[1] || '').trim();
                        var v2 = (tr[2] || '').trim();
                        var num1 = (v1.match(/-?\d+(?:\.\d+)?/) || [])[0];
                        var num2 = (v2.match(/-?\d+(?:\.\d+)?/) || [])[0];
                        if (!num1 && !num2) continue;
                        if (tLbl.indexOf('actual rate') >= 0 || tLbl.indexOf('current rate') >= 0 || tLbl.indexOf('line rate') >= 0 || tLbl.indexOf('actual data rate') >= 0 || tLbl.indexOf('curr rate') >= 0 || tLbl.indexOf('data rate') >= 0) {
                            if (num1 && !downRate) downRate = num1 + ' kbps';
                            if (num2 && !upRate) upRate = num2 + ' kbps';
                        } else if (tLbl.indexOf('attainable') >= 0 || tLbl.indexOf('max rate') >= 0 || tLbl.indexOf('max data rate') >= 0 || tLbl.indexOf('max line rate') >= 0) {
                            if (num1 && !maxDown) maxDown = num1 + ' kbps';
                            if (num2 && !maxUp) maxUp = num2 + ' kbps';
                        } else if (tLbl.indexOf('noise margin') >= 0 || tLbl.indexOf('snr') >= 0 || tLbl.indexOf('margin') >= 0 || tLbl.indexOf('s/n') >= 0 || tLbl.indexOf('noise') >= 0 || tLbl.indexOf('تشويش') >= 0 || tLbl.indexOf('ضوضاء') >= 0) {
                            if (num1 && !snrDown) snrDown = normDbJs(v1, false);
                            if (num2 && !snrUp) snrUp = normDbJs(v2, false);
                        } else if (tLbl.indexOf('attenuation') >= 0 || tLbl.indexOf('توهين') >= 0) {
                            if (num1 && !attDown) attDown = normDbJs(v1, false);
                            if (num2 && !attUp) attUp = normDbJs(v2, false);
                        }
                    }
                }

                // 2. Fallback to 2-column label/value pairs (includes exact WE Egypt DN8245V-56 labels)
                if (!downRate) downRate = findPairValue(['downstream line rate', 'downstream actual rate', 'downstream current rate', 'actual data rate(down)', 'line rate (down)', 'downstream rate', 'actual rate(kbps)', 'down rate'], ['upstream', 'uplink', 'max ', 'maximum', 'attain']);
                if (!upRate) upRate = findPairValue(['upstream line rate', 'upstream actual rate', 'upstream current rate', 'actual data rate(up)', 'line rate (up)', 'upstream rate', 'up rate'], ['downstream', 'downlink', 'max ', 'maximum', 'attain']);
                if (!maxDown) maxDown = findPairValue(['maximum downstream rate', 'downstream attainable', 'downstream max', 'max attainable', 'attainable rate(kbps)'], ['upstream', 'uplink']);
                if (!maxUp) maxUp = findPairValue(['maximum upstream rate', 'upstream attainable', 'upstream max'], ['downstream', 'downlink']);
                if (!snrDown) snrDown = normDbJs(findPairValue(['downstream noise safety coefficient', 'downstream noise margin', 'downstream snr', 'snr margin(db)', 'snr margin', 'noise safety coefficient', 'noise margin', 'snrm', 's/n', 'margin', 'signal/noise'], ['upstream', 'uplink']), false);
                if (!snrUp) snrUp = normDbJs(findPairValue(['upstream noise safety coefficient', 'upstream noise margin', 'upstream snr', 'upstream margin'], ['downstream', 'downlink']), false);
                if (!attDown) attDown = normDbJs(findPairValue(['downstream line attenuation', 'downstream attenuation', 'line attenuation(db)', 'line attenuation', 'attenuation'], ['upstream', 'uplink']), false);
                if (!attUp) attUp = normDbJs(findPairValue(['upstream line attenuation', 'upstream attenuation'], ['downstream', 'downlink']), false);
                if (!uptime) uptime = findPairValue(['dsl up time']);
                if (!dslStatus) {
                    var dslCand = findPairValue(['dsl synchronization status', 'connection status', 'line standard', 'dsl status', 'line status', 'modulation'], ['sta', 'index', 'wlan', 'wifi']);
                    if (isValidStatusText(dslCand)) dslStatus = dslCand;
                }
                // Fallback: scan tables for a real non-LAN WAN IPv4 if still missing on waninfo_tedata.asp
                if (!wanIp && urlLow.indexOf('wan') >= 0) {
                    var anyIpRx = /\b(\d{1,3}(?:\.\d{1,3}){3})\b/g;
                    for (var wiIp = 0; wiIp < tables.length && !wanIp; wiIp++) {
                        var joined = tables[wiIp].join(' ');
                        var ipM;
                        while ((ipM = anyIpRx.exec(joined)) !== null) {
                            if (isValidPublicWanIp(ipM[1]) && ipM[1].indexOf('255.') !== 0 && !/\.0$/.test(ipM[1]) && !/\.255$/.test(ipM[1])) {
                                wanIp = ipM[1];
                                break;
                            }
                        }
                    }
                }

                // Check Huawei JS global objects directly
                for (var wi = 0; wi < wins.length; wi++) {
                    var w = wins[wi];
                    try {
                        var devInfos = [w.deviceInfo, w.DeviceInfo, w.stDeviceInfo, w.g_stDeviceInfo];
                        for (var di2 = 0; di2 < devInfos.length; di2++) {
                            var inf = devInfos[di2];
                            if (Array.isArray(inf) && inf[0]) inf = inf[0];
                            if (!inf || typeof inf !== 'object') continue;
                            if (!model) model = unescapeJsStr(inf.ModelName || inf.ProductClass || inf.model);
                            if (!hwVer) hwVer = unescapeJsStr(inf.HardwareVersion || inf.hwVer);
                            if (!swVer) swVer = unescapeJsStr(inf.SoftwareVersion || inf.swVer);
                            if (!serial) serial = unescapeJsStr(inf.SerialNumber || inf.SN || inf.serial);
                            if (!uptime && inf.UpTime) uptime = String(inf.UpTime) + 's';
                        }
                    } catch (_) {}
                    try {
                        var dslList = [w.dslInfo, w.DslInfo, w.LineInfo, w.stDslInfo, w.WanDslInterfaceConfig];
                        for (var dl2 = 0; dl2 < dslList.length; dl2++) {
                            var ds = dslList[dl2];
                            if (Array.isArray(ds) && ds[0]) ds = ds[0];
                            if (!ds || typeof ds !== 'object') continue;
                            if (!dslStatus) {
                                var dsSt = unescapeJsStr(ds.Status || ds.LinkStatus || ds.ModulationType);
                                if (isValidStatusText(dsSt)) dslStatus = dsSt;
                            }
                            if (!downRate && ds.DownstreamCurrRate) downRate = String(ds.DownstreamCurrRate) + ' kbps';
                            if (!upRate && ds.UpstreamCurrRate) upRate = String(ds.UpstreamCurrRate) + ' kbps';
                            if (!maxDown && ds.DownstreamMaxRate) maxDown = String(ds.DownstreamMaxRate) + ' kbps';
                            if (!maxUp && ds.UpstreamMaxRate) maxUp = String(ds.UpstreamMaxRate) + ' kbps';
                            if (!snrDown && ds.DownstreamNoiseMargin != null) snrDown = normDbJs(ds.DownstreamNoiseMargin, true);
                            if (!snrUp && ds.UpstreamNoiseMargin != null) snrUp = normDbJs(ds.UpstreamNoiseMargin, true);
                            if (!attDown && ds.DownstreamAttenuation != null) attDown = normDbJs(ds.DownstreamAttenuation, true);
                            if (!attUp && ds.UpstreamAttenuation != null) attUp = normDbJs(ds.UpstreamAttenuation, true);
                        }
                    } catch (_) {}
                    try {
                        var wanLists = [w.WanPpp, w.WanIp, w.WanList, w.wanPpp, w.wanIp, w.PPPWanInfo, w.IPWanInfo];
                        for (var wli = 0; wli < wanLists.length; wli++) {
                            var wArr = wanLists[wli];
                            if (!Array.isArray(wArr)) continue;
                            for (var wj = 0; wj < wArr.length; wj++) {
                                var wan = wArr[wj];
                                if (!wan || typeof wan !== 'object') continue;
                                var st = String(wan.Status || wan.ConnectionStatus || '');
                                var ip = String(wan.ExternalIPAddress || wan.IPv4IPAddress || wan.IPAddress || '');
                                if (ip && ip !== '0.0.0.0' && ip.indexOf('192.168.') !== 0 && !wanIp) wanIp = ip;
                                if (st && st.toLowerCase().indexOf('connect') >= 0 && !wanStatus) wanStatus = st;
                            }
                        }
                    } catch (_) {}
                }

                // Fallback: extract Huawei DN8245V-56 inline <script> assignments & constructors
                if (!model) model = unescapeJsStr(findScriptString(/(?:ProductClass|ModelName|devModel)\s*[:=]\s*["']([^"']{3,40})["']/i));
                if (!hwVer) hwVer = unescapeJsStr(findScriptString(/(?:HardwareVersion|hwVer)\s*[:=]\s*["']([^"']{2,40})["']/i));
                if (!swVer) swVer = unescapeJsStr(findScriptString(/(?:SoftwareVersion|swVer)\s*[:=]\s*["']([^"']{3,60})["']/i));
                if (!serial) serial = unescapeJsStr(findScriptString(/(?:SerialNumber|devSN|ontSN)\s*[:=]\s*["']([A-Za-z0-9\-]{6,40})["']/i));
                if (!downRate) downRate = findScriptString(/DownstreamCurrRate\s*[:=]\s*["']?(\d{2,7})/i);
                if (!upRate) upRate = findScriptString(/UpstreamCurrRate\s*[:=]\s*["']?(\d{2,7})/i);
                if (!maxDown) maxDown = findScriptString(/DownstreamMaxRate\s*[:=]\s*["']?(\d{2,7})/i);
                if (!maxUp) maxUp = findScriptString(/UpstreamMaxRate\s*[:=]\s*["']?(\d{2,7})/i);
                if (!snrDown) snrDown = normDbJs(findScriptString(/DownstreamNoiseMargin\s*[:=]\s*["']?(-?[\d.]{1,6})/i), true);
                if (!snrUp) snrUp = normDbJs(findScriptString(/UpstreamNoiseMargin\s*[:=]\s*["']?(-?[\d.]{1,6})/i), true);
                if (!attDown) attDown = normDbJs(findScriptString(/DownstreamAttenuation\s*[:=]\s*["']?(-?[\d.]{1,6})/i), true);
                if (!attUp) attUp = normDbJs(findScriptString(/UpstreamAttenuation\s*[:=]\s*["']?(-?[\d.]{1,6})/i), true);
                if (!wanIp) {
                    var ipCand = findScriptString(/ExternalIPAddress\s*[:=]\s*["'](\d{1,3}(?:\.\d{1,3}){3})["']/i);
                    if (ipCand && ipCand !== '0.0.0.0' && ipCand.indexOf('192.168.') !== 0) wanIp = ipCand;
                }

                // Connected Devices & MAC filter entries
                var devices = [];
                var macRules = [];
                var macRegex = /([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})/;
                var ipRegex = /\b(?:192\.168|10\.|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b/;
                var seenMacs = {};
                var isMacFilterPage = urlLow.indexOf('macfilter') >= 0;

                function isValidMacVal(m) {
                    var u = (m || '').toUpperCase().replace(/-/g, ':');
                    return u && u !== '00:00:00:00:00:00' && u !== 'FF:FF:FF:FF:FF:FF';
                }

                function parseActiveFlag(text, objStatus) {
                    var s = String(objStatus != null ? objStatus : (text || '')).toLowerCase();
                    if (/\boffline\b|\binactive\b|\bdisconnected\b|\bdown\b|\bexpired\b|\bغير متصل\b/.test(s)) return false;
                    if (/\bonline\b|\bactive\b|\bconnected\b|\bup\b|\bمتصل\b/.test(s)) return true;
                    return true;
                }

                for (var i = 0; i < tables.length; i++) {
                    var rowStr = tables[i].join(' | ');
                    var mMatch = rowStr.match(macRegex);
                    if (!mMatch || !isValidMacVal(mMatch[0])) continue;
                    var mac = mMatch[0].toUpperCase().replace(/-/g, ':');
                    var iMatch = rowStr.match(ipRegex);
                    if (iMatch) {
                        var rowActive = parseActiveFlag(rowStr, null);
                        if (!seenMacs[mac]) {
                            seenMacs[mac] = devices.length + 1;
                            var ip = iMatch[0];
                            var nameCandidate = '';
                            for (var cc = 0; cc < tables[i].length; cc++) {
                                var cell = tables[i][cc];
                                if (cell !== mMatch[0] && cell !== ip && cell.length >= 2 && cell.length <= 42 && !/^\d+$/.test(cell) && !/^(online|offline|active|inactive|dhcp|static)$/i.test(cell)) {
                                    nameCandidate = cell;
                                    break;
                                }
                            }
                            var connType = 'غير محدد';
                            var rLow = rowStr.toLowerCase();
                            if (rLow.indexOf('5g') >= 0 || rLow.indexOf('wlan5') >= 0 || rLow.indexOf('ssid5') >= 0) connType = '5GHz';
                            else if (rLow.indexOf('2.4') >= 0 || rLow.indexOf('wlan1') >= 0 || rLow.indexOf('ssid1') >= 0) connType = '2.4GHz';
                            else if (rLow.indexOf('wlan') >= 0 || rLow.indexOf('ssid') >= 0 || rLow.indexOf('wi-fi') >= 0) connType = 'Wi-Fi';
                            else if (rLow.indexOf('lan') >= 0 || rLow.indexOf('eth') >= 0) connType = 'LAN';
                            devices.push({ name: nameCandidate || ('جهاز ' + ip), ip: ip, mac: mac, type: connType, isActive: rowActive });
                        } else if (rowActive) {
                            devices[seenMacs[mac] - 1].isActive = true;
                        }
                    } else if (isMacFilterPage) {
                        var label = tables[i].filter(function(cell) { return cell !== mMatch[0] && cell.length < 40; }).slice(0, 1).join('');
                        macRules.push({ mac: mac, label: label });
                    }
                }

                // Huawei JS device arrays
                for (var wi2 = 0; wi2 < wins.length; wi2++) {
                    var w2 = wins[wi2];
                    var arrCandidates = [w2.UserDevices, w2.UserDevInfo, w2.USERDeviceInfo, w2.LanHostInfo, w2.g_UserDevices, w2.UserDevinfo];
                    for (var ai = 0; ai < arrCandidates.length; ai++) {
                        var arr = arrCandidates[ai];
                        if (!arr || !arr.length) continue;
                        for (var idx = 0; idx < arr.length; idx++) {
                            var dev = arr[idx];
                            if (!dev || typeof dev !== 'object') continue;
                            var dMac = String(dev.MacAddr || dev.MACAddress || dev.mac || '').toUpperCase().replace(/-/g, ':');
                            var dIp = String(dev.IpAddr || dev.IPAddress || dev.ip || '');
                            if (dMac && macRegex.test(dMac) && isValidMacVal(dMac) && dIp && ipRegex.test(dIp)) {
                                var devActive = parseActiveFlag('', dev.DevStatus || dev.Status || dev.Active || dev.State);
                                if (!seenMacs[dMac]) {
                                    seenMacs[dMac] = devices.length + 1;
                                    var port = String(dev.Port || dev.PortType || dev.InterfaceType || '').toLowerCase();
                                    var dtype = 'غير محدد';
                                    if (port.indexOf('5') >= 0) dtype = '5GHz';
                                    else if (port.indexOf('2.4') >= 0 || port.indexOf('ssid1') >= 0) dtype = '2.4GHz';
                                    else if (port.indexOf('wlan') >= 0 || port.indexOf('ssid') >= 0) dtype = 'Wi-Fi';
                                    else if (port.indexOf('lan') >= 0 || port.indexOf('eth') >= 0) dtype = 'LAN';
                                    devices.push({
                                        name: unescapeJsStr(String(dev.HostName || dev.DeviceName || dev.Name || ('جهاز ' + dIp))),
                                        ip: dIp,
                                        mac: dMac,
                                        type: dtype,
                                        isActive: devActive
                                    });
                                } else if (devActive) {
                                    devices[seenMacs[dMac] - 1].isActive = true;
                                }
                            }
                        }
                    }
                }

                // Inline <script> new USERDevice(...) fallback
                if (devices.length === 0 && allScripts.indexOf('USERDevice') >= 0) {
                    var ctorRx = /new\s+(?:USERDevice|UserDevinfo|UserDevInfo|LanHost)\s*\(([\s\S]*?)\)/gi;
                    var cm;
                    while ((cm = ctorRx.exec(allScripts)) !== null) {
                        var parts = cm[1].match(/"([^"]*)"|'([^']*)'/g) || [];
                        var dIp2 = '', dMac2 = '', dName2 = '', dPort2 = '', dStatus2 = '';
                        for (var p = 0; p < parts.length; p++) {
                            var pv = parts[p].slice(1, -1).trim();
                            if (!dIp2 && ipRegex.test(pv)) dIp2 = pv;
                            else if (!dMac2 && macRegex.test(pv) && isValidMacVal(pv)) dMac2 = pv.toUpperCase().replace(/-/g, ':');
                            else if (!dStatus2 && /^(online|offline|active|inactive|connected|disconnected)$/i.test(pv)) dStatus2 = pv;
                            else if (!dPort2 && /ssid|wlan|lan|eth|wifi|5g|2\.4/i.test(pv)) dPort2 = pv;
                            else if (!dName2 && pv.length >= 2 && pv.length <= 42 && !/^(online|offline|dhcp|static|\d+|br\d+|InternetGateway)/i.test(pv) && pv.indexOf('.') < 0 && pv.indexOf(':') < 0) dName2 = pv;
                        }
                        if (dMac2 && dIp2) {
                            var cActive = parseActiveFlag('', dStatus2);
                            if (!seenMacs[dMac2]) {
                                seenMacs[dMac2] = devices.length + 1;
                                devices.push({ name: unescapeJsStr(dName2) || ('جهاز ' + dIp2), ip: dIp2, mac: dMac2, type: dPort2 || 'غير محدد', isActive: cActive });
                            } else if (cActive) {
                                devices[seenMacs[dMac2] - 1].isActive = true;
                            }
                        }
                    }
                }

                // Wi-Fi extraction from inputs, JS globals, label-aware checkboxes, and tables (STRICT per-band separation!)
                var wifi24 = null, wifi5 = null;
                var wifiEnabled = null, wifi24Enabled = null, wifi5Enabled = null;
                var wifiHidden = null, wifi24Hidden = null, wifi5Hidden = null;
                var wifiChannel = null, wifi24Channel = null, wifi5Channel = null;
                var wifiSecurity = null, wifi24Security = null, wifi5Security = null;
                var wifiDiag = [];
                var is5gPage = urlLow.indexOf('?5g') >= 0 || urlLow.indexOf('wlan5') >= 0;
                var is24Page = urlLow.indexOf('?2g') >= 0 || urlLow.indexOf('wlan2') >= 0;
                var isWifiPage = urlLow.indexOf('wlan') >= 0 || urlLow.indexOf('wifi') >= 0;

                function pushWifiDiag(entry) {
                    if (wifiDiag.length < 10 && entry) {
                        wifiDiag.push(String(entry).substring(0, 96));
                    }
                }
                function getCheckboxLabelText(docRef, cbEl) {
                    var txt = '';
                    try {
                        if (cbEl.id) {
                            var lbl = docRef.querySelector('label[for="' + cbEl.id + '"]');
                            if (lbl) txt += ' ' + (lbl.textContent || '');
                        }
                        var row = cbEl.closest ? cbEl.closest('tr') : null;
                        if (row) {
                            var firstCell = row.querySelector('td, th');
                            if (firstCell && firstCell !== cbEl.parentElement) {
                                txt += ' ' + (firstCell.textContent || '');
                            }
                            if (!txt.trim()) txt += ' ' + (row.textContent || '');
                        } else if (cbEl.parentElement) {
                            txt += ' ' + (cbEl.parentElement.textContent || '');
                        }
                    } catch (_) {}
                    return txt.replace(/\s+/g, ' ').trim();
                }
                function interpretVisibilityCheckbox(keyLow, labelLow, isChecked) {
                    var hasHideLabel = /hide|hidden|إخفاء|مخف/.test(labelLow);
                    var hasBroadcastLabel = /broadcast|advertis|enable ssid|بث|إظهار|show/.test(labelLow);
                    if (hasHideLabel && !hasBroadcastLabel) return { hidden: !!isChecked, basis: 'label_hide' };
                    if (hasBroadcastLabel) return { hidden: !isChecked, basis: 'label_broadcast' };
                    if (/hidebroadcast|hidessid|hiden|hidden/.test(keyLow)) return { hidden: !!isChecked, basis: 'id_hide' };
                    if (/broadcast|advertis/.test(keyLow)) return { hidden: !isChecked, basis: 'id_broadcast' };
                    // Huawei DN8245V-56 WlanBasic.asp maps #wlHide directly to TR-069 SSIDAdvertisementEnabled (1=visible, 0=hidden)
                    if (keyLow.indexOf('wlhide') >= 0) return { hidden: !isChecked, basis: 'huawei_wlhide_adv' };
                    if (keyLow.indexOf('hide') >= 0) return { hidden: !!isChecked, basis: 'id_hide_fallback' };
                    return null;
                }
                // Pre-scan checkbox label context for #wlHide so JS object parsing knows its exact firmware polarity
                var wlHideObjPolarity = 'adv'; // default for Huawei TR-069 DN8245V-56: wlHide=1 visible, 0 hidden
                for (var diCb = 0; diCb < docs.length; diCb++) {
                    var dCb = docs[diCb];
                    var cbsAll = dCb.querySelectorAll('input[type="checkbox"]');
                    for (var ci0 = 0; ci0 < cbsAll.length; ci0++) {
                        var el0 = cbsAll[ci0];
                        var k0 = ((el0.id || '') + ' ' + (el0.name || '')).toLowerCase();
                        var lbl0 = getCheckboxLabelText(dCb, el0).toLowerCase();
                        if (k0.indexOf('wlhide') >= 0 || k0.indexOf('hide') >= 0 || k0.indexOf('broadcast') >= 0 || k0.indexOf('advertis') >= 0 || /بث|إخفاء|broadcast|hide/.test(lbl0)) {
                            var res0 = interpretVisibilityCheckbox(k0, lbl0, !!el0.checked);
                            if (k0.indexOf('wlhide') >= 0 && res0 && res0.basis === 'label_hide') {
                                wlHideObjPolarity = 'hide';
                            }
                            if (res0) {
                                pushWifiDiag('cb:' + (el0.id || el0.name || '?') + '=' + el0.checked + '[' + res0.basis + '->h=' + res0.hidden + '] lbl=' + lbl0.substring(0, 28));
                                if (wifiHidden === null) wifiHidden = res0.hidden;
                                if (is5gPage && wifi5Hidden === null) wifi5Hidden = res0.hidden;
                                if (is24Page && wifi24Hidden === null) wifi24Hidden = res0.hidden;
                            }
                        }
                        if (wifiEnabled === null && (k0.indexOf('enablessid') >= 0 || k0.indexOf('wl_enable') >= 0 || k0.indexOf('wlenbl') >= 0 || k0.trim() === 'enable')) {
                            wifiEnabled = !!el0.checked;
                            if (is5gPage) wifi5Enabled = !!el0.checked;
                            else if (is24Page) wifi24Enabled = !!el0.checked;
                        }
                    }
                }

                for (var k = 0; k < inputs.length; k++) {
                    var item = inputs[k];
                    var key = (item.id + ' ' + item.name).toLowerCase();
                    if (key.indexOf('ssid') >= 0 && key.indexOf('index') < 0 && key.indexOf('mac') < 0 && item.value.length > 0 && item.value.length <= 64) {
                        if (is5gPage || key.indexOf('5g') >= 0 || key.indexOf('wlan5') >= 0) {
                            if (!wifi5) wifi5 = item.value;
                        } else if (is24Page || !wifi24) {
                            wifi24 = item.value;
                        } else if (!wifi5 && item.value !== wifi24) {
                            wifi5 = item.value;
                        }
                    }
                }
                for (var wi3 = 0; wi3 < wins.length; wi3++) {
                    var w3 = wins[wi3];
                    var wlanArrays = [w3.WlanInfo, w3.AllWlanInfo, w3.WlanBasic, w3.Wlan, w3.wlanBasic];
                    for (var wai = 0; wai < wlanArrays.length; wai++) {
                        var wlArr = wlanArrays[wai];
                        if (!Array.isArray(wlArr)) continue;
                        for (var wk = 0; wk < wlArr.length; wk++) {
                            var wl = wlArr[wk];
                            if (!wl || typeof wl !== 'object') continue;
                            var sName = unescapeJsStr(wl.ssid || wl.SSID || wl.Name);
                            if (!sName || sName.indexOf('InternetGateway') === 0) continue;
                            var bandStr = String(wl.band || wl.X_HW_Band || wl.Frequency || wl.domain || '').toLowerCase();
                            var rawCh = wl.channel != null ? String(wl.channel) : (wl.Channel != null ? String(wl.Channel) : null);
                            var chNum = rawCh ? parseInt(rawCh, 10) : NaN;
                            var is5 = bandStr.indexOf('5') >= 0 || bandStr.indexOf('wlan5') >= 0 || bandStr.indexOf('wlanconfiguration.5') >= 0 || (!isNaN(chNum) && chNum >= 36);
                            if (is5 && !wifi5) {
                                wifi5 = sName;
                            } else if (!is5 && !wifi24) {
                                wifi24 = sName;
                            }
                            if (wl.enable != null || wl.Enable != null) {
                                var ev = wl.enable != null ? wl.enable : wl.Enable;
                                var enBool = (ev === 1 || ev === '1' || ev === true);
                                if (is5 && wifi5Enabled === null) wifi5Enabled = enBool;
                                else if (!is5 && wifi24Enabled === null) wifi24Enabled = enBool;
                                if (wifiEnabled === null) wifiEnabled = enBool;
                            }
                            var objHidden = null, objBasis = '';
                            if (wl.SSIDAdvertisementEnabled != null) {
                                objHidden = (wl.SSIDAdvertisementEnabled === 0 || wl.SSIDAdvertisementEnabled === '0' || wl.SSIDAdvertisementEnabled === false);
                                objBasis = 'SSIDAdv=' + wl.SSIDAdvertisementEnabled;
                            } else if (wl.broadcast != null) {
                                objHidden = (wl.broadcast === 0 || wl.broadcast === '0' || wl.broadcast === false);
                                objBasis = 'broadcast=' + wl.broadcast;
                            } else if (wl.HideBroadcast != null) {
                                objHidden = (wl.HideBroadcast === 1 || wl.HideBroadcast === '1' || wl.HideBroadcast === true);
                                objBasis = 'HideBroadcast=' + wl.HideBroadcast;
                            } else if (wl.HideSSID != null) {
                                objHidden = (wl.HideSSID === 1 || wl.HideSSID === '1' || wl.HideSSID === true);
                                objBasis = 'HideSSID=' + wl.HideSSID;
                            } else if (wl.wlHide != null) {
                                var wh = (wl.wlHide === 1 || wl.wlHide === '1' || wl.wlHide === true);
                                objHidden = (wlHideObjPolarity === 'hide') ? wh : !wh;
                                objBasis = 'wlHide=' + wl.wlHide + '(' + wlHideObjPolarity + ')';
                            }
                            if (isWifiPage) {
                                var keyPreview = [];
                                for (var pk in wl) {
                                    if (Object.prototype.hasOwnProperty.call(wl, pk) && /hide|adv|broad|enab|chan|band|beacon|sec/i.test(pk)) {
                                        keyPreview.push(pk + ':' + String(wl[pk]));
                                    }
                                }
                                pushWifiDiag((is5 ? '5G' : '24G') + ' obj[' + (objBasis || 'noHideField') + '] ' + keyPreview.slice(0, 5).join(','));
                            }
                            if (objHidden !== null) {
                                if (is5 && wifi5Hidden === null) wifi5Hidden = objHidden;
                                else if (!is5 && wifi24Hidden === null) wifi24Hidden = objHidden;
                                if (wifiHidden === null && (is5gPage || is24Page)) wifiHidden = objHidden;
                            }
                            if (rawCh && rawCh !== '0') {
                                if (is5 && !wifi5Channel) wifi5Channel = rawCh;
                                else if (!is5 && !wifi24Channel) wifi24Channel = rawCh;
                                if (!wifiChannel && (is5gPage || is24Page)) wifiChannel = rawCh;
                            }
                            var rawSec = (wl.BeaconType || wl.WPAEncryptionModes) ? String(wl.BeaconType || wl.WPAEncryptionModes) : null;
                            if (rawSec) {
                                if (is5 && !wifi5Security) wifi5Security = rawSec;
                                else if (!is5 && !wifi24Security) wifi24Security = rawSec;
                                if (!wifiSecurity && (is5gPage || is24Page)) wifiSecurity = rawSec;
                            }
                        }
                    }
                }
                if (!wifi24 && !wifi5) {
                    var ssidPair = findPairValue(['ssid name', 'wlan ssid', 'ssid']);
                    if (ssidPair && ssidPair.length <= 64) {
                        if (is5gPage) wifi5 = ssidPair; else wifi24 = ssidPair;
                    }
                }
                // Check HTML table rows for visibility wording (handles wlaninfo.asp & Arabic/English labels)
                var hideVal = findPairValue(['hide broadcast', 'hide ssid', 'hidden ssid', 'إخفاء الشبكة']);
                if (hideVal) {
                    var hv = hideVal.toLowerCase().trim();
                    var hFromHide = null;
                    if (hv === '1' || hv === 'yes' || hv === 'on' || hv === 'true' || hv === 'enabled' || hv === 'enable' || hv === 'hidden' || hv === 'مخفية' || hv === 'مخفي' || hv === 'مفعل') hFromHide = true;
                    else if (hv === '0' || hv === 'no' || hv === 'off' || hv === 'false' || hv === 'disabled' || hv === 'disable' || hv === 'visible' || hv === 'ظاهرة' || hv === 'معطل') hFromHide = false;
                    if (hFromHide !== null) {
                        if (is5gPage && wifi5Hidden === null) wifi5Hidden = hFromHide;
                        if (is24Page && wifi24Hidden === null) wifi24Hidden = hFromHide;
                        if (wifiHidden === null) wifiHidden = hFromHide;
                        pushWifiDiag('tbl_hide=' + hv + '->h=' + hFromHide);
                    }
                }
                var bcVal = findPairValue(['ssid advertisement', 'ssid broadcast', 'broadcast ssid', 'enable ssid broadcast', 'enable broadcast', 'بث الشبكة اللاسلكية', 'بث الشبكة']);
                if (bcVal) {
                    var bv = bcVal.toLowerCase().trim();
                    var hFromBc = null;
                    if (bv === '0' || bv === 'no' || bv === 'off' || bv === 'false' || bv === 'disabled' || bv === 'disable' || bv === 'معطل' || bv === 'غير مفعل' || bv === 'مغلق' || bv === 'إيقاف' || bv === 'لا') hFromBc = true;
                    else if (bv === '1' || bv === 'yes' || bv === 'on' || bv === 'true' || bv === 'enabled' || bv === 'enable' || bv === 'مفعل' || bv === 'نعم') hFromBc = false;
                    if (hFromBc !== null) {
                        if (is5gPage && wifi5Hidden === null) wifi5Hidden = hFromBc;
                        if (is24Page && wifi24Hidden === null) wifi24Hidden = hFromBc;
                        if (wifiHidden === null) wifiHidden = hFromBc;
                        pushWifiDiag('tbl_bc=' + bv + '->h=' + hFromBc);
                    }
                }
                for (var si = 0; si < selects.length; si++) {
                    var sItem = selects[si];
                    var sKey = (sItem.id + ' ' + sItem.name).toLowerCase();
                    if (sKey.indexOf('channel') >= 0) {
                        var chVal = sItem.text || sItem.value;
                        if (is5gPage && !wifi5Channel) wifi5Channel = chVal;
                        else if (is24Page && !wifi24Channel) wifi24Channel = chVal;
                        if (!wifiChannel) wifiChannel = chVal;
                    }
                    if (sKey.indexOf('auth') >= 0 || sKey.indexOf('encrypt') >= 0 || sKey.indexOf('beacon') >= 0) {
                        var secVal = sItem.text || sItem.value;
                        if (is5gPage && !wifi5Security) wifi5Security = secVal;
                        else if (is24Page && !wifi24Security) wifi24Security = secVal;
                        if (!wifiSecurity) wifiSecurity = secVal;
                    }
                }
                if (is5gPage) {
                    if (wifi5Hidden === null && wifiHidden !== null) wifi5Hidden = wifiHidden;
                    if (wifi5Enabled === null && wifiEnabled !== null) wifi5Enabled = wifiEnabled;
                    if (!wifi5Channel && wifiChannel) wifi5Channel = wifiChannel;
                    if (!wifi5Security && wifiSecurity) wifi5Security = wifiSecurity;
                } else if (is24Page) {
                    if (wifi24Hidden === null && wifiHidden !== null) wifi24Hidden = wifiHidden;
                    if (wifi24Enabled === null && wifiEnabled !== null) wifi24Enabled = wifiEnabled;
                    if (!wifi24Channel && wifiChannel) wifi24Channel = wifiChannel;
                    if (!wifi24Security && wifiSecurity) wifi24Security = wifiSecurity;
                }

                var extractedCount = 0;
                var checkVals = [model, hwVer, swVer, serial, uptime, wanIp, wanStatus, dslStatus, downRate, upRate, maxDown, maxUp, snrDown, snrUp, attDown, attUp, wifi24, wifi5];
                for (var ec = 0; ec < checkVals.length; ec++) {
                    if (checkVals[ec]) extractedCount++;
                }
                if (wifiHidden !== null || wifi24Hidden !== null || wifi5Hidden !== null) extractedCount++;
                extractedCount += devices.length + macRules.length;

                return JSON.stringify({
                    model: model,
                    hwVer: hwVer,
                    swVer: swVer,
                    serial: serial,
                    uptime: uptime,
                    wanIp: wanIp,
                    wanStatus: wanStatus,
                    dslStatus: dslStatus,
                    downRate: downRate,
                    upRate: upRate,
                    maxDown: maxDown,
                    maxUp: maxUp,
                    snrDown: snrDown,
                    snrUp: snrUp,
                    attDown: attDown,
                    attUp: attUp,
                    devices: devices,
                    macRules: macRules,
                    wifi24Ssid: wifi24,
                    wifi5Ssid: wifi5,
                    wifiPageBand: is5gPage ? '5GHz' : (is24Page ? '2.4GHz' : ''),
                    wifiEnabled: wifiEnabled,
                    wifi24Enabled: wifi24Enabled,
                    wifi5Enabled: wifi5Enabled,
                    wifiHidden: wifiHidden,
                    wifi24Hidden: wifi24Hidden,
                    wifi5Hidden: wifi5Hidden,
                    wifiChannel: wifiChannel,
                    wifi24Channel: wifi24Channel,
                    wifi5Channel: wifi5Channel,
                    wifiSecurity: wifiSecurity,
                    wifi24Security: wifi24Security,
                    wifi5Security: wifi5Security,
                    wifiDiag: wifiDiag,
                    docsScanned: docs.length,
                    rowsScanned: tables.length,
                    pairsScanned: pairs.length,
                    extractedFieldsCount: extractedCount,
                    pageFound: (docs.length > 0 && (tables.length > 0 || pairs.length > 0 || extractedCount > 0)),
                    isDevicesPage: (devices.length > 0 || ((urlLow.indexOf('getlanuserdevinfo') >= 0) && tables.length > 0)),
                    dslLabels: dslLabels,
                    parseError: null,
                    pageUrl: window.location.href || '',
                    pageTitle: document.title || ''
                });
            } catch (e) {
                return JSON.stringify({ error: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Applies real Wi-Fi settings directly inside the authenticated Huawei WlanBasic page.
     * Quotes every user value with JSONObject.quote to prevent JS injection.
     */
    fun buildApplyWifiScript(
        newSsid: String?,
        newPassword: String?,
        enabled: Boolean?,
        hidden: Boolean?
    ): String {
        val safeSsid = newSsid?.let { RouterSecurityHelper.quoteForJs(it) } ?: "null"
        val safePass = newPassword?.let { RouterSecurityHelper.quoteForJs(it) } ?: "null"
        val enVal = enabled?.toString() ?: "null"
        val hideVal = hidden?.toString() ?: "null"
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var targetDoc = null, targetWin = null;
                    var changed = [];

                    for (var wi = 0; wi < wins.length; wi++) {
                        var w = wins[wi], d = w.document;
                        var ssidEl = d.querySelector('#wlSsid, #wlSsid1, input[id*="Ssid" i][type="text"], input[name*="ssid" i][type="text"]');
                        if (ssidEl) {
                            targetDoc = d;
                            targetWin = w;
                            break;
                        }
                    }
                    if (!targetDoc || !targetWin) {
                        return JSON.stringify({ ok: false, reason: 'wifi_form_not_found' });
                    }

                    var desiredSsid = $safeSsid;
                    if (desiredSsid !== null && desiredSsid.length > 0) {
                        var ssidInput = targetDoc.querySelector('#wlSsid, #wlSsid1, input[id*="Ssid" i][type="text"], input[name*="ssid" i][type="text"]');
                        if (ssidInput) {
                            __setInputVal(ssidInput, targetWin, desiredSsid);
                            changed.push('ssid');
                        }
                    }

                    var desiredPass = $safePass;
                    if (desiredPass !== null && desiredPass.length >= 8) {
                        var passInput = targetDoc.querySelector('#wlWpaPsk, #wlKeyBit, input[id*="Psk" i], input[name*="psk" i], input[type="password"]');
                        if (passInput) {
                            __setInputVal(passInput, targetWin, desiredPass);
                            changed.push('password');
                        }
                    }

                    var desiredEnable = $enVal;
                    if (desiredEnable !== null) {
                        var enCb = targetDoc.querySelector('#wlEnbl, #enableSsid, input[id*="EnableSsid" i], input[name*="enable" i][type="checkbox"]');
                        if (enCb && enCb.checked !== desiredEnable) {
                            enCb.click();
                            changed.push('enabled');
                        }
                    }

                    var desiredHide = $hideVal;
                    if (desiredHide !== null) {
                        var hideCb = targetDoc.querySelector('#wlHide, #wlHideBroadcast, #HideBroadcast, #wlBroadcast, input[id*="Hide" i][type="checkbox"], input[name*="hide" i][type="checkbox"], input[id*="Broadcast" i][type="checkbox"], input[id*="Advertisement" i][type="checkbox"]');
                        if (hideCb) {
                            var rowEl = hideCb.closest ? hideCb.closest('tr') : hideCb.parentElement;
                            var lblTxt = (rowEl ? (rowEl.textContent || '') : '').toLowerCase();
                            var cbKey = ((hideCb.id || '') + ' ' + (hideCb.name || '')).toLowerCase();
                            var isBroadcastCheckbox = /broadcast|advertis|enable ssid|بث|إظهار|show/.test(lblTxt) ||
                                (/broadcast|advertis/.test(cbKey) && !/hide/.test(cbKey)) ||
                                (cbKey.indexOf('wlhide') >= 0 && !/hide|hidden|إخفاء|مخف/.test(lblTxt));
                            var targetChecked = isBroadcastCheckbox ? !desiredHide : desiredHide;
                            if (hideCb.checked !== targetChecked) {
                                hideCb.click();
                                changed.push(isBroadcastCheckbox ? 'broadcast' : 'hidden');
                            }
                        }
                    }

                    if (changed.length === 0) {
                        return JSON.stringify({ ok: false, reason: 'no_matching_fields' });
                    }

                    var applyBtn = targetDoc.querySelector(
                        '#btnApplySubmit, #btnApply, input[value="Apply"], button[id*="Apply" i], ' +
                        'input[type="button"][onclick*="Submit" i], button[type="submit"], input[type="submit"]'
                    );
                    if (applyBtn) {
                        if (!__isBtnEnabled(applyBtn, targetWin)) {
                            return JSON.stringify({ ok: false, reason: 'apply_button_disabled', changed: changed });
                        }
                        applyBtn.click();
                        return JSON.stringify({ ok: true, method: 'click', changed: changed });
                    } else if (typeof targetWin.SubmitForm === 'function') {
                        targetWin.SubmitForm();
                        return JSON.stringify({ ok: true, method: 'SubmitForm', changed: changed });
                    } else if (typeof targetWin.AddSubmitParam === 'function') {
                        targetWin.AddSubmitParam();
                        return JSON.stringify({ ok: true, method: 'AddSubmitParam', changed: changed });
                    }
                    return JSON.stringify({ ok: false, reason: 'apply_button_not_found', changed: changed });
                } catch (e) {
                    return JSON.stringify({ ok: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Strictly inspects the live Huawei DN8245V-56 MAC Filter page and reports:
     * pageFound, parseError, enabled, currentMode, rawModeLabel, supportedModes, rules, and form flags.
     */
    val EXTRACT_MAC_FILTER_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var docs = [], wins = [];
                __gatherDocs(window, docs, 0);
                __gatherWins(window, wins, 0);
                var macRx = /([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})/;
                var targetDoc = null, targetWin = null;

                for (var wi = 0; wi < wins.length; wi++) {
                    var w = wins[wi], d = w.document;
                    var url = (d.location ? d.location.href : '').toLowerCase();
                    var bodyLow = (d.body ? (d.body.innerText || '') : '').toLowerCase();
                    var hasMacMarkers = (
                        url.indexOf('macfilter') >= 0 ||
                        d.querySelector('#FilterMode, #MacFilterMode, #FltMode, #EnableMacFilter, #MacFilterEnable, #SourceMACAddress, #MacFilterTable, #macfilter_table, #wlanmacfilter, #Newbutton, #DeleteButton, #TableConfigInfo, form[action*="macfilter" i]') !== null ||
                        bodyLow.indexOf('mac filter') >= 0 ||
                        bodyLow.indexOf('filter mode') >= 0 ||
                        bodyLow.indexOf('mac address filter') >= 0
                    );
                    if (hasMacMarkers) {
                        targetDoc = d;
                        targetWin = w;
                        break;
                    }
                }

                if (!targetDoc || !targetWin) {
                    return JSON.stringify({ pageFound: false, parseError: 'mac_filter_page_markers_missing', rules: [], supportedModes: [] });
                }

                // Check enable state
                var enabled = null;
                var enableEl = targetDoc.querySelector('#EnableMacFilter, #MacFilterEnable, #EnableMac, #FilterRight, input[id*="EnableMac" i][type="checkbox"], input[name*="EnableMac" i][type="checkbox"], input[id*="MacFilterRight" i][type="checkbox"]');
                if (!enableEl) {
                    var cbs = targetDoc.querySelectorAll('input[type="checkbox"]');
                    for (var ci = 0; ci < cbs.length; ci++) {
                        var ck = ((cbs[ci].id || '') + ' ' + (cbs[ci].name || '')).toLowerCase();
                        if (ck.indexOf('enable') >= 0 || ck.indexOf('filter') >= 0) { enableEl = cbs[ci]; break; }
                    }
                }
                if (enableEl && enableEl.type === 'checkbox') enabled = !!enableEl.checked;
                if (enabled === null && typeof targetWin.enableFilter !== 'undefined') {
                    enabled = (targetWin.enableFilter === 1 || targetWin.enableFilter === '1' || targetWin.enableFilter === true);
                }

                // Classify mode options honestly from the actual firmware page
                function classifyModeText(txt, val) {
                    var s = (String(txt || '') + ' ' + String(val || '')).toLowerCase();
                    if (s.indexOf('black') >= 0 || s.indexOf('deny') >= 0 || s.indexOf('forbid') >= 0 || s.indexOf('reject') >= 0 || s.indexOf('block') >= 0 || s.indexOf('discard') >= 0 || val === '0' && s.indexOf('white') < 0 && s.indexOf('allow') < 0) return 'blacklist';
                    if (s.indexOf('white') >= 0 || s.indexOf('allow') >= 0 || s.indexOf('permit') >= 0 || s.indexOf('accept') >= 0) return 'whitelist';
                    return 'unknown';
                }

                var supported = [];
                var currentMode = 'unknown';
                var rawModeLabel = null;
                var modeSelect = targetDoc.querySelector('#FilterMode, #MacFilterMode, #FltMode, #Policy, select[id*="Mode" i], select[name*="Mode" i], select[id*="Policy" i], select[id*="Filter" i]');
                if (modeSelect && modeSelect.options && modeSelect.options.length > 0) {
                    for (var oi = 0; oi < modeSelect.options.length; oi++) {
                        var opt = modeSelect.options[oi];
                        var cls = classifyModeText(opt.text, opt.value);
                        if ((cls === 'blacklist' || cls === 'whitelist') && supported.indexOf(cls) < 0) {
                            supported.push(cls);
                        }
                    }
                    if (modeSelect.selectedIndex >= 0 && modeSelect.options[modeSelect.selectedIndex]) {
                        var selOpt = modeSelect.options[modeSelect.selectedIndex];
                        rawModeLabel = (selOpt.text || selOpt.value || '').trim();
                        currentMode = classifyModeText(selOpt.text, selOpt.value);
                    }
                } else {
                    var radios = targetDoc.querySelectorAll('input[type="radio"]');
                    for (var ri = 0; ri < radios.length; ri++) {
                        var rd = radios[ri];
                        var rLbl = (rd.nextSibling && rd.nextSibling.textContent ? rd.nextSibling.textContent : '') + ' ' + (rd.id || '') + ' ' + (rd.value || '');
                        var rCls = classifyModeText(rLbl, rd.value);
                        if ((rCls === 'blacklist' || rCls === 'whitelist') && supported.indexOf(rCls) < 0) {
                            supported.push(rCls);
                        }
                        if (rd.checked && (rCls === 'blacklist' || rCls === 'whitelist')) {
                            currentMode = rCls;
                            rawModeLabel = rLbl.trim().substring(0, 40);
                        }
                    }
                }
                if (currentMode === 'unknown' && typeof targetWin.Mode !== 'undefined') {
                    rawModeLabel = String(targetWin.Mode);
                    currentMode = (String(targetWin.Mode) === '0') ? 'blacklist' : ((String(targetWin.Mode) === '1') ? 'whitelist' : 'unknown');
                }
                if (supported.length === 0 && (currentMode === 'blacklist' || currentMode === 'whitelist')) {
                    supported.push(currentMode);
                }

                // Extract rules strictly from data table rows & Huawei JS rule arrays
                var rules = [];
                var seen = {};
                function addRule(mac, label, rowIdx) {
                    var norm = __normMac(mac);
                    if (!macRx.test(norm) || norm === '00:00:00:00:00:00' || norm === 'FF:FF:FF:FF:FF:FF') return;
                    if (seen[norm]) return;
                    seen[norm] = true;
                    rules.push({ mac: norm, label: String(label || '').trim().substring(0, 48), rowIndex: rowIdx });
                }

                var rows = targetDoc.querySelectorAll('tr');
                for (var r = 0; r < rows.length; r++) {
                    var row = rows[r];
                    // Skip input/config form rows so we don't mistake a typed draft for a saved rule
                    if (row.querySelector('input[type="text"], input[id*="SourceMAC" i]')) continue;
                    var cells = row.querySelectorAll('td');
                    if (cells.length === 0) continue;
                    var rowText = (row.innerText || row.textContent || '').replace(/\s+/g, ' ').trim();
                    var m = rowText.match(macRx);
                    if (!m) continue;
                    var label = '';
                    for (var cc = 0; cc < cells.length; cc++) {
                        var ct = (cells[cc].innerText || '').trim();
                        if (ct && ct.indexOf(m[0]) < 0 && ct.length <= 40 && !/^(delete|remove|edit|حذف)$/i.test(ct)) {
                            label = ct;
                            break;
                        }
                    }
                    addRule(m[0], label, r);
                }

                var jsArrs = [targetWin.MacFilter, targetWin.Macfilter, targetWin.WlanMacFilter, targetWin.stMacFilter, targetWin.macFilterList];
                for (var ai = 0; ai < jsArrs.length; ai++) {
                    var arr = jsArrs[ai];
                    if (!Array.isArray(arr)) continue;
                    for (var idx = 0; idx < arr.length; idx++) {
                        var item = arr[idx];
                        if (!item || typeof item !== 'object') continue;
                        var macVal = item.SourceMACAddress || item.MACAddress || item.MacAddr || item.mac || '';
                        var lblVal = item.DeviceName || item.Description || item.Name || item.SSIDName || '';
                        if (macVal) addRule(macVal, lblVal, idx);
                    }
                }

                var formEl = targetDoc.querySelector('#ConfigForm, #TableConfigInfo, #macfilter_form, form');
                var hasNew = !!targetDoc.querySelector('#Newbutton, input[value="New"], button[id*="New" i]');
                var hasDel = !!targetDoc.querySelector('#DeleteButton, input[value="Delete"], button[id*="Delete" i]');
                var hasApply = !!targetDoc.querySelector('#btnApply_ex, #btnApply, #btnApplySubmit, input[value="Apply"], button[id*="Apply" i]');

                return JSON.stringify({
                    pageFound: true,
                    parseError: null,
                    enabled: enabled,
                    currentMode: currentMode,
                    rawModeLabel: rawModeLabel,
                    supportedModes: supported,
                    rules: rules,
                    hasNewButton: hasNew,
                    hasDeleteButton: hasDel,
                    hasApplyButton: hasApply,
                    formId: formEl ? (formEl.id || formEl.tagName) : null,
                    pageUrl: targetDoc.location ? targetDoc.location.href : ''
                });
            } catch (e) {
                return JSON.stringify({ pageFound: false, parseError: String(e), rules: [], supportedModes: [] });
            }
        })();
    """.trimIndent()

    /**
     * Scoped MAC rule creation script:
     * - Explicitly enables filter and sets blacklist mode if controls exist.
     * - Never writes into search/filter boxes.
     * - Clicks New and scopes MAC input strictly to the config form/row container.
     * - Refuses to click disabled Apply buttons.
     * Note: returning submitted:true NEVER proves success; caller MUST wait for captured response + reload verification.
     */
    fun buildAddMacFilterScript(
        macAddress: String,
        ensureEnabled: Boolean = true,
        ensureBlacklistMode: Boolean = true
    ): String {
        val safeMac = RouterSecurityHelper.quoteForJs(RouterSecurityHelper.normalizeMac(macAddress))
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var targetWin = null, targetDoc = null;
                    for (var wi = 0; wi < wins.length; wi++) {
                        var d = wins[wi].document;
                        var url = (d.location ? d.location.href : '').toLowerCase();
                        if (url.indexOf('macfilter') >= 0 || d.querySelector('#FilterMode, #MacFilterMode, #EnableMacFilter, #SourceMACAddress, #Newbutton')) {
                            targetWin = wins[wi]; targetDoc = d; break;
                        }
                    }
                    if (!targetDoc || !targetWin) {
                        return JSON.stringify({ ok: false, submitted: false, reason: 'mac_filter_page_not_found' });
                    }

                    // 1. Capture/click New button to reveal the actual row/form editor
                    var newBtn = targetDoc.querySelector('#Newbutton, input[value="New"], button[id*="New" i]');
                    var configContainer = targetDoc.querySelector('#ConfigForm, #TableConfigInfo, #div_ConfigForm, #macfilter_form, #MacFilterForm');
                    if (newBtn && __isBtnEnabled(newBtn, targetWin)) {
                        var formVisible = configContainer && __isVisible(configContainer, targetWin);
                        if (!formVisible) {
                            newBtn.click();
                            configContainer = targetDoc.querySelector('#ConfigForm, #TableConfigInfo, #div_ConfigForm, #macfilter_form, #MacFilterForm');
                        }
                    }

                    // 2. Scope search strictly to the config container (or non-search form), NEVER document-wide search box!
                    var scope = configContainer || targetDoc;
                    function isSearchInput(el) {
                        var meta = ((el.id || '') + ' ' + (el.name || '') + ' ' + (el.placeholder || '') + ' ' + (el.className || '')).toLowerCase();
                        return meta.indexOf('search') >= 0 || meta.indexOf('query') >= 0 || meta.indexOf('find') >= 0 || meta.indexOf('keyword') >= 0;
                    }
                    var macCandidates = scope.querySelectorAll('#SourceMACAddress, #MacAddress, #MACAddress, input[id*="SourceMAC" i], input[name*="SourceMAC" i], input[id*="mac" i][type="text"], input[name*="mac" i][type="text"]');
                    var macInput = null;
                    for (var mi = 0; mi < macCandidates.length; mi++) {
                        var cand = macCandidates[mi];
                        if (isSearchInput(cand)) continue;
                        if (!cand.disabled && !cand.readOnly && __isVisible(cand, targetWin)) {
                            macInput = cand;
                            break;
                        }
                    }
                    if (!macInput) {
                        return JSON.stringify({ ok: false, submitted: false, reason: 'mac_row_input_not_found' });
                    }

                    // Refine scope to the actual enclosing form/container of the matched input
                    var formScope = macInput.closest('form') || macInput.closest('#ConfigForm, #TableConfigInfo, #div_ConfigForm, table') || scope;

                    // 3. Fill MAC strictly inside this row's input
                    __setInputVal(macInput, targetWin, $safeMac);

                    // 4. Enable MAC Filter and select Blacklist mode explicitly if controls exist
                    var enabledSet = false;
                    if ($ensureEnabled) {
                        var enCb = targetDoc.querySelector('#EnableMacFilter, #MacFilterEnable, #EnableMac, #FilterRight, input[id*="EnableMac" i][type="checkbox"], input[name*="EnableMac" i][type="checkbox"]');
                        if (enCb && enCb.type === 'checkbox' && !enCb.checked && !enCb.disabled) {
                            enCb.click();
                            enabledSet = true;
                        }
                    }
                    var modeSet = false;
                    if ($ensureBlacklistMode) {
                        var modeSel = targetDoc.querySelector('#FilterMode, #MacFilterMode, #FltMode, #Policy, select[id*="Mode" i], select[name*="Mode" i], select[id*="Policy" i]');
                        if (modeSel && modeSel.options && !modeSel.disabled) {
                            for (var oi = 0; oi < modeSel.options.length; oi++) {
                                var opt = modeSel.options[oi];
                                var lbl = (String(opt.text || '') + ' ' + String(opt.value || '')).toLowerCase();
                                if (lbl.indexOf('black') >= 0 || lbl.indexOf('deny') >= 0 || lbl.indexOf('forbid') >= 0 || lbl.indexOf('reject') >= 0 || lbl.indexOf('block') >= 0) {
                                    if (modeSel.selectedIndex !== oi) {
                                        modeSel.selectedIndex = oi;
                                        modeSel.dispatchEvent(new targetWin.Event('change', { bubbles: true }));
                                        modeSet = true;
                                    }
                                    break;
                                }
                            }
                        }
                    }

                    // 5. Find Apply button scoped to the SAME form container and verify it is NOT disabled!
                    var applyBtn = formScope.querySelector('#btnApply_ex, #btnApply, #btnApplySubmit, input[value="Apply"], button[id*="Apply" i], input[type="button"][onclick*="Submit" i], button[type="submit"], input[type="submit"]')
                        || targetDoc.querySelector('#btnApply_ex, #btnApply, #btnApplySubmit');
                    if (!applyBtn) {
                        if (typeof targetWin.SubmitForm === 'function') {
                            targetWin.SubmitForm();
                            return JSON.stringify({ ok: true, submitted: true, method: 'SubmitForm', inputId: macInput.id || macInput.name, enabledSet: enabledSet, modeSet: modeSet });
                        }
                        if (typeof targetWin.AddSubmitParam === 'function') {
                            targetWin.AddSubmitParam();
                            return JSON.stringify({ ok: true, submitted: true, method: 'AddSubmitParam', inputId: macInput.id || macInput.name, enabledSet: enabledSet, modeSet: modeSet });
                        }
                        return JSON.stringify({ ok: false, submitted: false, reason: 'apply_button_not_found' });
                    }
                    if (!__isBtnEnabled(applyBtn, targetWin)) {
                        return JSON.stringify({ ok: false, submitted: false, reason: 'apply_button_disabled' });
                    }
                    applyBtn.click();
                    return JSON.stringify({
                        ok: true,
                        submitted: true,
                        method: 'click:' + (applyBtn.id || applyBtn.value || applyBtn.tagName),
                        inputId: macInput.id || macInput.name || 'mac_input',
                        formId: formScope.id || formScope.tagName,
                        enabledSet: enabledSet,
                        modeSet: modeSet
                    });
                } catch (e) {
                    return JSON.stringify({ ok: false, submitted: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Deletes a real MAC filter rule strictly from the matching table row (never guesses).
     */
    fun buildDeleteMacFilterScript(macAddress: String): String {
        val safeMac = RouterSecurityHelper.quoteForJs(RouterSecurityHelper.normalizeMac(macAddress))
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var targetMac = __normMac($safeMac);
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var totalMacRows = 0;
                    var matchedAnyRow = false;
                    for (var wi = 0; wi < wins.length; wi++) {
                        var w = wins[wi], d = w.document;
                        var rows = d.querySelectorAll('tr');
                        for (var r = 0; r < rows.length; r++) {
                            var row = rows[r];
                            // Skip ONLY editable config input rows (allow rows with readonly/disabled display inputs)
                            var editableMacInput = row.querySelector('input[type="text"]:not([readonly]):not([disabled]), input[id*="SourceMAC" i]:not([readonly]):not([disabled])');
                            if (editableMacInput) continue;
                            var normRowText = (row.innerText || row.textContent || '').toUpperCase().replace(/-/g, ':');
                            if (/([0-9A-F]{2}:){5}[0-9A-F]{2}/.test(normRowText)) totalMacRows++;
                            if (normRowText.indexOf(targetMac) < 0) continue;
                            matchedAnyRow = true;

                            // Option 1: row has an inline delete/remove control
                            var inlineDel = row.querySelector('input[value*="Delete" i], input[value*="Remove" i], input[value*="حذف"], button[id*="Del" i], a[onclick*="Del" i], img[onclick*="Del" i], span[onclick*="Del" i], a[onclick*="Remove" i]');
                            if (inlineDel && __isBtnEnabled(inlineDel, w)) {
                                inlineDel.click();
                                return JSON.stringify({ ok: true, submitted: true, matchedRow: true, method: 'inline_delete' });
                            }

                            // Option 2: Huawei classic row checkbox (rml) + page DeleteButton
                            var rowCb = row.querySelector('input[type="checkbox"]');
                            var delBtn = d.querySelector('#DeleteButton, input[value*="Delete" i], input[value*="Remove" i], input[value*="حذف"], button[id*="Delete" i], input[id*="Del" i], input[type="button"][onclick*="Delete" i]');
                            if (rowCb && !rowCb.disabled) {
                                // Uncheck all other rule checkboxes first so we ONLY delete the intended MAC!
                                var allCbs = d.querySelectorAll('input[type="checkbox"][name="rml"], input[id^="rml"]');
                                for (var ci = 0; ci < allCbs.length; ci++) {
                                    if (allCbs[ci] !== rowCb && allCbs[ci].checked) allCbs[ci].checked = false;
                                }
                                if (!rowCb.checked) rowCb.click();
                                if (delBtn) {
                                    if (!__isBtnEnabled(delBtn, w)) {
                                        return JSON.stringify({ ok: false, submitted: false, matchedRow: true, reason: 'delete_button_disabled' });
                                    }
                                    delBtn.click();
                                    return JSON.stringify({ ok: true, submitted: true, matchedRow: true, method: 'checkbox_delete_button' });
                                }
                                if (typeof w.OnDeleteButtonClick === 'function') {
                                    w.OnDeleteButtonClick();
                                    return JSON.stringify({ ok: true, submitted: true, matchedRow: true, method: 'fn:OnDeleteButtonClick' });
                                }
                                if (typeof w.DeleteLineRow === 'function') {
                                    w.DeleteLineRow();
                                    return JSON.stringify({ ok: true, submitted: true, matchedRow: true, method: 'fn:DeleteLineRow' });
                                }
                            }
                        }
                    }
                    return JSON.stringify({
                        ok: false,
                        submitted: false,
                        matchedRow: matchedAnyRow,
                        reason: matchedAnyRow ? 'delete_control_not_found' : 'rule_row_not_found',
                        debugRows: totalMacRows
                    });
                } catch (e) {
                    return JSON.stringify({ ok: false, submitted: false, matchedRow: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Explicitly updates MAC filter enabled flag and/or mode (blacklist/whitelist) and submits.
     */
    fun buildSetMacFilterConfigScript(enabled: Boolean?, modeKey: String?): String {
        val enVal = enabled?.toString() ?: "null"
        val safeMode = modeKey?.let { RouterSecurityHelper.quoteForJs(it.lowercase()) } ?: "null"
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var targetWin = null, targetDoc = null;
                    for (var wi = 0; wi < wins.length; wi++) {
                        var d = wins[wi].document;
                        var url = (d.location ? d.location.href : '').toLowerCase();
                        if (url.indexOf('macfilter') >= 0 || d.querySelector('#FilterMode, #MacFilterMode, #EnableMacFilter, #MacFilterEnable')) {
                            targetWin = wins[wi]; targetDoc = d; break;
                        }
                    }
                    if (!targetDoc || !targetWin) {
                        return JSON.stringify({ ok: false, submitted: false, reason: 'mac_filter_page_not_found' });
                    }
                    var changed = [];
                    var desiredEn = $enVal;
                    if (desiredEn !== null) {
                        var enCb = targetDoc.querySelector('#EnableMacFilter, #MacFilterEnable, #EnableMac, #FilterRight, input[id*="EnableMac" i][type="checkbox"], input[name*="EnableMac" i][type="checkbox"]');
                        if (!enCb) {
                            return JSON.stringify({ ok: false, submitted: false, reason: 'enable_control_not_found' });
                        }
                        if (enCb.disabled) {
                            return JSON.stringify({ ok: false, submitted: false, reason: 'enable_control_disabled' });
                        }
                        if (!!enCb.checked !== desiredEn) {
                            enCb.click();
                            changed.push('enabled');
                        }
                    }
                    var desiredMode = $safeMode;
                    if (desiredMode !== null) {
                        var modeSel = targetDoc.querySelector('#FilterMode, #MacFilterMode, #FltMode, #Policy, select[id*="Mode" i], select[name*="Mode" i], select[id*="Policy" i]');
                        if (modeSel && modeSel.options) {
                            if (modeSel.disabled) {
                                return JSON.stringify({ ok: false, submitted: false, reason: 'mode_control_disabled' });
                            }
                            var matched = false;
                            for (var oi = 0; oi < modeSel.options.length; oi++) {
                                var opt = modeSel.options[oi];
                                var txt = (String(opt.text || '') + ' ' + String(opt.value || '')).toLowerCase();
                                var isBlack = txt.indexOf('black') >= 0 || txt.indexOf('deny') >= 0 || txt.indexOf('forbid') >= 0 || txt.indexOf('reject') >= 0 || txt.indexOf('block') >= 0;
                                var isWhite = txt.indexOf('white') >= 0 || txt.indexOf('allow') >= 0 || txt.indexOf('permit') >= 0 || txt.indexOf('accept') >= 0;
                                if ((desiredMode === 'blacklist' && isBlack) || (desiredMode === 'whitelist' && isWhite)) {
                                    modeSel.selectedIndex = oi;
                                    modeSel.dispatchEvent(new targetWin.Event('change', { bubbles: true }));
                                    changed.push('mode:' + desiredMode);
                                    matched = true;
                                    break;
                                }
                            }
                            if (!matched) {
                                return JSON.stringify({ ok: false, submitted: false, reason: 'mode_not_supported_by_firmware' });
                            }
                        } else {
                            return JSON.stringify({ ok: false, submitted: false, reason: 'mode_control_not_found' });
                        }
                    }

                    // Some Huawei pages auto-apply on checkbox/select change; otherwise click Apply
                    var applyBtn = targetDoc.querySelector('#btnApply_ex, #btnApply, #btnApplySubmit, input[value="Apply"], button[id*="Apply" i]');
                    if (applyBtn) {
                        if (!__isBtnEnabled(applyBtn, targetWin)) {
                            return JSON.stringify({ ok: false, submitted: false, reason: 'apply_button_disabled', changed: changed });
                        }
                        applyBtn.click();
                        return JSON.stringify({ ok: true, submitted: true, method: 'click:' + (applyBtn.id || 'apply'), changed: changed });
                    }
                    return JSON.stringify({ ok: true, submitted: true, method: 'auto_on_change', changed: changed });
                } catch (e) {
                    return JSON.stringify({ ok: false, submitted: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Strictly targets ONLY the Reboot/Restart button on Huawei's reset.asp page.
     * Explicitly rejects Factory Reset / Restore Default buttons and disabled buttons.
     */
    val TRIGGER_REBOOT_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var wins = [];
                __gatherWins(window, wins, 0);
                function isDangerousFactoryReset(text) {
                    var txt = String(text || '').toLowerCase();
                    return txt.indexOf('factory') >= 0 ||
                        txt.indexOf('default') >= 0 ||
                        txt.indexOf('restore') >= 0 ||
                        txt.indexOf('loaddef') >= 0 ||
                        txt.indexOf('resetfactory') >= 0 ||
                        txt.indexOf('ضبط المصنع') >= 0 ||
                        txt.indexOf('افتراضي') >= 0;
                }
                function elementMeta(el) {
                    return (
                        (el.id || '') + ' ' +
                        (el.name || '') + ' ' +
                        (el.value || '') + ' ' +
                        (el.innerText || el.textContent || '') + ' ' +
                        (el.getAttribute && el.getAttribute('onclick') || '') + ' ' +
                        (el.getAttribute && el.getAttribute('title') || '') + ' ' +
                        (el.getAttribute && el.getAttribute('aria-label') || '') + ' ' +
                        (el.getAttribute && el.getAttribute('bindtext') || '')
                    ).trim();
                }
                for (var wi = 0; wi < wins.length; wi++) {
                    var w = wins[wi], d = w.document;
                    var url = (d.location ? d.location.href : '').toLowerCase();
                    var bodyLow = (d.body && (d.body.innerText || d.body.textContent) || '').toLowerCase();
                    if (bodyLow.indexOf('the requested url was not found') >= 0 ||
                        (bodyLow.indexOf('404') >= 0 && bodyLow.indexOf('not found') >= 0 && bodyLow.length < 350)) {
                        continue;
                    }
                    var isResetPage = url.indexOf('devicemanagement') >= 0 ||
                        url.indexOf('/reset/') >= 0 ||
                        url.indexOf('reset.asp') >= 0 ||
                        url.indexOf('reset_tedata') >= 0 ||
                        url.indexOf('reboot') >= 0 ||
                        url.indexOf('restart') >= 0 ||
                        d.querySelector('#btnReboot, #RebootButton, #btnRestart, #btnRebootDevice, form[action*="ResetBoard" i]') !== null;
                    if (!isResetPage) continue;

                    var btn = d.querySelector(
                        '#btnReboot, #RebootButton, #btnRebootDevice, #reboot, #Reboot, #btnRestart, #RestartButton, #Restart, #btnReset, #ResetONT, ' +
                        'input[value*="Reboot" i], input[value*="Restart" i], ' +
                        'button[id*="reboot" i], button[id*="restart" i], ' +
                        'input[id*="reboot" i], input[id*="restart" i], ' +
                        'input[onclick*="Reboot" i], button[onclick*="Reboot" i], a[onclick*="Reboot" i], ' +
                        'input[onclick*="Restart" i], button[onclick*="Restart" i], a[onclick*="Restart" i], ' +
                        'input[onclick*="ResetBoard" i], button[onclick*="ResetBoard" i], ' +
                        'input[onclick*="ResetONT" i], button[onclick*="ResetONT" i], a[onclick*="ResetONT" i]'
                    );
                    if (btn && isDangerousFactoryReset(elementMeta(btn))) btn = null;

                    var seenLabels = [];
                    var seenForms = [];
                    var seenFns = [];
                    if (!btn) {
                        var allBtns = d.querySelectorAll('button, input[type="button"], input[type="submit"], a[onclick], div[onclick], span[onclick], input[onclick]');
                        for (var bi = 0; bi < allBtns.length; bi++) {
                            var el = allBtns[bi];
                            var lbl = elementMeta(el);
                            if (lbl && seenLabels.length < 10) seenLabels.push(lbl.replace(/\s+/g, ' ').substring(0, 70));
                            if (isDangerousFactoryReset(lbl)) continue;
                            var lowLbl = lbl.toLowerCase();
                            if (lowLbl.indexOf('reboot') >= 0 ||
                                lowLbl.indexOf('restart') >= 0 ||
                                lowLbl.indexOf('resetboard') >= 0 ||
                                lowLbl.indexOf('resetont') >= 0 ||
                                lowLbl.indexOf('إعادة التشغيل') >= 0 ||
                                lowLbl.indexOf('اعادة التشغيل') >= 0 ||
                                lowLbl.indexOf('إعادة تشغيل') >= 0) {
                                btn = el;
                                break;
                            }
                        }
                    }

                    if (btn) {
                        if (!__isBtnEnabled(btn, w)) {
                            return JSON.stringify({ ok: false, submitted: false, pageFound: true, reason: 'reboot_button_disabled' });
                        }
                        btn.click();
                        return JSON.stringify({ ok: true, submitted: true, pageFound: true, method: 'click:' + (btn.id || btn.value || btn.tagName) });
                    }

                    // Try known safe Huawei DN8245V-56 Reboot JS handlers (never factory/restore/default)
                    var fnNames = ['Reboot', 'Restart', 'SubmitReboot', 'RebootDevice', 'RestartDevice', 'ResetBoard', 'ResetONT', 'btnRebootClick', 'clickReboot', 'DoReboot', 'OnReboot'];
                    for (var fi = 0; fi < fnNames.length; fi++) {
                        var fnName = fnNames[fi];
                        if (typeof w[fnName] === 'function') {
                            w[fnName]();
                            return JSON.stringify({ ok: true, submitted: true, pageFound: true, method: 'fn:' + fnName });
                        }
                    }

                    // Safe ResetBoard form submit fallback (strictly excludes factory/default/restore)
                    var forms = d.querySelectorAll('form');
                    for (var fm = 0; fm < forms.length; fm++) {
                        var act = forms[fm].getAttribute('action') || '';
                        if (seenForms.length < 5) seenForms.push((forms[fm].id || 'form') + ':' + act.substring(0, 80));
                        if (act && act.toLowerCase().indexOf('resetboard') >= 0 && !isDangerousFactoryReset(act)) {
                            forms[fm].submit();
                            return JSON.stringify({ ok: true, submitted: true, pageFound: true, method: 'form:ResetBoard' });
                        }
                    }
                    if (typeof w.SubmitForm === 'function' && d.querySelector('#ResetForm, form[action*="reboot" i], form[action*="ResetBoard" i]')) {
                        w.SubmitForm();
                        return JSON.stringify({ ok: true, submitted: true, pageFound: true, method: 'fn:SubmitForm' });
                    }

                    // Collect safe diagnostic window function names containing reboot/restart/reset
                    try {
                        var keys = Object.getOwnPropertyNames(w);
                        for (var ki = 0; ki < keys.length && seenFns.length < 10; ki++) {
                            var k = keys[ki];
                            var kl = k.toLowerCase();
                            if ((kl.indexOf('reboot') >= 0 || kl.indexOf('restart') >= 0 || kl.indexOf('reset') >= 0) &&
                                !isDangerousFactoryReset(kl) && typeof w[k] === 'function') {
                                seenFns.push(k);
                            }
                        }
                    } catch (_) {}

                    var rawSnippet = '';
                    try {
                        var bodyHtml = (d.body && d.body.innerHTML) ? d.body.innerHTML : '';
                        rawSnippet = __redactText(bodyHtml.replace(/<script[\s\S]*?<\/script>/gi, '').replace(/<style[\s\S]*?<\/style>/gi, '').replace(/\s+/g, ' ').trim()).substring(0, 260);
                    } catch (_) {}

                    return JSON.stringify({
                        ok: false,
                        submitted: false,
                        pageFound: true,
                        reason: 'reboot_button_not_found',
                        debugButtons: seenLabels,
                        debugForms: seenForms,
                        debugFns: seenFns,
                        debugHtml: rawSnippet,
                        pageUrl: d.location ? d.location.href : ''
                    });
                }
                return JSON.stringify({ ok: false, submitted: false, pageFound: false, reason: 'not_on_reset_page' });
            } catch (e) {
                return JSON.stringify({ ok: false, submitted: false, pageFound: false, reason: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Clicks OK/Yes/Confirm ONLY on a visible custom in-page Huawei Reboot confirmation modal
     * (never touches any modal mentioning factory/default/restore).
     */
    val CONFIRM_REBOOT_MODAL_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var wins = [];
                __gatherWins(window, wins, 0);
                for (var wi = 0; wi < wins.length; wi++) {
                    var w = wins[wi], d = w.document;
                    var dialogs = d.querySelectorAll('.confirm, .Confirm, .dialog, .Dialog, .modal, .Modal, .popup, .Popup, [role="dialog"], #divConfirm, #confirmBox');
                    for (var di = 0; di < dialogs.length; di++) {
                        var dlg = dialogs[di];
                        if (!__isVisible(dlg, w)) continue;
                        var txt = (dlg.innerText || dlg.textContent || '').toLowerCase();
                        if (txt.indexOf('factory') >= 0 || txt.indexOf('default') >= 0 || txt.indexOf('restore') >= 0 || txt.indexOf('ضبط المصنع') >= 0) continue;
                        if (txt.indexOf('reboot') < 0 && txt.indexOf('restart') < 0 && txt.indexOf('إعادة') < 0 && txt.indexOf('اعادة') < 0) continue;
                        var btns = dlg.querySelectorAll('button, input[type="button"], input[type="submit"], a');
                        for (var bi = 0; bi < btns.length; bi++) {
                            var b = btns[bi];
                            var lbl = ((b.value || b.innerText || b.id || '')).toLowerCase().trim();
                            if (lbl === 'ok' || lbl === 'yes' || lbl === 'confirm' || lbl === 'تأكيد' || lbl === 'نعم' || lbl === 'موافق' || lbl.indexOf('confirm') >= 0 || lbl.indexOf('ok') >= 0) {
                                if (__isBtnEnabled(b, w)) {
                                    b.click();
                                    return JSON.stringify({ confirmed: true, label: lbl });
                                }
                            }
                        }
                    }
                }
                return JSON.stringify({ confirmed: false });
            } catch (e) {
                return JSON.stringify({ confirmed: false, error: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Tries to click a matching navigation link/menu item inside the live Huawei interface.
     */
    fun buildNavigateMenuScript(keywords: List<String>): String {
        val jsArray = keywords.joinToString(",") { RouterSecurityHelper.quoteForJs(it.lowercase()) }
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var kws = [$jsArray];
                    var docs = [];
                    __gatherDocs(window, docs, 0);
                    for (var k = 0; k < kws.length; k++) {
                        for (var di = 0; di < docs.length; di++) {
                            var els = docs[di].querySelectorAll('a, li, button, div[onclick], span[onclick]');
                            for (var i = 0; i < els.length; i++) {
                                var txt = (els[i].innerText || '').toLowerCase().trim();
                                var id = (els[i].id || '').toLowerCase();
                                var href = (els[i].getAttribute('href') || '').toLowerCase();
                                if (txt.length > 0 && txt.length < 40 && (txt.indexOf(kws[k]) >= 0 || id.indexOf(kws[k]) >= 0 || href.indexOf(kws[k]) >= 0)) {
                                    els[i].click();
                                    return 'clicked:' + kws[k];
                                }
                            }
                        }
                    }
                    return 'not_found';
                } catch (e) {
                    return 'error';
                }
            })();
        """.trimIndent()
    }

    /**
     * Extracts real LAN/DHCP/DNS configuration from Huawei DN8245V-56 dhcp2.asp / lanaddress.asp.
     * Supports both visible DOM inputs and Huawei JS objects (MainDhcpRange / LanHostConfigManagement).
     */
    val EXTRACT_DNS_DHCP_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var wins = [];
                __gatherWins(window, wins, 0);

                function findInputVal(doc, selectors) {
                    for (var i = 0; i < selectors.length; i++) {
                        var el = doc.querySelector(selectors[i]);
                        if (el && el.value != null) return { el: el, value: String(el.value).trim() };
                    }
                    return null;
                }

                var lanIp = null, subnetMask = null, dhcpEnabled = null;
                var startIp = null, endIp = null, leaseTime = null;
                var primaryDns = null, secondaryDns = null;
                var dnsSupported = false, dhcpSupported = false;
                var pageFound = false;
                var debugInputs = [];

                for (var wi = 0; wi < wins.length; wi++) {
                    var w = wins[wi], d = w.document;
                    var urlLow = (d.location ? d.location.href : '').toLowerCase();
                    var bodyLow = (d.body && (d.body.innerText || d.body.textContent) || '').toLowerCase();
                    if (bodyLow.indexOf('the requested url was not found') >= 0) continue;

                    var isDhcpPage = urlLow.indexOf('dhcp') >= 0 || urlLow.indexOf('lanaddress') >= 0 || urlLow.indexOf('dns') >= 0 ||
                        d.querySelector('#mainstartipaddr, #dhcpSrvType, #dnsMainPri, #ethIpAddress') !== null;
                    if (!isDhcpPage) continue;
                    pageFound = true;

                    var allInps = d.querySelectorAll('input, select');
                    for (var ii = 0; ii < allInps.length && debugInputs.length < 24; ii++) {
                        var inp = allInps[ii];
                        var keyMeta = ((inp.id || '') + '/' + (inp.name || '') + ':' + (inp.type || inp.tagName)).toLowerCase();
                        if (keyMeta.indexOf('token') >= 0 || keyMeta.indexOf('pass') >= 0) continue;
                        if (keyMeta.indexOf('dhcp') >= 0 || keyMeta.indexOf('dns') >= 0 || keyMeta.indexOf('start') >= 0 ||
                            keyMeta.indexOf('end') >= 0 || keyMeta.indexOf('lease') >= 0 || keyMeta.indexOf('ipaddr') >= 0 ||
                            keyMeta.indexOf('mask') >= 0) {
                            debugInputs.push((inp.id || inp.name || inp.tagName) + '(' + (inp.type || 'sel') + ')');
                        }
                    }

                    var ipHit = findInputVal(d, ['#ethIpAddress', '#lanIpAddress', 'input[id*="ethIpAddress" i]', 'input[id*="LanIp" i]']);
                    if (ipHit && ipHit.value && !lanIp) lanIp = ipHit.value;

                    var maskHit = findInputVal(d, ['#ethSubnetMask', '#lanSubnetMask', 'input[id*="SubnetMask" i]', 'input[id*="SubMask" i]']);
                    if (maskHit && maskHit.value && !subnetMask) subnetMask = maskHit.value;

                    var dhcpCb = d.querySelector('#dhcpSrvType, #enableMainDhcp, #DHCPEnable, #dhcpEnable, input[id*="dhcpSrvType" i][type="checkbox"], input[id*="enableMainDhcp" i][type="checkbox"], input[id*="DhcpEnable" i][type="checkbox"]');
                    if (dhcpCb) {
                        dhcpSupported = true;
                        if (dhcpEnabled === null) dhcpEnabled = !!dhcpCb.checked;
                    }

                    var startHit = findInputVal(d, ['#mainstartipaddr', '#dhcpEthStart', '#StartIP', 'input[id*="mainstartip" i]', 'input[id*="StartIp" i]', 'input[id*="MinAddress" i]', 'input[name*="startip" i]']);
                    if (startHit) {
                        dhcpSupported = true;
                        if (!startIp && startHit.value) startIp = startHit.value;
                    }

                    var endHit = findInputVal(d, ['#mainendipaddr', '#dhcpEthEnd', '#EndIP', 'input[id*="mainendip" i]', 'input[id*="EndIp" i]', 'input[id*="MaxAddress" i]', 'input[name*="endip" i]']);
                    if (endHit) {
                        dhcpSupported = true;
                        if (!endIp && endHit.value) endIp = endHit.value;
                    }

                    var leaseHit = findInputVal(d, ['#MainLeasedTime', '#dhcpLeasedTime', 'input[id*="LeasedTime" i]', 'input[id*="LeaseTime" i]']);
                    if (leaseHit && !leaseTime && leaseHit.value) leaseTime = leaseHit.value;

                    var dns1Hit = findInputVal(d, ['#dnsMainPri', '#PrimaryDNS', '#priDns', '#MainPriDns', 'input[id*="dnsMainPri" i]', 'input[id*="PrimaryDns" i]', 'input[id*="DnsPri" i]', 'input[name*="dns1" i]']);
                    if (dns1Hit) {
                        dnsSupported = true;
                        if (!primaryDns && dns1Hit.value) primaryDns = dns1Hit.value;
                    }

                    var dns2Hit = findInputVal(d, ['#dnsMainSec', '#SecondaryDNS', '#secDns', '#MainSecDns', 'input[id*="dnsMainSec" i]', 'input[id*="SecondaryDns" i]', 'input[id*="DnsSec" i]', 'input[name*="dns2" i]']);
                    if (dns2Hit) {
                        dnsSupported = true;
                        if (!secondaryDns && dns2Hit.value) secondaryDns = dns2Hit.value;
                    }

                    // Check Huawei JS global objects (MainDhcpRange, SlaveDhcpInfos, LanHostConfigManagement)
                    var candidates = [w.MainDhcpRange, w.dhcpsInfo, w.LanHostConfigManagement, w.LanHostInfos];
                    for (var ci = 0; ci < candidates.length; ci++) {
                        var arr = candidates[ci];
                        var obj = Array.isArray(arr) ? arr[0] : arr;
                        if (!obj || typeof obj !== 'object') continue;
                        if (dhcpEnabled === null && (obj.enable != null || obj.DHCPServerEnable != null)) {
                            var ev = obj.enable != null ? obj.enable : obj.DHCPServerEnable;
                            dhcpEnabled = (ev === 1 || ev === '1' || ev === true);
                            dhcpSupported = true;
                        }
                        if (!startIp && (obj.startip || obj.MinAddress)) { startIp = String(obj.startip || obj.MinAddress); dhcpSupported = true; }
                        if (!endIp && (obj.endip || obj.MaxAddress)) { endIp = String(obj.endip || obj.MaxAddress); dhcpSupported = true; }
                        if (!leaseTime && (obj.leasetime || obj.DHCPLeaseTime)) leaseTime = String(obj.leasetime || obj.DHCPLeaseTime);
                        var dnsStr = obj.MainPriDNS || obj.X_HW_DNSList || obj.DNSServers || obj.dnsServers || '';
                        if (dnsStr && typeof dnsStr === 'string') {
                            var parts = dnsStr.split(',');
                            if (!primaryDns && parts[0] && parts[0].trim()) primaryDns = parts[0].trim();
                            if (!secondaryDns && parts[1] && parts[1].trim()) secondaryDns = parts[1].trim();
                        }
                        if (!secondaryDns && obj.MainSecDNS) secondaryDns = String(obj.MainSecDNS).trim();
                        if (!lanIp && obj.IPInterfaceIPAddress) lanIp = String(obj.IPInterfaceIPAddress).trim();
                        if (!subnetMask && obj.IPInterfaceSubnetMask) subnetMask = String(obj.IPInterfaceSubnetMask).trim();
                    }
                }

                return JSON.stringify({
                    pageFound: pageFound,
                    lanIp: lanIp,
                    subnetMask: subnetMask,
                    dhcpEnabled: dhcpEnabled,
                    startIp: startIp,
                    endIp: endIp,
                    leaseTime: leaseTime,
                    primaryDns: primaryDns,
                    secondaryDns: secondaryDns,
                    dnsSupported: dnsSupported,
                    dhcpSupported: dhcpSupported,
                    debugInputs: debugInputs,
                    pageUrl: window.location.href || ''
                });
            } catch (e) {
                return JSON.stringify({ pageFound: false, parseError: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Applies real DNS & DHCP settings inside the authenticated Huawei DN8245V-56 dhcp2.asp page.
     * Quotes every input safely and never fakes success if fields or Apply controls are absent.
     */
    fun buildApplyDnsDhcpScript(
        dhcpEnabled: Boolean?,
        startIp: String?,
        endIp: String?,
        leaseTime: String?,
        primaryDns: String?,
        secondaryDns: String?
    ): String {
        val enVal = dhcpEnabled?.toString() ?: "null"
        val startVal = startIp?.let { RouterSecurityHelper.quoteForJs(it) } ?: "null"
        val endVal = endIp?.let { RouterSecurityHelper.quoteForJs(it) } ?: "null"
        val leaseVal = leaseTime?.let { RouterSecurityHelper.quoteForJs(it) } ?: "null"
        val dns1Val = primaryDns?.let { RouterSecurityHelper.quoteForJs(it) } ?: "null"
        val dns2Val = secondaryDns?.let { RouterSecurityHelper.quoteForJs(it) } ?: "null"
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var targetDoc = null, targetWin = null;
                    for (var wi = 0; wi < wins.length; wi++) {
                        var w = wins[wi], d = w.document;
                        if (d.querySelector('#mainstartipaddr, #dhcpSrvType, #dnsMainPri, #PrimaryDNS, input[id*="StartIp" i], input[id*="DnsPri" i]')) {
                            targetDoc = d;
                            targetWin = w;
                            break;
                        }
                    }
                    if (!targetDoc || !targetWin) {
                        return JSON.stringify({ ok: false, reason: 'dhcp_form_not_found' });
                    }

                    var changed = [];
                    var skipped = [];
                    function setFirst(selectors, value, tag) {
                        if (value === null) return;
                        for (var i = 0; i < selectors.length; i++) {
                            var el = targetDoc.querySelector(selectors[i]);
                            if (el && !el.disabled) {
                                __setInputVal(el, targetWin, value);
                                changed.push(tag);
                                return;
                            }
                        }
                        skipped.push(tag);
                    }

                    var desiredEnable = $enVal;
                    if (desiredEnable !== null) {
                        var cb = targetDoc.querySelector('#dhcpSrvType, #enableMainDhcp, #DHCPEnable, #dhcpEnable, input[id*="dhcpSrvType" i][type="checkbox"], input[id*="enableMainDhcp" i][type="checkbox"], input[id*="DhcpEnable" i][type="checkbox"]');
                        if (cb && !cb.disabled) {
                            if (cb.checked !== desiredEnable) {
                                cb.click();
                                changed.push('dhcpEnabled');
                            }
                        } else if (!cb) {
                            skipped.push('dhcpEnabled');
                        }
                    }

                    // If router exposes a DNS mode select (Auto/ISP vs Manual/Static) or Auto/ISP checkbox, switch to Manual first
                    if ($dns1Val !== null || $dns2Val !== null) {
                        var autoDnsCb = targetDoc.querySelector('#dnsFromIsp, #autoDns, #AutoGetDns, input[id*="DnsFromIsp" i][type="checkbox"], input[id*="AutoDns" i][type="checkbox"]');
                        if (autoDnsCb && !autoDnsCb.disabled && autoDnsCb.checked) {
                            autoDnsCb.click();
                            changed.push('manualDnsMode');
                        }
                        var dnsSelects = targetDoc.querySelectorAll('#MainDnsType, #dnsType, #dhcpDnsType, select[id*="dns" i], select[name*="dns" i]');
                        for (var ds = 0; ds < dnsSelects.length; ds++) {
                            var sel = dnsSelects[ds];
                            if (sel.disabled || !sel.options) continue;
                            for (var oi = 0; oi < sel.options.length; oi++) {
                                var opt = sel.options[oi];
                                var meta = ((opt.text || '') + ' ' + (opt.value || '')).toLowerCase();
                                if (meta.indexOf('manual') >= 0 || meta.indexOf('static') >= 0 || meta.indexOf('user') >= 0 || meta.indexOf('custom') >= 0) {
                                    if (sel.selectedIndex !== oi) {
                                        sel.selectedIndex = oi;
                                        sel.dispatchEvent(new targetWin.Event('change', { bubbles: true }));
                                        changed.push('dnsModeSelect');
                                    }
                                    break;
                                }
                            }
                        }
                    }

                    setFirst(['#mainstartipaddr', '#dhcpEthStart', '#StartIP', 'input[id*="mainstartip" i]', 'input[id*="StartIp" i]', 'input[id*="MinAddress" i]'], $startVal, 'startIp');
                    setFirst(['#mainendipaddr', '#dhcpEthEnd', '#EndIP', 'input[id*="mainendip" i]', 'input[id*="EndIp" i]', 'input[id*="MaxAddress" i]'], $endVal, 'endIp');
                    setFirst(['#MainLeasedTime', '#dhcpLeasedTime', 'input[id*="LeasedTime" i]', 'input[id*="LeaseTime" i]'], $leaseVal, 'leaseTime');
                    setFirst(['#dnsMainPri', '#PrimaryDNS', '#priDns', '#MainPriDns', 'input[id*="dnsMainPri" i]', 'input[id*="PrimaryDns" i]', 'input[id*="DnsPri" i]', 'input[name*="dns1" i]'], $dns1Val, 'primaryDns');
                    setFirst(['#dnsMainSec', '#SecondaryDNS', '#secDns', '#MainSecDns', 'input[id*="dnsMainSec" i]', 'input[id*="SecondaryDns" i]', 'input[id*="DnsSec" i]', 'input[name*="dns2" i]'], $dns2Val, 'secondaryDns');

                    // Fallback for Huawei firmware that uses a single comma-separated DNSServers / X_HW_DNSList input
                    if (($dns1Val !== null || $dns2Val !== null) && changed.indexOf('primaryDns') < 0 && changed.indexOf('secondaryDns') < 0) {
                        var listInput = targetDoc.querySelector('input[name*="X_HW_DNSList" i], input[name*="DNSServers" i], input[id*="DnsList" i]');
                        if (listInput && !listInput.disabled) {
                            var combined = [$dns1Val, $dns2Val].filter(function(x) { return x !== null && x.length > 0; }).join(',');
                            __setInputVal(listInput, targetWin, combined);
                            changed.push('dnsList');
                            skipped = skipped.filter(function(s) { return s !== 'primaryDns' && s !== 'secondaryDns'; });
                        }
                    }

                    if (changed.length === 0) {
                        return JSON.stringify({ ok: false, reason: 'no_editable_fields', skipped: skipped });
                    }

                    var applyBtn = targetDoc.querySelector(
                        '#btnApply_ex, #btnApply, #btnApplySubmit, #Apply, ' +
                        'input[value="Apply"], button[id*="Apply" i], ' +
                        'input[type="button"][onclick*="Apply" i], input[type="button"][onclick*="Submit" i], ' +
                        'button[type="submit"], input[type="submit"]'
                    );
                    if (applyBtn) {
                        if (!__isBtnEnabled(applyBtn, targetWin)) {
                            return JSON.stringify({ ok: false, reason: 'apply_button_disabled', changed: changed, skipped: skipped });
                        }
                        applyBtn.click();
                        return JSON.stringify({ ok: true, method: 'click:' + (applyBtn.id || applyBtn.value || 'apply'), changed: changed, skipped: skipped });
                    }
                    if (typeof targetWin.ApplyConfig === 'function') {
                        targetWin.ApplyConfig();
                        return JSON.stringify({ ok: true, method: 'fn:ApplyConfig', changed: changed, skipped: skipped });
                    }
                    if (typeof targetWin.SubmitForm === 'function') {
                        targetWin.SubmitForm();
                        return JSON.stringify({ ok: true, method: 'fn:SubmitForm', changed: changed, skipped: skipped });
                    }
                    return JSON.stringify({ ok: false, reason: 'apply_button_not_found', changed: changed, skipped: skipped });
                } catch (e) {
                    return JSON.stringify({ ok: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Inspects Huawei DN8245V-56 native Parental Control page across all frames/iframes.
     * Detects apply-scope radios, device table, time-period table, and form controls.
     */
    val INSPECT_PARENTAL_CONTROL_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var wins = [];
                __gatherWins(window, wins, 0);
                var macRe = /[0-9A-Fa-f]{2}(?:[:-][0-9A-Fa-f]{2}){5}/g;
                var timeRe = /\b([01]?\d|2[0-3]):([0-5]\d)\s*[-~]\s*([01]?\d|2[0-3]):([0-5]\d)\b/g;

                for (var wi = 0; wi < wins.length; wi++) {
                    var d = wins[wi].document;
                    if (!d || !d.body) continue;
                    var url = String((d.location && d.location.href) || '').toLowerCase();
                    var bodyText = String(d.body.innerText || d.body.textContent || '');
                    var low = bodyText.toLowerCase();
                    var hasMarker = url.indexOf('parentalctrl') >= 0 ||
                        url.indexOf('parental') >= 0 ||
                        low.indexOf('internet access time period') >= 0 ||
                        (low.indexOf('parental control') >= 0 && (low.indexOf('apply on all devices') >= 0 || low.indexOf('time period') >= 0 || low.indexOf('start time') >= 0));
                    if (!hasMarker) continue;

                    var macs = [];
                    var m;
                    while ((m = macRe.exec(bodyText)) !== null) {
                        var norm = m[0].replace(/-/g, ':').toUpperCase();
                        if (macs.indexOf(norm) < 0) macs.push(norm);
                    }
                    var periods = [];
                    var t;
                    while ((t = timeRe.exec(bodyText)) !== null) {
                        var p = t[0].replace(/\s+/g, '');
                        if (periods.indexOf(p) < 0) periods.push(p);
                    }
                    var radios = d.querySelectorAll('input[type="radio"]');
                    var hasTimeInputs = low.indexOf('start time') >= 0 && low.indexOf('end time') >= 0;
                    var tables = d.querySelectorAll('table');
                    var deviceRows = 0, timeRows = 0;
                    for (var ti = 0; ti < tables.length; ti++) {
                        var tbl = tables[ti];
                        var hdr = String(tbl.innerText || '').toLowerCase();
                        var rows = tbl.querySelectorAll('tr');
                        if (hdr.indexOf('time period') >= 0 && hdr.indexOf('repeat') >= 0) {
                            timeRows = Math.max(timeRows, Math.max(0, rows.length - 1));
                        } else if (hdr.indexOf('device') >= 0 && hdr.indexOf('description') >= 0) {
                            deviceRows = Math.max(deviceRows, Math.max(0, rows.length - 1));
                        }
                    }
                    var newBtns = d.querySelectorAll('input[value="New" i], button[id*="New" i], input[id*="New" i]');
                    return JSON.stringify({
                        found: true,
                        url: (d.location && d.location.href) || '',
                        title: d.title || '',
                        hasScopeRadios: radios.length >= 2,
                        hasTimeInputs: hasTimeInputs,
                        hasUrlFilter: low.indexOf('enable website filter') >= 0,
                        newButtonsCount: newBtns.length,
                        deviceRowsCount: Math.max(deviceRows, macs.length),
                        timeRowsCount: Math.max(timeRows, periods.length),
                        macs: macs,
                        periods: periods
                    });
                }
                return JSON.stringify({ found: false });
            } catch (e) {
                return JSON.stringify({ found: false, error: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Clicks Security -> Parental Control in Huawei DN8245V-56 sidebar menu when direct URL fails.
     */
    val OPEN_PARENTAL_MENU_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var wins = [];
                __gatherWins(window, wins, 0);
                function findAndClick(doc, matcher) {
                    var els = doc.querySelectorAll('a, div, span, li, td');
                    for (var i = 0; i < els.length; i++) {
                        var el = els[i];
                        if (el.children && el.children.length > 2) continue;
                        var txt = String(el.innerText || el.textContent || '').trim().toLowerCase();
                        if (matcher(txt)) {
                            el.click();
                            return txt;
                        }
                    }
                    return null;
                }
                for (var wi = 0; wi < wins.length; wi++) {
                    var d = wins[wi].document;
                    if (!d) continue;
                    var clickedP = findAndClick(d, function(t) { return t === 'parental control' || t.indexOf('parental control') >= 0; });
                    if (clickedP) return JSON.stringify({ ok: true, step: 'parental', label: clickedP });
                }
                for (var wi2 = 0; wi2 < wins.length; wi2++) {
                    var d2 = wins[wi2].document;
                    if (!d2) continue;
                    var clickedS = findAndClick(d2, function(t) { return t === 'security'; });
                    if (clickedS) return JSON.stringify({ ok: true, step: 'security', label: clickedS });
                }
                return JSON.stringify({ ok: false, reason: 'menu_item_not_found' });
            } catch (e) {
                return JSON.stringify({ ok: false, reason: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Selects "Apply on all devices" or "Apply on specified devices" radio on Huawei DN8245V-56 Parental Control.
     */
    fun buildApplyNativeParentalScopeScript(applyAll: Boolean): String {
        val flag = if (applyAll) "true" else "false"
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var wantAll = $flag;
                    for (var wi = 0; wi < wins.length; wi++) {
                        var w = wins[wi], d = w.document;
                        if (!d || !d.body) continue;
                        var radios = d.querySelectorAll('input[type="radio"]');
                        for (var ri = 0; ri < radios.length; ri++) {
                            var r = radios[ri];
                            var lbl = '';
                            if (r.parentElement) lbl += ' ' + String(r.parentElement.innerText || r.parentElement.textContent || '');
                            if (r.id) {
                                var lblEl = d.querySelector('label[for="' + r.id + '"]');
                                if (lblEl) lbl += ' ' + String(lblEl.innerText || '');
                            }
                            lbl = (lbl + ' ' + (r.id || '') + ' ' + (r.value || '')).toLowerCase();
                            var isAll = lbl.indexOf('all device') >= 0 || lbl.indexOf('all_dev') >= 0 || r.id === 'RadioAll' || r.value === 'All';
                            var isSpec = lbl.indexOf('specified device') >= 0 || lbl.indexOf('specific') >= 0 || r.id === 'RadioSpecified';
                            if ((wantAll && isAll) || (!wantAll && isSpec)) {
                                if (!r.checked) {
                                    r.click();
                                    r.checked = true;
                                    r.dispatchEvent(new w.Event('change', { bubbles: true }));
                                }
                                return JSON.stringify({ ok: true, matched: wantAll ? 'all' : 'specified', id: r.id || '' });
                            }
                        }
                    }
                    return JSON.stringify({ ok: false, reason: 'scope_radio_not_found' });
                } catch (e) {
                    return JSON.stringify({ ok: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Adds a device MAC + description in the Device section of Huawei DN8245V-56 Parental Control.
     */
    fun buildAddNativeParentalDeviceScript(mac: String, description: String): String {
        val safeMac = RouterSecurityHelper.quoteForJs(RouterSecurityHelper.normalizeMac(mac))
        val safeDesc = RouterSecurityHelper.quoteForJs(description.take(30))
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var targetMac = $safeMac.toUpperCase();
                    var descVal = $safeDesc;

                    for (var wi = 0; wi < wins.length; wi++) {
                        var w = wins[wi], d = w.document;
                        if (!d || !d.body) continue;
                        var bodyText = String(d.body.innerText || '');
                        if (bodyText.toLowerCase().indexOf('parental control') < 0 &&
                            String((d.location && d.location.href) || '').toLowerCase().indexOf('parental') < 0) continue;

                        if (bodyText.toUpperCase().replace(/-/g, ':').indexOf(targetMac) >= 0) {
                            return JSON.stringify({ ok: true, alreadyExists: true });
                        }

                        // Find Device section "New" button (typically first New button before Time Period)
                        var newBtn = d.querySelector('#Newbutton, #btnNewDevice, input[id*="New" i], button[id*="New" i], input[value="New" i]');
                        if (newBtn && __isBtnEnabled(newBtn, w)) {
                            newBtn.click();
                        }

                        // Try selecting MAC from dropdown or typing into MAC input
                        var sel = d.querySelector('select[id*="Mac" i], select[id*="Dev" i], select[name*="Mac" i], select[name*="Dev" i]');
                        var filledMac = false;
                        if (sel && sel.options) {
                            for (var oi = 0; oi < sel.options.length; oi++) {
                                var optTxt = (String(sel.options[oi].value || '') + ' ' + String(sel.options[oi].text || '')).toUpperCase().replace(/-/g, ':');
                                if (optTxt.indexOf(targetMac) >= 0) {
                                    sel.selectedIndex = oi;
                                    sel.dispatchEvent(new w.Event('change', { bubbles: true }));
                                    filledMac = true;
                                    break;
                                }
                            }
                            if (!filledMac) {
                                for (var oi2 = 0; oi2 < sel.options.length; oi2++) {
                                    var mt = String(sel.options[oi2].text || '').toLowerCase();
                                    if (mt.indexOf('manual') >= 0 || mt.indexOf('custom') >= 0) {
                                        sel.selectedIndex = oi2;
                                        sel.dispatchEvent(new w.Event('change', { bubbles: true }));
                                        break;
                                    }
                                }
                            }
                        }
                        if (!filledMac) {
                            var macInput = d.querySelector('#MacAddr, #SourceMACAddress, input[id*="Mac" i][type="text"], input[name*="Mac" i][type="text"]');
                            if (macInput && !macInput.disabled) {
                                __setInputVal(macInput, w, targetMac);
                                filledMac = true;
                            }
                        }
                        if (!filledMac) {
                            return JSON.stringify({ ok: false, reason: 'device_mac_control_not_found' });
                        }
                        var descInput = d.querySelector('#Description, #DevDesc, input[id*="Desc" i][type="text"], input[name*="Desc" i][type="text"]');
                        if (descInput && !descInput.disabled && descVal) {
                            __setInputVal(descInput, w, descVal);
                        }
                        // Click first visible Apply button near device form
                        var applyBtns = d.querySelectorAll('#btnApply_ex, #btnApply, input[value="Apply" i], button');
                        for (var ab = 0; ab < applyBtns.length; ab++) {
                            var b = applyBtns[ab];
                            var lbl = String(b.value || b.innerText || b.textContent || '').trim().toLowerCase();
                            if (lbl === 'apply' && __isBtnEnabled(b, w)) {
                                b.click();
                                return JSON.stringify({ ok: true, submitted: true, method: 'click:' + (b.id || 'apply') });
                            }
                        }
                        return JSON.stringify({ ok: false, reason: 'device_apply_button_not_found' });
                    }
                    return JSON.stringify({ ok: false, reason: 'parental_page_not_found' });
                } catch (e) {
                    return JSON.stringify({ ok: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Opens the "Internet Access Time Period" New form on Huawei DN8245V-56 Parental Control,
     * fills Start Time (HH:MM), End Time (HH:MM), Everyday or Sun..Sat checkboxes, and clicks Apply.
     */
    fun buildAddNativeParentalTimeWindowScript(
        startHour: Int,
        startMinute: Int,
        endHour: Int,
        endMinute: Int,
        everyday: Boolean,
        sunToSat: List<Boolean>
    ): String {
        val sh = String.format(java.util.Locale.US, "%02d", startHour.coerceIn(0, 23))
        val sm = String.format(java.util.Locale.US, "%02d", startMinute.coerceIn(0, 59))
        val eh = String.format(java.util.Locale.US, "%02d", endHour.coerceIn(0, 23))
        val em = String.format(java.util.Locale.US, "%02d", endMinute.coerceIn(0, 59))
        val allDaysJs = if (everyday) "true" else "false"
        val daysArrJs = (0..6).joinToString(",") { idx -> if (sunToSat.getOrNull(idx) == true) "true" else "false" }

        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var sh = '$sh', sm = '$sm', eh = '$eh', em = '$em';
                    var everyday = $allDaysJs;
                    var daysFlags = [$daysArrJs]; // [Sun, Mon, Tue, Wed, Thu, Fri, Sat]
                    var dayTokens = [
                        ['sun'], ['mon'], ['tue', 'tues'], ['wed'], ['thu', 'thur'], ['fri'], ['sat']
                    ];

                    function findRowByLabel(doc, labelText) {
                        var rows = doc.querySelectorAll('tr');
                        for (var i = 0; i < rows.length; i++) {
                            var txt = String(rows[i].innerText || '').toLowerCase();
                            if (txt.indexOf(labelText) >= 0) return rows[i];
                        }
                        return null;
                    }

                    for (var wi = 0; wi < wins.length; wi++) {
                        var w = wins[wi], d = w.document;
                        if (!d || !d.body) continue;
                        var bodyLow = String(d.body.innerText || '').toLowerCase();
                        if (bodyLow.indexOf('time period') < 0 && bodyLow.indexOf('start time') < 0) continue;

                        // Ensure Time Period form is visible; click New button associated with Time Period if needed
                        var startRow = findRowByLabel(d, 'start time');
                        var endRow = findRowByLabel(d, 'end time');
                        if (!startRow || !endRow) {
                            var allNew = d.querySelectorAll('input[value="New" i], button');
                            for (var nb = 0; nb < allNew.length; nb++) {
                                var btn = allNew[nb];
                                var lbl = String(btn.value || btn.innerText || btn.textContent || '').trim().toLowerCase();
                                if (lbl !== 'new' || !__isBtnEnabled(btn, w)) continue;
                                // Walk up to check if near "Internet Access Time Period"
                                var ctx = '';
                                var cur = btn;
                                for (var up = 0; up < 5 && cur; up++) {
                                    ctx += ' ' + String(cur.innerText || '').toLowerCase();
                                    cur = cur.parentElement;
                                }
                                if (ctx.indexOf('time period') >= 0 && ctx.indexOf('website filter') < 0) {
                                    btn.click();
                                    break;
                                }
                            }
                            startRow = findRowByLabel(d, 'start time');
                            endRow = findRowByLabel(d, 'end time');
                        }

                        // Check & uncheck Whole day checkbox if checked
                        var wholeRow = findRowByLabel(d, 'whole day');
                        if (wholeRow) {
                            var wCb = wholeRow.querySelector('input[type="checkbox"]');
                            if (wCb && wCb.checked) wCb.click();
                        }

                        // Fill Start Time HH:MM & End Time HH:MM
                        var sInputs = startRow ? startRow.querySelectorAll('input[type="text"], input:not([type]), input[type="number"]') : [];
                        var eInputs = endRow ? endRow.querySelectorAll('input[type="text"], input:not([type]), input[type="number"]') : [];

                        if (sInputs.length < 2) {
                            var hs = d.querySelector('#StartHour, #StartTimeHour, input[id*="StartHour" i], input[name*="StartHour" i]');
                            var ms = d.querySelector('#StartMinute, #StartTimeMin, input[id*="StartMin" i], input[name*="StartMin" i]');
                            if (hs && ms) sInputs = [hs, ms];
                        }
                        if (eInputs.length < 2) {
                            var he = d.querySelector('#EndHour, #EndTimeHour, input[id*="EndHour" i], input[name*="EndHour" i]');
                            var me = d.querySelector('#EndMinute, #EndTimeMin, input[id*="EndMin" i], input[name*="EndMin" i]');
                            if (he && me) eInputs = [he, me];
                        }
                        if (sInputs.length < 2 || eInputs.length < 2) {
                            return JSON.stringify({ ok: false, reason: 'time_inputs_not_found', sLen: sInputs.length, eLen: eInputs.length });
                        }

                        __setInputVal(sInputs[0], w, sh);
                        __setInputVal(sInputs[1], w, sm);
                        __setInputVal(eInputs[0], w, eh);
                        __setInputVal(eInputs[1], w, em);

                        // Configure Everyday / Repeat days checkboxes
                        var everyRow = findRowByLabel(d, 'everyday');
                        var everyCb = everyRow ? everyRow.querySelector('input[type="checkbox"]') : d.querySelector('#Everyday, input[id*="Everyday" i]');
                        if (everyCb) {
                            if (!!everyCb.checked !== everyday) {
                                everyCb.click();
                            }
                        }
                        if (!everyday) {
                            var cbs = d.querySelectorAll('input[type="checkbox"]');
                            for (var ci = 0; ci < cbs.length; ci++) {
                                var cb = cbs[ci];
                                if (cb === everyCb) continue;
                                var meta = ((cb.id || '') + ' ' + (cb.name || '') + ' ' +
                                    (cb.nextSibling && cb.nextSibling.textContent ? cb.nextSibling.textContent : '') + ' ' +
                                    (cb.parentElement ? cb.parentElement.innerText || '' : '')).toLowerCase();
                                for (var di = 0; di < dayTokens.length; di++) {
                                    var matchedDay = false;
                                    for (var tk = 0; tk < dayTokens[di].length; tk++) {
                                        var tok = dayTokens[di][tk];
                                        if (meta.indexOf(tok) >= 0) { matchedDay = true; break; }
                                    }
                                    if (matchedDay && (meta.length < 30 || (cb.id || '').toLowerCase().indexOf(dayTokens[di][0]) >= 0)) {
                                        if (!!cb.checked !== daysFlags[di]) {
                                            cb.click();
                                        }
                                        break;
                                    }
                                }
                            }
                        }

                        // Click Apply button inside Time form (prefer button closest to Start/End Time)
                        var applyBtn = null;
                        var scopeNode = endRow || startRow;
                        for (var lv = 0; lv < 5 && scopeNode && !applyBtn; lv++) {
                            var cand = scopeNode.querySelectorAll('input[value="Apply" i], button[id*="Apply" i], input[id*="Apply" i], button');
                            for (var cbi = 0; cbi < cand.length; cbi++) {
                                var b2 = cand[cbi];
                                var t2 = String(b2.value || b2.innerText || b2.textContent || '').trim().toLowerCase();
                                if (t2 === 'apply' && __isBtnEnabled(b2, w)) {
                                    applyBtn = b2;
                                    break;
                                }
                            }
                            scopeNode = scopeNode.parentElement;
                        }
                        if (!applyBtn) {
                            return JSON.stringify({ ok: false, reason: 'time_apply_button_not_found' });
                        }
                        applyBtn.click();
                        return JSON.stringify({
                            ok: true,
                            submitted: true,
                            window: sh + ':' + sm + '-' + eh + ':' + em,
                            everyday: everyday,
                            method: 'click:' + (applyBtn.id || 'apply')
                        });
                    }
                    return JSON.stringify({ ok: false, reason: 'parental_time_section_not_found' });
                } catch (e) {
                    return JSON.stringify({ ok: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }
}
