(ns shiftlefter.denials.settle-clock-test
  "sl-4dih (a): the derived-denials matrix keeps time on the monotonic
   clock, as sl-p4cl did for steps, and its elapsed time never runs
   backward. Warden pass 3 (B14) reproduced it on an injected clock: a
   forward wall-clock step named a visit on looks 200 ms apart; a 5 s
   backward step held the control poll for 504 extra cycles. Every clock
   here is scripted; nothing sleeps for real."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.executor :as executor]
            [shiftlefter.denials.settle :as settle]))

(defn- jumping-clock
  "A clock that advances by each sleep and steps by `jump-ms` (negative:
   backward) just after the `at-look`th call to `tick!`."
  [at-look jump-ms]
  (let [t (atom 0) looks (atom 0)]
    {:now (fn [] @t)
     :sleep (fn [ms] (swap! t + ms))
     :tick! (fn [] (when (= at-look (swap! looks inc)) (swap! t + jump-ms)))
     :looks looks}))

(deftest a-backward-step-of-the-clock-costs-the-control-poll-nothing
  (let [steady (jumping-clock -1 0)
        jumped (jumping-clock 3 -5000)
        poll (fn [{:keys [now sleep tick!]}]
               (first (settle/poll-group [{:state-fn (fn [] (tick!) nil) :window-ms 5000}]
                                         {:settle-ms 500 :interval-ms 100 :now now :sleep sleep})))
        a (poll steady)
        b (poll jumped)]
    (is (= :absent (:answer a) (:answer b)))
    (is (= 51 (:looks a)) "looks at 0, 100, … 5000")
    (is (<= (:looks b) (+ 2 (:looks a)))
        (str "a 5 s backward step is not 50 more looks: " (:looks b)))))

(deftest a-backward-step-of-the-clock-never-holds-a-visit-past-its-deadline
  (let [run (fn [{:keys [now sleep tick!]}]
              (settle/poll-visit (fn [] (tick!) {:answer nil :url "/x"})
                                 {:settle-ms 500 :deadline-ms 3000 :interval-ms 100 :now now :sleep sleep}))
        a (run (jumping-clock -1 0))
        b (run (jumping-clock 3 -5000))]
    (is (= :unclassified (:outcome a) (:outcome b)))
    (is (= 31 (:looks a)))
    (is (<= (:looks b) (+ 2 (:looks a))) (str (:looks b) " looks"))
    (is (<= 3000 (:elapsed-ms b)) "it ran to its deadline on the elapsed measure, never short")))

(deftest the-default-clock-is-the-monotonic-one
  (testing "the kernels read settle/monotonic-ms when no :now is given"
    (let [calls (atom 0)]
      (with-redefs [settle/monotonic-ms (fn [] (* 1000 (swap! calls inc)))]
        (settle/poll-visit (fn [] {:answer :let-in :url "/"})
                           {:settle-ms 500 :deadline-ms 3000 :interval-ms 100 :sleep (fn [_])})
        (is (pos? @calls) "poll-visit")
        (reset! calls 0)
        (settle/poll-group [{:state-fn (constantly true)}] {:settle-ms 500 :interval-ms 100 :sleep (fn [_])})
        (is (pos? @calls) "poll-group"))))
  (testing "the executor's default clock is the same fn"
    (is (= settle/monotonic-ms (:now executor/monotonic-clock)))))

(deftest no-denials-source-reads-the-wall-clock
  ;; A permanent pin (Tower 09:25): every time the matrix keeps is elapsed
  ;; time, so System/currentTimeMillis has no place under denials/.
  (doseq [f (fs/glob "src/shiftlefter/denials" "**.clj")]
    (is (not (str/includes? (slurp (str f)) "currentTimeMillis")) (str f))))
