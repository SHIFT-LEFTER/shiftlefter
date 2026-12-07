(ns shiftlefter.denials.session
  "AUTHENTICATED AS TYPE T — the one function behind it (sl-5ns1, scope
   point 7; groom ruling R6, sitting rulings S7, S8, S10). The 0.6
   contracts work replaces how this is realized; nothing else in the
   executor knows how a type becomes a browser.

   A session row from the plan (`type` × `instance`, with `{:auth …
   :wears …}`) becomes a FRESH browser (Tower's pin P1: no scenario in the
   run has touched it — provisioning starts from an EMPTY ctx, so the
   persistent-subject and shared-impl paths have nothing to hand back):

   - `:auth :none`     → an anonymous browser, provisioned through the
                         engine's own `ensure-capability-for-svo` (the path
                         a scenario's first step takes: factory, impl-key,
                         `:on-provision` hook).
   - `{:macro \"key\"}` → the recipe. A synthetic one-step scenario whose
                         text is the macro call is compiled by the engine
                         (`compile-suite`: expansion, binding, the glossary
                         lints) and executed by `execute-scenario` with the
                         run's interfaces, timing, enforcement and adapter
                         registry — exactly what a feature step gets. The
                         browser is the one web capability the recipe left
                         behind. It is NOT a scenario (pin P2): it goes
                         through none of the suite's counting, reporting or
                         event paths.
   - a declared recipe that cannot bind or does not PASS → `:unprovisioned`
                         (S7): the run fails, the record names the recipe,
                         the step that failed and its error.
   - `{:fn my.ns/login}`  → the recipe is a project FUNCTION (sl-tf6n). The
                         anonymous browser for the type is provisioned the
                         same way, then the function is resolved
                         (`requiring-resolve`; a `setup.clj` namespace is
                         loaded by the runner before the matrix) and called
                         with ONE map — `{:browser :type :instance
                         :base-url}` — on the calling thread. It fails only
                         by THROWING (Tower's pin P4): its return value is
                         ignored, and the proof that the login worked is the
                         proving page (S9), as for a macro. A throw is
                         `:unprovisioned {:kind :fn :recipe \"my.ns/login\"
                         :error …}`, with `:class` when the throw carries an
                         `:error/class` or is a transport-class or
                         net-unreachable driver answer (`:observation`: the
                         app never answered — exit 4, as for a macro). A
                         symbol that resolves to nothing is `:unprovisioned`
                         too, saying so.
   - `:auth :costume` or a `:wears` layer → `:unprovisionable` (S8: a
                         later slice), named by kind.

   Returns `{:ok {:ctx :browser :subject :login {:kind :ms …}}}`,
   `{:unprovisioned {…}}` or `{:unprovisionable {:kind …}}`. `close!`
   releases every capability the ctx holds, through the same adapter
   cleanup a scenario's end runs."
  (:require [clojure.string :as str]
            [shiftlefter.adapters.registry :as registry]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.interrupt :as interrupt]
            [shiftlefter.runner.cause-chain :as cause-chain]
            [shiftlefter.stepengine.compile :as compile]
            [shiftlefter.stepengine.exec :as exec]
            [shiftlefter.stepengine.exec.provisioning :as prov]))

(defn- now-ms
  "The clock's `now` (sl-dej4: the executor hands its `:clock` down so the
   `:ms` a login took is read off the same clock as every visit); the
   JVM's monotonic clock when none (sl-4dih)."
  [{:keys [clock]}]
  ((or (:now clock) #(quot (System/nanoTime) 1000000))))

(defn- base-ctx
  "The empty scenario ctx with the run's stashes — what `execute-scenario`
   builds for a real scenario before its first step."
  [{:keys [interfaces timing enforcement]}]
  (cond-> {}
    (seq interfaces) (cap/assoc-run-interfaces interfaces)
    (seq timing) (cap/assoc-run-timing timing)
    (seq enforcement) (cap/assoc-run-enforcement enforcement)))

(defn- web-capabilities
  "`[[cap-name entry] …]` for every capability in `ctx` whose interface is
   of type :web."
  [ctx interfaces]
  (for [[cap-name entry] (cap/all-capabilities ctx)
        :let [{:keys [interface]} (cap/parse-capability-name cap-name)]
        :when (= :web (get-in interfaces [interface :type] interface))]
    [cap-name entry]))

(defn driver-evidence
  "sl-7h2d: for each capability `ctx` holds whose cleanup handle carries a
   WebDriver driver (`:etaoin-driver`, the WebDriver adapter's), the
   ChromeDriver it talks to — `{:capability :driver-port :driver-pid
   :driver-alive?}` — read at the moment a session aborts, BEFORE the close.
   A session that went \"invalid session id\" mid-matrix (once, 11-20)
   then says whether its own ChromeDriver was still running on its port.
   Other adapters add nothing. Never throws."
  [ctx]
  (vec
   (for [[cap-name entry] (cap/all-capabilities ctx)
         :let [driver (:etaoin-driver (:cleanup-handle entry))]
         :when (map? driver)]
     ;; etaoin keeps a babashka.process record under :process, the
     ;; java.lang.Process inside it at :proc (measured, etaoin 1.1.43)
     (let [p (:process driver)
           ^Process proc (if (instance? Process p) p (:proc p))
           pid (when (instance? Process proc) (try (.pid proc) (catch Throwable _ nil)))]
       (cond-> {:capability cap-name :driver-port (:port driver)}
         pid (assoc :driver-pid pid
                    :driver-alive? (try (.isAlive proc) (catch Throwable _ nil))))))))

(defn close!
  "Release every capability `ctx` holds through its adapter's cleanup (the
   handle when the adapter keeps one apart from the impl). Returns the
   adapters' results; never throws."
  [ctx {:keys [interfaces registry]}]
  (vec
   (for [[cap-name entry] (cap/all-capabilities ctx)
         :let [{:keys [interface]} (cap/parse-capability-name cap-name)
               adapter (get-in interfaces [interface :adapter])
               handle (or (:cleanup-handle entry) (:impl entry))]
         :when adapter]
     (try
       (if registry
         (registry/cleanup-capability adapter handle registry)
         (registry/cleanup-capability adapter handle))
       (catch Throwable t
         {:error {:message (ex-message t)}})))))

(defn- launch-failure
  "sl-jbuz: the browser could not be STARTED (a capability provisioning
   failure: the driver missing, the wrong version, a refused attach). Not a
   login the app refused — a dead driver, which the exit contract reads as
   unobserved (exit 4), counted apart."
  [kind error-message & {:as more}]
  {:unprovisioned (merge {:kind kind :class :observation :stage :launch :error error-message} more)})

(defn- provisioning-failure?
  "Did the login scenario end because a capability could not be provisioned
   (sl-7c7i's harness flip) — never a step's own failure?"
  [result]
  (let [e (:error result)]
    (and (= :error (:status result))
         (or (prov/provisioning-error? e)
             (= :scenario/eager-provisioning-failed (:type e))))))

(defn- anonymous
  [{:keys [type instance interfaces registry] :as opts}]
  (let [t0 (now-ms opts)
        r (exec/ensure-capability-for-svo (base-ctx opts) {:interface instance :subject type}
                                          interfaces registry)]
    (if (:error r)
      (launch-failure :anonymous (get-in r [:error :message]))
      (let [ctx (:ok r)]
        {:ok {:ctx ctx
              :browser (cap/get-capability ctx instance type)
              :subject type
              :login {:kind :anonymous :ms (- (now-ms opts) t0)}}}))))

(defn login-pickle
  "The synthetic one-step scenario that calls the recipe macro. Never a
   scenario of the suite: it exists only inside `authenticated-as`."
  [type macro-key]
  (let [loc {:line 0 :column 0}]
    {:pickle/id (java.util.UUID/randomUUID)
     :pickle/name (str "derived denials: " (name type) " logs in")
     :pickle/source-file "<derived denials>"
     :pickle/location loc
     :pickle/tags []
     :pickle/steps [{:step/id (java.util.UUID/randomUUID)
                     :step/keyword "When "
                     :step/text (str macro-key " +")
                     :step/location loc
                     :step/origin :scenario
                     :step/arguments []}]}))

(defn- diagnostics-text [diagnostics]
  (let [msgs (concat (map :message (:macro-errors diagnostics))
                     (map :message (:errors diagnostics))
                     (for [u (:undefined diagnostics)]
                       (str "undefined step: " (or (get-in u [:step :step/text]) (:text u) (pr-str u))))
                     (for [a (:ambiguous diagnostics)]
                       (str "ambiguous step: " (or (get-in a [:step :step/text]) (:text a) (pr-str a))))
                     (map :message (:svo-issues diagnostics)))]
    (if (seq msgs)
      (str/join "; " (remove str/blank? (map str msgs)))
      "the recipe did not bind")))

(defn- failed-step
  "The step that failed — the expanded step carrying the error, not the
   macro's wrapper (whose status is a rollup)."
  [result]
  (let [failed (filter #(contains? #{:failed :error :pending} (:status %)) (:steps result))]
    (or (first (filter #(and (:error %) (not (get-in % [:step :step/synthetic?]))) failed))
        (first (filter :error failed))
        (first failed))))

(defn- macro-login
  [{:keys [type macro-key interfaces registry config stepdefs run-seed] :as opts}]
  (let [t0 (now-ms opts)
        {:keys [plans runnable? diagnostics macro-errors]}
        (compile/compile-suite config [(login-pickle type macro-key)] stepdefs
                               (cond-> {} registry (assoc :adapter-registry registry)))
        plan (first plans)
        ;; sl-d7ob (b): a step of the recipe acts as a persona that wears a
        ;; costume (bind stamped its :wears) — that browser would be the
        ;; costume's Chrome, not a fresh one
        worn (some #(let [svo (get-in % [:binding :svo])] (when (:wears svo) svo))
                   (:plan/steps plan))]
    (cond
      worn
      {:unprovisionable {:kind :costume-layer :persona (:subject worn) :wears (:wears worn)}}

      (not (and runnable? plan (:plan/runnable? plan)))
      {:unprovisioned {:kind :macro :recipe macro-key
                       :error (diagnostics-text (cond-> diagnostics
                                                  (seq macro-errors) (assoc :macro-errors macro-errors)))}}

      :else
      (let [result (exec/execute-scenario plan (base-ctx opts)
                                          (cond-> {:interfaces interfaces
                                                   :timing (:timing config)
                                                   :enforcement (:enforcement config)
                                                   :provisioning :eager}
                                            registry (assoc :adapter-registry registry)
                                            run-seed (assoc :run-seed run-seed)))
            ctx (:scenario-ctx result)
            caps (web-capabilities ctx interfaces)
            ms (- (now-ms opts) t0)]
        (cond
          ;; sl-jbuz: the recipe's browser never started — a dead driver,
          ;; not a failed login (a step's own failure stays below, exit 1)
          (provisioning-failure? result)
          (do (close! ctx opts)
              (launch-failure :macro (or (get-in result [:error :message]) "the browser could not be started")
                              :recipe macro-key))

          (not= :passed (:status result))
          (let [step (failed-step result)
                err (or (:error step) (:error result))]
            (close! ctx opts)
            {:unprovisioned (cond-> {:kind :macro :recipe macro-key
                                     :step (get-in step [:step :step/text])
                                     :error (or (:message err) (some-> err pr-str) (name (:status result)))}
                              ;; sl-c809 pin P2: the failing step's error class
                              ;; when it carries one — :observation means the app
                              ;; never answered (a dead app), not a wrong password
                              (:error/class err) (assoc :class (:error/class err)))})

          (not= 1 (count caps))
          (do (close! ctx opts)
              {:unprovisioned {:kind :macro :recipe macro-key
                               :error (if (empty? caps)
                                        "the recipe opened no browser"
                                        (str "the recipe acts as more than one subject ("
                                             (str/join ", " (map (comp name first) caps))
                                             ") — a login recipe must act as ONE subject"))}})

          :else
          (let [[cap-name entry] (first caps)
                subject (:subject (cap/parse-capability-name cap-name))]
            {:ok {:ctx ctx :browser (:impl entry) :subject (or subject type)
                  :login {:kind :macro :recipe macro-key :ms ms
                          :instance (:interface (cap/parse-capability-name cap-name))}}}))))))

(defn- throw-class
  "The error class a login function's throw carries, when it carries one:
   its own `:error/class`, else `:observation` for a transport-class or
   net-unreachable driver answer (the app never answered — read as a dead
   app, sl-c809 pin P2), else nil."
  [t]
  (or (:error/class (ex-data t))
      (when (and (instance? clojure.lang.ExceptionInfo t)
                 (or (browser-errors/observation-error? t)
                     (browser-errors/unreachable-net-error t)))
        :observation)))

(defn- fn-login
  [{:keys [type instance interfaces] :as opts} sym]
  (let [t0 (now-ms opts)
        recipe (str sym)
        r (anonymous opts)]
    (if-not (:ok r)
      ;; sl-jbuz: the fresh browser never started — anonymous's launch
      ;; failure, carried with this recipe's name
      {:unprovisioned (assoc (:unprovisioned r) :kind :fn :recipe recipe)}
      (let [{:keys [ctx browser]} (:ok r)
            ;; sl-gv9l (b): a namespace that will not load (a compile error,
            ;; a missing file) says WHY, through the shared loader error
            ;; (sl-35tc) — it was caught and discarded as "no such function"
            [f load-throw] (try [(requiring-resolve sym) nil]
                                (catch Throwable t [nil t]))]
        (if-not f
          (do (close! ctx opts)
              {:unprovisioned {:kind :fn :recipe recipe
                               :error (if load-throw
                                        (:message (cause-chain/load-error
                                                   :denials/login-fn-load-failed
                                                   (str "login function namespace " (or (namespace sym) sym))
                                                   nil load-throw))
                                        (str "no such function " sym
                                             " — is its namespace loaded (setup.clj) or on the classpath?"))}})
          (try
            (f {:browser browser :type type :instance instance
                :base-url (get-in interfaces [instance :config :base-url])})
            {:ok {:ctx ctx :browser browser :subject type
                  :login {:kind :fn :recipe recipe :ms (- (now-ms opts) t0) :instance instance}}}
            (catch Throwable t
              ;; sl-d7ob (a): an interrupt is not a failed login — restore
              ;; the flag (the executor's R3 rule), so the stop machinery
              ;; reads this session as aborted
              (when (interrupt/interrupt? t)
                (interrupt/restore-flag!))
              (close! ctx opts)
              {:unprovisioned (cond-> {:kind :fn :recipe recipe
                                       :error (or (ex-message t) (.getName (class t)))}
                                (throw-class t) (assoc :class (throw-class t)))})))))))

(defn authenticated-as
  "Make type `:type` exist on instance `:instance` as declared by
   `:session` (`{:auth … :wears …}`). See the namespace docstring."
  [{:keys [session] :as opts}]
  (let [auth (:auth session)]
    (cond
      (= :costume auth) {:unprovisionable {:kind :costume}}
      (:wears session) {:unprovisionable {:kind :costume-layer}}
      (and (map? auth) (qualified-symbol? (:fn auth))) (fn-login opts (:fn auth))
      (= :none auth) (anonymous opts)
      (and (map? auth) (string? (:macro auth))) (macro-login (assoc opts :macro-key (:macro auth)))
      :else {:unprovisionable {:kind :undeclared}})))
