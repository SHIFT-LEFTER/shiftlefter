(ns shiftlefter.denials.settle-test
  "sl-5ns1 — the settle rule (S12, option b with the corrected point 3),
   driven by a scripted clock: a visit is named when the same answer is seen
   at two looks at least one settle time apart with no different answer
   between; `nil` (neither bin) never settles and never resets; at the
   deadline the two unclassified shapes; the last look lands on the
   deadline edge; the control look through one settle time."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [shiftlefter.denials.settle :as settle]
            [shiftlefter.test-helpers.fake-clock :as fake-clock]))

(defn- scripted
  "A clock and a look-fn over a script: the Nth call to `look` returns the
   Nth answer (the last one repeats); time advances `interval-ms` per
   `sleep`, as the real loop would."
  [answers]
  (let [clock (atom 0)
        n (atom -1)]
    {:now (fn [] @clock)
     :sleep (fn [ms] (swap! clock + ms))
     :look (fn []
             (let [i (swap! n inc)
                   a (nth answers (min i (dec (count answers))))]
               {:answer a :url (str "/at-" i)}))}))

(defn- run [answers & {:keys [settle deadline interval] :or {settle 500 deadline 3000 interval 100}}]
  (let [{:keys [now sleep look]} (scripted answers)]
    (settle/poll-visit look {:settle-ms settle :deadline-ms deadline :interval-ms interval
                             :now now :sleep sleep})))

(deftest the-same-answer-twice-a-settle-time-apart-names-the-visit
  (let [r (run [:let-in])]
    (is (= :named (:outcome r)))
    (is (= :let-in (:answer r)))
    (is (= 0 (:first-seen-ms r)) "first seen at the first look")
    (is (= 500 (:settled-ms r)) "named at the first look ≥ settle-ms later")
    (is (= 6 (:looks r)) "looks at 0, 100, 200, 300, 400, 500")))

(deftest a-different-answer-between-resets-the-candidate
  (testing "Editor flashes, then the redirect lands: the redirect is named, from its own first look"
    (let [r (run [:let-in :let-in :let-in :denied/redirect])]
      (is (= :named (:outcome r)))
      (is (= :denied/redirect (:answer r)))
      (is (= 300 (:first-seen-ms r)))
      (is (= 800 (:settled-ms r))))))

(deftest a-refusal-whose-page-was-let-in-first-records-what-was-seen
  ;; sl-3z0k (the Chair, 11-20 19:32; Tower's wording, 19:41): positive
  ;; evidence only — when the landmark showed, when the refusal was first
  ;; seen; never a duration, never a verdict change
  (testing "let in at 0.0 s, then neither, then the refusal from 0.4 s: both times are recorded"
    (let [r (run [:let-in nil nil nil :denied/redirect])]
      (is (= :denied/redirect (:answer r)) "the visit is still named as the refusal")
      (is (= 400 (:first-seen-ms r)))
      (is (= {:landmark-seen-at 0 :refusal-first-seen-at 400} (:flash r)))))
  (testing "the FIRST let-in look is the landmark's sighting"
    (let [r (run [nil :let-in :let-in :denied/redirect])]
      (is (= {:landmark-seen-at 100 :refusal-first-seen-at 300} (:flash r)))))
  (testing "the refusal from the first look: no claim at all"
    (let [r (run [:denied/redirect])]
      (is (= :denied/redirect (:answer r)))
      (is (not (contains? r :flash)))))
  (testing "neither, then the refusal: no claim (nothing was seen let in)"
    (let [r (run [nil nil :denied/redirect])]
      (is (not (contains? r :flash)))))
  (testing "a visit named as let in never carries one, whatever came before"
    (let [r (run [:denied/redirect :denied/redirect :let-in])]
      (is (= :let-in (:answer r)))
      (is (not (contains? r :flash)))))
  (testing "an unclassified visit keeps its change points and no flash"
    (let [r (run [:let-in :denied/redirect :let-in :denied/redirect] :deadline 300 :settle 500)]
      (is (= :unclassified (:outcome r)))
      (is (not (contains? r :flash))))))

(deftest nothing-yet-never-settles-and-never-resets
  (testing "nil twice does not name a visit"
    (let [r (run [nil nil nil nil] :deadline 1000)]
      (is (= :unclassified (:outcome r)))))
  (testing "a nil between two identical answers does not restart the clock (call C2)"
    (let [r (run [:let-in nil nil nil nil :let-in])]
      (is (= :named (:outcome r)))
      (is (= 0 (:first-seen-ms r)))
      (is (= 500 (:settled-ms r))))))

(deftest neither-at-the-deadline-is-unclassified-in-the-first-shape
  (let [r (run [nil] :deadline 1000)]
    (is (= :unclassified (:outcome r)))
    (is (= :nothing-declared (get-in r [:unclassified :reason])))
    (is (string? (get-in r [:unclassified :url])))
    (is (= 1000 (:elapsed-ms r)) "the last look lands on the deadline edge")
    (is (= 11 (:looks r)) "0..1000 every 100 ms, the edge included")
    (is (= "matched nothing declared; the browser was at /at-10, no declared landmark visible"
           (settle/unclassified-text (:unclassified r) "Editor")))))

(deftest flapping-to-the-deadline-is-unclassified-in-the-second-shape
  (let [r (run [:let-in :let-in :denied/redirect :denied/redirect :let-in :let-in :denied/redirect :denied/redirect
                :let-in :let-in :denied/redirect]
               :deadline 1000 :settle 500)]
    (is (= :unclassified (:outcome r)))
    (is (= :never-settled (get-in r [:unclassified :reason])))
    (is (= [{:at 0 :answer :let-in} {:at 200 :answer :denied/redirect} {:at 400 :answer :let-in}
            {:at 600 :answer :denied/redirect} {:at 800 :answer :let-in} {:at 1000 :answer :denied/redirect}]
           (get-in r [:unclassified :seen]))
        "the change points, not every look")
    (is (= "never settled: Editor at 0.0 s, :denied/redirect at 0.2 s, Editor at 0.4 s, :denied/redirect at 0.6 s, Editor at 0.8 s, :denied/redirect at 1.0 s"
           (settle/unclassified-text (:unclassified r) "Editor")))))

(deftest an-answer-seen-once-late-never-settles
  (let [r (run [nil nil nil nil nil nil nil nil nil :let-in] :deadline 1000)]
    (is (= :unclassified (:outcome r)))
    (is (= [{:at 900 :answer :let-in}] (get-in r [:unclassified :seen])))))

(deftest the-deadline-edge-can-name-a-visit
  (testing "first seen at 600, deadline 1000, settle 400: the edge look names it"
    (let [r (run [nil nil nil nil nil nil :let-in] :deadline 1000 :settle 400)]
      (is (= :named (:outcome r)))
      (is (= 600 (:first-seen-ms r)))
      (is (= 1000 (:settled-ms r))))))

(deftest the-control-look-is-present-at-once-or-absent-after-one-settle-time
  (let [clock (atom 0)
        opts (fn [] {:settle-ms 500 :interval-ms 100 :now (fn [] @clock) :sleep #(swap! clock + %)})]
    (testing "seen on the third look → present, with the time to visibility"
      (reset! clock 0)
      (let [calls (atom 0)
            r (settle/poll-presence #(>= (swap! calls inc) 3) (opts))]
        (is (= :present (:answer r)))
        (is (= 200 (:visible-after-ms r)))
        (is (= 3 (:looks r)))))
    (testing "never seen → absent after the settle window, the edge look included"
      (reset! clock 0)
      (let [r (settle/poll-presence (constantly false) (opts))]
        (is (= :absent (:answer r)))
        (is (nil? (:visible-after-ms r)))
        (is (= 500 (:window-ms r)) "the window rides the record: corroboration compares against it")
        (is (= 6 (:looks r)))))
    (testing "a SHOWN check looks through a longer window (:window-ms, sl-ilq3): seen at 1.4 s is present, not absent at 0.5 s"
      (reset! clock 0)
      (let [calls (atom 0)
            r (settle/poll-presence #(>= (swap! calls inc) 15) (assoc (opts) :window-ms 3000))]
        (is (= :present (:answer r)))
        (is (= 1400 (:visible-after-ms r)))
        (is (= 3000 (:window-ms r))))
      (reset! clock 0)
      (let [r (settle/poll-presence (constantly false) (assoc (opts) :window-ms 3000))]
        (is (= :absent (:answer r)))
        (is (= 31 (:looks r)) "to the deadline edge")))))

(deftest the-disabled-control-window-rule
  ;; S16 (sl-tf6n), Tower's pin P3: an ENABLED look wins at once; otherwise the
  ;; LAST look's state at the window's end
  (let [clock (atom 0)
        opts (fn [] {:settle-ms 500 :interval-ms 100 :now (fn [] @clock) :sleep #(swap! clock + %)})
        scripted (fn [states]
                   (let [n (atom -1)]
                     (fn [] (let [i (swap! n inc)] (nth states (min i (dec (count states))))))))]
    (testing "disabled at every look → disabled at the window's end, first seen rendered at 0"
      (reset! clock 0)
      (let [r (settle/poll-presence (scripted [:disabled]) (opts))]
        (is (= :disabled (:answer r)))
        (is (= 0 (:visible-after-ms r)))
        (is (= 500 (:window-ms r)))
        (is (= 6 (:looks r)) "to the edge, like an absence")))
    (testing "(a) absent, then disabled until the end → disabled, first rendered at 0.2 s"
      (reset! clock 0)
      (let [r (settle/poll-presence (scripted [nil nil :disabled]) (opts))]
        (is (= :disabled (:answer r)))
        (is (= 200 (:visible-after-ms r)))))
    (testing "(b) disabled, then taken away → absent at the end"
      (reset! clock 0)
      (let [r (settle/poll-presence (scripted [:disabled :disabled nil]) (opts))]
        (is (= :absent (:answer r)))
        (is (nil? (:visible-after-ms r)))))
    (testing "(c) disabled, then enabled → present at once, the time it was first seen enabled"
      (reset! clock 0)
      (let [r (settle/poll-presence (scripted [:disabled :disabled :present]) (opts))]
        (is (= :present (:answer r)))
        (is (= 200 (:visible-after-ms r)))
        (is (= 3 (:looks r)))))
    (testing "absent, disabled, absent, disabled at the edge → disabled (the last look decides)"
      (reset! clock 0)
      (let [r (settle/poll-presence (scripted [nil :disabled nil nil nil :disabled]) (opts))]
        (is (= :disabled (:answer r)))
        (is (= 100 (:visible-after-ms r)) "first seen rendered at 0.1 s")))
    (testing "a boolean look still reads as present / nil"
      (reset! clock 0)
      (is (= :present (:answer (settle/poll-presence (constantly true) (opts))))))))

(def ^:private answer-gen (gen/elements [nil :let-in :denied/redirect :denied/cancelled]))

(deftest property-a-named-answer-was-seen-twice-a-settle-apart-with-nothing-different-between
  (let [prop (prop/for-all [answers (gen/not-empty (gen/vector answer-gen 1 40))]
               (let [r (run answers :deadline 4000 :settle 500 :interval 100)
                     looks (map (fn [i] (nth answers (min i (dec (count answers))))) (range 41))]
                 (if (= :named (:outcome r))
                   (let [{:keys [answer first-seen-ms settled-ms]} r
                         i0 (/ first-seen-ms 100) i1 (/ settled-ms 100)
                         between (map #(nth looks %) (range i0 (inc i1)))]
                     (and (>= (- settled-ms first-seen-ms) 500)
                          (= answer (nth looks i0))
                          (= answer (nth looks i1))
                          (every? #(or (nil? %) (= answer %)) between)))
                   ;; unclassified: no answer held for a settle time anywhere before the deadline
                   (= :unclassified (:outcome r)))))
        result (tc/quick-check 300 prop)]
    (is (:pass? result) (pr-str result))))

;; -----------------------------------------------------------------------------
;; sl-fdv7: the joint poll — a page's controls on one clock
;; -----------------------------------------------------------------------------

(deftest the-joint-poll-looks-at-every-control-in-each-cycle
  (let [c (fake-clock/clock)
        opts {:settle-ms 40 :interval-ms 10 :now (:now c) :sleep (:sleep c)}
        [a b shown] (settle/poll-group [{:state-fn (constantly nil) :window-ms 40}
                                        {:state-fn (constantly nil) :window-ms 40}
                                        {:state-fn (constantly true) :window-ms 600}]
                                       opts)]
    (testing "refused siblings: each looked through its own window from the start"
      (is (= [:absent 40] [(:answer a) (:looked-for-ms a)]))
      (is (= [:absent 40] [(:answer b) (:looked-for-ms b)]) "not 80: B never waited for A"))
    (testing "the shown control after them is seen at the first cycle, at 0"
      (is (= [:present 0 1] [(:answer shown) (:visible-after-ms shown) (:looks shown)])))))

(deftest a-slow-cycle-never-ends-a-look-before-its-window
  ;; Tower's condition 2: each read takes 30 ms of the scripted clock, three
  ;; times the 10 ms interval — every refused look still ends with a look
  ;; at or after its window, and the slow cycle is on the record.
  (let [c (fake-clock/clock)
        slow (fn [v] (fn [] ((:sleep c) 30) v))
        opts {:settle-ms 40 :interval-ms 10 :now (:now c) :sleep (:sleep c)}
        rs (settle/poll-group [{:state-fn (slow nil) :window-ms 40}
                               {:state-fn (slow nil) :window-ms 40}
                               {:state-fn (slow :disabled) :window-ms 40}]
                              opts)]
    (doseq [r rs]
      (is (>= (:looked-for-ms r) 40) (pr-str r)))
    (is (= [:absent :absent :disabled] (mapv :answer rs)))
    (is (= 90 (:cycle-ms (first rs))) "three 30 ms reads: the worst cycle, 90 ms, on every result")
    (testing "a failed look ends its own check only"
      (let [c (fake-clock/clock)
            rs (settle/poll-group [{:state-fn (constantly {:error :boom}) :window-ms 40}
                                   {:state-fn (constantly true) :window-ms 40}]
                                  {:settle-ms 40 :interval-ms 10 :now (:now c) :sleep (:sleep c)})]
        (is (= :boom (:error (first rs))))
        (is (= :present (:answer (second rs))))))))

(deftest the-landmark-and-a-refusal-together-is-an-answer-of-its-own
  ;; sl-i5a2 (Chair 11-22; Tower's GO C1-C3): the both-state settles like
  ;; any answer; the executor names a settled one unclassified
  (let [both {:landmark-and-refusal :denied/forbidden}]
    (testing "C1: seen twice a settle time apart, it settles"
      (let [r (run [both])]
        (is (= [:named both 0 500] ((juxt :outcome :answer :first-seen-ms :settled-ms) r)))))
    (testing "C1: one mid-paint both-look never condemns the visit; the refusal settles from its own first look"
      (let [r (run [both :denied/forbidden])]
        (is (= [:denied/forbidden 100] ((juxt :answer :first-seen-ms) r)))
        (testing "C2: and the both-look showed the landmark — the flash record, recording only"
          (is (= {:landmark-seen-at 0 :refusal-first-seen-at 100} (:flash r))))))
    (testing "C3: a never-settled list names it as the page with the refusal"
      (let [r (run [both :let-in] :settle 5000 :deadline 300)]
        (is (= :never-settled (get-in r [:unclassified :reason])))
        (is (= "never settled: Admin with :denied/forbidden at 0.0 s, Admin at 0.1 s"
               (settle/unclassified-text (:unclassified r) "Admin")))))
    (testing "the unclassified line"
      (is (= "landmark and refusal: the page's landmark and refusal :denied/forbidden were both showing (the browser was at http://fake/admin)"
             (settle/unclassified-text {:reason :landmark-and-refusal :url "http://fake/admin"
                                        :text "the page's landmark and refusal :denied/forbidden were both showing"}
                                       "Admin"))))))
