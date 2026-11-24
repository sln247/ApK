package com.example.customer

import com.example.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest
import java.util.Locale

object MainPanelDomBridge {

    private const val USERNAME_PLACEHOLDER = "YOUR_MAIN_PANEL_USERNAME"
    private const val PASSWORD_PLACEHOLDER = "YOUR_MAIN_PANEL_PASSWORD"
    private const val DEFAULT_PPPOE_PASSWORD_PLACEHOLDER = "YOUR_DEFAULT_PPPOE_PASSWORD"
    private const val FALLBACK_PPPOE_PORTAL_PIN = "1133"

    fun configuredMainPanelCredentials(): Pair<String, String>? {
        val user = BuildConfig.MAIN_PANEL_USERNAME.trim()
        val pass = BuildConfig.MAIN_PANEL_PASSWORD.trim()
        if (user.isBlank() || pass.isBlank()) return null
        if (user == USERNAME_PLACEHOLDER || pass == PASSWORD_PLACEHOLDER) return null
        return user to pass
    }

    fun defaultPppoePortalPassword(): String {
        val configured = BuildConfig.DEFAULT_PPPOE_PORTAL_PASSWORD.trim()
        if (configured.length in 4..64 && configured != DEFAULT_PPPOE_PASSWORD_PLACEHOLDER) {
            return configured
        }
        return FALLBACK_PPPOE_PORTAL_PIN
    }

    fun normalizeSubscriberKey(raw: String): String {
        val cleaned = raw.trim()
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_\\-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        return cleaned.take(40)
    }

    fun computeClaimToken(subscriberKey: String, pppoePassword: String): String {
        val normalizedKey = normalizeSubscriberKey(subscriberKey)
        val normalizedPassword = pppoePassword.trim()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$normalizedKey:$normalizedPassword".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    fun buildAutoLoginJs(username: String, password: String): String {
        val quotedUser = JSONObject.quote(username)
        val quotedPass = JSONObject.quote(password)
        return """
            (function() {
              try {
                if (window.__rocketAutoLoginAttempted) return 'already_attempted';
                var passInput = document.querySelector('input[type="password"]');
                if (!passInput) return 'no_password_field';
                var form = passInput.closest('form') || document;
                var userInput = form.querySelector(
                  'input[name*="user" i], input[id*="user" i], input[name*="login" i], input[name*="email" i], input[type="email"], input[type="text"]'
                );
                if (!userInput) return 'no_username_field';
                var setVal = function(el, val) {
                  var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value');
                  if (setter && setter.set) setter.set.call(el, val);
                  else el.value = val;
                  el.dispatchEvent(new Event('input', { bubbles: true }));
                  el.dispatchEvent(new Event('change', { bubbles: true }));
                };
                setVal(userInput, $quotedUser);
                setVal(passInput, $quotedPass);
                window.__rocketAutoLoginAttempted = true;
                var submitBtn = form.querySelector('button[type="submit"], input[type="submit"], button.btn-primary, button');
                setTimeout(function() {
                  if (submitBtn && typeof submitBtn.click === 'function') {
                    submitBtn.click();
                  } else if (passInput.form && typeof passInput.form.submit === 'function') {
                    passInput.form.submit();
                  }
                }, 250);
                return 'submitted';
              } catch (e) {
                return 'error';
              }
            })();
        """.trimIndent()
    }

    private val SHARED_DOM_HELPERS_JS: String = """
        var clean = function(txt) {
          return (txt || '').replace(/\s+/g, ' ').trim();
        };
        var parseNum = function(txt) {
          var m = clean(txt).replace(/,/g, '').match(/\d+/);
          return m ? parseInt(m[0], 10) : 0;
        };
        var validPass = function(p) {
          var v = clean(p);
          if (!v || v.length < 4 || v.length > 64) return '';
          if (/^[*•x.\-]{3,}$/i.test(v)) return '';
          if (/^(hidden|masked|n\/a|none|null)$/i.test(v)) return '';
          return v;
        };
        var isSerialHeader = function(col) {
          return /^(s\.?l\.?|s\/l|sl\s*no\.?|serial|#|no\.?)$/i.test(clean(col));
        };
        var isInvalidIdToken = function(val) {
          var v = clean(val).toLowerCase();
          if (!v || v.length < 2) return true;
          return /^(sl|s\.l|s\/l|sl\.|serial|no|no\.|total|grand total|sub total|id\/ip|id \/ ip|pppoe|username|user id|n\/a|none|null|-|--)$/.test(v);
        };
        var extractIdIpValue = function(cell) {
          if (!cell) return '';
          var raw = (cell.innerText || cell.textContent || '').trim();
          if (!raw) return '';
          var normalized = raw.replace(/\r/g, '\n');
          // Split multi-line, slash, or pipe values such as "rahim_01 / 10.10.2.5" or "rahim_01\n10.10.2.5"
          var parts = normalized.split(/[\n\/|]+/);
          var candidates = [];
          for (var p = 0; p < parts.length; p++) {
            var token = clean(parts[p]).replace(/\(\s*\d{1,3}(?:\.\d{1,3}){3}\s*\)$/, '').trim();
            // Also split trailing inline IPv4 if formatted as "rahim_01 10.10.2.5"
            var spaceIp = token.match(/^([^\s]+)\s+\d{1,3}(?:\.\d{1,3}){3}$/);
            if (spaceIp) token = spaceIp[1];
            if (!token || isInvalidIdToken(token)) continue;
            if (/^(edit|view|details|profile|active|inactive|enable|disable|pppoe|static|hotspot|online|offline)$/i.test(token)) continue;
            candidates.push(token);
          }
          if (!candidates.length) {
            var fallback = clean(raw);
            return isInvalidIdToken(fallback) ? '' : fallback;
          }
          for (var c = 0; c < candidates.length; c++) {
            if (!/^\d{1,3}(?:\.\d{1,3}){3}$/.test(candidates[c])) {
              return candidates[c];
            }
          }
          return candidates[0];
        };
        var scoreIdHeader = function(col) {
          if (!col || isSerialHeader(col)) return -1;
          var c = clean(col).toLowerCase();
          if (c.includes('id/ip') || c.includes('id / ip') || c.includes('pppoe') || c === 'username' || c === 'user name' || c.includes('user id') || c === 'userid' || c.includes('login id')) return 100;
          if (c.includes('user') && !c.includes('type') && !c.includes('status')) return 85;
          if (c.includes('client id') || c.includes('customer id') || c.includes('subscriber id') || c.includes('account id')) return 70;
          if (c === 'id' || c === 'ip' || c === 'ip address') return 55;
          if (c.includes('code') && !c.includes('zip') && !c.includes('postal')) return 20;
          return -1;
        };
        var extractSubscribersFromDoc = function(doc, baseHref) {
          var results = [];
          var detailQueue = [];
          var tables = doc.querySelectorAll('table');
          for (var t = 0; t < tables.length; t++) {
            var table = tables[t];
            var headerCells = table.querySelectorAll('thead th, tr:first-child th');
            var headers = [];
            for (var h = 0; h < headerCells.length; h++) {
              headers.push(clean(headerCells[h].innerText || headerCells[h].textContent).toLowerCase());
            }
            if (headers.length < 2) continue;

            var idxId = -1, bestIdScore = -1, idxName = -1, idxPhone = -1, idxPkg = -1, idxFee = -1, idxDue = -1, idxStatus = -1, idxPass = -1, idxExpiry = -1;
            for (var i = 0; i < headers.length; i++) {
              var col = headers[i];
              if (idxPass < 0 && (col.includes('pass') || col.includes('secret') || col.includes('pwd'))) {
                idxPass = i;
                continue;
              }
              var idScore = scoreIdHeader(col);
              if (idScore > bestIdScore) {
                bestIdScore = idScore;
                idxId = i;
              }
            }
            for (var j = 0; j < headers.length; j++) {
              var hCol = headers[j];
              if (j === idxId || j === idxPass || isSerialHeader(hCol)) continue;
              if (idxName < 0 && (hCol.includes('name') || hCol === 'customer' || hCol === 'client' || hCol.includes('customer name') || hCol.includes('client name') || hCol.includes('subscriber'))) idxName = j;
              if (idxPhone < 0 && (hCol.includes('mobile') || hCol.includes('phone') || hCol.includes('contact') || hCol.includes('cell'))) idxPhone = j;
              if (idxPkg < 0 && (hCol.includes('package') || hCol.includes('plan') || hCol.includes('bandwidth') || hCol.includes('profile'))) idxPkg = j;
              if (idxFee < 0 && (hCol.includes('monthly') || hCol.includes('m.bill') || hCol === 'bill' || hCol.includes('fee') || hCol.includes('amount') || hCol.includes('rate') || hCol.includes('tariff'))) idxFee = j;
              if (idxDue < 0 && (hCol.includes('due') || hCol.includes('balance') || hCol.includes('arrear'))) idxDue = j;
              if (idxExpiry < 0 && (hCol.includes('expir') || hCol.includes('valid') || hCol.includes('bill date') || hCol.includes('due date'))) idxExpiry = j;
              if (idxStatus < 0 && hCol.includes('status')) idxStatus = j;
            }
            if (idxId < 0 && idxName < 0) continue;

            var bodyRows = table.querySelectorAll('tbody tr');
            if (!bodyRows.length) bodyRows = table.querySelectorAll('tr');
            for (var r = 0; r < bodyRows.length; r++) {
              var row = bodyRows[r];
              if (row.querySelectorAll('th').length > 0) continue;
              var cells = row.querySelectorAll('td');
              if (cells.length < 2) continue;

              var rawId = idxId >= 0 && cells[idxId] ? extractIdIpValue(cells[idxId]) : '';
              var rawName = idxName >= 0 && cells[idxName] ? clean(cells[idxName].innerText || cells[idxName].textContent) : '';
              if (idxId >= 0 && !rawId) continue;
              var subId = rawId || rawName;
              var custName = (!isInvalidIdToken(rawName) ? rawName : '') || subId;
              if (isInvalidIdToken(subId)) continue;

              var phone = idxPhone >= 0 && cells[idxPhone] ? clean(cells[idxPhone].innerText || cells[idxPhone].textContent) : '';
              var pkg = idxPkg >= 0 && cells[idxPkg] ? clean(cells[idxPkg].innerText || cells[idxPkg].textContent) : 'Rocket Fiber Broadband';
              var fee = idxFee >= 0 && cells[idxFee] ? parseNum(cells[idxFee].innerText || cells[idxFee].textContent) : 0;
              var due = idxDue >= 0 && cells[idxDue] ? parseNum(cells[idxDue].innerText || cells[idxDue].textContent) : fee;
              var expText = idxExpiry >= 0 && cells[idxExpiry] ? clean(cells[idxExpiry].innerText || cells[idxExpiry].textContent) : '';
              var billingCycle = (expText && expText.length >= 3 && !/^[-n\/a]+$/i.test(expText)) ? ('Exp: ' + expText.slice(0, 32)) : '';
              var statusRaw = idxStatus >= 0 && cells[idxStatus] ? clean(cells[idxStatus].innerText || cells[idxStatus].textContent).toUpperCase() : '';
              var isExpiredRow = statusRaw.includes('EXPIRE');
              var status = 'ACTIVE';
              if (statusRaw.includes('INACTIVE') || statusRaw.includes('DISABLE') || statusRaw.includes('SUSPEND') || statusRaw.includes('LOCK') || statusRaw.includes('OFF') || isExpiredRow) {
                status = 'SUSPENDED';
              } else if (due > 0 || statusRaw.includes('DUE') || statusRaw.includes('UNPAID')) {
                status = 'DUE';
              }
              if (isExpiredRow && !/expired/i.test(billingCycle)) {
                billingCycle = (billingCycle ? (billingCycle + ' • Expired') : 'Expired').slice(0, 40);
              }

              var rowPass = '';
              if (idxPass >= 0 && cells[idxPass]) {
                var passCell = cells[idxPass];
                var passInput = passCell.querySelector('input');
                rowPass = validPass(passInput ? passInput.value : (passCell.getAttribute('data-password') || passCell.innerText || passCell.textContent));
              }
              if (!rowPass) {
                rowPass = validPass(row.getAttribute('data-password') || row.getAttribute('data-secret') || '');
              }

              if (!rowPass && baseHref) {
                var rowLinks = row.querySelectorAll('a[href]');
                for (var rl = 0; rl < rowLinks.length; rl++) {
                  var rawHref = rowLinks[rl].getAttribute('href') || '';
                  if (!rawHref || rawHref.startsWith('#') || rawHref.startsWith('javascript:')) continue;
                  var lowerH = rawHref.toLowerCase();
                  if (lowerH.includes('edit') || lowerH.includes('detail') || lowerH.includes('view') || lowerH.includes('client') || lowerH.includes('customer')) {
                    try {
                      var resolved = new URL(rawHref, baseHref);
                      if (resolved.origin === window.location.origin && detailQueue.length < 12) {
                        detailQueue.push({ subscriberId: subId.slice(0, 40), url: resolved.href });
                        break;
                      }
                    } catch (_) {}
                  }
                }
              }

              results.push({
                subscriberId: subId.slice(0, 40),
                customerName: (custName || subId).slice(0, 80),
                phoneNumber: phone.slice(0, 20),
                packageName: (pkg || 'Rocket Fiber Broadband').slice(0, 60),
                monthlyFeeBdt: fee,
                dueAmountBdt: due,
                billingCycle: billingCycle,
                connectionStatus: status,
                pppoePassword: rowPass
              });
              if (results.length >= 150) break;
            }
          }
          return { rows: results, detailQueue: detailQueue };
        };

        var extractWalletsFromDoc = function(doc) {
          var found = { bkash: '', nagad: '', rocket: '', ispName: '', notice: '' };
          try {
            var inputs = doc.querySelectorAll('input[type="text"], input[type="tel"], input:not([type])');
            for (var i = 0; i < inputs.length; i++) {
              var inp = inputs[i];
              var key = ((inp.name || '') + ' ' + (inp.id || '') + ' ' + (inp.placeholder || '')).toLowerCase();
              var digits = (inp.value || '').replace(/[^0-9]/g, '');
              var mInp = digits.match(/(?:88)?(01[3-9]\d{8})/);
              if (mInp) {
                if (!found.bkash && key.includes('bkash')) found.bkash = mInp[1];
                if (!found.nagad && key.includes('nagad')) found.nagad = mInp[1];
                if (!found.rocket && key.includes('rocket')) found.rocket = mInp[1];
              }
            }

            var bodyText = clean(doc.body ? (doc.body.innerText || doc.body.textContent) : '');
            var grabNear = function(keywordRegex) {
              var idx = bodyText.search(keywordRegex);
              if (idx < 0) return '';
              var windowText = bodyText.slice(idx, idx + 140);
              var m = windowText.match(/(?:\+?88)?(01[3-9][\d\-\s]{8,11})/);
              if (!m) return '';
              var d = m[1].replace(/\D/g, '');
              return /^01[3-9]\d{8}$/.test(d) ? d : '';
            };
            if (!found.bkash) found.bkash = grabNear(/bkash|বিকাশ/i);
            if (!found.nagad) found.nagad = grabNear(/nagad|নগদ/i);
            if (!found.rocket) found.rocket = grabNear(/rocket\s*(number|account|send|personal|agent|merchant)?|রকেট/i);

            var brandEl = doc.querySelector('.navbar-brand, .brand-text, .logo-text, header h1, .sidebar-brand');
            var brandTxt = clean(brandEl ? (brandEl.innerText || brandEl.textContent) : '');
            if (brandTxt && brandTxt.length >= 2 && brandTxt.length <= 50 && !brandTxt.toLowerCase().includes('login')) {
              found.ispName = brandTxt;
            }
          } catch (_) {}
          return found;
        };
    """.trimIndent()

    val EXTRACT_SUBSCRIBERS_JS: String = """
        (function() {
          try {
            $SHARED_DOM_HELPERS_JS
            var extracted = extractSubscribersFromDoc(document, window.location.href);
            return JSON.stringify(extracted.rows);
          } catch (e) {
            return '[]';
          }
        })();
    """.trimIndent()

    fun buildAutoSyncSnapshotJs(
        includeSameOriginDiscovery: Boolean,
        forceRefetchCurrentUrl: Boolean = false
    ): String {
        val discoverFlag = if (includeSameOriginDiscovery) "true" else "false"
        val refetchFlag = if (forceRefetchCurrentUrl) "true" else "false"
        return """
            (function() {
              try {
                $SHARED_DOM_HELPERS_JS
                var mergedMap = {};
                var addRows = function(list) {
                  for (var i = 0; i < list.length; i++) {
                    var r = list[i];
                    var key = (r.subscriberId || '').trim().toLowerCase();
                    if (!key) continue;
                    var prev = mergedMap[key];
                    if (!prev) {
                      mergedMap[key] = r;
                    } else {
                      mergedMap[key] = {
                        subscriberId: prev.subscriberId || r.subscriberId,
                        customerName: (r.customerName && r.customerName !== r.subscriberId) ? r.customerName : prev.customerName,
                        phoneNumber: prev.phoneNumber || r.phoneNumber,
                        packageName: (r.packageName && r.packageName !== 'Rocket Fiber Broadband') ? r.packageName : prev.packageName,
                        monthlyFeeBdt: r.monthlyFeeBdt > 0 ? r.monthlyFeeBdt : prev.monthlyFeeBdt,
                        dueAmountBdt: r.dueAmountBdt > 0 ? r.dueAmountBdt : prev.dueAmountBdt,
                        billingCycle: r.billingCycle || prev.billingCycle || '',
                        connectionStatus: r.connectionStatus || prev.connectionStatus,
                        pppoePassword: prev.pppoePassword || r.pppoePassword || ''
                      };
                    }
                  }
                };

                var wallets = extractWalletsFromDoc(document);
                var currentRes = extractSubscribersFromDoc(document, window.location.href);
                addRows(currentRes.rows);

                var detailQueue = currentRes.detailQueue.slice(0, 12);
                var discoveredUrls = [];
                if ($refetchFlag) {
                  discoveredUrls.push(window.location.href);
                }
                if ($discoverFlag) {
                  var links = document.querySelectorAll('a[href]');
                  var seen = {};
                  var currentPath = window.location.pathname;
                  seen[window.location.href] = true;
                  var priorityLinks = [];
                  for (var i = 0; i < links.length; i++) {
                    var rawHref = links[i].getAttribute('href') || '';
                    if (!rawHref || rawHref.startsWith('#') || rawHref.startsWith('javascript:')) continue;
                    try {
                      var u = new URL(rawHref, window.location.href);
                      if (u.origin !== window.location.origin) continue;
                      if (u.pathname === currentPath && u.search === window.location.search) continue;
                      if (seen[u.href]) continue;
                      var full = (u.pathname + ' ' + (links[i].innerText || '')).toLowerCase();
                      if (/logout|logoff|signout|delete|remove|print|pdf|export|download/.test(full)) continue;
                      var score = 0;
                      if (/client|customer|subscriber|pppoe|user/.test(full)) score += 3;
                      if (/due|billing|bill|invoice|list|active/.test(full)) score += 2;
                      if (/billpayment|payment|bkash|nagad|rocket|wallet|merchant|setting/.test(full)) score += 3;
                      if (score > 0) {
                        seen[u.href] = true;
                        priorityLinks.push({ url: u.href, score: score });
                      }
                    } catch (_) {}
                  }
                  priorityLinks.sort(function(a, b) { return b.score - a.score; });
                  for (var p = 0; p < Math.min(8, priorityLinks.length); p++) {
                    discoveredUrls.push(priorityLinks[p].url);
                  }
                }

                var emitSnapshot = function() {
                  var outRows = [];
                  for (var k in mergedMap) {
                    if (Object.prototype.hasOwnProperty.call(mergedMap, k)) {
                      outRows.push(mergedMap[k]);
                    }
                  }
                  var payload = JSON.stringify({
                    ispName: wallets.ispName || '',
                    bkashNumber: wallets.bkash || '',
                    nagadNumber: wallets.nagad || '',
                    rocketNumber: wallets.rocket || '',
                    supportNotice: wallets.notice || '',
                    sourceUrl: window.location.href,
                    discoveredUrls: discoveredUrls,
                    subscribers: outRows.slice(0, 200)
                  });
                  if (window.RocketAutoSyncBridge && typeof window.RocketAutoSyncBridge.onAutoSyncPayload === 'function') {
                    window.RocketAutoSyncBridge.onAutoSyncPayload(payload);
                  }
                  return payload;
                };

                var fetchOpts = $refetchFlag
                  ? { credentials: 'same-origin', cache: 'no-store' }
                  : { credentials: 'same-origin' };

                var runAsync = async function() {
                  for (var i = 0; i < discoveredUrls.length; i++) {
                    try {
                      var resp = await fetch(discoveredUrls[i], fetchOpts);
                      if (!resp.ok) continue;
                      var ctype = (resp.headers.get('content-type') || '').toLowerCase();
                      if (!ctype.includes('text/html')) continue;
                      var html = await resp.text();
                      var doc = new DOMParser().parseFromString(html, 'text/html');
                      var w = extractWalletsFromDoc(doc);
                      if (!wallets.bkash && w.bkash) wallets.bkash = w.bkash;
                      if (!wallets.nagad && w.nagad) wallets.nagad = w.nagad;
                      if (!wallets.rocket && w.rocket) wallets.rocket = w.rocket;
                      if (!wallets.ispName && w.ispName) wallets.ispName = w.ispName;
                      var subRes = extractSubscribersFromDoc(doc, discoveredUrls[i]);
                      addRows(subRes.rows);
                      if (detailQueue.length < 12 && subRes.detailQueue.length) {
                        detailQueue = detailQueue.concat(subRes.detailQueue).slice(0, 12);
                      }
                    } catch (_) {}
                  }

                  for (var d = 0; d < detailQueue.length; d++) {
                    var item = detailQueue[d];
                    var key = (item.subscriberId || '').trim().toLowerCase();
                    if (!key || !mergedMap[key] || mergedMap[key].pppoePassword) continue;
                    try {
                      var dResp = await fetch(item.url, fetchOpts);
                      if (!dResp.ok) continue;
                      var dHtml = await dResp.text();
                      var dDoc = new DOMParser().parseFromString(dHtml, 'text/html');
                      var pEl = dDoc.querySelector(
                        'input[name*="pppoepass" i], input[name*="password" i], input[name*="secret" i], input[id*="password" i], input[id*="secret" i]'
                      );
                      var foundPass = validPass(pEl ? pEl.value : '');
                      if (foundPass) {
                        mergedMap[key].pppoePassword = foundPass;
                      }
                    } catch (_) {}
                  }

                  emitSnapshot();
                };

                if (discoveredUrls.length > 0 || detailQueue.length > 0) {
                  if (currentRes.rows.length > 0 && !$refetchFlag) {
                    emitSnapshot();
                  }
                  runAsync();
                } else {
                  emitSnapshot();
                }
                return 'started';
              } catch (e) {
                return 'error';
              }
            })();
        """.trimIndent()
    }

    fun parseExtractedSubscribersJson(rawEvalResult: String?): List<ExtractedMainPanelSubscriber> {
        if (rawEvalResult.isNullOrBlank() || rawEvalResult == "null") return emptyList()
        val unwrapped = runCatching {
            val tokenerValue = JSONTokener(rawEvalResult).nextValue()
            tokenerValue as? String ?: rawEvalResult
        }.getOrDefault(rawEvalResult)

        val array = runCatching { JSONArray(unwrapped) }.getOrNull() ?: return emptyList()
        return parseSubscribersArray(array)
    }

    fun parseAutoSyncSnapshotJson(rawJson: String?): AutoSyncSnapshot? {
        if (rawJson.isNullOrBlank() || rawJson == "null") return null
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val rows = obj.optJSONArray("subscribers")?.let { parseSubscribersArray(it) }.orEmpty()
        val urls = mutableListOf<String>()
        obj.optJSONArray("discoveredUrls")?.let { arr ->
            for (i in 0 until arr.length()) {
                val u = arr.optString(i).trim()
                if (u.isNotBlank()) urls += u
            }
        }
        return AutoSyncSnapshot(
            ispName = obj.optString("ispName").trim().take(60),
            bkashNumber = sanitizeBdPhone(obj.optString("bkashNumber")),
            nagadNumber = sanitizeBdPhone(obj.optString("nagadNumber")),
            rocketNumber = sanitizeBdPhone(obj.optString("rocketNumber")),
            supportNotice = obj.optString("supportNotice").trim().take(240),
            subscribers = rows,
            discoveredUrls = urls,
            sourceUrl = obj.optString("sourceUrl").trim()
        )
    }

    fun isJunkSubscriberIdentifier(raw: String): Boolean {
        val cleaned = raw.trim().lowercase(Locale.US)
        if (cleaned.length < 2) return true
        return cleaned in JUNK_ID_TOKENS
    }

    fun extractCleanIdIpToken(rawCell: String): String {
        val raw = rawCell.trim()
        if (raw.isEmpty()) return ""
        val parts = raw.replace('\r', '\n')
            .split('\n', '/', '|')
            .mapNotNull { segment ->
                var token = segment.trim()
                    .replace(Regex("\\s+"), " ")
                    .replace(Regex("\\(\\s*\\d{1,3}(?:\\.\\d{1,3}){3}\\s*\\)$"), "")
                    .trim()
                val trailingIpMatch = Regex("^(\\S+)\\s+\\d{1,3}(?:\\.\\d{1,3}){3}$").matchEntire(token)
                if (trailingIpMatch != null) {
                    token = trailingIpMatch.groupValues[1]
                }
                token.takeIf {
                    it.isNotEmpty() &&
                        !isJunkSubscriberIdentifier(it) &&
                        !IGNORED_BADGE_TOKENS.contains(it.lowercase(Locale.US))
                }
            }
        if (parts.isEmpty()) {
            return if (isJunkSubscriberIdentifier(raw)) "" else raw.take(40)
        }
        val nonIp = parts.firstOrNull { !IPV4_REGEX.matches(it) }
        return (nonIp ?: parts.first()).take(40)
    }

    fun selectIdColumnIndex(headers: List<String>): Int {
        var bestIdx = -1
        var bestScore = -1
        headers.forEachIndexed { idx, rawHeader ->
            val col = rawHeader.trim().replace(Regex("\\s+"), " ").lowercase(Locale.US)
            if (col.isEmpty() || SERIAL_HEADER_REGEX.matches(col)) return@forEachIndexed
            val score = when {
                col.contains("id/ip") || col.contains("id / ip") || col.contains("pppoe") ||
                    col == "username" || col == "user name" || col.contains("user id") ||
                    col == "userid" || col.contains("login id") -> 100
                col.contains("user") && !col.contains("type") && !col.contains("status") -> 85
                col.contains("client id") || col.contains("customer id") ||
                    col.contains("subscriber id") || col.contains("account id") -> 70
                col == "id" || col == "ip" || col == "ip address" -> 55
                col.contains("code") && !col.contains("zip") && !col.contains("postal") -> 20
                else -> -1
            }
            if (score > bestScore) {
                bestScore = score
                bestIdx = idx
            }
        }
        return bestIdx
    }

    private fun parseSubscribersArray(array: JSONArray): List<ExtractedMainPanelSubscriber> {
        val list = mutableListOf<ExtractedMainPanelSubscriber>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val subscriberId = extractCleanIdIpToken(obj.optString("subscriberId"))
            val key = normalizeSubscriberKey(subscriberId)
            if (subscriberId.length < 2 || key.length < 2 || isJunkSubscriberIdentifier(subscriberId)) continue
            val rawName = obj.optString("customerName").trim()
            val customerName = if (rawName.isNotBlank() && !isJunkSubscriberIdentifier(rawName)) {
                rawName
            } else {
                subscriberId
            }
            val phoneNumber = obj.optString("phoneNumber").trim().take(20)
            val packageName = obj.optString("packageName").trim().ifBlank { "Rocket Fiber Broadband" }
            val monthlyFee = obj.optLong("monthlyFeeBdt", 0L).coerceIn(0L, 1_000_000L)
            val dueAmount = obj.optLong("dueAmountBdt", 0L).coerceIn(0L, 1_000_000L)
            val billingCycle = obj.optString("billingCycle").trim().take(40)
            val status = ConnectionStatus.fromRaw(obj.optString("connectionStatus"))
            val rawPass = obj.optString("pppoePassword").trim()
            val cleanPass = if (
                rawPass.length in 4..64 &&
                !rawPass.all { it == '*' || it == '•' || it == '.' }
            ) {
                rawPass
            } else {
                ""
            }
            list += ExtractedMainPanelSubscriber(
                subscriberId = subscriberId.take(40),
                customerName = customerName.take(80),
                phoneNumber = phoneNumber,
                packageName = packageName.take(60),
                monthlyFeeBdt = monthlyFee,
                dueAmountBdt = dueAmount,
                connectionStatus = status,
                pppoePassword = cleanPass,
                billingCycle = billingCycle
            )
        }
        return list.distinctBy { normalizeSubscriberKey(it.subscriberId) }
    }

    private fun sanitizeBdPhone(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        val normalized = if (digits.startsWith("88") && digits.length == 13) digits.drop(2) else digits
        return if (normalized.matches(Regex("^01[3-9]\\d{8}$"))) normalized else ""
    }

    private val IPV4_REGEX = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")
    private val SERIAL_HEADER_REGEX = Regex("^(s\\.?l\\.?|s/l|sl\\s*no\\.?|serial|#|no\\.?)$")
    private val JUNK_ID_TOKENS = setOf(
        "sl", "s.l", "s/l", "sl.", "serial", "no", "no.",
        "total", "grand total", "sub total", "id/ip", "id / ip",
        "pppoe", "username", "user id", "n/a", "none", "null", "-", "--"
    )
    private val IGNORED_BADGE_TOKENS = setOf(
        "edit", "view", "details", "profile", "active", "inactive",
        "enable", "disable", "pppoe", "static", "hotspot", "online", "offline"
    )
}
