(ns shiftlefter.denials.circumstance-test
  "sl-lqhv (R9): the declared circumstance canonicalizes stably; nil values,
   collections, bad keys and non-maps fail loudly, naming the key."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.circumstance :as circ]))

(deftest canonical-form-is-order-independent
  (testing "the same pins in any order share the id and the sorted pairs"
    (let [a (:ok (circ/canonicalize {:feature-flags "baseline" :cohort :control :rollout 25}))
          b (:ok (circ/canonicalize (array-map :rollout 25 :cohort :control :feature-flags "baseline")))]
      (is (= (:id a) (:id b)))
      (is (= [[:cohort :control] [:feature-flags "baseline"] [:rollout 25]] (:pairs a) (:pairs b)))
      (is (= circ/id-length (count (:id a))))
      (is (re-matches #"[0-9a-f]+" (:id a))))))

(deftest different-pins-different-ids
  (is (not= (:id (:ok (circ/canonicalize {:cohort :control})))
            (:id (:ok (circ/canonicalize {:cohort :treatment})))))
  (testing "keys are case-sensitive"
    (is (not= (:id (:ok (circ/canonicalize {:Cohort :control})))
              (:id (:ok (circ/canonicalize {:cohort :control})))))))

(deftest scalars-including-false-are-pins
  (let [r (circ/canonicalize {:dark-mode false :tier 2 :region "eu" :flag :on "string-key" true})]
    (is (:ok r))
    (is (= {:dark-mode false :flag :on :region "eu" "string-key" true :tier 2}
           (:map (:ok r))))))

(deftest nothing-declared
  (is (= {:ok nil} (circ/canonicalize nil)))
  (is (= "none declared" (circ/describe nil)))
  (is (re-find #"\{:cohort :control\} id [0-9a-f]{12}"
               (circ/describe (:ok (circ/canonicalize {:cohort :control}))))))

(deftest nil-value-fails-naming-the-key
  (let [{:keys [error]} (circ/canonicalize {:cohort :control :flag nil})]
    (is (= :circumstance/invalid-value (:type error)))
    (is (= :flag (:key error)))
    (is (re-find #":flag" (:message error)))))

(deftest collection-value-fails-naming-the-key
  (let [{:keys [error]} (circ/canonicalize {:flags [:a :b]})]
    (is (= :circumstance/invalid-value (:type error)))
    (is (= :flags (:key error))))
  (is (= :circumstance/invalid-value (:type (:error (circ/canonicalize {:nested {:a 1}}))))))

(deftest bad-key-and-non-map-fail
  (is (= :circumstance/invalid-key (:type (:error (circ/canonicalize {1 "one"})))))
  (is (= :circumstance/not-a-map (:type (:error (circ/canonicalize [:a 1])))))
  (is (= :circumstance/not-a-map (:type (:error (circ/canonicalize "baseline"))))))

(deftest first-offending-key-is-deterministic
  (testing "two bad keys: the sorted-first one is named every time"
    (is (= :a (:key (:error (circ/canonicalize {:z nil :a nil})))))))

;; -----------------------------------------------------------------------------
;; sl-ibim: identity does not depend on insertion order or key type
;; -----------------------------------------------------------------------------

(deftest a-keyword-and-a-string-key-never-tie
  (let [a (:ok (circ/canonicalize (array-map :mode 1 ":mode" 2)))
        b (:ok (circ/canonicalize (array-map ":mode" 2 :mode 1)))]
    (is (= (:id a) (:id b)) "both insertion orders, one id")
    (is (= (:pairs a) (:pairs b)))
    (is (= [[":mode" 2] [:mode 1]] (:pairs a)) "ordered by the printed key: the string's quote sorts first")))

(deftest nil-and-false-keys-are-refused-and-false-values-are-pins
  (doseq [k [nil false]]
    (let [r (circ/canonicalize {k 1})]
      (is (= :circumstance/invalid-key (get-in r [:error :type])) (pr-str k))
      (is (= k (get-in r [:error :key])))
      (is (re-find (re-pattern (str ":circumstance key " (pr-str k) " must be")) (get-in r [:error :message])))))
  (is (:ok (circ/canonicalize {:flag false})) "false is a legal VALUE"))

(deftest an-all-keyword-circumstance-keeps-its-id
  ;; pr-str and str order keywords alike: an all-keyword map's id does not
  ;; move with sl-ibim (the id below is the one before the change)
  (is (= "815e986bfd06" (:id (:ok (circ/canonicalize {:feature-flags "baseline" :cohort :control :rollout 25}))))))
