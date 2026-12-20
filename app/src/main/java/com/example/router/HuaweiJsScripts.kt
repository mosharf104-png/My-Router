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
    """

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
                    function pickVisible(doc, win, selectors) {
                        for (var s = 0; s < selectors.length; s++) {
                            var list = doc.querySelectorAll(selectors[s]);
                            for (var i = 0; i < list.length; i++) {
                                if (__isVisible(list[i], win) && !list[i].disabled) return list[i];
                            }
                        }
                        return null;
                    }

                    var wins = [];
                    __gatherWins(window, wins, 0);
                    var targetWin = null, userEl = null, passEl = null, hasCaptcha = false;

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
                        var w = wins[wi], d = w.document;
                        var p = pickVisible(d, w, passSelectors);
                        if (p) {
                            var u = pickVisible(d, w, userSelectors);
                            if (u) {
                                targetWin = w; userEl = u; passEl = p;
                                var caps = d.querySelectorAll(
                                    'img[src*="captcha" i], img[src*="checkcode" i], img[src*="validatecode" i], ' +
                                    'input[name*="captcha" i], input[name*="checkcode" i], input[id*="captcha" i]'
                                );
                                for (var c = 0; c < caps.length; c++) {
                                    if (__isVisible(caps[c], w)) { hasCaptcha = true; break; }
                                }
                                break;
                            }
                        }
                    }

                    if (!userEl || !passEl || !targetWin) {
                        return JSON.stringify({ filled: false, submitted: false, reason: 'no_visible_inputs', title: document.title || '' });
                    }
                    __setInputVal(userEl, targetWin, $safeUser);
                    __setInputVal(passEl, targetWin, $safePass);
                    if (hasCaptcha) {
                        return JSON.stringify({ filled: true, submitted: false, hasCaptcha: true, reason: 'captcha_detected' });
                    }

                    var submitted = false, method = 'none';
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
                                if (!__isVisible(cand, targetWin)) continue;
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
                    return JSON.stringify({ filled: true, submitted: submitted, hasCaptcha: false, method: method, title: document.title || '' });
                } catch (e) {
                    return JSON.stringify({ filled: false, submitted: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Collects real data from the current Huawei page and all accessible same-origin iframes:
     * Device Info, DSL stats, Connected Devices, Wi-Fi SSIDs/flags/channels/security, and MAC Filter list.
     */
    val EXTRACT_LIVE_DATA_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var docs = [], wins = [];
                __gatherDocs(window, docs, 0);
                __gatherWins(window, wins, 0);
                var tables = [];
                var inputs = [];
                var checkboxes = [];
                var selects = [];
                var urlLow = (window.location.href || '').toLowerCase();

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
                }

                function findPairValue(keys) {
                    for (var i = 0; i < tables.length; i++) {
                        var row = tables[i];
                        var label = (row[0] || '').toLowerCase();
                        for (var j = 0; j < keys.length; j++) {
                            if (label.indexOf(keys[j].toLowerCase()) >= 0 && row[1] && row[1] !== ':') {
                                var val = row[1].replace(/^:\s*/, '').trim();
                                if (val) return val;
                            }
                        }
                    }
                    return null;
                }

                var model = findPairValue(['device model', 'product class', 'device type', 'model', 'طراز الجهاز']);
                var hwVer = findPairValue(['hardware version', 'إصدار الأجهزة']);
                var swVer = findPairValue(['software version', 'firmware version', 'إصدار البرنامج']);
                var serial = findPairValue(['serial number', 'device sn', 'ont sn', 'sn']);
                var uptime = findPairValue(['uptime', 'system up time', 'device up time', 'مدة التشغيل']);
                var wanIp = findPairValue(['ip address', 'wan ip', 'external ip', 'ipv4 address']);
                if (wanIp && (wanIp.indexOf('192.168.') === 0 || wanIp.indexOf('10.') === 0 || wanIp.indexOf(':') >= 0)) {
                    // Skip LAN IPs when looking for WAN IP
                    if (!findPairValue(['external ip', 'wan ip'])) wanIp = null;
                }
                var wanStatus = findPairValue(['wan status', 'connection status', 'ipv4 status', 'link status']);
                var dslStatus = findPairValue(['dsl status', 'line status', 'modulation', 'xdsl', 'synchronization']);
                var downRate = findPairValue(['actual rate(kbps)', 'downstream rate', 'downstream current rate', 'line rate (down)', 'downstream actual']);
                var upRate = findPairValue(['upstream rate', 'upstream current rate', 'line rate (up)', 'upstream actual']);
                var maxDown = findPairValue(['attainable rate', 'max rate', 'maximum rate', 'downstream max']);
                var maxUp = findPairValue(['upstream attainable', 'upstream max']);
                var snrDown = findPairValue(['snr margin', 'noise margin', 'downstream snr']);
                var snrUp = findPairValue(['upstream snr', 'upstream noise margin']);
                var attDown = findPairValue(['line attenuation', 'attenuation', 'downstream attenuation']);
                var attUp = findPairValue(['upstream attenuation']);

                var devices = [];
                var macRules = [];
                var macRegex = /([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})/;
                var ipRegex = /\b(?:192\.168|10\.|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b/;
                var seenMacs = {};
                var isMacFilterPage = urlLow.indexOf('macfilter') >= 0;

                for (var i = 0; i < tables.length; i++) {
                    var rowStr = tables[i].join(' | ');
                    var mMatch = rowStr.match(macRegex);
                    if (!mMatch) continue;
                    var mac = mMatch[0].toUpperCase();
                    var iMatch = rowStr.match(ipRegex);
                    if (iMatch) {
                        if (!seenMacs[mac]) {
                            seenMacs[mac] = true;
                            var ip = iMatch[0];
                            var nameCandidate = '';
                            for (var cc = 0; cc < tables[i].length; cc++) {
                                var cell = tables[i][cc];
                                if (cell !== mMatch[0] && cell !== ip && cell.length >= 2 && cell.length <= 40 && !/^\d+$/.test(cell)) {
                                    nameCandidate = cell;
                                    break;
                                }
                            }
                            var connType = 'غير محدد';
                            var rLow = rowStr.toLowerCase();
                            if (rLow.indexOf('5g') >= 0 || rLow.indexOf('wlan5') >= 0) connType = '5GHz';
                            else if (rLow.indexOf('2.4') >= 0 || rLow.indexOf('wlan1') >= 0 || rLow.indexOf('ssid1') >= 0) connType = '2.4GHz';
                            else if (rLow.indexOf('wlan') >= 0 || rLow.indexOf('ssid') >= 0 || rLow.indexOf('wi-fi') >= 0) connType = 'Wi-Fi';
                            else if (rLow.indexOf('lan') >= 0 || rLow.indexOf('eth') >= 0) connType = 'LAN';
                            devices.push({ name: nameCandidate || ('جهاز ' + ip), ip: ip, mac: mac, type: connType });
                        }
                    } else if (isMacFilterPage) {
                        var label = tables[i].filter(function(cell) { return cell !== mMatch[0] && cell.length < 40; }).slice(0, 1).join('');
                        macRules.push({ mac: mac, label: label });
                    }
                }

                // Extract real JS-array Huawei device entries if available (UserDevices / GetLanUserDevInfo)
                for (var wi = 0; wi < wins.length; wi++) {
                    var w = wins[wi];
                    var arrCandidates = [w.UserDevices, w.UserDevInfo, w.USERDeviceInfo, w.LanHostInfo];
                    for (var ai = 0; ai < arrCandidates.length; ai++) {
                        var arr = arrCandidates[ai];
                        if (!arr || !arr.length) continue;
                        for (var idx = 0; idx < arr.length; idx++) {
                            var dev = arr[idx];
                            if (!dev || typeof dev !== 'object') continue;
                            var dMac = String(dev.MacAddr || dev.MACAddress || dev.mac || '').toUpperCase();
                            var dIp = String(dev.IpAddr || dev.IPAddress || dev.ip || '');
                            if (dMac && macRegex.test(dMac) && dIp && ipRegex.test(dIp) && !seenMacs[dMac]) {
                                seenMacs[dMac] = true;
                                var port = String(dev.Port || dev.PortType || dev.InterfaceType || '').toLowerCase();
                                var dtype = 'غير محدد';
                                if (port.indexOf('5') >= 0) dtype = '5GHz';
                                else if (port.indexOf('2.4') >= 0 || port.indexOf('ssid1') >= 0) dtype = '2.4GHz';
                                else if (port.indexOf('wlan') >= 0 || port.indexOf('ssid') >= 0) dtype = 'Wi-Fi';
                                else if (port.indexOf('lan') >= 0 || port.indexOf('eth') >= 0) dtype = 'LAN';
                                devices.push({
                                    name: String(dev.HostName || dev.DeviceName || dev.Name || ('جهاز ' + dIp)).trim(),
                                    ip: dIp,
                                    mac: dMac,
                                    type: dtype
                                });
                            }
                        }
                    }
                }

                var wifi24 = null, wifi5 = null;
                var wifiEnabled = null, wifiHidden = null, wifiChannel = null, wifiSecurity = null;
                var is5gPage = urlLow.indexOf('?5g') >= 0 || urlLow.indexOf('wlan5') >= 0;
                var is24Page = urlLow.indexOf('?2g') >= 0 || urlLow.indexOf('wlan2') >= 0;

                for (var k = 0; k < inputs.length; k++) {
                    var item = inputs[k];
                    var key = (item.id + ' ' + item.name).toLowerCase();
                    if (key.indexOf('ssid') >= 0 && key.indexOf('index') < 0 && item.value.length > 0 && item.value.length <= 64) {
                        if (is5gPage || key.indexOf('5g') >= 0 || key.indexOf('wlan5') >= 0) {
                            if (!wifi5) wifi5 = item.value;
                        } else if (is24Page || !wifi24) {
                            wifi24 = item.value;
                        } else if (!wifi5 && item.value !== wifi24) {
                            wifi5 = item.value;
                        }
                    }
                }

                for (var ci2 = 0; ci2 < checkboxes.length; ci2++) {
                    var cItem = checkboxes[ci2];
                    var cKey = (cItem.id + ' ' + cItem.name).toLowerCase();
                    if (cKey.indexOf('enablessid') >= 0 || cKey.indexOf('wl_enable') >= 0 || cKey === 'enable') {
                        wifiEnabled = cItem.checked;
                    }
                    if (cKey.indexOf('hide') >= 0 || cKey.indexOf('broadcast') >= 0) {
                        wifiHidden = (cKey.indexOf('broadcast') >= 0) ? !cItem.checked : cItem.checked;
                    }
                }
                for (var si = 0; si < selects.length; si++) {
                    var sItem = selects[si];
                    var sKey = (sItem.id + ' ' + sItem.name).toLowerCase();
                    if (!wifiChannel && sKey.indexOf('channel') >= 0) wifiChannel = sItem.text || sItem.value;
                    if (!wifiSecurity && (sKey.indexOf('auth') >= 0 || sKey.indexOf('encrypt') >= 0 || sKey.indexOf('beacon') >= 0)) wifiSecurity = sItem.text || sItem.value;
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
                    wifiHidden: wifiHidden,
                    wifiChannel: wifiChannel,
                    wifiSecurity: wifiSecurity,
                    docsScanned: docs.length,
                    rowsScanned: tables.length,
                    pageUrl: window.location.href || ''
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
                        var hideCb = targetDoc.querySelector('#wlHide, #wlBroadcast, input[id*="Hide" i][type="checkbox"]');
                        if (hideCb && hideCb.checked !== desiredHide) {
                            hideCb.click();
                            changed.push('hidden');
                        } else {
                            var bcCb = targetDoc.querySelector('input[id*="Broadcast" i][type="checkbox"]');
                            if (bcCb && bcCb.checked !== !desiredHide) {
                                bcCb.click();
                                changed.push('broadcast');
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
     * Triggers the real Reboot/Restart button on Huawei's reset.asp page inside the authenticated session.
     */
    val TRIGGER_REBOOT_JS: String = """
        (function() {
            try {
                $SHARED_DOM_HELPERS
                var wins = [];
                __gatherWins(window, wins, 0);
                for (var wi = 0; wi < wins.length; wi++) {
                    var w = wins[wi], d = w.document;
                    var btn = d.querySelector('#btnReboot, #RebootButton, #reboot, input[value*="Reboot" i], input[value*="Restart" i], button[id*="reboot" i]');
                    if (btn) {
                        btn.click();
                        return JSON.stringify({ ok: true, method: 'click:' + (btn.id || btn.value || 'btn') });
                    }
                    var allBtns = d.querySelectorAll('button, input[type="button"], input[type="submit"]');
                    for (var i = 0; i < allBtns.length; i++) {
                        var lbl = (allBtns[i].innerText || allBtns[i].value || '').toLowerCase();
                        if (lbl.indexOf('reboot') >= 0 || lbl.indexOf('restart') >= 0 || lbl.indexOf('إعادة تشغيل') >= 0) {
                            allBtns[i].click();
                            return JSON.stringify({ ok: true, method: 'label:' + lbl });
                        }
                    }
                    if (typeof w.Reboot === 'function') {
                        w.Reboot();
                        return JSON.stringify({ ok: true, method: 'fn:Reboot' });
                    }
                }
                return JSON.stringify({ ok: false, reason: 'reboot_button_not_found' });
            } catch (e) {
                return JSON.stringify({ ok: false, reason: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Adds a MAC address rule directly on the authenticated Huawei MAC Filter page.
     */
    fun buildAddMacFilterScript(macAddress: String): String {
        val safeMac = RouterSecurityHelper.quoteForJs(macAddress.trim().uppercase())
        return """
            (function() {
                try {
                    $SHARED_DOM_HELPERS
                    var wins = [];
                    __gatherWins(window, wins, 0);
                    for (var wi = 0; wi < wins.length; wi++) {
                        var w = wins[wi], d = w.document;
                        var newBtn = d.querySelector('#Newbutton, input[value="New"], button[id*="New" i]');
                        var macInput = d.querySelector('#SourceMACAddress, #MacAddress, #MACAddress, input[id*="mac" i][type="text"], input[name*="mac" i][type="text"]');
                        if (!macInput && newBtn) {
                            newBtn.click();
                            macInput = d.querySelector('#SourceMACAddress, #MacAddress, #MACAddress, input[id*="mac" i][type="text"], input[name*="mac" i][type="text"]');
                        }
                        if (macInput) {
                            __setInputVal(macInput, w, $safeMac);
                            var applyBtn = d.querySelector('#btnApply_ex, #btnApply, #btnApplySubmit, input[value="Apply"], button[id*="Apply" i]');
                            if (applyBtn) {
                                applyBtn.click();
                                return JSON.stringify({ ok: true, method: 'apply' });
                            }
                            return JSON.stringify({ ok: false, reason: 'apply_button_not_found' });
                        }
                    }
                    return JSON.stringify({ ok: false, reason: 'mac_form_not_found' });
                } catch (e) {
                    return JSON.stringify({ ok: false, reason: String(e) });
                }
            })();
        """.trimIndent()
    }

    /**
     * Tries to click a matching navigation link/menu item inside the live Huawei interface
     * (including same-origin iframes/frames), falling back to reporting not_found.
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
}
