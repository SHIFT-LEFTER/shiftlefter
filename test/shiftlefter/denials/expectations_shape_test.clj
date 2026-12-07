(ns shiftlefter.denials.expectations-shape-test
  "sl-xyo0: a malformed expectations file is a planning error with a line
   (exit 2), never a crash (exit 3). The Warden's three shapes, then a
   fixed-seed property: any EDN value at any top-level key, in one cell
   row or in one signature, gives issues — never a throw."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [shiftlefter.denials.expectations :as x]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.svo.glossary :as glossary]))

(def ^:private root "test/fixtures/denials-project/sl/")

(def ^:private ctx
  (delay {:intents (:ok (loader/load-all-intents (str root "glossary/intents")))
          :glossary (:ok (glossary/load-all-glossaries-strict
                          {:subjects (str root "glossary/subjects.edn")
                           :intents (str root "glossary/intents")}))
          :interfaces {:web {:type :web :adapter :etaoin}}
          :costumes {:member {:interface :web}}
          :macro-registry {}
          :macros-enabled? false}))

(def ^:private fixture (delay (:ok (x/read-file (str root "expectations.edn")))))

(defn- validate-data [data]
  (x/validate (assoc @fixture :data data :indexed nil :content nil) @ctx))

(defn- well-formed? [issue]
  (and (keyword? (:type issue)) (string? (:message issue)) (map? (:def-site issue))))

(deftest the-wardens-three-shapes-are-issues-not-crashes
  (doseq [[label data re]
          [[":cells [42]" (assoc (:data @fixture) :cells [42]) #"cell row must be a map, got 42"]
           [":any-of 1" (assoc-in (:data @fixture) [:denial-classes :denied/redirect :signatures :web] {:any-of 1})
            #":any-of must be a non-empty vector"]
           ["mixed string and keyword keys" (assoc-in (:data @fixture) [:denial-classes :denied/redirect :signatures :web] {"a" 1 :b 2})
            #"unknown signature key\(s\) \[\"a\" :b\]"]]]
    (testing label
      (let [{:keys [errors]} (validate-data data)]
        (is (seq errors))
        (is (every? well-formed? errors))
        (is (some #(re-find re (:message %)) errors) (pr-str (map :message errors)))))))

(def ^:private paths
  "Where a generated value lands: every top-level key, one cell row, one
   signature, one class spec."
  [[:cells] [:allowed] [:defaults] [:default] [:denial-classes] [:not-checked]
   [:cells 0] [:denial-classes :denied/redirect]
   [:denial-classes :denied/redirect :signatures]
   [:denial-classes :denied/redirect :signatures :web]
   [:denial-classes :denied/redirect :signatures :web :any-of]
   [:allowed "Admin"] [:default :expect]])

(def ^:private edn-value
  (gen/recursive-gen (fn [inner] (gen/one-of [(gen/vector inner 0 3)
                                              (gen/map (gen/one-of [gen/keyword gen/string-ascii gen/small-integer]) inner {:max-elements 3})
                                              (gen/set inner {:max-elements 3})]))
                     (gen/one-of [gen/small-integer gen/string-ascii gen/keyword gen/boolean (gen/return nil)
                                  gen/keyword-ns gen/symbol])))

(def ^:private cases 300)

(deftest any-value-anywhere-gives-issues-never-a-throw
  (let [base (assoc (:data @fixture) :cells [{:region "Admin" :subject :guest :expect :denied/redirect}])
        r (tc/quick-check cases
                          (prop/for-all [path (gen/elements paths) v edn-value]
                            (let [{:keys [errors warnings]} (validate-data (assoc-in base path v))]
                              (and (vector? errors) (every? well-formed? errors) (vector? warnings))))
                          :seed 20261120)]
    (is (:pass? r) (pr-str (select-keys r [:shrunk :fail :seed])))
    (is (= cases (:num-tests r)) "the case count (Tower's condition): 300 at seed 20261120")))
