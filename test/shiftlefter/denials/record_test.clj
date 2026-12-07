(ns shiftlefter.denials.record-test
  "sl-beaw — THE RECORD (S23) and its reference: the spec accepts every
   shape the runner emits and rejects an undocumented value; the
   `denials-record` topic's value tables are held to the code's sets, both
   ways, so the page cannot drift from the output."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.spec.alpha :as s]
            [clojure.spec.gen.alpha :as gen]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.expectations :as x]
            [shiftlefter.denials.planner :as planner]
            [shiftlefter.denials.record :as record]
            [shiftlefter.svo.glossary :as glossary]
            [shiftlefter.test-helpers.fake-app :as app]))

;; -----------------------------------------------------------------------------
;; The topic's tables vs the code's sets
;; -----------------------------------------------------------------------------

(def ^:private topic
  (delay (slurp (io/resource "shiftlefter/agent_docs/denials-record.md"))))

(defn- table-after
  "The table rows (first column cells) that follow `marker`'s line, until a
   line that is not a table row; the header and separator rows dropped."
  [lines marker]
  (->> lines
       (drop-while #(not= (str/trim %) marker))
       rest
       (take-while #(str/starts-with? (str/trim %) "|"))
       (drop 2)
       (map #(second (str/split % #"\|")))))

(defn- documented-sets
  "`{set-name #{keywords}}` from every `<!-- values: NAME -->` table."
  [text]
  (let [lines (str/split-lines text)]
    (into {}
          (for [l lines
                :let [[_ nm] (re-matches #"\s*<!-- values: ([a-z-]+) -->\s*" l)]
                :when nm]
            [(keyword nm)
             (set (for [cell (table-after lines (str "<!-- values: " nm " -->"))
                        kw (re-seq #"`(:[a-z][a-z0-9-]*)`" cell)]
                    (keyword (subs (second kw) 1))))]))))

(deftest the-topic-documents-every-value-the-code-can-emit-and-nothing-else
  (let [documented (documented-sets @topic)]
    (testing "every set in the code has a table"
      (is (= (set (keys record/value-sets)) (set (keys documented)))
          (str "sets without a table: " (pr-str (remove documented (keys record/value-sets)))
               "; tables without a set: " (pr-str (remove record/value-sets (keys documented))))))
    (doseq [[nm values] record/value-sets]
      (testing (str "the " (name nm) " table")
        (is (= values (get documented nm))
            (str "undocumented: " (pr-str (remove (get documented nm #{}) values))
                 "; documented but never emitted: " (pr-str (remove values (get documented nm #{})))))))))

;; -----------------------------------------------------------------------------
;; The spec
;; -----------------------------------------------------------------------------

(def ^:private root app/root)
(def ^:private plan
  (delay (planner/plan {:glossary (:ok (glossary/load-all-glossaries-strict
                                        {:subjects (str root "glossary/subjects.edn")
                                         :intents (str root "glossary/intents")}))
                        :intents @app/intents
                        :interfaces {:web {:type :web :adapter :fakeweb :config {:base-url "http://fake"}}}
                        :costumes {:member {:interface :web}}
                        :expectations (:ok (x/read-file (str root "expectations.edn")))
                        :circumstance nil})))

(def ^:private timing {:web {:deadline-ms 600 :interval-ms 10 :settle-ms 40 :quiet-ms 5000 :sources {}}})

(deftest the-planned-record
  (let [m (record/section {:plan @plan :group "g" :timing timing})]
    (is (record/valid? m) (record/explain m))
    (is (= :planned (:status m)))
    (is (= "g" (:group m)))
    (is (= 18 (count (:checks m))) "every cell, the revisit included")
    (is (= [:allowed :denial :refusal :shown] (vec (sort (distinct (map :check (:checks m)))))))
    (is (every? #(or (and (:page %) (:door %) (nil? (:control %)))
                     (and (:control %) (contains? % :on-page) (nil? (:page %))))
                (:checks m))
        "a page check has a page and a door; a control check a control and its page")
    ;; sl-pr19: member logs in by costume — a gap known before the run,
    ;; marked as the run will mark it
    (is (= [:planned :unprovisionable :planned :unprovisionable] (mapv :status (:sessions m))))
    (is (= {:kind :costume} (:unprovisionable (second (:sessions m)))))
    (is (= [:member :bot] (mapv :subject (:gaps m))))
    (is (= 3 (count (:pages m))))
    (is (= 1 (count (:controls m))))
    (is (nil? (:result m)))
    (is (= 0 (record/exit-code m)))
    (is (= {:checks 17 :sessions 3} (record/counts @plan)))))

(deftest the-skipped-not-run-and-aborted-records
  (let [skipped (record/skipped "g")
        not-run (record/not-run "g" :group-skipped)
        aborted (record/aborted {:plan @plan :group "g" :timing timing} (IllegalStateException. "boom"))]
    (is (record/valid? skipped) (record/explain skipped))
    (is (= "matrix skipped by filter (--skip-denials)" (:text skipped)))
    (is (record/valid? not-run) (record/explain not-run))
    (is (= "setup group \"g\" was skipped before it started — nothing demonstrated, nothing counted" (:text not-run)))
    (is (record/valid? aborted) (record/explain aborted))
    (is (= :exception (:reason aborted)))
    (is (str/starts-with? (:text aborted) "the matrix threw before any result was recorded: java.lang.IllegalStateException: boom — in "))
    (is (= "java.lang.IllegalStateException" (:class aborted)))
    (is (vector? (:frames aborted)))
    (is (some record/shiftlefter-frame? (:frames aborted)) "this test's own frame is shiftlefter.*")
    (is (some? (:bounds aborted)) "the plan half is kept")
    (is (= 4 (record/exit-code aborted)))
    (testing "every status reads an exit code"
      (is (= [0 0 0] (mapv record/exit-code [skipped not-run (record/section {:plan @plan :timing timing})]))))))

(deftest frames-keep-the-top-of-the-stack-and-our-own-frame
  (let [t (ex-info "boom" {})
        fs (record/frames t)]
    (is (<= 1 (count fs) (inc record/frame-limit)))
    (is (every? #(= #{:class :method :line} (set (keys %))) fs))
    (is (some record/shiftlefter-frame? fs) "thrown from this test namespace"))
  (testing "when the top frames are all foreign, the first ShiftLefter frame follows them"
    (let [foreign (vec (for [i (range 12)] {:class (str "java.lang.X" i) :method "m" :line i}))
          ours {:class "shiftlefter.denials.executor$run_session" :method "invoke" :line 123}
          t (doto (RuntimeException. "deep")
              (.setStackTrace (into-array StackTraceElement
                                          (for [{:keys [class method line]} (conj foreign ours)]
                                            (StackTraceElement. class method "f.clj" line)))))
          fs (record/frames t)]
      (is (= (inc record/frame-limit) (count fs)))
      (is (= ours (last fs)))
      (is (= ours (record/first-shiftlefter-frame fs)))
      (is (= "shiftlefter.denials.executor$run_session.invoke (line 123)" (record/frame-text ours)))))
  (testing "a stack with no ShiftLefter frame at all stays the top eight"
    (let [t (doto (RuntimeException. "foreign")
              (.setStackTrace (into-array StackTraceElement
                                          (for [i (range 12)] (StackTraceElement. (str "java.lang.X" i) "m" "f.java" i)))))]
      (is (= record/frame-limit (count (record/frames t)))))))

(deftest the-spec-rejects-an-undocumented-value
  (let [m (record/section {:plan @plan :group "g" :timing timing})]
    (is (not (record/valid? (assoc m :status :done))))
    (is (not (record/valid? (assoc-in m [:checks 0 :check] :presence))) "the executor's internal kind is not the record's")
    (is (not (record/valid? (assoc-in m [:checks 0 :verdict] :match))) "a verdict needs what was seen")
    (is (not (record/valid? (assoc-in m [:sessions 0 :status] :provisioned))) "a provisioned session needs its login")
    (is (not (record/valid? (-> m (assoc :status :ran) (assoc :result {:exit-code 0}))))
        "a :ran record needs every check judged")
    (is (not (record/valid? (assoc (record/not-run "g" :group-skipped) :reason :filter))) "a not-run record's reason is not the filter's")
    (is (not (record/valid? (assoc (record/skipped "g") :bounds {}))) "a skipped record carries no plan half")))

;; -----------------------------------------------------------------------------
;; The four status-shaped specs can always generate (sl-so82)
;; -----------------------------------------------------------------------------

(def ^:private status-shaped
  "Spec → [the key that names its status, that key's values, its optional keys]."
  {::record/session [:status record/session-statuses
                     [:login :unprovisioned :unprovisionable :aborted]]
   ::record/seen [:outcome record/outcomes
                  [:answer :grade :first-seen-ms :settled-ms :elapsed-ms :visible-after-ms :window-ms
                   :page-settled-ms :looked-for-ms :looks :first-url :last-url :on-page :unclassified
                   :reason :refusal :text :error]]
   ::record/check [:check record/check-kinds
                   [:page :door :control :on-page :proves :revisit :nobody-let-in :seen :verdict
                    :vacuous :caveat :corroborated :not-corroborated]]
   ::record/section [:status record/statuses
                     [:group :reason :text :bounds :timing :sessions :pages :controls :checks
                      :summary :result :warnings :errors :error :class :frames]]})

(deftest the-status-shaped-specs-always-generate-and-cover-their-space
  ;; Each is a key shape followed by a predicate on its status; the default
  ;; generator met the predicate by luck (49 of 2000 for a section) and the
  ;; spec-health test went red about one run in three. `gen/generate` at
  ;; the size the spec-health test uses, 500 times each: none may throw.
  (doseq [[spec [status-key status-values optional]] status-shaped]
    (testing (str spec)
      (let [values (vec (repeatedly 500 #(gen/generate (s/gen spec))))]
        (is (every? #(s/valid? spec %) values))
        (is (= status-values (set (map status-key values)))
            "every status appears: the repair does not fold the space into one corner")
        (doseq [k optional]
          (is (some #(contains? % k) values) (str k " is present somewhere"))
          (is (some #(not (contains? % k)) values) (str k " is absent somewhere")))))))

(deftest a-generated-section-carries-sessions-and-checks-in-every-status-that-has-them
  ;; The repair keeps the vectors, it does not empty them to get past the
  ;; predicate: a planned, a ran and an aborted section each show up with
  ;; at least one check, and a planned and a ran one with a session.
  (let [values (vec (repeatedly 500 #(gen/generate (s/gen ::record/section))))
        with (fn [status k] (some #(and (= status (:status %)) (seq (k %))) values))]
    (doseq [status [:planned :ran :aborted]]
      (is (with status :checks) (str status " with checks")))
    (doseq [status [:planned :ran]]
      (is (with status :sessions) (str status " with sessions")))))

(deftest the-writer-refuses-a-record-its-own-spec-rejects
  ;; sl-5a31: a bare class name loaded, ran, and wrote a record whose
  ;; :expected failed ::section (qualified-keyword?). The loader refuses
  ;; the bare name now; the one writer checks its spec too and fails loudly.
  (let [bare (update @plan :cells (fn [cells] (mapv #(if (keyword? (:expected %))
                                                        (assoc % :expected :redirect)
                                                        %)
                                                     cells)))]
    (is (some #(= :redirect (:expected %)) (:cells bare)) "the fixture has a class cell to rename")
    (let [e (try (record/section {:plan bare :group "g" :timing timing}) nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (some? e) "never a record that does not fit")
      (is (= :denials/record-invalid (:type (ex-data e))))
      (is (str/includes? (ex-message e) "does not fit its own spec")))))
