package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayInputStream
import java.io.File

/**
 * WebView settings of the small application page (design draft §8.1, §8.3): The interface directory is mapped to `https://app.mika.local/`，
 * The component library (assets `miniapp-lib/`) that comes with the APK is mapped to `https://lib.mika.local/`; other addresses only have list sounds.Clear
 * Only `uses: net` and https are allowed, otherwise 403 will be returned. Interception can only see ordinary requests, WebSocket cannot see: every file returned by the small application address has
 * [contentSecurityPolicy], when net is not declared, the page can only connect itself and the component library. WebRTC is not under the control of CSP, nor is it something that net should let go of:
 * Regardless of whether the statement declares net, its constructor is removed at the beginning of the document, and the iframe added by the page itself is also removed as soon as it is inserted into the document; the same is true for pre-connections that are not managed by CSP
 * (`<link rel=preconnect|dns-prefetch>`) Remove it before entering the document ([GUARD]）。
 * File addresses and new windows are not allowed; the jump away from app.mika.local is blocked and the real interface is handed over to the system browser ([handOffExternal]）。
 *
 * [install] Only set up WebView without loading; load [entryUrl]. When trying to run (`bridge == null`), put a fake `window.mika before the page script`：
 * The query is given to an empty table, and the write is successful but does not touch any library. The schema is the tables and actions in the list; the page adjusts the actions that are not in the list and records them.
 * `window.__mikaProbeErrors`. Real interface for [Look]: Before the page script, put the theme variables on :root and put `window.mikaStrings`。
 */
object MiniAppWebSetup {
    const val APP_HOST = "app.mika.local"
    const val LIB_HOST = "lib.mika.local"

    /** The address of the entrance to the mini application interface.*/
    fun entryUrl(manifest: MiniAppManifest): String = "https://$APP_HOST/" + manifest.ui.trimStart('/')

    /** The real interface gives the page a look and feel with fixed text: [vars] are `--mika-*` variable names to CSS values, and [strings] are those keys from the component library FALLBACK.*/
    data class Look(val vars: Map<String, String>, val strings: Map<String, String>)

    /** [appId] is only used for logging: the bridge recognizes the small application by itself. [look] Only gives the real interface (the theme and text are not included in the trial run).*/
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun install(
        web: WebView,
        appId: String,
        uiDir: File,
        manifest: MiniAppManifest,
        bridge: MiniAppBridge?,
        probeMode: Boolean,
        look: Look? = null,
        /** The rendering process of the page is gone (crash or recovered by the system): This WebView can no longer be used, and the caller must tear it down and replace it with a new one.*/
        onRenderGone: () -> Unit = {},
    ) {
        val context = web.context.applicationContext
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        val appLoader = WebViewAssetLoader.Builder().setDomain(APP_HOST)
            .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(context, uiDir))
            .build()
        val assets = WebViewAssetLoader.AssetsPathHandler(context)
        val libLoader = WebViewAssetLoader.Builder().setDomain(LIB_HOST)
            .addPathHandler("/", WebViewAssetLoader.PathHandler { path ->
                if (path.split('/').any { it == ".." }) null else assets.handle("$LIB_ASSETS/$path")
            })
            .build()
        val net = "net" in manifest.uses
        val csp = contentSecurityPolicy(net)
        val scripts = documentStartScripts(manifest, fakeBridge = bridge == null, look = look)
        if (bridge != null) web.addJavascriptInterface(bridge, BRIDGE_NAME)
        val documentStart = scripts.isNotEmpty() && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (documentStart) scripts.forEach { WebViewCompat.addDocumentStartJavaScript(web, it, setOf("https://$APP_HOST")) }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                return when (url.host) {
                    // When the file cannot be found at its two addresses, it returns 404, preventing WebView from actually fetching it online.
                    APP_HOST -> if (url.scheme == "https") withCsp(appLoader.shouldInterceptRequest(url) ?: notFound(), csp) else forbidden()
                    LIB_HOST -> if (url.scheme == "https") libLoader.shouldInterceptRequest(url) ?: notFound() else forbidden()
                    else -> if (net && url.scheme == "https") null else forbidden()
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (navigationAllowed(request.url)) return false
                // The trial run cannot be blocked; the external links clicked by the user in the real interface are handed over to the system browser. The script jumps by itself (without user gestures) and does not deliver:
                // Otherwise, the page can encode data into the address and open the browser without the user.
                if (!probeMode && request.hasGesture()) handOffExternal(view, request.url)
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // If not processed, the entire App will exit.
                MikaLog.w(TAG, "render process of $appId gone (crashed=${detail.didCrash()})")
                onRenderGone()
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                // The old WebView does not have a document start script: it is added as soon as the page starts (maybe later than the script at the front of the page)
                if (!documentStart && url != null && Uri.parse(url).host == APP_HOST) {
                    scripts.forEach { view.evaluateJavascript(it, null) }
                }
            }
        }
    }

    /** Only jump to the small application's own address.*/
    private fun navigationAllowed(url: Uri): Boolean = url.scheme == "https" && url.host == APP_HOST

    /**
   * External links are clicked in the real interface (not trial run): only http and https are handed over to the system browser (the user can see where they go), other protocols (intent:、
   * javascript:, custom scheme) can only be blocked. Test runs will never be tuned to this.。
     */
    private fun handOffExternal(web: WebView, url: Uri) {
        if (url.scheme != "https" && url.scheme != "http") return
        val view = Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            web.context.startActivity(view)
        } catch (_: ActivityNotFoundException) {
            MikaLog.w(TAG, "no browser for an external link")
        }
    }

    /**
   * CSP for mini-app pages. No declaration of net: scripts, styles, pictures, connections (including WebSocket) can only be yourself and components library；
   * Declare net: pictures, media, fonts, connections and then release https (in CSP3, https: is also allowed, wss:, ws:, http: are still not allowed)）。
   * Write self as `https://app.mika.local` instead of 'self': the source of the iframe of about:blank and srcdoc follows the parent page, and does not depend on the inheritance. inherit.
   * The framework only allows app.mika.local's own page (the document start script there will still run）。
   * Pages and components have inline scripts and styles, so leave 'unsafe-inline'; eval, plug-ins, workers, and form submissions are not allowed.。
     */
    internal fun contentSecurityPolicy(net: Boolean): String {
        val own = "https://$APP_HOST https://$LIB_HOST"
        val remote = if (net) " https:" else ""
        return listOf(
            "default-src $own",
            "script-src $own 'unsafe-inline'",
            "style-src $own 'unsafe-inline'",
            "img-src $own data: blob:$remote",
            "media-src $own data: blob:$remote",
            "font-src $own data:$remote",
            "connect-src $own$remote",
            "worker-src 'none'",
            "frame-src https://$APP_HOST",
            "child-src https://$APP_HOST",
            "object-src 'none'",
            "base-uri 'none'",
            "form-action 'none'",
        ).joinToString("; ")
    }

    private fun withCsp(r: WebResourceResponse, csp: String) = r.apply {
        responseHeaders = responseHeaders.orEmpty() + (CSP_HEADER to csp) + (DNS_PREFETCH_HEADER to "off")
    }

    /** Things to run before the page script: remove WebRTC and pre-connection; put the theme and text in the real interface, and test run the holiday `window.mika`.*/
    private fun documentStartScripts(manifest: MiniAppManifest, fakeBridge: Boolean, look: Look?): List<String> =
        listOfNotNull(GUARD, look?.let(::lookScript), fakeMika(manifest).takeIf { fakeBridge })

    /**
   * Put the theme variables on the inline style of :root (the variable with the same name on :root in the page style sheet cannot cover it; the page must be changed to be written on the body），
   * `window.mikaStrings` frozen. documentElement may not exist when the document starts: if it does put。
     */
    internal fun lookScript(look: Look): String {
        val vars = JsonObject(look.vars.mapValues { JsonPrimitive(it.value) })
        val strings = JsonObject(look.strings.mapValues { JsonPrimitive(it.value) })
        return """
            (function () {
              var VARS = $vars;
              try { Object.defineProperty(window, 'mikaStrings', { value: Object.freeze($strings), writable: false, configurable: false }); } catch (e) {}
              function apply() {
                var el = document.documentElement;
                if (!el) return false;
                Object.keys(VARS).forEach(function (k) { el.style.setProperty(k, VARS[k]); });
                return true;
              }
              if (!apply()) {
                var mo = new MutationObserver(function () { if (apply()) mo.disconnect(); });
                mo.observe(document, { childList: true });
              }
            })();
        """.trimIndent()
    }

    /** Fake `window.mika`: The same set of interfaces as the bridge of the component library, all returns Promise, and does not touch any library.*/
    internal fun fakeMika(manifest: MiniAppManifest): String {
        val schema = MiniAppBridge.schema(manifest)
        val kinds = buildJsonObject { manifest.actions.forEach { (name, a) -> put(name, JsonPrimitive(a.kind.name)) } }
        return """
            (function () {
              if (window.mika) return;
              var SCHEMA = $schema;
              var KINDS = $kinds;
              var errors = window.__mikaProbeErrors = [];
              function fail(code, detail) {
                errors.push(code + ': ' + detail);
                var e = new Error(code + ': ' + detail);
                e.code = code; e.detail = detail;
                return Promise.reject(e);
              }
              function done(v) { return Promise.resolve(v === undefined ? null : v); }
              window.mika = {
                run: function (action, params) {
                  var kind = KINDS[action];
                  if (!kind) return fail('no_action', String(action));
                  if (kind === 'query' || kind === 'aggregate') return done({ columns: [], rows: [], total: 0 });
                  if (kind === 'insert' || kind === 'update' || kind === 'delete') return done({ batch: 0, op: kind, rows: [] });
                  return done(null);
                },
                query: function () { return done([]); },
                schema: function () { return done(JSON.parse(JSON.stringify(SCHEMA))); },
                undo: function () { return done({ batch: 0, op: 'undo', rows: [] }); },
                onChange: function () { return function () {}; },
                ui: {
                  toast: function () { return done(null); },
                  share: function () { return done(null); },
                  openFile: function () { return done(null); },
                  pickFile: function () { return done(null); }
                }
              };
            })();
        """.trimIndent()
    }

    private fun forbidden() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private const val CSP_HEADER = "Content-Security-Policy"
    private const val DNS_PREFETCH_HEADER = "X-DNS-Prefetch-Control"

    /**
   * There are two lines of defense installed at the beginning of the document, and there are exits that CSP cannot control (whether it is declared net or not)）：
   * -WebRTC: sending a request to any STUN/TURN server can also bring out the data; it will not be given even if net is declared. After removing it, the page cannot be changed again if it is assigned a value.。
   * The document start script in the about:blank and srcdoc iframes added by the page itself does not run. The window there must be retrieved before the page code gets it again.：
     * Before calling the methods of inserting and moving (appendChild, append, replaceWith, moveBefore, insertNode...), write down the node inserted as a parameter.
   * iframes/frames (including document fragments and noted shadow roots) will be removed one by one after the native call returns (the same batch of element objects will be moved there)）；
   * Range.surroundContents moves the existing content in the range, and finds it in newParent after returning; execCommand (formatBlock, indent……
   * Existing iframes will also be moved) and searched in the entire document after completion; writing methods such as innerHTML and document.write will be found in the subtree after completion.；
   * The values ​​of contentWindow and contentDocument are also removed first. The page code may also run in the native call and before returning, blocking respectively.：
   * The script inserted with the frame is first replaced with placeholder comments, and the frame is removed and then replaced before running; the life cycle callback of the custom element is included when defining layer，
     * First remove the top-level document and the frames in the document (if it cannot be included, define will not be allowed); input, focus, blur, focusin, focusout are the possibilities.
   * Events dispatched synchronously do the same thing first in the capture phase of the window, as does load. After the framework changes the document (srcdoc, jump), get another one on load times：
   * The capture phase monitor on the document is first hung up at the beginning of the document, and each frame also hangs one (the frame in the shadow root cannot load the document）。
   * Finally, MutationObserver comes to the rescue. These are also installed in the removed window, and the original method borrowed from iframe cannot be bypassed.Go。
   * Only the native methods (localName, querySelectorAl) selected at the beginning of the document are used to find the framework, mount the listener, and callback the MutationObserver.l、
   * addEventListener, value of MutationRecord, Array.prototype.slice), use a prototype-less object to write the descriptor: change tagNam on the pagee、
   * querySelectorAll, array method, addEventListener, Function.prototype.call/apply, Object.defineProperty，
   * Or add get/set to Object.prototype, it will not affect (the windows obtained by `window[n]` and `frames[n]` have also been removed）。
   * Unpreventable: The srcdoc document's own script is run before load, and the new window has not been removed at this time (whether the document start script of WebView enters srcdoc
   * The frame has not been confirmed on the real machine); from before load to load, the parent page may also get the new window; the iframe at the `javascript:` address has not been verified；
   * document.write scripts written with the framework are run when they are written; before WebView 127, there were also synchronous change events (DOMNodeInserted, etc.）；
   * The prototype of the constructor is a custom element of Proxy. The callback read by define may not be the same as the one wrapped.。
   * If the page defines the subscript setter on Array.prototype, it will only make relList.add add less (more conservative) and not add more.。
   * - Pre-connection: `<link rel=preconnect|dns-prefetch|prerender>` is not under the control of CSP, WebView will still resolve domain names and establish TLS connections (checked on real machine)），
     * The data is compiled into the domain name and taken out. Remove these words before a link is entered into the document and before the rel is changed: the insertion method first goes through the node to be inserted.
   * (including template content, noted shadow root, and iframe's srcdoc), where the HTML string is written, it is first parsed in the lazy template, removed, and then handed over.，
   * The ways to change attributes such as setAttribute, rel, relList, Attr, and attributes are also filtered first. Hard-coded links in page HTML by MutationObserver
   * Remove before the next script on the page: the hard-coded connection will still occur, but its address is fixed and cannot bring out the number. According to。
   * The native methods used are selected at the beginning of the document. Page changes to the built-in prototypes (Array, RegExp, WeakMap methods, etc.) will not affect the filtered version.。
   * Try your best: Only the writing method (asynchronous) that MutationObserver can handle can still be obtained in the same script before the cover; it is hard-coded in the page HTML、
   * This links and iframes in closed's declarative shadow root are not in these paths。
     */
    private val GUARD = """
        (function () {
          var KEYS = ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCDataChannel', 'RTCSessionDescription', 'RTCIceCandidate',
                      'RTCRtpSender', 'RTCRtpReceiver', 'RTCRtpTransceiver', 'RTCDtlsTransport', 'RTCIceTransport', 'RTCSctpTransport'];
          var HINT = /(^|\s)(preconnect|dns-prefetch|prerender)(?![^\s])/i;
          var LINK_TAG = /<link/i, SRCDOC = /srcdoc/i;
          var R = Reflect.apply;
          var exec = RegExp.prototype.exec;
          var toLower = String.prototype.toLowerCase;
          var wmHas = WeakMap.prototype.has, wmGet = WeakMap.prototype.get, wmSet = WeakMap.prototype.set;
          var wsHas = WeakSet.prototype.has, wsAdd = WeakSet.prototype.add;
          var gopd = Object.getOwnPropertyDescriptor, defProp = Object.defineProperty;
          var hasOwn = Object.prototype.hasOwnProperty, slice = Array.prototype.slice;
          function d(o, k) { return gopd(o, k); }
          var nodeTypeGet = d(Node.prototype, 'nodeType').get;
          var localNameGet = d(Element.prototype, 'localName').get;
          var parentGet = d(Node.prototype, 'parentNode').get, ownerDocGet = d(Node.prototype, 'ownerDocument').get;
          var rawReplace = Node.prototype.replaceChild, createComment = Document.prototype.createComment;
          var addEL = EventTarget.prototype.addEventListener, targetGet = d(Event.prototype, 'target').get;
          var MO = MutationObserver, observe = MutationObserver.prototype.observe;
          var mrType = d(MutationRecord.prototype, 'type').get, mrTarget = d(MutationRecord.prototype, 'target').get;
          var mrAdded = d(MutationRecord.prototype, 'addedNodes').get;
          // The original contentWindow value (can also be used for cross-realm iframes); the following hook wraps the one seen on the page
          var cwGets = [d(HTMLIFrameElement.prototype, 'contentWindow').get];
          if (window.HTMLFrameElement) cwGets[1] = d(HTMLFrameElement.prototype, 'contentWindow').get;
          var getAttr = Element.prototype.getAttribute, setAttr = Element.prototype.setAttribute;
          var qsa = { 1: Element.prototype.querySelectorAll, 9: Document.prototype.querySelectorAll, 11: DocumentFragment.prototype.querySelectorAll };
          var nlLen = d(NodeList.prototype, 'length').get, nlItem = NodeList.prototype.item;
          var ownerGet = d(Attr.prototype, 'ownerElement').get, attrNameGet = d(Attr.prototype, 'name').get;
          var attrValue = d(Attr.prototype, 'value');
          var createEl = Document.prototype.createElement;
          var tplContent = d(HTMLTemplateElement.prototype, 'content').get;
          var inner = d(Element.prototype, 'innerHTML');
          var top = document;
          var lists = new WeakMap();   // relList of links → links
          var maps = new WeakMap();    // attributes of element → element
          var shadows = new WeakMap(); // Host → shadow root (including closed)
          var shadowCount = 0;
          var watched = new WeakSet();
          var sweptFns = new WeakSet(); // Wrapped custom element callback
          var SKIP = {};
          var CE_CALLBACKS = ['connectedCallback', 'disconnectedCallback', 'adoptedCallback', 'attributeChangedCallback',
                              'connectedMoveCallback', 'formAssociatedCallback', 'formResetCallback', 'formDisabledCallback',
                              'formStateRestoreCallback'];
          // Events that may be dispatched synchronously in native DOM calls allow the page code to run before the insertion method returns.
          var SYNC_EVENTS = ['input', 'focus', 'blur', 'focusin', 'focusout'];

          function loop(a, f) { for (var i = 0; i < a.length; i++) f(a[i]); }
          function hit(re, s) { return R(exec, re, [s]) !== null; }
          function type(n) { try { return R(nodeTypeGet, n, []); } catch (e) { return 0; } }
          function named(n, name) { return type(n) === 1 && R(localNameGet, n, []) === name; }
          function lower(v) { return R(toLower, '' + v, []); }
          function each(list, f) { var n = R(nlLen, list, []); for (var i = 0; i < n; i++) f(R(nlItem, list, [i])); }
          function cleanRel(v) { v = '' + v; return hit(HINT, v) ? '' : v; }
          function fixLink(el) { var v = R(getAttr, el, ['rel']); if (v !== null && hit(HINT, v)) R(setAttr, el, ['rel', '']); }
          function fixFrame(f) {
            var v = R(getAttr, f, ['srcdoc']);
            if (v === null) return;
            var c = cleanHtml(v);
            if (c !== v) R(setAttr, f, ['srcdoc', c]);
          }
          function strip(node) {
            var t = type(node);
            if (t !== 1 && t !== 9 && t !== 11) return;
            try {
              if (t === 1) {
                var own = R(localNameGet, node, []);
                if (own === 'link') fixLink(node);
                else if (own === 'iframe') fixFrame(node);
                else if (own === 'template') strip(R(tplContent, node, []));
              }
              var q = qsa[t];
              each(R(q, node, ['link']), fixLink);
              each(R(q, node, ['iframe[srcdoc]']), fixFrame);
              each(R(q, node, ['template']), function (el) { strip(R(tplContent, el, [])); });
              if (shadowCount) {
                if (t === 1 && R(wmHas, shadows, [node])) strip(R(wmGet, shadows, [node]));
                each(R(q, node, ['*']), function (el) { if (R(wmHas, shadows, [el])) strip(R(wmGet, shadows, [el])); });
              }
            } catch (e) {}
          }
          function cleanHtml(v) {
            var s = '' + v;
            // Neither tag names nor attribute names can be written as character entities: without literal <link and srcdoc, pre-connections will not be parsed.
            if (!hit(LINK_TAG, s) && !hit(SRCDOC, s)) return s;
            var t = R(createEl, top, ['template']);
            R(inner.set, t, [s]);
            strip(R(tplContent, t, []));
            return R(inner.get, t, []);
          }
          // Change attributes: rel removes pre-connection, iframe's srcdoc is filtered first
          function attrValueFor(el, name, value) {
            var n = lower(name);
            if (n === 'rel' && named(el, 'link')) return cleanRel(value);
            if (n === 'srcdoc' && named(el, 'iframe')) return cleanHtml(value);
            return value;
          }
          function fixAttrNode(el, attr) {
            try {
              if (type(attr) !== 2 || !el) return;
              var v = R(attrValue.get, attr, []);
              var c = attrValueFor(el, R(attrNameGet, attr, []), v);
              if (c !== v) R(attrValue.set, attr, [c]);
            } catch (e) {}
          }

          function guard(w) {
            try { if (R(hasOwn, w, ['__mikaNoRtc'])) return; } catch (e) { return; }
            try { defProp(w, '__mikaNoRtc', { __proto__: null, value: true }); } catch (e) {}
            for (var i = 0; i < KEYS.length; i++) {
              try { defProp(w, KEYS[i], { __proto__: null, value: undefined, writable: false, configurable: false }); } catch (e) {}
            }
            hook(w);
          }
          function rawWindow(f) {
            for (var i = 0; i < cwGets.length; i++) {
              try { return R(cwGets[i], f, []); } catch (e) {}
            }
            return null;
          }
          function guardFrame(f) { try { var w = rawWindow(f); if (w) guard(w); } catch (e) {} }
          /** The frame has changed the document (srcdoc, jump) and it is a new window: take it again after loading (the frame in the shadow root, the load event cannot reach the document).*/
          function watchFrame(f) {
            if (R(wsHas, watched, [f])) return;
            R(wsAdd, watched, [f]);
            try { R(addEL, f, ['load', function () { guardFrame(f); }]); } catch (e) {}
          }
          /** [node] itself, the iframe/frame in the subtree, and the noted shadow root are recorded in [L] (a table without a prototype, and the page cannot be changed to write it).*/
          function collect(node, L) {
            var t = type(node);
            if (t !== 1 && t !== 9 && t !== 11) return L;
            try {
              var q = qsa[t];
              if (t === 1) {
                var own = R(localNameGet, node, []);
                if (own === 'iframe' || own === 'frame') L[L.n++] = node;
                if (shadowCount && R(wmHas, shadows, [node])) collect(R(wmGet, shadows, [node]), L);
              }
              each(R(q, node, ['iframe,frame']), function (f) { L[L.n++] = f; });
              if (shadowCount) each(R(q, node, ['*']), function (el) { if (R(wmHas, shadows, [el])) collect(R(wmGet, shadows, [el]), L); });
            } catch (e) {}
            return L;
          }
          function list() { return { __proto__: null, n: 0 }; }
          function guardAll(L) { for (var i = 0; i < L.n; i++) { guardFrame(L[i]); watchFrame(L[i]); } }
          function frames(node) { guardAll(collect(node, list())); }
          /**
   * The page code may start running in native calls (custom element callbacks, synchronously dispatched events), and the frame that has just been inserted or moved has not yet had its turn to be inserted. Take：
   * First get the top-level document and the framework in the document where [node] is located。
           */
          function sweep(node) {
            frames(top);
            try { var doc = type(node) === 9 ? node : R(ownerDocGet, node, []); if (doc && doc !== top) frames(doc); } catch (e) {}
          }
          /**
   * Scripts(including SVG) inserted with the frame will run in the native insertion, before the frame is removed: first replace it with placeholder comments, and then change it back after the frame is removed，
   * Only runs at this time. [from]..[to) is the parameter that is actually inserted; replace the parameter when the parameter itself is a script, and [added] replaces the return value back to the original script.this。
           */
          function holdScripts(a, from, to) {
            var H = list();
            for (var i = from; i < to && i < a.length; i++) {
              var n = a[i], t = type(n);
              if (t === 1 && R(localNameGet, n, []) === 'script') {
                var c0 = R(createComment, R(ownerDocGet, n, []) || top, ['']);
                a[i] = c0; H[H.n++] = n; H[H.n++] = c0;
                continue;
              }
              if (t !== 1 && t !== 11) continue;
              each(R(qsa[t], n, ['script']), function (s) {
                var p = R(parentGet, s, []);
                if (!p) return;
                var c = R(createComment, R(ownerDocGet, s, []) || top, ['']);
                R(rawReplace, p, [c, s]); H[H.n++] = s; H[H.n++] = c;
              });
            }
            return H;
          }
          function releaseScripts(H) {
            for (var i = 0; i < H.n; i += 2) {
              try { var p = R(parentGet, H[i + 1], []); if (p) R(rawReplace, p, [H[i], H[i + 1]]); } catch (e) {}
            }
          }
          /** The life cycle callback of the custom element [sweep] first and then run; if it is not packaged (non-configurable own attributes), define will not be allowed.*/
          function sweepFirst(f) {
            var g = function () { sweep(this); return R(f, this, R(slice, arguments, [])); };
            R(wsAdd, sweptFns, [g]);
            return g;
          }
          function wrapCallbacks(self, a) {
            var C = a[1];
            if (typeof C !== 'function') return;
            var proto = C.prototype;
            if (!proto || (typeof proto !== 'object' && typeof proto !== 'function')) return;
            for (var i = 0; i < CE_CALLBACKS.length; i++) {
              var k = CE_CALLBACKS[i], f = proto[k];
              if (typeof f !== 'function' || R(wsHas, sweptFns, [f])) continue;
              var g = sweepFirst(f);
              try { defProp(proto, k, { __proto__: null, value: g, writable: true, configurable: true, enumerable: false }); } catch (e) {}
              if (proto[k] !== g) return SKIP;
            }
          }
          /** Wrap a method: [pre] first pass the parameters (can be changed; return SKIP without adjusting the original method and return false), [post] and then read after adjusting (the fourth parameter is the return value of [pre], replace the return value when it returns non-undefined).*/
          function wrap(proto, name, pre, post) {
            var orig = proto && proto[name];
            if (typeof orig !== 'function') return;
            try {
              defProp(proto, name, { __proto__: null, configurable: false, writable: false, value: function () {
                var a = R(slice, arguments, []);
                var p = pre ? pre(this, a) : undefined;
                if (p === SKIP) return false;
                var r = R(orig, this, a);
                if (post) { var o = post(this, a, r, p); if (o !== undefined) r = o; }
                return r;
              } });
            } catch (e) {}
          }
          /** Include the setter of an attribute ([pre] returns the value to be actually written), and [post] will read after writing.*/
          function wrapSet(proto, name, pre, post) {
            var p = proto && d(proto, name);
            if (!p || !p.set) return;
            try {
              defProp(proto, name, { __proto__: null, configurable: false, enumerable: p.enumerable, get: p.get, set: function (v) {
                var parent = null;
                if (post) { try { parent = R(parentGet, this, []); } catch (e) {} }
                R(p.set, this, [pre ? pre(this, v) : v]);
                if (post) post(this, parent);
              } });
            } catch (e) {}
          }
          /**
   * Before inserting: filter [from]..[to) these nodes to be inserted, and note the frames among them (the document fragment will be empty after inserting it, and you will not be able to find it if you look for it after inserting it.）；
   * If you have a framework, first download the script that is inserted together. The reference node and the replaced old node are not counted。
           */
          function ins(from, to) {
            return function (self, a) {
              var L = list();
              for (var i = from; i < to && i < a.length; i++) { strip(a[i]); collect(a[i], L); }
              return { __proto__: null, L: L, H: L.n ? holdScripts(a, from, to) : null };
            };
          }
          var ALL = 1e9;
          /** After inserting: remove the noted frames one by one, and then put back the script below; when the parameter itself is a script, replace the return value with it.*/
          function added(self, a, r, p) {
            if (!p) return;
            guardAll(p.L);
            if (!p.H) return;
            releaseScripts(p.H);
            for (var i = 0; i < p.H.n; i += 2) if (r === p.H[i + 1]) return p.H[i];
          }
          function around(self) { frames(self); try { frames(R(parentGet, self, [])); } catch (e) {} }
          function htmlAt(i) { return function (self, a) { if (a.length > i) a[i] = cleanHtml(a[i]); }; }
          function htmlAll(self, a) { for (var i = 0; i < a.length; i++) a[i] = cleanHtml(a[i]); }
          function hook(w) {
            try {
              var E = w.Element.prototype;
              // The parameter is the node being inserted or moved: write down the frame before inserting, and remove it after inserting (the same batch of element objects will be a new window after being moved)
              loop(['appendChild', 'insertBefore', 'replaceChild'], function (n) { wrap(w.Node.prototype, n, ins(0, 1), added); });
              loop(['append', 'prepend', 'after', 'before', 'replaceWith', 'replaceChildren'], function (n) { wrap(E, n, ins(0, ALL), added); });
              wrap(E, 'moveBefore', ins(0, 1), added);
              wrap(E, 'insertAdjacentElement', ins(1, 2), added);
              loop(['append', 'prepend', 'replaceChildren'], function (n) {
                wrap(w.Document.prototype, n, ins(0, ALL), added);
                wrap(w.DocumentFragment.prototype, n, ins(0, ALL), added);
              });
              wrap(w.Document.prototype, 'moveBefore', ins(0, 1), added);
              wrap(w.DocumentFragment.prototype, 'moveBefore', ins(0, 1), added);
              wrap(w.Range.prototype, 'insertNode', ins(0, 1), added);
              // surroundContents moves the existing content in the range into newParent (not a parameter): search it in newParent after inserting it.
              wrap(w.Range.prototype, 'surroundContents', ins(0, 1), function (self, a, r, p) { added(self, a, r, p); frames(a[0]); });
              // Write HTML string: search in the subtree after writing
              wrap(E, 'insertAdjacentHTML', htmlAt(1), around);
              wrap(E, 'setHTMLUnsafe', htmlAt(0), around);
              if (w.ShadowRoot) wrap(w.ShadowRoot.prototype, 'setHTMLUnsafe', htmlAt(0), function (self) { frames(self); });
              loop(['write', 'writeln'], function (n) { wrap(w.Document.prototype, n, htmlAll, function (doc) { frames(doc); }); });
              // execCommand (formatBlock, indent, list...) will move the existing iframe into a new block: find it in the entire document when done
              wrap(w.Document.prototype, 'execCommand', function (self, a) { if (lower(a[0]) === 'inserthtml' && a.length > 2) a[2] = cleanHtml(a[2]); },
                   function (self) { sweep(self); });
              loop(['innerHTML', 'outerHTML'], function (n) {
                wrapSet(E, n, function (self, v) { return cleanHtml(v); }, function (self, parent) { frames(self); frames(parent); });
              });
              if (w.ShadowRoot) wrapSet(w.ShadowRoot.prototype, 'innerHTML', function (self, v) { return cleanHtml(v); }, function (self) { frames(self); });
              // The page code that runs in the native call: the custom element callback is swept first; the synchronization event is swept first in the capture phase of the window and at the beginning of the document.
              if (w.CustomElementRegistry) wrap(w.CustomElementRegistry.prototype, 'define', wrapCallbacks, null);
              var wd = w.document;
              loop(SYNC_EVENTS, function (n) {
                R(addEL, w, [n, function (e) { var t = null; try { t = R(targetGet, e, []); } catch (x) {} sweep(type(t) ? t : wd); }, true]);
              });
              // Several ways to change attributes
              wrap(E, 'setAttribute', function (self, a) { if (a.length > 1) { a[0] = '' + a[0]; a[1] = attrValueFor(self, a[0], a[1]); } }, null);
              wrap(E, 'setAttributeNS', function (self, a) { if (a.length > 2) { a[1] = '' + a[1]; a[2] = attrValueFor(self, a[1], a[2]); } }, null);
              loop(['setAttributeNode', 'setAttributeNodeNS'], function (n) { wrap(E, n, function (self, a) { fixAttrNode(self, a[0]); }, null); });
              loop(['setNamedItem', 'setNamedItemNS'], function (n) {
                wrap(w.NamedNodeMap.prototype, n, function (self, a) { if (R(wmHas, maps, [self])) fixAttrNode(R(wmGet, maps, [self]), a[0]); }, null);
              });
              var attrs = d(E, 'attributes');
              if (attrs && attrs.get) defProp(E, 'attributes', { __proto__: null, configurable: false, enumerable: attrs.enumerable, get: function () {
                var m = R(attrs.get, this, []); R(wmSet, maps, [m, this]); return m;
              } });
              var onAttr = function (self, v) {
                if (type(self) !== 2) return v;
                var el = R(ownerGet, self, []);
                return el ? attrValueFor(el, R(attrNameGet, self, []), v) : v;
              };
              wrapSet(w.Attr.prototype, 'value', onAttr, null);
              wrapSet(w.Node.prototype, 'nodeValue', onAttr, null);
              wrapSet(w.Node.prototype, 'textContent', onAttr, null);
              wrapSet(w.HTMLLinkElement.prototype, 'rel', function (self, v) { return cleanRel(v); }, null);
              wrapSet(w.HTMLIFrameElement.prototype, 'srcdoc', function (self, v) { return cleanHtml(v); }, null);
              var rl = d(w.HTMLLinkElement.prototype, 'relList');
              if (rl && rl.get) defProp(w.HTMLLinkElement.prototype, 'relList', { __proto__: null, configurable: false, enumerable: rl.enumerable, get: function () {
                var l = R(rl.get, this, []); R(wmSet, lists, [l, this]); return l;
              }, set: rl.set });
              var TL = w.DOMTokenList.prototype;
              function mine(l) { return R(wmHas, lists, [l]); }
              wrap(TL, 'add', function (self, a) {
                if (!mine(self)) return;
                var keep = [];
                for (var i = 0; i < a.length; i++) if (!hit(HINT, '' + a[i])) keep[keep.length] = '' + a[i];
                a.length = 0;
                for (var j = 0; j < keep.length; j++) a[j] = keep[j];
              }, null);
              wrap(TL, 'toggle', function (self, a) { if (mine(self) && hit(HINT, '' + a[0])) return SKIP; }, null);
              wrap(TL, 'replace', function (self, a) { if (mine(self) && hit(HINT, '' + a[1])) return SKIP; }, null);
              wrapSet(TL, 'value', function (self, v) { return mine(self) ? cleanRel(v) : v; }, null);
              wrap(E, 'attachShadow', null, function (self, a, root) { if (root) { R(wmSet, shadows, [self, root]); shadowCount++; } });
              loop([w.HTMLIFrameElement, w.HTMLFrameElement], function (C) {
                if (!C) return;
                var cw = d(C.prototype, 'contentWindow');
                var cd = d(C.prototype, 'contentDocument');
                if (!cw || !cw.get) return;
                defProp(C.prototype, 'contentWindow', { __proto__: null, configurable: false, enumerable: cw.enumerable, get: function () {
                  var win = R(cw.get, this, []); if (win) guard(win); return win;
                } });
                if (cd && cd.get) defProp(C.prototype, 'contentDocument', { __proto__: null, configurable: false, enumerable: cd.enumerable, get: function () {
                  var win = R(cw.get, this, []); if (win) guard(win); return R(cd.get, this, []);
                } });
              });
              // Load: Get it again after the framework changes the document; the load of other elements (which may be dispatched synchronously in the native call) is swept first.
              // In the capture phase, the document is hung up first, and even stopImmediatePropagation on the document cannot stop it (load does not go through the window)
              R(addEL, wd, ['load', function (e) {
                try { var t = R(targetGet, e, []); if (named(t, 'iframe') || named(t, 'frame')) guardFrame(t); else sweep(t); } catch (x) {}
              }, true]);
              // The bottom line: Links written hard in the HTML of the page, and writing methods not covered above. Filter the list using that window's own Array (the page has not touched it yet)
              var mo = new MO(function (records) {
                for (var i = 0; i < records.length; i++) {
                  try {
                    var rec = records[i];
                    if (R(mrType, rec, []) === 'attributes') { strip(R(mrTarget, rec, [])); continue; }
                    each(R(mrAdded, rec, []), function (n) { strip(n); frames(n); });
                  } catch (e) {}
                }
              });
              R(observe, mo, [w.document, { __proto__: null, childList: true, subtree: true, attributes: true, attributeFilter: new w.Array('rel', 'srcdoc') }]);
            } catch (e) {}
          }
          guard(window);
        })();
    """.trimIndent()

    private const val TAG = "MiniAppWeb"
    private const val BRIDGE_NAME = "MikaBridge"
    private const val LIB_ASSETS = "miniapp-lib"
}
