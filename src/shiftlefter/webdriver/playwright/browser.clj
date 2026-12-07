(ns shiftlefter.webdriver.playwright.browser
  "Playwright implementation of IBrowser protocol.

   Wraps a Playwright Page object to provide the standard browser operations
   used by ShiftLefter stepdefs. This is an alternative backend to Etaoin,
   proving the IBrowser abstraction supports multiple browser engines.

   ## Architecture

   PlaywrightBrowser holds:
   - `first-page` — the Page the session was born with, read by the
                    factories alone
   - `pw-context` — Map with :playwright, :browser, :context for lifecycle,
                    and the two atoms every method reads through (sl-zpau):
                    `:current-page` (what page-level calls go to; a window
                    switch moves it) and `:active-frame` (what element
                    lookups go through when the scenario switched into a
                    frame; nil = the page), with `:frame-switch` and
                    `:main-navigations` (sl-eo0v: a top-level navigation
                    returns to the page). See `current-page` and
                    `current-scope`.

   ## Windows and frames (sl-zpau)

   `list-windows` lists the context's pages in creation order (after a
   pump — the list is a client-side field); `switch-to-window!` makes one
   current and resets the frame; `switch-to-next-window!` is the protocol's
   `go-to-next-window!` and works from a closed window (the recovery: it
   goes to the first window). Once the current window is closed every
   other call fails with `:browser/window-closed` naming the way out.
   `switch-to-frame!` looks the frame element up through the current
   scope — nested goes one deeper — and the child Frame becomes the scope.
   A top-level navigation returns the scope to the page, as WebDriver does
   (sl-eo0v); a frame removed any other way fails every lookup with
   `:browser/frame-detached`.

   ## Lazy Imports

   Playwright classes are imported at runtime (not compile time) so this
   namespace compiles without Playwright on the classpath. The defrecord
   uses reflection for interop calls — fine for I/O-bound browser ops.
   Only the factory function (`launch-playwright-browser`) triggers imports.

   ## Locator Translation

   ShiftLefter locators arrive as `{:q {:css \"...\"}}` etc. (Etaoin format).
   This adapter translates them to Playwright's string-based selectors:
   - `{:css \".foo\"}`     → `\".foo\"` (CSS is Playwright's default)
   - `{:xpath \"//div\"}`  → `\"xpath=//div\"`
   - `{:id \"login\"}`     → `\"#login\"`
   - `{:tag \"div\"}`      → `\"div\"`
   - `{:class \"btn\"}`    → `\".btn\"`
   - `{:name \"email\"}`   → `\"[name='email']\"`
   - string passthrough    → as-is

   ## Alert Handling

   Playwright uses event-driven dialog handling (not synchronous like WebDriver).
   One dialog listener per browser CONTEXT (sl-zpau: a second window's dialog
   is seen too) stores the latest dialog reference;
   accept-alert!/dismiss-alert!/get-alert-text operate on it,
   each after a `pump-events!` round trip (sl-fgh0): the listener runs only
   inside a call that reaches the driver, so a dialog raised from a timer is
   otherwise never seen. The pump is a context cookie read — a page with an
   open dialog is frozen, so a title read there would hang.

   Every other method meets an open dialog as WebDriver does by Chrome's
   default (sl-hlvv): it dismisses the dialog and fails `unexpected alert
   open`, naming its text — one already open before the op, or one that
   arrives while a read runs. `call-postures` is the one table that says
   how each method meets it."
  (:require [shiftlefter.browser.identity :as bi]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.prune :as prune]
            [shiftlefter.browser.target :as target]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.webdriver.playwright.keys :as pw-keys]
            [clojure.java.io :as io]
            [clojure.string :as str]))

;; -----------------------------------------------------------------------------
;; Lazy Imports — Playwright classes loaded at runtime only
;; -----------------------------------------------------------------------------

(defonce ^:private imports-loaded? (atom false))

(defn- ensure-playwright-imports!
  "Import Playwright classes at runtime. Called once from factory functions.
   This allows the namespace to compile without Playwright on the classpath."
  []
  (when-not @imports-loaded?
    (import '[com.microsoft.playwright Playwright BrowserType$LaunchOptions
              Locator$ClickOptions]
            '[com.microsoft.playwright.options MouseButton])
    (reset! imports-loaded? true)))

;; -----------------------------------------------------------------------------
;; Locator Translation
;; -----------------------------------------------------------------------------

(defn- resolve-playwright-selector
  "Translate a ShiftLefter resolved locator `{:q ...}` to a Playwright selector string."
  [locator]
  (let [q (:q locator)]
    (cond
      (string? q) q
      (keyword? q) (name q)
      (map? q)
      (cond
        (:css q)   (:css q)
        (:xpath q) (str "xpath=" (:xpath q))
        (:id q)    (str "#" (:id q))
        (:tag q)   (:tag q)
        (:class q) (str "." (:class q))
        (:name q)  (str "[name='" (:name q) "']")
        :else      (throw (ex-info "Unsupported locator type for Playwright"
                                   {:locator locator})))
      :else (throw (ex-info "Cannot resolve locator for Playwright"
                            {:locator locator})))))

;; -----------------------------------------------------------------------------
;; Target dispatch helper
;; -----------------------------------------------------------------------------

(defn- ->loc
  "Resolve a target to a Playwright Locator. Playwright ops are methods on a
   Locator, so a handle ({:el <Locator>}) flows in directly and a query target
   ({:q <query>}) becomes (.locator page sel) exactly as before — one normalizer
   serves every element-taking op."
  [page t]
  (if (:el t)
    (:el t)
    (.locator page (resolve-playwright-selector t))))

;; -----------------------------------------------------------------------------
;; Nearest-enclosing-instance pruning (§8.1, sl-h7h)
;; -----------------------------------------------------------------------------

;; The pruning scripts live in shiftlefter.browser.prune (shared with the
;; etaoin adapter, sl-8c3l), all wrappers round ONE kernel (`prune/core-js`):
;; `playwright-prune-script` (the :found fused hop), and for :current (sl-x7rw)
;; `playwright-count-script` (how many survive) plus `playwright-engine` (the
;; kernel as a registered selector engine). All find the boundary SET inside
;; the scope with whatever locator kind each collection declared and prune a
;; candidate whose parent walk to the scope passes a boundary element. The
;; scripts return data, never throw, so a selector the browser cannot parse
;; surfaces as the same :browser/locator-invalid on both backends.
;;
;; What a member IS differs between the two `:members` modes, and that is
;; the whole difference (both cost one browser call per hop):
;;
;;   :current  whatever is at that address NOW — the Locator `sl-prune=…`
;;             `.nth(i)`: "the i-th of this scope's own members", pruned and
;;             found again at every use. The default.
;;   :found    the NODE that was found — an ElementHandle, held.

(def default-members
  "The `:members` a Playwright browser gets when nothing names one:
   `:current` (the Chair's ruling, 2026-11-16, sl-x7rw). THE ONE PLACE the
   default lives — the adapter (`shiftlefter.adapters.playwright`) and
   `launch-playwright-browser` both read it."
  :current)

(declare locator-element-handle)

(defn- scope->element-handle
  "The scope as a Playwright ElementHandle for passing into evaluate, or nil
   for `:document` (the script falls back to document). The :found hop
   only: a prior pruned hop already produced ElementHandles, which pass
   through, while non-pruned hops still produce Locators (materialized via
   `.elementHandle`), so both shapes reach here. (:current never resolves its
   scope on our side: the scope Locator runs the count script itself.)
   Class check via `resolve`/`isInstance` so this ns keeps
   compiling without Playwright on the classpath (lazy-imports doctrine)."
  [scope]
  (when (target/el-target? scope)
    (let [el (:el scope)
          eh-class ^Class (resolve 'com.microsoft.playwright.ElementHandle)]
      (if (and eh-class (.isInstance eh-class el))
        el
        (locator-element-handle el)))))

(defn- unpack-nodes!
  "Unpack the `nodes` array JSHandle into `{:el <ElementHandle>}` handles.

   Unpack discipline: `getProperties` key order is not trusted — keys are
   filtered to numeric, then sorted numerically (non-numeric artifacts like
   `length` are expected JS noise and dropped silently); a NUMERIC property
   whose `asElement` is nil is a loud :webdriver/not-an-element (a script
   returning non-elements is a programming error — same posture as etaoin's
   `script-result->handles`). The array handle is disposed after
   extraction; the element handles are OWNED BY THE RESULT — point-in-time
   snapshots, valid until navigation (staleness contract:
   docs/INSTALL-TIERS.md § Backend differences)."
  [arr]
  (try
    (let [props (.getProperties arr)
          idxs (->> (keys props)
                    (keep #(when (re-matches #"\d+" %) (parse-long %)))
                    sort)]
      (mapv (fn [i]
              (let [el (.asElement (.get props (str i)))]
                (when-not el
                  (throw (ex-info "Pruned script result entry is not a DOM element"
                                  {:type :webdriver/not-an-element
                                   :message "Pruned script result entry is not a DOM element"
                                   :index i})))
                {:el el}))
            idxs))
    (finally
      (.dispose arr))))

(defn- found-prune!
  "One evaluateHandle round trip for the :found mode: run
   `prune/playwright-prune-script` on the page with the JSON locator args
   (`candidate`, `boundaries` — `prune/script-args`), read the result object:
   an `error` property (a selector the browser could not parse) is thrown as
   `:browser/locator-invalid`, else the `nodes` array is unpacked into
   `{:el <ElementHandle>}` handles. THE :found CALL-COUNT SEAM — tests count
   invocations here (sl-tnx acceptance #1); still exactly one per hop."
  [page scope-handle candidate-json boundaries-json]
  (let [arg (java.util.Arrays/asList (object-array [scope-handle candidate-json boundaries-json]))
        result (.evaluateHandle page prune/playwright-prune-script arg)]
    (try
      (let [err (some-> (.getProperty result "error") .jsonValue)]
        ;; jsonValue of a JS object is a java.util.Map (never a Clojure map)
        (cond
          ;; The scope's node left the page before this hop (sl-g42r): the
          ;; script says so in the same call, and the hop finds nothing in a
          ;; subtree that is no longer part of the document.
          (and (instance? java.util.Map err) (= "stale" (.get ^java.util.Map err "kind")))
          (throw (errors/stale-member :query-all-pruned {:el scope-handle}))
          (and (instance? java.util.Map err) (pos? (.size ^java.util.Map err)))
          (throw (prune/locator-invalid err "PlaywrightBrowser/query-all-pruned"))
          :else (unpack-nodes! (.getProperty result "nodes"))))
      (finally
        (.dispose result)))))

;; -----------------------------------------------------------------------------
;; Right-click helper — needs imported classes at runtime
;; -----------------------------------------------------------------------------

(defn- locator-count
  "A Locator's match count, non-waiting (`Locator.count()`). Called through
   clojure.lang.Reflector, not a `^Locator` hint (sl-4s4f): a hint names
   com.microsoft.playwright.Locator at COMPILE time, so without the
   Playwright jar the namespace would not compile and using the adapter
   gave 'Syntax error compiling' in place of :adapter/dependency-missing.
   Explicit, so it adds no reflection warning either."
  ^long [loc]
  (long (clojure.lang.Reflector/invokeInstanceMethod loc "count" (object-array 0))))

(defn- handle?
  "Is `x` an ElementHandle — a member of a :found pruned collection, or
   anything found beneath one (sl-tnx) — rather than a Locator? The two share
   most method NAMES but not their options classes, and a handful of Locator
   methods have no ElementHandle twin at all (sl-pbrc), so every op below
   that passes options or calls a Locator-only method asks this first.
   `resolve`, not a class literal: lazy-imports doctrine."
  [x]
  (let [cls ^Class (resolve 'com.microsoft.playwright.ElementHandle)]
    (boolean (and cls (.isInstance cls x)))))

(defn- options-class
  "The options class `<kind>` that belongs to `receiver`:
   `ElementHandle$<kind>` for a handle, `Locator$<kind>` otherwise. A
   reflective call given the other flavour dies on a cast (sl-pbrc)."
  ^Class [receiver kind]
  (resolve (symbol (str "com.microsoft.playwright."
                        (if (handle? receiver) "ElementHandle$" "Locator$")
                        kind))))

(defn- new-options [^Class cls]
  (.newInstance (.getConstructor cls (into-array Class [])) (object-array 0)))

(defn- make-right-click-options
  "`receiver`'s own ClickOptions with MouseButton.RIGHT.
   Must be called after ensure-playwright-imports!."
  [receiver]
  (let [opts-class (options-class receiver "ClickOptions")
        mb-class   ^Class (resolve 'com.microsoft.playwright.options.MouseButton)
        right      (.get (.getField mb-class "RIGHT") nil)
        opts       (new-options opts-class)]
    (.invoke (.getMethod opts-class "setButton" (into-array Class [mb-class]))
             opts (object-array [right]))
    opts))

;; -----------------------------------------------------------------------------
;; A snapshot member whose node has left the page (sl-g42r)
;; -----------------------------------------------------------------------------

;; A member of a :found pruned collection is an ElementHandle: ONE node, held.
;; When the page removes or re-renders that node the handle still answers —
;; `innerText` gave the removed node's old text, `isVisible` false, a count
;; of 1 — and a text assertion could pass on text no longer on the page. So
;; every op asks the node whether it is still in the document:
;;
;;   - an ACTION asks FIRST. Not connected → `:browser/stale-member`, and the
;;     action is never sent: nothing fires, so the step layer may find the
;;     member again and act once (stepdefs/browser.clj `with-stale-retry`).
;;   - a READ asks AFTER. Still connected after the read → the read was of a
;;     live node. Asking before would leave the gap "removed between the
;;     check and the read"; asking after has none. And Playwright's own
;;     reading of enabled / visible stands (errata sl-d5c4) — no script of
;;     ours stands in for it.
;;
;; A Locator target is untouched: it is re-found at every use.

(def ^:private connected-script "el => el.isConnected")

(defn- playwright-exception? [e]
  (str/starts-with? (.getName (class e)) "com.microsoft.playwright."))

(defn- context-of
  "The BrowserContext the windows live in and the pump goes through: the
   factory's, or the current page's own when a record was built from a
   bare page."
  [pw-context]
  (or (:context pw-context) (.context @(:current-page pw-context))))

(defn- pump-events!
  "One cheap Playwright round trip, so the library delivers the events
   waiting in the pipe — it hands them over only inside a call that reaches
   the driver (see the console buffer's header comment). `Page.url()` is
   answered locally from the frame's last-known address, so without a
   round trip first a single-page app's `pushState` after a click never
   shows (sl-rl57, the page-address capture polling `get-url` the instant
   the click returns); the dialog atom and the context's page list are
   fed by listeners that run only inside such a call (sl-fgh0).

   The round trip is a cookie read on the CONTEXT (`BrowserContext.cookies`),
   not `Page.title()`: a title read evaluates in the page, and while a
   JavaScript dialog is open the page's script world is frozen until the
   dialog is handled — a title pump would hang the very poll that is
   waiting to see the alert, and `get-url` beside an open alert with it.
   The cookie read never touches the page. The context is the factory's,
   or the current page's own when the record was built from a bare page
   (`context-of`, Tower's F2 on sl-zpau) — so there is always a round
   trip. Never throws: a pump that cannot be made is no pump."
  [pw-context]
  (try (.cookies (context-of pw-context))
       (catch Throwable _ nil))
  nil)

(defn- round-trip!
  "The same cookie round trip as `pump-events!` — never into the page, so
   it cannot hang beside an open dialog (J1) — but its throw is the
   caller's (sl-ft8d): a dead transport (the driver process or its pipe
   gone) throws Playwright's connection-closed words, which
   `errors/observation-error?` reads as the transport's no-answer edge.
   For a read whose only other source is local (`Page.url()`)."
  [pw-context]
  (.cookies (context-of pw-context))
  nil)

;; -----------------------------------------------------------------------------
;; The current page and the current frame (sl-zpau)
;; -----------------------------------------------------------------------------
;;
;; The record's field is the FIRST page, read by the factories alone. Every
;; method goes through one of the two readers below, so a window switch or a
;; frame switch changes what every later call talks to — the WebDriver
;; semantics the three switching steps promise. A unit test
;; (record_routing_test) holds every method to one of the two readers.

(defn- window-chosen!
  "Note that the scenario has said which window (any window switch), and
   by which address rule, if by one (`rule` nil for a switch by handle)."
  [pw-context rule]
  (some-> (:window-rule pw-context) (reset! rule))
  (some-> (:window-chosen? pw-context) (reset! true)))

(defn- make-current!
  "`page` becomes what every call goes to, at its top frame (what
   `leave-frame!`, defined below, does on a window switch)."
  [pw-context page]
  (reset! (:current-page pw-context) page)
  (reset! (:active-frame pw-context) nil)
  (some-> (:frame-switch pw-context) (reset! nil))
  page)

(defn- only-window-or-refuse
  "An attached app with no window chosen yet (sl-9cjbd): the one open
   window, or a refusal to guess among several (`bp/guess-refusal`). Reads
   Playwright's own page list with no round trip: this runs on every call,
   and every driver call feeds the list."
  [pw-context]
  (let [pages (vec (.pages (:context pw-context)))]
    (when-let [refusal (bp/guess-refusal (mapv #(.url %) pages))]
      (throw (errors/window-not-chosen :current-page refusal)))
    (if-let [only (first pages)]
      (if (identical? only @(:current-page pw-context)) only (make-current! pw-context only))
      (throw (errors/window-closed :current-page nil)))))

(defn- find-again-by-rule
  "The chosen window has closed and it was chosen by an address rule
   (sl-9cjbd): the one open window that fits the rule now becomes current —
   an app that closes a window and makes it again (signing in, signing out)
   keeps working. Looks again until the per-call budget the step layer
   bound runs out (`bp/*op-timeout-ms*`; one look when none is bound), so
   the step right after the click that remakes the window does not race the
   app. Not exactly one at the end: `:browser/window-closed`, naming the
   rule and the open addresses."
  [pw-context rule]
  (let [deadline (+ (System/currentTimeMillis) (long (or bp/*op-timeout-ms* 0)))]
    (loop []
      (pump-events! pw-context)
      (let [pages (vec (.pages (context-of pw-context)))
            fits (filterv #(bp/window-rule-fits? rule (.url %)) pages)]
        (cond
          (= 1 (count fits)) (make-current! pw-context (first fits))
          (< (System/currentTimeMillis) deadline) (do (Thread/sleep 50) (recur))
          :else (throw (errors/window-closed-by-rule :current-page rule
                                                     (mapv #(.url %) pages)
                                                     (mapv #(.url %) fits))))))))

(defn- current-page
  "The page every PAGE-LEVEL call goes through: address, title, navigation,
   viewport, mouse and keyboard, screenshot, content, the context. Loud once
   that window is closed (`:browser/window-closed`): every step fails with
   it until the scenario switches window.

   Two things are decided here and nowhere else (sl-9cjbd):
   - an attached app (`:choose-window?`, the `:cdp-endpoint` path) with no
     window chosen yet runs on its one open window and refuses to guess
     among several (`only-window-or-refuse`);
   - a window chosen by its address that has closed is looked up again by
     that rule (`find-again-by-rule`). While it is open it stays current,
     whatever its address has become."
  [pw-context]
  (let [p @(:current-page pw-context)
        rule (some-> (:window-rule pw-context) deref)]
    ;; `Page.isClosed()` is fed by events that arrive only inside a driver
    ;; call. A window chosen by its address is one the app may close at
    ;; any moment, so ask first (one cookie read, never into the page):
    ;; without it the call after the click that closed the window goes to
    ;; the dead page and fails instead of finding the new one.
    (when rule (pump-events! pw-context))
    (cond
      (and (:choose-window? pw-context) (not (some-> (:window-chosen? pw-context) deref)))
      (only-window-or-refuse pw-context)

      (not (.isClosed p)) p
      rule (find-again-by-rule pw-context rule)
      :else (throw (errors/window-closed :current-page nil)))))

(defn page-of
  "The Page this browser is on NOW — after any window switch — for callers
   outside the record that need the Playwright object itself (the live
   tests' scripts). Never the first page: that field is the factories'."
  [pw-browser]
  (current-page (:pw-context pw-browser)))

;; sl-eo0v (a), the Chair 11-24 23:05: a TOP-LEVEL navigation returns to the
;; main page, as WebDriver resets to the top-level browsing context. The page's
;; main frame is watched (once per page, from its first frame switch): each
;; `framenavigated` of the MAIN frame bumps that page's count in
;; `:main-navigations`, and a switch records the count it was made at
;; (`:frame-switch`). A frame that is detached once the count has moved left
;; with the old document; a frame detached with no top-level navigation was
;; removed by script — still `:browser/frame-detached`, WebDriver's no such
;; frame. A navigation inside the frame, or a same-document one on the page
;; (pushState: the main frame navigates, the iframe stays), leaves the frame
;; attached, so the scope does not move.

(defn- watch-main-navigations!
  "Count `page`'s main-frame navigations in `:main-navigations`, registering
   the listener once per page."
  [pw-context page]
  (when-let [navs (:main-navigations pw-context)]
    (when-not (contains? @navs page)
      (swap! navs assoc page 0)
      (.onFrameNavigated page
                         (reify java.util.function.Consumer
                           (accept [_ frame]
                             (when (identical? frame (.mainFrame page))
                               (swap! navs update page (fnil inc 0)))))))))

(defn- enter-frame!
  "Make `frame` (on `page`) the scope, noting the page's navigation count."
  [pw-context page frame]
  (watch-main-navigations! pw-context page)
  (some-> (:frame-switch pw-context)
          (reset! {:page page :at (some-> (:main-navigations pw-context) deref (get page 0))}))
  (reset! (:active-frame pw-context) frame))

(defn- leave-frame!
  "Back to the page: a main-frame switch, a window switch, a top-level
   navigation."
  [pw-context]
  (some-> (:frame-switch pw-context) (reset! nil))
  (reset! (:active-frame pw-context) nil))

(defn- navigated-since-switch?
  [pw-context page]
  (let [{switched-on :page at :at} (some-> (:frame-switch pw-context) deref)]
    (and (some? switched-on)
         (identical? switched-on page)
         (not= at (some-> (:main-navigations pw-context) deref (get page 0))))))

(defn- current-scope
  "What every ELEMENT lookup goes through: the current Frame when the
   scenario switched into one, else the current page — Page and Frame offer
   the same locator surface. A frame that left with a top-level navigation
   returns the scope to the page (sl-eo0v, as WebDriver does); one removed
   any other way is loud (`:browser/frame-detached`), never a silent
   fallback. Inside a frame the events are pumped first: the navigation
   listener and the detached flag are fed only inside a driver call."
  [pw-context]
  (if-let [f @(:active-frame pw-context)]
    (let [page (current-page pw-context)]
      (pump-events! pw-context)
      (cond
        (not (.isDetached f)) f
        (navigated-since-switch? pw-context page) (do (leave-frame! pw-context) page)
        :else (throw (errors/frame-detached :current-frame nil))))
    (current-page pw-context)))

(defn- frame-atoms
  "The frame state every pw-context carries (sl-zpau, sl-eo0v), and the
   window state beside it (sl-9cjbd): the address rule the current window
   was chosen by, and whether the scenario has chosen a window at all."
  []
  {:active-frame (atom nil) :frame-switch (atom nil) :main-navigations (atom {})
   :window-rule (atom nil) :window-chosen? (atom false)})

(defn- complete-context
  "A pw-context with the atoms every method reads, for a record built from
   an existing Page (`make-playwright-browser`, tests): the given map wins
   where it names them."
  [page pw-context]
  (merge {:current-page (atom page) :last-dialog (atom nil)}
         (frame-atoms)
         pw-context))

;; -----------------------------------------------------------------------------
;; A step beside an open dialog (sl-hlvv, the Chair's option B, 11-25)
;; -----------------------------------------------------------------------------
;;
;; While a JavaScript dialog is open, the page's script world is frozen, and
;; the Playwright calls that take no timeout (Locator.count, Page.evaluate,
;; Page.title, evaluateHandle — the pinned 1.65.0 passes NO_TIMEOUT) never
;; return: a step beside an open alert hung for good. WebDriver answers every
;; command but the alert ones with `unexpected alert open` and, by Chrome's
;; default (measured, sl-qozj item 5), dismisses the alert: dismiss and
;; notify. This backend now does the same, in two halves:
;;
;;   - BEFORE the op: a dialog open on the current page (the listener heard
;;     it) is dismissed, forgotten, and the op fails with
;;     `unexpected-alert-open` without reaching the page.
;;   - DURING the op: while a read runs (or a no-timeout call inside an
;;     action), a dialog that arrives on the page it reads is dismissed BY
;;     THE LISTENER — which unfreezes the call, so it returns — and the op
;;     then fails the same way. The listener runs on the calling thread,
;;     inside the blocked call (measured, 1.65.0: sl-lam0), so the guard is a
;;     dynamic binding and no second thread ever touches the browser.
;;
;; An ACTION's own call is never guarded: a click that opens an alert leaves
;; it open for `should see an alert`, as on WebDriver, where the alert waits
;; for the next command. The alert steps and the window walk are exempt.

(declare open-dialog)

(def call-postures
  "How every IBrowser method of this record meets an open dialog — THE ONE
   PLACE it is said (Tower's C4: the seed of a per-backend manifest of every
   call the framework inserts around a method). Keyed by the op keyword the
   method's `guard` names.

     :read    pre-check (in memory: the listener's last dialog, on the
              current page), then the whole body guarded (`reading`).
              Adds no driver call.
     :action  one pump first (`pump-events!`: a context cookie read, a round
              trip to the Playwright driver that never reaches the page), then
              the pre-check. The action's own call is not guarded; `:guarded`
              names its no-timeout calls that are.
     :exempt  nothing: the alert steps answer the dialog, and W3C's window
              handles / Switch To Window do not handle user prompts.

   `:list-windows/details` is the titles read inside `list-windows` with
   details, which reads every window: its dialog may be on any page."
  {:open-to!               {:posture :action}
   :click!                 {:posture :action :guarded [:stale-check]}
   :doubleclick!           {:posture :action :guarded [:stale-check]}
   :rightclick!            {:posture :action :guarded [:stale-check]}
   :move-to!               {:posture :action :guarded [:stale-check]}
   :drag-to!               {:posture :action :guarded [:pre-count :stale-check]}
   :fill!                  {:posture :action :guarded [:stale-check]}
   :type!                  {:posture :action :guarded [:stale-check]}
   :go-back!               {:posture :action}
   :go-forward!            {:posture :action}
   :refresh!               {:posture :action}
   :scroll-to!             {:posture :action :guarded [:stale-check]}
   :scroll-to-position!    {:posture :action :guarded [:scroll-script]}
   :clear!                 {:posture :action :guarded [:stale-check]}
   :select!                {:posture :action :guarded [:stale-check]}
   :press-key!             {:posture :action}
   :maximize-window!       {:posture :action}
   :set-window-size!       {:posture :action}
   :switch-to-frame!       {:posture :action :guarded [:stale-check]}
   :switch-to-main-frame!  {:posture :action}
   :element-count          {:posture :read}
   :get-text               {:posture :read}
   :get-url                {:posture :read}
   :get-title              {:posture :read}
   :visible?               {:posture :read}
   :get-attribute          {:posture :read}
   :get-value              {:posture :read}
   :enabled?               {:posture :read}
   :query-all              {:posture :read}
   :query-all-pruned       {:posture :read}
   :computed-identity      {:posture :read}
   :list-windows/details   {:posture :read :any-page? true}
   :accept-alert!          {:posture :exempt}
   :dismiss-alert!         {:posture :exempt}
   :get-alert-text         {:posture :exempt}
   :switch-to-next-window! {:posture :exempt}
   :list-windows           {:posture :exempt}
   :switch-to-window!      {:posture :exempt}
   :switch-to-window-at!   {:posture :exempt}})

(def ^:private ^:dynamic *reading*
  "Bound by `reading` while a guarded call runs: `{:page? pred :dismissed
   atom}`. Read by the dialog listener, on the same thread."
  nil)

(defn- dialog-page [d] (try (.page d) (catch Exception _ nil)))

(defn- dialog-text [d] (str (try (.message d) (catch Exception _ ""))))

(defn unexpected-alert-open
  "WebDriver's answer to a command while a user prompt is open, in its shape:
   the W3C code under `[:response :value :error]` and ChromeDriver's text,
   `unexpected alert open: {Alert text : …}`, composed as a boundary error
   like `no-such-alert` (sl-dopi). Not transient: the step fails at once —
   the alert is gone, so polling on would pass on a page the alert left."
  ([op text] (unexpected-alert-open op text nil))
  ([op text cause]
   (let [said (str "{Alert text : " text "}")]
     (errors/driver-failure
      (ex-info (str "unexpected alert open: " said)
               {:type :browser/unexpected-alert-open
                :response {:value {:error "unexpected alert open" :message said :data {:text text}}}}
               cause)
      op nil))))

(defn- dismiss-quietly!
  "Dismiss `d`; one Playwright says is already handled is gone all the same."
  [d]
  (try (.dismiss d) (catch Exception _ nil)))

(defn- on-current-page? [pw-context]
  (let [current (some-> (:current-page pw-context) deref)]
    (fn [page] (and (some? page) (identical? page current)))))

(defn- pre-check!
  "A dialog the listener heard, open on a page `page?` accepts: dismiss it,
   forget it, and fail `op` with it."
  [pw-context op page?]
  (when-let [d (open-dialog pw-context)]
    (when (page? (dialog-page d))
      (dismiss-quietly! d)
      (compare-and-set! (:last-dialog pw-context) d nil)
      (throw (unexpected-alert-open op (dialog-text d))))))

(defn- reading*
  [op page? f]
  (let [dismissed (atom nil)
        v (try
            (binding [*reading* {:page? page? :dismissed dismissed}] (f))
            (catch Exception e
              (if-let [d @dismissed]
                (throw (unexpected-alert-open op (dialog-text d) e))
                (throw e))))]
    (when-let [d @dismissed]
      (throw (unexpected-alert-open op (dialog-text d))))
    v))

(defn- reading
  "Run `f`, a call that must not be left beside a dialog: one that arrives on
   the current page while it runs is dismissed by the listener and `op`
   fails with it. Nested guards each answer for their own call."
  [pw-context op f]
  (reading* op (on-current-page? pw-context) f))

(defn- on-dialog
  "THE dialog listener, one per browser context (sl-zpau), for every factory:
   a `beforeunload` dialog is accepted at once — the page is left, as
   ChromeDriver does and W3C's default for it says (Tower's C1 on sl-hlvv,
   measured: held, it blocked the navigation to Playwright's 30 s timeout
   and the scenario stayed on the old page); a dialog that arrives while a
   guarded call reads its page is dismissed and handed to that call
   (sl-hlvv); any other is kept for the alert steps."
  [pw-context]
  (reify java.util.function.Consumer
    (accept [_ dialog]
      (let [r *reading*]
        (cond
          (= "beforeunload" (try (.type dialog) (catch Exception _ nil)))
          (try (.accept dialog) (catch Exception _ nil))
          (and r ((:page? r) (dialog-page dialog)))
          (do (dismiss-quietly! dialog)
              (reset! (:dismissed r) dialog))
          :else (reset! (:last-dialog pw-context) dialog))))))

(defn- with-dialog-posture
  "Run `f`, the body of op `op`, as `call-postures` says. An op the table
   does not name is met as an action (the pin in dialogs_test keeps the
   table whole)."
  [pw-context op f]
  (let [{:keys [posture any-page?]} (get call-postures op {:posture :action})
        page? (if any-page? some? (on-current-page? pw-context))]
    (case posture
      :exempt (f)
      :action (do (pump-events! pw-context)
                  (pre-check! pw-context op page?)
                  (f))
      :read (do (pre-check! pw-context op page?)
                (reading* op page? f)))))

(defn- connected?
  "Is the handle's node still in its document? A probe that cannot even run
   (the page navigated: the handle's script world is gone) is a no."
  [handle]
  (try
    (true? (.evaluate handle connected-script))
    (catch Exception e
      (if (playwright-exception? e) false (throw e)))))

(defn- act-on
  "Run action `f` on `loc`. A handle is asked first whether its node is
   still in the page; if not, `:browser/stale-member` and `f` never runs.
   Playwright's own pre-action refusal of a node that went in the gap after
   our check (\"not attached\") is the same named error."
  [pw-context op target loc f]
  (if-not (handle? loc)
    (f)
    (do
      ;; no timeout on this probe: guarded like a read (sl-hlvv)
      (when-not (reading pw-context op #(connected? loc))
        (throw (errors/stale-member op target)))
      (try
        (f)
        (catch Exception e
          (if (and (playwright-exception? e)
                   (str/includes? (str (ex-message e)) "not attached"))
            (throw (errors/stale-member op target e))
            (throw e)))))))

(defn- read-from
  "Run read `f` on `loc`. On a handle: read, THEN ask whether the node is
   still in the page; if it is not, the value is discarded and
   `:browser/stale-member` raised — as it is when the read itself threw on
   a node that has gone."
  [op target loc f]
  (if-not (handle? loc)
    (f)
    (let [v (try
              (f)
              (catch Exception e
                (if (and (playwright-exception? e) (not (connected? loc)))
                  (throw (errors/stale-member op target e))
                  (throw e))))]
      (when-not (connected? loc)
        (throw (errors/stale-member op target)))
      v)))

;; -----------------------------------------------------------------------------
;; Typing helpers (sl-cjpk)
;; -----------------------------------------------------------------------------

(def ^:private caret-to-end-script
  "Focus the element and put the caret after its existing text, so an
   append lands where W3C Send Keys would put it: a text control through
   setSelectionRange (types that refuse it, e.g. number/email in some
   engines, keep the engine's own caret), a contenteditable through a
   collapsed selection at its end."
  (str "el => { el.focus();"
       " if (typeof el.setSelectionRange === 'function') {"
       "   try { const n = (el.value || '').length; el.setSelectionRange(n, n); } catch (e) {}"
       " } else if (el.isContentEditable) {"
       "   const s = window.getSelection(); s.selectAllChildren(el); s.collapseToEnd(); } }"))

;; -----------------------------------------------------------------------------
;; Identity read helpers (sl-37b2) — reflective, so the ns compiles without
;; Playwright on the classpath (the lazy-import arrangement above).
;; -----------------------------------------------------------------------------

(defn- aria-role
  "A declared role string → the `AriaRole` enum constant."
  [role]
  (let [cls ^Class (resolve 'com.microsoft.playwright.options.AriaRole)]
    (Enum/valueOf cls (str/upper-case role))))

(defn role-options-class
  "The options class `scope`'s own `getByRole(AriaRole, <options>)` takes:
   `Frame.GetByRoleOptions` on a Frame, `Page.GetByRoleOptions` on a Page.
   They are distinct classes, so a Page's options handed to a Frame cannot
   dispatch — every role read inside a frame errored and was reported
   unverified (sl-y8u0, Warden 0.5.8)."
  ^Class [scope]
  (if (instance? (resolve 'com.microsoft.playwright.Frame) scope)
    (resolve 'com.microsoft.playwright.Frame$GetByRoleOptions)
    (resolve 'com.microsoft.playwright.Page$GetByRoleOptions)))

(defn- get-by-role-options
  "The `getByRole` options for `scope` (a Page or a Frame,
   `role-options-class`) with an exact name when one is declared."
  [scope name]
  (let [cls (role-options-class scope)
        opts (.newInstance (.getConstructor cls (into-array Class [])) (object-array 0))]
    (when name
      (.invoke (.getMethod cls "setName" (into-array Class [String])) opts (object-array [name]))
      (.invoke (.getMethod cls "setExact" (into-array Class [Boolean/TYPE])) opts (object-array [true])))
    opts))

(defn- snapshot-options
  "`Locator.AriaSnapshotOptions` with the bounded identity-read timeout."
  []
  (let [cls ^Class (resolve 'com.microsoft.playwright.Locator$AriaSnapshotOptions)
        opts (.newInstance (.getConstructor cls (into-array Class [])) (object-array 0))]
    (.invoke (.getMethod cls "setTimeout" (into-array Class [Double/TYPE])) opts
             (object-array [bi/snapshot-timeout-ms]))
    opts))

;; -----------------------------------------------------------------------------
;; The step's deadline, per call (sl-k22l)
;; -----------------------------------------------------------------------------

(defn- set-timeout!
  "Set `opts`' timeout (a `Locator$…Options` instance of `cls`) to
   `bp/*op-timeout-ms*` when the step layer has bound one; returns `opts`."
  [^Class cls opts]
  (when-some [ms bp/*op-timeout-ms*]
    (.invoke (.getMethod cls "setTimeout" (into-array Class [Double/TYPE])) opts
             (object-array [(double ms)])))
  opts)

;; sl-17ca (Warden 0.5.8): the two Locator calls below auto-wait like any
;; other, so they take the step's budget too (sl-k22l); bare, a missing
;; element waited Playwright's own 30 s inside a 3 s step. They are
;; called with Locators only (a pruned ElementHandle never waits).

(defn- locator-element-handle
  "`loc.elementHandle()` under the step's per-op budget."
  [loc]
  (if-let [o (when (some? bp/*op-timeout-ms*)
               (let [cls (resolve 'com.microsoft.playwright.Locator$ElementHandleOptions)]
                 (set-timeout! cls (new-options cls))))]
    (.elementHandle loc o)
    (.elementHandle loc)))

(defn- locator-evaluate
  "`loc.evaluate(script)` under the step's per-op budget; an ElementHandle
   is evaluated as is (its evaluate does not wait)."
  [loc ^String script]
  (if-let [o (when (and (some? bp/*op-timeout-ms*) (not (handle? loc)))
               (let [cls (resolve 'com.microsoft.playwright.Locator$EvaluateOptions)]
                 (set-timeout! cls (new-options cls))))]
    (.evaluate loc script nil o)
    (.evaluate loc script)))

(defn- timed-options
  "`receiver`'s own `<kind>` options instance (`options-class` — a Locator's
   or an ElementHandle's, sl-pbrc) carrying the
   step's per-op budget (`bp/*op-timeout-ms*`, bound by the step layer to
   the oracle attempt's remaining deadline or the action's resolved
   deadline), or nil when nothing is bound — the op is then called without
   options and Playwright's own default applies (the REPL, a bare adapter
   call). Every auto-waiting call below goes through this, so the
   driver's wait is the step's poll and never outlives its deadline: before
   sl-k22l a typed read on an absent element stalled 30 s inside a 3 s
   step. Reflective like its neighbours: this namespace compiles without
   Playwright on the classpath."
  [receiver kind]
  (when (some? bp/*op-timeout-ms*)
    (let [cls (options-class receiver kind)]
      (set-timeout! cls (new-options cls)))))

(defn- hover!
  "Hover `loc` (a Locator or an ElementHandle) under the step's budget."
  [loc]
  (if-let [o (timed-options loc "HoverOptions")] (.hover loc o) (.hover loc)))

(defn- drag-by-hand!
  "Drag `from` onto `to` when either end is an ElementHandle, which has no
   `dragTo` (sl-pbrc): hover the source, press, hover the target TWICE —
   Playwright's own guidance for a manual drag, the second move is what
   makes `dragover` fire in every engine — release. The same sequence
   `Locator.dragTo` runs internally. The release is in a `finally`: a hover
   that throws mid-drag must not leave the button held for the next step."
  [page from to]
  (let [mouse (.mouse page)]
    (hover! from)
    (.down mouse)
    (try
      (hover! to)
      (hover! to)
      (finally
        (.up mouse)))))

;; -----------------------------------------------------------------------------
;; The :current hop: one count, then members by position (sl-x7rw)
;; -----------------------------------------------------------------------------

(defn register-prune-engine!
  "Register the pruning selector engine on the Playwright instance `pw` when
   `members` is :current; → true when it did. Only under :current — which is
   the default, so that is every default launch and attach; a :found browser
   registers nothing.

   WHEN it runs depends on where the context comes from (sl-xfmn; read from
   the pinned 1.65.0 client): a registration is sent to the contexts that
   exist at that moment, and kept in a list that only `newContext` and
   `launchPersistentContext` send. So a LAUNCH registers before the browser
   exists (its context is made by `newContext` and takes the list), and a CDP
   ATTACH registers after `connectOverCDP` (the costume's default context
   was made by the connect, which sends no engines; registering first left
   it without one, and every member failed at use).

   The engine then answers on every page of that context (tabs the page
   opens, iframes) and survives navigation; it cannot be unregistered, and a
   second registration on the same instance throws — this is called once
   per launch or attach, on a fresh instance."
  [pw members]
  (if (= :current members)
    (do (.register (.selectors pw) ^String prune/engine-name ^String prune/playwright-engine)
        true)
    false))

(defn- current-count!
  "THE :current CALL-COUNT SEAM: the one browser call of a :current hop.
   Runs the count script on the scope (a Locator: Playwright resolves it, waiting
   inside the step's budget, and hands the element to the script; or the
   page at document scope) and returns the script's result map — `{count n}`
   or `{error …}`."
  [page scope candidate-json boundaries-json]
  (let [arg (java.util.Arrays/asList (object-array [candidate-json boundaries-json]))]
    (if (target/el-target? scope)
      (let [loc (:el scope)]
        (if-let [o (timed-options loc "EvaluateOptions")]
          (.evaluate loc ^String prune/playwright-count-script arg o)
          (.evaluate loc ^String prune/playwright-count-script arg)))
      (.evaluate page ^String prune/playwright-count-script-for-document arg))))

(defn- no-such-alert
  "The absence WebDriver answers an alert command with when none is open,
   in the shape every reader keys on: the W3C code under
   `[:response :value :error]` (sl-dopi; stepdefs' `no-alert-answer?`),
   composed as a boundary error."
  [op]
  ;; Composed at the boundary like a driver's own answer (the boundary
  ;; guard's contract): the W3C code rides `[:response :value :error]`, the
  ;; type stays ours, so the costume layer's dead-session check (which keys
  ;; on etaoin's types) never reads it as a lost session.
  (errors/driver-failure
   (ex-info "no such alert: no dialog is open"
            {:type :browser/no-such-alert
             :response {:value {:error "no such alert" :message "no dialog is open"}}})
   op nil))

(defn- open-dialog
  "The dialog the context listener heard, while it can still be answered,
   else nil. A dialog whose page has closed died with it: it is forgotten
   here, so it cannot satisfy a later `should see an alert` (sl-dopi)."
  [pw-context]
  (when-let [d @(:last-dialog pw-context)]
    (let [page (try (.page d) (catch Exception _ nil))]
      (if (and page (.isClosed page))
        (do (compare-and-set! (:last-dialog pw-context) d nil) nil)
        d))))

(defn- handle-dialog!
  "Accept or dismiss (`f`) the open dialog and forget it. None open: the
   W3C `no such alert` (sl-dopi) — before, the action passed having done
   nothing. A dialog Playwright says is already handled is forgotten and
   reads as none."
  [pw-context op f]
  (let [d (open-dialog pw-context)]
    (when-not d (throw (no-such-alert op)))
    (try
      (f d)
      (catch Exception e
        (if (re-find #"(?i)already handled" (str (ex-message e)))
          (do (compare-and-set! (:last-dialog pw-context) d nil)
              (throw (no-such-alert op)))
          (throw e))))
    (compare-and-set! (:last-dialog pw-context) d nil)
    nil))

(def ^:private visible-text-resource "shiftlefter/atoms/get-visible-text.js")

(defn visible-text-atom
  "WebDriver's own visible-text routine (sl-xdkx): Selenium's compiled
   `bot.dom.getVisibleText`, the Get Element Text atom ChromeDriver and
   geckodriver run, vendored unedited at `visible-text-resource` (Apache
   2.0, licence beside it). Answers the function source with the licence
   header stripped: a `function(){...}` that reads its first argument, the
   element. Read once from the classpath and kept. Running it sets one
   global on the page's window, `se_exportedFunctionSymbol`, as the atom
   does under WebDriver."
  []
  (let [src (slurp (or (io/resource visible-text-resource)
                       (throw (ex-info (str "missing resource " visible-text-resource)
                                       {:type :adapter/missing-resource :path visible-text-resource}))))
        end (str/index-of src "*/\n")
        f (when end (subs src (+ end 3)))]
    (when-not (and f (str/starts-with? f "function(){"))
      (throw (ex-info (str visible-text-resource " is not a header comment then a function")
                      {:type :adapter/invalid-resource :path visible-text-resource})))
    f))

(def ^:private visible-text-script (delay (visible-text-atom)))

(defn- unknown-members
  "The error for a `:members` mode this browser does not know (sl-74hq)."
  [members]
  (ex-info (str "Unknown :members value " (pr-str members)
                " — must be :current (default) or :found")
           {:type :adapter/invalid-config :adapter :playwright
            :key :members :value members}))

(defn- current-prune
  "The :current hop. One call says how many members there are; the members
   are then that many Locators — `.nth(i)` of ONE collection Locator whose
   selector is the pruning engine's — and none of them is resolved here.
   Each is found again, pruned again, every time it is used.

   The NUMBER of members is fixed when the hop runs: a list that grows
   afterwards is not seen by a `[*]` already taken, and one that shrinks
   leaves its last members absent (the use waits, then reports absence)."
  [page pw-context scope candidate-json boundaries-json]
  (when-not (:prune-engine? pw-context)
    (throw (ex-info (str ":members :current needs a browser launched by ShiftLefter with :members :current: "
                         "the \"" prune/engine-name "\" selector engine is registered at launch, "
                         "and this browser was not launched that way")
                    {:type :browser/prune-engine-missing
                     :location "PlaywrightBrowser/query-all-pruned"})))
  (let [r (current-count! page scope candidate-json boundaries-json)]
    (when-let [err (prune/error-of r)]
      (throw (prune/locator-invalid err "PlaywrightBrowser/query-all-pruned")))
    (let [sel (prune/engine-selector candidate-json boundaries-json)
          coll (if (target/el-target? scope)
                 (.locator (:el scope) ^String sel)
                 (.locator page ^String sel))]
      (mapv (fn [i] {:el (.nth coll (int i))})
            (range (long (or (get r "count") (get r :count) 0)))))))

;; -----------------------------------------------------------------------------
;; The console buffer (sl-lam0)
;; -----------------------------------------------------------------------------

;; Playwright has no browser-side console log to read back: a console
;; message is an EVENT, handed to a listener when it fires. So the listener
;; is attached when the session is born — always, whatever the capture
;; policy; the adapter factory never sees the policy — and writes into a
;; buffer of OURS, which `drain-console!` empties at capture moments.
;;
;; Which thread: the Java library is single-threaded by design. It reads the
;; driver's messages only inside a Playwright call, on the thread making
;; that call, and runs listeners there, synchronously (measured, 1.65.0: the
;; listener's thread is the caller's). Two consequences:
;;   - the buffer is only ever written by the thread driving this browser.
;;     It is an atom anyway — `swap!` and `swap-vals!` are atomic — so a
;;     drain from another thread could not tear it either;
;;   - a message logged AFTER the last Playwright call sits undelivered in
;;     the pipe until the next call, however long one waits (measured: 800
;;     ms of sleep, `Page.url()` and `BrowserContext.pages()` — both answered
;;     locally — deliver nothing; `Page.title()` does). Hence the round trip
;;     at the top of `drain-console!`.

(def console-buffer-cap
  "How many messages one browser's buffer holds. A count, not bytes. Past
   it the OLDEST message falls off and is counted: the lines nearest a
   failure are the evidence. A browser that is never drained (the denials
   matrix's) therefore holds at most this many."
  1000)

(defn new-console-buffer []
  (atom {:entries clojure.lang.PersistentQueue/EMPTY :dropped 0}))

(defn buffer-console-entry!
  "Append `entry` to `buffer`; past `cap` drop the oldest and count it."
  ([buffer entry] (buffer-console-entry! buffer entry console-buffer-cap))
  ([buffer entry cap]
   (swap! buffer (fn [{:keys [entries dropped]}]
                   (let [es (conj entries entry)]
                     (if (< cap (count es))
                       {:entries (pop es) :dropped (inc dropped)}
                       {:entries es :dropped dropped}))))
   nil))

(defn drain-console-buffer!
  "Empty `buffer` (nil → nothing buffered). → {:entries [...] :dropped n},
   oldest first; returns-and-clears, so two drains never share a line."
  [buffer]
  (if-not buffer
    {:entries [] :dropped 0}
    (let [[old _] (swap-vals! buffer (constantly {:entries clojure.lang.PersistentQueue/EMPTY :dropped 0}))]
      {:entries (vec (:entries old)) :dropped (:dropped old)})))

(defn- consumer
  "A java.util.function.Consumer running `f`, which must never throw into
   Playwright's dispatch — a listener can fire while the browser is closing."
  [f]
  (reify java.util.function.Consumer
    (accept [_ x] (try (f x) (catch Throwable _ nil)))))

(defn- attach-console-listeners!
  "Listen on the CONTEXT, not the page, so a tab the application opens is
   heard too. Only plain data is copied out of the event: no Playwright
   object outlives the callback."
  [context buffer]
  (.onConsoleMessage context
                     (consumer (fn [m]
                                 (buffer-console-entry!
                                  buffer {:kind :console
                                          :level (.type m)
                                          :location (.location m)
                                          :text (.text m)}))))
  ;; An uncaught exception in the page.
  (.onWebError context
               (consumer (fn [e]
                           (buffer-console-entry!
                            buffer {:kind :page-error :text (.error e)})))))

;; -----------------------------------------------------------------------------
;; PlaywrightBrowser Implementation
;; -----------------------------------------------------------------------------

;; The adapter boundary (sl-u5gg): every IBrowser method body runs inside
;; errors/at-boundary, so no driver-shaped exception (slingshot throw+ map,
;; :driver launch config, chromedriver native frames — or a PlaywrightException
;; with its call log) ever leaves this namespace. The composed error keeps the
;; driver's :type and W3C answer (every predicate downstream still reads them),
;; names the op and the target, and carries the FULL original under :raw.
(def ^:private option-disabled-js
  ;; sl-vjit: the option selectOption(String) would pick (value or label
  ;; equal to `t`) is disabled — itself, its optgroup or the select. No such
  ;; option: false, and selectOption answers as before.
  "(s, t) => { const o = [...s.options].find(o => o.value === t || o.label === t);
     if (!o) return false; const g = o.parentElement;
     return !!(o.disabled || (g && g.tagName === 'OPTGROUP' && g.disabled) || s.disabled); }")

(defn- option-disabled?
  "Whether the option `text` names on select `loc` (a Locator or an
   ElementHandle) is disabled (sl-vjit). One evaluate, under the step's
   budget on a Locator."
  [loc text]
  (boolean
   (if (handle? loc)
     (.evaluate loc ^String option-disabled-js text)
     (if-let [o (timed-options loc "EvaluateOptions")]
       (.evaluate loc ^String option-disabled-js text o)
       (.evaluate loc ^String option-disabled-js text)))))

(defn- page-closed-under
  "Run `f`; when Playwright says \"Target page, context or browser has been
   closed\" while the browser is still connected and the current page is
   closed, throw `:browser/window-closed` (with the way out) instead: the
   page closed, not the browser (sl-iq8l)."
  [pw-context op target f]
  (try
    (f)
    (catch Exception e
      (if (and (str/includes? (str (ex-message e)) "Target page, context or browser has been closed")
               (try (.isConnected (:browser pw-context)) (catch Exception _ false))
               (try (.isClosed @(:current-page pw-context)) (catch Exception _ false)))
        (throw (errors/window-closed op target))
        (throw e)))))

(defmacro ^:private guard
  "`(guard :click! locator body…)` — body under the adapter boundary for `op`
   on `target`. Used inside `PlaywrightBrowser`, whose `pw-context` field it
   reads: a closed current page reads as a closed window (`page-closed-under`),
   and an open dialog is met as the op's posture says (`call-postures`,
   sl-hlvv)."
  [op target & body]
  `(errors/at-boundary ~op ~target
                       (fn [] (page-closed-under ~'pw-context ~op ~target
                                                 (fn [] (with-dialog-posture ~'pw-context ~op (fn [] ~@body)))))))

(defrecord PlaywrightBrowser [first-page pw-context]
  bp/IBrowser

  ;; --- Kernel Operations ---

  (open-to! [this url]
    (guard :open-to! url
      (.navigate (current-page pw-context) ^String url)
      this))

  ;; Every auto-waiting Locator call takes the step's per-op budget when one
  ;; is bound (sl-k22l, `timed-options`); without options Playwright's own
  ;; default applies, as before.
  (click! [this locator]
    (guard :click! locator
      (let [loc (->loc (current-scope pw-context) locator)]
        (act-on pw-context :click! locator loc
                #(if-let [o (timed-options loc "ClickOptions")] (.click loc o) (.click loc))))
      this))

  (doubleclick! [this locator]
    (guard :doubleclick! locator
      (let [loc (->loc (current-scope pw-context) locator)]
        (act-on pw-context :doubleclick! locator loc
                #(if-let [o (timed-options loc "DblclickOptions")] (.dblclick loc o) (.dblclick loc))))
      this))

  (rightclick! [this locator]
    (guard :rightclick! locator
      (let [loc (->loc (current-scope pw-context) locator)]
        (act-on pw-context :rightclick! locator loc
                #(.click loc (set-timeout! (options-class loc "ClickOptions")
                                           (make-right-click-options loc)))))
      this))

  (move-to! [this locator]
    (guard :move-to! locator
      (let [loc (->loc (current-scope pw-context) locator)]
        (act-on pw-context :move-to! locator loc #(hover! loc)))
      this))

  (drag-to! [this from-locator to-locator]
    (guard :drag-to! from-locator
      (let [from (->loc (current-scope pw-context) from-locator)
            to (->loc (current-scope pw-context) to-locator)]
        ;; sl-innr: Playwright's own strict-mode refusal names neither end
        ;; (the guard's target is `from`), so each Locator end is counted
        ;; first — non-waiting, the drag path only — and two matches refuse
        ;; for THAT end, as WebDriver's lookup does
        (doseq [[l loc] [[from-locator from] [to-locator to]]
                :when (not (handle? loc))
                :let [n (reading pw-context :drag-to! #(locator-count loc))]
                :when (> n 1)]
          (throw (errors/ambiguous-target :drag-to! l n)))
        (cond
          ;; ElementHandle has no dragTo (sl-pbrc). Both ends are asked
          ;; BEFORE the mouse goes down (sl-g42r): a drag is several mouse
          ;; events, so a stale end must be found out before the first one,
          ;; and nothing after it is ever reported as stale.
          (or (handle? from) (handle? to))
          (do (when (and (handle? from) (not (reading pw-context :drag-to! #(connected? from))))
                (throw (errors/stale-member :drag-to! from-locator)))
              (when (and (handle? to) (not (reading pw-context :drag-to! #(connected? to))))
                (throw (errors/stale-member :drag-to! to-locator)))
              (drag-by-hand! (current-page pw-context) from to))
          :else (if-let [o (timed-options from "DragToOptions")]
                  (.dragTo from to o)
                  (.dragTo from to))))
      this))

  (fill! [this locator text]
    (guard :fill! locator
      ;; REPLACE (sl-cjpk): Locator.fill sets the value and fires one input
      ;; event — Playwright's own replace semantics, unchanged.
      (let [loc (->loc (current-scope pw-context) locator)]
        (act-on pw-context :fill! locator loc
                #(if-let [o (timed-options loc "FillOptions")] (.fill loc ^String text o) (.fill loc ^String text))))
      this))

  (type! [this locator text]
    (guard :type! locator
      ;; APPEND (sl-cjpk): pressSequentially, no delay — one keydown/keypress/
      ;; input/keyup per character. W3C Send Keys puts the caret at the END of
      ;; the existing text by spec; Playwright only focuses, and Chromium's
      ;; focus() leaves a textarea's caret at the START (found live: the
      ;; keystrokes landed in front of the old text). So: focus and move the
      ;; caret to the end first, then press — the same resulting value as the
      ;; WebDriver backend.
      ;; A pruned ElementHandle has no pressSequentially (sl-pbrc); its own
      ;; `type` is the same thing under its older name — one key event set
      ;; per character (deprecated upstream in favour of the Locator method,
      ;; still present in 1.65.0).
      (let [loc (->loc (current-scope pw-context) locator)
            handle (handle? loc)
            cls (options-class loc (if handle "TypeOptions" "PressSequentiallyOptions"))
            opts (new-options cls)]
        (.invoke (.getMethod cls "setDelay" (into-array Class [Double/TYPE])) opts (object-array [0.0]))
        (set-timeout! cls opts)
        (act-on pw-context :type! locator loc
                #(do (locator-evaluate loc caret-to-end-script)
                     (if handle
                       (.type loc ^String text opts)
                       (.pressSequentially loc ^String text opts)))))
      this))

  (element-count [_this locator]
    (guard :element-count locator
      ;; A pruned ElementHandle (sl-pbrc) IS one node, counted as found, not
      ;; re-queried: 1 — unless the page has since dropped it, which is the
      ;; named stale error (sl-g42r), never a 1 for a node that is gone.
      (let [loc (->loc (current-scope pw-context) locator)]
        (read-from :element-count locator loc
                   #(if (handle? loc) 1 (.count loc))))))

  ;; --- Query Operations ---

  (get-text [_this locator]
    (guard :get-text locator
      ;; sl-xdkx: WebDriver's own visible-text routine, the atom
      ;; ChromeDriver's Get Element Text runs, evaluated on the element.
      ;; Before: innerText behind a checkVisibility pre-check (sl-8mfn,
      ;; sl-8d30), which read SVG text and a visible child of a
      ;; visibility:hidden parent as "" where WebDriver reads the text.
      (let [loc (->loc (current-scope pw-context) locator)]
        ;; ElementHandle reads take no options and do not wait: the node is
        ;; already in hand (sl-pbrc). Same for get-attribute and enabled?.
        (read-from :get-text locator loc
                   #(str (locator-evaluate loc @visible-text-script))))))

  ;; sl-rl57: `Page.url()` is local to the client — pump the driver's pending
  ;; events first, or an address moved by the page itself (pushState after a
  ;; click) stays stale for as long as nothing else reaches the driver.
  ;; sl-ft8d: and that round trip is the proof the browser is there — its
  ;; throw is this read's, so a dead transport is UNOBSERVED, never the
  ;; last-known address.
  (get-url [_this]
    (guard :get-url nil
      (round-trip! pw-context)
      (.url (current-page pw-context))))

  (get-title [_this]
    (guard :get-title nil
      (.title (current-page pw-context))))

  (visible? [_this locator]
    (guard :visible? locator
      ;; A stale snapshot member is not "not visible": it is gone, and the
      ;; question is asked again of the page as it is (sl-g42r).
      (let [loc (->loc (current-scope pw-context) locator)]
        (read-from :visible? locator loc #(.isVisible loc)))))

  ;; --- Navigation ---

  (go-back! [this]
    (guard :go-back! nil
      (.goBack (current-page pw-context))
      this))

  (go-forward! [this]
    (guard :go-forward! nil
      (.goForward (current-page pw-context))
      this))

  (refresh! [this]
    (guard :refresh! nil
      (.reload (current-page pw-context))
      this))

  ;; --- Scrolling ---

  (scroll-to! [this locator]
    (guard :scroll-to! locator
      (let [loc (->loc (current-scope pw-context) locator)]
        (act-on pw-context :scroll-to! locator loc
                #(if-let [o (timed-options loc "ScrollIntoViewIfNeededOptions")]
                   (.scrollIntoViewIfNeeded loc o)
                   (.scrollIntoViewIfNeeded loc))))
      this))

  (scroll-to-position! [this position]
    (guard :scroll-to-position! position
      ;; Page.evaluate takes no timeout (sl-hlvv): guarded like a read
      (let [scope (current-scope pw-context)]
        (reading pw-context :scroll-to-position!
                 #(case position
                    :top (.evaluate scope "window.scrollTo(0, 0)")
                    :bottom (.evaluate scope "window.scrollTo(0, document.body.scrollHeight)"))))
      this))

  ;; --- Form Operations ---

  (clear! [this locator]
    (guard :clear! locator
      (let [loc (->loc (current-scope pw-context) locator)]
        (act-on pw-context :clear! locator loc
                #(cond
                   ;; ElementHandle has no clear; fill "" is what Locator.clear
                   ;; is (sl-pbrc).
                   (handle? loc) (if-let [o (timed-options loc "FillOptions")] (.fill loc "" o) (.fill loc ""))
                   :else (if-let [o (timed-options loc "ClearOptions")] (.clear loc o) (.clear loc)))))
      this))

  (select! [this locator text]
    (guard :select! locator
      (let [loc (->loc (current-scope pw-context) locator)]
        (act-on pw-context :select! locator loc
                #(do
                   ;; sl-vjit (J1): a disabled option fails at once, as on
                   ;; WebDriver — Playwright waited it out to a timeout.
                   (when (option-disabled? loc text)
                     (throw (errors/option-disabled :select! locator text)))
                   (if-let [o (timed-options loc "SelectOptionOptions")]
                     (.selectOption loc ^String text o)
                     (.selectOption loc ^String text)))))
      this))

  (press-key! [this key-str]
    (guard :press-key! key-str
      ;; sl-oyyy: page.keyboard().press dispatches to the focused element, or
      ;; to <body> when nothing is focused — the W3C fill-active semantics the
      ;; WebDriver backend has. The old `*:focus` locator matched nothing when
      ;; nothing was focused and auto-waited into a slow TimeoutError, so a
      ;; shortcut pressed before any click passed on WebDriver and timed out
      ;; here.
      (.press (.keyboard (current-page pw-context)) ^String (pw-keys/translate-key-string key-str))
      this))

  ;; --- Element Queries ---

  (get-attribute [_this locator attribute]
    (guard :get-attribute locator
      (let [loc (->loc (current-scope pw-context) locator)]
        (read-from :get-attribute locator loc
                   #(if-let [o (when-not (handle? loc) (timed-options loc "GetAttributeOptions"))]
                      (.getAttribute loc ^String attribute o)
                      (.getAttribute loc ^String attribute))))))

  (get-value [_this locator]
    (guard :get-value locator
      (let [loc (->loc (current-scope pw-context) locator)]
        ;; No options on a handle, like the other reads. Not only tidiness:
        ;; Playwright 1.65.0's ElementHandle.inputValue(options) fails with
        ;; "Internal error: timeout must be passed explicitly" whatever the
        ;; options hold (found at the sl-h1gl re-pin; 1.50.0 accepted them).
        (read-from :get-value locator loc
                   #(if-let [o (when-not (handle? loc) (timed-options loc "InputValueOptions"))]
                      (.inputValue loc o)
                      (.inputValue loc))))))

  (enabled? [_this locator]
    (guard :enabled? locator
      ;; sl-agwn: Locator.isEnabled auto-waits for a match and times out
      ;; slowly (unclassified) when there is none. Check presence first,
      ;; non-waiting, and throw the same not-found the WebDriver backend
      ;; throws — retryable by the step loop, never a false. A pruned
      ;; ElementHandle is present by construction.
      (let [loc (->loc (current-scope pw-context) locator)
            locator? (.isInstance ^Class (resolve 'com.microsoft.playwright.Locator) loc)]
        (when (and locator? (zero? (.count loc)))
          (throw (ex-info (str "no such element: " (pr-str (:q locator)))
                          {:type :browser/no-such-element
                           :response {:value {:error "no such element"}}
                           :locator locator})))
        (read-from :enabled? locator loc
                   #(if-let [o (when locator? (timed-options loc "IsEnabledOptions"))] (.isEnabled loc o) (.isEnabled loc))))))

  ;; --- Alerts ---
  ;; Playwright uses event-driven dialogs. We store the last dialog
  ;; in the pw-context atom for synchronous access. sl-fgh0: the
  ;; `onDialog` listener that fills the atom runs only inside a call that
  ;; reaches the driver, so each read pumps first — a dialog the page
  ;; raised from a timer after the last call is otherwise invisible to
  ;; `should see an alert`, however long it polls.

  ;; sl-dopi (Warden 0.5.8): an action with no dialog open fails as
  ;; WebDriver's does (`no such alert`), and a dialog whose page has closed
  ;; is none (`open-dialog`).

  (accept-alert! [this]
    (guard :accept-alert! nil
      (pump-events! pw-context)
      (handle-dialog! pw-context :accept-alert! #(.accept %))
      this))

  (dismiss-alert! [this]
    (guard :dismiss-alert! nil
      (pump-events! pw-context)
      (handle-dialog! pw-context :dismiss-alert! #(.dismiss %))
      this))

  (get-alert-text [_this]
    (guard :get-alert-text nil
      (pump-events! pw-context)
      (when-let [dialog (open-dialog pw-context)]
        (.message dialog))))

  ;; --- Window Management ---

  (maximize-window! [this]
    (guard :maximize-window! nil
      ;; Playwright doesn't have maximize — set large viewport
      (.setViewportSize (current-page pw-context) 1920 1080)
      this))

  (set-window-size! [this width height]
    (guard :set-window-size! width
      (.setViewportSize (current-page pw-context) (int width) (int height))
      this))

  ;; sl-zpau: next is defined once for every backend (protocol.clj
  ;; `next-window-handle`) over the two operations below. Works from a
  ;; closed current window — it is the recovery — so it reads the atom
  ;; raw, never through `current-page`.
  (switch-to-next-window! [this]
    (guard :switch-to-next-window! nil
      (bp/go-to-next-window! this)))

  ;; --- Windows as values (sl-zpau) ---

  (list-windows [this] (bp/list-windows this {}))

  (list-windows [_this {:keys [details?]}]
    (guard :list-windows nil
      ;; `BrowserContext.pages()` is a field read: pump first, or a window
      ;; the page opened from a timer is not listed. Creation order. A
      ;; closed current page is no longer listed, so no entry is current.
      (let [context (context-of pw-context)
            current @(:current-page pw-context)]
        (pump-events! pw-context)
        (if details?
          ;; every window's title is read in its page (sl-hlvv): a dialog
          ;; open on ANY of them is dismissed and reported, as WebDriver's
          ;; walk to that window would
          (with-dialog-posture pw-context :list-windows/details
            (fn []
              (mapv (fn [p] {:handle p :current? (identical? p current) :url (.url p) :title (.title p)})
                    (.pages context))))
          (mapv (fn [p] {:handle p :current? (identical? p current)})
                (.pages context))))))

  (switch-to-window! [this handle]
    (guard :switch-to-window! nil
      (let [context (context-of pw-context)
            _ (pump-events! pw-context)
            pages (vec (.pages context))
            target (some #(when (identical? % handle) %) pages)]
        (when-not target
          (throw (errors/no-such-window :switch-to-window! (count pages))))
        (reset! (:current-page pw-context) target)
        ;; sl-9cjbd: chosen by handle, so no address rule is remembered.
        (window-chosen! pw-context nil)
        ;; A window switch resets the frame to the top, as WebDriver does.
        (leave-frame! pw-context)
        (.bringToFront target))
      this))

  ;; sl-9cjbd: one attempt, the step waits. Addresses are `Page.url()`,
  ;; answered locally after the pump: no title is read, so no page's script
  ;; world is entered and no dialog is met. Works from a closed current
  ;; window, like the two above. The rule is remembered for `current-page`.
  (switch-to-window-at! [this rule]
    (guard :switch-to-window-at! nil
      (let [context (context-of pw-context)
            _ (pump-events! pw-context)
            pages (vec (.pages context))
            addresses (mapv #(.url %) pages)
            fits (filterv #(bp/window-rule-fits? rule (.url %)) pages)]
        (case (count fits)
          0 (throw (errors/no-window-matches :switch-to-window-at! rule addresses))
          1 (let [target (first fits)]
              (reset! (:current-page pw-context) target)
              (window-chosen! pw-context rule)
              (leave-frame! pw-context)
              (.bringToFront target))
          (throw (errors/several-windows-match :switch-to-window-at! rule addresses
                                               (mapv #(.url %) fits)))))
      this))

  ;; --- Frames ---

  ;; sl-zpau: the frame element is looked up through the CURRENT scope, so
  ;; a switch made inside a frame goes one level deeper, as WebDriver's
  ;; does; the child Frame then becomes what every element lookup goes
  ;; through (`current-scope`). A pruned member already IS the element
  ;; handle (sl-pbrc).
  (switch-to-frame! [this locator]
    (guard :switch-to-frame! locator
      (let [loc (->loc (current-scope pw-context) locator)
            frame (act-on pw-context :switch-to-frame! locator loc
                          #(.contentFrame (if (handle? loc) loc (locator-element-handle loc))))]
        (when (nil? frame)
          (throw (ex-info (str "switch-to-frame! " (pr-str (:q locator)) " — the element is not a frame")
                          {:type :browser/not-a-frame :op :switch-to-frame! :target locator :boundary true})))
        ;; sl-eo0v: noted against the page's top-level navigations
        (enter-frame! pw-context (current-page pw-context) frame))
      this))

  (switch-to-main-frame! [this]
    (guard :switch-to-main-frame! nil
      (leave-frame! pw-context)
      this))

  ;; --- Element Handles & Scoped Find (0.4.6) ---

  (query-all [_this scope locator]
    (guard :query-all scope
      (target/check-query-all-args! scope locator)
      (if (and (target/el-target? scope) (prune/xpath-locator? locator))
        ;; sl-gojo (Warden 0.5.8): one rule on both backends — an XPath
        ;; inside an element scope keeps only elements inside it. Playwright's
        ;; own engine prefixes `.` to a LEADING `/` only, so `(//x)[1]` and
        ;; `../x` reached outside the scope. The prune kernel with no
        ;; boundaries is the in-scope filter, in the browser's members mode;
        ;; still one round trip, and the same handle shapes as a pruned hop.
        (let [[cand bs] (prune/script-args locator [])]
          (case (get pw-context :members :found)
            :found (found-prune! (current-scope pw-context) (scope->element-handle scope) cand bs)
            :current (current-prune (current-scope pw-context) pw-context scope cand bs)
            (throw (unknown-members (get pw-context :members)))))
      (let [sel (resolve-playwright-selector locator)]
        (if (target/el-target? scope)
          (let [el (:el scope)
                eh-class ^Class (resolve 'com.microsoft.playwright.ElementHandle)]
            (if (and eh-class (.isInstance eh-class el))
              ;; Inside a :found pruned chain (sl-tnx) the scope is an
              ;; ElementHandle snapshot — it has no .locator, so descend with
              ;; querySelectorAll; results stay snapshot-typed for the rest of
              ;; the chain (found live by the playwright e2e variants: the
              ;; rating-region descent inside a pruned card).
              ;; A removed scope still answers querySelectorAll, with its
              ;; own removed children (sl-g42r): a count step would count
              ;; them. Asked after, like every read.
              (read-from :query-all scope el
                         #(mapv (fn [e] {:el e}) (.querySelectorAll el sel)))
              (mapv (fn [l] {:el l}) (.all (.locator el sel)))))
          (mapv (fn [l] {:el l}) (.all (.locator (current-scope pw-context) sel))))))))

  (query-all-pruned [this scope locator boundaries]
    (guard :query-all-pruned scope
      (target/check-query-all-args! scope locator)
      (if (prune/blank-boundaries? boundaries)
        ;; No boundaries → native query-all in BOTH modes (Locators, unchanged;
        ;; nothing to prune — acceptance #5's non-pruned invariant).
        (bp/query-all this scope locator)
        (let [[cand bs] (prune/script-args locator boundaries)]
          ;; A record that names no mode was not built by
          ;; `launch-playwright-browser` (which always names one), so it has
          ;; no engine either: :found is the mode that needs nothing
          ;; registered.
          (case (get pw-context :members :found)
            ;; :found (sl-tnx): one fused round trip per hop, matching
            ;; the etaoin path. Results are ElementHandle SNAPSHOTS (§8
            ;; point-in-time) — staleness contract in INSTALL-TIERS.
            :found
            (found-prune! (current-scope pw-context) (scope->element-handle scope) cand bs)
            ;; :current (the default, sl-x7rw): also one round trip per hop. Results
            ;; are Locators BY POSITION among the survivors, resolved by the
            ;; registered pruning engine at each use. Same locator kinds and
            ;; the same kernel as :found, so a feature resolves the same
            ;; under either mode.
            :current
            (current-prune (current-scope pw-context) pw-context scope cand bs)
            ;; sl-74hq: config loading refuses any other value at planning;
            ;; a record built by hand is told so by name, not by a bare
            ;; "No matching clause".
            (throw (unknown-members (get pw-context :members))))))))

  ;; --- Identity Read (0.5.8, sl-37b2) ---

  (computed-identity [_this target declared]
    (guard :computed-identity target
      ;; Playwright's own role engine: `loc.and(getByRole(role, name exact))
      ;; .count()` confirms in one non-waiting call; `loc.count()` splits absent
      ;; from drifted; `ariaSnapshot` (bounded timeout) names what is there,
      ;; drift path only. A pruned ElementHandle (sl-tnx :found) has no Locator
      ;; API, so it reports unverified rather than running a script of ours.
      (let [loc (->loc (current-scope pw-context) target)
            locator? (.isInstance ^Class (resolve 'com.microsoft.playwright.Locator) loc)
            ;; sl-t0h4: two matches is the author's error, not a read of the
            ;; first — refused before any read, as WebDriver's lookup does
            ;; (non-waiting; a handle is one element by construction)
            n (when locator? (locator-count loc))]
        (when (and n (> n 1))
          (throw (errors/ambiguous-target :computed-identity target n)))
        (bi/playwright-read
         {:role-count (when (and locator? (:role declared))
                        (fn [] (let [scope (current-scope pw-context)]
                                 (.count (.and loc (.getByRole scope (aria-role (:role declared))
                                                               (get-by-role-options scope (:name declared))))))))
          :count (fn [] (if locator? (.count loc) (if (nil? loc) 0 1)))
          :snapshot? locator?
          :snapshot (fn [] (.ariaSnapshot (.first loc) (snapshot-options)))}
         declared)))))

  ;; -----------------------------------------------------------------------------
  ;; Factory
  ;; -----------------------------------------------------------------------------

;; -----------------------------------------------------------------------------
;; The first-run browser download, announced (sl-czeu)
;; -----------------------------------------------------------------------------
;;
;; `Playwright.create()` downloads the pinned version's browser builds
;; (Chromium, the headless shell, Firefox, WebKit, FFmpeg — about 1.2 GB) on
;; the first launch after an install or a re-pin, and under `sl run` not one
;; line said so: the run looked hung before its first scenario. The driver
;; the library extracts is a process-wide singleton and whoever extracts it
;; first decides whether browsers get installed, so this namespace takes
;; that over, once per JVM: ask the driver's own `install --dry-run` where
;; the builds go, print ONE line on stderr when any of them lacks the
;; installer's completion marker, then run the same `install` the library
;; would have run. The layout knowledge is the driver's, never ours; when
;; the driver cannot say, nothing is printed — a line that prints when
;; nothing downloads is worse than silence.
;; And when the driver is shaped unlike the pin (another Playwright jar
;; whose Driver lacks either member), nothing here runs at all: the
;; library's own `create` installs as it always did (sl-czeu R2).

(defonce ^:private browsers-ensured? (atom false))

(def ^:private driver-members
  "The two members of `com.microsoft.playwright.impl.driver.Driver` the
   notice uses outside Playwright's public API: the static
   `ensureDriverInstalled(Map, Boolean)` that extracts (and claims) the
   process-wide driver, and the instance `createProcessBuilder()` that
   runs its CLI. Name and parameter types, as `getMethod` wants them."
  {:ensure ["ensureDriverInstalled" [java.util.Map Boolean]]
   :process-builder ["createProcessBuilder" []]})

(defn- driver-api
  "Resolve BOTH members before either is called: `{:ensure Method
   :process-builder Method}`, or nil when the class or either member is
   missing — or the lookup throws anything at all. Nil means a Playwright
   jar shaped differently from the pin (sl-czeu R2): then nothing of ours
   runs — no driver claimed, no line, no install — and `Playwright.create()`
   installs browsers on its own, exactly as before this bead. Resolving
   both first matters: `ensureDriverInstalled` alone would already have
   created the singleton with installation OFF, after which the library's
   own `create` would install nothing."
  ([] (driver-api "com.microsoft.playwright.impl.driver.Driver" driver-members))
  ([class-name members]
   (try
     (let [^Class c (Class/forName class-name)]
       (into {}
             (map (fn [[k [member-name param-types]]]
                    [k (.getMethod c ^String member-name (into-array Class param-types))]))
             members))
     (catch Throwable _ nil))))

(defn- driver-process!
  "Run the Playwright driver CLI with `args` through the library's own
   driver (`api`, the members `driver-api` resolved: `ensureDriverInstalled`
   with browser installation OFF — the install is run below, so the missing
   builds can be announced first — then `createProcessBuilder`). Returns
   `{:exit n :out s}` within `timeout-ms` — the process's output captured
   (stderr folded in), or, under `:inherit? true`, left on the JVM's own
   stdout/stderr exactly as the library leaves its install's (`:out` then
   nil). Past the bound the process is killed and this throws."
  [{:keys [^java.lang.reflect.Method ensure ^java.lang.reflect.Method process-builder]} args timeout-ms & {:keys [inherit?]}]
  (let [driver (.invoke ensure nil (object-array [{} Boolean/FALSE]))
        ^ProcessBuilder pb (.invoke process-builder driver (object-array 0))
        _ (.addAll (.command pb) ^java.util.Collection args)
        proc (if inherit?
               (.start (doto pb
                         (.redirectError java.lang.ProcessBuilder$Redirect/INHERIT)
                         (.redirectOutput java.lang.ProcessBuilder$Redirect/INHERIT)))
               (.start (.redirectErrorStream pb true)))
        out (when-not inherit? (future (slurp (.getInputStream proc))))]
    (if (.waitFor proc (long timeout-ms) java.util.concurrent.TimeUnit/MILLISECONDS)
      {:exit (.exitValue proc) :out (some-> out deref)}
      (do (.destroyForcibly proc)
          (throw (ex-info (str "Playwright driver `" (str/join " " args) "` did not finish in " timeout-ms " ms")
                          {:type :playwright/driver-timeout :args (vec args)}))))))

(defn- install-locations
  "The directories the pinned Playwright's `install` fills, read off the
   driver's own `install --dry-run` output (one `Install location:` line per
   build it would install; a `<system>` location is a channel, not a
   download). The library's knowledge of its cache layout, not ours."
  [dry-run-out]
  (->> (str/split-lines (or dry-run-out ""))
       (keep #(second (re-find #"^\s*Install location:\s+(\S.*?)\s*$" %)))
       (remove #(= "<system>" %))
       vec))

(defn- missing-builds
  "The install locations without the installer's own INSTALLATION_COMPLETE
   marker — exactly the builds `install` is about to download (the marker
   is what the installer checks before fetching, so a present-but-unmarked
   directory counts as missing, as it does for the installer)."
  [locations exists?]
  (filterv #(not (exists? (str % "/INSTALLATION_COMPLETE"))) locations))

(defn- download-notice
  "The one line: what is happening, how much, once per version, and where."
  [missing]
  (str "Playwright is downloading its browsers (about 1.2 GB, once per Playwright version) into "
       (.getParent (java.io.File. ^String (first missing))) " …"))

(defn- skip-browser-download?
  "The library's own skip rule (`DriverJar.installBrowsers`):
   PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD set to anything but `0`/`false`, or
   SELENIUM_REMOTE_URL set. Then the library's `create` keeps the install
   (and its skip) to itself; nothing is printed."
  [env]
  (let [skip (get env "PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD")]
    (boolean (or (and skip (not (contains? #{"0" "false"} skip)))
                 (some? (get env "SELENIUM_REMOTE_URL"))))))

(defn- announce-and-install-browsers!
  "The body of `ensure-browsers!`, run once with its lock held. When the
   driver offers both members `driver-api` wants: print the download notice
   on stderr when the pinned version's builds are not in the cache, then
   run the driver's `install` (idempotent; the same command, the same
   ten-minute bound and the same failure the library applies). A dry run
   the driver cannot give is silence, never a wrong line. When the driver
   is shaped differently (a jar other than the pin): do nothing at all,
   and `Playwright.create()` installs on its own as it always did."
  []
  (when-not (skip-browser-download? (System/getenv))
    (when-let [api (driver-api)]
      (let [missing (try (missing-builds (install-locations (:out (driver-process! api ["install" "--dry-run"] 60000)))
                                         #(.exists (java.io.File. ^String %)))
                         (catch Exception _ nil))]
        (when (seq missing)
          (binding [*out* *err*]
            (println (download-notice missing))
            (flush)))
        ;; The install itself, exactly as DriverJar.installBrowsers runs it:
        ;; the driver's `install`, its output inherited by the JVM's own
        ;; stdout/stderr (so a JVM started by hand still shows Playwright's
        ;; progress bars), ten minutes, a non-zero exit an error.
        (let [{:keys [exit]} (driver-process! api ["install"] (* 10 60 1000) :inherit? true)]
          (when-not (zero? exit)
            (throw (ex-info (str "Failed to install browsers, exit code: " exit)
                            {:type :playwright/install-failed :exit exit}))))))))

(defn- ensure-browsers!
  "Once per JVM, before the first `Playwright.create`:
   `announce-and-install-browsers!`, under a lock. Scenarios run in
   parallel (sl-q9wp) and each provisions its own browser, so two first
   launches can start in the same instant; the second waits here, finds
   the flag set and does nothing — the dry run, the line and the install
   happen once. A failed install leaves the flag unset, so the next launch
   tries (and fails) again rather than launching against nothing."
  []
  (locking browsers-ensured?
    (when-not @browsers-ensured?
      (announce-and-install-browsers!)
      (reset! browsers-ensured? true))))

(defn launch-options
  "`BrowserType.LaunchOptions` from the launch opts: `:headless` (default
   true) and, when given, `:channel` — a Chromium build installed on the
   machine (\"chrome\" is your installed Google Chrome, \"msedge\" Edge)
   that Playwright drives instead of its own bundled Chromium (sl-3lq4: the
   documented knob was dropped before)."
  [{:keys [headless channel] :or {headless true}}]
  (let [^Class opts-class (resolve 'com.microsoft.playwright.BrowserType$LaunchOptions)
        o (.newInstance opts-class)]
    (.setHeadless o (boolean headless))
    (when channel (.setChannel o ^String channel))
    o))

(defn- no-media-override-options
  "`Page.EmulateMediaOptions` that turn Playwright's media emulation OFF:
   each of the four is set to null, which the client sends as
   \"no-override\" (an option left unset is not sent at all, and the
   page keeps Playwright's default)."
  []
  (let [^Class opts-class (Class/forName "com.microsoft.playwright.Page$EmulateMediaOptions")
        o (.newInstance opts-class)]
    (.setColorScheme o nil)
    (.setReducedMotion o nil)
    (.setForcedColors o nil)
    (.setContrast o nil)
    o))

(defn- see-the-app-as-it-is!
  "Stop Playwright's media emulation on `page` (sl-h1qit). Playwright
   gives every page it adopts the LIGHT color scheme (and no reduced
   motion, no forced colors, no contrast preference) unless told
   otherwise; on an app somebody else started, that repaints a dark app
   light for as long as the run is attached. Never throws: a page that
   closed meanwhile has nothing to restore."
  [page]
  (try (.emulateMedia page (no-media-override-options))
       (catch Throwable _ nil)))

(defn- create-playwright
  "`Playwright.create()`: the driver process every launch and attach
   starts. Callers run `ensure-browsers!` first. A seam for tests."
  []
  (let [pw-class    (resolve 'com.microsoft.playwright.Playwright)
        create-meth (.getMethod ^Class pw-class "create" (into-array Class []))]
    (.invoke create-meth nil (object-array 0))))

(defn launch-playwright-browser
  "Launch a new Playwright browser and return a PlaywrightBrowser.

   Options:
   - :headless — run headless (default true)
   - :browser-type — :chromium (default), :firefox, or :webkit
   - :channel — an installed Chromium build to drive instead of the bundled
     one (\"chrome\", \"msedge\"; `launch-options`)
   - :members — what a nested-collection member is (sl-tnx, sl-x7rw), one
     round trip per hop either way: :current (`default-members`; a member is
     whatever is at that address now, a Locator resolved by the pruning
     selector engine at each use; the engine is registered here, before
     launch, under :current only) or :found (a member is the node found, an
     ElementHandle snapshot)

   Returns a PlaywrightBrowser. Call close-playwright-browser to clean up.

   Requires com.microsoft.playwright/playwright on the classpath.
   Throws with a clear message if it's missing."
  ([] (launch-playwright-browser {}))
  ([{:keys [browser-type members]
     :or {browser-type :chromium members default-members} :as opts}]
   (ensure-playwright-imports!)
   ;; sl-czeu: the first-run download is announced, then run, here —
   ;; before create() would have done it silently.
   (ensure-browsers!)
   (let [pw (create-playwright)]
     ;; sl-1lmg (b): from create() on this launch owns the driver (and the
     ;; browser it launches) until the PlaywrightBrowser is handed over — a
     ;; throw closes the Playwright instance, which ends its driver process
     ;; and every browser it launched, before rethrowing. The attach path
     ;; already did this.
     (try
       (let [;; sl-x7rw: before launch, under :current only.
             engine?     (register-prune-engine! pw members)
             bt          (case browser-type
                           :chromium (.chromium pw)
                           :firefox (.firefox pw)
                           :webkit (.webkit pw))
             browser     (.launch bt (launch-options opts))
             context     (.newContext browser)
             page        (.newPage context)
             last-dialog (atom nil)
             current-page (atom page)
             console-buffer (new-console-buffer)
             pw-context  (merge
                          (frame-atoms)
                          {:playwright pw
                          :browser browser
                          :context context
                          :last-dialog last-dialog
                          ;; sl-zpau: what every method talks to; a window
                          ;; switch moves it, a frame switch sets the frame.
                          :current-page current-page
                          ;; sl-lam0: what the context's console and page-error
                          ;; listeners have heard since the last drain.
                          :console-buffer console-buffer
                          ;; What a nested-collection member is (sl-tnx,
                          ;; sl-x7rw); read by query-all-pruned, chosen at
                          ;; provision time.
                          :members members
                          ;; sl-x7rw: the pruning selector engine is registered
                          ;; on this Playwright instance (:current launches only).
                          :prune-engine? engine?})]
         (attach-console-listeners! context console-buffer)
         ;; Alerts are listened for once per CONTEXT (sl-zpau): a dialog on a
         ;; second window is seen, not auto-dismissed for want of a listener.
         (.onDialog context (on-dialog pw-context))
         (->PlaywrightBrowser page pw-context))
       (catch Throwable t
         (try (.close pw) (catch Exception _))
         (throw t))))))

(defn connect-playwright-over-cdp
  "Attach Playwright to an already-running Chromium at `endpoint` (a CDP
   address, e.g. \"http://127.0.0.1:9222\") and return a PlaywrightBrowser
   over the browser's DEFAULT context. Two callers: a costume's Chrome on
   its debug port (sl-3j7c), and an interface's `:cdp-endpoint` — a browser
   or an Electron app that something else started (sl-xh38).

   connectOverCDP to the endpoint; the default context is the running
   browser's own (for a costume, the profile the person logged into). A NEW
   context on the same browser is a fresh, logged-out one, so this never
   makes one (measured in the spike). The page is the context's first page,
   or a new one when it has none. Console and dialog listeners are attached
   as at launch.

   Closing it with `close-playwright-browser` DISCONNECTS: on a CDP
   connection Browser.close leaves the browser and its pages running
   (measured).

   Options: :endpoint (required), :members as for
   `launch-playwright-browser`; under :current the pruning engine is
   registered after the connect, on the default context
   (`register-prune-engine!`). :choose-window? (the `:cdp-endpoint` path
   alone, sl-9cjbd): with several windows open and none chosen by a switch
   step, every call is refused instead of going to the first page.
   :as-it-is? (the same path, sl-h1qit): Playwright's media emulation is
   taken off every page, so the app keeps its own color scheme; a costume
   attach and a launch keep Playwright's light default."
  [{:keys [endpoint members choose-window? as-it-is?] :or {members default-members}}]
  (ensure-playwright-imports!)
  ;; sl-pg34: create() installs the browser builds when they are missing,
  ;; so a costume-only project downloaded 1.2 GB with no word. The same
  ;; notice as a launch, once per JVM.
  (ensure-browsers!)
  (let [pw (create-playwright)]
    (try
      (let [browser        (.connectOverCDP (.chromium pw) ^String endpoint)
            context        (first (.contexts browser))
            _              (when-not context
                             (throw (ex-info (str "the browser at " endpoint " has no default context")
                                             {:type :playwright/no-default-context :endpoint endpoint})))
            ;; sl-xfmn: AFTER the connect, when the default context exists —
            ;; only existing contexts are sent a registration.
            engine?        (register-prune-engine! pw members)
            page          (or (first (.pages context)) (.newPage context))
            last-dialog    (atom nil)
            console-buffer (new-console-buffer)
            pw-context     (merge
                            (frame-atoms)
                            {:playwright pw
                            :browser browser
                            :context context
                            :last-dialog last-dialog
                            :current-page (atom page)
                            :console-buffer console-buffer
                            :members members
                            :prune-engine? engine?
                            ;; sl-3j7c: attached, not launched — close disconnects.
                            :attached? true
                            ;; sl-9cjbd: an app's windows, not ours — with
                            ;; several open, `current-page` will not guess.
                            :choose-window? (boolean choose-window?)})]
        (attach-console-listeners! context console-buffer)
        (.onDialog context (on-dialog pw-context))
        ;; sl-h1qit: every window open now, and each one the app opens
        ;; later. Playwright has already applied its default to the open
        ;; ones by the time connectOverCDP returns; this takes it off.
        (when as-it-is?
          (run! see-the-app-as-it-is! (.pages context))
          (.onPage context (consumer see-the-app-as-it-is!)))
        (->PlaywrightBrowser page pw-context))
      (catch Throwable t
        ;; The connection failed part-way: release the Playwright instance
        ;; (and its driver process) before rethrowing.
        (try (.close pw) (catch Exception _))
        (throw t)))))

(defn costume-connected?
  "Whether a costume attach's CDP connection is still up."
  [pw-browser]
  (boolean (some-> (:pw-context pw-browser) :browser .isConnected)))

(defn- lost-connection-said?
  "Whether `ex`'s message is one of Playwright's lost-connection phrases.
   Not enough alone: \"Target page, context or browser has been closed\"
   is ALSO what it says when only the page closed (sl-iq8l)."
  [ex]
  ;; sl-gcuz: the ONE list, kept in browser.errors beside the
  ;; transport-death predicate steps and the matrix read.
  (let [msg (str (ex-message ex) " " (get-in (ex-data ex) [:raw :message]))]
    (boolean (some #(str/includes? msg %) errors/playwright-connection-lost-said))))

(defn dead-connection?
  "True when `ex`, thrown by `pw-browser`, says a Playwright costume attach
   has lost its browser (Chrome gone, or the CDP connection dropped), so
   the costume wrapper should attach again (sl-3j7c). One of the
   lost-connection phrases AND the browser no longer connected: Playwright
   says \"Target page, context or browser has been closed\" when only the
   current PAGE closed too, and that is an answer — before, the wrapper
   reattached and ran the op again on the browser's first tab, in a browser
   holding the person's own tabs (sl-iq8l). A page-level failure is not
   one. The one-argument form reads the message alone."
  ([ex]
   (lost-connection-said? ex))
  ([ex pw-browser]
   (and (lost-connection-said? ex)
        (not (costume-connected? pw-browser)))))

(defn close-playwright-browser
  "Close and clean up a PlaywrightBrowser.
   Closes the browser and releases the Playwright instance."
  [pw-browser]
  (let [{:keys [browser playwright]} (:pw-context pw-browser)]
    ;; Intentional bare catches: cleanup should not throw even if browser already closed
    (try (.close browser) (catch Exception _))
    (try (.close playwright) (catch Exception _))))

(defn make-playwright-browser
  "Create a PlaywrightBrowser from an existing Playwright Page.
   Used for testing or when lifecycle is managed externally."
  [page pw-context]
  (->PlaywrightBrowser page (complete-context page pw-context)))

;; -----------------------------------------------------------------------------
;; Capture (sl-sehc)
;; -----------------------------------------------------------------------------

(defn screenshot-bytes
  "PNG screenshot of the browser's current page, as bytes. The no-arg
   Page.screenshot() overload — plain reflective interop like every other
   Page call in this ns, so no import is needed at compile time."
  [pw-browser]
  (.screenshot (current-page (:pw-context pw-browser))))

(defn page-content
  "The current page's full HTML source, as a String (Page.content())."
  [pw-browser]
  (.content (current-page (:pw-context pw-browser))))

(defn drain-console!
  "Everything this browser's console listeners have heard since the last
   drain: {:entries [...] :dropped n :cap n}, oldest first; empties the
   buffer.

   One cheap Playwright round trip comes first (`pump-events!`: a cookie
   read on the context — never a title read, which would hang while a
   dialog is open, sl-fgh0): the library hands pending events to listeners
   only inside a call, so without it the lines logged since the last step
   would still be in the pipe (see the buffer's header comment).
   `{:pump? false}` skips it — for the test that shows it is needed."
  ([pw-browser] (drain-console! pw-browser {}))
  ([pw-browser {:keys [pump?] :or {pump? true}}]
   (let [{:keys [console-buffer]} (:pw-context pw-browser)]
     (when pump?
       (pump-events! (:pw-context pw-browser)))
     (assoc (drain-console-buffer! console-buffer) :cap console-buffer-cap))))
