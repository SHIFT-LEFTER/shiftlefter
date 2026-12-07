(ns shiftlefter.webdriver.etaoin.enabled-test
  "sl-agwn: the WebDriver adapter's enabled? no longer swallows a not-found
   into false — the driver's error propagates (retryable), so absent is
   never read as disabled. No browser."
  (:require [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.etaoin.browser :as eb]))

(def ^:private not-found
  (ex-info "no such element" {:type :etaoin/http-error :response {:value {:error "no such element"}}}))

(deftest absent-element-propagates-the-drivers-not-found
  (let [browser (eb/make-etaoin-browser {:session "s"})]
    ;; sl-jmks: Find Elements answers none, then the driver's own Find
    ;; Element throws its not-found — the same error as before
    (with-redefs [eta/query-all (fn [_ _] [])
                  eta/query (fn [_ _] (throw not-found))]
      (let [e (try (bp/enabled? browser {:q {:css "#gone"}}) nil (catch Exception e e))]
        (is (some? e) "no false for a missing element")
        (is (browser-errors/transient-dom-error? e) "the step loop retries it")))))

(deftest present-elements-still-answer-true-or-false
  (let [browser (eb/make-etaoin-browser {:session "s"})]
    (testing "query target"
      (with-redefs [eta/query-all (fn [_ _] ["e1"])
                    eta/enabled-el? (fn [_ _] false)]
        (is (false? (bp/enabled? browser {:q {:css "#locked"}})))))
    (testing "handle target"
      (with-redefs [eta/enabled-el? (fn [_ _] true)]
        (is (true? (bp/enabled? browser {:el "h"})))))))
