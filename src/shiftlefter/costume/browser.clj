(ns shiftlefter.costume.browser
  "Costume browser with auto-reconnect on session failure.

   CostumeBrowser wraps the browser a costume attach returned (WebDriver or,
   since sl-3j7c, Playwright) and automatically reconnects when the attach
   dies (e.g., after laptop sleep/wake).

   ## How It Works

   1. Each browser operation is attempted on the underlying browser
   2. Only a genuinely dead connection (session gone, browser unreachable)
      reattaches; every other error is the browser's answer, passed through
   3. On a dead connection, a read-only look reattaches and looks once
      more; a CHANGE (click, fill, navigate, ...) reattaches and fails with
      `:costume/connection-dropped`, never run twice (sl-192q)
   4. If the reattach fails, a look surfaces the original error
   5. Before navigation, ensures Chrome has a visible window

   ## Usage

   Users don't create CostumeBrowser directly — it's returned by
   `costume/init-costume!` and `costume/connect-costume!`."
  (:require [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.chrome :as chrome]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.costume.wardrobe :as wardrobe]))

;; Forward declaration - costume ns will be loaded later to avoid circular dep
;; Note: reconnect-fn is a record field in CostumeBrowser, not called as a standalone function.
;; The declare exists for documentation purposes only.
(def ^{:declared true} reconnect-fn
  "Reconnection function stored in CostumeBrowser records.
   Signature: (fn [costume-name] -> browser-or-nil).
   Called automatically when session errors occur to establish a new WebDriver session.
   Provided at construction time via make-costume-browser."
  nil)

;; -----------------------------------------------------------------------------
;; Session Error Detection
;; -----------------------------------------------------------------------------

(def ^:private dead-session-said
  "ChromeDriver's words for a session that is gone or a browser it cannot
   reach. Anything else it says is an ANSWER from a live session."
  ["invalid session id" "session deleted" "no such session" "session not found"
   "chrome not reachable" "not connected to DevTools"])

(defn- timeout-cause?
  "Whether a transport throw was a timeout somewhere in its cause chain:
   the driver was reached and slow, not unreachable."
  [ex]
  (boolean
   (some (fn [t] (or (re-find #"(?i)timeout|timed out" (.getName (class t)))
                     (re-find #"(?i)timed out" (str (ex-message t)))))
         (take-while some? (iterate ex-cause (ex-cause ex))))))

(defn- session-error?
  "Whether `ex` says the WebDriver attach itself is gone (sl-192q): only a
   genuinely dead connection reconnects.

   Dead:
   - the session is gone or the browser unreachable: the W3C code
     `invalid session id`, or ChromeDriver saying session deleted, no such
     session, session not found, chrome not reachable, not connected to
     DevTools;
   - the request itself threw (`:etaoin/http-ex`, connection refused or
     reset: ChromeDriver is not there), unless it was a timeout.

   An ANSWER, passed through untouched: everything else ChromeDriver says.
   Before, every `:etaoin/http-error` but stale and no-such-element counted
   as dead, so `element click intercepted`, `element not interactable`,
   `no such alert`, `invalid selector`, `unexpected alert open`, a page-load
   timeout and `no such window` (a closed tab, not a dead session) all
   reattached and ran the op again. Transient DOM-in-flux errors stay
   excluded (sl-jxi, `browser-errors/transient-dom-error?`)."
  [ex]
  (let [data (ex-data ex)
        said (str (ex-message ex) " " (get-in data [:response :value :message]))]
    (and
     (not (browser-errors/transient-dom-error? ex))
     (boolean
      (or (= "invalid session id" (browser-errors/webdriver-error-code ex))
          (some #(.contains said ^String %) dead-session-said)
          (and (= :etaoin/http-ex (:type data)) (not (timeout-cause? ex)))
          (.contains said "Connection refused")
          (.contains said "connection refused"))))))

(defn- reconnectable?
  "Whether `ex`, thrown by `browser`, means the attach is gone and a
   reconnect is due: the adapter's own test when the attach supplied one
   (sl-3j7c: Playwright's lost-connection messages, read against the
   browser that threw — sl-iq8l), else WebDriver's `session-error?`."
  [dead-connection-fn ex browser]
  (if dead-connection-fn
    (boolean (dead-connection-fn ex browser))
    (session-error? ex)))

(defn- ensure-window-for-costume!
  "Ensure Chrome has a window for the given costume.
   Looks up the debug port from costume metadata and calls ensure-window!."
  [costume-name]
  (when-let [meta (wardrobe/load-costume-meta costume-name)]
    (when-let [port (:debug-port meta)]
      (chrome/ensure-window! port))))

(defn connection-dropped
  "The failure of a CHANGE whose connection died under it (sl-192q): the
   costume was reattached (or could not be), and the op is NOT run again —
   it may already have happened, and a change is never run twice. Classed
   `:observation` (exit 4, unobserved): the app did nothing wrong; the
   connection was lost. `e` is the cause."
  [costume-name op target reattached? e]
  (ex-info (str "the connection to costume :" (name costume-name) " dropped during " op
                (when (some? target) (str " " (pr-str target)))
                "; it was " (if reattached? "reattached" "not reattached (the reattach failed)")
                ", and the step was not retried: a change is never run twice")
           {:type :costume/connection-dropped
            :error/class :observation
            :costume costume-name
            :op op
            :target target
            :reattached? reattached?
            :boundary true}
           e))

;; -----------------------------------------------------------------------------
;; Reconnect Macros
;; -----------------------------------------------------------------------------

(defmacro ^:private with-reconnect-mutating
  "A CHANGE (an op with a ! suffix): run body; returns `this`. On a dead
   connection, reattach and throw `connection-dropped` — the body is never
   run a second time (sl-192q). Any other throw is the answer, passed
   through. The op name and its first argument are read off the body form
   for the message."
  [browser-atom costume-name reconnect-fn this & body]
  (let [[f _ target] (first body)
        op (symbol (name f))]
    `(try
       ~@body
       ~this
       (catch Exception e#
         (if (reconnectable? ~'dead-connection-fn e# @~browser-atom)
           (let [new-browser# (try (~reconnect-fn ~costume-name) (catch Throwable _# nil))]
             (when new-browser# (reset! ~browser-atom new-browser#))
             (throw (connection-dropped ~costume-name '~op ~target (some? new-browser#) e#)))
           (throw e#))))))

(defmacro ^:private with-reconnect-query
  "A read-only look: run body, and on a dead connection reattach and look
   once more. Returns result of body. Any other throw is the answer."
  [browser-atom costume-name reconnect-fn & body]
  `(try
     ~@body
     (catch Exception e#
       (if (reconnectable? ~'dead-connection-fn e# @~browser-atom)
         (let [new-browser# (~reconnect-fn ~costume-name)]
           (if new-browser#
             (do
               (reset! ~browser-atom new-browser#)
               ~@body)
             (throw e#)))
         (throw e#)))))

;; -----------------------------------------------------------------------------
;; CostumeBrowser
;; -----------------------------------------------------------------------------

(defrecord CostumeBrowser [browser-atom costume-name reconnect-fn dead-connection-fn]
  bp/IBrowser

  (open-to! [this url]
    ;; Special: ensure window exists before navigating (handles window-closed case)
    (ensure-window-for-costume! costume-name)
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/open-to! @browser-atom url)))

  (click! [this locator]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/click! @browser-atom locator)))

  (doubleclick! [this locator]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/doubleclick! @browser-atom locator)))

  (rightclick! [this locator]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/rightclick! @browser-atom locator)))

  (move-to! [this locator]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/move-to! @browser-atom locator)))

  (drag-to! [this from-locator to-locator]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/drag-to! @browser-atom from-locator to-locator)))

  (fill! [this locator text]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/fill! @browser-atom locator text)))

  (type! [this locator text]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/type! @browser-atom locator text)))

  (element-count [_this locator]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/element-count @browser-atom locator)))

  (get-text [_this locator]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/get-text @browser-atom locator)))

  (get-url [_this]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/get-url @browser-atom)))

  (get-title [_this]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/get-title @browser-atom)))

  (visible? [_this locator]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/visible? @browser-atom locator)))

  ;; --- Navigation (0.3.6) ---

  (go-back! [this]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/go-back! @browser-atom)))

  (go-forward! [this]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/go-forward! @browser-atom)))

  (refresh! [this]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/refresh! @browser-atom)))

  ;; --- Scrolling (0.3.6) ---

  (scroll-to! [this locator]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/scroll-to! @browser-atom locator)))

  (scroll-to-position! [this position]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/scroll-to-position! @browser-atom position)))

  ;; --- Form Operations (0.3.6) ---

  (clear! [this locator]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/clear! @browser-atom locator)))

  (select! [this locator text]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/select! @browser-atom locator text)))

  (press-key! [this key-str]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/press-key! @browser-atom key-str)))

  ;; --- Element Queries (0.3.6) ---

  (get-attribute [_this locator attribute]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/get-attribute @browser-atom locator attribute)))

  (get-value [_this locator]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/get-value @browser-atom locator)))

  (enabled? [_this locator]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/enabled? @browser-atom locator)))

  ;; --- Alerts (0.3.6) ---

  (accept-alert! [this]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/accept-alert! @browser-atom)))

  (dismiss-alert! [this]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/dismiss-alert! @browser-atom)))

  (get-alert-text [_this]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/get-alert-text @browser-atom)))

  ;; --- Window Management (0.3.6) ---

  (maximize-window! [this]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/maximize-window! @browser-atom)))

  (set-window-size! [this width height]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/set-window-size! @browser-atom width height)))

  (switch-to-next-window! [this]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/switch-to-next-window! @browser-atom)))

  ;; --- Windows as values (sl-zpau) ---

  (list-windows [this] (bp/list-windows this {}))

  (list-windows [_this opts]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/list-windows @browser-atom opts)))

  (switch-to-window! [this handle]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/switch-to-window! @browser-atom handle)))

  (switch-to-window-at! [this rule]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/switch-to-window-at! @browser-atom rule)))

  ;; --- Frames (0.3.6) ---

  (switch-to-frame! [this locator]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/switch-to-frame! @browser-atom locator)))

  (switch-to-main-frame! [this]
    (with-reconnect-mutating browser-atom costume-name reconnect-fn this
      (bp/switch-to-main-frame! @browser-atom)))

  ;; --- Element Handles & Scoped Find (0.4.6) ---

  (query-all [_this scope locator]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/query-all @browser-atom scope locator)))

  (query-all-pruned [_this scope locator boundary-css]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/query-all-pruned @browser-atom scope locator boundary-css)))

  ;; --- Identity Read (0.5.8, sl-37b2) ---

  (computed-identity [_this target declared]
    (with-reconnect-query browser-atom costume-name reconnect-fn
      (bp/computed-identity @browser-atom target declared))))

;; -----------------------------------------------------------------------------
;; Factory
;; -----------------------------------------------------------------------------

(defn make-costume-browser
  "Create a CostumeBrowser that wraps the browser a costume attach returned
   (an EtaoinBrowser, or a PlaywrightBrowser since sl-3j7c).

   Arguments:
   - `browser` — the underlying IBrowser
   - `costume-name` — keyword/string name of the costume (for reconnect)
   - `reconnect-fn` — function `(fn [costume-name] -> browser or nil)`
                      called when the attach is gone, to attach again
   - `dead-connection-fn` — optional `(fn [ex browser] -> bool)`: the
                      adapter's own test for \"the attach is gone\", given
                      the exception and the underlying browser that threw
                      it. Absent = WebDriver's session-error test.

   The reconnect-fn should return a new browser on success, or nil on failure."
  ([browser costume-name reconnect-fn]
   (make-costume-browser browser costume-name reconnect-fn nil))
  ([browser costume-name reconnect-fn dead-connection-fn]
   (->CostumeBrowser (atom browser) costume-name reconnect-fn dead-connection-fn)))

(defn underlying-browser
  "Get the current underlying browser from a CostumeBrowser."
  [costume-browser]
  @(:browser-atom costume-browser))
