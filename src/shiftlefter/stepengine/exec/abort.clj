(ns shiftlefter.stepengine.exec.abort
  "First-class run abort (sl-617t): the process-level abort request and the
   current-run registry it is checked against — and, since sl-vkrq, the
   runner crash's bookkeeping too (one mechanism, a third arming source).

   ## The mechanism (Chair ruling 09-15)

   An abort is a cancellation flag READ at the halt gate's existing check
   sites — `run-or-skip` (no not-yet-started scenario starts) and the
   runner's setup-group loop (no later group's :start runs) — plus ONE new
   check inside the step loop, so a scenario already running stops at its
   next step boundary. A step is never interrupted (an interrupted step
   cannot clean up honestly), no nREPL interrupt or session close is ever
   involved, and no executor is `shutdownNow`-ed: the abort returns
   normally through the halt path, so Afters, capability cleanup, every
   `:stop` and the report writers all run in the ordinary epilogue.

   Why a process-level flag rather than a CAS into each gate atom: under
   `:halt-on-observation-failure` `:group`/`false` every setup group owns
   its own gate atom (created only when that group runs), and the step
   loop has no atom at all. One request read beside the atom at the same
   sites is one mechanism with two arming sources; the abort record wins
   over an observation record when both exist.

   ## The crash (sl-vkrq, Chair rulings V1 + V2)

   A runner crash — a Throwable escaping ShiftLefter's own weave — is the
   THIRD arming source: `crash!` sets the request `{:reason :crash}` (a
   crash wins over an abort already requested), so every in-flight
   scenario stops at its next step boundary exactly as an aborted one
   does, and runs its Afters and capability cleanup (V2: the user's own
   Afters run, best effort). Evidence FIRST (V1): `crash!` snapshots the
   in-flight scenarios with the step each was on, prints that list on
   stderr, hands it to the registered crash RECORDER (the runner's marker
   writer), and only then releases the `:recorded` promise every worker
   awaits (`await-crash-record!`) before its cleanup begins — so no
   cleanup can start before the record exists, by construction. Cleanup
   outcomes are appended afterwards (`cleanup-outcome!`) and read back by
   the crash epilogue (`crash-state`).

   ## The run token (sl-vkrq A1)

   A worker that overruns the crash bound is interrupted and `execute!`
   returns; `end-run!` then resets this registry, and the next warm run
   may `begin-run!` while that worker is still alive. Every per-scenario
   write carries the TOKEN `scenario-started!` handed out: a write whose
   token is not the current run's is dropped, and `stop?` answers true
   for a stale token, so a late worker never starts another step and
   never touches the next run's map.

   One run at a time by construction (the daemon's dispatch lock; cold has
   one run per JVM), so this is a single JVM-wide registry: `begin-run!`
   resets it at every `execute!`, `end-run!` clears it in the finally. An
   abort arriving with no run registered is `:idle` — nothing to abort.

   ## Two strikes (cold path only)

   `cold-sigint!` is the -main SIGINT handler's brain: strike one requests
   the abort (the caller prints the immediate line); strike two is the
   crash row — the caller runs the registered crash epilogue (8orx markers,
   the EDN crash form, the 'Runner crash:' line) and exits 3 — UNLESS the
   run is already `finalizing?` (the FINAL report writes have begun: the
   single-scope suite returned, or every setup group returned and the
   invocation surfaces are being written; Tower fold-in C1 / fit-pass
   P1): then strike two is a no-op with a line and the run exits 4 when
   its writers finish, so a strike never races them. Strikes past two are
   ignored. A second strike is the human's ruling, not a crash: it runs
   no cleanup (sl-617t), unchanged by sl-vkrq."
  (:require [clojure.string :as str])
  (:import (java.util Date)))

(def ^:private initial
  {:run nil :request nil :strikes 0 :finalizing? false
   :crash-epilogue nil :crash-recorder nil :crash nil})

(defonce ^{:doc "The JVM-wide abort registry — see the ns docstring."
           :private true}
  state
  (atom initial))

;; -----------------------------------------------------------------------------
;; Run registry (the runner's side)
;; -----------------------------------------------------------------------------

(defn begin-run!
  "Register a run in flight and forget any previous run's request. Called
   at the top of every `execute!`. The run's token is a fresh object:
   every per-scenario write is checked against it (A1)."
  []
  (reset! state (assoc initial :run {:token (Object.) :in-flight {} :results-dir nil}))
  nil)

(defn end-run!
  "Forget the run — no abort can land after this (an abort arriving now is
   `:idle`), and a worker still alive from it holds a stale token: its
   writes are dropped and `stop?` tells it to stop. Called in `execute!`'s
   finally."
  []
  (reset! state initial)
  nil)

(defn run-registered?
  "True between `begin-run!` and `end-run!`."
  []
  (some? (:run @state)))

(defn run-token
  "The current run's token, or nil when no run is registered."
  []
  (get-in @state [:run :token]))

(defn- current? [st token]
  (and (some? token) (identical? token (get-in st [:run :token]))))

(defn- owns?
  "May this write touch the registry? A nil token is a bare caller (tests,
   the REPL) and means the current run; a real token must be the current
   run's (A1)."
  [st token]
  (or (nil? token) (current? st token)))

(defn register-results-dir!
  "Record the run's results directory the moment it is created, so the
   immediate line and the detach hint can name where reports will land."
  [dir]
  (swap! state update :run #(some-> % (assoc :results-dir (some-> dir str))))
  nil)

(defn results-dir
  "The registered results dir, or nil."
  []
  (get-in @state [:run :results-dir]))

(defn register-crash-epilogue!
  "Register the thunk a cold second strike runs before exiting 3: `(f
   throwable)` writes the 8orx crash markers (when the invocation has
   surfaces) and the crash report form/line. The runner layers these: the
   invocation wrapper wraps `execute!`'s base reporter with the marker
   writes."
  [f]
  (swap! state assoc :crash-epilogue f)
  nil)

(defn crash-epilogue
  "The registered crash epilogue thunk, or nil."
  []
  (:crash-epilogue @state))

(defn register-crash-recorder!
  "Register the crash RECORDER (sl-vkrq V1): `(f crash)` is called ONCE,
   from `crash!`, with the crash map (`:throwable :scenario :in-flight`)
   BEFORE any cleanup starts, and writes the on-disk record (the runner's
   JUnit/HTML crash markers). A recorder throw is reported on stderr and
   swallowed — the stderr list `crash!` prints first is the record of last
   resort (A3)."
  [f]
  (swap! state assoc :crash-recorder f)
  nil)

(defn finalizing!
  "Mark the run's FINAL report writes as begun: the single-scope suite has
   returned, or every setup group has and the invocation surfaces are
   being written (fold-in C1 / fit-pass P1). A cold second strike from
   here on is a no-op."
  []
  (swap! state assoc :finalizing? true)
  nil)

;; -----------------------------------------------------------------------------
;; In-flight scenarios (the worker's side; every write carries the token)
;; -----------------------------------------------------------------------------

(defn scenario-started!
  "A scenario's real run began (run-or-skip's run branch). `entry` is
   `{:id pickle-id :scenario {:name :source-file :line} :steps n}` (nil
   from bare callers: counted, not named). `expected-token` (A1): the run
   this scenario was scheduled for; when it is not the current run's,
   nothing is registered and nil is returned. Returns the run TOKEN the
   worker must hand to every later write — nil when no run is registered."
  ([] (scenario-started! nil nil))
  ([entry] (scenario-started! entry nil))
  ([entry expected-token]
   (let [id (or (:id entry) (Object.))
         st (swap! state (fn [st]
                           (if (or (nil? expected-token) (current? st expected-token))
                             (update st :run
                                     #(some-> % (assoc-in [:in-flight id]
                                                          (assoc (or entry {}) :id id :step nil))))
                             st)))]
     (when (or (nil? expected-token) (current? st expected-token))
       (get-in st [:run :token])))))

(defn at-step!
  "The step a scenario is about to run: `{:index k :text}` (1-based). The
   step loop calls this before every step; a stale token is dropped."
  [token id step]
  (swap! state (fn [st]
                 (if (and (owns? st token) (get-in st [:run :in-flight id]))
                   (assoc-in st [:run :in-flight id :step] step)
                   st)))
  nil)

(defn scenario-finished!
  "A scenario's real run ended (its Afters/cleanup included). A stale
   token is dropped."
  ([] (scenario-finished! nil nil))
  ([token] (scenario-finished! token nil))
  ([token id]
   (swap! state (fn [st]
                  (if (and (:run st) (owns? st token))
                    (update-in st [:run :in-flight]
                               (fn [m] (if id (dissoc m id) (dissoc m (first (keys m))))))
                    st)))
   nil))

(defn in-flight
  "The in-flight scenarios of the current run, as entries (see
   `scenario-started!`), each with its latest `:step`."
  []
  (vec (vals (get-in @state [:run :in-flight]))))

;; -----------------------------------------------------------------------------
;; The request (the aborter's side: SIGINT handler, daemon op — and the crash)
;; -----------------------------------------------------------------------------

(defn requested?
  "True once an abort has been requested for the run in flight (or a
   crash armed it)."
  []
  (some? (:request @state)))

(defn request-reason
  "`:aborted` or `:crash` while a request stands, else nil."
  []
  (get-in @state [:request :reason]))

(defn stop?
  "The step-boundary question (sl-617t site, sl-vkrq A1): true when a
   request stands — abort or crash — OR when `token` is not the current
   run's (the run ended while this worker was still running: stop now,
   write nothing). A nil token (bare callers) reads the request alone."
  [token]
  (let [st @state]
    (or (some? (:request st))
        (and (some? token) (not (current? st token))))))

(defn stop-reason
  "The held reason for a scenario `stop?` stopped: `:aborted` for the
   abort, `:interrupted` for a crash or a stale token."
  [token]
  (let [st @state]
    (cond
      (not (current? st token)) (if (some? token)
                                  :interrupted
                                  (if (= :aborted (get-in st [:request :reason]))
                                    :aborted
                                    :interrupted))
      (= :aborted (get-in st [:request :reason])) :aborted
      :else :interrupted)))

(defn request!
  "Request the abort. Returns `{:status :aborting|:already-aborting
   :in-flight n :results-dir d}` when a run is registered, or
   `{:status :idle}` when nothing is running — an idle abort changes
   nothing. Idempotent: a second request re-reports `:already-aborting`."
  []
  (let [[old {:keys [run]}]
        (swap-vals! state (fn [{:keys [run request] :as st}]
                            (if (and run (nil? request))
                              (assoc st :request {:reason :aborted
                                                  :requested-at (Date.)})
                              st)))]
    (if (nil? run)
      {:status :idle}
      {:status (if (nil? (:request old)) :aborting :already-aborting)
       :in-flight (count (:in-flight run))
       :results-dir (:results-dir run)})))

;; -----------------------------------------------------------------------------
;; The crash (sl-vkrq)
;; -----------------------------------------------------------------------------

(def crash-record-wait-ms
  "How long a worker waits for the crash record before its cleanup
   (`await-crash-record!`) — a guard against a hung recorder, not a budget:
   the recorder is two file writes."
  10000)

(defn- in-flight-line
  "One stderr line per in-flight scenario: name, file:line, step k of n."
  [{:keys [scenario steps step]}]
  (str "  interrupted: " (:name scenario)
       (when (:source-file scenario)
         (str " (" (:source-file scenario) ":" (:line scenario) ")"))
       (if step
         (str " at step " (:index step) " of " steps ": " (:text step))
         " before its first step")))

(defn crash-lines
  "The stderr lines `crash!` prints the instant the crash is recorded
   (A3): the exception, the crashed scenario when one is named, and every
   in-flight scenario with its step. Pure; the epilogue reuses it."
  [{:keys [^Throwable throwable scenario in-flight]}]
  (into [(str "Runner crash recorded: " (.getName (class throwable)) ": "
              (ex-message throwable))]
        (concat
         (when scenario
           [(str "  in scenario: " (:name scenario)
                 (when (:source-file scenario)
                   (str " (" (:source-file scenario) ":" (:line scenario) ")")))])
         (if (seq in-flight)
           (map in-flight-line in-flight)
           ["  no other scenario was in flight"]))))

(defn also-crash-lines
  "The stderr lines a later crash of the same run prints (sl-gvuy): the
   exception and the scenario it escaped. Pure."
  [{:keys [^Throwable throwable scenario]}]
  (cond-> [(str "Runner crash also recorded: " (.getName (class throwable)) ": "
                (ex-message throwable))]
    scenario (conj (str "  in scenario: " (:name scenario)
                        (when (:source-file scenario)
                          (str " (" (:source-file scenario) ":" (:line scenario) ")"))))))

(defn crash!
  "Arm the crash (the third arming source) and write the evidence FIRST
   (V1). Idempotent: the first caller — a worker's catch or the
   coordinator — wins; later callers return nil at once. On the first
   call: the request becomes `{:reason :crash}` (over an abort already
   standing), the in-flight scenarios are snapshotted with their steps
   (`scenario` is the crashed one's identity, nil for a coordinator
   throw), the list is printed on stderr, the registered recorder runs
   (its throw is one stderr line), and the `:recorded` promise is
   delivered so waiting workers may clean up. Returns the crash map when
   this call recorded it, else nil. No run registered → nil, nothing.

   `token` (sl-53ag, Warden 0.5.8): the run the caller belongs to, checked
   with `owns?` like every other write here. A worker that outlives its
   run holds a stale token, so its catch can never arm the NEXT warm run;
   nil is a bare caller (tests, the REPL) and means the current run. The
   2-arity is that nil.

   A LATER crash of the same run (sl-gvuy, Warden 0.5.8; the Chair: keep
   each worker's crash, not first-one-wins): a second worker whose
   scenario also escaped is appended to `[:crash :also]` as `{:throwable
   :scenario :thread}`, removed from the first crash's `:in-flight` (it
   crashed; it was not merely interrupted), and printed as one
   `Runner crash also recorded: …` block. The first crash stays the
   primary and is the only one that runs the recorder and delivers the
   promise; the later call still returns nil. The same throwable handed in
   again (the coordinator re-raising a worker's crash, the unwind) is not
   a second crash."
  ([^Throwable t scenario] (crash! nil t scenario))
  ([token ^Throwable t scenario]
  (let [recorded (promise)
        [old new] (swap-vals! state
                              (fn [{:keys [run crash] :as st}]
                                (cond
                                  (and run (nil? crash) (owns? st token))
                                  (assoc st
                                         :request {:reason :crash :requested-at (Date.)}
                                         :crash {:throwable t
                                                 :scenario scenario
                                                 ;; The OTHER scenarios: the crashed one
                                                 ;; is `:scenario`, and its own unwind is
                                                 ;; the wrapper's catch.
                                                 :in-flight (vec (remove #(and scenario (= scenario (:scenario %)))
                                                                         (vals (:in-flight run))))
                                                 :not-started nil
                                                 :cleanup []
                                                 :also []
                                                 :recorded recorded})

                                  (and run crash (owns? st token)
                                       (not (identical? t (:throwable crash)))
                                       (not-any? #(identical? t (:throwable %)) (:also crash)))
                                  (-> st
                                      (update-in [:crash :also] (fnil conj [])
                                                 {:throwable t :scenario scenario
                                                  :thread (.getName (Thread/currentThread))})
                                      (update-in [:crash :in-flight]
                                                 (fn [fl] (vec (remove #(and scenario (= scenario (:scenario %))) fl)))))

                                  :else
                                  st)))
        first-record
        (when (and (:run old) (nil? (:crash old)) (some? (:crash new)))
      (let [crash (:crash new)]
        (try
          (binding [*out* *err*]
            ;; One write, so the block stays contiguous beside a console
            ;; reporter's line on the coordinator thread (A5).
            (print (str (str/join "\n" (crash-lines crash)) "\n"))
            (flush))
          (catch Throwable _ nil))
        (when-let [recorder (:crash-recorder new)]
          (try (recorder crash)
               (catch Throwable e
                 (try (binding [*out* *err*]
                        (println (str "Crash record not written: "
                                      (.getName (class e)) ": " (ex-message e))))
                      (catch Throwable _ nil)))))
        (deliver recorded true)
        crash))]
    ;; sl-gvuy: a later crash of the same run, appended above.
    (when (> (count (get-in new [:crash :also])) (count (get-in old [:crash :also])))
      (try
        (binding [*out* *err*]
          (print (str (str/join "\n" (also-crash-lines (peek (get-in new [:crash :also])))) "\n"))
          (flush))
        (catch Throwable _ nil)))
    first-record)))

(defn crashed?
  "True once `crash!` armed the current run."
  []
  (some? (:crash @state)))

(defn await-crash-record!
  "Block until the crash record is written (bounded by
   `crash-record-wait-ms`), so a worker's cleanup never precedes the
   evidence. Returns at once when no crash is armed."
  []
  (when-let [p (get-in @state [:crash :recorded])]
    (deref p crash-record-wait-ms :timeout))
  nil)

(defn cleanup-outcome!
  "Append one cleanup outcome to the crash record (never thrown, V2 +
   groom item 5): `{:scenario identity :status :cleaned|:failed|:running
   …}` with the hook records and the capability-cleanup record as the
   worker produced them. Dropped for a stale token (A1); the coordinator
   passes its own run token."
  [token outcome]
  (swap! state (fn [st]
                 (if (and (:crash st) (owns? st token))
                   (update-in st [:crash :cleanup] conj outcome)
                   st)))
  nil)

(defn not-started!
  "Record how many plans the crash kept from ever starting (F2)."
  [token n]
  (swap! state (fn [st]
                 (if (and (:crash st) (owns? st token))
                   (assoc-in st [:crash :not-started] n)
                   st)))
  nil)

(defn crash-state
  "The crash map (`:throwable :scenario :in-flight :not-started :cleanup`),
   or nil when no crash is armed. Read by the crash epilogue to append
   the outcomes to the record."
  []
  (some-> (:crash @state) (dissoc :recorded)))

(defn halt-record
  "The suite-level `:halted` record for an aborted run — the same slot the
   observation halt fills, with the reason on it. `after-scenario` = how
   many scenarios reached a verdict before the gate closed (nat-int; 0 when
   the abort landed before the first)."
  [after-scenario]
  {:reason :aborted :after-scenario after-scenario})

(defn announce-line
  "The line printed the instant the trap fires (Chair's condition: before
   any waiting). `in-flight` = scenarios finishing their current step."
  [{:keys [in-flight results-dir]}]
  (str "aborting: " (or in-flight 0)
       " scenario(s) finishing their current step, then Afters, cleanup,"
       " :stop; reports will land at "
       (or results-dir "the configured report paths")))

(defn cold-sigint!
  "The cold SIGINT handler's decision. Returns a map with `:outcome`:
   `:no-run` (nothing registered — the caller keeps the JVM's 130),
   `:aborting` (strike one; `:in-flight`/`:results-dir` for the line),
   `:crash` (strike two; `:finalizing?` and `:crash-epilogue` for the
   caller), or `:ignored` (strike three and later)."
  []
  (let [{:keys [run strikes finalizing? crash-epilogue]}
        (swap! state (fn [st] (if (:run st) (update st :strikes inc) st)))]
    (cond
      (nil? run) {:outcome :no-run}
      (= 1 strikes) (let [r (request!)]
                      (assoc r :outcome :aborting))
      (= 2 strikes) {:outcome :crash
                     :finalizing? finalizing?
                     :crash-epilogue crash-epilogue}
      :else {:outcome :ignored})))
