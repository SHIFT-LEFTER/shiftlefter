(ns shiftlefter.stepdefs.enabled-semantics-e2e-test
  "The live pair for sl-agwn on the playground elements page: a disabled
   control reads false, an enabled one true, and an ABSENT selector throws
   the retryable not-found on both backends — quickly, not after an element
   wait. Gated like every live test."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.demo.fixture.playground]
            [shiftlefter.examples.e2e-helpers :as h]))

(defn- check-enabled-semantics [browser]
  (testing "a disabled control is present and not enabled"
    (is (false? (bp/enabled? browser {:q {:css "[data-testid='el.button-disabled']"}}))))
  (testing "an enabled control is enabled"
    (is (true? (bp/enabled? browser {:q {:css "[data-testid='el.button']"}}))))
  (testing "an absent control is neither: the not-found throws, retryable, and fast"
    (let [t0 (System/nanoTime)
          e (try (bp/enabled? browser {:q {:css "#no-such-control-here"}}) nil (catch Exception e e))
          ms (/ (- (System/nanoTime) t0) 1e6)]
      (is (some? e) "never false")
      (is (browser-errors/transient-dom-error? e) (str "retryable not-found, got " (pr-str (ex-message e))))
      (is (< ms 2000.0) (str "non-waiting, took " ms " ms")))))

(deftest ^:e2e enabled-semantics-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:playground] :path "/playground/elements"}
                    (fn [{:keys [browser]}] (check-enabled-semantics browser)))))

(deftest ^:e2e enabled-semantics-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:playground] :path "/playground/elements" :adapter :playwright}
                    (fn [{:keys [browser]}] (check-enabled-semantics browser)))))
