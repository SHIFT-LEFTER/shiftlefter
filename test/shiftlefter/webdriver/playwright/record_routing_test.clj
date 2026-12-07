(ns shiftlefter.webdriver.playwright.record-routing-test
  "sl-zpau, Tower's condition 4: the Playwright record routes EVERY protocol
   method through `current-page` or `current-scope`, or the method is on
   the short named list of ones that must not (they are how a closed window
   is left). Read off the source, so a method added later cannot quietly
   talk to the first page: the record's field is `first-page`, a bare
   `page` symbol does not compile, and this test is the second lock."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.protocol :as bp]))

(def ^:private source-path "src/shiftlefter/webdriver/playwright/browser.clj")

(def ^:private exempt
  "Methods that read the atoms raw, or no page at all: the window
   operations must work FROM a closed window (the recovery; sl-9cjbd's
   switch by address is one of them); the main-frame
   reset touches no page; the three dialog reads work on the CONTEXT's
   dialog (one listener per context, sl-zpau) and pump the context, never
   a page."
  #{"list-windows" "switch-to-window!" "switch-to-next-window!" "switch-to-main-frame!"
    "switch-to-window-at!"
    "accept-alert!" "dismiss-alert!" "get-alert-text"})

(defn- record-body []
  (let [src (slurp source-path)
        a (str/index-of src "(defrecord PlaywrightBrowser [first-page pw-context]")
        b (str/index-of src "  ;; Factory" a)]
    (assert a "the record head changed — update this test with it")
    (subs src a b)))

(defn- strip-comments [text]
  (str/join "\n" (remove #(re-find #"^\s*;;" %) (str/split-lines text))))

(defn- record-methods
  "`{name body}` for every method of the record: a line that opens with
   `  (<name> [` at two spaces of indent starts one."
  [body]
  (let [lines (str/split-lines (strip-comments body))
        starts (keep-indexed (fn [i l] (when-let [[_ n] (re-find #"^  \(([a-z][a-z0-9!?-]*) \[" l)] [i n])) lines)
        starts (vec starts)]
    (into {}
          (map-indexed (fn [k [i n]]
                         (let [end (if (< (inc k) (count starts)) (first (starts (inc k))) (count lines))]
                           [n (str/join "\n" (subvec (vec lines) i end))]))
                       starts))))

(deftest every-method-goes-through-a-reader
  (let [ms (record-methods (record-body))]
    (testing "the record was parsed: every protocol method was found"
      (is (empty? (remove #(contains? ms %) (map name (keys (:sigs bp/IBrowser)))))
          (str "protocol methods not found in the record: "
               (pr-str (remove #(contains? ms %) (map name (keys (:sigs bp/IBrowser))))))))
    (doseq [[n body] ms]
      (testing n
        (if (exempt n)
          (is (not (re-find #"\(current-page pw-context\)|\(current-scope pw-context\)" body))
              "an exempt method reads the atoms raw, never through a reader (it must work from a closed window)")
          (is (re-find #"\(current-page pw-context\)|\(current-scope pw-context\)" body)
              "goes through current-page or current-scope"))
        (is (not (re-find #"(?<![\w:.\-])page(?![\w\-])" body))
            "no bare `page`: the field is first-page and no method may name it")
        (is (not (re-find #"first-page" body))
            "no method reads the first page")))))

(deftest the-exempt-list-is-the-window-recovery-only
  (is (= #{"list-windows" "switch-to-window!" "switch-to-next-window!" "switch-to-main-frame!"
           "switch-to-window-at!"
           "accept-alert!" "dismiss-alert!" "get-alert-text"} exempt)
      "widening this set is a design decision: say why on the bead"))
