(ns shiftlefter.edn-lines-test
  "sl-lmdi (d): a scalar-valued entry (`\"X\" :any`, every `:not-checked`
   reason) is named at its own key's line, not its map's; `key-order`
   keeps the file order through the same re-read."
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.edn-lines :as edn-lines]))

(def ^:private text
  (str "{:a 1\n"                                  ; 1
       " :allowed {\"Home\" :any\n"               ; 2
       "           ;; a comment between entries\n" ; 3
       "           \"Login\" #{:guest}\n"         ; 4
       "\n"                                       ; 5
       "           \"Forbidden\" :any, \"Admin\"\n"  ; 6
       "           #{:admin}}\n"                  ; 7
       " :not-checked {\"Reports\" \"needs a cart\"\n" ; 8
       "               \"Checkout\"\n"            ; 9
       "               \"no cold door\"}}\n"))    ; 10

(def ^:private indexed (edn-lines/index text (edn/read-string text)))

(deftest a-scalar-entry-is-named-at-its-key-s-line
  (is (= {"Home" 2 "Login" 4 "Forbidden" 6 "Admin" 7}
         (edn-lines/entry-lines text indexed [:allowed]))
      "a collection value keeps its own line; a scalar value gets its key's")
  (is (= {"Reports" 8 "Checkout" 9} (edn-lines/entry-lines text indexed [:not-checked])))
  (is (= {"Home" 2 "Login" 4 "Forbidden" 6 "Admin" 6} (edn-lines/key-lines text indexed [:allowed]))
      "key-lines is the key's own line, whatever the value"))

(deftest without-the-text-the-map-s-line-is-the-closest-honest-position
  (is (= {"Home" 2 "Login" 4 "Forbidden" 2 "Admin" 7} (edn-lines/entry-lines indexed [:allowed])))
  (is (= {"Home" 2 "Login" 4 "Forbidden" 2 "Admin" 7} (edn-lines/entry-lines nil indexed [:allowed]))))

(deftest the-guards-hold
  (testing "no index, no map there: no key lines, the fallback stands"
    (is (nil? (edn-lines/key-lines text nil [:allowed])))
    (is (nil? (edn-lines/key-lines text indexed [:nope])))
    (is (= {} (edn-lines/entry-lines text indexed [:nope]))))
  (testing "a text that disagrees with the index cannot vouch"
    (is (nil? (edn-lines/key-lines "{:allowed {}}" indexed [:allowed])))))

(deftest key-order-keeps-the-file-order
  (is (= ["Home" "Login" "Forbidden" "Admin"] (edn-lines/key-order text indexed [:allowed])))
  (is (= ["Reports" "Checkout"] (edn-lines/key-order text indexed [:not-checked]))))
