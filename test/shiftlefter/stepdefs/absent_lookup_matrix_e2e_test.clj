(ns shiftlefter.stepdefs.absent-lookup-matrix-e2e-test
  "sl-k22l — the absent-element matrix, live on both backends, pinned.

   absent element × {Etaoin, Playwright} × {plain, scoped} × {visible, text,
   value, attribute, matching, count} + the await frames + `should not see`
   (the only negation there is; there is no 'wait until gone' frame) + the
   action rows (clicks, fills) + the count frames on an empty collection.

   PLAIN = a document-scope, un-indexed element of an intent that owns no
   collection: the resolver hands the adapter a bare `{:q}` and the
   ADAPTER answers for absence. SCOPED = anything else: an element of an
   intent that owns a collection (the §8.1 boundary forces a query), an
   element inside a collection instance, an un-indexed hop over an empty
   collection, an intent whose :root is not on the page. There the RESOLVER
   answers for absence (`:intent/element-not-found`, `:intent/empty-
   collection`, `:intent/root-not-found`).

   MEASURED BEFORE THE FIX (banked on the bead, 2026-11-13): plain polled on
   every frame (Etaoin typed frames with NO error class; Playwright typed
   reads ONE 30 s attempt, unclassified TimeoutError); scoped threw at once
   on every frame, and `should not see` threw on it too.

   PINNED NOW: every absent ref × every verify/await frame polls to the
   deadline and lands class :assertion on both backends — Playwright's typed
   reads in one attempt that auto-waits the step's remaining budget; `should
   not see` passes at once on every absence; a present element fails it at
   once; ambiguity stays a hard throw everywhere; actions never retry and
   keep their unclassified fail-fast (Playwright's auto-wait bounded to the
   step deadline). `SL_MATRIX_PRINT=1` prints the table. Gated like every
   live test."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.playground]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

;; -----------------------------------------------------------------------------
;; The glossary: one plain intent, one collection-owning intent, one rooted
;; -----------------------------------------------------------------------------

(def ^:private glossary
  {"els.edn"    (pr-str {:intent "Els"
                         :elements {:ghost   {:bindings {:web {:css "[data-testid='no-such-thing']"}}}
                                    :present {:bindings {:web {:testid "el.plain-div"}}}}})
   "scoped.edn" (pr-str {:intent "Scoped"
                         :elements {:ghost   {:bindings {:web {:css "[data-testid='no-such-thing']"}}}
                                    :present {:bindings {:web {:css "[data-testid='el.plain-div']"}}}}
                         :collections {:items {:intent "Item" :selector {:web {:css "[data-testid='el.list-ul'] li"}} :cardinality :many}
                                       :none  {:intent "Item" :selector {:web {:css ".no-such-collection"}} :cardinality :many}}})
   "item.edn"   (pr-str {:intent "Item"
                         :elements {:ghost {:bindings {:web {:css ".no-such-child"}}}}})
   "rooted.edn" (pr-str {:intent "Rooted"
                         :root {:web {:css "#no-such-root"}}
                         :elements {:ghost {:bindings {:web {:css "li"}}}}})})

(def ^:private absent-refs
  "ref → [plain-or-scoped, the absence the resolver/adapter reports]."
  [["Els.ghost"             :plain  "adapter: no such element"]
   ["Scoped.ghost"          :scoped ":intent/element-not-found (boundary query, document scope)"]
   ["Scoped.items[1].ghost" :scoped ":intent/element-not-found (inside a present instance)"]
   ["Scoped.none.ghost"     :scoped ":intent/empty-collection"]
   ["Scoped.none[1].ghost"  :scoped ":intent/index-out-of-range (an index over an EMPTY collection)"]
   ["Scoped.items[9].ghost" :scoped ":intent/index-out-of-range"]
   ["Rooted.ghost"          :scoped ":intent/root-not-found"]])

(def ^:private ambiguous-ref
  "Two instances, no index: a glossary bug, never a not-yet."
  "Scoped.items.ghost")

(def ^:private verify-frames
  "frame → step text template (R = the ref). The nine positive frames."
  [[:visible       ":alice should see R"]
   [:text          ":alice should see R with text 'x'"]
   [:value         ":alice should see R with value 'x'"]
   [:attribute     ":alice should see R with attribute 'id' equal to 'x'"]
   [:matching      ":alice should see R matching /x/"]
   [:count         ":alice should see 1 R elements"]
   [:await-element ":alice waits for R"]
   [:await-text    ":alice waits for R to show 'x'"]
   [:await-count   ":alice waits for 1 R"]])

(def ^:private not-see-frame [:not-see ":alice should not see R"])

(def ^:private action-frames
  [[:click ":alice clicks R"]
   [:fill  ":alice fills R with 'x'"]
   ;; sl-17ca (Warden 0.5.8): two more Playwright actions whose first
   ;; Locator call auto-waited 30 s inside the step.
   [:type  ":alice types 'x' into R"]
   [:frame ":alice switches to frame R"]])

;; -----------------------------------------------------------------------------
;; Driving a builtin step against a live browser (the identity-error pattern)
;; -----------------------------------------------------------------------------

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(def ^:private deadline-ms 1200)

(def ^:private slack-ms
  "How far past the deadline a poll may land: the last attempt starts just
   inside the edge and one driver round-trip (or, on Playwright, the floored
   per-op wait) completes it."
  500)

(defn- invoke!
  "Run builtin step `text` against `browser` under the short deadline.
   Returns {:ms elapsed :thrown e-or-nil}."
  [browser text]
  (let [ctx (cap/assoc-capability {} :web browser :ephemeral :alice)
        stepdef (find-stepdef text)
        _ (when-not stepdef (throw (ex-info (str "no builtin stepdef for " text) {:text text})))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)
        t0 (System/nanoTime)
        thrown (binding [step/*identity-outcomes* (atom [])
                         shiftlefter.stepdefs.browser/*retry-timeout-ms* deadline-ms
                         shiftlefter.stepdefs.browser/*wait-timeout-ms* deadline-ms]
                 (try (apply (:fn stepdef) args) nil
                      (catch Exception e e)))]
    {:ms (long (/ (- (System/nanoTime) t0) 1e6)) :thrown thrown}))

(defn- outcome
  "Flatten a step result into the row the matrix reads: did it poll, what
   type and class came out, how long it took."
  [{:keys [ms thrown]}]
  (if (nil? thrown)
    {:ms ms :result :passed}
    (let [d (ex-data thrown)
          poll? (= :step/poll-timeout (:type d))
          last-err (when poll? (:last-error d))
          inner-type (or (some-> (or (:errors (:data last-err)) (:errors d)) first :type)
                         (:type (:data last-err)))]
      {:ms ms
       :result (cond poll? :poll-timeout
                     (= :assertion (:error/class d)) :failed-at-once
                     :else :threw-at-once)
       :attempts (get-in d [:poll-counts :attempts])
       :type (or (if poll? (or inner-type (:type last-err)) (or inner-type (:type d)))
                 ;; the kernel sanitizes :last-error :data, so an index miss
                 ;; (its :errors vector) survives only in the message
                 (when (and poll? (str/includes? (str (:message last-err)) "out of range"))
                   :intent/index-out-of-range))
       :class (:error/class d)
       :boundary (when (:boundary d) (last (str/split (str (:class d)) #"\.")))
       :message (first (str/split-lines (str (ex-message thrown))))})))

(defn- row [browser ref [frame template]]
  (assoc (outcome (invoke! browser (str/replace template "R" ref))) :ref ref :frame frame))

(defn- fmt-row [{:keys [ref frame ms result attempts type class boundary]}]
  (format "%-22s %-14s %6d ms  %-15s %-4s %-32s %-12s %s"
          ref (name frame) ms (name result) (str (or attempts "-"))
          (str (or type "-")) (str (or class "-")) (str (or boundary ""))))

(def ^:private print? (= "1" (System/getenv "SL_MATRIX_PRINT")))

(defn- print-rows! [label rows]
  (when print?
    (println (str "\n== absent-lookup matrix — " label " (deadline " deadline-ms " ms) =="))
    (println (format "%-22s %-14s %9s  %-15s %-4s %-32s %-12s %s" "ref" "frame" "elapsed" "result" "att" "type" "class" "boundary"))
    (doseq [r rows] (println (fmt-row r)))))

;; -----------------------------------------------------------------------------
;; The pinned behavior
;; -----------------------------------------------------------------------------

(defn- polled-to-the-deadline-as-a-verdict [{:keys [ref frame ms result attempts class] :as r}]
  (let [cell (str ref " · " (name frame))]
    (is (= :poll-timeout result) (str cell ": " (pr-str r)))
    (is (= :assertion class) (str cell " class"))
    (is (>= attempts 1) cell)
    (is (<= deadline-ms ms (+ deadline-ms slack-ms)) (str cell " took " ms " ms"))))

(defn- check-matrix [browser label]
  (let [dir (fs/create-temp-dir {:prefix "absent-matrix-e2e-"})]
    (try
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (doseq [[f content] glossary] (spit (str (fs/file dir f)) content))
      (intent-state/reload-intents! (str dir))
      (let [absent-rows   (vec (for [[ref _ _] absent-refs fr verify-frames] (row browser ref fr)))
            not-see-rows  (vec (for [[ref _ _] absent-refs] (row browser ref not-see-frame)))
            present-rows  (vec (for [ref ["Els.present" "Scoped.present"]] (row browser ref not-see-frame)))
            ambiguous-rows (vec (for [fr (conj verify-frames not-see-frame)] (row browser ambiguous-ref fr)))
            count-rows    [(row browser "Scoped.none[*]" [:count-zero ":alice should see 0 R elements"])
                           (row browser "Scoped.none[*]" [:count-two ":alice should see 2 R elements"])
                           (row browser "Scoped.none[*]" [:await-count-zero ":alice waits for 0 R"])]
            action-rows   (vec (for [ref ["Els.ghost" "Scoped.ghost"] fr action-frames] (row browser ref fr)))]
        (print-rows! label (concat absent-rows not-see-rows present-rows ambiguous-rows count-rows action-rows))

        (testing "every absent ref × every verify/await frame polls to the deadline and is a verdict"
          (is (= (* (count absent-refs) (count verify-frames)) (count absent-rows)))
          (doseq [r absent-rows] (polled-to-the-deadline-as-a-verdict r)))

        (testing "should not see passes at once on every absence — plain and scoped alike"
          (doseq [{:keys [ref result ms]} not-see-rows]
            (is (= :passed result) (str ref " · not-see"))
            (is (< ms 1000) (str ref " · not-see never waits (" ms " ms)"))))

        (testing "a present element fails should not see at once, class :assertion, never a wait"
          (doseq [{:keys [ref result class ms]} present-rows]
            (is (= :failed-at-once result) ref)
            (is (= :assertion class) ref)
            (is (< ms 1000) (str ref " took " ms " ms"))))

        (testing "ambiguity stays a hard throw on every frame, should not see included"
          (doseq [{:keys [ref frame result type ms]} ambiguous-rows]
            (is (= :threw-at-once result) (str ref " · " (name frame)))
            (is (= :intent/ambiguous-collection type) (str ref " · " (name frame)))
            (is (< ms 1000) (str ref " · " (name frame) " took " ms " ms"))))

        (testing "count frames on an EMPTY collection (Tower pin 4): zero passes at once, a positive count polls to a verdict"
          (let [[zero two await-zero] count-rows]
            (is (= :passed (:result zero)) (pr-str zero))
            (is (< (:ms zero) 1000))
            (polled-to-the-deadline-as-a-verdict two)
            (is (= :passed (:result await-zero)) (pr-str await-zero))))

        (testing "actions never retry and are not assertions (Tower pin 3): one attempt, unclassified, inside the deadline"
          (doseq [{:keys [ref frame result class attempts ms] :as r} action-rows]
            (let [cell (str ref " · " (name frame))]
              (is (= :threw-at-once result) (str cell ": " (pr-str r)))
              (is (nil? class) (str cell " keeps today's unclassified fail-fast"))
              (is (nil? attempts) (str cell " never polled"))
              ;; Etaoin answers at once; Playwright's auto-wait is now bounded
              ;; to the step deadline instead of its 30 s default.
              (is (< ms (+ deadline-ms slack-ms)) (str cell " took " ms " ms"))))))
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest ^:e2e absent-lookup-matrix-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:playground] :path "/playground/elements"}
                    (fn [{:keys [browser]}] (check-matrix browser "etaoin")))))

(deftest ^:e2e absent-lookup-matrix-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:playground] :path "/playground/elements" :adapter :playwright}
                    (fn [{:keys [browser]}] (check-matrix browser "playwright")))))
