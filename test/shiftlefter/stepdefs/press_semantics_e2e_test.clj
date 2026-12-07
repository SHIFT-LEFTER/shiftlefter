(ns shiftlefter.stepdefs.press-semantics-e2e-test
  "The live pair for sl-oyyy on the fixture keys page: a press with nothing
   focused reaches the document-level handler, and a press after a click
   reaches the input, identically on both backends and without an element
   wait. Gated like every live test."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.demo.fixture.keys]
            [shiftlefter.examples.e2e-helpers :as h]))

(def ^:private readout {:q {:css "#last-key"}})

(defn- check-press-semantics [browser]
  (testing "nothing focused: the key reaches the page's own handler, fast"
    (let [t0 (System/nanoTime)]
      (bp/press-key! browser "Escape")
      (is (< (/ (- (System/nanoTime) t0) 1e6) 2000.0) "no element wait")
      (is (= "document:Escape" (bp/get-text browser readout)))))
  (testing "a single character with nothing focused"
    (bp/press-key! browser "?")
    (is (= "document:?" (bp/get-text browser readout))))
  (testing "after a click the input is focused and receives the key"
    (bp/click! browser {:q {:css "#field"}})
    (bp/press-key! browser "Enter")
    (is (= "field:Enter" (bp/get-text browser readout)))))

(deftest ^:e2e press-semantics-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:keys] :path "/keys"}
                    (fn [{:keys [browser]}] (check-press-semantics browser)))))

(deftest ^:e2e press-semantics-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:keys] :path "/keys" :adapter :playwright}
                    (fn [{:keys [browser]}] (check-press-semantics browser)))))
