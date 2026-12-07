(ns shiftlefter.runner.crash-cleanup-test
  "sl-vkrq: what a runner crash owes the scenarios it was running (Chair
   rulings V1 + V2, 2026-11-17).

   V1 — evidence first: the crash record is written BEFORE any cleanup
   starts and lists every in-flight scenario with the step it was on.
   V2 — the user's own After hooks run, best effort, then our capability
   cleanup; outcomes are appended to the record, never thrown.

   The runs here are real `execute!` calls over a temp project with
   `:max-parallel 2`: a sibling scenario B is mid-step when the KABOOM
   scenario escapes (the sl-io05 instrument, `@after-steps` so the escape
   waits for B to signal it has started). Every run is deref'd under a
   timeout — a hung coordinator fails the test instead of hanging the
   suite.

   Tests reach into this ns from the temp project's steps and hooks.clj
   (the crash_seam_test pattern): `trace` is the log, `junit-path` lets
   the After hook see whether the record was already on disk when it ran
   (V1 observed, not inferred), `b-started` is the latch the KABOOM
   scenario waits on."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.stepengine.exec.abort :as abort]
            [shiftlefter.stepengine.exec.cleanup :as cleanup]))

;; -----------------------------------------------------------------------------
;; What the temp project's steps and hooks call
;; -----------------------------------------------------------------------------

(defonce trace (atom []))
(defonce junit-path (atom nil))
(defonce b-started (atom (promise)))
(defonce ignore-interrupt-ms (atom 0))

(defn ^:export record! [x] (swap! trace conj x))

(defn ^:export b-step-1!
  "B's first step: signal the KABOOM scenario, then take a while. When
   `ignore-interrupt-ms` is set the sleep swallows interrupts for that long
   (the A1 overrun: a worker that outlives the bound)."
  []
  (record! :b-step-1)
  (deliver @b-started true)
  (let [ms @ignore-interrupt-ms]
    (if (pos? ms)
      (let [deadline (+ (System/currentTimeMillis) ms)]
        (loop []
          (when (< (System/currentTimeMillis) deadline)
            (try (Thread/sleep 50) (catch InterruptedException _ nil))
            (recur))))
      (Thread/sleep 700)))
  nil)

(defn ^:export await-b-started! []
  (when (= :timeout (deref @b-started 10000 :timeout))
    (throw (ex-info "B never started" {})))
  nil)

(defn ^:export after-b!
  "B's After hook: records whether the crash record was already on disk."
  []
  (let [p @junit-path
        on-disk? (and p (fs/exists? p) (str/includes? (slurp p) "sl-crash"))]
    (record! [:after-b {:record-on-disk? (boolean on-disk?)}])))

(defn- reset-trace! []
  (reset! trace [])
  (reset! b-started (promise))
  (reset! ignore-interrupt-ms 0))

;; -----------------------------------------------------------------------------
;; The temp project
;; -----------------------------------------------------------------------------

(defn- with-temp-project [f]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-crash-cleanup-test-"}))]
    (try (f dir) (finally (fs/delete-tree dir)))))

(defn- spit-file [dir relative content]
  (let [target (fs/path dir relative)]
    (fs/create-dirs (fs/parent target))
    (spit (str target) content)
    (str target)))

(def ^:private hang-timeout-ms 60000)

(defn- run-captured [opts]
  (let [run (future
              (let [out (java.io.StringWriter.)
                    err (java.io.StringWriter.)
                    result (binding [*out* out *err* err]
                             (rc/execute! (merge {:no-color true} opts)))]
                {:result result :out (str out) :err (str err)}))
        outcome (deref run hang-timeout-ms ::hung)]
    (if (= ::hung outcome)
      (do (future-cancel run) {:hung? true})
      outcome)))

(def ^:private steps-src
  "(ns crash-cleanup-steps
     (:require [shiftlefter.runner.crash-cleanup-test :as t]
               [shiftlefter.stepengine.registry :refer [defstep]]))
   (defstep #\"the sibling has started\" [] (t/await-b-started!) nil)
   (defstep #\"B takes a while\" [] (t/b-step-1!) nil)
   (defstep #\"B records its second step\" [] (t/record! :b-step-2) nil)
   (defstep #\"a quiet step passes\" [] nil)")

(def ^:private hooks-src
  "(ns hooks (:require [shiftlefter.runner.crash-cleanup-test :as t]))
   (def hooks [{:name \"trace-b\" :after (fn [_] (t/after-b!) nil)}])")

(def ^:private feature-src
  ;; B first in plan order so the pool starts it first; KABOOM waits for it.
  (str "Feature: Crash cleanup\n"
       "  @hook=trace-b\n"
       "  Scenario: B is mid-step\n"
       "    Given B takes a while\n"
       "    And B records its second step\n"
       "  Scenario: KABOOM after the sibling started\n"
       "    Given the sibling has started\n"
       "  Scenario: C never starts\n"
       "    Given a quiet step passes\n"))

(defn- project! [dir]
  (spit-file dir "shiftlefter.edn" (pr-str {:runner {:step-paths []}}))
  (spit-file dir "hooks.clj" hooks-src)
  (spit-file dir "steps/crash_cleanup.clj" steps-src)
  (spit-file dir "features/crash_cleanup.feature" feature-src))

(defn- run-project
  [dir extra-opts]
  (let [jp (str (fs/path dir "junit.xml"))
        hp (str (fs/path dir "report.html"))]
    (reset! junit-path jp)
    (let [run (run-captured (merge {:paths [(str (fs/path dir "features"))]
                                    :config-path (str (fs/path dir "shiftlefter.edn"))
                                    :step-paths [(str (fs/path dir "steps"))]
                                    :max-parallel 2
                                    :internal-scenario-crash-on "KABOOM@after-steps"
                                    :junit-xml jp
                                    :html hp}
                                   extra-opts))]
      (cond-> run
        (fs/exists? jp) (assoc :xml (slurp jp))
        (fs/exists? hp) (assoc :html (slurp hp))))))

(defn- read-forms [out]
  (let [rdr (java.io.PushbackReader. (java.io.StringReader. out))]
    (loop [acc []]
      (let [form (edn/read {:eof ::eof} rdr)]
        (if (= ::eof form) acc (recur (conj acc form)))))))

(defn- find-after-b [log]
  (some #(when (and (vector? %) (= :after-b (first %))) (second %)) log))

;; -----------------------------------------------------------------------------
;; (a) + (b): record first, stop at the step boundary, Afters and cleanup
;; before execute! returns — cold and warm are the same return
;; -----------------------------------------------------------------------------

(deftest crash-records-first-then-stops-and-cleans-in-flight-scenarios
  (reset-trace!)
  (with-temp-project
    (fn [dir]
      (project! dir)
      (let [{:keys [hung? result err xml html]} (run-project dir {})
            log @trace
            error (:error result)]
        (is (not hung?) "the run returned")
        (when-not hung?
          (testing "exit 3 through the one seam, naming the crashed scenario"
            (is (= 3 (:exit-code result)))
            (is (= :crashed (:status result)))
            (is (= "KABOOM after the sibling started" (-> error :scenario :name))))
          (testing "V2: B's After ran before execute! returned; B ran no further step"
            (is (some? (find-after-b log)) "B's After hook ran")
            (is (not (some #{:b-step-2} log))
                "B stopped at its step boundary: the second step never ran"))
          (testing "V1: the record was on disk when B's After ran"
            (is (true? (:record-on-disk? (find-after-b log)))
                "the JUnit sl-crash marker existed before the After hook ran"))
          (testing "the record lists B in flight at step 1 of 2, then its cleanup"
            (is (= [{:name "B is mid-step" :steps 2 :index 1}]
                   (mapv #(-> {:name (-> % :scenario :name)
                               :steps (:steps %)
                               :index (-> % :step :index)})
                         (:in-flight error))))
            (let [b (some #(when (= "B is mid-step" (-> % :scenario :name)) %) (:cleanup error))]
              (is (= :cleaned (:status b)) (pr-str b))
              (is (= 1 (:after-step b)))
              (is (= ["trace-b"] (mapv :name (:hooks b))) "B's After record is on the outcome")
              (is (contains? b :capability-cleanup)))
            (is (= 1 (:not-started error)) "C never started (F2)")
            (is (string? (:stack error)) "F1: the stack rides the record"))
          (testing "stderr: the recorded list came BEFORE the crash line, outcomes under it"
            (is (< (str/index-of err "Runner crash recorded:")
                   (str/index-of err "Runner crash:"))
                "the record line precedes the epilogue's crash line")
            (is (re-find #"(?m)^  interrupted: B is mid-step \(.*crash_cleanup\.feature:3\) at step 1 of 2: B takes a while$" err))
            (is (re-find #"(?m)^  cleaned up: B is mid-step .* \(stopped after step 1 of 2; Afters and capabilities\)$" err))
            (is (str/includes? err "  1 scenario(s) never started")))
          (testing "the markers carry the list"
            (is (str/includes? (str xml) "interrupted: B is mid-step (features/crash_cleanup.feature:3) at step 1 of 2"))
            (is (str/includes? (str xml) "cleanup: B is mid-step (features/crash_cleanup.feature:3) — Afters and capabilities cleaned"))
            (is (str/includes? (str xml) "1 scenario(s) were interrupted at their step; 1 scenario(s) never started."))
            (is (str/includes? (str html) ":in-flight [{:scenario {:name \"B is mid-step\""))
            (is (not (str/includes? (str xml) "<testcase name=\"B is mid-step\""))
                "A6: no verdict row for an interrupted scenario"))
          (testing "the registry is clean afterwards"
            (is (not (abort/run-registered?)))
            (is (not (abort/crashed?)))))))))

(deftest crash-edn-form-carries-the-record
  (reset-trace!)
  (with-temp-project
    (fn [dir]
      (project! dir)
      (let [{:keys [hung? result out]} (run-project dir {:edn true})]
        (is (not hung?))
        (when-not hung?
          (let [form (last (read-forms out))]
            (is (= 3 (:exit-code result)))
            (is (= :crashed (:run/status form)))
            (is (= "B is mid-step" (-> form :error :in-flight first :scenario :name)))
            (is (= :cleaned (-> form :error :cleanup first :status)))
            (is (= 1 (-> form :error :not-started)))))))))

;; -----------------------------------------------------------------------------
;; The bound (groom item 4) and the late worker (A1)
;; -----------------------------------------------------------------------------

(deftest overrunning-scenario-is-named-and-never-outlives-its-run
  (reset-trace!)
  (reset! ignore-interrupt-ms 1500)
  (with-temp-project
    (fn [dir]
      (project! dir)
      (let [{:keys [hung? result]}
            (with-redefs [cleanup/crash-cleanup-bound-ms 200]
              (run-project dir {}))
            error (:error result)]
        (is (not hung?))
        (when-not hung?
          (testing "exit 3 came back past the bound with B named as still running"
            (is (= 3 (:exit-code result)))
            (let [b (some #(when (= "B is mid-step" (-> % :scenario :name)) %) (:cleanup error))]
              (is (= :running (:status b)) (pr-str b))
              (is (= 1 (-> b :at-step :index)))))
          (testing "A1: the late worker never starts another step and never touches the next run"
            ;; The next warm run registers; B's worker is still in its step.
            (abort/begin-run!)
            (try
              (Thread/sleep 2200)
              (is (not (some #{:b-step-2} @trace))
                  "B's second step never ran after execute! returned")
              (is (= [] (abort/in-flight))
                  "the stale worker wrote nothing into the next run's registry")
              (finally (abort/end-run!)))))))))

;; -----------------------------------------------------------------------------
;; sl-lsg6 (Warden 0.5.8): the crash form's :cleanup is EDN-native
;; -----------------------------------------------------------------------------

(def ^:private throwing-hooks-src
  ;; B's After throws with ex-data no EDN reader can read back as printed:
  ;; a bare Object (#object[...]) beside a plain value.
  "(ns hooks)
   (def hooks [{:name \"trace-b\" :after (fn [_] (throw (ex-info \"after boom\" {:handle (Object.) :n 1})))}])")

(deftest crash-edn-form-reads-back-when-an-after-hook-threw-a-non-edn-value
  (reset-trace!)
  (with-temp-project
    (fn [dir]
      (project! dir)
      (spit-file dir "hooks.clj" throwing-hooks-src)
      (let [{:keys [hung? result out]} (run-project dir {:edn true})]
        (is (not hung?))
        (when-not hung?
          (let [forms (try (read-forms out) (catch Exception e e))]
            (is (vector? forms) (str "the --edn output reads back: " (when (instance? Exception forms) (ex-message forms))))
            (when (vector? forms)
              (let [form (last forms)
                    b (some #(when (= "B is mid-step" (-> % :scenario :name)) %) (-> form :error :cleanup))]
                (is (= 3 (:exit-code result)))
                (is (= :failed (:status b)) "the failing After is reported")
                (is (str/includes? (pr-str b) "#object[java.lang.Object")
                    "the non-EDN leaf survives as text")))))))))

;; -----------------------------------------------------------------------------
;; sl-gvuy (Warden 0.5.8, triage F2): two workers crash at once
;; -----------------------------------------------------------------------------

(defonce both-at-the-barrier (atom (java.util.concurrent.CyclicBarrier. 2)))

(defn ^:export meet-the-other! []
  (.await ^java.util.concurrent.CyclicBarrier @both-at-the-barrier 10 java.util.concurrent.TimeUnit/SECONDS)
  nil)

(def ^:private two-crash-steps-src
  "(ns two-crash-steps
     (:require [shiftlefter.runner.crash-cleanup-test :as t]
               [shiftlefter.stepengine.registry :refer [defstep]]))
   (defstep #\"the other worker is here too\" [] (t/meet-the-other!) nil)")

(def ^:private two-crash-feature-src
  ;; Both scenarios' names carry KABOOM, so the instrument escapes BOTH
  ;; after their steps; the barrier makes them reach it together.
  (str "Feature: Two crashes\n"
       "  Scenario: KABOOM one\n"
       "    Given the other worker is here too\n"
       "  Scenario: KABOOM two\n"
       "    Given the other worker is here too\n"))

(deftest two-workers-crashing-at-once-both-crashes-are-kept
  (reset! both-at-the-barrier (java.util.concurrent.CyclicBarrier. 2))
  (with-temp-project
    (fn [dir]
      (spit-file dir "shiftlefter.edn" (pr-str {:runner {:step-paths []}}))
      (spit-file dir "steps/two_crash.clj" two-crash-steps-src)
      (spit-file dir "features/two_crash.feature" two-crash-feature-src)
      (let [{:keys [hung? result out err]} (run-project dir {:edn true})]
        (is (not hung?))
        (when-not hung?
          (let [form (last (read-forms out))
                error (:error form)
                names (fn [xs] (set (map #(-> % :scenario :name) xs)))]
            (is (= 3 (:exit-code result)))
            (testing "neither scenario is counted never started"
              (is (zero? (or (:not-started error) 0)) (pr-str (select-keys error [:not-started :in-flight]))))
            (testing "both crashed scenarios' cleanups are on the record, as crashed"
              (is (= #{"KABOOM one" "KABOOM two"} (names (filter :crashed? (:cleanup error))))
                  (pr-str (:cleanup error))))
            (testing "the second crash's exception is kept, not lost"
              (let [crashes (into [(:scenario error)] (map :scenario (:also-crashed error)))]
                (is (= #{"KABOOM one" "KABOOM two"} (set (map :name crashes))) (pr-str (:also-crashed error))))
              (is (= 1 (count (:also-crashed error))))
              (is (re-find #"sl-internal-crash" (str (-> error :also-crashed first :message)))))
            (testing "a crashed scenario is not listed as merely interrupted"
              (is (empty? (names (:in-flight error))) (pr-str (:in-flight error))))
            (testing "stderr names the second crash when it is recorded"
              (is (re-find #"(?m)^Runner crash also recorded: clojure.lang.ExceptionInfo: sl-internal-crash" err) err))))))))

(deftest two-crashes-the-human-run-says-both-and-exits-3
  ;; Tower's condition on sl-gvuy: two crashes stay exit 3. Without --edn
  ;; the epilogue under "Runner crash:" lists the second crash.
  (reset! both-at-the-barrier (java.util.concurrent.CyclicBarrier. 2))
  (with-temp-project
    (fn [dir]
      (spit-file dir "shiftlefter.edn" (pr-str {:runner {:step-paths []}}))
      (spit-file dir "steps/two_crash.clj" two-crash-steps-src)
      (spit-file dir "features/two_crash.feature" two-crash-feature-src)
      (let [{:keys [hung? result err xml]} (run-project dir {})]
        (is (not hung?))
        (when-not hung?
          (is (= 3 (:exit-code result)))
          (is (re-find #"(?m)^  also crashed: KABOOM (one|two) \(.*two_crash\.feature:\d+\) — clojure.lang.ExceptionInfo: sl-internal-crash" err) err)
          (is (not (re-find #"never started" err)) "nothing is counted never started")
          (is (re-find #"also crashed: KABOOM (one|two)" (str xml)) "the JUnit crash body names it too"))))))

(deftest the-other-crashes-are-named-by-identity-whichever-crash-is-the-headline
  ;; sl-gvuy, the order the two-worker run cannot pin: the registry keeps
  ;; the crash that RECORDED first, the scheduler rethrows the one it TOOK
  ;; first. Here they differ on purpose.
  (let [ta (ex-info "A" {}) tb (ex-info "B" {}) tc (ex-info "C" {})
        crash {:throwable ta :scenario {:name "A"}
               :also [{:throwable tb :scenario {:name "B"}}
                      {:throwable tc :scenario {:name "C"}}]}
        others #'rc/other-crashes
        headline #'rc/headline-scenario
        names (fn [xs] (mapv #(-> % :scenario :name) xs))]
    (testing "the rethrown crash is the registry's first"
      (is (= ["B" "C"] (names (others ta crash))))
      (is (= "A" (:name (headline ta crash)))))
    (testing "the rethrown crash is a LATER one: the registry's first is among the others, the headline's is not"
      (is (= ["A" "C"] (names (others tb crash))))
      (is (= "B" (:name (headline tb crash)))))
    (testing "a throwable the registry never kept (a coordinator throw): every kept crash is an other"
      (is (= ["A" "B" "C"] (names (others (ex-info "coordinator" {}) crash))))
      (is (nil? (headline (ex-info "coordinator" {}) crash))))))
