(ns shiftlefter.stepdefs.browser
  "Built-in browser step definitions for ShiftLefter.

   All built-in browser steps are subject-extracting: the first token in
   the step text is a subject (`:alice`, `:user`, `:tester`, etc.) that
   identifies which browser session to use. This is by design — every
   step has a subject (see invariants.md).

   For single-actor scenarios, use any subject name:
   ```gherkin
   When :user opens the browser to 'https://example.com'
   And :user clicks {:id \"login\"}
   ```

   ## Action Steps

   - `:subject opens the browser to '<url>'`
   - `:subject clicks {<locator>}`
   - `:subject double-clicks {<locator>}`
   - `:subject right-clicks {<locator>}`
   - `:subject moves to {<locator>}`
   - `:subject hovers over {<locator>}` (delegates to the same kernel op as moves-to)
   - `:subject drags {<locator>} to {<locator>}`
   - `:subject fills {<locator>} with '<text>'`
   - `:subject goes back`
   - `:subject goes forward`
   - `:subject refreshes the page`
   - `:subject scrolls to {<locator>}`
   - `:subject scrolls to the top|bottom`
   - `:subject clears {<locator>}`
   - `:subject selects '<text>' from {<locator>}`
   - `:subject presses <Key>` (W3C KeyboardEvent.key name, e.g. `Enter`,
     `ArrowUp`; or a quoted single character: `presses 'g'`. Chords were
     removed at sl-2sj6 — parked as sl-eecq)
   - `:subject accepts the alert`
   - `:subject dismisses the alert`
   - `:subject maximizes the window`
   - `:subject resizes the window to <W>x<H>`
   - `:subject switches to the next window`
   - `:subject switches to the window whose address contains '<text>'` (sl-9cjbd; Playwright only)
   - `:subject switches to the window whose address matches /<regex>/`
   - `:subject switches to frame {<locator>}`
   - `:subject switches to the main frame`

   ## Verification Steps

   - `:subject should see '<text>'`
   - `:subject should see <N> {<locator>} elements`
   - `:subject should see {<locator>}`
   - `:subject should not see {<locator>}`
   - `:subject should be on '<url>'`
   - `:subject should see the title '<text>'`
   - `:subject should see {<locator>} with text '<text>'`
   - `:subject should see {<locator>} with value '<text>'`
   - `:subject should see {<locator>} with attribute '<attr>' equal to '<value>'`
   - `:subject should see {<locator>} enabled`
   - `:subject should see {<locator>} disabled`
   - `:subject should see an alert`
   - `:subject should see an alert with '<text>'`
   - `:subject should see {<locator>} matching /<regex>/` (assert-only:
     binds nothing; named groups are a plan error pointing at captures)

   ## Capture Steps (sl-zgna)

   - `:subject captures {<locator>} matching /<regex>/`
   - `:subject captures the page address matching /<regex>/` (sl-rl57)
   - `:subject captures the page address path matching /<regex>/`
   - `:subject captures the page address parameter '<name>' matching /<regex>/` (raw, as in the address)
   - `:subject captures the decoded page address parameter '<name>' matching /<regex>/` (WHATWG-decoded, sl-1f1f)
   - `:subject captures the page address fragment matching /<regex>/`

   Capture is assert-plus-bind: read the element's text with the should-see
   family's wait-then-assert semantics, match the pattern, and merge its
   `(?<name>...)` named groups into the scenario data plane (`:sl/bindings`).
   No match within the retry budget = step failure — it fails as though the
   subject could not see that text.

   The page-address family (sl-rl57) reads the browser's current address
   instead of an element: the whole address as the backend reports it, its
   raw path, one named query parameter (percent-decoded; the first
   occurrence; `?flag` and `?tab=` are present with an empty value), or
   its raw fragment. Same poll — a single-page app that moves the address
   after the click returns is waited for — same named-group producers,
   inline `/…/` only (the address has no element, so no declared :shape
   applies). A captured address or path goes straight into
   `opens the browser to {name}` and `should be on {name}`. The step reads
   the address the browser has NOW: a pattern that also matches the address
   being left binds it at once, so match only the destination, or put
   `should be on …` first.

   ## Await Steps (sl-jsn)

   - `:subject waits <N> seconds`                       — :wait :duration
       (N may be decimal, e.g. `0.5` for 500ms)
   - `:subject waits for {<locator>}`                   — :wait :for-element
   - `:subject waits for {<locator>} to show '<text>'`  — :wait :for-text
   - `:subject waits for <N> {<locator>}`               — :wait :for-count

   :wait frames are await-style versions of the corresponding :see frames.
   They retry against the live DOM until the condition is met or the await
   deadline elapses, throwing a structured :step/poll-timeout error.

   ## Retry Policy

   All patience rides the deadline substrate (sl-99u2,
   `shiftlefter.step/poll-until`): deadlines resolve instance > interface >
   global from `:timing` config, bottoming out in this ns's class defaults —
   verification steps (`should see`, `should be on`, etc.) at 3000ms,
   await steps (`:wait` frames) at 5000ms, both polling at 100ms unless
   config says otherwise. Retryable errors: stale element references,
   missing elements, assertion failures (`:browser/assertion-failed`), and
   capture misses (`:bindings/capture-failure` — the capture step polls
   like a should-see). Deadline exhaustion throws the kernel's legible
   :step/poll-timeout record (elapsed, deadline, deadline source, last
   assertion error).

   Exceptions:
   - `should not see` does NOT retry (negation is instant — if visible now,
     waiting for disappearance is a different operation)
   - Action steps NEVER retry (mutations are not idempotent)

   Bind `*retry-timeout-ms*` (verify) or `*wait-timeout-ms*` (await) to
   override every rung — root value nil defers to the ladder.

   ## Locator Syntax

   Locators in step text support two formats:

   EDN maps (explicit):
   - `{:css \"#login\"}` — CSS selector
   - `{:xpath \"//button\"}` — XPath
   - `{:id \"submit\"}` — element ID

   Intent references (recommended):
   - `Login.submit` — basic reference
   - `Login.submit[1]` — first match (1-indexed)
   - `Login.submit[-1]` — last match
   - `Login.submit[*]` — all matches (for counting)

   Intent references resolve to concrete locators via the
   `glossary/intents/*.edn` files. This keeps locators out
   of feature files, improving maintainability.

   NOTE: Vector shorthand `[:css \"...\"]` is DEPRECATED
   and no longer supported."
  (:require [shiftlefter.stepengine.registry :refer [defstep]]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.identity :as browser-identity]
            [shiftlefter.intent.identity :as id]
            [shiftlefter.browser.locators :as locators]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.target :as target]
            [shiftlefter.browser.intent :as browser-intent]
            [shiftlefter.browser.url-match :as url-match]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.intent.resolve :as intent-resolve]
            [shiftlefter.step :as step]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [shiftlefter.svo.keys :as svo-keys]))

;; -----------------------------------------------------------------------------
;; Locator Pattern
;; -----------------------------------------------------------------------------

(def ^:private locator-re
  "Regex pattern string for capturing locators in step text.

   Matches:
   - Flat intent references: Login.submit, Login.submit[1], Login.submit[-1], Login.submit[*]
   - Nested (multi-segment) references: Bookmarks.tweet[2].quoted.author,
     Dashboard.featured[1].rating.stars — each `.segment` may carry an index
     (the resolver walks them; the step layer must capture the whole address).
   - EDN maps: {:css \"#foo\"}, {:id \"bar\"}

   NOTE: Vector shorthand ([...]) is deprecated and no longer matched."
  "[A-Z][A-Za-z0-9_-]*(?:\\.[a-z][A-Za-z0-9_-]*(?:\\[-?\\d+\\]|\\[\\*\\])?)+|\\{[^}]+\\}")

(def ^:private value-re
  "Central value-slot fragment (sl-yh7): quoted literal (captured WITH its
   quotes — the engine strips them by the frame's :arg-kinds at exec) or a
   {binding} token resolved from :sl/bindings. '{code}' stays literal."
  bindings/value-re-fragment)

(def ^:private literal-re
  "Quoted-literal-ONLY slot fragment (sl-90x5): the literal half of value-re,
   captured WITH its quotes so the engine's :text normalization strips and
   undoubles it at exec. Used where a {token} alternative would collide with
   a locator in the same position — `should see O` is both the on-page text
   assertion and the :visible locator assertion, and locator-re admits any
   {...}, so a token there would be an ambiguous bind."
  bindings/literal-re-fragment)

(def ^:private location-re
  "Regex pattern string for :location-slot captures (sl-iseq/sl-3jr4/sl-yh7):
   quoted literal URL | {binding} token | bare PascalCase named-location ref.
   Tokens resolve at exec (quote-wrapped, so resolve-location-object's
   literal path handles them); bare refs resolve via :base-url.

   TWIN (sl-8bxt): the bare-ref branch (last alternation) must stay
   textually identical to intent.resolve/location-ref-pattern — a regex
   splice can't call the classifier. Change both together; extract if a
   third consumer appears. Drift guard: stepdefs/browser_test.clj."
  (str bindings/literal-re-fragment "|" bindings/token-re-fragment
       "|[A-Z][A-Za-z0-9_-]*(?:\\.[A-Za-z0-9_-]+)*"))

;; Pre-built pattern strings for common step patterns
(def ^:private click-pattern
  (re-pattern (str ":([\\w./-]+) clicks (" locator-re ")")))

(def ^:private doubleclick-pattern
  (re-pattern (str ":([\\w./-]+) double-clicks (" locator-re ")")))

(def ^:private rightclick-pattern
  (re-pattern (str ":([\\w./-]+) right-clicks (" locator-re ")")))

(def ^:private move-to-pattern
  (re-pattern (str ":([\\w./-]+) moves to (" locator-re ")")))

(def ^:private drag-pattern
  (re-pattern (str ":([\\w./-]+) drags (" locator-re ") to (" locator-re ")")))

(def ^:private fill-pattern
  (re-pattern (str ":([\\w./-]+) fills (" locator-re ") with (" value-re ")")))

;; :type :into (sl-cjpk) — "S types VALUE into O": APPEND with per-character
;; key events. value-re admits a quoted literal or a {binding}; the empty
;; literal is not admitted, as for fills (grammar-markers RAT).
(def ^:private type-into-pattern
  (re-pattern (str ":([\\w./-]+) types (" value-re ") into (" locator-re ")")))

(def ^:private scroll-to-pattern
  (re-pattern (str ":([\\w./-]+) scrolls to (" locator-re ")")))

(def ^:private clear-pattern
  (re-pattern (str ":([\\w./-]+) clears (" locator-re ")")))

(def ^:private select-from-pattern
  (re-pattern (str ":([\\w./-]+) selects (" value-re ") from (" locator-re ")")))

(def ^:private switch-frame-pattern
  (re-pattern (str ":([\\w./-]+) switches to frame (" locator-re ")")))

(def ^:private should-see-count-pattern
  (re-pattern (str ":([\\w./-]+) should see (\\d+) (" locator-re ") elements")))

(def ^:private should-see-text-pattern
  (re-pattern (str ":([\\w./-]+) should see (" locator-re ") with text (" value-re ")")))

(def ^:private should-see-value-pattern
  (re-pattern (str ":([\\w./-]+) should see (" locator-re ") with value (" value-re ")")))

(def ^:private should-see-attr-pattern
  (re-pattern (str ":([\\w./-]+) should see (" locator-re ") with attribute ("
                   value-re ") equal to (" value-re ")")))

(def ^:private should-see-enabled-pattern
  (re-pattern (str ":([\\w./-]+) should see (" locator-re ") enabled")))

(def ^:private should-see-disabled-pattern
  (re-pattern (str ":([\\w./-]+) should see (" locator-re ") disabled")))

(def ^:private should-see-locator-pattern
  (re-pattern (str ":([\\w./-]+) should see (" locator-re ")")))

(def ^:private should-not-see-pattern
  (re-pattern (str ":([\\w./-]+) should not see (" locator-re ")")))

;; :capture (sl-zgna): the match slot is a :matcher (frame :arg-kinds) — its
;; (?<name>...) named groups produce bindings; the /.../ delimiters follow the
;; SMS receive surface.
(def ^:private matcher-re
  "Matcher-slot fragment (sl-ectw): an inline `/…/` captured WITH its
   slashes, or an `Intent.element` reference to a declared :shape. The
   engine classifies it (bindings/resolve-matcher) before the body runs,
   so the bodies receive bare regex source either way."
  bindings/matcher-re-fragment)

(def ^:private capture-pattern
  (re-pattern (str ":([\\w./-]+) captures (" locator-re ") matching (" matcher-re ")")))

;; :capture :default (sl-ectw): no matching clause — O's declared :shape
;; is the pattern. The primary form; the inline clause is the escape hatch.
(def ^:private capture-shape-pattern
  (re-pattern (str ":([\\w./-]+) captures (" locator-re ")")))

;; :see :matching (sl-gwru): assert-only twin of :capture — same matcher
;; slot, same poll semantics, binds nothing. Surface is "should see"
;; (family consistency with every other :see assertion; the bead's
;; "sees ... matching" was discussion shorthand, Chair-confirmed).
(def ^:private should-see-matching-pattern
  (re-pattern (str ":([\\w./-]+) should see (" locator-re ") matching (" matcher-re ")")))

;; :capture on the page address (sl-rl57): a reading-only family of four
;; frames — the whole address, its path, one named query parameter, its
;; fragment. The object is implicit (the way `refreshes the page` is):
;; the address has no element. Each noun phrase lives HERE and nowhere
;; else in code (the glossary's schema prose repeats it; a unit test pins
;; the two together), so a wording ruling is a one-line change. All
;; lowercase, so locator-re (Capitalized.ref or {…}) can never take one
;; for an element.
(def ^:private address-noun "the page address")
(def ^:private address-path-noun "the page address path")
(def ^:private address-parameter-noun "the page address parameter")
(def ^:private address-fragment-noun "the page address fragment")
;; sl-1f1f (Chair, 2026-11-20): the parameter is RAW by default, exactly
;; as it stands in the address (safe to replay into a later address);
;; this frame decodes it by the WHATWG rule, for text.
(def ^:private address-decoded-parameter-noun "the decoded page address parameter")

;; sl-b6dg (Chair, 2026-11-20): the page-address frames take the shared
;; matcher slot like every other capture — an inline `/…/`, or
;; `Intent.element` for its declared :shape, read through an element with
;; no locator (`{:bindings {:web {}}}`), as the SMS receive step does.

(def ^:private capture-address-pattern
  (re-pattern (str ":([\\w./-]+) captures " address-noun " matching (" matcher-re ")")))

(def ^:private capture-address-path-pattern
  (re-pattern (str ":([\\w./-]+) captures " address-path-noun " matching (" matcher-re ")")))

;; The parameter's NAME is a :value slot (quoted literal or {binding}).
(def ^:private capture-address-parameter-pattern
  (re-pattern (str ":([\\w./-]+) captures " address-parameter-noun " (" value-re ") matching (" matcher-re ")")))

(def ^:private capture-address-decoded-parameter-pattern
  (re-pattern (str ":([\\w./-]+) captures " address-decoded-parameter-noun " (" value-re ") matching (" matcher-re ")")))

(def ^:private capture-address-fragment-pattern
  (re-pattern (str ":([\\w./-]+) captures " address-fragment-noun " matching (" matcher-re ")")))

;; --- :hover and :wait patterns (sl-jsn) ---

(def ^:private hover-pattern
  (re-pattern (str ":([\\w./-]+) hovers over (" locator-re ")")))

;; :wait :duration — "S waits N seconds" (no "for"). N may be an integer
;; or decimal (e.g. "0.5", "1.25"). Sub-second precision lets feature
;; authors express small waits without dropping into millisecond units.
(def ^:private wait-duration-pattern
  #":([\w./-]+) waits (\d+(?:\.\d+)?) seconds?")

;; :wait :for-element — "S waits for O" (locator-re prevents free-text greedy match)
(def ^:private wait-for-element-pattern
  (re-pattern (str ":([\\w./-]+) waits for (" locator-re ")")))

;; :wait :for-text — "S waits for O to show 'TEXT'"
(def ^:private wait-for-text-pattern
  (re-pattern (str ":([\\w./-]+) waits for (" locator-re ") to show (" value-re ")")))

;; :wait :for-count — "S waits for N O" (N is digits, distinguishes from :for-element)
(def ^:private wait-for-count-pattern
  (re-pattern (str ":([\\w./-]+) waits for (\\d+) (" locator-re ")")))

;; -----------------------------------------------------------------------------
;; Helpers
;; -----------------------------------------------------------------------------

(defn- parse-locator
  "Parse locator string from step text.

   Supports two formats:
   - EDN locators: `{:css \"#login\"}`, `{:xpath \"//button\"}`
   - Intent references: `Login.submit`, `Login.submit[1]`

   Detection: strings starting with `{` are treated as EDN locators,
   all other strings are treated as intent references.

   When interface is provided and the locator is an intent reference,
   resolves via the intent system. Otherwise, parses as EDN."
  ([locator-str]
   (parse-locator locator-str nil))
  ([locator-str interface]
   (if (str/starts-with? locator-str "{")
     ;; EDN locator
     (try
       (let [token (edn/read-string locator-str)]
         (locators/resolve-locator token))
       (catch Exception e
         {:errors [{:type :browser/locator-parse-error
                    :message (str "Failed to parse locator: " (ex-message e))
                    :data {:input locator-str}}]}))
     ;; Intent reference
     (if interface
       (let [intents (intent-state/get-intents)
             result (intent-resolve/resolve-intent-string intents locator-str interface)]
         (if (:ok result)
           (locators/resolve-locator (:ok result))
           {:errors [{:type :browser/intent-resolve-error
                      :message (-> result :error :message)
                      :data {:input locator-str
                             :interface interface
                             :error (:error result)}}]}))
       ;; No interface — try to parse as vector shorthand or passthrough
       (try
         (let [token (edn/read-string locator-str)]
           (locators/resolve-locator token))
         (catch Exception _
           ;; Not valid EDN and no interface — return error
           {:errors [{:type :browser/locator-parse-error
                      :message (str "Cannot resolve intent reference without interface: "
                                    locator-str ". Add :interface to step metadata.")
                      :data {:input locator-str}}]}))))))

(def ^:private resolver-absence-types
  "The resolver's ways of saying 'not on the page (yet)' — one set, kept
   beside the resolver (`browser-intent/absence-types`, sl-b2fz) so the
   derived-denials observer reads absence by the same words. Inside a
   verify/await oracle each polls like the adapter's no-such-element, and
   `should not see` reads each as the absence it asserts."
  browser-intent/absence-types)

(defn- verification-signal?
  "The second half of `retryable-error?`: a ShiftLefter verification-step
   signal — the oracle looked, the page answered, the answer missed
   (`:browser/assertion-failed`, `:bindings/capture-failure`, a resolver
   absence diagnostic — `resolver-absence-types`). Distinct from the
   WebDriver DOM-in-flux half, which is substrate, not an answer."
  [e]
  (let [data (ex-data e)
        err-types (set (map :type (:errors data)))]
    (or (= :browser/assertion-failed (:type data))
        (= :bindings/capture-failure (:type data))
        (boolean (some resolver-absence-types err-types))
        ;; sl-9qli: a declared identity that read wrong at :error — the
        ;; pre-read polls like any other oracle (a transient label settles;
        ;; sl-mons: an unverified read is retried the same way).
        (id/failure-signal? e))))

(defn- retryable-error?
  "Check if exception is a transient error worth retrying the step for. Two
   classes (sl-jxi):

   1. WebDriver/Chrome DOM-in-flux errors — delegated to
      `browser-errors/transient-dom-error?`, the single source of truth shared
      with costume/browser.clj's `session-error?` so the two cannot drift. That
      predicate covers the structured W3C codes (stale element reference, no
      such element, detached shadow root) and the legacy message surfaces,
      including the chromedriver inspector error 'Node with given id does not
      belong to the document' surfaced by the sl-bnk stress run.
   2. ShiftLefter verification-step signals that mean 'not present yet, poll':
      a `:browser/assertion-failed` result, an `:intent/index-out-of-range`
      diagnostic (an indexed intent match not yet in the DOM — same class as
      'no such element' for a wait/verify step), and a
      `:bindings/capture-failure` (the capture step's no-match-yet, sl-zgna —
      same wait-then-assert family; only the capture step throws it inside a
      retry, so SMS's poll-timeout machinery is untouched). These are NOT
      WebDriver errors and are intentionally local to this predicate
      (session-error? must not reconnect on them)."
  [e]
  (or (browser-errors/transient-dom-error? e)
      ;; sl-k22l: a Playwright auto-wait that ran out of its per-op budget
      ;; (bound to the step's remaining deadline) is a not-yet like the
      ;; W3C no-such-element; the kernel's own deadline ends the poll.
      (browser-errors/playwright-timeout? e)
      (verification-signal? e)))

(defn- classify-assertion
  "Run oracle `f`; rethrow a `verification-signal?` throw that carries no
   class of its own as the same ex-info with `:error/class :assertion`
   (sl-ne6x) — the sl-kowi contract's 'the witness answered; the answer
   missed the expectation', the original as cause. The poll kernel's Rider
   C inheritance (never-answered poll → the last retry error's class) then
   lands the class on the `:step/poll-timeout` record, so a verify step
   that times out on its assertion reaches every report surface as a
   VERDICT (FAILED / `<failure>`), not as a harness ERROR — before this the
   step loop's `:exception-class` stamp made JUnit and the HTML report call
   it ERROR while the console and the counts said FAILED. Everything else
   passes through untouched (a stale-element throw stays unclassified).

   sl-k22l: an ABSENCE answer from the driver — the W3C no-such-element on a
   plain `{:q}`, or a Playwright auto-wait that ran out of the step's budget
   — is stamped the same way: the element was looked for and was not there.
   One rule on both backends, so a typed frame on an absent element lands as
   FAILED like the visible frame does, instead of the no-class timeout the
   sl-k22l matrix measured. Only oracles run under this fn: the action path
   keeps its unclassified fail-fast (actions are not assertions)."
  [f]
  (try
    (f)
    (catch clojure.lang.ExceptionInfo e
      (if (and (nil? (:error/class (ex-data e)))
               (or (verification-signal? e)
                   (browser-errors/absent-element-error? e)))
        (throw (ex-info (ex-message e) (assoc (ex-data e) :error/class :assertion) e))
        (throw e)))))

(def ^:dynamic *retry-timeout-ms*
  "Rebinding override for the verification-step deadline (sl-99u2). Root
   value nil = defer to the `:timing` resolution ladder (instance >
   interface > global > verify default 3000ms). Bind to override every
   rung, e.g. `(binding [*retry-timeout-ms* 5000] ...)`."
  nil)

(def ^:dynamic *wait-timeout-ms*
  "Rebinding override for the `:wait` await-step deadline (sl-99u2). Root
   value nil = defer to the `:timing` resolution ladder (instance >
   interface > global > await default 5000ms — longer than the verify
   default because await semantics imply the caller is explicitly
   tolerating a slower path). Bind to override every rung."
  nil)

(def ^:private verify-timing-defaults
  "Verify-class bottom rung of the :timing ladder: this ns's historical
   retry budget, now owned by `shiftlefter.step` (sl-5ns1) so the
   derived-denials executor reads the same number. Any config rung
   overrides it."
  step/verify-timing-defaults)

(def ^:private await-timing-defaults
  "Await-class bottom rung of the :timing ladder (:wait frames)."
  {:deadline-ms 5000 :interval-ms 100})

(def ^:dynamic *oracle-poll?*
  "True while `retry-on-substrate` is polling an oracle (sl-9qli). The
   resolve path reads it so an identity pre-read at `:error` polls under
   its own deadline ONLY on the action path, where no poll exists — never a
   second deadline nested inside a verify/await poll."
  false)

(defn- unwrap-identity-timeout
  "Run `f`; a `:step/poll-timeout` whose `:last-error` is an identity
   failure (sl-9qli) is rethrown as that finding — the step's error IS the
   finding (type `:identity/drift` / `:identity/missing`, class :assertion;
   `:identity/unverified`, class :observation — sl-mons; message the lint
   line), with the poll's `:attempts`, `:elapsed-ms`,
   `:deadline-ms` and `:deadline-source` carried so the report shows it
   polled before failing. Every other timeout passes through untouched."
  [f]
  (try
    (f)
    (catch clojure.lang.ExceptionInfo e
      (let [data (ex-data e)
            last-type (get-in data [:last-error :type])]
        (if (and (= :step/poll-timeout (:type data))
                 (contains? id/failure-types last-type))
          (let [{:keys [message] last-data :data} (:last-error data)]
            (throw (ex-info message
                            (merge last-data
                                   {:type last-type
                                    :error/class (id/failure-class {:type last-type})
                                    :attempts (get-in data [:poll-counts :attempts])
                                    :elapsed-ms (:elapsed-ms data)
                                    :deadline-ms (:deadline-ms data)
                                    :deadline-source (:deadline-source data)})
                            e)))
          (throw e))))))

(def ^:private op-timeout-floor-ms
  "The least a single driver call may be given inside an oracle attempt
   (sl-k22l, Tower pin 1): the remaining budget, but never so little that a
   Locator call cannot even answer. Small on purpose — it only matters on
   the last attempt, where the kernel's own deadline ends the poll anyway."
  250)

(defn- op-timeout-for-attempt
  "`bp/*op-timeout-ms*` for one oracle attempt: the poll's REMAINING budget
   (`step/*remaining-ms*`, bound by the kernel around the attempt), floored.
   nil outside a poll — the adapter's own default then applies."
  []
  (when-some [left step/*remaining-ms*]
    (max op-timeout-floor-ms left)))

(defn- action-op-timeout
  "`bp/*op-timeout-ms*` for an action's single attempt: the step's resolved
   verify-class deadline (the same ladder a verify frame rides). An action
   never retries; this only bounds how long the driver's own auto-wait may
   stall before the one attempt fails — Playwright's default was 30 s
   regardless of our `:timing` (sl-k22l)."
  [ctx]
  (:deadline-ms (step/timing ctx {:defaults verify-timing-defaults
                                  :deadline-ms *retry-timeout-ms*
                                  :default-type :web})))

(defn- retry-on-substrate
  "Shared body of `with-retry`/`with-await`: run oracle `f` through the
   poll-until kernel (sl-99u2). Success = `f` returned without throwing
   (its return value is passed through, so assertion-style fns returning
   nil succeed); not-yet = a `retryable-error?` throw. On deadline the
   kernel throws the structured :step/poll-timeout record with the last
   assertion error folded in.

   Error class (sl-kowi): the poll is wrapped in
   `browser-errors/classify-observation` — OUTSIDE the kernel, so a
   transport throw (`:etaoin/http-ex`, which `retryable-error?` never
   matches) propagates immediately with `:error/class :observation`.
   The oracle itself runs under `classify-assertion` — INSIDE the kernel,
   per attempt — so a verification signal carries `:error/class
   :assertion` and a timeout that never saw an answer inherits it (sl-ne6x;
   the kernel's Rider C rule, untouched)."
  [ctx f defaults override-ms]
  (browser-errors/classify-observation
   (fn []
     (unwrap-identity-timeout
      (fn []
        (binding [*oracle-poll?* true]
          (:value (step/poll-until ctx (fn []
                                         ;; sl-k22l: one driver call may spend at most
                                         ;; what the step has left (floored), so a
                                         ;; Playwright auto-wait is the poll, never a
                                         ;; 30 s stall past our deadline.
                                         (binding [bp/*op-timeout-ms* (op-timeout-for-attempt)]
                                           {:value (classify-assertion f)}))
                                   {:defaults defaults
                                    :deadline-ms override-ms
                                    :retry-error? retryable-error?
                                    :default-type :web}))))))))

(defn- with-retry
  "Verification-step oracle retry on the deadline substrate: verify-class
   defaults (3000ms/100ms), `*retry-timeout-ms*` as rebinding override."
  [ctx f]
  (retry-on-substrate ctx f verify-timing-defaults *retry-timeout-ms*))

(defn- with-await
  "Await-step (`:wait` frame) oracle retry on the deadline substrate:
   await-class defaults (5000ms/100ms), `*wait-timeout-ms*` as rebinding
   override."
  [ctx f]
  (retry-on-substrate ctx f await-timing-defaults *wait-timeout-ms*))

;; -----------------------------------------------------------------------------
;; Key Resolution (for press-key step)
;; -----------------------------------------------------------------------------

(def ^:private key-re
  "Regex fragment for the :key O slot (sl-2sj6): an unquoted W3C
   KeyboardEvent.key name (PascalCase ref, validated at plan time against
   the closed set in svo.keys) or a quoted capture ('g' presses that
   character; multi-char is admitted by the pattern so plan validation
   can reject it with a pointer at fills, not a bare no-match).
   Doubling applies here too (sl-jlqz): '''' presses the apostrophe key.
   Chords/sequences: removed at sl-2sj6, parked as sl-eecq."
  (str "[A-Z][A-Za-z0-9]*|" bindings/literal-re-fragment))

(defn- resolve-key-capture
  "Resolve a :key-slot capture (raw, WITH quotes — :key slots are not
   engine-normalized) to the key token press-key! takes: quoted single
   char = that character; unquoted = the validated W3C name itself.
   Vendor translation is the adapter's job (sl-52ly). Plan validation
   (validate-key-object, always-on) catches bad shapes first — the
   throws here are the runtime backstop for direct invocation."
  [capture]
  (if (str/starts-with? capture "'")
    (let [inner (bindings/undouble-quotes (subs capture 1 (dec (count capture))))]
      (if (= 1 (count inner))
        inner
        (throw (ex-info (str "presses takes a single key, not text: " capture
                             " — to enter text, use fills")
                        {:type :browser/invalid-key-literal
                         :key capture}))))
    (if (svo-keys/known-key? capture)
      capture
      (throw (ex-info (str "Unknown key name: '" capture
                           "'. Known keys: " (str/join ", " svo-keys/key-names))
                      {:type :browser/unknown-key
                       :key capture
                       :known-keys svo-keys/key-names})))))

;; -----------------------------------------------------------------------------
;; Debug / Utility Steps
;; -----------------------------------------------------------------------------

;; (Removed in sl-jsn: the subject-less `pause for N seconds` debug step.
;; Use the subject-bearing `:S waits N seconds` (`:wait :duration`) instead.)

;; -----------------------------------------------------------------------------
;; Subject Routing Helper
;; -----------------------------------------------------------------------------

(defn- subject-str->key
  "Normalize a subject string from step text to a keyword, stripping any
   namespace. \"user/alice\" → :alice; \"alice\" → :alice.

   Mirrors the normalization `cap/capability-key` does on subjects so the
   key we look up matches the one provisioning stored under
   (`(name :user/alice)` → \"alice\"); a subject keyword in `:cap/web.alice`
   is found regardless of which form the step text used."
  [s]
  (let [kw (keyword s)]
    (if (namespace kw)
      (keyword (name kw))
      kw)))

(defn- web-subjects-in-ctx
  "Return a vector of subject keywords for every web-TYPED capability entry
   in ctx, in stable iteration order (sl-s2oa: the cap key's interface
   segment is an INSTANCE name; its :type comes from the run-interfaces
   stash, unconfigured names reading as their own type). Bare instance keys
   (no subject) show up as nil and are filtered out — callers want the
   named subjects for diagnostics."
  [ctx]
  (->> (cap/all-capabilities ctx)
       keys
       (keep (fn [k]
               (let [{:keys [interface subject]} (cap/parse-capability-name k)]
                 (when (and (= :web (cap/get-run-interface-type ctx interface))
                            subject)
                   subject))))
       vec))

(defn- with-subject-browser
  "Look up the subject's `:cap/web.<subject>` impl, run op-fn on it.

   Subject string from step text (e.g., \"alice\" or \"user/alice\") is
   normalized via `subject-str->key`. Returns ctx unchanged — the unified
   capability shape is stateless across step boundaries.

   Error class (sl-kowi): the op runs under
   `browser-errors/classify-observation`, so a driver transport throw
   (`:etaoin/http-ex` — no response existed) reaches the runner with
   `:error/class :observation`. Together with `retry-on-substrate` this is
   the whole browser boundary: every built-in browser step routes through
   one of the two."
  [ctx subject-str op-fn]
  (let [subject (subject-str->key subject-str)
        instance (step/interface-instance ctx :web)
        browser (cap/get-capability ctx instance subject)]
    (if browser
      (do (browser-errors/classify-observation #(op-fn browser)) ctx)
      (throw (ex-info (str "No browser session for subject: " subject-str
                           " on interface " instance
                           " — nothing has provisioned a browser for this"
                           " subject. In the REPL: (connect-costume! ...)"
                           " attaches an authenticated costume, or load a"
                           " config with :interfaces (load-config!) to provision"
                           " a bare browser on demand. In a runner project:"
                           " check the :interfaces config.")
                      {:type :browser/no-session
                       :subject subject-str
                       :session-key subject
                       :interface instance
                       :available-sessions (web-subjects-in-ctx ctx)})))))

(defn- resolve-target*
  "Browser-aware resolution of a locator string to a resolved target.

   - EDN locators (`{…}`) resolve purely via `locators/resolve-locator`.
   - Intent references resolve via `browser.intent/resolve-target`, which uses
     the live `browser` to index by the Nth *match* (`[n]`/`[-n]`) and to return
     the whole `[*]` collection — fixing the flat `:nth-child` bug.

   Returns a target (`{:q}` / `{:el}` / `[{:el} …]`) or, on a resolution error,
   throws with the resolver's own specific message(s) lifted into `ex-message`
   (sl-h84) — so a feature-writer sees e.g. \"Feed.post[99]: index 99 is out of
   range — 4 matches found\" instead of a generic string. The structured
   `:errors` stays in `ex-data` for the reporters' detail line. Callers needing a
   single element pass the result through `target/ensure-single`.

   `opts` (sl-8c3l): `{:terminal-all? true}` for the count frames — a bare
   intent address with no index resolves to EVERY match (a vector), so the
   count counts what the address matches; EDN locators are unaffected."
  ([browser locator-str interface]
   (resolve-target* browser locator-str interface {}))
  ([browser locator-str interface opts]
   (let [result (cond
                  (str/starts-with? locator-str "{")
                  (parse-locator locator-str interface)

                  interface
                  (browser-intent/resolve-target browser (intent-state/get-intents)
                                                 locator-str interface opts)

                  :else
                  (parse-locator locator-str interface))]
     (if (and (map? result) (:errors result))
       ;; Lift the resolver's specific message(s) into ex-message — the §5/§7.5
       ;; "loud, specific, actionable" contract is invisible to users otherwise.
       ;; Multiple errors (e.g. nested-resolution) join; empty falls back.
       (let [errs (:errors result)
             msg  (->> errs (keep :message) (str/join "; "))]
         (throw (ex-info (if (str/blank? msg) "Invalid locator" msg)
                         {:errors errs})))
       result))))

(defn- resolve-element*
  "The single-element resolve path (sl-37b2): `resolve-target*`, then the
   identity check, then `ensure-single`. Every element-taking op that
   expects its element PRESENT goes through here — actions (via
   `with-subject-locator`), the verify/await/capture oracles (inside their
   poll, so the read sits in the wait) — so no op can skip the check.
   Two sites keep plain `resolve-target*` by rule, not exception:
   `should not see` (absence expected: identity does not apply) and the
   count frames (cardinality, not an element — Chair 10-23).

   The check reads BEFORE the op, non-waiting: an element the glossary
   declares a `:role`/`:name` for costs one `computed-identity` call; an
   undeclared element costs nothing and takes exactly the pre-sl-37b2 path.
   Outcomes are records on the step (`step/*identity-outcomes*`). At `:warn`
   never a throw: a missing element keeps the op's own error. Level: the
   run's effective `:identity-drift` (`:off` skips the read), default `:warn`.

   At `:error` (sl-9qli) a drift/missing read THROWS before the op (see
   `browser-identity/check!`), and the read POLLS within the step's deadline
   so a transient label can settle: inside a verify/await oracle the frame's
   own poll retries it (`verification-signal?`); on the action path, which
   has no poll, the resolve+read alone runs under the verify-class deadline
   with an identity-only retry predicate — the mutation still runs exactly
   once, after the read confirms, and a no-such-element on an action stays
   fail-fast as today. Gated on :error + a declared ref + not already inside
   an oracle poll, so every other step is byte-identical (no `:poll-counts`)."
  [ctx browser locator-str interface]
  (let [level (or (cap/get-run-enforcement-level ctx :identity-drift) :warn)
        intents (intent-state/get-intents)
        once (fn []
               (browser-identity/check! browser intents locator-str interface
                                        (target/ensure-single
                                         (resolve-target* browser locator-str interface)
                                         locator-str)
                                        level))]
    (if (and (= :error level)
             (not *oracle-poll?*)
             (browser-identity/declared-identity intents locator-str))
      (unwrap-identity-timeout
       (fn []
         (:value (step/poll-until ctx (fn [] {:value (once)})
                                  {:defaults verify-timing-defaults
                                   :deadline-ms *retry-timeout-ms*
                                   :retry-error? id/failure-signal?
                                   :default-type :web}))))
      (once))))

(defn ambiguous-element-error
  "sl-jmks (ruling A): the adapters' two-matches refusal named at the step,
   in the collection path's own shape and words (`browser.intent`
   element-target): `:intent/ambiguous-element` with the step's reference,
   the element's name and the count, in ex-data and in `:errors`. An
   intent reference reaching an adapter as a query is the flat path (no
   index, document scope), so its element is the reference's last
   segment; a raw `{…}` locator has no element name and says so."
  [e locator-str]
  (let [n (:count (ex-data e))
        raw? (str/starts-with? (str locator-str) "{")
        element (when-not raw? (last (str/split (str locator-str) #"\.")))
        msg (if raw?
              (str locator-str ": the locator matched " n " elements — make it match"
                   " one, or name an intent element and index it")
              (str locator-str ": element '" element "' matched " n
                   " elements but no index was given — add [n]"))
        data (cond-> {:ref locator-str :count n :op (:op (ex-data e))}
               element (assoc :element element))]
    (ex-info msg (assoc data
                        :type :intent/ambiguous-element
                        :errors [{:type :intent/ambiguous-element :message msg :data data}])
             e)))

(defmacro naming
  "sl-yk3l: run `body`; a boundary error leaving it (a driver failure the
   adapter's `guard` composed, which knows only the resolved target) is
   rethrown through `browser-errors/with-ref` so its line names the step's
   reference string `locator-str` — the one thing the adapter cannot know.
   sl-jmks: the adapters' two-matches refusal (`:browser/ambiguous-target`)
   becomes `:intent/ambiguous-element` here, naming the ref and element.
   Every other throw — the oracles' own assertion-failed, identity findings,
   locator errors — passes through as it was (`with-ref` returns it
   unchanged). Encloses resolve + op at every site that has `locator-str`
   in hand, INSIDE the retry fn, so every attempt's error — and so a poll
   timeout's `:last-error` — carries the ref. Not a dynamic var the
   adapters read, not a protocol arity."
  [locator-str & body]
  `(try ~@body
        (catch clojure.lang.ExceptionInfo e#
          (throw (if (browser-errors/ambiguous-target? e#)
                   (ambiguous-element-error e# ~locator-str)
                   (browser-errors/with-ref e# ~locator-str))))))

(defn- with-stale-retry
  "Run action `attempt` (a thunk: FIND the target, then act on it). When it
   throws a stale-member error — the member was found and its node left the
   page before the action (`browser-errors/stale-member-error?`, either
   backend) — note it on the step (`step/record-stale-retry!`, the step
   record's `:stale-retry`) and run `attempt` ONCE more (sl-g42r, Chair
   ruling 11-16: \"retrying a click or fill once when its member is stale\").

   Exactly once, by construction: the second call is outside the `try`, so
   whatever it throws — a second stale error included — leaves the step.
   Nothing fires twice: both backends refuse a stale member BEFORE acting
   (WebDriver by spec; the Playwright adapter asks first), so the first
   attempt did nothing. The second FIND is by position: if the list really
   changed, the retry acts on whatever is at that position now — accepted,
   and the reason the retry leaves its mark. Every other error, `no such
   element` included, passes through untouched: an action never polls."
  [locator-str attempt]
  (try
    (attempt)
    (catch clojure.lang.ExceptionInfo e
      (if (browser-errors/stale-member-error? e)
        (do (step/record-stale-retry! locator-str)
            (attempt))
        (throw e)))))

(defn- looking-again-on-stale
  "Run un-polled look `f` (find, then read). A stale-member throw — the
   member's node left the page between the find and the read — is not an
   answer about the page: look again, under the verify-class deadline,
   retrying on staleness ALONE, until a look answers (sl-g42r). The first
   look runs bare, so a step whose member is not stale is byte-identical
   (no poll, no `:poll-counts`)."
  [ctx f]
  (try
    (f)
    (catch clojure.lang.ExceptionInfo e
      (if (browser-errors/stale-member-error? e)
        (:value (step/poll-until ctx (fn [] {:value (f)})
                                 {:defaults verify-timing-defaults
                                  :deadline-ms *retry-timeout-ms*
                                  :retry-error? browser-errors/stale-member-error?
                                  :default-type :web}))
        (throw e)))))

(defn- with-subject-locator
  "Subject-extracting variant of with-locator.
   Looks up the subject's browser, resolves the locator against the live DOM,
   executes op-fn with a SINGLE resolved target.

   Interface parameter enables intent reference resolution:
   - If interface is nil, only EDN locators work
   - If interface is provided (e.g., :web), intent refs like Login.submit resolve
     (including `[n]`/`[-n]` Nth-match indexing).

   Action steps are single-target: a `[*]` reference is a loud
   `:browser/target-cardinality` error (via `target/ensure-single`)."
  ([ctx subject-str locator-str op-fn]
   (with-subject-locator ctx subject-str locator-str nil op-fn))
  ([ctx subject-str locator-str interface op-fn]
   (with-subject-browser ctx subject-str
     (fn [browser]
       (naming locator-str
         ;; sl-k22l: the attempt's driver auto-wait (Playwright) is bound to
         ;; the step's resolved deadline, not the driver's 30 s default. One
         ;; attempt, and a no-such-element stays fail-fast; a STALE member
         ;; alone is found again and acted on once more (sl-g42r).
         (binding [bp/*op-timeout-ms* (action-op-timeout ctx)]
           (with-stale-retry locator-str
             #(op-fn browser (resolve-element* ctx browser locator-str interface)))))))))

(defn- with-subject-query
  "Subject-extracting query helper. Returns [ctx browser] for query use.
   Caller uses the browser for queries; ctx is unchanged."
  [ctx subject-str]
  (let [subject (subject-str->key subject-str)
        instance (step/interface-instance ctx :web)
        browser (cap/get-capability ctx instance subject)]
    (if browser
      [ctx browser]
      (throw (ex-info (str "No browser session for subject: " subject-str
                           " on interface " instance
                           " — nothing has provisioned a browser for this"
                           " subject. In the REPL: (connect-costume! ...)"
                           " attaches an authenticated costume, or load a"
                           " config with :interfaces (load-config!) to provision"
                           " a bare browser on demand. In a runner project:"
                           " check the :interfaces config.")
                      {:type :browser/no-session
                       :subject subject-str
                       :session-key subject
                       :interface instance
                       :available-sessions (web-subjects-in-ctx ctx)})))))

(defn- unquote-literal
  "Strip the single quotes off a quoted location-slot capture ('…' → …)
   and collapse SQL-style doubled interior quotes (sl-jlqz) — the exact
   inverse of the engine's token quote-wrap. Non-quoted values pass
   through unchanged."
  [s]
  (if (and (string? s)
           (>= (count s) 2)
           (str/starts-with? s "'")
           (str/ends-with? s "'"))
    (bindings/undouble-quotes (subs s 1 (dec (count s))))
    s))

(defn- resolve-location-object
  "Resolve a :location-slot object under the authored rule (sl-iseq):
   QUOTED = LITERAL, ALWAYS ('…' is stripped); BARE = REF — a bare PascalCase
   token (per `intent-resolve/location-ref?`, the classifier shared with SVO
   validation) resolves via the intent's :location :path + the :web
   interface's :config :base-url through `intent-resolve/resolve-location` —
   the assembly point for REFS (sl-4mv8).

   opts (sl-34ec):
   - :resolve-literals? — when true, a stripped SCHEMELESS literal resolves
     per RFC 3986 against :base-url via `url-match/resolve-literal` (the
     assembly point for LITERALS); absolute literals pass through untouched.
     Navigation sets this (it needs a full URL). The region assertion does
     NOT: region-match discards scheme/host by design, so literals there
     stay verbatim — resolution would be a no-op when it works and a
     breakage when no :base-url is configured (Chair ruling 2026-07-23).

   Throws structured ex-info when a ref or literal doesn't resolve."
  ([ctx object-str]
   (resolve-location-object ctx object-str nil))
  ([ctx object-str {:keys [resolve-literals?]}]
   ;; sl-s2oa: base-url comes from the resolved interface INSTANCE (each
   ;; instance is its own world); the intent :location lookup stays keyed
   ;; by the instance's TYPE (intent artifacts are vocabulary-scoped).
   (let [instance (step/interface-instance ctx :web)]
     (if-not (intent-resolve/location-ref? object-str)
       (let [literal (unquote-literal object-str)]
         (if-not resolve-literals?
           literal
           (let [base-url (:base-url (cap/get-run-interface-config ctx instance))
                 result (url-match/resolve-literal literal base-url)]
             (if (:error result)
               (throw (ex-info (get-in result [:error :message]) (:error result)))
               (:ok result)))))
       (let [base-url (:base-url (cap/get-run-interface-config ctx instance))
             iface-type (cap/get-run-interface-type ctx instance)
             intents (intent-state/get-intents)
             ;; sl-ltlf runtime belt (the plan-time check is svo.validate's
             ;; :svo/unfilled-location-params): NAVIGATION to a parametric
             ;; location has nothing to fill the parameter with — same
             ;; truth at run as at dry-run, even with the lint off. The
             ;; region assertion never comes through this branch with
             ;; :resolve-literals?, and region-match reads the pattern.
             unfilled (when resolve-literals?
                        (let [e (intent-resolve/validate-location-static
                                 intents object-str iface-type {:navigation? true})]
                          (when (= :parametric-path (:type e)) e)))
             result (if unfilled
                      {:error (assoc unfilled :type :intent/unfilled-path-params
                                     :intent object-str :interface iface-type)}
                      (intent-resolve/resolve-location intents object-str iface-type base-url))]
         (if (:error result)
           (throw (ex-info (get-in result [:error :message]) (:error result)))
           (:ok result)))))))

;; =============================================================================
;; Subject-Extracting Action Steps
;; =============================================================================

;; --- Kernel Actions (0.2.x) ---

(defstep (re-pattern (str ":([\\w./-]+) opens the browser to (" location-re ")"))
  {:interface :web
   :svo {:subject :$1 :verb :navigate :frame :to :object :$2}
   :doc/example ":alice opens the browser to '/login'"}
  [ctx subject-str url]
  ;; Navigation needs a full URL: schemeless literals resolve against
  ;; :base-url (sl-34ec); refs and absolute literals as before.
  ;; sl-kowi rider: THE ONE site where a driver ANSWER is classified — a
  ;; navigation refused by the network (net::ERR_CONNECTION_REFUSED & co.,
  ;; the closed set in browser.errors) means no page existed to observe:
  ;; :observation. Never applied to element lookups.
  (let [url' (resolve-location-object ctx url {:resolve-literals? true})]
    (with-subject-browser ctx subject-str
      (fn [browser]
        (browser-errors/classify-navigation #(bp/open-to! browser url') url')))))

(defstep click-pattern
  {:interface :web
   :svo {:subject :$1 :verb :click :frame :default :object :$2}
   :doc/example ":alice clicks {:id \"login\"}"}
  [ctx subject-str locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/click! browser resolved))))

(defstep doubleclick-pattern
  {:interface :web
   :svo {:subject :$1 :verb :doubleclick :frame :default :object :$2}
   :doc/example ":alice double-clicks {:id \"row\"}"}
  [ctx subject-str locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/doubleclick! browser resolved))))

(defstep rightclick-pattern
  {:interface :web
   :svo {:subject :$1 :verb :rightclick :frame :default :object :$2}
   :doc/example ":alice right-clicks {:id \"file\"}"}
  [ctx subject-str locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/rightclick! browser resolved))))

(defstep move-to-pattern
  {:interface :web
   :svo {:subject :$1 :verb :move :frame :default :object :$2}
   :doc/example ":alice moves to {:id \"menu\"}"}
  [ctx subject-str locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/move-to! browser resolved))))

;; :hover delegates to the same kernel op as :move — webdriver/etaoin have no
;; separate hover primitive (mouse-move-to-element triggers hover behavior).
;; The verb-level distinction is for human-readable feature text.
(defstep hover-pattern
  {:interface :web
   :svo {:subject :$1 :verb :hover :frame :default :object :$2}
   :doc/example ":alice hovers over {:id \"menu\"}"}
  [ctx subject-str locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/move-to! browser resolved))))

(defstep drag-pattern
  {:interface :web
   :svo {:subject :$1 :verb :drag :frame :to :object :$2 :args {:target :$3}}
   :doc/example ":alice drags {:id \"card\"} to {:id \"done-column\"}"}
  [ctx subject-str from-str to-str]
  (let [interface (:interface step-meta)]
    (with-subject-browser ctx subject-str
      (fn [browser]
        ;; Both ends are found and the drag made as ONE attempt, so a stale
        ;; end (either) finds both again and drags once more (sl-g42r).
        (with-stale-retry (str from-str " to " to-str)
          #(let [from (naming from-str (resolve-element* ctx browser from-str interface))
                 to   (naming to-str (resolve-element* ctx browser to-str interface))]
             ;; sl-innr: two matches name the END that matched them (the
             ;; adapters' refusal carries it as :target); every other
             ;; failure of the op names `from`, the adapter's guard target
             (try
               (bp/drag-to! browser from to)
               (catch clojure.lang.ExceptionInfo e
                 (if (and (browser-errors/ambiguous-target? e) (= to (:target (ex-data e))))
                   (throw (ambiguous-element-error e to-str))
                   (naming from-str (throw e)))))))))))

(defstep fill-pattern
  {:interface :web
   :svo {:subject :$1 :verb :fill :frame :with :object :$2 :args {:value :$3}}
   :doc/example ":alice fills {:id \"email\"} with 'alice@example.com'"}
  [ctx subject-str locator-str text]
  ;; REPLACE on both backends (sl-cjpk); `types … into` appends.
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/fill! browser resolved text))))

(defstep type-into-pattern
  {:interface :web
   :svo {:subject :$1 :verb :type :frame :into :object :$3 :args {:value :$2}}
   :doc/example ":alice types 'ada' into {:id \"search\"}"}
  [ctx subject-str text locator-str]
  ;; APPEND with per-character key events (sl-cjpk) — a mutation, never retried.
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/type! browser resolved text))))

;; --- Navigation Actions (0.3.6) ---

(defstep #":([\w./-]+) goes back"
  {:interface :web
   :svo {:subject :$1 :verb :navigate-back :frame :default :object nil}
   :doc/example ":alice goes back"}
  [ctx subject-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/go-back! browser))))

(defstep #":([\w./-]+) goes forward"
  {:interface :web
   :svo {:subject :$1 :verb :navigate-forward :frame :default :object nil}
   :doc/example ":alice goes forward"}
  [ctx subject-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/go-forward! browser))))

(defstep #":([\w./-]+) refreshes the page"
  {:interface :web
   :svo {:subject :$1 :verb :refresh :frame :default :object nil}
   :doc/example ":alice refreshes the page"}
  [ctx subject-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/refresh! browser))))

;; --- Scrolling Actions (0.3.6) ---

(defstep scroll-to-pattern
  {:interface :web
   :svo {:subject :$1 :verb :scroll :frame :to-element :object :$2}
   :doc/example ":alice scrolls to {:id \"footer\"}"}
  [ctx subject-str locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/scroll-to! browser resolved))))

(defstep #":([\w./-]+) scrolls to the (top|bottom)"
  {:interface :web
   :svo {:subject :$1 :verb :scroll :frame :to-position
         :object nil :args {:position :$2}}
   :doc/example ":alice scrolls to the bottom"}
  [ctx subject-str position-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/scroll-to-position! browser (keyword position-str)))))

;; --- Form Actions (0.3.6) ---

(defstep clear-pattern
  {:interface :web
   :svo {:subject :$1 :verb :clear :frame :default :object :$2}
   :doc/example ":alice clears {:id \"search\"}"}
  [ctx subject-str locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/clear! browser resolved))))

(defstep select-from-pattern
  {:interface :web
   :svo {:subject :$1 :verb :select :frame :from
         :object :$3 :args {:value :$2}}
   :doc/example ":alice selects 'Blue' from {:id \"color\"}"}
  [ctx subject-str text locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/select! browser resolved text))))

(defstep (re-pattern (str ":([\\w./-]+) presses (" key-re ")"))
  {:interface :web
   :svo {:subject :$1 :verb :press :frame :default :object :$2}
   :doc/example ":alice presses Enter"}
  [ctx subject-str key-capture]
  (let [key-str (resolve-key-capture key-capture)]
    (with-subject-browser ctx subject-str
      (fn [browser] (bp/press-key! browser key-str)))))

;; --- Alert Actions (0.3.6) ---

(defstep #":([\w./-]+) accepts the alert"
  {:interface :web
   :svo {:subject :$1 :verb :accept-alert :frame :default :object nil}
   :doc/example ":alice accepts the alert"}
  [ctx subject-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/accept-alert! browser))))

(defstep #":([\w./-]+) dismisses the alert"
  {:interface :web
   :svo {:subject :$1 :verb :dismiss-alert :frame :default :object nil}
   :doc/example ":alice dismisses the alert"}
  [ctx subject-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/dismiss-alert! browser))))

;; --- Window Management Actions (0.3.6) ---

(defstep #":([\w./-]+) maximizes the window"
  {:interface :web
   :svo {:subject :$1 :verb :maximize :frame :default :object nil}
   :doc/example ":alice maximizes the window"}
  [ctx subject-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/maximize-window! browser))))

(defstep #":([\w./-]+) resizes the window to (\d+)x(\d+)"
  {:interface :web
   :svo {:subject :$1 :verb :resize :frame :dimensions
         :object nil :args {:width :$2 :height :$3}}
   :doc/example ":alice resizes the window to 1280x800"}
  [ctx subject-str width-str height-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/set-window-size! browser
                                        (parse-long width-str)
                                        (parse-long height-str)))))

(defstep #":([\w./-]+) switches to the next window"
  {:interface :web
   :svo {:subject :$1 :verb :switch-window :frame :default :object nil}
   :doc/example ":alice switches to the next window"}
  [ctx subject-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/switch-to-next-window! browser))))

;; sl-9cjbd: a window named by its address. The adapter makes ONE attempt
;; (`bp/switch-to-window-at!`); the wait is here, on the verify-class
;; deadline: windows are opened and closed by the app as it works, so
;; "none fits" and "several fit" are both not-yet until the deadline, where
;; the last one is the step's failure with every open window's address.
;; Both wordings live HERE and in the glossary's schema prose.

(def ^:private window-address-contains-pattern
  (re-pattern (str ":([\\w./-]+) switches to the window whose address contains (" value-re ")")))

(def ^:private window-address-matches-pattern
  (re-pattern (str ":([\\w./-]+) switches to the window whose address matches (" matcher-re ")")))

(defn- switch-to-window-at
  "Wait for exactly one open window whose address fits `rule`, and switch
   to it."
  [ctx subject-str rule]
  (with-subject-browser ctx subject-str
    (fn [browser]
      (step/poll-until ctx (fn [] {:value (bp/switch-to-window-at! browser rule)})
                       {:defaults verify-timing-defaults
                        :deadline-ms *retry-timeout-ms*
                        :retry-error? browser-errors/window-not-found-yet?
                        :default-type :web}))))

(defstep window-address-contains-pattern
  {:interface :web
   :svo {:subject :$1 :verb :switch-window :frame :address-contains :object nil
         :args {:text :$2}}
   :doc/example ":alice switches to the window whose address contains '/panel'"}
  [ctx subject-str text]
  (switch-to-window-at ctx subject-str {:contains text}))

(defstep window-address-matches-pattern
  {:interface :web
   :svo {:subject :$1 :verb :switch-window :frame :address-matches :object nil
         :args {:match :$2}}
   :doc/example ":alice switches to the window whose address matches /#\\/(settings|login)?$/"}
  [ctx subject-str match-str]
  (switch-to-window-at ctx subject-str {:matches match-str}))

;; --- Frame Actions (0.3.6) ---

(defstep switch-frame-pattern
  {:interface :web
   :svo {:subject :$1 :verb :switch-frame :frame :into :object :$2}
   :doc/example ":alice switches to frame {:id \"payment\"}"}
  [ctx subject-str locator-str]
  (with-subject-locator ctx subject-str locator-str (:interface step-meta)
    (fn [browser resolved] (bp/switch-to-frame! browser resolved))))

(defstep #":([\w./-]+) switches to the main frame"
  {:interface :web
   :svo {:subject :$1 :verb :switch-frame :frame :main :object nil}
   :doc/example ":alice switches to the main frame"}
  [ctx subject-str]
  (with-subject-browser ctx subject-str
    (fn [browser] (bp/switch-to-main-frame! browser))))

;; =============================================================================
;; Subject-Extracting Verification Steps
;; =============================================================================

;; --- Existing Verification Steps (0.3.5) ---

;; The on-page O slot is :object-kind :text (sl-90x5, mirroring :title's
;; sl-2sj6 fix): captured WITH its quotes via literal-re and normalized by
;; the engine's :text slot-kind (strip quotes, undouble '' per sl-jlqz), so
;; expected-text arrives here as plain text. The old pattern captured the
;; literal's interior, which destroyed the quote marker before the engine
;; saw it — the strict-mode false positive in every project with intents.
(defstep (re-pattern (str ":([\\w./-]+) should see (" literal-re ")"))
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :on-page :object :$2}
   :doc/example ":alice should see 'Welcome'"}
  [ctx subject-str expected-text]
  (let [[ctx' browser] (with-subject-query ctx subject-str)
        body-locator (locators/resolve-locator {:tag "body"})]
    (with-retry ctx'
      (fn []
        (let [actual (bp/get-text browser body-locator)]
          (when-not (.contains (str actual) expected-text)
            (throw (ex-info (str "Expected to see text '" expected-text "' on page but did not find it")
                             {:type :browser/assertion-failed
                              :expected expected-text
                              :actual (if (> (count actual) 200)
                                        (str (subs actual 0 200) "...")
                                        actual)}))))))
    ctx'))

(defn- count-matches
  "How many elements `locator-str` matches, for the count frames (`should
   see N X elements`, `waits for N X`). sl-8c3l: what the address matches —
   a bare intent address resolves to every match; a `[*]` address is the
   set of every match in every instance (sl-ww3a), counted flat.

   sl-lyxx: a resolver absence — X's root not rendered, an index past the
   instances, an empty parent collection, the same set `should not see`
   reads as absence (`resolver-absence-types`) — is a count of ZERO. Before,
   it was a not-yet that polled to the deadline, so `should see 0 X` failed
   where `should not see X` passed on the same page. Every other resolver
   throw (ambiguity, a zero index, an unknown reference) stays loud."
  [browser locator-str interface]
  (let [resolved (try
                   (resolve-target* browser locator-str interface {:terminal-all? true})
                   (catch clojure.lang.ExceptionInfo e
                     (if (some #(resolver-absence-types (:type %)) (:errors (ex-data e)))
                       ::absent
                       (throw e))))]
    (cond
      (= ::absent resolved) 0
      (target/targets? resolved) (count resolved)   ; a vector — count it
      :else (bp/element-count browser resolved))))

(defstep should-see-count-pattern
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :count
         :object :$3 :args {:count :$2}}
   :doc/example ":alice should see 3 {:css \".row\"} elements"}
  [ctx subject-str count-str locator-str]
  (let [expected (parse-long count-str)
        [ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (naming locator-str
          ;; sl-8c3l (F13): count what the address matches — a bare intent
          ;; address resolves to every match; a `[*]` address is the set of
          ;; every match in every instance (sl-ww3a), counted flat.
          (let [actual (count-matches browser locator-str (:interface step-meta))]
            (when-not (= expected actual)
              (throw (ex-info (str "Expected " expected " elements but found " actual)
                               {:type :browser/assertion-failed
                                :expected expected
                                :actual actual
                                :locator locator-str})))))))
    ctx'))

(defstep should-see-text-pattern
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :text
         :object :$2 :args {:text :$3}}
   :doc/example ":alice should see {:id \"banner\"} with text 'Success'"}
  [ctx subject-str locator-str expected-text]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))
                actual (bp/get-text browser resolved)]
            (when-not (.contains (str actual) expected-text)
              (throw (ex-info (str "Expected element text to contain '" expected-text
                                   "' but was '" actual "'")
                               {:type :browser/assertion-failed
                                :expected expected-text
                                :actual actual
                                :locator locator-str})))))))
    ctx'))

;; :capture (sl-zgna) — assert-plus-bind: read the element's text (same
;; wait-then-assert semantics as the should-see family), match the pattern,
;; merge its (?<name>...) named groups into the scenario data plane. The
;; matcher slot reaches this fn as bare regex source: the engine's
;; normalizer stripped an inline /…/ or resolved an Intent.element ref to
;; the element's declared :shape (sl-ectw, frame :arg-kinds :matcher);
;; embedded {binding} tokens interpolate as regex-quoted literals inside
;; attempt-capture. A no-match throws :bindings/capture-failure — retryable
;; here (the DOM may still be settling), surfacing on exhaustion with the
;; pattern, an excerpt of the text actually seen, and the locator: it fails
;; as though the subject could not see that text. An unresolved embedded
;; token is NOT retryable and fails fast.
(defn- capture-element-text!
  "The :capture exec shared by both frames: resolve O, read its text,
   capture `match-str` (bare regex source) into the data plane."
  [ctx' browser locator-str match-str interface]
  (with-retry ctx'
    (fn []
      (naming locator-str
        (let [resolved (resolve-element* ctx' browser locator-str interface)
              actual (bp/get-text browser resolved)]
          (try
            (bindings/capture! ctx' match-str actual)
            (catch clojure.lang.ExceptionInfo e
              (if (= :bindings/capture-failure (:type (ex-data e)))
                (throw (ex-info (ex-message e)
                                (assoc (ex-data e) :locator locator-str)
                                e))
                (throw e)))))))))

(defstep capture-pattern
  {:interface :web
   :svo {:subject :$1 :verb :capture :frame :matching
         :object :$2 :args {:match :$3}}
   :doc/example ":alice captures {:id \"total\"} matching /(?<amount>[0-9.]+)/"}
  [ctx subject-str locator-str match-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (capture-element-text! ctx' browser locator-str match-str
                           (:interface step-meta))))

;; :capture :default (sl-ectw) — `captures O` with no matching clause: the
;; pattern is O's declared :shape, read through the same classifier the
;; lint ran at plan time (a missing shape or binding is a plan error there;
;; here it would be a hand-rolled bind, and fails the step structurally).
(defstep capture-shape-pattern
  {:interface :web
   :svo {:subject :$1 :verb :capture :frame :default
         :object :$2 :args {}}
   :doc/example ":alice captures Checkout.total"}
  [ctx subject-str locator-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)
        shape (bindings/resolve-matcher locator-str (intent-state/get-intents)
                                        (:interface step-meta))]
    (if-let [err (:error shape)]
      (throw (ex-info (:message err) err))
      (capture-element-text! ctx' browser locator-str
                             (get-in shape [:ok :pattern])
                             (:interface step-meta)))))

;; :see :matching (sl-gwru) — assert-only: the :capture exec verbatim
;; (same attempt-capture core, so the two frames can never drift into a
;; second matcher path) with the bound ctx DISCARDED — asserts, binds
;; nothing. Format assertions (order-number shapes, prices, dates) get a
;; frame that doesn't pollute the binding namespace. Named groups in
;; this slot are rejected at plan time by the bindings lint (clause 4:
;; a producer marker is never quietly ignored); all-unnamed is the
;; expected shape. An Intent.element ref to a declared :shape IS admitted
;; here (sl-ectw): the reader sees a structure marker, not a producer
;; marker; the engine resolves it to the shape's source and this frame
;; still binds nothing. Embedded {binding} tokens still interpolate — an
;; unresolved one fails fast, non-retryable, exactly like :capture.
(defstep should-see-matching-pattern
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :matching
         :object :$2 :args {:match :$3}}
   :doc/example ":alice should see {:id \"total\"} matching /\\d+ items/"}
  [ctx subject-str locator-str match-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))
                actual (bp/get-text browser resolved)]
            (when-not (bindings/attempt-capture ctx' match-str actual)
              (throw (ex-info (str "Expected element text to match /" match-str
                                   "/ but it did not")
                              {:type :browser/assertion-failed
                               :pattern match-str
                               :actual actual
                               :locator locator-str})))))))
    ctx'))

;; -----------------------------------------------------------------------------
;; :capture on the page address (sl-rl57)
;; -----------------------------------------------------------------------------

(def ^:private address-prefix-re
  "`scheme://authority` at the head of an address as a browser reports it.
   Plain string work on purpose — the same split on both backends, and no
   parser that could refuse what the browser said."
  #"^[A-Za-z][A-Za-z0-9+.-]*://[^/?#]*")

(defn- split-address
  "Split an address into its raw parts, {:path :query :fragment}: the first
   `#` starts the fragment; the first `?` before it starts the query; the
   path is what follows the `scheme://authority` prefix (\"/\" when empty).
   nil when the address has no such prefix (about:blank, data:, …) — a
   browser that has not opened anything, which the part frames report as
   the ordinary capture failure naming the address."
  [address]
  (let [s (str address)]
    (when-let [prefix (re-find address-prefix-re s)]
      (let [after (subs s (count prefix))
            hash-at (str/index-of after "#")
            [before-hash fragment] (if hash-at
                                     [(subs after 0 hash-at) (subs after (inc hash-at))]
                                     [after nil])
            query-at (str/index-of before-hash "?")
            [path query] (if query-at
                           [(subs before-hash 0 query-at) (subs before-hash (inc query-at))]
                           [before-hash nil])]
        {:path (if (str/blank? path) "/" path)
         :query query
         :fragment fragment}))))

(defn- hex-digit [b]
  (let [c (char b)]
    (cond (<= (int \0) (int c) (int \9)) (- (int c) (int \0))
          (<= (int \a) (int c) (int \f)) (+ 10 (- (int c) (int \a)))
          (<= (int \A) (int c) (int \F)) (+ 10 (- (int c) (int \A)))
          :else nil)))

(defn- utf-8-decode
  "The Encoding Standard's UTF-8 decoder (sl-azgh (a); the one
   `URLSearchParams` runs, https://encoding.spec.whatwg.org/#utf-8-decoder),
   written out rather than trusting the JDK's: the JDK reads %ED%A0%80 as
   ONE malformed run where the standard gives three U+FFFD. The rule: a
   lead byte fixes how many continuation bytes follow and narrows the
   range the FIRST of them may take (E0: A0-BF, ED: 80-9F, F0: 90-BF,
   F4: 80-8F; otherwise 80-BF). A byte outside the range is one U+FFFD
   and is read again as a fresh byte; a sequence cut short at the end is
   one U+FFFD. No BOM is stripped."
  ^String [^bytes bs]
  (let [sb (StringBuilder.)
        n (alength bs)
        fffd 0xFFFD]
    (loop [i 0 cp 0 needed 0 seen 0 lower 0x80 upper 0xBF]
      (if (>= i n)
        (do (when (pos? needed) (.appendCodePoint sb fffd))
            (str sb))
        (let [b (bit-and 0xFF (aget bs i))]
          (if (zero? needed)
            (cond
              (<= b 0x7F) (do (.appendCodePoint sb b) (recur (inc i) 0 0 0 0x80 0xBF))
              (<= 0xC2 b 0xDF) (recur (inc i) (bit-and b 0x1F) 1 0 0x80 0xBF)
              (<= 0xE0 b 0xEF) (recur (inc i) (bit-and b 0x0F) 2 0
                                      (if (= b 0xE0) 0xA0 0x80)
                                      (if (= b 0xED) 0x9F 0xBF))
              (<= 0xF0 b 0xF4) (recur (inc i) (bit-and b 0x07) 3 0
                                      (if (= b 0xF0) 0x90 0x80)
                                      (if (= b 0xF4) 0x8F 0xBF))
              :else (do (.appendCodePoint sb fffd) (recur (inc i) 0 0 0 0x80 0xBF)))
            (if-not (<= lower b upper)
              ;; refused: one U+FFFD for the cut sequence, and this byte
              ;; is read again from the start (i is not advanced)
              (do (.appendCodePoint sb fffd) (recur i 0 0 0 0x80 0xBF))
              (let [cp (bit-or (bit-shift-left cp 6) (bit-and b 0x3F))
                    seen (inc seen)]
                (if (= seen needed)
                  (do (.appendCodePoint sb (int cp)) (recur (inc i) 0 0 0 0x80 0xBF))
                  (recur (inc i) cp needed seen 0x80 0xBF))))))))))

(defn www-form-decode
  "Decode a query name or value by the WHATWG `application/x-www-form-
   urlencoded` parser (sl-1f1f; the rule `URLSearchParams` uses): `+` is a
   space; `%XX` (two hex digits) is that byte, and a `%` not followed by
   two hex digits stays a `%`; the bytes are then UTF-8 decoded without
   BOM, a sequence that is not UTF-8 becoming U+FFFD. Never throws."
  [^String s]
  (let [in (.getBytes (str/replace s "+" " ") java.nio.charset.StandardCharsets/UTF_8)
        n (alength in)
        out (java.io.ByteArrayOutputStream. n)]
    (loop [i 0]
      (when (< i n)
        (let [b (aget in i)
              hi (when (and (= b (byte 37)) (< (+ i 2) n)) (hex-digit (aget in (inc i))))
              lo (when hi (hex-digit (aget in (+ i 2))))]
          (if (and hi lo)
            (do (.write out (int (+ (* 16 hi) lo))) (recur (+ i 3)))
            (do (.write out (int b)) (recur (inc i)))))))
    (utf-8-decode (.toByteArray out))))

(defn- query-parameter
  "The FIRST pair named `param-name` in a raw query string — its value RAW,
   exactly as in the address (sl-1f1f), or WHATWG-decoded when `decode?` —
   or nil when no pair has that name. Names compare decoded on both
   frames: a name is looked up, not replayed. `?flag` and `?tab=` are both
   present with an empty value; only a missing name is absent. Repeated
   names: the first is read (the rest are out of scope — Chair ruling
   2026-11-18)."
  [query param-name decode?]
  (when query
    (some (fn [pair]
            (let [[k v] (str/split pair #"=" 2)]
              (when (= param-name (www-form-decode k))
                (if decode? (www-form-decode (or v "")) (or v "")))))
          (remove str/blank? (str/split query #"&")))))

(defn- cap-first [s]
  (str (str/upper-case (subs s 0 1)) (subs s 1)))

(defn- address-part-noun
  "The noun phrase of a part, for messages; the parameter's names its key."
  [part param-name]
  (case part
    :address address-noun
    :path address-path-noun
    :parameter (str address-parameter-noun " '" param-name "'")
    :decoded-parameter (str address-decoded-parameter-noun " '" param-name "'")
    :fragment address-fragment-noun))

(defn- address-part
  "Read one part of `address` for the page-address frames: {:ok <text>} or
   {:absent <message>}. Absence (no such parameter or fragment yet, or an
   address with no scheme://authority to split) is a not-yet to the poll —
   the app may set it after the click returned — and, on exhaustion, the
   failure, naming the address."
  [part address param-name]
  (let [parts (split-address address)
        was (str " — the address was " address)]
    (case part
      :address {:ok address}
      :path (if parts
              {:ok (:path parts)}
              {:absent (str (cap-first address-noun) " has no path to read" was)})
      (:parameter :decoded-parameter)
      (if-some [v (query-parameter (:query parts) param-name (= :decoded-parameter part))]
        {:ok v}
        {:absent (str (cap-first address-noun) " has no parameter '"
                      param-name "'" was)})
      :fragment (if-some [f (:fragment parts)]
                  {:ok f}
                  {:absent (str (cap-first address-noun) " has no fragment" was)}))))

(defn- capture-from-address!
  "The exec shared by the four page-address frames: read the address
   (`bp/get-url` — the document's current address on both backends, so a
   single-page app's pushState shows), take `part`, match `match-str`
   (bare regex source, find semantics, embedded {binding} tokens
   interpolated as literals) and merge its named groups into the data
   plane. Polls like `captures O matching`: a no-match or an absent part is
   :bindings/capture-failure, retryable, and on exhaustion the failure
   carries the address read, the part and the pattern."
  [ctx' browser part param-name match-str]
  (with-retry ctx'
    (fn []
      (let [address (str (bp/get-url browser))
            {:keys [ok absent]} (address-part part address param-name)
            fail (fn [message text]
                   (throw (ex-info message
                                   {:type :bindings/capture-failure
                                    :message message
                                    :pattern match-str
                                    :part part
                                    :address address
                                    :text text})))]
        (when absent (fail absent nil))
        (or (:ctx (bindings/attempt-capture ctx' match-str ok))
            (fail (str (cap-first (address-part-noun part param-name))
                       " did not match /" match-str "/ — "
                       (if (= :address part)
                         (str "the address was " address)
                         (str "it was '" ok "' (address " address ")")))
                  ok))))))

(defstep capture-address-pattern
  {:interface :web
   :svo {:subject :$1 :verb :capture :frame :address :object nil
         :args {:match :$2}}
   :doc/example ":alice captures the page address matching /(?<articleAddress>\\/article\\/.+)/"}
  [ctx subject-str match-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (capture-from-address! ctx' browser :address nil match-str)))

(defstep capture-address-path-pattern
  {:interface :web
   :svo {:subject :$1 :verb :capture :frame :path :object nil
         :args {:match :$2}}
   :doc/example ":alice captures the page address path matching /(?<articlePath>\\/article\\/.+)/"}
  [ctx subject-str match-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (capture-from-address! ctx' browser :path nil match-str)))

;; The name arrives normalized by the engine's :value kind (quotes
;; stripped, a {binding} resolved), so the body sees the bare key.
(defstep capture-address-parameter-pattern
  {:interface :web
   :svo {:subject :$1 :verb :capture :frame :parameter :object nil
         :args {:name :$2 :match :$3}}
   :doc/example ":alice captures the page address parameter 'tab' matching /(?<tab>.*)/"}
  [ctx subject-str param-name match-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (capture-from-address! ctx' browser :parameter param-name match-str)))

(defstep capture-address-decoded-parameter-pattern
  {:interface :web
   :svo {:subject :$1 :verb :capture :frame :decoded-parameter :object nil
         :args {:name :$2 :match :$3}}
   :doc/example ":alice captures the decoded page address parameter 'q' matching /(?<q>.*)/"}
  [ctx subject-str param-name match-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (capture-from-address! ctx' browser :decoded-parameter param-name match-str)))

(defstep capture-address-fragment-pattern
  {:interface :web
   :svo {:subject :$1 :verb :capture :frame :fragment :object nil
         :args {:match :$2}}
   :doc/example ":alice captures the page address fragment matching /(?<anchor>.*)/"}
  [ctx subject-str match-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (capture-from-address! ctx' browser :fragment nil match-str)))

(defstep should-see-value-pattern
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :value
         :object :$2 :args {:value :$3}}
   :doc/example ":alice should see {:id \"qty\"} with value '3'"}
  [ctx subject-str locator-str expected-value]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))
                actual (bp/get-value browser resolved)]
            (when-not (= expected-value actual)
              (throw (ex-info (str "Expected element value '" expected-value
                                   "' but was '" actual "'")
                               {:type :browser/assertion-failed
                                :expected expected-value
                                :actual actual
                                :locator locator-str})))))))
    ctx'))

(defstep should-see-attr-pattern
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :attribute
         :object :$2 :args {:attribute :$3 :value :$4}}
   :doc/example ":alice should see {:id \"link\"} with attribute 'href' equal to '/home'"}
  [ctx subject-str locator-str attr-name expected-value]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))
                actual (bp/get-attribute browser resolved attr-name)]
            (when-not (= expected-value actual)
              (throw (ex-info (str "Expected attribute '" attr-name "' to be '" expected-value
                                   "' but was '" actual "'")
                               {:type :browser/assertion-failed
                                :expected expected-value
                                :actual actual
                                :attribute attr-name
                                :locator locator-str})))))))
    ctx'))

(defstep should-see-enabled-pattern
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :enabled :object :$2}
   :doc/example ":alice should see {:id \"submit\"} enabled"}
  [ctx subject-str locator-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))]
            (when-not (bp/enabled? browser resolved)
              (throw (ex-info (str "Expected element to be enabled: " locator-str)
                               {:type :browser/assertion-failed
                                :locator locator-str})))))))
    ctx'))

(defstep should-see-disabled-pattern
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :disabled :object :$2}
   :doc/example ":alice should see {:id \"submit\"} disabled"}
  [ctx subject-str locator-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))]
            (when (bp/enabled? browser resolved)
              (throw (ex-info (str "Expected element to be disabled: " locator-str)
                               {:type :browser/assertion-failed
                                :locator locator-str})))))))
    ctx'))

(defstep should-see-locator-pattern
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :visible :object :$2}
   :doc/example ":alice should see {:id \"profile\"}"}
  [ctx subject-str locator-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))]
            (when-not (bp/visible? browser resolved)
              (throw (ex-info (str "Expected element to be visible: " locator-str)
                               {:type :browser/assertion-failed
                                :locator locator-str})))))))
    ctx'))

(defstep should-not-see-pattern
  {:interface :web
   :svo {:subject :$1 :verb :not-see :frame :invisible :object :$2}
   :doc/example ":alice should not see {:id \"error\"}"}
  [ctx subject-str locator-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)
        ;; `look` answers nil when nothing is visible, else what was seen:
        ;; true for one element, [visible total] for a `[*]` set.
        look (fn []
               (let [resolved (try
                                (naming locator-str
                                  (resolve-target* browser locator-str (:interface step-meta)))
                                (catch clojure.lang.ExceptionInfo e
                                  ;; A resolver absence — an index past the matches, an element
                                  ;; or root that matched nothing, an empty collection (sl-k22l)
                                  ;; — means the element isn't present: exactly what "should
                                  ;; not see" asserts. Ambiguity is still a throw, and so is
                                  ;; a zero index (sl-zg4q): `[0]` names no member, so it is a
                                  ;; reference that cannot be read, never absence — planning
                                  ;; refuses it first; this is the backstop.
                                  (let [errs (:errors (ex-data e))]
                                    (if (some #(resolver-absence-types (:type %)) errs)
                                      ::absent
                                      (throw e)))))]
                 (cond
                   (= ::absent resolved) nil
                   ;; sl-3hdd: a `[*]` address is a SET (every match in every
                   ;; instance); none of it may be visible. Empty passes.
                   (target/targets? resolved)
                   (let [seen (count (filter #(naming locator-str (bp/visible? browser %))
                                             resolved))]
                     (when (pos? seen) [seen (count resolved)]))
                   :else
                   (naming locator-str (bp/visible? browser resolved)))))]
    ;; sl-g42r: this negation is not polled, so a member that went stale
    ;; between the find and the look has no retry loop to send it round
    ;; again; `looking-again-on-stale` is that, and only that.
    ;; sl-y10f: and since it is neither polled nor run through
    ;; `with-subject-browser`, the look carries the transport's own
    ;; classification here — a driver that never answered is unobserved
    ;; (exit 4), as under `should see`, not a failed step.
    (when-let [seen (browser-errors/classify-observation
                     #(looking-again-on-stale ctx' look))]
      (throw (ex-info (str "Expected element to NOT be visible: " locator-str
                           (when (vector? seen)
                             (str " (" (first seen) " of " (second seen) " matches visible)")))
                       ;; sl-ne6x: an un-polled negation never passes through the retry
                       ;; kernel, so the assertion class is stamped at the site.
                       {:type :browser/assertion-failed
                        :error/class :assertion
                        :locator locator-str})))
    ctx'))

;; Region-level location assertion (sl-q81m ruling): the object is a BARE
;; intent ref (resolved via the intent's :location + :base-url) or a QUOTED
;; literal URL/path (sl-iseq: quoted = literal, always; bare = ref);
;; match = normalized path + fragment, query stripped, host ignored. Only
;; the ref reads its declared :path as a pattern (sl-ltlf); a quoted literal
;; or a captured {binding} is compared segment by segment (sl-ryjr). For
;; structural full-URL equality use "should be on exactly".
(defstep (re-pattern (str ":([\\w./-]+) should be on (" location-re ")"))
  {:interface :web
   :svo {:subject :$1 :verb :be :frame :at :object :$2}
   :doc/example ":alice should be on '/dashboard'"}
  [ctx subject-str expected]
  ;; sl-ryjr: only a bare ref reaches a declared pattern; a quoted literal
  ;; or a captured {binding} (quote-wrapped by the engine) is an address.
  (let [expected-url (resolve-location-object ctx expected)
        literal? (not (intent-resolve/location-ref? expected))
        [ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (let [actual (str (bp/get-url browser))]
          (when-let [mismatch (url-match/region-match expected-url actual {:literal? literal?})]
            (throw (ex-info (:message mismatch)
                            (assoc mismatch :type :browser/assertion-failed)))))))
    ctx'))

;; Structural full-URL equality (sl-q81m): scheme+host + exact path + exact
;; fragment + query as an ordered multimap (cross-key order insignificant,
;; duplicate-key value order significant). The object is a quoted literal —
;; captured WITH its quotes, sl-yh7/sl-ka80: quoted = literal, always — or a
;; captured {binding} token (magic-link flows; the engine resolves it and
;; quote-wraps, so both arrive quoted and are unquoted here). Named-location
;; refs stay excluded: resolution IS normalization, so a ref is nonsensical
;; under structural equality. Percent-encoding and host-case rules are
;; deferred: exotic matching = custom step assertion.
(defstep (re-pattern (str ":([\\w./-]+) should be on exactly (" value-re ")"))
  {:interface :web
   :svo {:subject :$1 :verb :be :frame :at-exactly :object :$2}
   :doc/example ":alice should be on exactly '/dashboard?tab=1'"}
  [ctx subject-str expected]
  ;; sl-34ec: a schemeless literal resolves against :base-url first, making
  ;; relative exact expectations expressible ('/login?a=1' without hardcoding
  ;; a host). Without a usable :base-url the RAW literal goes to exact-match,
  ;; whose :not-a-full-url mismatch teaches the exits; a configured-but-
  ;; unparseable :base-url is a config error and throws.
  (let [literal (unquote-literal expected)
        base-url (:base-url (cap/get-run-interface-config
                             ctx (step/interface-instance ctx :web)))
        resolved (url-match/resolve-literal literal base-url)
        expected-url (cond
                       (:ok resolved)
                       (:ok resolved)

                       (= :intent/invalid-base-url
                          (get-in resolved [:error :type]))
                       (throw (ex-info (get-in resolved [:error :message])
                                       (:error resolved)))

                       :else literal)
        [ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (let [actual (str (bp/get-url browser))]
          (when-let [mismatch (url-match/exact-match expected-url actual)]
            (throw (ex-info (:message mismatch)
                            (assoc mismatch :type :browser/assertion-failed)))))))
    ctx'))

;; The title O slot is :object-kind :text (sl-2sj6): captured WITH its
;; quotes via value-re — quoted literal or {binding} token — and
;; normalized by the engine's :text slot-kind (strip quotes / resolve
;; token), so expected-title arrives here as plain text. The old pattern
;; stripped quotes in the capture group, which destroyed the marker
;; before the engine saw it (the clause-4 violation behind the
;; strict-mode false positive).
(defstep (re-pattern (str ":([\\w./-]+) should see the title (" value-re ")"))
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :title :object :$2}
   :doc/example ":alice should see the title 'Home'"}
  [ctx subject-str expected-title]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (let [actual (bp/get-title browser)]
          (when-not (= expected-title actual)
            (throw (ex-info (str "Expected page title '" expected-title "' but was '" actual "'")
                             {:type :browser/assertion-failed
                              :expected expected-title
                              :actual actual}))))))
    ctx'))

;; --- Alert Verification Steps (0.3.6) ---

;; sl-fgh0: the two backends say "no alert" differently — WebDriver throws
;; (no such alert), Playwright answers nil — and each alert assertion read
;; one of them: the bare `should see an alert` passed vacuously on
;; Playwright, and `should see an alert with …` failed fast on WebDriver
;; instead of polling for an alert the page raises a moment later. One
;; reading for both: nil means none, and none is a not-yet to the poll.
(defn- no-alert-answer?
  "The driver's own word for 'there is no alert': WebDriver's W3C code
   `no such alert`, readable through the adapter boundary. Nothing else —
   a dead session, a lost driver, a transport timeout are failures of the
   READ, not an absent alert, and reach the ordinary driver-failure
   classification (the swallow sl-agwn removed elsewhere; Tower's F1 on
   sl-fgh0)."
  [e]
  (= "no such alert" (browser-errors/webdriver-error-code e)))

(defn- alert-text-or-none
  "The open alert's text, or nil when there is none — whichever way the
   backend says so: Playwright answers nil, WebDriver answers
   `no such alert`. Any other failure of the read is rethrown as itself."
  [browser]
  (try (bp/get-alert-text browser)
       (catch clojure.lang.ExceptionInfo e
         (if (no-alert-answer? e) nil (throw e)))))

(defstep (re-pattern (str ":([\\w./-]+) should see an alert with (" value-re ")"))
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :alert-with-text
         :object nil :args {:text :$2}}
   :doc/example ":alice should see an alert with 'Are you sure?'"}
  [ctx subject-str expected-text]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (let [actual (alert-text-or-none browser)]
          (when-not (.contains (str actual) expected-text)
            (throw (ex-info (if (nil? actual)
                              (str "Expected an alert containing '" expected-text
                                   "' but no alert is open")
                              (str "Expected alert text to contain '" expected-text
                                   "' but was '" actual "'"))
                             {:type :browser/assertion-failed
                              :expected expected-text
                              :actual actual}))))))
    ctx'))

(defstep #":([\w./-]+) should see an alert"
  {:interface :web
   :svo {:subject :$1 :verb :see :frame :alert :object nil}
   :doc/example ":alice should see an alert"}
  [ctx subject-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-retry ctx'
      (fn []
        (when (nil? (alert-text-or-none browser))
          (throw (ex-info "Expected an alert to be present but none was found"
                          {:type :browser/assertion-failed})))))
    ctx'))

;; =============================================================================
;; Await Steps (sl-jsn) — :wait verb frames
;; =============================================================================

;; :wait :duration — sleep for DURATION seconds (decimal allowed for
;; sub-second precision). Implicit-object :time per glossary; no browser
;; session required (purely time-based).
(defstep wait-duration-pattern
  {:interface :web
   :svo {:subject :$1 :verb :wait :frame :duration
         :object nil :args {:duration :$2}}
   :doc/example ":alice waits 2 seconds"}
  [ctx _subject-str seconds-str]
  (Thread/sleep (long (* 1000 (Double/parseDouble seconds-str))))
  ctx)

;; :wait :for-element — block until element becomes visible (mirror of :see :visible).
(defstep wait-for-element-pattern
  {:interface :web
   :svo {:subject :$1 :verb :wait :frame :for-element :object :$2}
   :doc/example ":alice waits for {:id \"spinner\"}"}
  [ctx subject-str locator-str]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-await ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))]
            (when-not (bp/visible? browser resolved)
              (throw (ex-info (str "Waited but element never became visible: " locator-str)
                              {:type    :browser/assertion-failed
                               :locator locator-str})))))))
    ctx'))

;; :wait :for-text — block until element contains the expected text
;; (mirror of :see :text).
(defstep wait-for-text-pattern
  {:interface :web
   :svo {:subject :$1 :verb :wait :frame :for-text
         :object :$2 :args {:text :$3}}
   :doc/example ":alice waits for {:id \"status\"} to show 'Done'"}
  [ctx subject-str locator-str expected-text]
  (let [[ctx' browser] (with-subject-query ctx subject-str)]
    (with-await ctx'
      (fn []
        (naming locator-str
          (let [resolved (resolve-element* ctx' browser locator-str (:interface step-meta))
                actual (bp/get-text browser resolved)]
            (when-not (.contains (str actual) expected-text)
              (throw (ex-info (str "Waited but element text never contained '" expected-text
                                   "' (last seen: '" actual "')")
                              {:type     :browser/assertion-failed
                               :expected expected-text
                               :actual   actual
                               :locator  locator-str})))))))
    ctx'))

;; :wait :for-count — block until N matching elements exist (mirror of :see :count).
(defstep wait-for-count-pattern
  {:interface :web
   :svo {:subject :$1 :verb :wait :frame :for-count
         :object :$3 :args {:count :$2}}
   :doc/example ":alice waits for 3 {:css \".result\"}"}
  [ctx subject-str count-str locator-str]
  (let [expected (parse-long count-str)
        [ctx' browser] (with-subject-query ctx subject-str)]
    (with-await ctx'
      (fn []
        (naming locator-str
          (let [actual (count-matches browser locator-str (:interface step-meta))]
            (when-not (= expected actual)
              (throw (ex-info (str "Waited but element count never reached " expected
                                   " (last seen: " actual ")")
                              {:type     :browser/assertion-failed
                               :expected expected
                               :actual   actual
                               :locator  locator-str})))))))
    ctx'))
