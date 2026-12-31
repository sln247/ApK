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
    private val CLAIM_TOKEN_HEX_REGEX = Regex("^[a-f0-9]{64}$")
    private val secureRandom = java.security.SecureRandom()

    fun configuredMainPanelCredentials(): Pair<String, String>? {
        val user = BuildConfig.MAIN_PANEL_USERNAME.trim()
        val pass = BuildConfig.MAIN_PANEL_PASSWORD.trim()
        if (user.isBlank() || pass.isBlank()) return null
        if (user == USERNAME_PLACEHOLDER || pass == PASSWORD_PLACEHOLDER) return null
        return user to pass
    }

    /**
     * Returns an explicitly configured default portal password, or empty string when unset.
     * Never falls back to a hardcoded shared PIN.
     */
    fun defaultPppoePortalPassword(): String {
        val configured = BuildConfig.DEFAULT_PPPOE_PORTAL_PASSWORD.trim()
        if (configured.length in 4..64 && configured != DEFAULT_PPPOE_PASSWORD_PLACEHOLDER) {
            return configured
        }
        return ""
    }

    fun isValidClaimToken(token: String): Boolean = CLAIM_TOKEN_HEX_REGEX.matches(token.trim())

    /**
     * Generates a cryptographically random 64-hex unprovisioned placeholder token so Firestore
     * schema validation succeeds without creating a guessable or claimable credential.
     */
    fun generateUnprovisionedClaimToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { byte -> "%02x".format(byte) }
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
          if (/^(sl|s\.l|s\/l|sl\.|serial|no|no\.|total|grand total|sub total|id\/ip|id \/ ip|pppoe|username|user id|n\/a|none|null|-|--)$/.test(v)) return true;
          return /^(total\s|grand\s*total|showing\s+\d+|no\s+data\s+available|no\s+matching\s+records)/.test(v);
        };
        var extractIpFromText = function(txt) {
          var m = clean(txt).match(/\b(\d{1,3}(?:\.\d{1,3}){3})\b/);
          return m ? m[1] : '';
        };
        var extractMacFromText = function(txt) {
          var m = clean(txt).match(/\b([0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2})\b/);
          return m ? m[1].toUpperCase() : '';
        };
        var extractIdIpValue = function(cell) {
          if (!cell) return '';
          var raw = (cell.innerText || cell.textContent || '').trim();
          if (!raw) return '';
          var normalized = raw.replace(/\r/g, '\n');
          var parts = normalized.split(/[\n\/|]+/);
          var candidates = [];
          for (var p = 0; p < parts.length; p++) {
            var token = clean(parts[p]).replace(/\(\s*\d{1,3}(?:\.\d{1,3}){3}\s*\)$/, '').trim();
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
        var getDocSignalText = function(doc, pageUrl) {
          var path = '';
          try { path = new URL(pageUrl).pathname + ' ' + new URL(pageUrl).search; } catch (_) {}
          var hEl = doc.querySelector('h1, h2, h3, .page-title, .content-header, .breadcrumb, .card-title');
          var hTxt = hEl ? (hEl.innerText || hEl.textContent || '') : '';
          return clean(path + ' ' + (doc.title || '') + ' ' + hTxt).toLowerCase();
        };
        var extractPathLower = function(urlStr) {
          try { return new URL(urlStr, window.location.href).pathname.toLowerCase(); } catch (_) { return ''; }
        };
        var isNoiseFinancialOrTicketUrl = function(textLower) {
          return /invoice|billing|billpay|payment|ledger|voucher|expense|ticket|complain|audit|mikrotik.*log|salary|staff|employee|notice|sms|recharge|collection|history|statement|summary|dashboard/.test(textLower);
        };
        var isActiveMonitoringSignal = function(textLower) {
          if (/inactive|disconn|offline/.test(textLower) && !/active.*monitor|macresellermonitoring|online/.test(textLower)) return false;
          return /macresellermonitoring|active\s*client|active[-_\/ ]?client|client[-_\/ ]?monitor|active[-_\/ ]?monitor|active[-_\/ ]?user|active[-_\/ ]?pppoe|online[-_\/ ]?client|online[-_\/ ]?user|live[-_\/ ]?client/.test(textLower);
        };
        var isNonListClientAction = function(textLower) {
          return /\/(?:inactive|suspended|disabled|expired|pending|create|add|edit|delete|remove|renew|recharge)\b|\b(?:create\s*client|add\s*client|new\s*client|expired\s*client|inactive\s*client|suspend(?:ed)?\s*client)\b/.test(textLower);
        };
        var isAuthoritativeClientListPath = function(pathLower) {
          if (!pathLower) return false;
          var cleanPath = pathLower.replace(/\/+$/, '');
          return /\/(?:macresellerclient|resellerclient|clients?|customers?|subscribers?)(?:\/index|\/list|\/all)?$/.test(cleanPath);
        };
        var isClientListSignal = function(textLower) {
          if (isNoiseFinancialOrTicketUrl(textLower) || isActiveMonitoringSignal(textLower)) return false;
          if (isNonListClientAction(textLower) && !/all\s*client|client\s*list/.test(textLower)) return false;
          return /client\s*list|client[-_\/ ]?list|all\s*client|customer[-_\/ ]?list|subscriber[-_\/ ]?list|\/(?:macresellerclient|resellerclient|clients?|customers?|subscribers?)(?:\/index|\/list|\/all)?(?:\?|\s|$)|\/client\/list/.test(textLower);
        };
        var isLoginDocument = function(doc) {
          if (!doc) return false;
          return !!doc.querySelector('input[type="password"]');
        };
        var getAllTableRows = function(doc, table) {
          try {
            if (doc === document && typeof window.jQuery === 'function' && window.jQuery.fn && window.jQuery.fn.DataTable && window.jQuery.fn.DataTable.isDataTable(table)) {
              var dt = window.jQuery(table).DataTable();
              var dtNodes = dt.rows({ search: 'applied', page: 'all' }).nodes();
              if (dtNodes && dtNodes.length) {
                return Array.prototype.slice.call(dtNodes);
              }
            }
          } catch (_) {}
          var bodyRows = table.querySelectorAll('tbody tr');
          if (!bodyRows.length) bodyRows = table.querySelectorAll('tr');
          var directRows = [];
          for (var i = 0; i < bodyRows.length; i++) {
            var tr = bodyRows[i];
            if (tr.closest && tr.closest('table') !== table) continue;
            if (tr.parentElement && tr.parentElement.tagName === 'TFOOT') continue;
            directRows.push(tr);
          }
          return directRows;
        };
        var getPaginationUrls = function(doc, baseUrl) {
          var urls = [];
          try {
            var base = new URL(baseUrl);
            var seen = {};
            seen[base.href] = true;
            var pageLinks = doc.querySelectorAll('.pagination a[href], ul.pagination a[href], .pager a[href], a.page-link[href], a[href*="page="]');
            for (var i = 0; i < pageLinks.length; i++) {
              var rawHref = pageLinks[i].getAttribute('href') || '';
              if (!rawHref || rawHref.startsWith('#') || rawHref.startsWith('javascript:')) continue;
              var u = new URL(rawHref, baseUrl);
              if (u.origin !== base.origin || u.pathname !== base.pathname) continue;
              if (!seen[u.href]) {
                seen[u.href] = true;
                urls.push(u.href);
              }
            }
          } catch (_) {}
          return urls.slice(0, 14);
        };
        var extractSubscribersFromDoc = function(doc, baseHref) {
          var results = [];
          var detailQueue = [];
          var tables = doc.querySelectorAll('table');
          var candidates = [];
          var anyStrongIdTable = false;
          for (var t = 0; t < tables.length; t++) {
            var table = tables[t];
            if (table.parentElement && table.parentElement.closest && table.parentElement.closest('table')) continue;
            if (table.closest && table.closest('.dataTables_scrollHead')) continue;
            var headerCells = table.querySelectorAll('thead th, tr:first-child th');
            var headers = [];
            for (var h = 0; h < headerCells.length; h++) {
              var th = headerCells[h];
              if (th.closest && th.closest('table') !== table) continue;
              headers.push(clean(th.innerText || th.textContent).toLowerCase());
            }
            if (headers.length < 2) continue;

            var scoreStatusCol = function(c) {
              if (!c) return -1;
              if (c === 'm. status' || c === 'm.status' || c === 'm status' || c.includes('mikrotik status')) return 100;
              if (c === 'state' || c === 'm. state' || c === 'm.state') return 85;
              if (c.includes('status') && !c.includes('conn') && !c.includes('online')) return 70;
              if (c.includes('status') || c.includes('state')) return 50;
              return -1;
            };
            var scoreExpiryCol = function(c) {
              if (!c) return -1;
              if (c === 'r.days' || c === 'r. days' || c === 'r days' || c === 'rdays' || c.includes('rem. days') || c.includes('remaining day')) return 100;
              if (c.includes('r.day') || c.includes('r day')) return 95;
              if (c.includes('expir') || c.includes('valid') || c.includes('bill date') || c.includes('due date')) return 70;
              return -1;
            };

            var idxId = -1, bestIdScore = -1, idxName = -1, idxPhone = -1, idxPkg = -1;
            var idxFee = -1, idxDue = -1, idxStatus = -1, bestStatusScore = -1, idxPass = -1, idxExpiry = -1, bestExpiryScore = -1;
            var idxZone = -1, idxBox = -1, idxConnType = -1, idxIp = -1, idxMac = -1, idxConnectionDate = -1, idxAddress = -1;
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
              var eScore = scoreExpiryCol(hCol);
              if (eScore > bestExpiryScore) {
                bestExpiryScore = eScore;
                idxExpiry = j;
              }
              var sScore = scoreStatusCol(hCol);
              if (sScore > bestStatusScore) {
                bestStatusScore = sScore;
                idxStatus = j;
              }
              if (idxZone < 0 && (hCol.includes('zone') && !hCol.includes('sub'))) idxZone = j;
              if (idxBox < 0 && (hCol.includes('sub zone') || hCol.includes('subzone') || hCol.includes('box') || hCol.includes('tj') || hCol.includes('olt'))) idxBox = j;
              if (idxConnType < 0 && (hCol.includes('conn') || hCol.includes('service type') || hCol === 'type')) idxConnType = j;
              if (idxIp < 0 && (hCol === 'ip' || hCol.includes('ip address') || hCol.includes('remote address'))) idxIp = j;
              if (idxMac < 0 && (hCol.includes('mac') || hCol.includes('caller'))) idxMac = j;
              if (idxConnectionDate < 0 && (hCol.includes('connection date') || hCol.includes('join date') || hCol.includes('registration date') || hCol.includes('install date') || hCol.includes('created date'))) idxConnectionDate = j;
              if (idxAddress < 0 && hCol.includes('address') && !hCol.includes('ip address') && !hCol.includes('remote address')) idxAddress = j;
            }
            if (idxId < 0 && idxName < 0) continue;
            var bodyRows = getAllTableRows(doc, table);
            if (!bodyRows.length) continue;
            if (bestIdScore >= 55 && headers.length >= 3) {
              anyStrongIdTable = true;
            }
            candidates.push({
              table: table,
              headersLen: headers.length,
              bestIdScore: bestIdScore,
              idxId: idxId,
              idxName: idxName,
              idxPhone: idxPhone,
              idxPkg: idxPkg,
              idxFee: idxFee,
              idxDue: idxDue,
              idxStatus: idxStatus,
              idxPass: idxPass,
              idxExpiry: idxExpiry,
              idxZone: idxZone,
              idxBox: idxBox,
              idxConnType: idxConnType,
              idxIp: idxIp,
              idxMac: idxMac,
              idxConnectionDate: idxConnectionDate,
              idxAddress: idxAddress,
              bodyRows: bodyRows
            });
          }

          for (var cIdx = 0; cIdx < candidates.length; cIdx++) {
            var cand = candidates[cIdx];
            if (anyStrongIdTable && (cand.idxId < 0 || cand.bestIdScore < 55 || cand.headersLen < 3)) {
              continue;
            }
            var idxId = cand.idxId, idxName = cand.idxName, idxPhone = cand.idxPhone, idxPkg = cand.idxPkg;
            var idxFee = cand.idxFee, idxDue = cand.idxDue, idxStatus = cand.idxStatus, idxPass = cand.idxPass;
            var idxExpiry = cand.idxExpiry, idxZone = cand.idxZone, idxBox = cand.idxBox, idxConnType = cand.idxConnType;
            var idxIp = cand.idxIp, idxMac = cand.idxMac;
            var idxConnectionDate = cand.idxConnectionDate, idxAddress = cand.idxAddress;
            var bodyRows = cand.bodyRows;
            for (var r = 0; r < bodyRows.length; r++) {
              var row = bodyRows[r];
              if (row.querySelectorAll('th').length > 0) continue;
              var cells = row.querySelectorAll('td');
              if (cells.length < 2) continue;

              var rawIdCell = idxId >= 0 && cells[idxId] ? (cells[idxId].innerText || cells[idxId].textContent || '') : '';
              var rawId = idxId >= 0 && cells[idxId] ? extractIdIpValue(cells[idxId]) : '';
              var rawName = idxName >= 0 && cells[idxName] ? clean(cells[idxName].innerText || cells[idxName].textContent) : '';
              if (idxId >= 0 && !rawId) continue;
              var subId = rawId || rawName;
              var custName = (!isInvalidIdToken(rawName) ? rawName : '') || subId;
              if (isInvalidIdToken(subId)) continue;

              var phone = idxPhone >= 0 && cells[idxPhone] ? clean(cells[idxPhone].innerText || cells[idxPhone].textContent) : '';
              var pkg = idxPkg >= 0 && cells[idxPkg] ? clean(cells[idxPkg].innerText || cells[idxPkg].textContent) : 'Rocket Fiber Broadband';
              var fee = idxFee >= 0 && cells[idxFee] ? parseNum(cells[idxFee].innerText || cells[idxFee].textContent) : 0;
              var due = idxDue >= 0 && cells[idxDue] ? parseNum(cells[idxDue].innerText || cells[idxDue].textContent) : 0;
              var expText = idxExpiry >= 0 && cells[idxExpiry] ? clean(cells[idxExpiry].innerText || cells[idxExpiry].textContent) : '';
              var billingCycle = '';
              var expiredByDaysOrLabel = false;
              if (expText && !/^[-n\/a]+$/i.test(expText)) {
                if (/expire/i.test(expText)) {
                  expiredByDaysOrLabel = true;
                  billingCycle = expText.length <= 40 ? expText : 'Expired';
                } else if (/\d{4}[-/]\d{1,2}[-/]\d{1,2}|\d{1,2}[-/]\d{1,2}[-/]\d{4}|\d{1,2}[-\s][A-Za-z]{3}[-\s]\d{4}/.test(expText)) {
                  billingCycle = ('Exp: ' + expText).slice(0, 40);
                } else {
                  var rDaysMatch = expText.match(/^(-?\d+)\s*(?:days?|d)?$/i) || expText.match(/(-?\d+)\s*(?:days?|d)\b/i);
                  if (rDaysMatch) {
                    var remDays = parseInt(rDaysMatch[1], 10);
                    var nowD = new Date();
                    var expD = new Date(nowD.getFullYear(), nowD.getMonth(), nowD.getDate() + remDays);
                    var p2 = function(n) { return n < 10 ? ('0' + n) : ('' + n); };
                    var dateIso = expD.getFullYear() + '-' + p2(expD.getMonth() + 1) + '-' + p2(expD.getDate());
                    if (remDays < 0) {
                      expiredByDaysOrLabel = true;
                      billingCycle = ('Expired (' + Math.abs(remDays) + 'd) • Exp: ' + dateIso).slice(0, 40);
                    } else if (remDays === 0) {
                      billingCycle = ('Today (0 Days) • Exp: ' + dateIso).slice(0, 40);
                    } else {
                      billingCycle = (remDays + ' Days • Exp: ' + dateIso).slice(0, 40);
                    }
                  } else if (expText.length >= 2) {
                    billingCycle = ('Exp: ' + expText).slice(0, 40);
                  }
                }
              }

              var statusCell = idxStatus >= 0 ? cells[idxStatus] : null;
              var statusRawText = '';
              if (statusCell) {
                var toggleChk = statusCell.querySelector('input[type="checkbox"], [role="switch"]');
                var toggleOffEl = statusCell.querySelector('.toggle.off, .bootstrap-switch-off, .switch.off, .btn-off, [aria-checked="false"], [aria-pressed="false"], .fa-toggle-off');
                var toggleOnEl = statusCell.querySelector('.toggle:not(.off), .bootstrap-switch-on, .switch.on, [aria-checked="true"], [aria-pressed="true"], .fa-toggle-on');
                var knobEl = statusCell.querySelector('.switchery small, .switch-handle, .slider, .knob, .toggle-handle');
                if (toggleOffEl) {
                  statusRawText = 'Suspended';
                } else if (toggleChk) {
                  statusRawText = toggleChk.checked ? 'Active' : 'Suspended';
                } else if (knobEl) {
                  var knobStyle = (knobEl.getAttribute('style') || '').toLowerCase();
                  if (/left\s*:\s*0(?:px|%|em|rem)?(?:\s|;|$)|translatex\(\s*0(?:px)?\s*\)|translate3d\(\s*0(?:px)?/i.test(knobStyle)) {
                    statusRawText = 'Suspended';
                  } else if (doc === document && knobEl.parentElement) {
                    var kRect = knobEl.getBoundingClientRect();
                    var pRect = knobEl.parentElement.getBoundingClientRect();
                    if (kRect.width > 0 && pRect.width > kRect.width + 4) {
                      var relCenter = (kRect.left + kRect.width / 2) - pRect.left;
                      statusRawText = relCenter <= (pRect.width / 2) ? 'Suspended' : 'Active';
                    }
                  }
                } else if (toggleOnEl) {
                  statusRawText = 'Active';
                }
                if (!statusRawText) {
                  statusRawText = clean(statusCell.innerText || statusCell.textContent);
                }
                if (!statusRawText) {
                  var badgeEl = statusCell.querySelector('[title],[data-original-title],[aria-label],[data-status]');
                  if (badgeEl) {
                    statusRawText = clean(
                      badgeEl.getAttribute('data-status') ||
                      badgeEl.getAttribute('title') ||
                      badgeEl.getAttribute('data-original-title') ||
                      badgeEl.getAttribute('aria-label') ||
                      ''
                    );
                  }
                }
                if (!statusRawText) {
                  var statusHtmlLower = (statusCell.innerHTML || '').toLowerCase();
                  if (/suspend|disable|inactive|toggle-off|switch-off|fa-toggle-off|badge-danger|label-danger|text-danger|btn-danger|fa-times|fa-ban/.test(statusHtmlLower)) {
                    statusRawText = 'Suspended';
                  } else if (/toggle-on|switch-on|fa-toggle-on|badge-success|label-success|text-success|fa-check/.test(statusHtmlLower)) {
                    statusRawText = 'Active';
                  }
                }
              }
              var statusRaw = statusRawText.toUpperCase();
              var rDaysText = expText;
              var rDaysCount = (typeof remDays === 'number' && !isNaN(remDays)) ? remDays : null;
              var isExpiredRow = expiredByDaysOrLabel || statusRaw.includes('EXPIRE') || (rDaysCount !== null && rDaysCount < 0) || /expire/i.test(rDaysText);
              var isInactiveRow = statusRaw.includes('INACTIVE') || statusRaw.includes('DISABLE') || statusRaw.includes('SUSPEND') || statusRaw.includes('LOCK') || statusRaw === 'OFF';
              var status = 'ACTIVE';
              if (isExpiredRow) {
                status = 'EXPIRED';
              } else if (isInactiveRow) {
                status = 'SUSPENDED';
              } else if (due > 0 || statusRaw.includes('DUE') || statusRaw.includes('UNPAID')) {
                status = 'DUE';
              } else if (statusRaw.includes('ACTIVE') || statusRaw.includes('ONLINE') || statusRaw.includes('PAID') || statusRaw.includes('ENABLE') || statusRaw.includes('OK') || statusRaw === 'ON') {
                status = 'ACTIVE';
              } else if (statusRaw) {
                status = 'UNKNOWN';
              }
              if (isExpiredRow && !/expired/i.test(billingCycle)) {
                billingCycle = (billingCycle ? (billingCycle + ' • Expired') : 'Expired').slice(0, 40);
              }

              var zoneArea = idxZone >= 0 && cells[idxZone] ? clean(cells[idxZone].innerText || cells[idxZone].textContent) : '';
              var subZoneBox = idxBox >= 0 && cells[idxBox] ? clean(cells[idxBox].innerText || cells[idxBox].textContent) : '';
              var connType = idxConnType >= 0 && cells[idxConnType] ? clean(cells[idxConnType].innerText || cells[idxConnType].textContent) : '';
              var ipAddr = idxIp >= 0 && cells[idxIp] ? extractIpFromText(cells[idxIp].innerText || cells[idxIp].textContent) : extractIpFromText(rawIdCell);
              var macAddr = idxMac >= 0 && cells[idxMac] ? extractMacFromText(cells[idxMac].innerText || cells[idxMac].textContent) : '';
              var connectionDate = idxConnectionDate >= 0 && cells[idxConnectionDate] ? clean(cells[idxConnectionDate].innerText || cells[idxConnectionDate].textContent).slice(0, 48) : '';
              var address = idxAddress >= 0 && cells[idxAddress] ? clean(cells[idxAddress].innerText || cells[idxAddress].textContent).slice(0, 180) : '';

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
                pppoePassword: rowPass,
                rawPanelStatus: statusRawText.slice(0, 40),
                remainingDaysText: (rDaysText || '').slice(0, 40),
                remainingDaysCount: (typeof rDaysCount === 'number' && !isNaN(rDaysCount)) ? rDaysCount : null,
                zoneArea: zoneArea.slice(0, 60),
                subZoneBox: subZoneBox.slice(0, 60),
                connectionType: connType.slice(0, 30),
                ipAddress: ipAddr.slice(0, 64),
                macAddress: macAddr.slice(0, 32),
                connectionDate: connectionDate,
                address: address
              });
              if (results.length >= 600) break;
            }
          }
          return { rows: results, detailQueue: detailQueue };
        };

        var extractActiveMonitoringFromDoc = function(doc) {
          var entries = [];
          var tables = doc.querySelectorAll('table');
          var scoreMonStatus = function(c) {
            if (!c) return -1;
            if (c === 'status' || c === 'conn status' || c === 'conn. status' || c === 'online status' || c === 'monitoring status' || c === 'link status' || c.includes('conn status') || c.includes('online status')) return 100;
            if (c === 'connection' || c === 'online' || c === 'connect' || c.includes('connection status')) return 85;
            if (c === 'state' || c === 'm. status' || c === 'm.status' || c.includes('status')) return 50;
            return -1;
          };
          for (var t = 0; t < tables.length; t++) {
            var table = tables[t];
            if (table.parentElement && table.parentElement.closest && table.parentElement.closest('table')) continue;
            if (table.closest && table.closest('.dataTables_scrollHead')) continue;
            var headerCells = table.querySelectorAll('thead th, tr:first-child th');
            var headers = [];
            for (var h = 0; h < headerCells.length; h++) {
              var th = headerCells[h];
              if (th.closest && th.closest('table') !== table) continue;
              headers.push(clean(th.innerText || th.textContent).toLowerCase());
            }
            if (headers.length < 2) continue;

            var idxId = -1, bestIdScore = -1, idxName = -1, idxPkg = -1, idxStatus = -1, bestMonStatusScore = -1;
            var idxIp = -1, idxUptime = -1, idxCaller = -1, idxRx = -1, idxTx = -1, idxTraffic = -1, idxRxTotal = -1, idxTxTotal = -1, idxNas = -1, idxPing = -1, idxAction = -1;
            for (var i = 0; i < headers.length; i++) {
              var sScore = scoreIdHeader(headers[i]);
              if (sScore > bestIdScore) {
                bestIdScore = sScore;
                idxId = i;
              }
            }
            for (var j = 0; j < headers.length; j++) {
              var col = headers[j];
              if (j === idxId || isSerialHeader(col)) continue;
              if (idxName < 0 && (col.includes('name') || col === 'client' || col === 'customer')) idxName = j;
              if (idxPkg < 0 && (col.includes('package') || col.includes('profile') || col.includes('plan'))) idxPkg = j;
              var mScore = scoreMonStatus(col);
              if (mScore > bestMonStatusScore) {
                bestMonStatusScore = mScore;
                idxStatus = j;
              }
              if (idxIp < 0 && (col.includes('ip') || col.includes('address') || col.includes('remote'))) idxIp = j;
              if (idxUptime < 0 && (col.includes('uptime') || col.includes('duration') || col.includes('connected') || col.includes('session time'))) idxUptime = j;
              if (idxCaller < 0 && (col.includes('caller') || col.includes('mac'))) idxCaller = j;
              if (idxRxTotal < 0 && (col.includes('total rx') || col.includes('rx byte') || col.includes('download mb') || col.includes('download gb') || col.includes('used rx'))) idxRxTotal = j;
              if (idxTxTotal < 0 && (col.includes('total tx') || col.includes('tx byte') || col.includes('upload mb') || col.includes('upload gb') || col.includes('used tx'))) idxTxTotal = j;
              if (idxRx < 0 && (col.includes('rx') || col.includes('download') || col.includes('down speed'))) idxRx = j;
              if (idxTx < 0 && (col.includes('tx') || col.includes('upload') || col.includes('up speed'))) idxTx = j;
              if (idxTraffic < 0 && (col.includes('traffic') || col.includes('bandwidth') || col.includes('throughput') || col === 'speed')) idxTraffic = j;
              if (idxPing < 0 && (col.includes('ping') || col.includes('latency') || col.includes('rtt'))) idxPing = j;
              if (idxNas < 0 && (col.includes('nas') || col.includes('interface') || col.includes('router') || col.includes('mikrotik'))) idxNas = j;
              if (idxAction < 0 && (col === 'action' || col === 'actions' || col.includes('action'))) idxAction = j;
            }
            if (idxId < 0) continue;

            var unsafeActionRe = /reconnect|refresh|sync|reset|disconnect|kick|kill|delete|remove|edit|disable|suspend|toggle|restart|reboot|lock|logout|update/i;
            var pingActionRe = /ping|fa-sitemap|sitemap|network-wired|project-diagram/i;
            var trafficActionRe = /live\s*traffic|traffic|bar-chart|fa-bar-chart|chart-bar|chart-line|area-chart|analytics|bandwidth/i;

            // Collect inline <script> URLs so onclick="FnName('arg')" handlers can resolve safe read-only GET endpoints
            var scriptBodies = [];
            try {
              var scripts = doc.querySelectorAll('script:not([src])');
              for (var si = 0; si < scripts.length; si++) {
                var stxt = scripts[si].textContent || '';
                if (stxt && stxt.length < 150000) scriptBodies.push(stxt);
              }
            } catch (_) {}
            var combinedScripts = scriptBodies.join('\n');

            var resolveOnclickScriptUrl = function(onclickAttr, fallbackBase) {
              if (!onclickAttr || !combinedScripts) return '';
              var fnMatch = onclickAttr.match(/([A-Za-z_$][\w$]*)\s*\(([^)]*)\)/);
              if (!fnMatch) return '';
              var fnName = fnMatch[1];
              var rawArgs = (fnMatch[2] || '').split(',').map(function(a) {
                return a.trim().replace(/^['"]|['"]$/g, '');
              }).filter(Boolean);
              if (unsafeActionRe.test(fnName)) return '';
              var fnRe = new RegExp('(?:function\\s+' + fnName + '|' + fnName + '\\s*=\\s*function)\\s*\\(([^)]*)\\)\\s*\\{([\\s\\S]{0,1800}?)\\}', 'i');
              var bodyMatch = combinedScripts.match(fnRe);
              if (!bodyMatch) return '';
              var paramNames = (bodyMatch[1] || '').split(',').map(function(p) { return p.trim(); }).filter(Boolean);
              var fnBody = bodyMatch[2] || '';
              var urlMatch = fnBody.match(/(?:url\s*:\s*|\$\.(?:get|ajax|getJSON)\s*\(\s*|fetch\s*\(\s*|load\s*\(\s*|href\s*=\s*)['"](\/[^'"]+|https:\/\/[^'"]+)['"]/i);
              if (!urlMatch || !urlMatch[1]) return '';
              var tpl = urlMatch[1];
              if (rawArgs.length > 0 && paramNames.length > 0) {
                var sep = tpl.indexOf('?') >= 0 ? '&' : '?';
                var firstParam = paramNames[0];
                var firstArg = encodeURIComponent(rawArgs[0]);
                if (tpl.endsWith('=') || tpl.endsWith('/')) {
                  tpl = tpl + firstArg;
                } else if (!tpl.includes(firstParam + '=')) {
                  tpl = tpl + sep + encodeURIComponent(firstParam) + '=' + firstArg;
                }
              }
              if (unsafeActionRe.test(tpl)) return '';
              try {
                var r = new URL(tpl, fallbackBase || window.location.href);
                if (r.origin === window.location.origin) return r.href;
              } catch (_) {}
              return '';
            };

            var resolveSafeRowActionUrl = function(el, fallbackBase) {
              if (!el) return '';
              var rawAttrs = [
                el.getAttribute('data-url') || '',
                el.getAttribute('data-href') || '',
                el.getAttribute('data-action') || '',
                el.getAttribute('href') || ''
              ];
              var onclickAttr = el.getAttribute('onclick') || '';
              if (onclickAttr) {
                var urlInOnclick = onclickAttr.match(/['"](\/[^'"]+|https:\/\/[^'"]+)['"]/i);
                if (urlInOnclick && urlInOnclick[1]) {
                  rawAttrs.push(urlInOnclick[1]);
                } else {
                  var scriptUrl = resolveOnclickScriptUrl(onclickAttr, fallbackBase);
                  if (scriptUrl) rawAttrs.push(scriptUrl);
                }
              }
              for (var a = 0; a < rawAttrs.length; a++) {
                var candidate = (rawAttrs[a] || '').trim();
                if (!candidate || candidate === '#' || candidate.toLowerCase().indexOf('javascript:') === 0) continue;
                if (unsafeActionRe.test(candidate)) continue;
                try {
                  var resolved = new URL(candidate, fallbackBase || window.location.href);
                  if (resolved.origin === window.location.origin) {
                    return resolved.href;
                  }
                } catch (_) {}
              }
              return '';
            };

            var bodyRows = getAllTableRows(doc, table);
            for (var r = 0; r < bodyRows.length; r++) {
              var row = bodyRows[r];
              if (row.querySelectorAll('th').length > 0) continue;
              var cells = row.querySelectorAll('td');
              if (cells.length < 2) continue;
              var subId = cells[idxId] ? extractIdIpValue(cells[idxId]) : '';
              if (!subId || isInvalidIdToken(subId)) continue;
              var rawIdTxt = cells[idxId] ? (cells[idxId].innerText || cells[idxId].textContent || '') : '';
              var custName = idxName >= 0 && cells[idxName] ? clean(cells[idxName].innerText || cells[idxName].textContent) : '';
              var pkg = idxPkg >= 0 && cells[idxPkg] ? clean(cells[idxPkg].innerText || cells[idxPkg].textContent) : '';
              var monStatusCell = idxStatus >= 0 ? cells[idxStatus] : null;
              var monStatusTxt = monStatusCell ? clean(monStatusCell.innerText || monStatusCell.textContent) : '';
              var monStatusHtml = monStatusCell ? (monStatusCell.innerHTML || '').toLowerCase() : '';
              var monStatusAttr = '';
              if (monStatusCell) {
                var stBadge = monStatusCell.querySelector('[title],[data-original-title],[aria-label],[data-status]');
                if (stBadge) {
                  monStatusAttr = clean(
                    stBadge.getAttribute('data-status') ||
                    stBadge.getAttribute('title') ||
                    stBadge.getAttribute('data-original-title') ||
                    stBadge.getAttribute('aria-label') ||
                    ''
                  );
                }
              }
              var monStatusCombined = clean(monStatusTxt + ' ' + monStatusAttr + ' ' + monStatusHtml).toLowerCase();
              var liveIp = idxIp >= 0 && cells[idxIp] ? (extractIpFromText(cells[idxIp].innerText || cells[idxIp].textContent) || clean(cells[idxIp].innerText || cells[idxIp].textContent)) : extractIpFromText(rawIdTxt);
              var uptime = idxUptime >= 0 && cells[idxUptime] ? clean(cells[idxUptime].innerText || cells[idxUptime].textContent) : '';
              var caller = idxCaller >= 0 && cells[idxCaller] ? clean(cells[idxCaller].innerText || cells[idxCaller].textContent) : '';
              var rxRate = idxRx >= 0 && cells[idxRx] ? clean(cells[idxRx].innerText || cells[idxRx].textContent) : '';
              var txRate = idxTx >= 0 && cells[idxTx] ? clean(cells[idxTx].innerText || cells[idxTx].textContent) : '';
              var combinedTraffic = idxTraffic >= 0 && cells[idxTraffic] ? clean(cells[idxTraffic].innerText || cells[idxTraffic].textContent) : '';
              if (combinedTraffic && (!rxRate || !txRate)) {
                var splitTraffic = combinedTraffic.split(/\s*[\/|]\s*|\n+/);
                if (splitTraffic.length >= 2) {
                  if (!rxRate) rxRate = clean(splitTraffic[0].replace(/^(?:rx|down(?:load)?|↓)\s*:?\s*/i, ''));
                  if (!txRate) txRate = clean(splitTraffic[1].replace(/^(?:tx|up(?:load)?|↑)\s*:?\s*/i, ''));
                } else if (!rxRate) {
                  rxRate = combinedTraffic;
                }
              }
              var pingDetails = idxPing >= 0 && cells[idxPing] ? clean(cells[idxPing].innerText || cells[idxPing].textContent) : '';
              var resolvedMonTxt = clean(monStatusTxt || monStatusAttr);
              var normalizedMonStatus = resolvedMonTxt.toLowerCase().replace(/\s+/g, ' ');
              var isConnected = (normalizedMonStatus === 'online' || normalizedMonStatus === 'connected');
              var rxTotal = idxRxTotal >= 0 && cells[idxRxTotal] ? clean(cells[idxRxTotal].innerText || cells[idxRxTotal].textContent) : '';
              var txTotal = idxTxTotal >= 0 && cells[idxTxTotal] ? clean(cells[idxTxTotal].innerText || cells[idxTxTotal].textContent) : '';
              var nas = idxNas >= 0 && cells[idxNas] ? clean(cells[idxNas].innerText || cells[idxNas].textContent) : '';

              var rowPingUrl = '';
              var rowTrafficUrl = '';
              var actionContainer = (idxAction >= 0 && cells[idxAction]) ? cells[idxAction] : row;
              var actionTriggers = actionContainer.querySelectorAll('a, button, [onclick], [data-url], [data-href]');
              for (var ai = 0; ai < actionTriggers.length; ai++) {
                var actEl = actionTriggers[ai];
                var childHints = [];
                var actChildren = actEl.querySelectorAll('i, span, svg');
                for (var aci = 0; aci < actChildren.length; aci++) {
                  var ch = actChildren[aci];
                  childHints.push(
                    ch.getAttribute('title') || '',
                    ch.getAttribute('data-original-title') || '',
                    ch.getAttribute('data-bs-original-title') || '',
                    ch.getAttribute('class') || ''
                  );
                }
                var actMeta = [
                  actEl.getAttribute('title') || '',
                  actEl.getAttribute('data-original-title') || '',
                  actEl.getAttribute('data-bs-original-title') || '',
                  actEl.getAttribute('data-tooltip') || '',
                  actEl.getAttribute('data-title') || '',
                  actEl.getAttribute('aria-label') || '',
                  actEl.getAttribute('class') || '',
                  actEl.getAttribute('href') || '',
                  actEl.getAttribute('data-url') || '',
                  actEl.getAttribute('onclick') || '',
                  actEl.innerText || actEl.textContent || '',
                  actEl.innerHTML || '',
                  childHints.join(' ')
                ].join(' ').toLowerCase();
                if (unsafeActionRe.test(actMeta)) continue;
                var safeEndpoint = resolveSafeRowActionUrl(actEl, (doc.URL || window.location.href));
                if (!safeEndpoint) continue;
                if (!rowPingUrl && pingActionRe.test(actMeta)) {
                  rowPingUrl = safeEndpoint;
                } else if (!rowTrafficUrl && trafficActionRe.test(actMeta)) {
                  rowTrafficUrl = safeEndpoint;
                }
              }

              entries.push({
                subscriberId: subId.slice(0, 40),
                customerName: custName.slice(0, 80),
                packageName: pkg.slice(0, 60),
                liveIp: liveIp.slice(0, 64),
                uptime: uptime.slice(0, 40),
                callerIdMac: caller.slice(0, 40),
                rxRate: rxRate.slice(0, 32),
                txRate: txRate.slice(0, 32),
                rxTotal: rxTotal.slice(0, 32),
                txTotal: txTotal.slice(0, 32),
                nasInterface: nas.slice(0, 60),
                isConnected: isConnected,
                monitoringStatus: resolvedMonTxt.slice(0, 32),
                pingDetails: pingDetails.slice(0, 120),
                _pingUrl: rowPingUrl,
                _trafficUrl: rowTrafficUrl
              });
              if (entries.length >= 600) break;
            }
          }
          return entries;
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
        forceRefetchCurrentUrl: Boolean = false,
        preferredClientListUrl: String = "",
        preferredMonitoringUrl: String = ""
    ): String {
        val discoverFlag = if (includeSameOriginDiscovery) "true" else "false"
        val refetchFlag = if (forceRefetchCurrentUrl) "true" else "false"
        val quotedPreferredClientUrl = JSONObject.quote(preferredClientListUrl.trim())
        val quotedPreferredMonitorUrl = JSONObject.quote(preferredMonitoringUrl.trim())
        return """
            (function() {
              try {
                $SHARED_DOM_HELPERS_JS
                if (isLoginDocument(document)) return 'login_page';
                var clientListMap = {};
                var monitoringMap = {};
                var detailQueue = [];
                var addClientRows = function(list) {
                  for (var i = 0; i < list.length; i++) {
                    var r = list[i];
                    var key = (r.subscriberId || '').trim().toLowerCase();
                    if (!key) continue;
                    var prev = clientListMap[key];
                    if (!prev) {
                      clientListMap[key] = r;
                    } else {
                      clientListMap[key] = {
                        subscriberId: prev.subscriberId || r.subscriberId,
                        customerName: (r.customerName && r.customerName !== r.subscriberId) ? r.customerName : prev.customerName,
                        phoneNumber: prev.phoneNumber || r.phoneNumber,
                        packageName: (r.packageName && r.packageName !== 'Rocket Fiber Broadband') ? r.packageName : prev.packageName,
                        monthlyFeeBdt: r.monthlyFeeBdt > 0 ? r.monthlyFeeBdt : prev.monthlyFeeBdt,
                        dueAmountBdt: r.dueAmountBdt > 0 ? r.dueAmountBdt : prev.dueAmountBdt,
                        billingCycle: r.billingCycle || prev.billingCycle || '',
                        connectionStatus: r.connectionStatus || prev.connectionStatus,
                        pppoePassword: prev.pppoePassword || r.pppoePassword || '',
                        rawPanelStatus: r.rawPanelStatus || prev.rawPanelStatus || '',
                        zoneArea: r.zoneArea || prev.zoneArea || '',
                        subZoneBox: r.subZoneBox || prev.subZoneBox || '',
                        connectionType: r.connectionType || prev.connectionType || '',
                        ipAddress: r.ipAddress || prev.ipAddress || '',
                        macAddress: r.macAddress || prev.macAddress || '',
                        connectionDate: r.connectionDate || prev.connectionDate || '',
                        address: r.address || prev.address || ''
                      };
                    }
                  }
                };
                var addMonitoringRows = function(list) {
                  for (var i = 0; i < list.length; i++) {
                    var m = list[i];
                    var key = (m.subscriberId || '').trim().toLowerCase();
                    if (!key) continue;
                    monitoringMap[key] = m;
                  }
                };

                var wallets = extractWalletsFromDoc(document);
                var currentPathLower = extractPathLower(window.location.href);
                var currentSignal = getDocSignalText(document, window.location.href);
                var currentIsMonitoring = isActiveMonitoringSignal(currentSignal);
                var prefClientLower = ($quotedPreferredClientUrl || '').toLowerCase();
                var strictMacResellerMode = prefClientLower.includes('macresellerclient');
                var isStrictClientPath = function(pLower) {
                  if (!pLower) return false;
                  var cleanP = pLower.replace(/\/+$/, '');
                  return !strictMacResellerMode || /\/macresellerclient(?:\/index|\/list|\/all)?$/.test(cleanP);
                };
                var currentIsClientList = !currentIsMonitoring && isStrictClientPath(currentPathLower) && (
                  isAuthoritativeClientListPath(currentPathLower) ||
                  isClientListSignal(currentSignal)
                );
                var isAuthoritativeClientList = false;
                var hasActiveMonitoringSnapshot = false;
                var clientListUrl = currentIsClientList ? window.location.href : '';
                var activeMonitoringUrl = currentIsMonitoring ? window.location.href : '';

                if (currentIsMonitoring) {
                  var mRows = extractActiveMonitoringFromDoc(document);
                  if (mRows.length > 0) {
                    addMonitoringRows(mRows);
                    hasActiveMonitoringSnapshot = true;
                  }
                } else if (currentIsClientList) {
                  var clRes = extractSubscribersFromDoc(document, window.location.href);
                  if (clRes.rows.length > 0) {
                    addClientRows(clRes.rows);
                    isAuthoritativeClientList = true;
                    detailQueue = detailQueue.concat(clRes.detailQueue).slice(0, 12);
                  }
                }

                var discoveredUrls = [];
                var clientListCandidateUrls = [];
                var activeMonitorCandidateUrls = [];
                var walletCandidateUrls = [];
                if ($refetchFlag) {
                  discoveredUrls.push(window.location.href);
                }

                if ($discoverFlag || $refetchFlag || $quotedPreferredMonitorUrl) {
                  var seen = {};
                  seen[window.location.href] = true;
                  var pushCandidateIfValid = function(rawTarget, bucket, requireClientList) {
                    if (!rawTarget) return;
                    try {
                      var resolved = new URL(rawTarget, window.location.href);
                      if (resolved.origin !== window.location.origin) return;
                      if (seen[resolved.href]) return;
                      var pLower = resolved.pathname.toLowerCase();
                      if (isActiveMonitoringSignal(pLower) && requireClientList) return;
                      if (requireClientList && isNonListClientAction(pLower)) return;
                      seen[resolved.href] = true;
                      bucket.push(resolved.href);
                    } catch (_) {}
                  };

                  var prefMon = $quotedPreferredMonitorUrl;
                  if (prefMon) pushCandidateIfValid(prefMon, activeMonitorCandidateUrls, false);

                  if ($discoverFlag || $refetchFlag) {
                    var prefClient = $quotedPreferredClientUrl;
                    if (prefClient) pushCandidateIfValid(prefClient, clientListCandidateUrls, true);
                    pushCandidateIfValid('/MACResellerClient/Index', clientListCandidateUrls, true);
                    pushCandidateIfValid('/MACResellerMonitoring/Index', activeMonitorCandidateUrls, false);

                    var links = document.querySelectorAll('a[href]');
                    for (var i = 0; i < links.length; i++) {
                      var rawHref = links[i].getAttribute('href') || '';
                      if (!rawHref || rawHref.startsWith('#') || rawHref.startsWith('javascript:')) continue;
                      try {
                        var u = new URL(rawHref, window.location.href);
                        if (u.origin !== window.location.origin) continue;
                        if (seen[u.href]) continue;
                        var linkText = clean(links[i].innerText || links[i].textContent || '');
                        var uPath = u.pathname.toLowerCase();
                        var full = (uPath + ' ' + u.search + ' ' + linkText).toLowerCase();
                        if (/logout|logoff|signout|delete|remove|print|pdf|export|download|add|create|edit/.test(full)) continue;
                        if (isActiveMonitoringSignal(full)) {
                          seen[u.href] = true;
                          activeMonitorCandidateUrls.push(u.href);
                        } else if (isStrictClientPath(uPath) && (isAuthoritativeClientListPath(uPath) || isClientListSignal(full))) {
                          seen[u.href] = true;
                          clientListCandidateUrls.push(u.href);
                        } else if (/billpayment|bkash|nagad|rocket|wallet|merchant|setting/.test(full)) {
                          seen[u.href] = true;
                          walletCandidateUrls.push(u.href);
                        }
                      } catch (_) {}
                    }
                  }
                }

                var currentPagination = [];
                if (currentIsClientList || currentIsMonitoring) {
                  currentPagination = getPaginationUrls(document, window.location.href);
                }

                discoveredUrls = discoveredUrls.concat(
                  clientListCandidateUrls.slice(0, 3),
                  activeMonitorCandidateUrls.slice(0, 2),
                  walletCandidateUrls.slice(0, 2)
                );

                var emitSnapshot = function(isFinal) {
                  var outRows = [];
                  for (var k in clientListMap) {
                    if (Object.prototype.hasOwnProperty.call(clientListMap, k)) {
                      outRows.push(clientListMap[k]);
                    }
                  }
                  var outMonitoring = [];
                  for (var mk in monitoringMap) {
                    if (Object.prototype.hasOwnProperty.call(monitoringMap, mk)) {
                      var mEntry = monitoringMap[mk];
                      outMonitoring.push({
                        subscriberId: mEntry.subscriberId || '',
                        customerName: mEntry.customerName || '',
                        packageName: mEntry.packageName || '',
                        liveIp: mEntry.liveIp || '',
                        uptime: mEntry.uptime || '',
                        callerIdMac: mEntry.callerIdMac || '',
                        rxRate: mEntry.rxRate || '',
                        txRate: mEntry.txRate || '',
                        rxTotal: mEntry.rxTotal || '',
                        txTotal: mEntry.txTotal || '',
                        nasInterface: mEntry.nasInterface || '',
                        isConnected: !!mEntry.isConnected,
                        monitoringStatus: mEntry.monitoringStatus || '',
                        pingDetails: mEntry.pingDetails || ''
                      });
                    }
                  }
                  var payload = JSON.stringify({
                    isPartial: !isFinal,
                    ispName: wallets.ispName || '',
                    bkashNumber: wallets.bkash || '',
                    nagadNumber: wallets.nagad || '',
                    rocketNumber: wallets.rocket || '',
                    supportNotice: wallets.notice || '',
                    sourceUrl: window.location.href,
                    isAuthoritativeClientList: isAuthoritativeClientList,
                    hasActiveMonitoringSnapshot: hasActiveMonitoringSnapshot,
                    clientListUrl: clientListUrl,
                    activeMonitoringUrl: activeMonitoringUrl,
                    discoveredUrls: discoveredUrls,
                    subscribers: outRows.slice(0, 600),
                    activeMonitoringEntries: outMonitoring.slice(0, 600)
                  });
                  if (window.RocketAutoSyncBridge && typeof window.RocketAutoSyncBridge.onAutoSyncPayload === 'function') {
                    window.RocketAutoSyncBridge.onAutoSyncPayload(payload);
                  }
                  return payload;
                };

                var fetchOpts = $refetchFlag
                  ? { credentials: 'same-origin', cache: 'no-store' }
                  : { credentials: 'same-origin' };

                var fetchDoc = async function(targetUrl) {
                  var resp = await fetch(targetUrl, fetchOpts);
                  if (!resp.ok) return null;
                  var finalPath = extractPathLower(resp.url || targetUrl);
                  if (/\/account\/login|\/login$/.test(finalPath)) return null;
                  var ctype = (resp.headers.get('content-type') || '').toLowerCase();
                  if (!ctype.includes('text/html')) return null;
                  var html = await resp.text();
                  var parsed = new DOMParser().parseFromString(html, 'text/html');
                  if (isLoginDocument(parsed)) return null;
                  return { doc: parsed, url: resp.url || targetUrl, pathLower: finalPath };
                };

                var runAsync = async function() {
                  // 1. If we started on Client List or Active Monitoring, crawl any fresh refetch + pagination links
                  if ($refetchFlag && (currentIsClientList || currentIsMonitoring)) {
                    var curRefetched = await fetchDoc(window.location.href);
                    if (curRefetched && curRefetched.doc) {
                      if (currentIsClientList) {
                        var cr = extractSubscribersFromDoc(curRefetched.doc, curRefetched.url);
                        if (cr.rows.length > 0) {
                          clientListMap = {};
                          addClientRows(cr.rows);
                          isAuthoritativeClientList = true;
                        }
                      } else if (currentIsMonitoring) {
                        var mr = extractActiveMonitoringFromDoc(curRefetched.doc);
                        if (mr.length > 0) {
                          monitoringMap = {};
                          addMonitoringRows(mr);
                          hasActiveMonitoringSnapshot = true;
                        }
                      }
                    }
                  }
                  for (var cp = 0; cp < currentPagination.length; cp++) {
                    try {
                      var pRes = await fetchDoc(currentPagination[cp]);
                      if (!pRes || !pRes.doc) continue;
                      if (currentIsClientList) {
                        addClientRows(extractSubscribersFromDoc(pRes.doc, pRes.url).rows);
                      } else if (currentIsMonitoring) {
                        addMonitoringRows(extractActiveMonitoringFromDoc(pRes.doc));
                      }
                    } catch (_) {}
                  }

                  // 2. Discover & crawl exact Client List link (authoritative override)
                  for (var ci = 0; ci < clientListCandidateUrls.length && !isAuthoritativeClientList; ci++) {
                    try {
                      var clUrl = clientListCandidateUrls[ci];
                      var clRes = await fetchDoc(clUrl);
                      if (!clRes || !clRes.doc) continue;
                      if (isActiveMonitoringSignal(clRes.pathLower) || isNonListClientAction(clRes.pathLower)) continue;
                      if (!isStrictClientPath(clRes.pathLower)) continue;
                      if (!isAuthoritativeClientListPath(clRes.pathLower) && !isClientListSignal(getDocSignalText(clRes.doc, clRes.url))) continue;
                      var clExtract = extractSubscribersFromDoc(clRes.doc, clRes.url);
                      if (clExtract.rows.length > 0) {
                        clientListMap = {};
                        addClientRows(clExtract.rows);
                        isAuthoritativeClientList = true;
                        clientListUrl = clRes.url;
                        detailQueue = detailQueue.concat(clExtract.detailQueue).slice(0, 12);
                        var clPages = getPaginationUrls(clRes.doc, clRes.url);
                        for (var clp = 0; clp < clPages.length; clp++) {
                          var clPageRes = await fetchDoc(clPages[clp]);
                          if (clPageRes && clPageRes.doc) {
                            addClientRows(extractSubscribersFromDoc(clPageRes.doc, clPageRes.url).rows);
                          }
                        }
                      }
                    } catch (_) {}
                  }

                  // 3. Discover & crawl Active Client Monitoring link
                  for (var ai = 0; ai < activeMonitorCandidateUrls.length && !hasActiveMonitoringSnapshot; ai++) {
                    try {
                      var amUrl = activeMonitorCandidateUrls[ai];
                      var amRes = await fetchDoc(amUrl);
                      if (!amRes || !amRes.doc) continue;
                      var amRows = extractActiveMonitoringFromDoc(amRes.doc);
                      if (amRows.length > 0) {
                        addMonitoringRows(amRows);
                        hasActiveMonitoringSnapshot = true;
                        activeMonitoringUrl = amRes.url;
                        var amPages = getPaginationUrls(amRes.doc, amRes.url);
                        for (var amp = 0; amp < amPages.length; amp++) {
                          var amPageRes = await fetchDoc(amPages[amp]);
                          if (amPageRes && amPageRes.doc) {
                            addMonitoringRows(extractActiveMonitoringFromDoc(amPageRes.doc));
                          }
                        }
                      }
                    } catch (_) {}
                  }

                  if (Object.keys(clientListMap).length > 0 || Object.keys(monitoringMap).length > 0) {
                    emitSnapshot(false);
                  }

                  // 4. Inspect Wallet / Merchant pages ONLY for ISP wallet numbers
                  var extraDiscovered = false;
                  for (var wi = 0; wi < walletCandidateUrls.length && wi < 3; wi++) {
                    try {
                      var wRes = await fetchDoc(walletCandidateUrls[wi]);
                      if (!wRes || !wRes.doc) continue;
                      var w = extractWalletsFromDoc(wRes.doc);
                      if (!wallets.bkash && w.bkash) { wallets.bkash = w.bkash; extraDiscovered = true; }
                      if (!wallets.nagad && w.nagad) { wallets.nagad = w.nagad; extraDiscovered = true; }
                      if (!wallets.rocket && w.rocket) { wallets.rocket = w.rocket; extraDiscovered = true; }
                      if (!wallets.ispName && w.ispName) { wallets.ispName = w.ispName; extraDiscovered = true; }
                    } catch (_) {}
                  }

                  // 5. Try detail password lookup up to 6 clients quickly
                  for (var d = 0; d < detailQueue.length && d < 6; d++) {
                    var item = detailQueue[d];
                    var key = (item.subscriberId || '').trim().toLowerCase();
                    if (!key || !clientListMap[key] || clientListMap[key].pppoePassword) continue;
                    try {
                      var dRes = await fetchDoc(item.url);
                      if (!dRes || !dRes.doc) continue;
                      var pEl = dRes.doc.querySelector(
                        'input[name*="pppoepass" i], input[name*="password" i], input[name*="secret" i], input[id*="password" i], input[id*="secret" i]'
                      );
                      var foundPass = validPass(pEl ? pEl.value : '');
                      if (foundPass) {
                        clientListMap[key].pppoePassword = foundPass;
                        extraDiscovered = true;
                      }
                    } catch (_) {}
                  }

                  var parseTelemetryResponse = async function(targetUrl) {
                    if (!targetUrl || /reconnect|refresh|reset|disconnect|kick|kill|delete|remove|edit|disable|suspend|logout/i.test(targetUrl)) {
                      return null;
                    }
                    try {
                      var ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
                      var timer = ctrl ? setTimeout(function() { ctrl.abort(); }, 3500) : null;
                      var resp = await fetch(targetUrl, {
                        credentials: 'same-origin',
                        cache: 'no-store',
                        headers: { 'X-Requested-With': 'XMLHttpRequest' },
                        signal: ctrl ? ctrl.signal : undefined
                      });
                      if (timer) clearTimeout(timer);
                      if (!resp.ok) return null;
                      var rawBody = await resp.text();
                      var trimmed = (rawBody || '').trim();
                      if (!trimmed) return null;
                      var ctype = (resp.headers.get('content-type') || '').toLowerCase();
                      if (ctype.includes('json') || trimmed.startsWith('{') || trimmed.startsWith('[')) {
                        try {
                          var formatRateVal = function(raw) {
                            var s = clean(String(raw == null ? '' : raw));
                            if (!s) return '';
                            if (/[a-zA-Z]/.test(s)) return s;
                            var bps = parseFloat(s);
                            if (isNaN(bps) || bps < 0) return '';
                            if (bps >= 1000000) return (bps / 1000000).toFixed(2) + ' Mbps';
                            if (bps >= 1000) return Math.round(bps / 1000) + ' Kbps';
                            return Math.round(bps) + ' bps';
                          };
                          var j = JSON.parse(trimmed);
                          var item = Array.isArray(j) ? (j[0] || {}) : (j.data && !Array.isArray(j.data) ? j.data : (Array.isArray(j.data) && j.data.length > 0 ? j.data[0] : j));
                          var rx = formatRateVal(item.rxRate || item.rx || item.rxSpeed || item.download || item.downloadSpeed || item.rx_rate || item.rx_bps || item['rx-bits-per-second'] || '');
                          var tx = formatRateVal(item.txRate || item.tx || item.txSpeed || item.upload || item.uploadSpeed || item.tx_rate || item.tx_bps || item['tx-bits-per-second'] || '');
                          var rxTot = clean(String(item.rxTotal || item.downloadTotal || item.rx_total || ''));
                          var txTot = clean(String(item.txTotal || item.uploadTotal || item.tx_total || ''));
                          var avgPing = clean(String(item.avgRtt || item['avg-rtt'] || item.avg || item.rtt || item.latency || item.time || item.ping || ''));
                          var loss = clean(String(item.packetLoss || item['packet-loss'] || item.loss || ''));
                          var pingStr = clean(String(item.pingDetails || item.pingSummary || ''));
                          if (!pingStr && (avgPing || loss)) {
                            pingStr = [avgPing ? (avgPing.includes('ms') ? avgPing : avgPing + ' ms') : '', loss ? ('Loss ' + loss) : ''].filter(Boolean).join(' • ');
                          }
                          if (!pingStr && item.message && /ms|ping|rtt|timeout|loss|alive|reply/i.test(String(item.message))) {
                            pingStr = clean(String(item.message));
                          }
                          return { rxRate: rx, txRate: tx, rxTotal: rxTot, txTotal: txTot, pingDetails: pingStr };
                        } catch (_) {}
                      }
                      var pDoc = new DOMParser().parseFromString(trimmed, 'text/html');
                      var txt = clean(pDoc.body ? (pDoc.body.innerText || pDoc.body.textContent) : trimmed);
                      var pingOut = '';
                      var rttM = txt.match(/(?:avg(?:\s*rtt)?|time|rtt|latency)\s*[:=]?\s*(\d+(?:\.\d+)?\s*ms)/i)
                        || txt.match(/(\d+(?:\.\d+)?\s*\/\s*\d+(?:\.\d+)?\s*\/\s*\d+(?:\.\d+)?\s*ms)/i);
                      var lossM = txt.match(/(\d+(?:\.\d+)?%\s*(?:packet\s*)?loss)/i);
                      if (rttM || lossM) {
                        pingOut = [rttM ? rttM[1] : '', lossM ? lossM[1] : ''].filter(Boolean).join(' • ');
                      } else if (/ping|timeout|unreachable|reply|alive/i.test(txt)) {
                        pingOut = txt.slice(0, 120);
                      }
                      var rxM = txt.match(/(?:rx|download|down)\s*[:=]?\s*([\d.]+\s*(?:Gbps|Mbps|Kbps|bps|MB\/s|KB\/s))/i);
                      var txM = txt.match(/(?:tx|upload|up)\s*[:=]?\s*([\d.]+\s*(?:Gbps|Mbps|Kbps|bps|MB\/s|KB\/s))/i);
                      return {
                        rxRate: rxM ? clean(rxM[1]) : '',
                        txRate: txM ? clean(txM[1]) : '',
                        rxTotal: '',
                        txTotal: '',
                        pingDetails: pingOut.slice(0, 120)
                      };
                    } catch (_) {
                      return null;
                    }
                  };

                  // 3.5 Probe safe read-only Ping & Live Traffic row actions for connected entries
                  var probeKeys = Object.keys(monitoringMap).filter(function(mk) {
                    var m = monitoringMap[mk];
                    return m && m.isConnected && ((m._pingUrl && !m.pingDetails) || (m._trafficUrl && (!m.rxRate || !m.txRate)));
                  }).slice(0, 100);
                  for (var pi = 0; pi < probeKeys.length; pi += 5) {
                    var batch = probeKeys.slice(pi, pi + 5);
                    await Promise.all(batch.map(async function(mk) {
                      var m = monitoringMap[mk];
                      if (!m) return;
                      if (m._pingUrl && !m.pingDetails) {
                        var pRes = await parseTelemetryResponse(m._pingUrl);
                        if (pRes && pRes.pingDetails) {
                          m.pingDetails = pRes.pingDetails.slice(0, 120);
                          extraDiscovered = true;
                        }
                      }
                      if (m._trafficUrl && (!m.rxRate || !m.txRate)) {
                        var tRes = await parseTelemetryResponse(m._trafficUrl);
                        if (tRes) {
                          if (!m.rxRate && tRes.rxRate) { m.rxRate = tRes.rxRate.slice(0, 32); extraDiscovered = true; }
                          if (!m.txRate && tRes.txRate) { m.txRate = tRes.txRate.slice(0, 32); extraDiscovered = true; }
                          if (!m.rxTotal && tRes.rxTotal) { m.rxTotal = tRes.rxTotal.slice(0, 32); extraDiscovered = true; }
                          if (!m.txTotal && tRes.txTotal) { m.txTotal = tRes.txTotal.slice(0, 32); extraDiscovered = true; }
                        }
                      }
                    }));
                    if (extraDiscovered && (pi % 10 === 0)) {
                      emitSnapshot(false);
                    }
                  }

                  emitSnapshot(true);
                };

                var hasTelemetryProbes = false;
                for (var mkCheck in monitoringMap) {
                  if (Object.prototype.hasOwnProperty.call(monitoringMap, mkCheck)) {
                    var mc = monitoringMap[mkCheck];
                    if (mc && mc.isConnected && ((mc._pingUrl && !mc.pingDetails) || (mc._trafficUrl && (!mc.rxRate || !mc.txRate)))) {
                      hasTelemetryProbes = true;
                      break;
                    }
                  }
                }

                var needsAsync = currentPagination.length > 0 ||
                  clientListCandidateUrls.length > 0 ||
                  activeMonitorCandidateUrls.length > 0 ||
                  walletCandidateUrls.length > 0 ||
                  detailQueue.length > 0 ||
                  hasTelemetryProbes ||
                  $refetchFlag;

                if (needsAsync) {
                  runAsync();
                } else {
                  emitSnapshot(true);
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
        val monitoring = obj.optJSONArray("activeMonitoringEntries")?.let { parseActiveMonitoringArray(it) }.orEmpty()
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
            isAuthoritativeClientList = obj.optBoolean("isAuthoritativeClientList", false),
            hasActiveMonitoringSnapshot = obj.optBoolean("hasActiveMonitoringSnapshot", false) || monitoring.isNotEmpty(),
            activeMonitoringEntries = monitoring,
            clientListUrl = obj.optString("clientListUrl").trim(),
            activeMonitoringUrl = obj.optString("activeMonitoringUrl").trim(),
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
            val rawDaysText = obj.optString("remainingDaysText").trim().take(40)
            val rawDaysCount = if (obj.has("remainingDaysCount") && !obj.isNull("remainingDaysCount")) {
                obj.optInt("remainingDaysCount")
            } else {
                null
            }
            val rawStatusStr = obj.optString("rawPanelStatus").trim()
            val parsedStatus = ConnectionStatus.fromRaw(obj.optString("connectionStatus"))
            val resolvedStatus = if (parsedStatus == ConnectionStatus.UNKNOWN || rawDaysText.isNotBlank()) {
                val (classifiedStatus, _) = SubscriberStatusClassifier.classifySubscriberAccountStatus(
                    rawStatus = rawStatusStr.ifBlank { obj.optString("connectionStatus") },
                    dueAmount = dueAmount,
                    rDaysRaw = rawDaysText.ifBlank { billingCycle }
                )
                if (parsedStatus != ConnectionStatus.UNKNOWN && classifiedStatus == ConnectionStatus.UNKNOWN) parsedStatus else classifiedStatus
            } else {
                parsedStatus
            }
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
                connectionStatus = resolvedStatus,
                pppoePassword = cleanPass,
                billingCycle = billingCycle,
                rawPanelStatus = rawStatusStr.take(40),
                remainingDaysText = rawDaysText,
                remainingDaysCount = rawDaysCount,
                zoneArea = obj.optString("zoneArea").trim().take(60),
                subZoneBox = obj.optString("subZoneBox").trim().take(60),
                connectionType = obj.optString("connectionType").trim().take(30),
                ipAddress = obj.optString("ipAddress").trim().take(64),
                macAddress = obj.optString("macAddress").trim().take(32),
                connectionDate = obj.optString("connectionDate").trim().take(48),
                address = obj.optString("address").trim().take(180)
            )
        }
        return list.distinctBy { normalizeSubscriberKey(it.subscriberId) }
    }

    private fun parseActiveMonitoringArray(array: JSONArray): List<ActiveMonitoringEntry> {
        val list = mutableListOf<ActiveMonitoringEntry>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val subscriberId = extractCleanIdIpToken(obj.optString("subscriberId"))
            val key = normalizeSubscriberKey(subscriberId)
            if (subscriberId.length < 2 || key.length < 2 || isJunkSubscriberIdentifier(subscriberId)) continue
            val monStatus = obj.optString("monitoringStatus").trim().take(32)
            val resolvedConnected =
                com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(monStatus) ==
                    com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE
            list += ActiveMonitoringEntry(
                subscriberId = subscriberId.take(40),
                customerName = obj.optString("customerName").trim().take(80),
                packageName = obj.optString("packageName").trim().take(60),
                liveIp = obj.optString("liveIp").trim().take(64),
                uptime = obj.optString("uptime").trim().take(40),
                callerIdMac = obj.optString("callerIdMac").trim().take(40),
                rxRate = obj.optString("rxRate").trim().take(32),
                txRate = obj.optString("txRate").trim().take(32),
                rxTotal = obj.optString("rxTotal").trim().take(32),
                txTotal = obj.optString("txTotal").trim().take(32),
                nasInterface = obj.optString("nasInterface").trim().take(60),
                isConnected = resolvedConnected,
                monitoringStatus = monStatus,
                pingDetails = obj.optString("pingDetails").trim().take(120)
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
