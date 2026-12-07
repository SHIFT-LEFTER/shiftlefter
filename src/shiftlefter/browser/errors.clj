(ns shiftlefter.browser.errors
  "Single source of truth for classifying WebDriver/Chrome exceptions, shared by
   the two transient-error predicates so they cannot drift (sl-jxi):

   - stepdefs/browser.clj `retryable-error?` — DOM-in-flux within a LIVE
     session: retry the SAME operation. Consumes `transient-dom-error?`.
   - costume/browser.clj `session-error?` — session/connection DEATH: reconnect
     and retry once. EXCLUDES `transient-dom-error?`, so a stale-element error
     (which etaoin also surfaces as :etaoin/http-error) is retried in place
     rather than mistaken for a dead session — a reconnect would drop the work
     onto a fresh blank session and lose page state.

   etaoin (1.1.43) raises WebDriver protocol failures as ex-info with
   `{:type :etaoin/http-error :status N :response {:value {:error <w3c-code>}}}`
   (etaoin.impl.client). The W3C error code therefore lives at
   `[:response :value :error]`.

   Rationale (why hand-roll this): Playwright auto-waits/retries actionability
   internally; the WebDriver backend doesn't, so this recovers a slice of that
   resilience. See decisions/browser-repl.md `WebDriver resilience parity`."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [shiftlefter.interrupt :as interrupt]))

(def transient-webdriver-errors
  "W3C WebDriver error codes whose only cause is DOM-in-flux — the element was
   valid at lookup but the document changed before the operation completed.
   Same class as stale-element; safe to retry the SAME operation.

   EXCLUDED by design — these usually mean a genuine bug (an overlay covering
   the target, a hidden or disabled control), and auto-retrying them turns real
   failures into silent retries-until-timeout:
     - `element click intercepted`
     - `element not interactable`
     - `invalid element state`
     - `move target out of bounds`"
  #{"stale element reference"
    "no such element"
    "detached shadow root"})

(defn webdriver-error-code
  "The W3C error code string from an etaoin :etaoin/http-error exception, or nil
   when the exception carries no structured WebDriver response."
  [e]
  (get-in (ex-data e) [:response :value :error]))

(defn stale-member-error?
  "Is `e` a STALE element — one that was found and whose node has since left
   the page (sl-g42r)? Either backend: the WebDriver answer `stale element
   reference`, or the Playwright adapter's own `:browser/stale-member` (a
   snapshot member — an ElementHandle — asked for a read or an action after
   its node was removed or re-rendered). NOT `no such element`: that element
   was never found, which is absence, not staleness.

   Two consumers: `transient-dom-error?` (a verify step looks again), and
   the action path's retry-once (stepdefs/browser.clj `with-stale-retry`)."
  [e]
  (boolean
   (or (= :browser/stale-member (:type (ex-data e)))
       (= "stale element reference" (webdriver-error-code e)))))

(defn transient-dom-error?
  "True when `e` is a transient DOM-in-flux WebDriver error worth retrying the
   SAME operation for. Matches either:

   - the structured W3C code (preferred — `transient-webdriver-errors`), or
   - a legacy message surface that carries no clean code: the stale/no-such
     strings from older etaoin paths, and the chromedriver DevTools inspector
     error `Node with given id does not belong to the document` surfaced by the
     sl-bnk stress run, whose ONLY signal is its message.

   Pure and total: any exception in, boolean out. Deliberately narrow — see the
   EXCLUDED list in `transient-webdriver-errors`."
  [e]
  ;; Scan ex-message AND the stringified ex-data so the legacy substring surface
  ;; is preserved exactly (the pre-jxi predicate matched both); the structured
  ;; code check is the new, robust path on top.
  (let [msg (str (ex-message e) " " (ex-data e))]
    (boolean
     (or (contains? transient-webdriver-errors (webdriver-error-code e))
         (stale-member-error? e)
         (str/includes? msg "stale element")
         (str/includes? msg "StaleElementReferenceException")
         (str/includes? msg "no such element")
         (str/includes? msg "Node with given id does not belong to the document")))))

;; -----------------------------------------------------------------------------
;; Error class (sl-kowi, F15) — the browser transport's observation edge
;; -----------------------------------------------------------------------------

(def playwright-connection-lost-said
  "Playwright's words for a connection that died: the browser, its CDP
   connection or the driver process gone. ONE list (sl-gcuz), read by
   `observation-error?` and by the Playwright costume attach's
   dead-connection test. \"Target page, context or browser has been
   closed\" is also what Playwright says when only the current PAGE
   closed; the adapter's boundary turns that case into
   `:browser/window-closed` while the browser is still connected (sl-iq8l),
   so it never reaches here as this message.

   \"Failed to read message from driver, pipe closed.\" is the pinned
   client's own words (PipeTransport, 1.65.0) for the first call after the
   driver process died: before, a look in flight then was a failed look,
   a failure, where a dead browser's was unobserved (sl-rowy, found live in
   sl-qozj). Its \"... The driver is not responding.\" is a TimeoutError —
   the driver reached and slow — and stays an answer, as a WebDriver
   timeout does."
  ["Target page, context or browser has been closed"
   "Browser has been closed"
   "Target closed"
   "Connection closed"
   "Playwright connection closed"
   "Failed to read message from driver, pipe closed."])

(defn- playwright-said
  "The full text of a Playwright exception, composed at the boundary or
   raw; nil for anything else."
  [e]
  (let [d (ex-data e)]
    (cond
      (= :playwright/error (:type d)) (str (get-in d [:raw :message]))
      (str/starts-with? (.getName (class e)) "com.microsoft.playwright.") (str (ex-message e))
      :else nil)))

(defn playwright-connection-lost?
  "Is `e` a Playwright exception saying the connection died
   (`playwright-connection-lost-said`)?"
  [e]
  (boolean
   (when-let [said (playwright-said e)]
     (some #(str/includes? said %) playwright-connection-lost-said))))

(defn observation-error?
  "True when `e` says the browser transport itself died, on either backend
   (sl-gcuz: before, WebDriver only, so a Playwright connection dying
   mid-look was a failure where WebDriver's was unobserved). No answer
   existed, so nothing about the app was observed:

   - etaoin `:etaoin/http-ex` — the HTTP request to the driver THREW
     (connection refused/reset, transport timeout). The one decidable edge
     in the WebDriver transport (etaoin 1.1.43 etaoin.impl.client/call: the
     request's own Throwable → :etaoin/http-ex; a non-200 driver RESPONSE →
     :etaoin/http-error).
   - Playwright's connection-lost words (`playwright-connection-lost?`).

   An ANSWER — `:etaoin/http-error` (no such element, invalid session id),
   a Playwright timeout, a strict-mode violation, a closed window — stays
   unclassified here: element-not-found is :assertion territory (the
   spec-as-requirement was observed violated; glossary rot vs app
   regression is triage, never verdict)."
  [e]
  (or (= :etaoin/http-ex (:type (ex-data e)))
      (playwright-connection-lost? e)))

;; -----------------------------------------------------------------------------
;; The driver's answer, not a driver dump (sl-6qf6)
;; -----------------------------------------------------------------------------

(def driver-answer-keys
  "The top-level keys of an etaoin `:etaoin/http-error` / `:etaoin/http-ex`
   ex-data that a classified failure record keeps: what was asked of which
   driver and what it answered. Everything else is dropped BY OMISSION —
   `:driver` (the live driver map: chromedriver args, capabilities, the
   process object), `:payload` (the request body — at the navigation site
   the URL, which the record carries as `:url`; elsewhere whatever was typed),
   `:webdriver-url`, `:process-liveness-ex`, and any key a future etaoin adds.

   Plus the adapter boundary's own keys (sl-u5gg): `:op` and `:target` (what
   we asked), `:cause-message` (the transport cause's text), `:boundary`
   (the idempotence mark) and `:raw` — the FULL original map, kept by ruling
   so the EDN envelope carries everything while the visible surfaces show
   the projection."
  [:type :status :method :path :host :port
   :op :target :cause-message :boundary :raw])

(defn sanitize-driver-ex-data
  "ALLOWLIST projection of a driver exception's ex-data for a classified
   failure record: `driver-answer-keys` plus, under `[:response :value]`,
   the W3C `:error` code and `:message` only — never the chromedriver
   `:stacktrace` (native frames). Pure and total: any map in (a non-etaoin
   ex-data projects to whatever of these keys it has), a small map out.

   Why here: the classification site is the one place that KNOWS the failure
   is diagnosed (SUT unreachable / silent / transport threw), so the record
   needs the driver's answer as evidence, not the driver. The original
   exception stays the rethrow's cause, so the full data is one `ex-cause`
   away at the REPL (the recipe is in the exit-codes agent-doc, § Exit-4
   triage)."
  [data]
  (let [answer (select-keys (get-in data [:response :value]) [:error :message])]
    (cond-> (select-keys data driver-answer-keys)
      (seq answer) (assoc :response {:value answer}))))

(defn transport-edge-message
  "The message a classified transport failure carries (sl-6qf6): the edge
   named, then the evidence from the allowlisted keys — which request to
   which driver threw — and the cause's own message (`Connection refused`,
   `Connection reset`, …) when there is one. Never etaoin's message: etaoin
   throws through slingshot, whose message IS the whole ex-data pretty-printed
   (`throw+: {:type :etaoin/http-ex, :driver {…}, :payload {…}}`), i.e. the
   very dump the record must not carry."
  [e]
  (let [{:keys [method path host port cause-message op]} (ex-data e)
        ;; sl-u5gg: behind the adapter boundary `e` is the composed error and
        ;; its cause is etaoin's own exception (message = the dump); the
        ;; boundary recorded the transport cause's text as :cause-message.
        cause-msg (or cause-message (some-> (ex-cause e) ex-message))]
    (if-let [said (when (playwright-connection-lost? e) (playwright-said e))]
      ;; sl-gcuz: Playwright's edge — the op, then the first line it said.
      (str "Driver unreachable: " (if op (name op) "(request)")
           " — the Playwright connection closed: " (first (str/split-lines said)))
    (str "Driver unreachable: "
         (when method (str (str/upper-case (name method)) " "))
         (or path "(request)")
         " to " host ":" port " threw"
         (when (seq cause-msg) (str " — " cause-msg))))))

(defn classify-observation
  "Run `f`; rethrow an `observation-error?` throw as ex-info carrying
   `:error/class :observation` so the runner's contract sees it — with its
   OWN message (`transport-edge-message`) and the ex-data PROJECTED through
   `sanitize-driver-ex-data` (sl-6qf6), the original as cause. Until sl-6qf6
   this rethrow kept etaoin's message; that contract changed DELIBERATELY
   (Chair, 2026-09-21): the slingshot message is the dump itself, so the
   `Error:` line and `:message` would otherwise carry what the record
   removes. Every other throw passes through untouched — this wrapper never
   diagnoses, only labels the transport's no-answer edge."
  [f]
  (try
    (f)
    (catch clojure.lang.ExceptionInfo e
      (if (observation-error? e)
        (throw (ex-info (transport-edge-message e)
                        (assoc (sanitize-driver-ex-data (ex-data e))
                               :error/class :observation)
                        e))
        (throw e)))))

;; -----------------------------------------------------------------------------
;; The adapter boundary (sl-u5gg) — no driver-shaped exception leaves an adapter
;; -----------------------------------------------------------------------------
;;
;; sl-6qf6 sanitized the CLASSIFIED sites, where the failure is diagnosed. The
;; same etaoin dump rode every UNCLASSIFIED route untouched: the step loop's
;; raw ex-data capture, a poll timeout's :last-error, the cleanup warning — and
;; on each the exception's MESSAGE was slingshot's `throw+: {the whole map}`.
;; Chair's ruling (2026-10-25): ONE choke point at the adapter boundary, a
;; COMPOSED one-line message on every route, and the FULL original map kept
;; under :raw in the EDN envelope (so also in the HTML report's embedded EDN
;; island) while the console and the rendered HTML show the composed line and
;; the projection. No flag; `--edn` piped to a file is the full record.

(def ^:private playwright-class-prefix "com.microsoft.playwright.")

(defn boundary-error?
  "Already composed by `driver-failure` (the `:boundary` mark). `at-boundary`
   passes these through untouched, so a nested boundary — CostumeBrowser over
   an adapter, a helper re-entering an adapter method — yields one :raw,
   never a :raw of a :raw."
  [e]
  (true? (:boundary (ex-data e))))

(defn driver-exception?
  "Is `e` the driver library's own exception, as opposed to one of ours?
   etaoin: an ex-info whose `:type` is `:etaoin/http-error` (the driver
   answered non-200) or `:etaoin/http-ex` (the request itself threw).
   Playwright: any `com.microsoft.playwright.*` class (PlaywrightException,
   TimeoutError). Our own ex-infos — `:browser/no-such-element`,
   `:webdriver/not-an-element`, `:browser/target-cardinality`, … — are not
   driver exceptions and are never rewritten. A composed error (`boundary-error?`)
   is not one either."
  [e]
  (and (not (boundary-error? e))
       (or (contains? #{:etaoin/http-error :etaoin/http-ex} (:type (ex-data e)))
           (str/starts-with? (.getName (class e)) playwright-class-prefix))))

;; -----------------------------------------------------------------------------
;; Absence signals (sl-k22l) — the driver said "not there", at the boundary
;; -----------------------------------------------------------------------------

(defn playwright-timeout?
  "Is `e` the composed boundary error of a `com.microsoft.playwright.TimeoutError`
   — a Locator auto-wait that ran out of time? With the per-op timeout bound
   to the step's remaining budget (`protocol/*op-timeout-ms*`) this is the
   Playwright backend's way of saying the element never appeared inside the
   deadline: a not-yet to retry while budget remains, an absence at the end."
  [e]
  (let [d (ex-data e)]
    (and (= :playwright/error (:type d))
         (str/ends-with? (str (:class d)) ".TimeoutError"))))

(defn no-such-element-error?
  "The driver answered 'no such element' (either backend): the W3C code on
   an etaoin answer or on the Playwright adapter's own
   `:browser/no-such-element` (both carry `[:response :value :error]`).
   The strict reading of absence, for a caller with NO step budget — the
   derived-denials observer (sl-59jn): there a Playwright auto-wait that
   timed out ran Playwright's own default on a page that did not answer,
   which is a failed look, never absence."
  [e]
  (= "no such element" (webdriver-error-code e)))

(defn absent-element-error?
  "The STEP-POLL reading of absence: the driver's 'no such element'
   (`no-such-element-error?`) or a Playwright auto-wait that timed out —
   inside a step's poll the per-op timeout is the step's remaining budget
   (`protocol/*op-timeout-ms*`), so the timeout means 'never appeared before
   the deadline'. A caller with no step budget reads
   `no-such-element-error?` instead (sl-59jn). NOT a stale-element or
   detached-root error — those are DOM in flux, not absence. Inside a
   verify/await oracle an absence that outlives the deadline is a verdict,
   not a harness error: `classify-assertion` stamps these :assertion, per
   attempt, so the poll timeout inherits it on both backends. The action
   path never calls that classifier, so a click on an absent element keeps
   today's unclassified fail-fast."
  [e]
  (boolean
   (or (no-such-element-error? e)
       (playwright-timeout? e))))

(defn- first-line
  "The first non-blank line of `s`, trimmed; nil when there is none."
  [s]
  (some->> (str/split-lines (str s))
           (map str/trim)
           (remove str/blank?)
           first))

(defn- target-text
  "The target as the message names it: a locator map or a string, pr-str'd
   (`{:id \"nope\"}`, `\"http://…\"`); nothing when there is none."
  [target]
  (when (some? target) (pr-str target)))

(def window-closed-said
  "What either backend says once the current window is gone (sl-zpau):
   appended to WebDriver's `no such window` answer by `driver-failure`,
   the whole of the Playwright adapter's `window-closed`."
  "the current window is closed — switch to another window (switches to the next window)")

(defn- compose-message
  "`<op> <target> — <what the driver said>`."
  [op target said]
  (str (when op (name op))
       (when-let [t (target-text target)] (str " " t))
       " — " said))

(defn driver-failure
  "Compose the boundary error for driver exception `e`, raised by IBrowser op
   `op` on `target` (the locator / url / nil as the op was asked). Returns an
   ex-info; `e` is its cause.

   Message, one line:
     etaoin answer   `click! {:id \"nope\"} — no such element: Unable to locate element: …`
                     (W3C code, then the first line of the driver's text —
                     the `(Session info: …)` line lives in :raw)
     etaoin request  `open-to! \"http://…\" — driver transport error (POST session/…/url): Connection refused`
     playwright      `click! {:css \"#nope\"} — TimeoutError: Timeout 30000ms exceeded.`

   ex-data: `sanitize-driver-ex-data`'s allowlist of the original (so `:type`
   and `[:response :value :error]` read exactly as before and every predicate
   downstream keeps working) + `:op` + `:target` + `:boundary true` +
   `:raw` — the FULL original ex-data (etaoin) or `{:class :message}` with the
   full multi-line text (Playwright). Never dropped, never bounded: the EDN
   envelope carries it whole."
  [e op target]
  (let [data (ex-data e)]
    (if (map? data)
      ;; etaoin
      (let [code  (get-in data [:response :value :error])
            text  (first-line (get-in data [:response :value :message]))
            cause (some-> (ex-cause e) ex-message first-line)
            said  (if (= :etaoin/http-ex (:type data))
                    (str "driver transport error"
                         (when (:method data)
                           (str " (" (str/upper-case (name (:method data))) " " (:path data) ")"))
                         (when cause (str ": " cause)))
                    ;; chromedriver's text usually begins with the code itself
                    ;; ("no such element: Unable to locate …"); say it once.
                    (cond-> (cond
                              (nil? text) (or code "driver error")
                              (and code (str/starts-with? text code)) text
                              :else (str (or code "driver error") ": " text))
                      ;; sl-zpau: the driver's word for a closed current
                      ;; window, with the way out, so every step that
                      ;; fails there tells the author to switch.
                      (= "no such window" code)
                      (str " — " window-closed-said)))]
        (ex-info (compose-message op target said)
                 (cond-> (assoc (sanitize-driver-ex-data data)
                                :op op :target target :boundary true :raw data)
                   cause (assoc :cause-message cause))
                 e))
      ;; playwright (no data map; the message IS the dump)
      (let [cls  (.getName (class e))
            full (str (ex-message e))
            said (str (last (str/split cls #"\.")) ": " (or (first-line full) "(no message)"))]
        (ex-info (compose-message op target said)
                 {:type :playwright/error
                  :class cls
                  :op op :target target :boundary true
                  :raw {:class cls :message full}}
                 e)))))

(def stale-member-said
  "What the Playwright adapter says of a snapshot member whose node is gone."
  "stale member: its node has left the page since it was found")

;; --- Windows and frames (sl-zpau) --------------------------------------------
;; Three named boundary errors, already in boundary form like `stale-member`,
;; so `at-boundary` passes them through and `with-ref` names the step's
;; reference. Each tells the author the way out; none carries a window
;; handle (handles are opaque and never reach a report or the EDN stream).

(defn option-disabled
  "`:browser/option-disabled` (sl-vjit): `select!` named an option that is
   disabled — itself, its <optgroup> or its <select>. A disabled option
   cannot be selected, so the step fails at once, on both backends (before,
   WebDriver passed having selected nothing and Playwright waited out its
   timeout)."
  [op target text]
  (ex-info (compose-message op target (str "option " (pr-str text) " is disabled; a disabled option cannot be selected"))
           {:type :browser/option-disabled :op op :target target :option text :boundary true}))

(defn window-closed
  "`:browser/window-closed`: the window every page-level and element call
   would go to has been closed (the page closed itself, or a script did).
   Every step fails with this until the scenario switches window."
  [op target]
  (ex-info (compose-message op target window-closed-said)
           {:type :browser/window-closed :op op :target target :boundary true}))

(defn frame-detached
  "`:browser/frame-detached`: the frame the scenario switched into has left
   the page — its <iframe> was removed with no top-level navigation (after
   one, Playwright returns to the page as WebDriver does, sl-eo0v). Element
   lookups fail with this until the scenario switches to the main frame or
   into a frame again."
  [op target]
  (ex-info (compose-message op target
                            "the frame you switched to is gone — switch to the main frame, or switch to a frame again")
           {:type :browser/frame-detached :op op :target target :boundary true}))

(defn no-such-window
  "`:browser/no-such-window`: `switch-to-window!` was handed a handle that
   names no open window of this browser (closed since it was listed, or
   never one of its windows). `open` is how many are open now."
  [op open]
  (ex-info (compose-message op nil
                            (str "no such window — list the windows and switch to one that is open ("
                                 open " open)"))
           {:type :browser/no-such-window :op op :target nil :open open :boundary true}))

(defn window-rule-text
  "A window rule as the step says it: `contains '/panel'`, `matches /re/`."
  [rule]
  (if (contains? rule :matches)
    (str "matches /" (:matches rule) "/")
    (str "contains '" (:contains rule) "'")))

(defn- addresses-text [addresses]
  (if (seq addresses) (str/join ", " addresses) "none"))

(defn no-window-matches
  "`:browser/no-window-matches` (sl-9cjbd): no open window's address fits
   the rule. Not yet, to the step that waits for the window."
  [op rule addresses]
  (ex-info (compose-message op nil
                            (str "no open window's address " (window-rule-text rule)
                                 "; open windows: " (addresses-text addresses)))
           {:type :browser/no-window-matches :op op :target nil :rule rule
            :addresses (vec addresses) :boundary true}))

(defn several-windows-match
  "`:browser/several-windows-match` (sl-9cjbd): more than one open window's
   address fits the rule; none is chosen."
  [op rule addresses fitting]
  (ex-info (compose-message op nil
                            (str (count fitting) " open windows have an address that "
                                 (window-rule-text rule) ": " (addresses-text fitting)
                                 "; make the rule narrower. Open windows: " (addresses-text addresses)))
           {:type :browser/several-windows-match :op op :target nil :rule rule
            :addresses (vec addresses) :fitting (vec fitting) :boundary true}))

(defn window-not-found-yet?
  "Is `e` one of the two answers a switch by address gives while the app is
   still opening or closing windows — none fits, or several do?"
  [e]
  (contains? #{:browser/no-window-matches :browser/several-windows-match}
             (:type (ex-data e))))

(defn window-closed-by-rule
  "`:browser/window-closed`, for a window that was chosen by its address
   (sl-9cjbd): it has closed, and the open windows hold not exactly one
   that fits the rule it was chosen by."
  [op rule addresses fitting]
  (ex-info (compose-message op nil
                            (str "the window chosen by its address (" (window-rule-text rule)
                                 ") is closed, and " (if (seq fitting) (count fitting) "no")
                                 " open window" (when (not= 1 (count fitting)) "s")
                                 " fit" (when (= 1 (count fitting)) "s") " that now; open windows: "
                                 (addresses-text addresses)))
           {:type :browser/window-closed :op op :target nil :rule rule
            :addresses (vec addresses) :fitting (vec fitting) :boundary true}))

(defn window-not-chosen
  "`:browser/window-not-chosen` (sl-9cjbd): an attached app has several
   windows open and the scenario has not said which one. `refusal` is
   `protocol/guess-refusal`'s answer."
  [op {:keys [open addresses]}]
  (ex-info (compose-message op nil
                            (str "the app has " open " windows open: " (addresses-text addresses)
                                 "; say which with 'switches to the window whose address contains ...'"
                                 " (or '... whose address matches /.../')"))
           {:type :browser/window-not-chosen :op op :target nil :open open
            :addresses (vec addresses) :boundary true}))

(defn window-by-address-unsupported
  "`:browser/window-by-address-unsupported` (sl-9cjbd): the WebDriver
   backend's refusal of a switch by address."
  [op rule]
  (ex-info (compose-message op nil
                            (str "switching to a window by its address is Playwright-only;"
                                 " set :adapter :playwright on the interface"))
           {:type :browser/window-by-address-unsupported :op op :target nil :rule rule
            :boundary true}))

(defn window-gone?
  "Is `e` either backend's word for 'the current window is gone' — the
   WebDriver answer `no such window`, or the Playwright adapter's own
   `:browser/window-closed`?"
  [e]
  (boolean
   (or (= :browser/window-closed (:type (ex-data e)))
       (= "no such window" (webdriver-error-code e)))))

(defn stale-member
  "The Playwright adapter's named stale error (sl-g42r), already in boundary
   form (`:boundary true`, so `with-ref` names the step's reference and
   `at-boundary` passes it through): `<op> <target> — stale member: …`.
   `:type :browser/stale-member`; `cause` (the driver's own exception, when
   one prompted the check) rides as the cause and under `:raw`."
  ([op target] (stale-member op target nil))
  ([op target cause]
   (ex-info (compose-message op target stale-member-said)
            (cond-> {:type :browser/stale-member
                     :op op :target target :boundary true}
              cause (assoc :raw {:class (.getName (class cause))
                                 :message (str (ex-message cause))}))
            cause)))

;; --- Two matches for one element (sl-jmks) -----------------------------------
;; Chair ruling 2026-11-19, A: strict everywhere. A single-element op whose
;; query matches more than one element fails, on both backends, with ONE named
;; error. WebDriver's Find Element is the first of Find Elements, so the
;; WebDriver adapter asks for all and refuses two (no extra round trip);
;; Playwright's locators are already strict, and `at-boundary` turns their
;; strict-mode violation into the same error. The step layer (`naming`) then
;; names it `:intent/ambiguous-element` with the step's reference.

(defn ambiguous-target
  "`:browser/ambiguous-target`: `op` on `target` found `n` (> 1) elements
   where it needs one. Boundary form, so `at-boundary` passes it through
   and the step layer can name the reference."
  [op target n]
  (ex-info (compose-message op target (str "the locator matched " n " elements; this step needs exactly one"))
           {:type :browser/ambiguous-target :op op :target target :count n :boundary true}))

(defn ambiguous-target?
  "Is `e` the adapters' two-matches refusal?"
  [e]
  (= :browser/ambiguous-target (:type (ex-data e))))

(def ^:private playwright-strict-re
  #"strict mode violation: .*? resolved to (\d+) elements")

(defn- playwright-strict-count
  "N when `e` is Playwright's strict-mode violation (`… resolved to N
   elements`), else nil."
  [e]
  (when (str/starts-with? (.getName (class e)) "com.microsoft.playwright.")
    (some-> (re-find playwright-strict-re (str (ex-message e))) second parse-long)))

(defn at-boundary
  "Run `thunk`; a `driver-exception?` throw is rethrown as `driver-failure`
   for `op` on `target` — except Playwright's strict-mode violation, which
   is the two-matches refusal both adapters share (`ambiguous-target`,
   sl-jmks); everything else — our own ex-infos, a composed error from an
   inner boundary, plain Java — passes through untouched. An interrupt,
   bare or in the cause chain, passes through first with the thread's flag
   set again (sl-900i). Every IBrowser method of both adapters runs inside
   this."
  [op target thunk]
  (try
    (thunk)
    (catch Exception e
      ;; sl-900i: an interrupt is a request to stop, never a driver failure
      (interrupt/rethrow-if-interrupt! e)
      (cond
        (playwright-strict-count e) (throw (ambiguous-target op target (playwright-strict-count e)))
        (driver-exception? e) (throw (driver-failure e op target))
        :else (throw e)))))

(defn- ref-spells-target?
  "Does the step's reference string spell the resolved target? By EDN
   equality, never by substring (sl-yk3l P1): the ref reads as EDN and
   equals the target, or equals the target's `:q` when the target is
   exactly the `{:q …}` wrapper `resolve-locator` puts on a typed locator.
   A symbolic ref — `Login.submit`, `the Login button`, `name` — reads as a
   symbol (or not at all) and never equals a locator map, so it never
   collapses and never vanishes into `{:css \"[name=q]\"}`."
  [ref target]
  (let [read (try (edn/read-string ref) (catch Exception _ ::unreadable))]
    (and (some? target)
         (not= ::unreadable read)
         (or (= read target)
             (and (map? target) (= [:q] (keys target)) (= read (:q target)))))))

(defn with-ref
  "The boundary error `e` re-composed to name the step's reference string
   `ref` — what the author typed — beside the resolved target the adapter
   saw (sl-yk3l): `<op> <ref> (<resolved target>) — <said>`, and `:ref` in
   ex-data. Applied at the stepdef seam, the one place that knows the ref;
   the adapters never do. Returns `e` itself when it is not a boundary
   error or already carries `:ref` (idempotent). When the ref IS the target
   (`ref-spells-target?`) the line names it once:
   `click! {:id \"nope\"} — no such element: …`. `said` is recovered by
   stripping the prefix `driver-failure` composed; a message that does not
   start with it verbatim is `said` whole (P2: never truncates). `:raw`,
   `:type`, every other key and the cause: untouched."
  [e ref]
  (let [data (ex-data e)]
    (if (or (not (boundary-error? e)) (contains? data :ref) (nil? ref))
      e
      (let [{:keys [op target]} data
            msg    (str (ex-message e))
            prefix (compose-message op target "")
            said   (if (str/starts-with? msg prefix) (subs msg (count prefix)) msg)
            shown  (if (ref-spells-target? ref target)
                     ref
                     (str ref (when-let [t (target-text target)] (str " (" t ")"))))]
        (ex-info (str (when op (str (name op) " ")) shown " — " said)
                 (assoc data :ref ref)
                 (ex-cause e))))))

(defn without-raw
  "`data` for a VISIBLE surface (console `Data:` line, a rendered record):
   the top-level `:raw` dropped, and the poll timeout's `[:last-error :raw]`
   too. The EDN envelope never goes through this."
  [data]
  (if (map? data)
    (cond-> (dissoc data :raw)
      (map? (:last-error data)) (update :last-error dissoc :raw))
    data))

;; -----------------------------------------------------------------------------
;; The SUT-unreachable navigation edge (sl-kowi rider, Chair-ratified 08-30)
;; -----------------------------------------------------------------------------

(def unreachable-net-errors
  "The CLOSED set of Chromium `net::ERR_*` codes that mean the navigation's
   target never answered — the SUT was unreachable, no page existed to
   observe. Verified live (Chrome 151 / ChromeDriver 151, 2026-08-30): the
   driver does NOT answer 200 about its own error page; the navigate
   command fails with `:etaoin/http-error` status 500, W3C error `unknown
   error`, message `unknown error: net::ERR_CONNECTION_REFUSED …`.
   Deliberately NOT here: ERR_UNSAFE_PORT / ERR_INVALID_URL and every other
   code — those are request errors, not a dark SUT. Chrome-only by design;
   cross-browser parity of this signal is sl-m6be.

   Observed live: ERR_CONNECTION_REFUSED (08-30 and the 09-03 audit probe);
   the rest are ratified by name from Chromium's net error list. sl-od2v
   (Warden W4) adds ERR_TIMED_OUT (Chromium -7, the generic timeout,
   distinct from ERR_CONNECTION_TIMED_OUT -118) and ERR_EMPTY_RESPONSE —
   the latter for the case where Chrome THROWS it; the observed
   accept-then-close-without-a-byte behavior is Chrome RETURNING its own
   error page (the navigation succeeds, the scenario fails at the first
   element lookup as :assertion). That is a known hole with no
   message-based signal, recorded on the ladder page, not fixed here."
  #{"ERR_CONNECTION_REFUSED"
    "ERR_CONNECTION_RESET"
    "ERR_CONNECTION_TIMED_OUT"
    "ERR_CONNECTION_CLOSED"
    "ERR_NAME_NOT_RESOLVED"
    "ERR_ADDRESS_UNREACHABLE"
    "ERR_INTERNET_DISCONNECTED"
    "ERR_TIMED_OUT"
    "ERR_EMPTY_RESPONSE"})

(defn unreachable-net-error
  "The `ERR_*` code when `e` names a Chromium net error in
   `unreachable-net-errors`; nil otherwise. Two shapes, ONE set:
   - an etaoin `:etaoin/http-error` whose W3C message carries it — reads
     `[:response :value :message]`, the shape etaoin 1.1.43 surfaces
     (`unknown error: net::ERR_CONNECTION_REFUSED\\n (Session info…)`);
   - the Playwright adapter's composed `:playwright/error` whose
     `[:raw :message]` carries it — `page.navigate` throws
     `net::ERR_CONNECTION_REFUSED at http://…` (measured 2026-11-15,
     Playwright 1.50, sl-c809 pin P1: the same Chromium code, the other
     backend's spelling)."
  [e]
  (let [d (ex-data e)
        msg (case (:type d)
              :etaoin/http-error (str (get-in d [:response :value :message]))
              :playwright/error (str (get-in d [:raw :message]))
              nil)
        code (when msg (second (re-find #"net::(ERR_[A-Z_]+)" msg)))]
    (when (contains? unreachable-net-errors code) code)))

(defn navigation-timeout?
  "True when `e` is the page-load timeout's answer, on either backend
   (sl-gcuz: the Playwright half was missing) — the server accepted and
   never answered (sl-od2v, Warden W4; kowi Ruling 3c: a transport timeout
   with pure silence is :observation even when a perf bug is suspected):

   - etaoin `:etaoin/http-error` whose W3C error code is `timeout`. The REAL
     shape from the 09-03 probe: status 500, `[:response :value :error]
     \"timeout\"`, message `timeout: Timed out receiving message from
     renderer: 3.000`;
   - Playwright's composed TimeoutError (`playwright-timeout?`) — at the
     navigation site, `page.navigate` running out of time.

   Only meaningful at the navigation site — see classify-navigation."
  [e]
  (or (and (= :etaoin/http-error (:type (ex-data e)))
           (= "timeout" (webdriver-error-code e)))
      (playwright-timeout? e)))

(defn classify-navigation
  "Run `f` (a navigation to `url`); rethrow a navigation failure whose
   driver answer says no page existed to observe, as ex-info carrying
   `:error/class :observation` (original ex-data PROJECTED through
   `sanitize-driver-ex-data` — the driver's answer, not a driver dump,
   sl-6qf6 — original as cause). Two arms, one site:

   - an `unreachable-net-errors` code in the answer →
     `SUT unreachable: <code> for <url>` (+ `:net-error`, `:url`);
   - a W3C `timeout` answer (`navigation-timeout?` — the page-load timeout
     elapsed on a server that accepted and never answered; sl-od2v) →
     `SUT silent: navigation timed out for <url>` (+ `:w3c-error
     \"timeout\"`, `:url`). The page-load timeout is the adapter's
     `:page-load-timeout-ms` config (absent = Chrome's default).

   Applied at ONE site — the navigation step — never on element lookups:
   after a successful navigation every driver answer, a wait timeout
   included, is product evidence. Every other throw (incl. the transport's
   own `:etaoin/http-ex`, which the enclosing `classify-observation`
   labels) passes through untouched."
  [f url]
  (try
    (f)
    (catch clojure.lang.ExceptionInfo e
      (cond
        (unreachable-net-error e)
        (let [code (unreachable-net-error e)]
          (throw (ex-info (str "SUT unreachable: " code " for " url)
                          (assoc (sanitize-driver-ex-data (ex-data e))
                                 :error/class :observation
                                 :net-error code
                                 :url url)
                          e)))

        (navigation-timeout? e)
        (throw (ex-info (str "SUT silent: navigation timed out for " url)
                        (assoc (sanitize-driver-ex-data (ex-data e))
                               :error/class :observation
                               :w3c-error "timeout"
                               :url url)
                        e))

        :else (throw e)))))
