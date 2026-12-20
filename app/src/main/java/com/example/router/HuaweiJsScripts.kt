package com.example.router

/**
 * Same-origin JavaScript helpers for interacting with the Huawei DN8245V-56 (WE Egypt) web console.
 * Supports main document and same-origin iframes/frames across firmware revisions.
 * All dynamic user inputs are always encoded with RouterSecurityHelper.quoteForJs(...).
 * No credentials are ever returned to or logged by these scripts.
 */
object HuaweiJsScripts {

    /**
     * Detects whether the currently loaded page is still a login screen, shows an auth error or
     * Captcha challenge, or has entered the authenticated Huawei router dashboard.
     */
    val DETECT_PAGE_STATE_JS: String = """
        (function() {
            try {
                function gatherDocs(win, out, depth) {
                    if (!win || depth > 3) return;
                    try {
                        var d = win.document;
                        if (d && out.indexOf(d) < 0) out.push(d);
                        var frames = d ? d.querySelectorAll('iframe, frame') : [];
                        for (var i = 0; i < frames.length; i++) {
                            try {
                                if (frames[i].contentWindow) {
                                    gatherDocs(frames[i].contentWindow, out, depth + 1);
                                }
                            } catch (_) {}
                        }
                    } catch (_) {}
                }
                function isVisible(el) {
                    if (!el) return false;
                    var style = (el.ownerDocument.defaultView || window).getComputedStyle(el);
                    if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
                    var r = el.getBoundingClientRect();
                    return r.width > 0 && r.height > 0;
                }

                var docs = [];
                gatherDocs(window, docs, 0);
                var url = (window.location.href || '').toLowerCase();
                var fullText = '';
                var visiblePass = false;
                var hasCaptcha = false;
                var hasLogoutOrNav = false;
                var errText = '';
                var hasFrames = document.querySelectorAll('iframe, frame').length > 0;

                for (var di = 0; di < docs.length; di++) {
                    var doc = docs[di];
                    var t = doc.body ? (doc.body.innerText || '') : '';
                    fullText += '\n' + t;

                    var passInputs = doc.querySelectorAll('input[type="password"]');
                    for (var i = 0; i < passInputs.length; i++) {
                        if (isVisible(passInputs[i])) {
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
                        if (isVisible(capEls[ci])) {
                            hasCaptcha = true;
                            break;
                        }
                    }

                    if (!errText) {
                        var errNodes = doc.querySelectorAll(
                            '#errnote, #err_info, #errormessage, #errtip, #ErrorMsg, #logincheck, ' +
                            '.error_msg, .login-error, #div_err, #error_msg, #ErrText, #tip_info'
                        );
                        for (var ei = 0; ei < errNodes.length; ei++) {
                            if (isVisible(errNodes[ei])) {
                                var candidate = (errNodes[ei].innerText || '').replace(/\s+/g, ' ').trim();
                                if (candidate.length >= 3) {
                                    errText = candidate;
                                    break;
                                }
                            }
                        }
                    }

                    var navHit = doc.querySelector(
                        '#headerLogout, #logout, #btnLogout, #Logout, a[href*="logout" i], ' +
                        'iframe[src*="wlaninfo" i], iframe[src*="deviceinfo" i], iframe[src*="main" i], ' +
                        'iframe[id="menuIframe"], iframe[name="menuIframe"], frame[name="mainFrame"], ' +
                        '#menu_top, #SecondMenuInfo, #headerTab'
                    );
                    if (navHit) hasLogoutOrNav = true;
                }

                var lower = fullText.toLowerCase();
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
                        var matched = false;
                        for (var ki = 0; ki < errKeywords.length; ki++) {
                            if (ll.indexOf(errKeywords[ki]) >= 0) {
                                matched = true;
                                break;
                            }
                        }
                        if (matched) {
                            errText = rawLine;
                            break;
                        }
                    }
                }

                var hasStrongMenuText = (
                    lower.indexOf('logout') >= 0 ||
                    lower.indexOf('log out') >= 0 ||
                    lower.indexOf('sign out') >= 0 ||
                    lower.indexOf('device info') >= 0 ||
                    lower.indexOf('system tools') >= 0 ||
                    lower.indexOf('wan info') >= 0 ||
                    lower.indexOf('wlan info') >= 0 ||
                    lower.indexOf('status overview') >= 0 ||
                    lower.indexOf('user device info') >= 0 ||
                    fullText.indexOf('تسجيل الخروج') >= 0 ||
                    fullText.indexOf('حالة الجهاز') >= 0 ||
                    fullText.indexOf('معلومات الجهاز') >= 0
                );

                var isLoginUrl = url.indexOf('login') >= 0;
                var isDashboardUrl = (
                    url.indexOf('index.asp') >= 0 && !visiblePass
                ) || url.indexOf('main.asp') >= 0 || url.indexOf('deviceinfo') >= 0 ||
                    url.indexOf('wlaninfo') >= 0 || url.indexOf('userdevinfo') >= 0;

                var status = 'unknown';
                if (!visiblePass && (hasLogoutOrNav || hasStrongMenuText || isDashboardUrl)) {
                    status = 'authenticated';
                } else if (visiblePass) {
                    status = 'login';
                } else if (hasFrames && !isLoginUrl && docs.length > 1) {
                    status = 'authenticated';
                } else if (isLoginUrl) {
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
                    function gatherWins(win, out, depth) {
                        if (!win || depth > 3) return;
                        try {
                            if (win.document && out.indexOf(win) < 0) out.push(win);
                            var frames = win.document ? win.document.querySelectorAll('iframe, frame') : [];
                            for (var i = 0; i < frames.length; i++) {
                                try {
                                    if (frames[i].contentWindow) gatherWins(frames[i].contentWindow, out, depth + 1);
                                } catch (_) {}
                            }
                        } catch (_) {}
                    }
                    function isVisible(el, win) {
                        if (!el) return false;
                        var style = win.getComputedStyle(el);
                        if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
                        var r = el.getBoundingClientRect();
                        return r.width > 0 && r.height > 0;
                    }
                    function pickVisible(doc, win, selectors) {
                        for (var s = 0; s < selectors.length; s++) {
                            var list = doc.querySelectorAll(selectors[s]);
                            for (var i = 0; i < list.length; i++) {
                                if (isVisible(list[i], win) && !list[i].disabled) return list[i];
                            }
                        }
                        return null;
                    }
                    function setVal(el, win, val) {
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

                    var wins = [];
                    gatherWins(window, wins, 0);
                    var targetWin = null;
                    var userEl = null;
                    var passEl = null;
                    var hasCaptcha = false;

                    var userSelectors = [
                        '#txt_Username', '#txt_username', '#user_name', '#UserName', '#username',
                        '#pc-login-user', '#Frm_Username', '#login_username',
                        'input[name="Username"]', 'input[name="username"]', 'input[name="UserName"]',
                        'input[name*="user" i]', 'input[id*="user" i]',
                        'input[type="text"]', 'input[type="email"]'
                    ];
                    var passSelectors = [
                        '#txt_Password', '#txt_password', '#Password', '#password',
                        '#pc-login-password', '#Frm_Password', '#login_password',
                        'input[name="Password"]', 'input[name="password"]',
                        'input[type="password"]'
                    ];

                    for (var wi = 0; wi < wins.length; wi++) {
                        var w = wins[wi];
                        var d = w.document;
                        var p = pickVisible(d, w, passSelectors);
                        if (p) {
                            var u = pickVisible(d, w, userSelectors);
                            if (u) {
                                targetWin = w;
                                userEl = u;
                                passEl = p;
                                var caps = d.querySelectorAll(
                                    'img[src*="captcha" i], img[src*="checkcode" i], img[src*="validatecode" i], ' +
                                    'input[name*="captcha" i], input[name*="checkcode" i], input[id*="captcha" i]'
                                );
                                for (var c = 0; c < caps.length; c++) {
                                    if (isVisible(caps[c], w)) { hasCaptcha = true; break; }
                                }
                                break;
                            }
                        }
                    }

                    if (!userEl || !passEl || !targetWin) {
                        return JSON.stringify({
                            filled: false,
                            submitted: false,
                            reason: 'no_visible_inputs',
                            winsCount: wins.length,
                            title: document.title || ''
                        });
                    }

                    if (hasCaptcha) {
                        setVal(userEl, targetWin, $safeUser);
                        setVal(passEl, targetWin, $safePass);
                        return JSON.stringify({
                            filled: true,
                            submitted: false,
                            hasCaptcha: true,
                            reason: 'captcha_detected'
                        });
                    }

                    setVal(userEl, targetWin, $safeUser);
                    setVal(passEl, targetWin, $safePass);

                    var submitted = false;
                    var method = 'none';
                    if ($autoSubmit) {
                        var d2 = targetWin.document;
                        var btnSelectors = [
                            '#loginbutton', '#button', '#btn_login', '#btnLogin', '#btn_Login',
                            '#pc-login-btn', '#LoginId', '#loginBtn',
                            'button[type="submit"]', 'input[type="submit"]',
                            'input[type="button"][onclick*="login" i]',
                            'input[type="button"][onclick*="submit" i]',
                            'button.login', '.login-btn', '#submit'
                        ];
                        var btn = pickVisible(d2, targetWin, btnSelectors);

                        if (!btn) {
                            var candidates = d2.querySelectorAll('button, input[type="button"], a, div[onclick], span[onclick]');
                            var btnWords = ['log in', 'login', 'sign in', 'تسجيل الدخول', 'دخول'];
                            for (var bi = 0; bi < candidates.length; bi++) {
                                var cand = candidates[bi];
                                if (!isVisible(cand, targetWin)) continue;
                                var label = ((cand.innerText || cand.value || '')).toLowerCase().trim();
                                if (label.length > 0 && label.length <= 24) {
                                    for (var bw = 0; bw < btnWords.length; bw++) {
                                        if (label === btnWords[bw] || label.indexOf(btnWords[bw]) >= 0) {
                                            btn = cand;
                                            break;
                                        }
                                    }
                                }
                                if (btn) break;
                            }
                        }

                        if (btn) {
                            btn.click();
                            submitted = true;
                            method = 'click:' + (btn.id || btn.tagName);
                        } else if (typeof targetWin.LoginSubmit === 'function') {
                            targetWin.LoginSubmit('loginbutton');
                            submitted = true;
                            method = 'LoginSubmit';
                        } else if (typeof targetWin.SubmitForm === 'function') {
                            targetWin.SubmitForm();
                            submitted = true;
                            method = 'SubmitForm';
                        } else if (passEl.form) {
                            passEl.form.submit();
                            submitted = true;
                            method = 'form.submit';
                        } else {
                            var enterEvt = new targetWin.KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true });
                            passEl.dispatchEvent(enterEvt);
                            submitted = true;
                            method = 'enterKey';
                        }
                    }

                    return JSON.stringify({
                        filled: true,
                        submitted: submitted,
                        hasCaptcha: false,
                        method: method,
                        title: document.title || ''
                    });
                } catch (e) {
                    return JSON.stringify({ filled: false, submitted: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Collects text from the main document plus accessible same-origin iframes/frames and extracts
     * real Huawei DN8245V-56 metrics (device info, WAN IP, uptime, DSL stats, connected devices, Wi-Fi SSIDs).
     */
    val EXTRACT_LIVE_DATA_JS: String = """
        (function() {
            try {
                function gatherDocs(win, out, depth) {
                    if (!win || depth > 3) return;
                    try {
                        var d = win.document;
                        if (d && out.indexOf(d) < 0) out.push(d);
                        var frames = d ? d.querySelectorAll('iframe, frame') : [];
                        for (var i = 0; i < frames.length; i++) {
                            try {
                                if (frames[i].contentWindow) {
                                    gatherDocs(frames[i].contentWindow, out, depth + 1);
                                }
                            } catch (_) {}
                        }
                    } catch (_) {}
                }
                var docs = [];
                gatherDocs(window, docs, 0);
                var tables = [];
                var inputs = [];
                for (var i = 0; i < docs.length; i++) {
                    var doc = docs[i];
                    var tRows = doc.querySelectorAll('tr');
                    for (var r = 0; r < tRows.length; r++) {
                        var cells = tRows[r].querySelectorAll('th, td');
                        var rowArr = [];
                        for (var c = 0; c < cells.length; c++) {
                            var txt = (cells[c].innerText || '').replace(/\s+/g, ' ').trim();
                            if (txt) rowArr.push(txt);
                        }
                        if (rowArr.length >= 2) tables.push(rowArr);
                    }
                    var ins = doc.querySelectorAll('input[type="text"], input[id*="ssid" i], input[name*="ssid" i]');
                    for (var k = 0; k < ins.length; k++) {
                        var inp = ins[k];
                        inputs.push({ id: inp.id || '', name: inp.name || '', value: inp.value || '' });
                    }
                }

                function findPairValue(keys) {
                    for (var i = 0; i < tables.length; i++) {
                        var row = tables[i];
                        var label = (row[0] || '').toLowerCase();
                        for (var j = 0; j < keys.length; j++) {
                            if (label.indexOf(keys[j].toLowerCase()) >= 0 && row[1]) {
                                return row[1];
                            }
                        }
                    }
                    return null;
                }

                var model = findPairValue(['device model', 'product class', 'model', 'طراز الجهاز']);
                var hwVer = findPairValue(['hardware version', 'إصدار الأجهزة']);
                var swVer = findPairValue(['software version', 'firmware version', 'إصدار البرنامج']);
                var serial = findPairValue(['serial number', 'device sn', 'sn']);
                var uptime = findPairValue(['uptime', 'system up time', 'مدة التشغيل']);
                var wanIp = findPairValue(['ip address', 'wan ip', 'external ip']);
                var wanStatus = findPairValue(['wan status', 'connection status', 'ipv4 status', 'link status']);
                var dslStatus = findPairValue(['dsl status', 'line status', 'modulation', 'xdsl']);
                var downRate = findPairValue(['actual rate(kbps)', 'downstream rate', 'downstream current rate', 'line rate (down)']);
                var upRate = findPairValue(['upstream rate', 'upstream current rate', 'line rate (up)']);
                var maxDown = findPairValue(['attainable rate', 'max rate', 'maximum rate']);
                var snrDown = findPairValue(['snr margin', 'noise margin']);
                var attDown = findPairValue(['attenuation', 'line attenuation']);

                var devices = [];
                var macRegex = /([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})/;
                var ipRegex = /\b(?:192\.168|10\.|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b/;
                var seenMacs = {};
                for (var i = 0; i < tables.length; i++) {
                    var rowStr = tables[i].join(' | ');
                    var mMatch = rowStr.match(macRegex);
                    var iMatch = rowStr.match(ipRegex);
                    if (mMatch && iMatch) {
                        var mac = mMatch[0].toUpperCase();
                        if (!seenMacs[mac]) {
                            seenMacs[mac] = true;
                            var ip = iMatch[0];
                            var nameCandidate = tables[i].find(function(cell) {
                                return cell !== mMatch[0] && cell !== ip && cell.length >= 2 && cell.length <= 40;
                            }) || ('جهاز ' + ip);
                            var connType = 'غير محدد';
                            var rLow = rowStr.toLowerCase();
                            if (rLow.indexOf('5g') >= 0) connType = '5GHz';
                            else if (rLow.indexOf('2.4') >= 0) connType = '2.4GHz';
                            else if (rLow.indexOf('wlan') >= 0 || rLow.indexOf('ssid') >= 0 || rLow.indexOf('wi-fi') >= 0) connType = 'Wi-Fi';
                            else if (rLow.indexOf('lan') >= 0 || rLow.indexOf('eth') >= 0) connType = 'LAN';
                            devices.push({
                                name: nameCandidate,
                                ip: ip,
                                mac: mac,
                                type: connType
                            });
                        }
                    }
                }

                var wifi24 = null;
                var wifi5 = null;
                for (var k = 0; k < inputs.length; k++) {
                    var item = inputs[k];
                    var key = (item.id + ' ' + item.name).toLowerCase();
                    if (key.indexOf('ssid') >= 0 && item.value) {
                        if (key.indexOf('5g') >= 0 || key.indexOf('wlan5') >= 0 || (!wifi5 && wifi24)) {
                            wifi5 = item.value;
                        } else if (!wifi24) {
                            wifi24 = item.value;
                        }
                    }
                }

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
                    snrDown: snrDown,
                    attDown: attDown,
                    devices: devices,
                    wifi24Ssid: wifi24,
                    wifi5Ssid: wifi5,
                    docsScanned: docs.length,
                    rowsScanned: tables.length
                });
            } catch (e) {
                return JSON.stringify({ error: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Tries to click a matching navigation link/menu item inside the live Huawei interface
     * (including same-origin iframes/frames), falling back to reporting not_found.
     */
    fun buildNavigateMenuScript(keywords: List<String>): String {
        val jsArray = keywords.joinToString(",") { RouterSecurityHelper.quoteForJs(it.lowercase()) }
        return """
            (function() {
                try {
                    function gatherDocs(win, out, depth) {
                        if (!win || depth > 3) return;
                        try {
                            var d = win.document;
                            if (d && out.indexOf(d) < 0) out.push(d);
                            var frames = d ? d.querySelectorAll('iframe, frame') : [];
                            for (var i = 0; i < frames.length; i++) {
                                try {
                                    if (frames[i].contentWindow) gatherDocs(frames[i].contentWindow, out, depth + 1);
                                } catch (_) {}
                            }
                        } catch (_) {}
                    }
                    var kws = [$jsArray];
                    var docs = [];
                    gatherDocs(window, docs, 0);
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
}
