(ns shiftlefter.stepengine.exec.step-loop
  "Per-step invocation and per-scenario execution loop. Threads scenario
   ctx through the bound steps, classifies each (skipped / synthetic /
   regular), rolls up wrapper statuses, and computes the final scenario
   result.

   Internal: external callers should go through
   `shiftlefter.stepengine.exec` (the facade) which re-exports
   `invoke-step` and `execute-scenario` from this ns."
  (:require [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.events :as events]
            [shiftlefter.interrupt :as interrupt]
            [shiftlefter.intent.identity :as ident]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.exec.abort :as abort]
            [shiftlefter.stepengine.exec.capture :as capture]
            [shiftlefter.stepengine.exec.provisioning :as prov]))

;; -----------------------------------------------------------------------------
;; Step Invocation
;; -----------------------------------------------------------------------------

(declare invoke-step* apply-step-fn)

(defn- recognized-error-class
  "The :error/class a thrown ex-info's data carries, when it is one of the
   contract values (`shiftlefter.step/error-classes` — the one literal, sl-kowi);
   nil otherwise (absent, or an unrecognized value — both mean today's
   behavior; the raw ex-data still rides :data)."
  [data]
  (let [c (:error/class data)]
    (when (contains? step/error-classes c) c)))

(defn invoke-step
  "Invoke a single step function with appropriate dispatch.

   Parameters:
   - binding: step binding from binder {:fn f :arity A :captures [...] ...}
   - captures: vector of captured groups from regex match
   - ctx: execution context {:step step-map :scenario scenario-ctx}

   ## Dispatch Rules

   Based on step function arity (A) vs capture count (C):
   - `A == C` → call with captures only (no ctx)
   - `A == C+1` → call with ctx as FIRST arg, then captures

   ## Context Shape

   The ctx passed to step functions is:
   - Flat scenario state (accumulated from previous steps)
   - Step metadata available via `(meta ctx)` with `:step/*` keys

   Returns:
   - {:status :passed :scenario <new-ctx>}
   - {:status :pending :scenario <ctx>}
   - {:status :failed :scenario <ctx> :error {:type ... :message ...}}"
  [binding captures ctx]
  (let [step-fn (:fn binding)
        arity (or (:arity binding) 0)
        capture-count (count captures)
        ctx-aware? (= arity (inc capture-count))
        ;; Extract scenario and step from nested ctx
        scenario-ctx (:scenario ctx)
        step (:step ctx)
        ;; Data-plane normalization (sl-yh7): strip value-slot quotes,
        ;; resolve {binding} tokens — by bind-time :slot-kinds, before the
        ;; stepdef fn ever sees the captures.
        ;; A :matcher slot's Intent.element ref resolves to the element's
        ;; declared :shape here too (sl-ectw) — the same classifier the
        ;; bindings lint ran at plan time, against the same registry.
        normalized (bindings/normalize-captures
                    captures (:slot-kinds binding) scenario-ctx
                    {:intents (try (intent-state/get-intents)
                                   (catch Exception _ nil))
                     :interface (get-in binding [:metadata :interface])})]
    (if-let [err (:error normalized)]
      {:status :failed
       :scenario scenario-ctx
       :error err}
      (invoke-step* step-fn ctx-aware? (:ok normalized) scenario-ctx step
                    (get-in binding [:svo :interface])))))

(defn- invoke-step*
  "The dispatch/apply half of invoke-step, after capture normalization.
   `svo-interface` is the bound SVO's resolved interface INSTANCE (sl-s2oa),
   stamped into ctx metadata as :step/interface so stepdef bodies can target
   the instance's capability; nil (no svo — REPL free mode, legacy stepdefs)
   leaves the key absent and accessors fall back to the type literal."
  [step-fn ctx-aware? captures scenario-ctx step svo-interface]
  (let [;; Attach step metadata to ctx (not in ctx map, in metadata)
        ctx-with-meta (with-meta (or scenario-ctx {})
                        (cond-> {:step/arguments (:step/arguments step)
                                 :step/text (:step/text step)
                                 :step/keyword (:step/keyword step)}
                          svo-interface
                          (assoc :step/interface svo-interface)))
        ;; ctx-first: [ctx-with-meta & captures]
        args (if ctx-aware?
               (into [ctx-with-meta] captures)
               (vec captures))
        ;; Poll accumulator (sl-tcsq): every poll-until the step fn runs
        ;; folds its digest here; lifted onto the result only when a poll
        ;; happened, so non-polling steps are byte-identical.
        polls (atom nil)
        ;; Identity records (sl-37b2): every declared resolution on the
        ;; browser step path records one; the lift rule (last record per
        ;; ref, status-aware) decides what the step carries. Absent when no
        ;; resolution was declared, so undeclared steps are byte-identical.
        outcomes (atom [])
        ;; Stale retries (sl-g42r): the references whose action found a stale
        ;; member, looked it up again and acted once more. Absent when none,
        ;; so every other step is byte-identical.
        stale (atom [])
        result (binding [step/*poll-counts* polls
                         step/*identity-outcomes* outcomes
                         step/*stale-retries* stale]
                 (apply-step-fn step-fn args scenario-ctx))
        findings (ident/lift-findings @outcomes (:status result))]
    (cond-> result
      @polls (assoc :poll-counts @polls)
      findings (assoc :identity-findings findings)
      (seq @stale) (assoc :stale-retry @stale))))

(defn- apply-step-fn
  "The apply half: call the step fn and classify its return (map / nil /
   :pending / anything else) or throw into an invoke result."
  [step-fn args scenario-ctx]
  (try
    (let [result (apply step-fn args)]
      (cond
        ;; :pending → step pending, scenario fails
        (= :pending result)
        {:status :pending
         :scenario scenario-ctx}

        ;; map → new scenario context
        (map? result)
        {:status :passed
         :scenario result}

        ;; nil → ctx unchanged, step passed
        (nil? result)
        {:status :passed
         :scenario scenario-ctx}

        ;; anything else → invalid return type
        :else
        {:status :failed
         :scenario scenario-ctx
         :error {:type :step/invalid-return
                 :message (str "Step returned invalid type: " (type result)
                               ". Expected map, nil, or :pending.")
                 :value result}}))

    (catch Throwable t
      (if (interrupt/interrupt? t)
        ;; sl-900i: an interrupt is a request to stop, never a failed step —
        ;; the step loop stops here as at its step boundary (sl-617t)
        {:status :interrupted
         :scenario scenario-ctx}
      (let [data (when (instance? clojure.lang.ExceptionInfo t)
                   (ex-data t))
            error-class (recognized-error-class data)]
        {:status :failed
         :scenario scenario-ctx
         :error (cond-> {:type :step/exception
                         :message (ex-message t)
                         :exception-class (.getName (class t))
                         :data data}
                  error-class (assoc :error/class error-class))})))))

;; -----------------------------------------------------------------------------
;; SVO Event Emission
;; -----------------------------------------------------------------------------

(defn- emit-svo-event!
  "Emit :step/svo event if step has SVO metadata.

   Only emits if:
   - bound-step has :svo in binding
   - opts contains :bus and :run-id

   Event payload includes:
   - :subject, :verb, :object, :interface from SVO
   - :interface-type looked up from interfaces config
   - :step-text, :location from step

   The envelope carries :scenario/id (threaded via opts by execute-scenario,
   sl-q9wp R4) so parallel emit stays correlatable per scenario."
  [bound-step opts]
  (let [svo (get-in bound-step [:binding :svo])
        bus (:bus opts)
        run-id (:run-id opts)]
    (when (and svo bus run-id)
      (let [step (:step bound-step)
            interface-name (:interface svo)
            interfaces (:interfaces opts)
            interface-type (get-in interfaces [interface-name :type])
            payload {:subject (:subject svo)
                     :verb (:verb svo)
                     :object (:object svo)
                     :interface interface-name
                     :interface-type interface-type
                     :step-text (:step/text step)
                     :location (select-keys (:step/location step) [:uri :line])}
            extras (when-let [sid (:scenario-id opts)]
                     {:scenario/id sid})]
        (events/publish! bus (events/make-event :step/svo run-id payload extras))))))

;; -----------------------------------------------------------------------------
;; Synthetic Step Handling (wrapper-only helpers; the base `synthetic-step?`
;; lives in provisioning so the eager phase can see it)
;; -----------------------------------------------------------------------------

(defn- wrapper-step?
  "Check if a bound step or step result is a macro wrapper (synthetic with :role :call)."
  [step-or-result]
  (and (prov/synthetic-step? step-or-result)
       (= :call (-> step-or-result :step :step/macro :role))))

(defn- get-wrapper-child-count
  "Get the number of children for a wrapper step or step result."
  [step-or-result]
  (-> step-or-result :step :step/macro :step-count))

;; -----------------------------------------------------------------------------
;; Scenario Execution
;; -----------------------------------------------------------------------------

(defn- rollup-status
  "Determine rollup status from child statuses.
   Rules: any failed → failed, any pending (no fail) → pending, else passed."
  [statuses]
  (cond
    (some #(= :failed %) statuses) :failed
    (some #(= :pending %) statuses) :pending
    :else :passed))

(defn- wrapper-status
  "The status of a macro call line, from its children's statuses (sl-xi1qu).
   Any failed → failed; else any pending → pending; else passed only when
   every one of the macro's `child-count` steps has a result and all of
   them passed; otherwise skipped. So a call whose steps never ran (an
   earlier step failed, or the run was stopped before or inside it), and
   one whose child results are missing, never reads as passed.

   Not `rollup-status`: that one also gives a scenario its verdict from its
   real steps, and stays as it is."
  [child-count statuses]
  (cond
    (some #(= :failed %) statuses) :failed
    (some #(= :pending %) statuses) :pending
    (and (pos-int? child-count)
         (= child-count (count statuses))
         (every? #(= :passed %) statuses)) :passed
    :else :skipped))

(defn- rollup-wrapper-statuses
  "Post-process step results to roll up wrapper statuses from children.
   Wrapper's status is derived from its children's statuses (`wrapper-status`)."
  [step-results]
  (let [results-vec (vec step-results)
        n (count results-vec)]
    (loop [i 0
           output []]
      (if (>= i n)
        output
        (let [result (nth results-vec i)]
          (if-not (wrapper-step? result)
            ;; Regular or expanded step - pass through
            (recur (inc i) (conj output result))
            ;; Wrapper step - find children and roll up
            (let [child-count (get-wrapper-child-count result)
                  children (subvec results-vec (inc i) (min n (+ i 1 child-count)))
                  child-statuses (map :status children)
                  rolled-status (wrapper-status child-count child-statuses)
                  child-duration (reduce + 0.0 (keep :duration-ms children))
                  updated-wrapper (assoc result :status rolled-status
                                         :duration-ms child-duration)]
              (recur (inc i) (conj output updated-wrapper)))))))))

(def ^:private pause-slice-ms
  "The longest single sleep inside a step pause: an abort or a stale run
   token is noticed within this."
  50)

(defn- pause!
  "The pause after a leaf step (sl-pc58, --step-delay / [:runner
   :step-delay-ms]): sleep `ms` in slices of at most `pause-slice-ms`,
   checking `abort/stop?` on `run-token` between slices — an abort or a
   stale token ends it early, and the loop's next step-boundary check stops
   the scenario as it would have anyway (Ctrl-C is an abort request, so it
   lands here). Returns nil, or `:interrupted` when the thread was
   interrupted during it (the crash ceiling's interrupt, sl-900i, or any
   other): the sleep cleared the flag, and the caller restores it on the
   :interrupted path."
  [ms run-token]
  (let [end-ns (+ (System/nanoTime) (* (long ms) 1000000))]
    (try
      (loop []
        (let [left-ms (/ (- end-ns (System/nanoTime)) 1e6)]
          (when (and (pos? left-ms) (not (abort/stop? run-token)))
            (Thread/sleep (long (max 1 (min pause-slice-ms (Math/ceil left-ms)))))
            (recur))))
      nil
      (catch InterruptedException _ :interrupted))))

(defn- classify-and-execute-step
  "Execute a single bound step within scenario context.

   Handles all step types:
   - Skipped (previous step failed/pending)
   - Synthetic (macro wrapper, auto-pass)
   - Regular (provision capability, emit event, invoke)

   Returns {:step-result ... :scenario-ctx ... :status ...} (+
   :capture-failures when capture infrastructure failed, sl-3q9r; +
   :interrupted-after-step true when an interrupt landed in the step's
   pause, sl-pc58) for loop recur. `step-index` is the step's 1-based
   position — capture filenames key on it.

   Pacing (sl-pc58): with `:step-delay-ms` in opts, a regular step whose
   body ran (passed, failed or pending) ends with `pause!` — after its
   clock stopped and after capture, so the pause is never in its
   :duration-ms and the screenshot is of the settled step. A skipped step,
   a macro wrapper (its children are leaf steps and pause each), a
   provisioning failure and an interrupted step do not pause."
  [bound-step step-index scenario-ctx scenario-status interfaces registry opts]
  (cond
    ;; Previous step failed/pending → skip
    (not= :passed scenario-status)
    {:step-result (prov/make-step-result bound-step :skipped scenario-ctx nil)
     :scenario-ctx scenario-ctx
     :status scenario-status}

    ;; Synthetic step (macro wrapper) → auto-pass
    (prov/synthetic-step? bound-step)
    {:step-result (prov/make-step-result bound-step :passed scenario-ctx nil)
     :scenario-ctx scenario-ctx
     :status :passed}

    ;; Regular step → provision + execute
    :else
    (let [provision-result (prov/ensure-capability scenario-ctx bound-step interfaces registry)]
      (if (:error provision-result)
        ;; Provisioning failed. An :on-provision hook failure carries :ctx
        ;; with the already-live capability — thread it so cleanup can
        ;; close the impl (sl-uu7x). Capture does NOT fire on this path
        ;; (sl-3q9r): the failure is provisioning infrastructure, not a
        ;; step outcome — there is no settled instant to witness. The step
        ;; stays :failed here; finalize-scenario-results flips the SCENARIO
        ;; to :error off the provisioning-family error type (sl-7c7i).
        {:step-result (prov/make-step-result bound-step :failed scenario-ctx
                                             (:error provision-result))
         :scenario-ctx (or (:ctx provision-result) scenario-ctx)
         :status :failed}
        ;; Execute step
        (do
          (emit-svo-event! bound-step opts)
          (let [provisioned-ctx (:ok provision-result)
                ctx {:step (:step bound-step) :scenario provisioned-ctx}
                start-ns (System/nanoTime)
                result (invoke-step (:binding bound-step)
                                    (-> bound-step :binding :captures)
                                    ctx)
                duration-ms (/ (- (System/nanoTime) start-ns) 1e6)
                ;; Capture (sl-3q9r) fires HERE — after the step's clock
                ;; stopped (timing purity by placement: capture cost lands
                ;; on the ref's :attachment/duration-ms, never in step
                ;; durations) and against the step's resulting ctx, whose
                ;; capabilities are still live.
                captured (when-let [copts (and (not= :interrupted (:status result)) (:capture opts))]
                           (capture/capture-step!
                            (:scenario result) copts
                            {:step-index step-index
                             :svo (get-in bound-step [:binding :svo])
                             :failed? (= :failed (:status result))}))
                ;; Binding provenance (sl-yh7): names this step produced,
                ;; recorded in run evidence — never in the map itself.
                produced (let [before (get provisioned-ctx bindings/bindings-key)
                               after (get (:scenario result) bindings/bindings-key)]
                           (seq (keep (fn [[k v]]
                                        (when (or (not (contains? before k))
                                                  (not= v (get before k)))
                                          k))
                                      after)))
                ;; sl-pc58: the pause is the step's last part, after the
                ;; clock and after capture. An interrupted body skips it.
                paused (when-let [d (and (not= :interrupted (:status result))
                                         (:step-delay-ms opts))]
                         (pause! d (:run-token opts)))]
            (cond-> {:step-result
                     (cond-> (assoc (prov/make-step-result
                                     ;; sl-900i: an interrupted step did not finish
                                     bound-step (if (= :interrupted (:status result)) :skipped (:status result))
                                     (:scenario result) (:error result))
                                    :duration-ms duration-ms)
                       ;; sl-tcsq: the step's poll digest, absent when
                       ;; nothing polled.
                       (:poll-counts result)
                       (assoc :poll-counts (:poll-counts result))
                       ;; sl-37b2: identity findings, absent when none.
                       (:identity-findings result)
                       (assoc :identity-findings (:identity-findings result))
                       produced (assoc :bindings/produced (vec produced))
                       (seq (:refs captured))
                       (assoc :attachments (:refs captured)))
                     :scenario-ctx (:scenario result)
                     :status (:status result)}
              (seq (:failures captured))
              (assoc :capture-failures (:failures captured))
              (= :interrupted paused)
              (assoc :interrupted-after-step true))))))))

(defn observation-error?
  "True when `error` (a step/scenario error map, or nil) carries the
   :observation class of the sl-kowi contract — the witness between spec
   and app went dark, so the step observed nothing about the app."
  [error]
  (= :observation (:error/class error)))

(defn- finalize-scenario-results
  "Roll up wrapper statuses and compute final scenario status.

   Provisioning flip (sl-7c7i, §937 row 3): a step bearing a
   capability-provisioning error makes the scenario :error, not :failed —
   broken harness is never a broken app. The step keeps :failed (steps
   never carry :error; rollup-status deliberately has no :error arm) and
   the scenario-level :error map carries the attribution, like the hook
   and capture paths.

   Observation flip (sl-kowi, F15): a failing step whose error carries
   `:error/class :observation` makes the scenario :error the same way —
   the step's error map IS the scenario attribution (same envelope as the
   provisioning flip; the class rides it, so counts can bucket the
   scenario as :unobserved). :sut/:assertion classes are recorded on the
   step and change nothing here — the scenario stays :failed.

   D4 (sl-3q9r): capture-infrastructure failures flip an otherwise-GREEN
   scenario to :error, capture-attributed — a green scenario whose
   promised evidence silently failed is green with missing evidence.
   Already-red (and pending) scenarios keep their status; the refs record
   the misses.

   Abort (sl-617t): a scenario the run abort stopped at a step boundary
   (`:aborted-after k` on the raw results) has no verdict — it is
   `:skipped` with `:held {:reason :aborted :after-step k}`; its executed
   steps stay in the record. Wins over every other flip: a scenario that
   did not finish proves nothing about the app."
  [raw-results plan]
  (let [rolled-steps (rollup-wrapper-statuses (:steps raw-results))
        leaf-steps (remove wrapper-step? rolled-steps)
        final-status (rollup-status (map :status leaf-steps))
        capture-failures (:capture-failures raw-results)
        prov-error (some #(let [e (:error %)]
                            (when (prov/provisioning-error? e) e))
                         leaf-steps)
        obs-error (some #(let [e (:error %)]
                           (when (observation-error? e) e))
                        leaf-steps)]
    (cond-> {:status final-status
             :plan plan
             :steps rolled-steps
             :scenario-ctx (:scenario-ctx raw-results)}
      prov-error
      (-> (assoc :status :error)
          (assoc :error prov-error))
      (and obs-error (not prov-error))
      (-> (assoc :status :error)
          (assoc :error obs-error))
      (and (seq capture-failures) (= :passed final-status))
      (-> (assoc :status :error)
          (assoc :error (capture/capture-error capture-failures)))
      (contains? raw-results :aborted-after)
      (-> (assoc :status :skipped)
          (dissoc :error)
          (assoc :held {:reason (or (:stopped-reason raw-results) :aborted)
                        :after-step (:aborted-after raw-results)})))))

(defn execute-scenario
  "Execute all steps for a single scenario/pickle plan.

   Parameters:
   - plan: run plan from binder {:plan/id ... :plan/steps [...] ...}
   - initial-ctx: starting scenario context (usually {})
   - opts: optional execution options
     - :interfaces — interface config map
     - :adapter-registry — custom adapter registry (nil → default); lets
       test orchestration inject pre-built capabilities. See runner/setup.clj.
     - :provisioning — `:eager` (sl-aa5 scoped-eager phase) or `:lazy`
       (per-step on first touch). Absent ⇒ lazy (REPL default). The
       runner threads `:eager` from `[:runner :provisioning]` config.

   Returns:
   - {:status :passed|:failed|:pending|:skipped|:error
      :plan plan
      :steps [{:step ... :status ... :error ...} ...]
      :scenario-ctx <final-ctx>}
   (:error — infrastructure failure family: capability provisioning
   failed, eager or lazy; carries a scenario-level :error map.)

   Semantics:
   - Steps execute in order, threading scenario-ctx
   - On failure/pending, remaining steps are skipped
   - Synthetic steps (macro wrappers) pass without execution
   - Wrapper status rolls up from children (any fail → fail, any pending →
     pending, all ran and passed → passed, otherwise skipped)
   - Auto-provisioning: if step has :svo with :interface, capability is provisioned"
  ([plan initial-ctx] (execute-scenario plan initial-ctx nil))
  ([plan initial-ctx opts]
   (if-not (:plan/runnable? plan)
     ;; Plan not runnable (binding failures) - mark all steps skipped
     {:status :skipped
      :plan plan
      :steps (mapv #(prov/make-step-result % :skipped nil nil) (:plan/steps plan))
      :scenario-ctx initial-ctx}

     ;; Scoped-eager phase (sl-aa5): when opts say :eager, provision every
     ;; (interface, subject) the bound steps will touch before the first
     ;; step runs. Lazy ensure-capability calls inside the loop no-op
     ;; afterwards. Bare callers (REPL) get :lazy by default.
     (let [opts       (assoc opts :scenario-id
                             (get-in plan [:plan/pickle :pickle/id]))
           interfaces (:interfaces opts)
           registry   (:adapter-registry opts)
           ;; sl-vkrq: the run token every registry write carries (A1) and
           ;; the cleanup wrapper's volatile (nil for bare callers).
           run-token  (:run-token opts)
           ctx-sink   (:ctx-sink opts)
           ;; Stash the run's interfaces config into scenario ctx (sl-3jr4):
           ;; step bodies resolve named locations against the interface's
           ;; :config :base-url. Done before eager provisioning so the stash
           ;; survives parallel-group delta merges.
           initial-ctx (cond-> initial-ctx
                         (seq interfaces) (cap/assoc-run-interfaces interfaces)
                         ;; Global :timing rung (sl-99u2) — same stash
                         ;; pattern; step/timing resolves against it.
                         (seq (:timing opts)) (cap/assoc-run-timing (:timing opts))
                         ;; Effective :enforcement block (sl-37b2) — the
                         ;; browser resolve path reads :identity-drift.
                         (seq (:enforcement opts)) (cap/assoc-run-enforcement (:enforcement opts))
                         ;; Reserve the data plane (sl-yh7). `or` — Before
                         ;; hooks may already have mirrored contributions in.
                         :always (update bindings/bindings-key #(or % {})))
           eager?     (and (= :eager (:provisioning opts)) interfaces)
           eager-result (if eager?
                          (prov/eager-provision-scenario plan initial-ctx interfaces registry)
                          {:ok initial-ctx})]
       (if (:error eager-result)
         ;; The error's :ctx (partial provisioning, sl-uu7x) rides into the
         ;; failure result — falling back to initial-ctx so Before-hook
         ;; contributions survive either way — letting the After unwind see
         ;; live capabilities and cleanup close them.
         (prov/eager-failure-result plan (:error eager-result)
                                    (or (:ctx eager-result) initial-ctx))
         ;; Execute steps with fail-fast
         (let [provisioned-ctx (:ok eager-result)
               ;; sl-vkrq: eagerly provisioned capabilities are reapable
               ;; even if the first step throws out of the weave.
               _ (when ctx-sink (vswap! ctx-sink assoc :ctx provisioned-ctx))
               raw-results
               (loop [remaining-steps (:plan/steps plan)
                      executed-steps []
                      scenario-ctx provisioned-ctx
                      scenario-status :passed
                      capture-failures []]
                 (cond
                   (empty? remaining-steps)
                   {:status scenario-status
                    :steps executed-steps
                    :scenario-ctx scenario-ctx
                    :capture-failures capture-failures}

                   ;; The step-boundary check (sl-617t): a run abort stops
                   ;; a still-green scenario HERE, before its next step —
                   ;; never inside one. The remaining steps are :skipped
                   ;; and the scenario is held (finalize-scenario-results);
                   ;; returning normally is what lets Afters and cleanup
                   ;; run. A scenario already red is left to its fail-fast
                   ;; skips: it has its verdict. sl-vkrq: the SAME check
                   ;; stops a scenario for a runner crash (reason
                   ;; :interrupted) and for a stale run token (the run
                   ;; ended while this worker overran the crash bound, A1).
                   (and (= :passed scenario-status) (abort/stop? run-token))
                   {:status :skipped
                    :aborted-after (count executed-steps)
                    :stopped-reason (abort/stop-reason run-token)
                    :steps (into executed-steps
                                 (map #(prov/make-step-result % :skipped scenario-ctx nil))
                                 remaining-steps)
                    :scenario-ctx scenario-ctx
                    :capture-failures capture-failures}

                   :else
                   (let [step-index (inc (count executed-steps))
                         ;; sl-vkrq: the crash record's "step k of n", and
                         ;; the ctx the cleanup wrapper's catch reaps if
                         ;; this step throws out of the weave.
                         _ (abort/at-step! run-token (:scenario-id opts)
                                           {:index step-index
                                            :text (get-in (first remaining-steps) [:step :step/text])})
                         _ (when ctx-sink (vswap! ctx-sink assoc :ctx scenario-ctx))
                         {:keys [step-result scenario-ctx status interrupted-after-step]
                          step-capture-failures :capture-failures}
                         (classify-and-execute-step (first remaining-steps)
                                                    step-index
                                                    scenario-ctx scenario-status
                                                    interfaces registry opts)]
                     (cond
                       (or (= :interrupted status)
                           (and interrupted-after-step (= :passed status)))
                       ;; sl-900i: the step-boundary stop, reason :interrupted —
                       ;; the scenario is held, its Afters and cleanup run. The
                       ;; thread's flag is set again AFTER them (the cleanup
                       ;; wrapper, told through ctx-sink), so their own driver
                       ;; calls are not cut short; a bare caller gets it now.
                       ;; sl-pc58: an interrupt in a passed step's pause takes
                       ;; the same path; that step finished and keeps :passed.
                       (do (if ctx-sink
                             (vswap! ctx-sink assoc :interrupted true)
                             (interrupt/restore-flag!))
                           {:status :skipped
                            :aborted-after (cond-> (count executed-steps)
                                             interrupted-after-step inc)
                            :stopped-reason :interrupted
                            :steps (into (conj executed-steps step-result)
                                         (map #(prov/make-step-result % :skipped scenario-ctx nil))
                                         (rest remaining-steps))
                            :scenario-ctx scenario-ctx
                            :capture-failures (into capture-failures step-capture-failures)})

                       :else
                       (do
                         ;; sl-pc58: an interrupt in a failed or pending
                         ;; step's pause — the scenario keeps the verdict
                         ;; its step earned (fail-fast skips the rest); the
                         ;; flag is set again as on the path above.
                         (when interrupted-after-step
                           (if ctx-sink
                             (vswap! ctx-sink assoc :interrupted true)
                             (interrupt/restore-flag!)))
                         (recur (rest remaining-steps)
                              (conj executed-steps step-result)
                              scenario-ctx
                              status
                              (into capture-failures step-capture-failures)))))))]
           (finalize-scenario-results raw-results plan)))))))
