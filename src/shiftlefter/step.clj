(ns shiftlefter.step
  "Helper functions for accessing step metadata from ctx.

   Step metadata (DataTable, DocString, step text, keyword) is stored in
   Clojure metadata on the ctx map, not in the ctx itself. This keeps the
   ctx clean and focused on scenario state.

   ## Usage

   ```clojure
   (require '[shiftlefter.step :as step])
   (require '[shiftlefter.stepengine.registry :refer [defstep]])

   ;; Access DataTable in a step
   (defstep #\"the following users exist:\" [ctx]
     (when-let [table (step/arguments ctx)]
       (doseq [[name email] (rest (:rows table))]
         (create-user! name email)))
     ctx)

   ;; Access step text (for debugging/logging)
   (defstep #\"I do something\" [ctx]
     (println \"Executing:\" (step/text ctx))
     ctx)
   ```

   ## Power User Access

   Step metadata is stored in `(meta ctx)` with `:step/*` keys:
   - `:step/arguments` — DataTable or DocString
   - `:step/text` — step text after placeholder substitution
   - `:step/keyword` — Given/When/Then/And/But
   - `:step/interface` — the resolved interface INSTANCE the step executes
     on (sl-s2oa); absent when the step has no bound SVO (REPL free mode,
     legacy stepdefs)

   Direct access: `(:step/arguments (meta ctx))`

   ## Timing (sl-99u2 — the deadline substrate)

   The framework's timing doctrine: oracles retry patiently, mutations
   never retry, negation doesn't wait. A custom step that needs to wait
   for a condition calls the doctrine instead of reimplementing it:

   - `timing` — the effective deadline/interval for this step, resolved
     instance > interface > global > default from `:timing` config, with
     per-key SOURCE provenance.
   - `poll-until` — the oracle kernel: polls a predicate at the resolved
     interval until the resolved deadline; TIMEOUT throws a structured,
     legible `:step/poll-timeout` (elapsed, deadline, deadline source,
     last observed value) through normal step-failure reporting.

   Never wrap a mutation in `poll-until` — mutations are not idempotent
   and never retry. Negation never waits — `should not see` checks once;
   waiting for disappearance is an oracle over a negated predicate."
  (:require [clojure.spec.alpha :as s]
            [shiftlefter.capabilities.ctx :as cap]))

(defn arguments
  "Returns the DataTable or DocString attached to this step, or nil.

   DataTable shape:
   ```clojure
   {:rows [[\"name\" \"email\"]
           [\"Alice\" \"alice@example.com\"]
           [\"Bob\" \"bob@example.com\"]]}
   ```

   DocString shape:
   ```clojure
   {:content \"multi-line\\nstring content\"
    :media-type \"application/json\"}  ; optional
   ```"
  [ctx]
  (:step/arguments (meta ctx)))

(defn text
  "Returns the step text (after placeholder substitution).

   For a step like `Given I have 5 cucumbers`, returns \"I have 5 cucumbers\"."
  [ctx]
  (:step/text (meta ctx)))

(defn step-keyword
  "Returns the step keyword: Given, When, Then, And, But, or *.

   Note: Returns the original keyword from the feature file.
   And/But inherit meaning from their preceding Given/When/Then."
  [ctx]
  (:step/keyword (meta ctx)))

(defn interface-instance
  "Returns the resolved interface INSTANCE name the executing step targets
   (sl-s2oa): the binder stamps the bound SVO's :interface — annotation
   name, or the defaulted instance of the stepdef's type — into ctx
   metadata as :step/interface. Falls back to `default-type` on paths with
   no bound svo (REPL free mode, direct test invocation, legacy stepdefs),
   where instance and type coincide."
  [ctx default-type]
  (or (:step/interface (meta ctx)) default-type))

;; -----------------------------------------------------------------------------
;; Timing substrate (sl-99u2)
;; -----------------------------------------------------------------------------

(def default-timing
  "Framework-default timing for custom steps that call `poll-until` bare:
   30s deadline, 500ms poll interval. Builtins carry their own class
   defaults via the :defaults opt; every config rung overrides both.
   `:settle-ms` (sl-5ns1, S12) is the derived-denials settle time — how
   long the same answer must hold before a visit is named; 500 ms is the
   starting guess the first executor slice measured Conduit against."
  {:deadline-ms 30000 :interval-ms 500 :settle-ms 500})

(def verify-timing-defaults
  "Verify-class bottom rung of the :timing ladder — the browser step layer's
   historical retry budget for `should see` / `should be on` (3000 ms,
   polling every 100 ms). Lives here (sl-5ns1) so the derived-denials
   executor and the verification steps read ONE number: the deadline a
   visit has to be named is the deadline `should see` has to see. Any
   config rung overrides it."
  {:deadline-ms 3000 :interval-ms 100})

(s/def ::deadline-ms pos-int?)
(s/def ::interval-ms pos-int?)
(s/def ::settle-ms pos-int?)
(s/def ::timing-source #{:override :instance :interface :global :default})
(s/def ::deadline-source ::timing-source)
(s/def ::interval-source ::timing-source)
(s/def ::resolved-timing
  (s/keys :req-un [::deadline-ms ::interval-ms
                   ::deadline-source ::interval-source]))

(defn- resolve-timing-key
  "Resolve one timing key (:deadline-ms or :interval-ms) down the ladder.
   Returns [value source]."
  [ctx opts instance iface-type k]
  (or (when-some [v (get opts k)] [v :override])
      (when-some [v (get-in ctx [cap/run-interfaces-key instance :timing k])]
        [v :instance])
      (when (not= iface-type instance)
        (when-some [v (get-in ctx [cap/run-interfaces-key iface-type :timing k])]
          [v :interface]))
      (when-some [v (get (cap/get-run-timing ctx) k)] [v :global])
      [(or (get-in opts [:defaults k]) (get default-timing k)) :default]))

(defn timing
  "The effective timing budget for this step: `{:deadline-ms N :interval-ms N
   :deadline-source kw :interval-source kw}`.

   Each key resolves independently down the ladder (first rung that carries
   the key wins); the source keyword names the winning rung:

   1. :override  — a non-nil :deadline-ms / :interval-ms in `opts` (how the
                   builtins' dynamic vars and explicit caller opts enter)
   2. :instance  — :timing on the resolved interface INSTANCE entry in config
                   (instance via `interface-instance`; opts :default-type
                   supplies the fallback type, as builtins do)
   3. :interface — :timing on the entry named by the instance's TYPE, when
                   that names a different entry (sl-s2oa ladder)
   4. :global    — the top-level :timing map in shiftlefter.edn
   5. :default   — opts {:defaults {...}} (builtin class defaults), else
                   `default-timing`

   Degrades cleanly on bare/REPL ctx (no run stash, no :step/interface):
   rungs 2-4 skip and the default rung answers."
  ([ctx] (timing ctx {}))
  ([ctx opts]
   (let [instance (interface-instance ctx (:default-type opts))
         iface-type (cap/get-run-interface-type ctx instance)
         [deadline dsrc] (resolve-timing-key ctx opts instance iface-type :deadline-ms)
         [interval isrc] (resolve-timing-key ctx opts instance iface-type :interval-ms)]
     {:deadline-ms deadline :interval-ms interval
      :deadline-source dsrc :interval-source isrc})))

(s/fdef timing
  :args (s/cat :ctx map? :opts (s/? map?))
  :ret ::resolved-timing)

(defn timing-value
  "One timing key down the same ladder `timing` walks (sl-5ns1): `{:value
   N :source kw}` for `k` (`:deadline-ms`, `:interval-ms` or `:settle-ms`),
   resolving override > instance > interface > global > default exactly as
   `timing` does for its two keys. `opts` as for `timing` (`:defaults`,
   `:default-type`, or the key itself as an override)."
  [ctx k opts]
  (let [instance (interface-instance ctx (:default-type opts))
        iface-type (cap/get-run-interface-type ctx instance)
        [v src] (resolve-timing-key ctx opts instance iface-type k)]
    {:value v :source src}))

(def ^:private observed-value-max-chars
  "Cap on the printed length of :last-value / :last-error data in a timeout
   record — an arbitrary pred result (driver object, huge DOM dump) must
   never poison the EDN report plane."
  500)

(defn- sanitize-observed
  "EDN-safe, size-bounded rendering of an observed poll value. Small
   self-representing scalars pass through; strings truncate; everything
   else becomes a truncated pr-str string."
  [v]
  (cond
    (or (nil? v) (boolean? v) (number? v) (keyword? v)) v
    :else
    (let [s (if (string? v) v (pr-str v))]
      (if (> (count s) observed-value-max-chars)
        (str (subs s 0 observed-value-max-chars) "…[truncated]")
        s))))

(defn- sanitize-error-data
  "Sanitize a retryable error's ex-data for the timeout record. A plain
   keyword-keyed map keeps its structure (values bounded individually —
   the domain fields like :expected/:actual/:locator stay queryable);
   anything else collapses to a bounded string."
  [d]
  (if (and (map? d) (every? keyword? (keys d)))
    (update-vals d sanitize-observed)
    (sanitize-observed d)))

(def error-classes
  "The step/adapter error-and-observation contract's closed value set for
   the `:error/class` ex-data key (sl-kowi, F15) — THE one literal:
   `stepengine.exec`'s `:error/class` spec and the step loop's lift both
   reference it, and `poll-until` consults it for Rider C inheritance.
     :assertion   — the witness answered; the answer missed the expectation
     :sut         — the witness answered WITH an error; still product evidence
     :observation — no answer existed; proves nothing about the app
   Absent or unrecognized = unclassified (today's behavior)."
  #{:assertion :sut :observation})

(def ^:private empty-observation-hint
  "The teaching line for a timeout whose predicate only ever returned nil
   (sl-afs9, F14): the nil-to-continue idiom leaves :last-value empty, so
   the error itself names the observe-and-judge idiom that fills it."
  "pred returned nil to continue; return the observation and pass :until to populate :last-value")

(def ^:private empty-poll-history
  "The per-poll history `poll-until` folds every attempt into (sl-78u4,
   Warden W2): four public counters (the `:poll-counts` digest on the
   timeout record), `:returned` (any return, nil included — decides whether
   the :last-value channel exists), and the two last-attempt channels
   `:last-value` / `:last-error`, present only once seen. Counts, never a
   history of values."
  {:attempts 0 :answered 0 :threw 0 :observation-throws 0 :returned 0})

(s/def ::attempts nat-int?)
(s/def ::answered nat-int?)
(s/def ::threw nat-int?)
(s/def ::observation-throws nat-int?)
(s/def ::poll-counts
  (s/keys :req-un [::attempts ::answered ::threw ::observation-throws]))

(defn- poll-digest
  "The four public counters of a poll history — the `:poll-counts` digest
   that rides a timeout record and (sl-tcsq) the step record."
  [history]
  (select-keys history [:attempts :answered :threw :observation-throws]))

(def ^:dynamic *poll-counts*
  "Per-step poll accumulator (sl-tcsq): the step loop binds this to an
   atom around each step-fn call, and `poll-until` folds every completed
   poll's digest into it — on success AND on timeout — so the step record
   carries `:poll-counts` whether or not the oracle passed. Two polls in
   one step SUM (`merge-with +`): `:attempts` is the step's total. Unbound
   (nil) outside the step loop — a bare REPL poll records nothing. Thread-
   local by construction: a poll on a thread the stepdef spawned itself
   sees the root nil and is not counted."
  nil)

(def ^:dynamic *identity-outcomes*
  "Per-step identity-read accumulator (sl-37b2), the `*poll-counts*`
   arrangement: the step loop binds an atom (vector) around each step-fn
   call, the browser resolve path conj's one record per declared
   resolution (confirmed / drift / unverified), and the loop lifts
   `shiftlefter.intent.identity/lift-findings` onto the step record as
   `:identity-findings`. Unbound (nil) outside the loop."
  nil)

(defn record-identity-outcome!
  "Conj one identity record onto the bound step accumulator; no-op when
   unbound. Returns the record."
  [record]
  (when *identity-outcomes*
    (swap! *identity-outcomes* conj record))
  record)

(def ^:dynamic *stale-retries*
  "Per-step accumulator of ACTION RETRIES on a stale member (sl-g42r), the
   `*identity-outcomes*` arrangement: the step loop binds an atom (vector)
   around each step-fn call; the browser action path conj's the step's
   reference string when it found a stale member, looked it up again and
   acted once more; the loop lifts the vector onto the step record as
   `:stale-retry`. Unbound (nil) outside the loop."
  nil)

(defn record-stale-retry!
  "Note that the action on reference `ref` was retried once because its
   member was stale; no-op when unbound. Returns `ref`."
  [ref]
  (when *stale-retries*
    (swap! *stale-retries* conj ref))
  ref)

(defn- record-poll-counts!
  "Fold one completed poll's digest into the bound step accumulator;
   no-op when unbound."
  [history]
  (when *poll-counts*
    (swap! *poll-counts* #(merge-with + (or % {}) (poll-digest history)))))

(defn- observation-throw? [e]
  (= :observation (:error/class (ex-data e))))

(defn- record-attempt
  "Fold one `poll-attempt` result into the history. `:answered` counts
   NON-NIL returns only — the ruling's 'ever answered' (a nil return is an
   attempt, not an answer; `false` is a judged observation and counts)."
  [history attempt]
  (let [history (update history :attempts inc)]
    (if (contains? attempt :error)
      (let [e (:error attempt)]
        (cond-> (-> history (update :threw inc) (assoc :last-error e))
          (observation-throw? e) (update :observation-throws inc)))
      (let [v (:value attempt)]
        (cond-> (-> history (update :returned inc) (assoc :last-value v))
          (some? v) (update :answered inc))))))

(defn- inherited-error-class
  "Rider C (sl-afs9; PRECEDENCE ruled at sl-78u4, Warden W2 — ever-answered
   wins the verdict): the `:error/class` a poll timeout inherits from its
   retry history, ONLY when no attempt ever answered (returned non-nil).
   Then `:observation` if ANY attempt threw an observation-class error (a
   dark throw anywhere in a never-answered history is the witness never
   talking), else the last retry error's recognized class (`:sut` /
   `:assertion` — exit-1 territory either way). Any non-nil answer at any
   attempt = the witness talked = assertion territory: never classified
   here, whatever the last attempt did. 'Last attempt wins' and 'worst
   wins' were both rejected."
  [{:keys [answered observation-throws last-error]}]
  (when (zero? answered)
    (cond
      (pos? observation-throws) :observation
      last-error (let [c (:error/class (ex-data last-error))]
                   (when (contains? error-classes c) c)))))

(defn- timeout-record
  "Build the structured :step/poll-timeout ex-info (sl-99u2 AC: elapsed,
   deadline, deadline SOURCE, last observed value — legible everywhere).

   Two channels, SIDE BY SIDE when both exist (sl-78u4, Warden W2):
   `:last-value` (the most recent RETURN, nil included, sanitized) and
   `:last-error` (the most recent `:retry-error?` throw — message/type/
   sanitized data). Plus `:poll-counts` — the open-map digest
   `{:attempts :answered :threw :observation-throws}`, four integers,
   always present on a timeout. sl-afs9 adds: `:hint` when the poll
   returned but never a non-nil value and no :until was supplied (the
   nil-idiom's empty record teaches the observe-and-judge idiom; `false`
   is a judged observation, no hint), and `:error/class` inherited per
   `inherited-error-class` (Rider C — ever-answered wins)."
  [{:keys [deadline-ms interval-ms deadline-source]} elapsed history opts]
  (let [{:keys [last-error last-value answered returned]} history
        returned? (pos? returned)
        description (:description opts)
        msg (str "Timed out after " elapsed "ms"
                 " (deadline " deadline-ms "ms via " (name deadline-source)
                 ", interval " interval-ms "ms)"
                 (when description (str " — " description))
                 (when last-error (str ". Last error: " (ex-message last-error))))]
    (ex-info msg
             (merge {:type :step/poll-timeout
                     :elapsed-ms elapsed
                     :deadline-ms deadline-ms
                     :deadline-source deadline-source
                     :interval-ms interval-ms
                     :poll-counts (poll-digest history)}
                    (when last-error
                      ;; sl-u5gg: the adapter boundary's :raw (the full
                      ;; driver map) is lifted OUT of the bounded :data and
                      ;; kept whole beside it, so the EDN envelope carries
                      ;; it unbounded; visible surfaces drop [:last-error :raw].
                      (let [d (ex-data last-error)]
                        {:last-error (cond-> {:message (ex-message last-error)
                                              :type (:type d)
                                              :data (sanitize-error-data (dissoc d :raw))}
                                       (contains? d :raw) (assoc :raw (:raw d)))}))
                    (when returned?
                      {:last-value (sanitize-observed last-value)})
                    (when (and returned? (zero? answered) (not (contains? opts :until)))
                      {:hint empty-observation-hint})
                    (when-let [c (inherited-error-class history)]
                      {:error/class c})
                    (:context opts)))))

(defn- poll-attempt
  "One pred call. Returns {:value v} on any result, {:error e} when the
   pred threw an exception `retry-error?` classifies as a failed poll.
   Other exceptions propagate — a throwing predicate is a real error,
   not a not-yet."
  [pred retry-error?]
  (try
    {:value (pred)}
    (catch Exception e
      (if (and retry-error? (retry-error? e))
        {:error e}
        (throw e)))))

(def ^:dynamic *remaining-ms*
  "Inside a `poll-until` attempt: the budget left on this poll's deadline, in
   whole ms rounded UP (deadline minus elapsed, never negative, never less
   than what is really left) — bound around each attempt so an oracle can
   size a single driver call to what the step has left (sl-k22l; the browser
   step layer turns it into `shiftlefter.browser.protocol/*op-timeout-ms*`).
   nil outside a poll."
  nil)

(def ^:private ns-per-ms 1000000)

(defn- ns->ms-up
  "Whole milliseconds covering `ns`, rounded up and never negative: what the
   kernel hands an attempt as its budget and how long it sleeps between
   attempts — never less than the deadline really has left."
  [ns]
  (if (pos? ns) (quot (+ ns (dec ns-per-ms)) ns-per-ms) 0))

(defn poll-until
  "The oracle kernel: call `pred` (no-arg) at the resolved poll interval
   until `:until` accepts its return (default: truthy) or the resolved
   deadline elapses. Returns the accepted value. ORACLES ONLY — never wrap
   a mutation (mutations don't retry) and never wait on a bare negation
   (waiting for disappearance is an oracle over a negated predicate).

   THE IDIOM is observe-and-judge (sl-afs9, F14): the predicate RETURNS
   the observation (a job snapshot, a count, the messages seen) and
   `:until` judges doneness over it, so a timeout carries the last
   observation — the diagnosis. The nil-to-continue form (no :until,
   pred returns nil until done) still works, but its timeout has an
   empty :last-value; the record says so (:hint).

   Timing resolves via `timing` (instance > interface > global > default);
   opts pass through, plus:

   - :until         — success test over pred's return value; default
                      truthiness. Pass it whenever the predicate observes
                      a value; poll-until then returns the observation
                      that satisfied it and a timeout records the last one.
   - :retry-error?  — predicate over exceptions; matches count as a failed
                      poll (recorded as :last-error), everything else
                      propagates immediately. Default: none.
   - :description   — string for the timeout message; defaults to the
                      executing step's text when available.
   - :context       — map merged into the timeout ex-data.

   On timeout throws :step/poll-timeout ex-info carrying :elapsed-ms,
   :deadline-ms, :deadline-source, :interval-ms, the :poll-counts digest
   ({:attempts :answered :threw :observation-throws} — counts across the
   whole poll, never a history of values), and the two channels side by
   side when both exist: :last-value (the most recent return; sanitized)
   and :last-error (the most recent :retry-error? match; message/type/
   sanitized data). Plus :hint when the poll returned but never a non-nil
   value and no :until was supplied, and :error/class inherited per Rider
   C with EVER-ANSWERED precedence (sl-78u4): a non-nil answer at ANY
   attempt is the witness talking — assertion territory, never classified
   here; a never-answered poll that saw a dark (observation-class) throw at
   any attempt leaves the scenario unobserved. Flows through normal
   step-failure reporting. At least one attempt always runs; the final
   attempt lands at the deadline edge — and never before it: the kernel
   keeps time with `System/nanoTime` (monotonic, sub-millisecond) and
   compares the deadline in nanoseconds (sl-p4cl: on the millisecond wall
   clock a poll could end up to a millisecond early, the start instant's
   lost fraction).

   Every completed poll — accepted or timed out — also folds its digest
   into `*poll-counts*` when the step loop has bound it (sl-tcsq), so the
   step record carries `:poll-counts` and the report surfaces can say how
   many polls an oracle took."
  ([ctx pred] (poll-until ctx pred {}))
  ([ctx pred opts]
   (let [resolved (timing ctx opts)
         opts (update opts :description #(or % (text ctx)))
         until (or (:until opts) identity)
         {:keys [deadline-ms interval-ms]} resolved
         deadline-ns (* deadline-ms ns-per-ms)
         start (System/nanoTime)]
     (loop [history empty-poll-history]
       (let [attempt (binding [*remaining-ms* (ns->ms-up (- deadline-ns (- (System/nanoTime) start)))]
                       (poll-attempt pred (:retry-error? opts)))
             history (record-attempt history attempt)
             elapsed-ns (- (System/nanoTime) start)]
         (if (and (contains? attempt :value) (until (:value attempt)))
           (do (record-poll-counts! history)
               (:value attempt))
           (if (>= elapsed-ns deadline-ns)
             (do (record-poll-counts! history)
                 (throw (timeout-record resolved (quot elapsed-ns ns-per-ms) history opts)))
             (do (Thread/sleep (long (ns->ms-up (min (* interval-ms ns-per-ms) (- deadline-ns elapsed-ns)))))
                 (recur history)))))))))

(s/fdef poll-until
  :args (s/cat :ctx map? :pred ifn? :opts (s/? map?)))
