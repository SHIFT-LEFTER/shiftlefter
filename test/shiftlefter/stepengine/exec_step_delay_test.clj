(ns shiftlefter.stepengine.exec-step-delay-test
  "Demo pacing at the engine (sl-pc58, option A): with :step-delay-ms in the
   exec opts, every leaf step whose body ran ends with a pause — after its
   clock stopped and after capture, never before it.

   (a) where it lands: once per leaf step that ran (passed, failed,
       pending), after the body; none on a skipped step, a macro wrapper
       (its children each pause) or a provisioning failure; none unpaced.
   (b) honesty by placement: a step's :duration-ms leaves the pause out
       while the scenario's wall clock holds it.
   (c) stops: an abort ends a pause early and the scenario is held at the
       next boundary; an interrupt in a passed step's pause holds the
       scenario :interrupted with that step kept :passed and the flag set
       again; in a failed step's pause the scenario keeps its verdict."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.stepengine.exec :as exec]
            [shiftlefter.stepengine.exec-test :as et]
            [shiftlefter.stepengine.exec.abort :as abort]
            [shiftlefter.stepengine.exec.step-loop :as step-loop]
            [shiftlefter.test-helpers.adapter-registry :as mock]))

(use-fixtures :each (fn [f] (abort/begin-run!) (try (f) (finally (abort/end-run!)))))

(defn- plan-of [fns]
  (et/make-plan (mapv #(et/make-bound-step % 0 []) fns)))

(defmacro ^:private recording-pauses
  "Run `body` with step-loop's pause! replaced by a recorder into `log`."
  [log & body]
  `(with-redefs [step-loop/pause! (fn [ms# _token#] (swap! ~log conj [:pause ms#]) nil)]
     ~@body))

;; -----------------------------------------------------------------------------
;; (a) where it lands
;; -----------------------------------------------------------------------------

(deftest a-pause-ends-each-step-that-ran
  (let [log (atom [])
        step (fn [k] (fn [] (swap! log conj k) nil))]
    (testing "passed steps: each body, then its pause"
      (recording-pauses log
        (exec/execute-scenario (plan-of [(step :s1) (step :s2) (step :s3)]) {}
                               {:step-delay-ms 300}))
      (is (= [:s1 [:pause 300] :s2 [:pause 300] :s3 [:pause 300]] @log)))
    (testing "a failed step pauses too, so the failure is seen; the skipped rest do not"
      (reset! log [])
      (let [r (recording-pauses log
                (exec/execute-scenario
                 (plan-of [(step :s1)
                           (fn [] (swap! log conj :s2) (throw (ex-info "designed failure" {})))
                           (step :s3)])
                 {} {:step-delay-ms 300}))]
        (is (= [:s1 [:pause 300] :s2 [:pause 300]] @log))
        (is (= [:passed :failed :skipped] (mapv :status (:steps r))))))
    (testing "a pending step pauses too"
      (reset! log [])
      (recording-pauses log
        (exec/execute-scenario (plan-of [(fn [] (swap! log conj :s1) :pending) (step :s2)])
                               {} {:step-delay-ms 300}))
      (is (= [:s1 [:pause 300]] @log)))
    (testing "unpaced (absent, nil): no pause at all"
      (reset! log [])
      (recording-pauses log
        (exec/execute-scenario (plan-of [(step :s1) (step :s2)]) {} {})
        (exec/execute-scenario (plan-of [(step :s3)]) {} {:step-delay-ms nil}))
      (is (= [:s1 :s2 :s3] @log)))))

(deftest a-macro-paces-out-by-its-children
  (let [log (atom [])
        plan (et/make-plan [(et/make-bound-wrapper "login" 2)
                            (et/make-bound-expanded "login" 0 "step 1" (fn [] (swap! log conj :c1) nil) 0)
                            (et/make-bound-expanded "login" 1 "step 2" (fn [] (swap! log conj :c2) nil) 0)])
        r (recording-pauses log (exec/execute-scenario plan {} {:step-delay-ms 300}))]
    (is (= :passed (:status r)))
    (is (= [:c1 [:pause 300] :c2 [:pause 300]] @log)
        "the wrapper did nothing and does not pause; each child does")))

(deftest a-provisioning-failure-does-not-pause
  (let [log (atom [])
        plan (et/make-plan [(et/make-bound-step-with-svo
                             (fn [] (swap! log conj :body) nil) 0 []
                             {:subject :alice :verb :click :interface :web})])
        r (recording-pauses log
            (exec/execute-scenario plan {}
                                   {:step-delay-ms 300
                                    :interfaces (mock/interfaces {:web {:adapter :failing-adapter}})
                                    :adapter-registry (mock/registry {:failing-adapter
                                                                      {:fail? true
                                                                       :error {:type :adapter/create-failed
                                                                               :message "no driver"}}})}))]
    (is (= :error (:status r)))
    (is (= [] @log) "no body ran, so no pause")))

;; -----------------------------------------------------------------------------
;; (b) honesty by placement
;; -----------------------------------------------------------------------------

(deftest the-pause-is-never-in-a-step-duration
  (let [t0 (System/nanoTime)
        r (exec/execute-suite [(plan-of [(fn [] nil) (fn [] nil)])] {:step-delay-ms 300})
        wall-ms (/ (- (System/nanoTime) t0) 1e6)
        steps (-> r :scenarios first :steps)]
    (is (= [:passed :passed] (mapv :status steps)))
    (is (every? #(< (:duration-ms %) 150) steps)
        (str "step durations leave the pause out: " (mapv :duration-ms steps)))
    (is (>= wall-ms 600) "the real pause happened: two steps x 300 ms")
    (is (>= (-> r :scenarios first :duration-ms) 600)
        "the scenario's wall clock holds the pauses (the record is stamped instead)")))

;; -----------------------------------------------------------------------------
;; (c) stops
;; -----------------------------------------------------------------------------

(deftest an-abort-ends-a-pause-early
  (let [log (atom [])
        t0 (System/nanoTime)
        r (exec/execute-suite [(plan-of [(fn [] (swap! log conj :s1) (abort/request!) nil)
                                         (fn [] (swap! log conj :s2) nil)])]
                              {:step-delay-ms 10000})
        wall-ms (/ (- (System/nanoTime) t0) 1e6)
        scenario (-> r :scenarios first)]
    (is (< wall-ms 2000) (str "a 10 s pause ended at the abort, took " wall-ms " ms"))
    (is (= [:s1] @log))
    (is (= {:reason :aborted :after-step 1} (:held scenario)))
    (is (= [:passed :skipped] (mapv :status (:steps scenario))))))

(deftest an-interrupt-in-a-passed-steps-pause-holds-the-scenario
  ;; The step's body sets its own thread's flag and returns: the body
  ;; finished (:passed), and the pause's sleep is what the interrupt lands
  ;; in — the real path, no redef.
  (let [log (atom [])
        plan (-> (plan-of [(fn [] (swap! log conj :s1) (.interrupt (Thread/currentThread)) nil)
                           (fn [] (swap! log conj :s2) nil)])
                 (assoc :plan/hooks
                        [{:name "trace"
                          :registration {:path "/proj/hooks.clj"}
                          :tag-source {:file "features/h.feature" :line 1}
                          :after (fn [_] (swap! log conj :after) nil)}]))
        r (try (exec/execute-suite [plan] {:step-delay-ms 10000})
               (finally (swap! log conj [:flag (Thread/interrupted)])))
        scenario (-> r :scenarios first)]
    (is (= [:s1 :after [:flag true]] @log)
        "the next step never ran; the After did; the flag was set again on the way out")
    (is (= :skipped (:status scenario)) "held, no verdict")
    (is (= {:reason :interrupted :after-step 1} (:held scenario)))
    (is (= [:passed :skipped] (mapv :status (:steps scenario)))
        "the step finished before its pause: it keeps :passed")))

(deftest an-interrupt-in-a-failed-steps-pause-keeps-the-verdict
  (let [plan (plan-of [(fn [] (.interrupt (Thread/currentThread))
                         (throw (ex-info "designed failure" {})))
                       (fn [] nil)])
        r (try (exec/execute-suite [plan] {:step-delay-ms 10000})
               (finally (is (Thread/interrupted) "the flag was set again")))
        scenario (-> r :scenarios first)]
    (is (= :failed (:status scenario)))
    (is (nil? (:held scenario)))
    (is (= [:failed :skipped] (mapv :status (:steps scenario))))))
