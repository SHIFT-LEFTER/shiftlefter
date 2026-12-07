(ns shiftlefter.stepengine.exec-crash-cleanup-test
  "sl-vkrq at the engine: the crashed scenario's OWN unwind and the abort
   registry as the crash's bookkeeping.

   (a) acceptance c — an escape AFTER provisioning (`KABOOM@after-steps`):
       the crashed scenario's live capability is cleaned and its After
       hooks run, from the wrapper's catch, outcomes on the crash record.
   (b) A2 — no double cleanup: an escape after the Afters ran
       (`KABOOM@after-afters`) runs no After twice and cleans the
       capability exactly once.
   (c) the registry: `crash!` is idempotent and snapshots the in-flight
       scenarios with their steps; a stale token's writes are dropped and
       `stop?` tells a stale worker to stop (A1)."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.stepengine.exec :as exec]
            [shiftlefter.stepengine.exec-test :as et]
            [shiftlefter.stepengine.exec.abort :as abort]
            [shiftlefter.test-helpers.adapter-registry :as mock]))

(use-fixtures :each (fn [f] (abort/begin-run!) (try (f) (finally (abort/end-run!)))))

(def ^:private interfaces
  {:web {:type :web :adapter :stub-web :config {}}})

(defn- kaboom-plan
  "One step that puts an ephemeral capability into ctx (what provisioning
   leaves behind), under a Before/After pair that records into `log`."
  [log]
  (-> (et/make-plan [(et/make-bound-step
                      (fn [ctx]
                        (swap! log conj :step)
                        (cap/assoc-capability ctx :web {:fake :browser} :ephemeral))
                      1 [])])
      (assoc-in [:plan/pickle :pickle/name] "KABOOM")
      (assoc :plan/hooks
             [{:name "trace"
               :registration {:path "/proj/hooks.clj"}
               :tag-source {:file "features/h.feature" :line 1}
               :before (fn [_] (swap! log conj :before) {})
               :after (fn [_] (swap! log conj :after) nil)}])))

(defn- escape!
  "Run the plan with the instrument; returns the Throwable that escaped."
  [plan log events spec]
  (try
    (exec/execute-suite [plan] {:interfaces interfaces
                                :adapter-registry (mock/registry {:stub-web {:events events}})
                                :internal-scenario-crash-on spec})
    ::no-escape
    (catch Throwable t
      (swap! log conj :escaped)
      t)))

(deftest crashed-scenario-cleans-its-own-capability-and-runs-its-afters
  (testing "acceptance c: the escape comes after provisioning"
    (let [log (atom []) events (atom [])
          t (escape! (kaboom-plan log) log events "KABOOM@after-steps")]
      (is (instance? clojure.lang.ExceptionInfo t) "the original throwable escaped")
      (is (= [:before :step :after :escaped] @log)
          "the After ran once, from the catch, before the rethrow")
      (is (= [[:cleanup :stub-web]] @events)
          "the live capability was closed exactly once")
      (let [{:keys [scenario cleanup in-flight]} (abort/crash-state)]
        (is (= "KABOOM" (:name scenario)) "the registry names the crashed scenario")
        (is (= [] in-flight) "nothing else was in flight")
        (is (= 1 (count cleanup)))
        (let [c (first cleanup)]
          (is (true? (:crashed? c)))
          (is (= :cleaned (:status c)))
          (is (= [{:name "trace" :phase :after :status :ok}]
                 (mapv #(select-keys % [:name :phase :status]) (:hooks c))))
          (is (= 1 (count (:cleaned (:capability-cleanup c))))))))))

(deftest escape-after-the-afters-runs-no-after-twice
  (testing "A2: the catch runs only the phases the throw came before"
    (let [log (atom []) events (atom [])
          t (escape! (kaboom-plan log) log events "KABOOM@after-afters")]
      (is (instance? clojure.lang.ExceptionInfo t))
      (is (= 1 (count (filter #{:after} @log))) "the After ran exactly once")
      (is (= [[:cleanup :stub-web]] @events)
          "capability cleanup had not run yet, so the catch ran it — once")
      (let [c (first (:cleanup (abort/crash-state)))]
        (is (= :cleaned (:status c)))
        (is (nil? (:hooks c)) "no Afters re-run by the catch")))))

(deftest registry-is-the-crash-bookkeeping
  (testing "crash! is idempotent and snapshots in-flight scenarios with their step"
    (let [token (abort/run-token)
          entry {:id :p1 :scenario {:name "slow" :source-file "f.feature" :line 3} :steps 2}
          got (abort/scenario-started! entry token)]
      (is (identical? token got))
      (abort/at-step! token :p1 {:index 1 :text "waits"})
      (let [first-call (binding [*err* (java.io.StringWriter.)]
                         (abort/crash! (ex-info "boom" {}) nil))]
        (is (map? first-call))
        (is (= [{:scenario {:name "slow" :source-file "f.feature" :line 3} :steps 2
                 :step {:index 1 :text "waits"}}]
               (mapv #(select-keys % [:scenario :steps :step]) (:in-flight first-call))))
        (is (= :crash (abort/request-reason)) "the third arming source")
        (is (abort/requested?))
        (is (abort/stop? token))
        (is (= :interrupted (abort/stop-reason token))))
      (is (nil? (binding [*err* (java.io.StringWriter.)]
                  (abort/crash! (ex-info "second" {}) nil)))
          "a later caller no-ops")
      (abort/await-crash-record!)
      (abort/cleanup-outcome! token {:scenario {:name "slow"} :status :cleaned})
      (is (= 1 (count (:cleanup (abort/crash-state)))))))
  (testing "A1: a stale token writes nothing and is told to stop"
    (let [stale (abort/run-token)]
      (abort/end-run!)
      (abort/begin-run!)
      (is (abort/stop? stale) "the run ended under this worker")
      (is (= :interrupted (abort/stop-reason stale)))
      (is (nil? (abort/scenario-started! {:id :late} stale)) "no registration for a stale token")
      (abort/at-step! stale :late {:index 2 :text "x"})
      (abort/cleanup-outcome! stale {:scenario {:name "late"} :status :cleaned})
      (is (= [] (abort/in-flight)) "the next run's map is untouched")
      (is (nil? (abort/crash-state)))
      (is (not (abort/stop? (abort/run-token))) "the current run is unaffected"))))

(defn- waiting-plan
  "B: step 1 signals `started` and takes a moment; step 2 must never run;
   the After records whether the recorder had finished when it ran."
  [log started recorder-done?]
  (-> (et/make-plan [(et/make-bound-step
                      (fn []
                        (deliver started true)
                        (Thread/sleep 300)
                        (swap! log conj :b-step-1)
                        nil)
                      0 [])
                     (et/make-bound-step (fn [] (swap! log conj :b-step-2) nil) 0 [])])
      (assoc-in [:plan/pickle :pickle/name] "B at a boundary")
      (assoc :plan/hooks
             [{:name "trace-b"
               :registration {:path "/proj/hooks.clj"}
               :tag-source {:file "features/h.feature" :line 1}
               :after (fn [_] (swap! log conj [:after-b {:recorder-done? @recorder-done?}]) nil)}])))

(defn- kaboom-after-plan
  "KABOOM: waits until B has started, then escapes after its step."
  [started]
  (-> (et/make-plan [(et/make-bound-step
                      (fn [] (when (= :timeout (deref started 5000 :timeout))
                               (throw (ex-info "B never started" {})))
                        nil)
                      0 [])])
      (assoc-in [:plan/pickle :pickle/name] "KABOOM")))

(deftest in-flight-worker-waits-for-the-record-before-its-afters
  (testing "P1 / V1 by construction: B reaches its step boundary while the
            recorder is still writing; its After must not run until the
            recorder has finished"
    (let [log (atom []) started (promise) release (promise)
          recorder-done? (atom false)
          ;; The recorder blocks until the test releases it, 1.5 s after
          ;; B's step (300 ms) has long returned at its boundary.
          _ (abort/register-crash-recorder!
             (fn [_crash]
               (deref release 10000 :timeout)
               (reset! recorder-done? true)))
          releaser (future (Thread/sleep 1500) (deliver release true))
          t (try (binding [*err* (java.io.StringWriter.)]
                   (exec/execute-suite [(waiting-plan log started recorder-done?)
                                        (kaboom-after-plan started)]
                                       {:max-parallel 2
                                        :internal-scenario-crash-on "KABOOM@after-steps"}))
                 ::no-escape
                 (catch Throwable t t))]
      @releaser
      (is (instance? clojure.lang.ExceptionInfo t) "the escape propagated")
      (let [after (some #(when (and (vector? %) (= :after-b (first %))) (second %)) @log)]
        (is (some? after) "B's After ran before execute-suite returned")
        (is (true? (:recorder-done? after))
            "…and only after the recorder had finished writing the record"))
      (is (not (some #{:b-step-2} @log)) "B ran no further step")
      (let [b (some #(when (= "B at a boundary" (-> % :scenario :name)) %)
                    (:cleanup (abort/crash-state)))]
        (is (= :cleaned (:status b)))
        (is (true? (:stopped? b)))
        (is (= 1 (:after-step b)))))))

(deftest a-result-that-ran-to-its-own-verdict-is-not-called-interrupted
  (testing "P2: a sibling that finished (red) on its own between the crash
            and the drain is recorded as ran-to, never as cleanup failed"
    (let [started (promise)
          red (-> (et/make-plan [(et/make-bound-step
                                  (fn [] (deliver started true)
                                    (Thread/sleep 300)
                                    (throw (ex-info "the app answered wrong" {})))
                                  0 [])])
                  (assoc-in [:plan/pickle :pickle/name] "Red on its own"))
          t (try (binding [*err* (java.io.StringWriter.)]
                   (exec/execute-suite [red (kaboom-after-plan started)]
                                       {:max-parallel 2
                                        :internal-scenario-crash-on "KABOOM@after-steps"}))
                 ::no-escape
                 (catch Throwable t t))]
      (is (instance? clojure.lang.ExceptionInfo t))
      (let [r (some #(when (= "Red on its own" (-> % :scenario :name)) %)
                    (:cleanup (abort/crash-state)))]
        (is (some? r) "the red sibling's unwind is on the record")
        (is (false? (:stopped? r)) "it was not stopped by the crash")
        (is (= :failed (:ran-to r)) "its own verdict is named, not reported")
        (is (nil? (:after-step r)))
        (is (= :cleaned (:status r)) "its own failure is not a cleanup failure")))))

(deftest a-sibling-that-finishes-before-the-crash-marker-is-cleaned-not-running
  (testing "the race the full suite hit (seed 266426443, 2026-11-18): the one
            record promise releases B's unwind and KABOOM's own cleanup at
            once, so B's result can reach the coordinator BEFORE KABOOM's
            crash marker. B is on the record as cleaned at its step, never
            'still running', and never released to the report plane (A6)"
    (let [log (atom []) started (promise) release (promise)
          recorder-done? (atom false)
          completed (atom [])
          _ (abort/register-crash-recorder!
             (fn [_crash]
               (deref release 10000 :timeout)
               (reset! recorder-done? true)))
          releaser (future (Thread/sleep 300) (deliver release true))
          ;; KABOOM's own After (run by its catch, after the record) is slow,
          ;; so its marker reaches the queue well after B's result.
          slow-kaboom (assoc (kaboom-after-plan started) :plan/hooks
                             [{:name "slow-after"
                               :registration {:path "/proj/hooks.clj"}
                               :tag-source {:file "features/h.feature" :line 1}
                               :after (fn [_] (Thread/sleep 600) nil)}])
          t (try (binding [*err* (java.io.StringWriter.)]
                   (exec/execute-suite [(waiting-plan log started recorder-done?) slow-kaboom]
                                       {:max-parallel 2
                                        :internal-scenario-crash-on "KABOOM@after-steps"
                                        :on-scenario-complete
                                        (fn [r] (swap! completed conj (-> r :plan :plan/pickle :pickle/name)))}))
                 ::no-escape
                 (catch Throwable t t))]
      @releaser
      (is (instance? clojure.lang.ExceptionInfo t) "the escape propagated")
      (let [cleanup (:cleanup (abort/crash-state))
            b (some #(when (= "B at a boundary" (-> % :scenario :name)) %) cleanup)]
        (is (= :cleaned (:status b)) (pr-str b))
        (is (true? (:stopped? b)))
        (is (= 1 (:after-step b)))
        (is (not (some #(= :running (:status %)) cleanup)) "nothing is called still running"))
      (is (= [] @completed) "A6: the interrupted sibling never reached on-scenario-complete")
      (is (not (some #{:b-step-2} @log)) "B ran no further step"))))

;; -----------------------------------------------------------------------------
;; sl-53ag (Warden 0.5.8): crash! takes the run token
;; -----------------------------------------------------------------------------

(deftest a-stale-workers-crash-cannot-arm-the-next-run
  ;; Opus's recipe: begin-run!, keep the token, end-run!, begin-run!, take
  ;; the catch path with the old token.
  (let [old (abort/run-token)]
    (abort/end-run!)
    (abort/begin-run!)
    (is (nil? (binding [*err* (java.io.StringWriter.)]
                (abort/crash! old (ex-info "stale weave tail" {}) {:name "run-N scenario"})))
        "nothing recorded")
    (is (not (abort/crashed?)) "the next run is not crashed")
    (is (not (abort/stop? (abort/run-token))) "and nothing asks it to stop")
    (testing "the current run's own token still arms it"
      (is (some? (binding [*err* (java.io.StringWriter.)]
                   (abort/crash! (abort/run-token) (ex-info "real" {}) nil))))
      (is (abort/crashed?)))))

(deftest the-wrapper-hands-its-own-run-token-to-crash
  (let [seen (atom nil)
        real abort/crash!
        log (atom []) events (atom [])]
    (with-redefs [abort/crash! (fn
                                 ([t s] (real t s))
                                 ([token t s] (reset! seen token) (real token t s)))]
      (binding [*err* (java.io.StringWriter.)]
        (escape! (kaboom-plan log) log events "KABOOM@after-steps")))
    (is (some? @seen) "the worker's catch passed a token")
    (is (identical? (abort/run-token) @seen) "the run's own token")))

;; -----------------------------------------------------------------------------
;; sl-gvuy (Warden 0.5.8, triage F2): each crash of the run is kept
;; -----------------------------------------------------------------------------

(deftest a-second-crash-of-the-run-is-kept-not-dropped
  (let [token (abort/run-token)
        a {:id :a :scenario {:name "A" :source-file "f.feature" :line 2} :steps 1}
        b {:id :b :scenario {:name "B" :source-file "f.feature" :line 5} :steps 1}
        _ (abort/scenario-started! a token)
        _ (abort/scenario-started! b token)
        ta (ex-info "first" {}) tb (ex-info "second" {})
        err (java.io.StringWriter.)]
    (binding [*err* err]
      (is (some? (abort/crash! token ta (:scenario a))) "the first records")
      (is (nil? (abort/crash! token tb (:scenario b))) "a later crash returns nil, as before")
      (is (nil? (abort/crash! token ta (:scenario a))) "the same throwable again is not a second crash")
      (is (nil? (abort/crash! token tb (:scenario b))) "nor is the second one twice"))
    (let [{:keys [throwable scenario also in-flight]} (abort/crash-state)]
      (is (identical? ta throwable) "the first stays the primary")
      (is (= "A" (:name scenario)))
      (is (= 1 (count also)))
      (is (identical? tb (:throwable (first also))))
      (is (= "B" (-> also first :scenario :name)))
      (is (string? (-> also first :thread)))
      (is (empty? in-flight) "B crashed; it is no longer listed as merely in flight"))
    (is (re-find #"(?m)^Runner crash also recorded: clojure.lang.ExceptionInfo: second$" (str err)))
    (is (re-find #"(?m)^  in scenario: B \(f\.feature:5\)$" (str err)))
    (testing "the promise was delivered once, by the first"
      (is (= :done (do (abort/await-crash-record!) :done))))))

(deftest a-stale-workers-second-crash-is-dropped
  (let [token (abort/run-token)]
    (binding [*err* (java.io.StringWriter.)]
      (abort/crash! token (ex-info "first" {}) nil)
      (abort/crash! (Object.) (ex-info "from another run" {}) {:name "stale"}))
    (is (empty? (:also (abort/crash-state))) "a token that is not this run's writes nothing")))

;; -----------------------------------------------------------------------------
;; sl-jgnx (a): a queued scenario that never started is not-started
;; -----------------------------------------------------------------------------

(deftest queued-scenarios-taken-before-the-marker-are-not-started-not-cleaned-up
  ;; Warden B09: queued scenarios the coordinator took before the crashed
  ;; worker's marker were recorded as 'cleaned up … (stopped after step
  ;; of 1 …)' and left out of not-started: two that never started gave
  ;; 'not-started: 0'.
  (let [log (atom []) started (promise) release (promise)
        recorder-done? (atom false)
        _ (abort/register-crash-recorder!
           (fn [_crash]
             (deref release 10000 :timeout)
             (reset! recorder-done? true)))
        releaser (future (Thread/sleep 300) (deliver release true))
        slow-kaboom (assoc (kaboom-after-plan started) :plan/hooks
                           [{:name "slow-after"
                             :registration {:path "/proj/hooks.clj"}
                             :tag-source {:file "features/h.feature" :line 1}
                             :after (fn [_] (Thread/sleep 900) nil)}])
        queued (fn [n] (-> (et/make-plan [(et/make-bound-step (fn [] (swap! log conj n) nil) 0 [])])
                           (assoc-in [:plan/pickle :pickle/name] n)))
        t (try (binding [*err* (java.io.StringWriter.)]
                 (exec/execute-suite [(waiting-plan log started recorder-done?) slow-kaboom
                                      (queued "Queued one") (queued "Queued two")]
                                     {:max-parallel 2
                                      :internal-scenario-crash-on "KABOOM@after-steps"}))
               ::no-escape
               (catch Throwable t t))]
    @releaser
    (is (instance? clojure.lang.ExceptionInfo t))
    (is (not-any? #{"Queued one" "Queued two"} @log) "precondition: neither queued scenario ran a step")
    (let [{:keys [cleanup not-started]} (abort/crash-state)]
      (is (= 2 not-started) "both are counted as never started")
      (is (not-any? #(#{"Queued one" "Queued two"} (-> % :scenario :name)) cleanup)
          "neither is called cleaned up after a step")
      (is (some #(= "B at a boundary" (-> % :scenario :name)) cleanup) "the one that ran a step still is"))))
