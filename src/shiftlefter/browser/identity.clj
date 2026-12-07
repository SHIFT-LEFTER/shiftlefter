(ns shiftlefter.browser.identity
  "The browser side of the declared-identity check (sl-37b2): the ONE helper
   on the resolve path, plus the two backend readers behind
   `IBrowser/computed-identity`.

   ## The helper (`check!`)

   Called by the stepdefs' `resolve-element*` once per resolution, BEFORE
   the op and in the same place for every element-taking op:

   - no `:role`/`:name` declared on the terminal element, or the kind at
     `:off` → returns the target untouched: no read, no driver command, no
     record (pin a: undeclared == today);
   - else ONE `computed-identity` call; its outcome becomes a record on the
     per-step accumulator (`*outcomes*`): confirmed, a drift/missing
     finding, or an unverified finding. `intent.identity/lift-findings`
     decides at step end what the step carries (the last record per ref;
     an :absent pre-read lifts as unverified only when the op then passed).

   Why before the op: there is no single post-op seam, and a click that
   navigates or re-renders would make a post-op read report false drift.
   The read is non-waiting, so a missing element keeps the op's own error
   class and message; the read never times out and never throws for
   absence or staleness.

   ## The readers

   `etaoin-read` and `playwright-read` are pure functions of the adapter's
   native objects, kept here so the whole feature excises in one clip
   (pin g); each adapter's protocol method is a one-line delegation.
   Both retry ONCE on a failed read and answer `:unverified` with the
   reason when the retry fails too (pin f). Neither runs a hand-rolled
   accname script: WebDriver's W3C Get Computed Role / Get Computed Label
   endpoints and Playwright's own role engine are the only sources."
  (:require [clojure.string :as str]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.intent.identity :as id]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.intent.resolve :as ir]
            [shiftlefter.step :as step]))

;; -----------------------------------------------------------------------------
;; Per-step accumulator
;; -----------------------------------------------------------------------------

(def ^:private record!
  "One record per declared resolution onto the step's accumulator
   (`shiftlefter.step/*identity-outcomes*`, bound by the step loop; a bare
   REPL resolution still reads, nothing carries it)."
  step/record-identity-outcome!)

;; -----------------------------------------------------------------------------
;; The helper
;; -----------------------------------------------------------------------------

(defn declared-identity
  "The `{:role :name}` the intents glossary declares on the terminal
   element of `ref-str`, or nil (undeclared, unknown, unparsable, or not an
   intent reference at all — an EDN locator declares nothing)."
  [intents ref-str]
  (when (and intents (string? ref-str) (not (str/starts-with? ref-str "{")))
    (let [parsed (ir/parse-intent-ref ref-str)]
      (when-not (:error parsed)
        (when-let [{:keys [intent element]} (ir/terminal-element intents (:ok parsed))]
          (loader/get-identity intents intent element))))))

(defn failure
  "The ex-info `check!` throws at `:error` for a failing `finding` (sl-9qli,
   sl-mons): type = the finding's type, `:error/class` = `id/failure-class`
   (`:assertion` for a drift or a missing value — the witness answered and
   the answer missed; `:observation` for an unverified read — no answer
   existed), the finding's own keys beside it, message = `id/format-finding`
   (the lint line without its occurrence count)."
  [finding]
  (ex-info (id/format-finding finding)
           (assoc finding :error/class (id/failure-class finding) :finding finding)))

(defn check!
  "The one identity call on the resolve path. `target` is a single resolved
   target (`{:q}` / `{:el}`); returns it unchanged — except at `:error`.
   `level` is the effective `:identity-drift` enforcement level.

   The outcome is always RECORDED first (so the step's `:identity-findings`,
   the inline orange line and the run-level tally see it whatever happens
   next). Then, at `:error`, a `:identity/drift`, `:identity/missing` or
   `:identity/unverified` finding THROWS `failure` instead of returning the
   target (sl-9qli; unverified since sl-mons): the op does not run on an
   element that is not shown to be the one the glossary declared. The
   browser step path treats that throw as a retryable oracle signal within
   the step's deadline (a transient label settles, a stale read can be made
   again; a real drift fails as an assertion, a read that never becomes
   possible as an observation, after one poll timeout). The `:absent`
   pre-read never throws at any level — the element is not there yet, and
   the op's own error stays the truth. At `:warn` nothing throws."
  [browser intents ref-str interface target level]
  (when-not (= :off level)
    (when-let [declared (declared-identity intents ref-str)]
      (let [outcome (bp/computed-identity browser target declared)
            finding (id/outcome->finding ref-str interface declared outcome)]
        (record! (or finding (id/confirmed ref-str interface)))
        (when (and (= :error level) finding (id/fails-at-error? finding))
          (throw (failure finding))))))
  target)

;; -----------------------------------------------------------------------------
;; WebDriver / Etaoin reader
;; -----------------------------------------------------------------------------

(defn- no-such-element?
  "Etaoin's throw for a `{:q}` that matches nothing right now."
  [e]
  (let [data (ex-data e)
        err (or (get-in data [:response :value :error])
                (get-in data [:response :error]))]
    (or (= "no such element" err)
        (str/includes? (str (ex-message e)) "no such element"))))

(defn- reason-of [e]
  (cond
    (no-such-element? e) "element gone before the read"
    (browser-errors/transient-dom-error? e) "element stale at read time"
    :else (str "driver error at read time: " (ex-message e))))

(defn etaoin-read
  "Read the pair through the W3C Get Computed Role / Get Computed Label
   endpoints. `find` is a thunk that yields the element id for the target
   (the adapter's own `{:q}` find or the `{:el}` handle; a `{:q}` that
   matches nothing throws etaoin's no-such-element, which answers
   `:absent`). `get` is `(fn [el leaf] value)` over `etaoin.api/execute`.
   One re-find-and-retry on any error; a second error is `:unverified`
   with the reason."
  [find get]
  (letfn [(attempt []
            (let [el (find)]
              {:outcome :read :role (get el :computedrole) :name (get el :computedlabel)}))]
    (try
      (attempt)
      (catch Exception e1
        (cond
          (no-such-element? e1) {:outcome :absent}
          ;; sl-jmks: two matches is the author's error, not a read to retry
          ;; or report as unverified — the step names it.
          (= :browser/ambiguous-target (:type (ex-data e1))) (throw e1)
          :else
          (try
            (attempt)
            (catch Exception e2
              (if (no-such-element? e2)
                {:outcome :absent}
                {:outcome :unverified :reason (reason-of e2)}))))))))

;; -----------------------------------------------------------------------------
;; Playwright reader
;; -----------------------------------------------------------------------------

(defn- yaml-single-quoted
  "Read a YAML single-quoted scalar starting at index 0 of `s` (which opens
   with '): `''` is one ', every other character — a backslash included —
   is itself. Returns [text rest-after-the-closing-quote], or nil when the
   quote never closes."
  [^String s]
  (let [n (count s) sb (StringBuilder.)]
    (loop [i 1]
      (when (< i n)
        (let [c (.charAt s i)]
          (if (= c \')
            (if (and (< (inc i) n) (= \' (.charAt s (inc i))))
              (do (.append sb \') (recur (+ i 2)))
              [(str sb) (subs s (inc i))])
            (do (.append sb c) (recur (inc i)))))))))

(defn- json-string
  "Read a JSON string starting at index 0 of `s` (which opens with \"), by
   JSON's escapes: \\\" \\\\ \\/ \\b \\f \\n \\r \\t \\uXXXX. Returns
   [text rest-after-the-closing-quote], or nil when it is not one."
  [^String s]
  (let [n (count s) sb (StringBuilder.)]
    (loop [i 1]
      (when (< i n)
        (let [c (.charAt s i)]
          (cond
            (= c \") [(str sb) (subs s (inc i))]
            (= c \\)
            (when (< (inc i) n)
              (let [e (.charAt s (inc i))]
                (if (= e \u)
                  (when (<= (+ i 6) n)
                    (when-let [cp (try (Integer/parseInt (subs s (+ i 2) (+ i 6)) 16)
                                       (catch NumberFormatException _ nil))]
                      (.append sb (char cp))
                      (recur (+ i 6))))
                  (when-let [ch (case e \" \" \\ \\ \/ \/ \b \backspace \f \formfeed
                                  \n \newline \r \return \t \tab nil)]
                    (.append sb ch)
                    (recur (+ i 2))))))
            :else (do (.append sb c) (recur (inc i)))))))))

(def ^:private key-tail-re
  "What may follow the role and name inside a snapshot key: attributes."
  #"^(?:\s+\[[^\]]*\])*\s*$")

(defn- parse-snapshot-key
  "`role`, then optionally a space and the name as a JSON string, then
   attributes. {:role :name} or nil."
  [^String key]
  (when-let [[_ role tail] (re-matches #"(?s)([a-z]+)(.*)" key)]
    (if (str/starts-with? tail " \"")
      (when-let [[nm after] (json-string (subs tail 1))]
        (when (re-matches key-tail-re after) {:role role :name nm}))
      (when (re-matches key-tail-re tail) {:role role :name ""}))))

(defn- snapshot-line
  "The first line of a snapshot as {:role :name :after}, read by the rules
   Playwright's serializer writes it with (sl-xjoo; driver 1.65.0,
   coreBundle.js renderAriaSnapshotAsYaml): `- ` + KEY, then optionally
   `:` and a value or children. KEY is `role`, then ` ` + JSON.stringify(name)
   when the name is non-empty and at most 900 characters, then ` [attr]`…;
   it is wrapped in YAML single quotes whenever it would need quoting
   (`: `, ` #`, a brace, a backtick, …). An unquoted key never holds a `:`
   followed by a space or the line's end — the serializer quotes those."
  [^String line]
  (when-let [[_ body] (re-matches #"^\s*-\s+(.*?)\s*$" line)]
    (let [[key after] (if (str/starts-with? body "'")
                        (yaml-single-quoted body)
                        (let [m (re-matcher #":(?:\s|$)" body)]
                          (if (.find m)
                            [(subs body 0 (.start m)) (subs body (.start m))]
                            [body ""])))]
      (when (and key (or (str/blank? after) (str/starts-with? after ":")))
        (when-let [pair (parse-snapshot-key key)]
          (assoc pair :after (str/trim (str/replace-first after #"^:" ""))))))))

(defn parse-aria-snapshot
  "The `{:role :name}` of an ariaSnapshot's FIRST line (see
   `snapshot-line`). Shapes seen live (sl-37b2) and written by the
   serializer (sl-xjoo):
     - button \"Place order\"             role + name
     - heading \"Kinds\" [level=2]        … + attributes
     - combobox \"Country\":              a container: children below
     - slider \"Volume\": \"50\"          … or a value after the colon
     - 'button \"Order #12\"'             a key YAML had to quote
     - list:  /  - listitem: First        no name; children or text after
     - text: plain text                   a role-less text node
   A `- text: …` line reads as `{:role nil :name nil}`; a role with no
   name reads name \"\". nil when the text is not a snapshot at all."
  [snapshot]
  (when (string? snapshot)
    (let [line (first (remove str/blank? (str/split-lines snapshot)))]
      (when-let [{:keys [role name after]} (and line (snapshot-line line))]
        (if (= "text" role)
          {:role nil :name nil :text after}
          {:role role :name name})))))

(def snapshot-name-limit
  "The longest accessible name Playwright writes into a snapshot key
   (driver 1.65.0: `node.name.length <= 900`); a longer one is left out."
  900)

(def snapshot-timeout-ms
  "Bounded timeout for the drift-path `ariaSnapshot` (the element is known
   present, so it returns at once; this guards a race, not a render)."
  500.0)

(defn playwright-read
  "Read the pair for a Playwright target. `ops` is a map of thunks the
   adapter builds from its Locator (none runs until called):

   - `:role-count` — `loc.and(page.getByRole(role[, name exact])).count()`,
     or nil when no `:role` is declared (the count form needs a role);
   - `:count` — `loc.count()`;
   - `:snapshot` — `loc.first().ariaSnapshot(timeout)` → string;
   - `:snapshot?` — false when the handle cannot take a snapshot (a pruned
     ElementHandle), in which case the drift path answers `:unverified`.

   All three count forms are non-waiting. Happy path = ONE call; the
   snapshot runs only when the count form did not confirm and the element
   IS present, so it cannot wait on absence."
  [{:keys [role-count count snapshot snapshot?]} declared]
  (try
    (let [confirmed? (and role-count (pos? (role-count)))]
      (cond
        confirmed?
        {:outcome :read :role (:role declared) :name (:name declared)}

        (zero? (count))
        {:outcome :absent}

        (false? snapshot?)
        {:outcome :unverified :reason "pruned snapshot handle: no accessibility read on an ElementHandle"}

        :else
        ;; An element that is present but absent from the accessibility tree
        ;; (a closed <dialog>, a hidden input) snapshots as "" — that IS the
        ;; absence pair, read: no role, no name. Unreadable means non-blank
        ;; text the parser does not know.
        (let [read-once (fn [] (let [snap (snapshot)]
                                 (if (str/blank? (str snap))
                                   {:role nil :name nil}
                                   (parse-aria-snapshot snap))))
              pair (or (try (read-once) (catch Exception _ nil))
                       (read-once))]
          (cond
            (nil? pair)
            {:outcome :unverified :reason "accessibility snapshot unreadable"}

            ;; sl-xjoo J2: a name past the serializer's limit is left out of
            ;; the key — a nameless key then says nothing about the name
            (and (= "" (:name pair))
                 (> (clojure.core/count (str (:name declared))) snapshot-name-limit))
            {:outcome :unverified
             :reason (str "accessible name longer than " snapshot-name-limit
                          " characters: the snapshot leaves it out")}

            :else
            {:outcome :read :role (:role pair) :name (:name pair)}))))
    (catch Exception e
      {:outcome :unverified
       :reason (if (str/includes? (str (.getName (class e))) "TimeoutError")
                 "accessibility snapshot timed out"
                 (str "driver error at read time: " (ex-message e)))})))
