(ns shiftlefter.webdriver.playwright.timed-waits-test
  "sl-17ca (Warden 0.5.8), without a browser: the Locator calls behind
   `switches to frame` (elementHandle; also the :found hop's scope) and
   `types into` (the caret-to-end evaluate) carry the step's per-op budget,
   like every other auto-waiting call (sl-k22l). Bare, an absent element
   waited Playwright's 30 s inside a 3 s step. The live rows are in
   stepdefs/absent_lookup_matrix_e2e_test."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.playwright.browser])
  (:import [com.microsoft.playwright Locator Locator$ElementHandleOptions Locator$EvaluateOptions]))

(defn- recording-locator [calls]
  (reify Locator
    (^com.microsoft.playwright.ElementHandle elementHandle [_]
      (swap! calls conj [:elementHandle nil]) nil)
    (^com.microsoft.playwright.ElementHandle elementHandle [_ ^Locator$ElementHandleOptions o]
      (swap! calls conj [:elementHandle (.-timeout o)]) nil)
    (^Object evaluate [_ ^String _s]
      (swap! calls conj [:evaluate nil]) nil)
    (^Object evaluate [_ ^String _s ^Object _a ^Locator$EvaluateOptions o]
      (swap! calls conj [:evaluate (.-timeout o)]) nil)))

(def ^:private element-handle #'shiftlefter.webdriver.playwright.browser/locator-element-handle)
(def ^:private evaluate #'shiftlefter.webdriver.playwright.browser/locator-evaluate)

(deftest both-calls-take-the-steps-budget
  (testing "inside a step: the bound per-op budget"
    (let [calls (atom [])
          loc (recording-locator calls)]
      (binding [bp/*op-timeout-ms* 1234]
        (element-handle loc)
        (evaluate loc "() => 1"))
      (is (= [[:elementHandle 1234.0] [:evaluate 1234.0]] @calls))))
  (testing "no step bound (the REPL, a bare adapter call): Playwright's own default"
    (let [calls (atom [])
          loc (recording-locator calls)]
      (element-handle loc)
      (evaluate loc "() => 1")
      (is (= [[:elementHandle nil] [:evaluate nil]] @calls)))))
