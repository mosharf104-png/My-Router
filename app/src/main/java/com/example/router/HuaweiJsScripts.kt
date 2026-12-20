package com.example.router

/**
 * Same-origin JavaScript helpers for interacting with the Huawei DN8245V-56 (WE Egypt) web console.
 * All dynamic user inputs are always encoded with RouterSecurityHelper.quoteForJs(...).
 * No credentials are ever returned to or logged by these scripts.
 */
object HuaweiJsScripts {

    /**
     * Detects whether the currently loaded page is still a login screen, shows an auth error,
     * or has entered the authenticated Huawei router dashboard.
     */
    val DETECT_PAGE_STATE_JS: String = """
        (function() {
            try {
                var url = (window.location.href || '').toLowerCase();
                var text = (document.body ? (document.body.innerText || '') : '');
                var passInputs = document.querySelectorAll('input[type="password"]');
                var visiblePass = false;
                for (var i = 0; i < passInputs.length; i++) {
                    var el = passInputs[i];
                    var style = window.getComputedStyle(el);
                    if (style.display !== 'none' && style.visibility !== 'hidden' && el.offsetParent !== null) {
                        visiblePass = true;
                        break;
                    }
                }
                var lower = text.toLowerCase();
                var errEl = document.querySelector('#errnote, #err_info, #logincheck, .error_msg, #div_err, #error_msg');
                var errText = errEl ? (errEl.innerText || '').trim() : '';
                if (!errText && (lower.indexOf('incorrect') >= 0 || lower.indexOf('invalid') >= 0 ||
                    lower.indexOf('password error') >= 0 || lower.indexOf('wrong') >= 0 ||
                    lower.indexOf('failed') >= 0 || lower.indexOf('lock') >= 0 ||
                    text.indexOf('خطأ') >= 0 || text.indexOf('غير صحيح') >= 0)) {
                    errText = text.split('\n').filter(function(line) {
                        var l = line.toLowerCase();
                        return l.indexOf('incorrect') >= 0 || l.indexOf('invalid') >= 0 ||
                               l.indexOf('error') >= 0 || l.indexOf('wrong') >= 0 ||
                               l.indexOf('lock') >= 0 || line.indexOf('خطأ') >= 0 ||
                               line.indexOf('غير صحيح') >= 0;
                    }).slice(0, 1).join('');
                }
                var isLoginUrl = url.indexOf('login') >= 0 || url.indexOf('index.asp') >= 0 || url.endsWith('/');
                var hasFrames = (document.querySelectorAll('iframe, frame').length > 0);
                var hasMenu = (lower.indexOf('logout') >= 0 || lower.indexOf('wlan') >= 0 ||
                               lower.indexOf('device info') >= 0 || lower.indexOf('system tools') >= 0 ||
                               lower.indexOf('advanced') >= 0 || lower.indexOf('home page') >= 0 ||
                               text.indexOf('تسجيل الخروج') >= 0);
                var status = 'unknown';
                if (hasMenu && !visiblePass) {
                    status = 'authenticated';
                } else if (visiblePass) {
                    status = 'login';
                } else if (hasFrames && url.indexOf('login') < 0) {
                    status = 'authenticated';
                } else if (isLoginUrl) {
                    status = 'login';
                }
                return JSON.stringify({
                    status: status,
                    url: window.location.href || '',
                    errorText: errText.substring(0, 200),
                    title: document.title || '',
                    hasPasswordField: visiblePass,
                    hasMenu: hasMenu
                });
            } catch (e) {
                return JSON.stringify({ status: 'error', errorText: String(e) });
            }
        })();
    """.trimIndent()

    /**
     * Safely fills and optionally submits the Huawei DN8245V-56 login form using JSON-quoted credentials.
     */
    fun buildLoginScript(username: String, password: String, autoSubmit: Boolean): String {
        val safeUser = RouterSecurityHelper.quoteForJs(username)
        val safePass = RouterSecurityHelper.quoteForJs(password)
        return """
            (function() {
                try {
                    function setVal(el, val) {
                        el.focus();
                        var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value');
                        if (setter && setter.set) {
                            setter.set.call(el, val);
                        } else {
                            el.value = val;
                        }
                        el.dispatchEvent(new Event('input', { bubbles: true }));
                        el.dispatchEvent(new Event('change', { bubbles: true }));
                    }
                    var userEl = document.querySelector('#txt_Username, #username, input[name="Username"], input[name="username"], input[name="UserName"], input[type="text"]');
                    var passEl = document.querySelector('#txt_Password, #password, input[name="Password"], input[name="password"], input[type="password"]');
                    if (!userEl || !passEl) {
                        return JSON.stringify({ filled: false, submitted: false, reason: 'no_inputs' });
                    }
                    setVal(userEl, $safeUser);
                    setVal(passEl, $safePass);
                    var submitted = false;
                    if ($autoSubmit) {
                        var btn = document.querySelector('#button, #loginbutton, #btn_login, #btnLogin, button[type="submit"], input[type="submit"], button.login, .login-btn');
                        if (btn) {
                            btn.click();
                            submitted = true;
                        } else if (typeof window.SubmitForm === 'function') {
                            window.SubmitForm();
                            submitted = true;
                        } else if (typeof window.LoginSubmit === 'function') {
                            window.LoginSubmit('loginbutton');
                            submitted = true;
                        } else if (passEl.form) {
                            passEl.form.submit();
                            submitted = true;
                        }
                    }
                    return JSON.stringify({ filled: true, submitted: submitted });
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
                var fullText = '';
                var tables = [];
                var inputs = [];
                for (var i = 0; i < docs.length; i++) {
                    var doc = docs[i];
                    if (doc.body && doc.body.innerText) {
                        fullText += '\n' + doc.body.innerText;
                    }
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
     * Tries to click a matching navigation link/menu item inside the live Huawei interface,
     * falling back to reporting false so Android can load a candidate URL path if needed.
     */
    fun buildNavigateMenuScript(keywords: List<String>): String {
        val jsArray = keywords.joinToString(",") { RouterSecurityHelper.quoteForJs(it.lowercase()) }
        return """
            (function() {
                try {
                    var kws = [$jsArray];
                    var els = document.querySelectorAll('a, li, button, div[onclick], span[onclick]');
                    for (var k = 0; k < kws.length; k++) {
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
                    return 'not_found';
                } catch (e) {
                    return 'error';
                }
            })();
        """.trimIndent()
    }
}
