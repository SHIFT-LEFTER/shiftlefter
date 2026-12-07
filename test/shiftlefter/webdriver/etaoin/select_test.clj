(ns shiftlefter.webdriver.etaoin.select-test
  "sl-vjit (Warden A06), the WebDriver half without a browser: `selects X
   from Y` makes X THE selection, as Playwright's selectOption does. On a
   select with `multiple` the selection is cleared first and the option is
   clicked once (a click toggles, so B, A, B gave [B] [A,B] [A]); the
   select itself is never clicked there (its centre is an option). A
   disabled option (or optgroup, or select) fails at once, nothing
   clicked. etaoin's calls are redefined; the adapter's own code runs. The
   live proof on both backends is sl-qozj."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.etaoin.browser :as eb]))

(defn- browser [] (eb/->EtaoinBrowser {:session "s"} (atom [])))

(defn- select-with
  "Run `select! #colour \"B\"` against a select whose option reads
   `[disabled? multiple?]`; returns [result-or-ex calls]."
  [state]
  (let [calls (atom [])]
    (with-redefs [eta/query-all (fn [_ _] ["sel"])
                  eta/query-from (fn [_ _ _] "opt")
                  eta/js-execute (fn [_ script & _]
                                   (if (str/includes? script "disabled")
                                     (do (swap! calls conj :read-state) state)
                                     (do (swap! calls conj :clear-selection) nil)))
                  eta/click-el (fn [_ el] (swap! calls conj [:click el]))]
      [(try (bp/select! (browser) {:q {:css "#colour"}} "B")
            (catch clojure.lang.ExceptionInfo e e))
       @calls])))

(deftest a-single-select-clicks-the-select-then-the-option
  (let [[r calls] (select-with [false false])]
    (is (not (instance? Exception r)))
    (is (= [:read-state [:click "sel"] [:click "opt"]] calls))))

(deftest a-multiple-select-is-cleared-then-the-option-is-clicked-once
  (let [[r calls] (select-with [false true])]
    (is (not (instance? Exception r)))
    (is (= [:read-state :clear-selection [:click "opt"]] calls)
        "cleared first; the select is never clicked; the option once")))

(deftest a-disabled-option-fails-and-nothing-is-clicked
  (doseq [multiple? [false true]]
    (testing (str "multiple " multiple?)
      (let [[r calls] (select-with [true multiple?])]
        (is (= :browser/option-disabled (:type (ex-data r))))
        (is (= "select! {:q {:css \"#colour\"}} — option \"B\" is disabled; a disabled option cannot be selected"
               (ex-message r)))
        (is (= [:read-state] calls) "no click, no clearing")))))
